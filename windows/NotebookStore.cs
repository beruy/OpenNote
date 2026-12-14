using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.Serialization;
using System.Runtime.Serialization.Json;
using System.Windows.Ink;

namespace OpenNote.Windows
{
    [DataContract]
    internal sealed class Library
    {
        [DataMember] public int Version = 1;
        [DataMember] public List<string> Folders = new List<string>();
        [DataMember] public List<Notebook> Notes = new List<Notebook>();
        [DataMember] public string SelectedId;
        [DataMember(EmitDefaultValue = false)] public string DriveAccount;
        [DataMember(EmitDefaultValue = false)] public string DriveDevice;
        [DataMember(EmitDefaultValue = false)] public string OutboxHash;
        [DataMember(EmitDefaultValue = false)] public List<string> HiddenTabletNotes;
    }

    [DataContract]
    internal sealed class Notebook
    {
        [DataMember] public string Id = Guid.NewGuid().ToString("N");
        [DataMember] public string Name { get; set; }
        [DataMember] public string Folder = "";
        [DataMember] public int CurrentPage;
        [DataMember] public List<Page> Pages = new List<Page> { new Page() };
        [DataMember(EmitDefaultValue = false)] public long? CloudRevision;
        [DataMember(EmitDefaultValue = false)] public long? PendingRevision;
        [DataMember(EmitDefaultValue = false)] public string CloudHash, PendingHash;
        [DataMember(EmitDefaultValue = false)] public bool FromTablet;
        [DataMember(EmitDefaultValue = false)] public bool TabletPreview, PreviewPending;
        [DataMember(EmitDefaultValue = false)] public bool LocalOnly;
        public override string ToString() { return Name; }
    }

    [DataContract]
    internal sealed class Page
    {
        [DataMember] public string Ink = "";
        [DataMember] public int Paper = 2;
        [DataMember] public int Format;
        [DataMember(EmitDefaultValue = false)] public string BackgroundImage;
        [DataMember(EmitDefaultValue = false)] public int ImageWidth;
        [DataMember(EmitDefaultValue = false)] public int ImageHeight;
        [DataMember(EmitDefaultValue = false)] public double TabletWidth, TabletHeight;

        public bool HasImage { get { return !String.IsNullOrEmpty(BackgroundImage); } }
        public double Width { get { return HasImage ? ImageWidth * ImageScale : TabletWidth > 0 ? TabletWidth * .794 : Format == 1 ? 1123 : Format == 2 ? 816 : 794; } }
        public double Height { get { return HasImage ? ImageHeight * ImageScale : TabletHeight > 0 ? TabletHeight * .794 : Format == 1 ? 794 : Format == 2 ? 1056 : 1123; } }
        private double ImageScale { get { return 1123.0 / Math.Max(ImageWidth, ImageHeight); } }
    }

    internal sealed class NotebookStore
    {
        private readonly string path;
        private readonly DataContractJsonSerializer codec = new DataContractJsonSerializer(typeof(Library));

        public NotebookStore(string path) { this.path = path; }
        public string DirectoryPath { get { return Path.GetDirectoryName(path); } }

        public Library Copy(Library library)
        {
            using (var buffer = new MemoryStream())
            {
                codec.WriteObject(buffer, library);
                buffer.Position = 0;
                return (Library)codec.ReadObject(buffer);
            }
        }

        public Library Load()
        {
            if (!File.Exists(path)) return new Library();
            using (var input = File.OpenRead(path))
            {
                var library = (Library)codec.ReadObject(input);
                if (library == null || library.Version != 1 || library.Folders == null || library.Notes == null ||
                    library.Notes.Any(note => note == null || String.IsNullOrWhiteSpace(note.Id) ||
                        String.IsNullOrWhiteSpace(note.Name) || note.Pages == null || note.Pages.Count == 0 ||
                        note.CurrentPage < 0 || note.CurrentPage >= note.Pages.Count ||
                        note.Pages.Any(page => page == null || page.Paper < 0 || page.Paper > 3 || page.Format < 0 || page.Format > 2 ||
                            (page.HasImage && !PageImport.ValidSize(page.ImageWidth, page.ImageHeight)))) ||
                    library.Notes.Select(note => note.Id).Distinct().Count() != library.Notes.Count)
                    throw new InvalidDataException("Could not read the notebook library.");
                return library;
            }
        }

        public void Save(Library library)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            var temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
            try
            {
                using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    codec.WriteObject(output, library);
                    output.Flush(true);
                }
                if (File.Exists(path)) File.Replace(temp, path, path + ".bak");
                else File.Move(temp, path);
            }
            finally
            {
                if (File.Exists(temp)) File.Delete(temp);
            }
        }

        public static string Encode(StrokeCollection strokes)
        {
            if (strokes.Count == 0) return "";
            using (var stream = new MemoryStream())
            {
                strokes.Save(stream);
                return Convert.ToBase64String(stream.ToArray());
            }
        }

        public static StrokeCollection Decode(string ink)
        {
            if (String.IsNullOrEmpty(ink)) return new StrokeCollection();
            using (var stream = new MemoryStream(Convert.FromBase64String(ink)))
                return new StrokeCollection(stream);
        }
    }
}
