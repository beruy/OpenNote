using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;
using System.Runtime.InteropServices;
using System.Windows.Ink;
using System.Windows.Input;
using System.Windows.Media;

namespace OpenNote.Windows
{
    internal sealed class TabletLibrary
    {
        public readonly Dictionary<string, TabletBook> Books = new Dictionary<string, TabletBook>();
        public readonly List<TabletBook> BookOrder = new List<TabletBook>();
    }

    internal sealed class TabletBook
    {
        public string Id, Name, Folder;
        public bool Trashed;
        public long Modified;
        public Notebook Editable;
    }

    internal sealed class DesktopEdit
    {
        public Notebook Book;
        public long Base, Revision;
    }

    internal static class TabletNotebook
    {
        private const int LibraryMagic = 0x4F4E4C42, BookMagic = 0x4F4E424B, PageMagic = 0x4F4E4F54;
        public const int MaxOutboxBytes = 32 * 1024 * 1024;

        public static TabletLibrary Read(byte[] bytes)
        {
            var data = new JavaData(bytes);
            data.Expect(LibraryMagic);
            var version = data.Count(1, 7);
            var count = data.Count(0, 100);
            data.Text();
            var library = new TabletLibrary();
            for (var i = 0; i < count; i++)
            {
                var book = new TabletBook { Id = data.Text(), Name = data.Text(), Folder = "" };
                if (version >= 2)
                {
                    book.Folder = data.Text();
                    data.Byte();
                    book.Trashed = data.Byte() != 0;
                    data.Text();
                    book.Modified = data.Long();
                    if (version >= 6) { data.Text(); data.Byte(); } // Conflict ancestry is preserved by the tablet when applying desktop edits.
                }
                var body = data.Block(256 * 1024 * 1024);
                if (!book.Trashed)
                {
                    try { book.Editable = ReadBook(book, body); }
                    catch (NotSupportedException) { }
                }
                if (library.Books.ContainsKey(book.Id)) throw new InvalidDataException("Duplicate tablet notebook.");
                library.Books.Add(book.Id, book);
                library.BookOrder.Add(book);
            }
            var folders = new Dictionary<string, string>();
            var parents = new Dictionary<string, string>();
            var trash = new HashSet<string>();
            if (version >= 2)
            {
                var folderCount = data.Count(0, 100);
                for (var i = 0; i < folderCount; i++) { var id = data.Text(); folders[id] = id; }
            }
            if (version >= 3)
            {
                var detailCount = data.Count(0, 100);
                for (var i = 0; i < detailCount; i++)
                {
                    var id = data.Text();
                    folders[id] = data.Text();
                    parents[id] = data.Text();
                    if (version >= 4) data.Int();
                    if (version >= 5) { if (data.Byte() != 0) trash.Add(id); data.Long(); }
                    if (version >= 7) data.Text(); // Folder icon style: shown only on the tablets.
                }
            }
            foreach (var book in library.Books.Values)
            {
                var path = new List<string>();
                var seen = new HashSet<string>();
                var folder = book.Folder;
                while (!String.IsNullOrEmpty(folder) && seen.Add(folder) && folders.ContainsKey(folder))
                {
                    if (trash.Contains(folder)) book.Trashed = true;
                    path.Add(folders[folder]);
                    parents.TryGetValue(folder, out folder);
                }
                path.Reverse();
                book.Folder = String.Join(" / ", path);
                if (book.Editable != null) book.Editable.Folder = book.Folder;
            }
            return library;
        }

