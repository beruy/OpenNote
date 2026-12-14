using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace OpenNote.Windows
{
    internal sealed class ExchangeResult
    {
        public Library Library;
        public int Pending, PreviewWaiting;
        public string UploadError;
    }

    internal static class DriveExchange
    {
        public static ExchangeResult Sync(NotebookStore store, Library library, DriveSignIn signIn)
        {
            var drive = new GoogleDrive(signIn);
            var account = drive.Account();
            if (library.DriveAccount != null && library.DriveAccount != account)
                throw new IOException("This Windows library is linked to a different Google account. Connect the account used previously.");
            var remote = drive.ReadTabletLibrary();
            library.DriveAccount = account;
            if (library.DriveDevice == null) library.DriveDevice = Guid.NewGuid().ToString("N");
            var requests = ReconcilePreviews(library, remote, drive.ReadPreview);
            var edits = Reconcile(library, remote, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            var bytes = TabletNotebook.WriteOutbox(edits, requests.Count == 0 ? null : requests);
            var digest = Hash(bytes);
            var result = new ExchangeResult
            {
                Library = library,
                Pending = edits.Count,
                PreviewWaiting = requests.Count
            };
            // Persist the exact pending revisions before they become visible to Android.
            store.Save(library);
            if ((edits.Count > 0 || requests.Count > 0 || library.OutboxHash != null) && digest != library.OutboxHash)
            {
                try
                {
                    drive.Publish(library.DriveDevice, bytes);
                    library.OutboxHash = digest;
                    store.Save(library);
                }
                catch (Exception error) { result.UploadError = error.Message; }
            }
            return result;
        }

        internal static List<TabletBook> ReconcilePreviews(Library library, TabletLibrary remote,
            Func<TabletBook, List<Page>> readPreview)
        {
            var requests = new List<TabletBook>();
            var hidden = library.HiddenTabletNotes ?? new List<string>();
            library.Notes.RemoveAll(note => {
                TabletBook book;
                return note.TabletPreview && (!remote.Books.TryGetValue(note.Id, out book) || book.Trashed || book.Editable != null);
            });
            foreach (var book in remote.Books.Values.Where(book => !book.Trashed && book.Editable == null && !hidden.Contains(book.Id)))
            {
                var local = library.Notes.FirstOrDefault(note => note.Id == book.Id);
                if (local != null && local.TabletPreview && !local.PreviewPending && local.CloudRevision == book.Modified) continue;
                if (local != null && !local.TabletPreview)
                {
                    Fork(library, local);
                    local.LocalOnly = true;
                    local = null;
                }
                var pages = readPreview(book);
                if (pages == null) requests.Add(book);
                if (pages == null && local != null) continue;
                if (local == null)
                {
                    local = new Notebook { Id = book.Id, LocalOnly = true, FromTablet = true, TabletPreview = true };
                    library.Notes.Add(local);
                }
                local.Name = book.Name;
                local.Folder = book.Folder;
                local.CloudRevision = book.Modified;
                local.PreviewPending = pages == null;
                if (pages != null)
                {
                    local.Pages = pages;
                    local.CurrentPage = Math.Min(local.CurrentPage, pages.Count - 1);
                }
                if (!String.IsNullOrEmpty(local.Folder) && !library.Folders.Contains(local.Folder)) library.Folders.Add(local.Folder);
            }
            if (!library.Notes.Any(note => note.Id == library.SelectedId))
                library.SelectedId = library.Notes.Select(note => note.Id).FirstOrDefault();
            return requests;
        }

        internal static List<DesktopEdit> Reconcile(Library library, TabletLibrary remote, long now)
        {
            if (library.HiddenTabletNotes == null) library.HiddenTabletNotes = new List<string>();
            var local = library.Notes.ToDictionary(book => book.Id);
            foreach (var book in library.Notes.ToArray())
            {
                if (book.LocalOnly) continue;
                TabletBook tablet;
                remote.Books.TryGetValue(book.Id, out tablet);
                if (tablet != null && tablet.Modified == book.PendingRevision && !tablet.Trashed)
                {
                    book.CloudRevision = book.PendingRevision;
                    book.CloudHash = book.PendingHash;
                    book.PendingRevision = null;
                    book.PendingHash = null;
                }
                if (tablet != null && !tablet.Trashed && tablet.Editable != null && tablet.Modified == book.CloudRevision)
                {
                    // An edited Android original travels back as a separate Windows notebook.
                    if (book.FromTablet && Fingerprint(book) != book.CloudHash)
                    {
                        Fork(library, book);
                        Import(library, tablet, true);
                    }
                    continue;
                }
                if (tablet != null && !tablet.Trashed && tablet.Editable != null)
                {
                    var windowsOwned = !book.FromTablet && book.CloudRevision.HasValue;
                    if (Fingerprint(book) != book.CloudHash)
                    {
                        Fork(library, book);
                        Import(library, tablet, !windowsOwned);
                    }
                    else
                    {
                        var selected = library.SelectedId == book.Id;
                        var oldIndex = library.Notes.IndexOf(book);
                        library.Notes.Remove(book);
                        var replacement = Import(library, tablet, !windowsOwned, oldIndex);
                        replacement.CurrentPage = Math.Min(book.CurrentPage, replacement.Pages.Count - 1);
                        if (selected) library.SelectedId = replacement.Id;
                    }
                }
                else if (tablet != null || book.CloudRevision.HasValue)
                {
                    // A removed or richer tablet version must never be overwritten by this preview.
                    book.LocalOnly = true;
                    book.PendingHash = null;
                    book.PendingRevision = null;
                }
            }
            foreach (var tablet in remote.Books.Values)
            {
                if (!tablet.Trashed && tablet.Editable != null && !local.ContainsKey(tablet.Id) &&
                    !library.HiddenTabletNotes.Contains(tablet.Id))
                    Import(library, tablet, true);
            }
            var pending = new List<DesktopEdit>();
            foreach (var book in library.Notes)
            {
                if (book.FromTablet || book.LocalOnly || book.Pages.Any(page => page.HasImage) || pending.Count >= 100) continue;
                var fingerprint = Fingerprint(book);
                if (fingerprint == book.CloudHash && book.PendingRevision == null) continue;
                // Keep an in-flight revision stable across retries so its acknowledgement is recognizable.
                if (!book.PendingRevision.HasValue || fingerprint != book.PendingHash)
                {
                    book.PendingRevision = Math.Max(now, Math.Max(book.CloudRevision ?? -1, book.PendingRevision ?? -1) + 1);
                    book.PendingHash = fingerprint;
                }
                pending.Add(new DesktopEdit { Book = book, Base = book.CloudRevision ?? -1, Revision = book.PendingRevision.Value });
            }
            return pending;
        }

        private static Notebook Import(Library library, TabletBook tablet, bool fromTablet, int index = -1)
        {
            var note = tablet.Editable;
            note.FromTablet = fromTablet;
            note.CloudRevision = tablet.Modified;
            note.CloudHash = Fingerprint(note);
            if (!String.IsNullOrEmpty(note.Folder) && !library.Folders.Contains(note.Folder)) library.Folders.Add(note.Folder);
            if (index == -1) library.Notes.Add(note);
            else library.Notes.Insert(index, note);
            return note;
        }

        private static void Fork(Library library, Notebook note)
        {
            var oldId = note.Id;
            note.Id = Guid.NewGuid().ToString("N");
            if (library.SelectedId == oldId) library.SelectedId = note.Id;
            var name = note.Name;
            note.Name = name.Substring(0, Math.Min(name.Length, 65)) + " (Windows copy)";
            note.FromTablet = false;
            note.CloudRevision = note.PendingRevision = null;
            note.CloudHash = note.PendingHash = null;
        }

        private static string Fingerprint(Notebook note)
        {
            using (var hash = SHA256.Create())
            using (var stream = new CryptoStream(Stream.Null, hash, CryptoStreamMode.Write))
            using (var writer = new BinaryWriter(stream, Encoding.UTF8, true))
            {
                writer.Write(note.Name);
                writer.Write(note.Pages.Count);
                foreach (var page in note.Pages)
                {
                    writer.Write(page.Width);
                    writer.Write(page.Height);
                    writer.Write(page.Paper);
                    writer.Write(page.Ink ?? "");
                }
                writer.Flush();
                stream.FlushFinalBlock();
                return Convert.ToBase64String(hash.Hash);
            }
        }

        private static string Hash(byte[] bytes)
        {
            using (var hash = SHA256.Create()) return Convert.ToBase64String(hash.ComputeHash(bytes));
        }

        internal static void Verify(string directory, Notebook sample)
        {
            sample.Name = "Windows ink ✍";
            var windows = new Library();
            windows.Notes.Add(sample);
            var empty = new TabletLibrary();
            var pending = Reconcile(windows, empty, 100);
            if (pending.Count != 1 || pending[0].Base != -1 ||
                Reconcile(windows, empty, 200)[0].Revision != 100)
                throw new InvalidDataException("Windows revisions were not stable across retries.");
            File.WriteAllBytes(Path.Combine(directory, "windows-sync.onwx"), TabletNotebook.WriteOutbox(pending));
            var remote = TabletNotebook.Read(TabletNotebook.WriteLibrary(pending[0]));
            if (remote.Books[sample.Id].Editable == null || Reconcile(windows, remote, 300).Count != 0)
                throw new InvalidDataException("Could not acknowledge the Windows notebook.");
            var originalId = sample.Id;
            sample.Name = "Local edit";
            remote = TabletNotebook.Read(TabletNotebook.WriteLibrary(new DesktopEdit { Book = sample, Base = 100, Revision = 250 }));
            remote.Books[originalId].Editable.Name = "Tablet edit";
            var conflict = Reconcile(windows, remote, 400);
            if (conflict.Count != 1 || conflict[0].Book.Id == originalId ||
                !windows.Notes.Any(book => book.Id == originalId && book.Name == "Tablet edit"))
                throw new InvalidDataException("Sync did not keep both conflicting edits.");
            var androidFixture = Environment.GetEnvironmentVariable("OPENNOTE_ANDROID_SYNC_FIXTURE");
            if (!String.IsNullOrEmpty(androidFixture))
            {
                var android = TabletNotebook.Read(File.ReadAllBytes(androidFixture));
                var imported = android.Books.Values.Single().Editable;
                if (imported == null || imported.Name != "Android ink ✍" || NotebookStore.Decode(imported.Pages[0].Ink).Count != 2)
                    throw new InvalidDataException("The Android-generated notebook could not be read by Windows.");
            }
        }
    }
}
