using System;
using System.IO;
using System.Net;
using System.Reflection;
using System.Threading;
using System.Windows;

[assembly: AssemblyTitle("OpenNote")]
[assembly: AssemblyProduct("OpenNote for Windows")]
[assembly: AssemblyVersion("0.1.0.0")]
[assembly: AssemblyFileVersion("0.1.0.0")]

namespace OpenNote.Windows
{
    internal static class Program
    {
        [STAThread]
        public static int Main(string[] args)
        {
            ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            if (args.Length == 2 && args[0] == "--verify") return Verify(args[1]);
            if (args.Length == 2 && args[0] == "--verify-cloud-chunks") return VerifyCloudChunks(args[1]);
            using (var instance = new Mutex(false, "Local\\OpenNote.Windows.Library"))
            {
                if (!Take(instance))
                {
                    MessageBox.Show("OpenNote is already open.", "OpenNote");
                    return 1;
                }
                try
                {
                    var path = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                        "OpenNote", "Windows", "library.json");
                    var store = new NotebookStore(path);
                    var library = store.Load();
                    return new Application().Run(new DesktopWindow(store, library));
                }
                catch (Exception error)
                {
                    MessageBox.Show(error.Message, "OpenNote — startup error", MessageBoxButton.OK, MessageBoxImage.Error);
                    return 1;
                }
                finally { instance.ReleaseMutex(); }
            }
        }

        private static bool Take(Mutex instance)
        {
            try { return instance.WaitOne(0); }
            catch (AbandonedMutexException) { return true; }
        }

        private static int VerifyCloudChunks(string directory)
        {
            try
            {
                var bytes = File.ReadAllBytes(Path.Combine(directory, "root.json"));
                var library = TabletNotebook.ReadChunked(bytes, id => File.ReadAllBytes(Path.Combine(directory, id + ".bin")));
                if (library.Books.Count != 2 || library.Books["ink"].Editable == null ||
                    library.Books["ink"].Editable.Pages.Count != 1 || library.Books["pdf"].Editable != null)
                    throw new InvalidDataException("Incremental tablet library compatibility failed.");
                var rejected = false;
                try { TabletNotebook.ReadChunked(bytes, id => new byte[] { 1, 2, 3 }); }
                catch (InvalidDataException) { rejected = true; }
                if (!rejected) throw new InvalidDataException("Corrupt cloud objects were accepted.");
                File.WriteAllText(Path.Combine(directory, "windows-result.txt"),
                    "Passed: Kotlin incremental manifest, editable ink, PDF preview fallback, corrupt object rejection.");
                return 0;
            }
            catch (Exception error)
            {
                File.WriteAllText(Path.Combine(directory, "windows-result.txt"), error.ToString());
                return 1;
            }
        }

        private static int Verify(string directory)
        {
            Directory.CreateDirectory(directory);
            var result = Path.Combine(directory, "result.txt");
            try
            {
                new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
                var store = new NotebookStore(Path.Combine(directory, "library.json"));
                var notebook = new Notebook { Name = "Drawing test", Folder = "Classes" };
                var library = new Library { SelectedId = notebook.Id };
                library.Folders.Add("Classes");
                library.Notes.Add(notebook);
                store.Save(library);
                var window = new DesktopWindow(store, store.Load());
                window.Verify(directory);
                var rejected = false;
                try { DriveSignIn.DesktopClient(@"{""installed"":{""client_id"":""android-test.apps.googleusercontent.com""}}"); }
                catch (InvalidDataException) { rejected = true; }
                if (!rejected) throw new InvalidDataException("The Android OAuth client was accepted by Windows.");
                DriveSignIn.DesktopClient(@"{""installed"":{""client_id"":""desktop-test.apps.googleusercontent.com"",""redirect_uris"":[""http://localhost""]}}");
                if (!File.Exists(Path.Combine(directory, "library.json.bak")))
                    throw new IOException("Atomic replacement did not preserve the preceding copy.");
                File.WriteAllText(result, "Passed: ink, undo/redo, persistence, image import/export, sync format, conflict preservation, tablet previews, and Desktop OAuth validation.");
                return 0;
            }
            catch (Exception error)
            {
                File.WriteAllText(result, error.ToString());
                return 1;
            }
        }
    }
}