        internal static TabletLibrary ReadChunked(byte[] bytes, Func<string, byte[]> download)
        {
            if (bytes.Length > 32 * 1024 * 1024) throw new InvalidDataException("The cloud sync index is too large.");
            var json = new JavaScriptSerializer { MaxJsonLength = 32 * 1024 * 1024 }
                .Deserialize<Dictionary<string, object>>(Encoding.UTF8.GetString(bytes));
            if ((string)json["format"] != "OpenNote-chunked-sync" || Convert.ToInt32(json["version"]) != 1)
                throw new InvalidDataException("Update OpenNote to read this cloud sync index.");
            var manifest = new JavaData(Inflate(Convert.FromBase64String((string)json["manifest"]), 48 * 1024 * 1024));
            var objects = (Dictionary<string, object>)json["pages"];
            TabletLibrary result = null;
            for (var side = 0; side < 2; side++)
            {
                var library = Read(manifest.Block(48 * 1024 * 1024));
                foreach (var book in library.BookOrder)
                {
                    var count = manifest.Count(1, 1000);
                    var hashes = new List<string>();
                    for (var i = 0; i < count; i++) hashes.Add(manifest.Text());
                    if (side == 0 || book.Trashed) continue;
                    try
                    {
                        var pages = new List<Page>();
                        foreach (var hash in hashes)
                        {
                            object id;
                            if (!objects.TryGetValue(hash, out id) || !(id is string))
                                throw new InvalidDataException("A cloud page is missing from the index.");
                            var page = Inflate(download((string)id), 64 * 1024 * 1024);
                            string actual;
                            using (var sha = SHA256.Create())
                                actual = String.Concat(sha.ComputeHash(page).Select(value => value.ToString("x2")));
                            if (hash != actual) throw new InvalidDataException("The cloud page checksum is invalid.");
                            pages.Add(ReadPage(page));
                        }
                        book.Editable = new Notebook { Id = book.Id, Name = book.Name, Folder = book.Folder,
                            CurrentPage = 0, Pages = pages };
                    }
                    catch (NotSupportedException) { book.Editable = null; }
                }
                if (side == 1) result = library;
            }
            return result;
        }

        private static byte[] Inflate(byte[] bytes, int limit)
        {
            using (var input = new GZipStream(new MemoryStream(bytes, false), CompressionMode.Decompress))
            using (var output = new MemoryStream())
            {
                var buffer = new byte[8192];
                int count;
                while ((count = input.Read(buffer, 0, buffer.Length)) > 0)
                {
                    if (output.Length + count > limit) throw new InvalidDataException("The cloud page exceeds its size limit.");
                    output.Write(buffer, 0, count);
                }
                return output.ToArray();
            }
        }

        private static Notebook ReadBook(TabletBook metadata, byte[] bytes)
        {
            var data = new JavaData(bytes);
            data.Expect(BookMagic);
            data.Expect(1);
            var count = data.Count(1, 1000);
            var book = new Notebook { Id = metadata.Id, Name = metadata.Name, CurrentPage = data.Count(0, count - 1), Pages = new List<Page>() };
            for (var i = 0; i < count; i++) book.Pages.Add(ReadPage(data.Block(64 * 1024 * 1024)));
            return book;
        }

        private static Page ReadPage(byte[] bytes)
        {
            var data = new JavaData(bytes);
            data.Expect(PageMagic);
            var version = data.Int();
            if (version < 19 || version > 25) throw new NotSupportedException();
            data.Skip(12);
            var template = data.Byte();
            if (template > 3) throw new NotSupportedException();
            if (data.Byte() != 0) throw new NotSupportedException();
            var paperColor = data.Int();
            var rulingColor = data.Int();
            var spacing = data.PositiveFloat();
            var lineWidth = data.PositiveFloat();
            if (paperColor != -1 || (template != 0 && rulingColor != unchecked((int)0xFFC9D6EA)) ||
                spacing != 1 || lineWidth != 1) throw new NotSupportedException();
            var width = data.PositiveFloat();
            var height = data.PositiveFloat();
            if (width < 100 || width > 10000 || height < 100 || height > 10000) throw new NotSupportedException();
            var page = new Page { Paper = template, Format = width > height ? 1 : 0,
                TabletWidth = width, TabletHeight = height };
            if (data.Byte() != 0) throw new NotSupportedException();
            var images = data.Count(0, 1000);
            for (var i = 0; i < images; i++) data.Skip(data.Count(1, 4 * 1024 * 1024));
            var count = data.Count(0, 100000);
            var pointsLeft = 4000000;
            var ink = new StrokeCollection();
            for (var i = 0; i < count; i++)
            {
                var argb = data.Int();
                var weight = data.PositiveFloat() * page.Width / width;
                var tool = data.Byte();
                if (tool > 1 || data.Byte() != 0 || data.Byte() != 0 || data.Byte() != 0)
                    throw new NotSupportedException();
                if (data.Text().Length != 0 || data.Int() != -1 || data.Byte() != 0)
                    throw new NotSupportedException();
                var pen = data.Byte();
                if (pen > 1) throw new NotSupportedException();
                data.Skip(6);
                if (data.Byte() != 0) data.Int();
                data.Skip(8);
                if (data.Byte() != 0) throw new NotSupportedException();
                data.Skip(4);
                if (data.Byte() != 0) throw new NotSupportedException();
                var square = data.Byte() != 0;
                if (version >= 20 && data.Int() != -1) throw new NotSupportedException();
                if (version >= 22 && (data.Text().Length != 0 || data.Text().Length != 0)) throw new NotSupportedException();
                if (version >= 24 && data.Text().Length != 0) throw new NotSupportedException();
                var n = data.Count(1, pointsLeft);
                pointsLeft -= n;
                var points = new StylusPointCollection(n);
                for (var j = 0; j < n; j++)
                    points.Add(new StylusPoint(data.UnitFloat() * page.Width, data.UnitFloat() * page.Height, data.UnitFloat()));
                var attributes = new DrawingAttributes
                {
                    Color = Color.FromArgb((byte)(argb >> 24), (byte)(argb >> 16), (byte)(argb >> 8), (byte)argb),
                    Width = Math.Max(.01, Math.Min(weight, 1000)),
                    Height = Math.Max(.01, Math.Min(weight * (tool == 1 ? .55 : 1), 1000)),
                    StylusTip = square ? StylusTip.Rectangle : StylusTip.Ellipse,
                    IgnorePressure = tool == 1 || pen == 1,
                    FitToCurve = true
                };
                ink.Add(new Stroke(points, attributes));
            }
            page.Ink = NotebookStore.Encode(ink);
            return page;
        }

