using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Text.RegularExpressions;
using System.Windows.Media.Imaging;

namespace OpenNote.Windows
{
    internal static class PageImport
    {
        private const int MaxPages = 1000;
        private const int MaxImageBytes = 16 * 1024 * 1024;
        private const int MaxNotebookBytes = 64 * 1024 * 1024;
        private static readonly Regex PageName = new Regex(@"\Apage-([1-9][0-9]{0,8})\.(png|jpe?g)\z",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

        public static List<Page> Read(string path)
        {
            using (var input = File.OpenRead(path))
            {
                if (input.Length > MaxNotebookBytes) throw TooLarge();
                if (String.Equals(Path.GetExtension(path), ".zip", StringComparison.OrdinalIgnoreCase))
                    return ReadArchive(input);
                return new List<Page> { ReadPage(input, input.Length, MaxImageBytes) };
            }
        }

        internal static List<Page> ReadArchive(Stream input)
        {
            using (var archive = new ZipArchive(input, ZipArchiveMode.Read))
            {
                if (archive.Entries.Count < 1 || archive.Entries.Count > MaxPages)
                    throw new InvalidDataException("The ZIP file must contain between 1 and 1,000 pages.");
                var ordered = new SortedDictionary<int, ZipArchiveEntry>();
                foreach (var entry in archive.Entries)
                {
                    var match = PageName.Match(entry.FullName);
                    if (!match.Success)
                        throw new InvalidDataException("Choose a page ZIP created by OpenNote image export.");
                    var number = Int32.Parse(match.Groups[1].Value, CultureInfo.InvariantCulture);
                    if (ordered.ContainsKey(number)) throw new InvalidDataException("The ZIP file contains a duplicate page number.");
                    ordered.Add(number, entry);
                }
                var pages = new List<Page>();
                var remaining = MaxNotebookBytes;
                foreach (var entry in ordered.Values)
                {
                    using (var image = entry.Open())
                        pages.Add(ReadPage(image, entry.Length, Math.Min(MaxImageBytes, remaining)));
                    remaining -= (int)entry.Length;
                }
                return pages;
            }
        }

        private static Page ReadPage(Stream input, long length, int limit)
        {
            if (length <= 0 || length > limit) throw TooLarge();
            var bytes = new byte[(int)length];
            var offset = 0;
            while (offset < bytes.Length)
            {
                var count = input.Read(bytes, offset, bytes.Length - offset);
                if (count == 0) throw new InvalidDataException("The page image is incomplete.");
                offset += count;
            }
            if (input.ReadByte() != -1) throw new InvalidDataException("Could not verify the page image size.");
            using (var memory = new MemoryStream(bytes))
            {
                var decoder = BitmapDecoder.Create(memory, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnDemand);
                if (!(decoder is PngBitmapDecoder) && !(decoder is JpegBitmapDecoder))
                    throw new InvalidDataException("Only PNG and JPEG pages are supported.");
                var bitmap = decoder.Frames[0];
                if (!ValidSize(bitmap.PixelWidth, bitmap.PixelHeight)) throw TooLarge();
                // Read the pixels now, so a truncated image cannot be saved as a broken page.
                var stride = (bitmap.PixelWidth * bitmap.Format.BitsPerPixel + 7) / 8;
                bitmap.CopyPixels(new byte[stride * bitmap.PixelHeight], stride, 0);
                return new Page
                {
                    Paper = 0,
                    BackgroundImage = Convert.ToBase64String(bytes),
                    ImageWidth = bitmap.PixelWidth,
                    ImageHeight = bitmap.PixelHeight
                };
            }
        }

        public static bool ValidSize(int width, int height)
        {
            return width > 0 && height > 0 && width <= 8192 && height <= 8192 && (long)width * height <= 16000000;
        }

        private static InvalidDataException TooLarge()
        {
            return new InvalidDataException("The page or ZIP is too large. Choose a smaller image export.");
        }

        public static BitmapSource Decode(Page page)
        {
            using (var memory = new MemoryStream(Convert.FromBase64String(page.BackgroundImage)))
            {
                var bitmap = BitmapFrame.Create(memory, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnLoad);
                bitmap.Freeze();
                return bitmap;
            }
        }
    }
}