        public static byte[] WriteOutbox(List<DesktopEdit> edits, List<TabletBook> previews = null)
        {
            var data = new JavaData();
            data.Put(0x4F4E5758); data.Put(previews == null ? 1 : 2); data.Put(edits.Count);
            foreach (var edit in edits)
            {
                data.Put(edit.Base);
                data.PutBlock(WriteLibrary(edit));
                if (data.Length > MaxOutboxBytes) throw new InvalidDataException("The Windows sync batch exceeds 32 MB.");
            }
            if (previews != null)
            {
                data.Put(previews.Count);
                foreach (var book in previews) { data.PutText(book.Id); data.Put(book.Modified); }
            }
            if (data.Length > MaxOutboxBytes) throw new InvalidDataException("The Windows sync batch exceeds 32 MB.");
            return data.Bytes();
        }

        internal static byte[] WriteLibrary(DesktopEdit edit)
        {
            var book = edit.Book;
            var body = new JavaData();
            body.Put(BookMagic); body.Put(1); body.Put(book.Pages.Count); body.Put(0);
            foreach (var page in book.Pages) body.PutBlock(WritePage(page));
            var data = new JavaData();
            data.Put(LibraryMagic); data.Put(5); data.Put(1); data.PutText(book.Id);
            data.PutText(book.Id); data.PutText(book.Name); data.PutText("");
            data.PutByte(0); data.PutByte(0); data.PutText(""); data.Put(edit.Revision);
            data.PutBlock(body.Bytes());
            data.Put(0); data.Put(0); data.Put(0); data.Put(0);
            return data.Bytes();
        }

        private static byte[] WritePage(Page page)
        {
            var data = new JavaData();
            var width = (float)(page.Width * 1000 / 794);
            var height = (float)(page.Height * 1000 / 794);
            data.Put(PageMagic); data.Put(19); data.Put(unchecked((int)0xFF18243B)); data.Put(4f);
            data.Put(unchecked((int)0x59F6C13A)); data.PutByte(page.Paper); data.PutByte(0);
            data.Put(-1); data.Put(unchecked((int)0xFFC9D6EA)); data.Put(1f); data.Put(1f);
            data.Put(width); data.Put(height); data.PutByte(0); data.Put(0);
            var strokes = NotebookStore.Decode(page.Ink);
            if (strokes.Count > 100000 || strokes.Sum(stroke => (long)stroke.StylusPoints.Count) > 4000000)
                throw new InvalidDataException("A page has too many pen points to sync.");
            data.Put(strokes.Count);
            foreach (var stroke in strokes)
            {
                var a = stroke.DrawingAttributes;
                var highlighter = a.StylusTip == StylusTip.Rectangle;
                var c = a.Color;
                data.Put((c.A << 24) | (c.R << 16) | (c.G << 8) | c.B);
                data.Put((float)(a.Width * width / page.Width));
                data.PutByte(highlighter ? 1 : 0);
                data.PutByte(0); data.PutByte(0); data.PutByte(0);
                data.PutText(""); data.Put(-1); data.PutByte(0); data.PutByte(a.IgnorePressure ? 1 : 0);
                for (var i = 0; i < 7; i++) data.PutByte(0);
                data.Put(0f); data.Put(0f); data.PutByte(0);
                data.Put(1f); data.PutByte(0); data.PutByte(highlighter ? 1 : 0);
                data.Put(stroke.StylusPoints.Count);
                foreach (var p in stroke.StylusPoints)
                {
                    data.Put((float)Math.Max(0, Math.Min(1, p.X / page.Width)));
                    data.Put((float)Math.Max(0, Math.Min(1, p.Y / page.Height)));
                    data.Put(p.PressureFactor);
                }
            }
            data.Put(0); data.Put(0);
            return data.Bytes();
        }
    }

    internal sealed class JavaData
    {
        private readonly MemoryStream stream;
        public JavaData() { stream = new MemoryStream(); }
        public JavaData(byte[] bytes) { stream = new MemoryStream(bytes, false); }
        public long Length { get { return stream.Length; } }
        public byte[] Bytes() { return stream.ToArray(); }
        public int Byte()
        {
            var value = stream.ReadByte();
            if (value < 0) throw new EndOfStreamException("Incomplete tablet notebook.");
            return value;
        }
        public int Int() { return (Byte() << 24) | (Byte() << 16) | (Byte() << 8) | Byte(); }
        public long Long() { return ((long)Int() << 32) | (uint)Int(); }
        public void Expect(int value) { if (Int() != value) throw new InvalidDataException("Unsupported tablet notebook format."); }
        public int Count(int min, int max)
        {
            var count = Int();
            if (count < min || count > max) throw new InvalidDataException("Invalid tablet notebook size.");
            return count;
        }
        public void Skip(int count)
        {
            if (stream.Position + count > stream.Length) throw new EndOfStreamException("Incomplete tablet notebook.");
            stream.Position += count;
        }
        public byte[] Block(int max)
        {
            var size = Count(1, max);
            if (size > stream.Length - stream.Position) throw new EndOfStreamException("Incomplete tablet notebook.");
            var bytes = new byte[size];
            stream.Read(bytes, 0, size);
            return bytes;
        }
        public string Text()
        {
            var size = (Byte() << 8) | Byte();
            var end = stream.Position + size;
            var text = new System.Text.StringBuilder(size);
            while (stream.Position < end)
            {
                var value = Byte();
                if (value < 128) text.Append((char)value);
                else if ((value & 0xE0) == 0xC0) text.Append((char)(((value & 31) << 6) | Continuation()));
                else if ((value & 0xF0) == 0xE0) text.Append((char)(((value & 15) << 12) | (Continuation() << 6) | Continuation()));
                else throw new InvalidDataException("Invalid text in a tablet notebook.");
            }
            if (stream.Position != end) throw new InvalidDataException("Invalid text length in a tablet notebook.");
            return text.ToString();
        }
        private int Continuation()
        {
            var value = Byte();
            if ((value & 0xC0) != 0x80) throw new InvalidDataException("Invalid text in a tablet notebook.");
            return value & 63;
        }
        public float PositiveFloat()
        {
            var n = new FloatBits { Int = Int() }.Float;
            if (Single.IsInfinity(n) || Single.IsNaN(n) || n <= 0) throw new InvalidDataException("Invalid page dimension.");
            return n;
        }
        public float UnitFloat()
        {
            var n = new FloatBits { Int = Int() }.Float;
            if (!(n >= 0 && n <= 1)) throw new InvalidDataException("Invalid pen point.");
            return n;
        }
        public void PutByte(int value) { stream.WriteByte((byte)value); }
        public void Put(int n) { PutByte(n >> 24); PutByte(n >> 16); PutByte(n >> 8); PutByte(n); }
        public void Put(long n) { Put((int)(n >> 32)); Put((int)n); }
        public void Put(float n) { Put(new FloatBits { Float = n }.Int); }
        public void PutBlock(byte[] bytes) { Put(bytes.Length); stream.Write(bytes, 0, bytes.Length); }
        public void PutText(string text)
        {
            var length = text.Sum(c => c > 0 && c < 128 ? 1 : c <= 2047 ? 2 : 3);
            if (length > 65535) throw new InvalidDataException("Notebook name is too long.");
            PutByte(length >> 8); PutByte(length);
            foreach (var c in text)
            {
                if (c > 0 && c < 128) PutByte(c);
                else if (c <= 2047) { PutByte(0xC0 | (c >> 6)); PutByte(0x80 | (c & 63)); }
                else { PutByte(0xE0 | (c >> 12)); PutByte(0x80 | ((c >> 6) & 63)); PutByte(0x80 | (c & 63)); }
            }
        }
        [StructLayout(LayoutKind.Explicit)]
        private struct FloatBits
        {
            [FieldOffset(0)] public int Int;
            [FieldOffset(0)] public float Float;
        }
    }
}
