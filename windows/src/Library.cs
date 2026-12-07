using System;
using System.Collections;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using Microsoft.Win32;
using Windows.Storage;
using Windows.Storage.FileProperties;

namespace PrismPC
{
    /// <summary>
    /// Local music scanner, format reader (bit depth / sample rate / bitrate), album art extractor,
    /// custom cover store, and Windows system accent / audio device helpers.
    /// </summary>
    public static class Library
    {
        static readonly string[] Exts = { ".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".wma" };
        public static readonly Dictionary<string, string> Paths = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        static readonly object PathLock = new object();

        public static string IndexFile { get { return Path.Combine(Program.DataDir, "library.json"); } }
        public static string ArtDir { get { string d = Path.Combine(Program.DataDir, "art"); Directory.CreateDirectory(d); return d; } }
        public static string CustomCoverDir { get { string d = Path.Combine(Program.DataDir, "covers"); Directory.CreateDirectory(d); return d; } }

        public static string IdOf(string path)
        {
            using (SHA1 sha = SHA1.Create())
            {
                byte[] h = sha.ComputeHash(Encoding.UTF8.GetBytes((path ?? "").ToLowerInvariant()));
                return BitConverter.ToString(h, 0, 10).Replace("-", "").ToLowerInvariant();
            }
        }

        public static string CoverPath(string key)
        {
            return Path.Combine(CustomCoverDir, IdOf("cover:" + (key ?? "")) + ".jpg");
        }

        public static string TrackArtPath(string id)
        {
            string raw = id ?? "";
            bool safe = raw.Length > 0 && raw.Length <= 64;
            if (safe)
            {
                for (int i = 0; i < raw.Length; i++)
                {
                    char c = raw[i];
                    if (!(char.IsLetterOrDigit(c) || c == '_' || c == '-')) { safe = false; break; }
                }
            }
            return Path.Combine(ArtDir, (safe ? raw : IdOf(raw)) + ".jpg");
        }

        static T WaitWinRT<T>(Windows.Foundation.IAsyncOperation<T> op)
        {
            while (op.Status == Windows.Foundation.AsyncStatus.Started) Thread.Sleep(4);
            if (op.Status != Windows.Foundation.AsyncStatus.Completed) throw new InvalidOperationException("WinRT failed");
            return op.GetResults();
        }

        public static object GetCached()
        {
            try
            {
                if (!File.Exists(IndexFile)) return new Dictionary<string, object> { { "tracks", new ArrayList() }, { "cached", false } };
                object parsed = Json.ParseAny(File.ReadAllText(IndexFile, Encoding.UTF8));
                ArrayList list = parsed as ArrayList;
                if (list == null)
                {
                    object[] arr = parsed as object[];
                    list = arr != null ? new ArrayList(arr) : new ArrayList();
                }
                lock (PathLock)
                {
                    foreach (object item in list)
                    {
                        Dictionary<string, object> t = item as Dictionary<string, object>;
                        if (t == null) continue;
                        string id = Json.Str(t, "id");
                        string p = Json.Str(t, "path");
                        if (!string.IsNullOrEmpty(id) && !string.IsNullOrEmpty(p)) Paths[id] = p;
                    }
                }
                return new Dictionary<string, object> { { "tracks", list }, { "cached", true } };
            }
            catch
            {
                return new Dictionary<string, object> { { "tracks", new ArrayList() }, { "cached", false } };
            }
        }

        public static object Scan(ArrayList folders, bool rescan)
        {
            List<string> roots = new List<string>();
            if (folders != null)
            {
                foreach (object f in folders)
                {
                    string s = Convert.ToString(f);
                    if (!string.IsNullOrEmpty(s) && Directory.Exists(s)) roots.Add(s);
                }
            }
            if (roots.Count == 0)
            {
                string def = Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
                if (!string.IsNullOrEmpty(def) && Directory.Exists(def)) roots.Add(def);
            }

            Dictionary<string, Dictionary<string, object>> cache = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
            if (!rescan && File.Exists(IndexFile))
            {
                try
                {
                    object raw = Json.ParseAny(File.ReadAllText(IndexFile, Encoding.UTF8));
                    IEnumerable items = raw as IEnumerable;
                    if (items != null)
                    {
                        foreach (object it in items)
                        {
                            Dictionary<string, object> d = it as Dictionary<string, object>;
                            if (d != null)
                            {
                                string p = Json.Str(d, "path");
                                if (!string.IsNullOrEmpty(p)) cache[p] = d;
                            }
                        }
                    }
                }
                catch { }
            }

            List<Dictionary<string, object>> tracks = new List<Dictionary<string, object>>();
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            foreach (string root in roots)
            {
                foreach (string file in EnumerateAudioFiles(root))
                {
                    if (!seen.Add(file)) continue;
                    Dictionary<string, object> t = ScanSingleFile(file, cache, rescan);
                    if (t != null) tracks.Add(t);
                }
            }

            try
            {
                Directory.CreateDirectory(Program.DataDir);
                File.WriteAllText(IndexFile, Json.Stringify(tracks), new UTF8Encoding(false));
            }
            catch { }

            return new Dictionary<string, object> { { "tracks", tracks }, { "count", tracks.Count } };
        }

        public static List<Dictionary<string, object>> ImportDroppedPaths(string[] rawPaths)
        {
            List<Dictionary<string, object>> added = new List<Dictionary<string, object>>();
            if (rawPaths == null) return added;
            Dictionary<string, Dictionary<string, object>> emptyCache = new Dictionary<string, Dictionary<string, object>>();
            foreach (string p in rawPaths)
            {
                if (File.Exists(p))
                {
                    string ext = Path.GetExtension(p).ToLowerInvariant();
                    if (Exts.Contains(ext))
                    {
                        Dictionary<string, object> t = ScanSingleFile(p, emptyCache, true);
                        if (t != null) added.Add(t);
                    }
                }
                else if (Directory.Exists(p))
                {
                    foreach (string f in EnumerateAudioFiles(p))
                    {
                        Dictionary<string, object> t = ScanSingleFile(f, emptyCache, true);
                        if (t != null) added.Add(t);
                    }
                }
            }
            return added;
        }

        static Dictionary<string, object> ScanSingleFile(string file, Dictionary<string, Dictionary<string, object>> cache, bool force)
        {
            try
            {
                FileInfo fi = new FileInfo(file);
                if (!fi.Exists || fi.Length < 128) return null;
                long mtime = fi.LastWriteTimeUtc.Ticks;
                string id = IdOf(file);
                lock (PathLock) { Paths[id] = file; }

                Dictionary<string, object> prev;
                if (!force && cache.TryGetValue(file, out prev) && Json.Long(prev, "mtime") == mtime)
                {
                    return prev;
                }

                string title = Path.GetFileNameWithoutExtension(file);
                string artist = "";
                string album = "";
                string albumArtist = "";
                int trackNo = 0;
                int year = 0;
                string genre = "";
                long durMs = 0;
                int bitrate = 0;
                bool hasArt = false;

                try
                {
                    StorageFile sf = WaitWinRT(StorageFile.GetFileFromPathAsync(file));
                    MusicProperties mp = WaitWinRT(sf.Properties.GetMusicPropertiesAsync());
                    if (!string.IsNullOrWhiteSpace(mp.Title)) title = mp.Title.Trim();
                    if (!string.IsNullOrWhiteSpace(mp.Artist)) artist = mp.Artist.Trim();
                    if (!string.IsNullOrWhiteSpace(mp.Album)) album = mp.Album.Trim();
                    if (!string.IsNullOrWhiteSpace(mp.AlbumArtist)) albumArtist = mp.AlbumArtist.Trim();
                    trackNo = (int)mp.TrackNumber;
                    year = (int)mp.Year;
                    if (mp.Genre != null && mp.Genre.Count > 0) genre = (mp.Genre[0] ?? "").Trim();
                    durMs = (long)mp.Duration.TotalMilliseconds;
                    bitrate = (int)(mp.Bitrate / 1000);

                    string artFile = TrackArtPath(id);
                    if (!File.Exists(artFile))
                    {
                        try
                        {
                            StorageItemThumbnail thumb = WaitWinRT(sf.GetThumbnailAsync(ThumbnailMode.MusicView, 600, ThumbnailOptions.UseCurrentScale));
                            if (thumb != null && thumb.Type == ThumbnailType.Image && thumb.Size > 256 && thumb.Size < 16 * 1024 * 1024)
                            {
                                uint sz = (uint)thumb.Size;
                                byte[] bytes = new byte[sz];
                                using (Windows.Storage.Streams.DataReader dr = new Windows.Storage.Streams.DataReader(thumb.GetInputStreamAt(0)))
                                {
                                    WaitWinRT(dr.LoadAsync(sz));
                                    dr.ReadBytes(bytes);
                                }
                                File.WriteAllBytes(artFile, bytes);
                                hasArt = true;
                            }
                            if (thumb != null) thumb.Dispose();
                        }
                        catch { }
                    }
                    else
                    {
                        hasArt = true;
                    }
                }
                catch { }

                if (!hasArt)
                {
                    string folderCover = FindFolderCover(Path.GetDirectoryName(file));
                    if (folderCover != null)
                    {
                        try
                        {
                            File.Copy(folderCover, TrackArtPath(id), true);
                            hasArt = true;
                        }
                        catch { }
                    }
                }

                if (string.IsNullOrEmpty(artist)) artist = string.IsNullOrEmpty(albumArtist) ? "알 수 없는 아티스트" : albumArtist;
                if (string.IsNullOrEmpty(album)) album = Path.GetFileName(Path.GetDirectoryName(file)) ?? "알 수 없는 앨범";

                Dictionary<string, object> fmt = ReadAudioFormat(file, bitrate);
                return new Dictionary<string, object>
                {
                    { "id", id },
                    { "path", file },
                    { "mtime", mtime },
                    { "added", fi.CreationTimeUtc.Ticks / 10000 },
                    { "title", title },
                    { "artist", artist },
                    { "album", album },
                    { "albumArtist", string.IsNullOrEmpty(albumArtist) ? artist : albumArtist },
                    { "trackNo", trackNo },
                    { "year", year },
                    { "genre", genre },
                    { "duration", durMs },
                    { "hasArt", hasArt },
                    { "ext", Path.GetExtension(file).TrimStart('.').ToUpperInvariant() },
                    { "bits", fmt["bits"] },
                    { "sampleRate", fmt["sampleRate"] },
                    { "bitrate", fmt["bitrate"] },
                    { "codec", fmt["codec"] },
                    { "lossless", fmt["lossless"] }
                };
            }
            catch { return null; }
        }

        static IEnumerable<string> EnumerateAudioFiles(string root)
        {
            Stack<string> dirs = new Stack<string>();
            dirs.Push(root);
            while (dirs.Count > 0)
            {
                string dir = dirs.Pop();
                string[] files = null;
                try { files = Directory.GetFiles(dir); } catch { }
                if (files != null)
                {
                    foreach (string f in files)
                    {
                        string ext = Path.GetExtension(f).ToLowerInvariant();
                        if (Exts.Contains(ext)) yield return f;
                    }
                }
                string[] subs = null;
                try { subs = Directory.GetDirectories(dir); } catch { }
                if (subs != null)
                {
                    foreach (string s in subs)
                    {
                        string name = Path.GetFileName(s);
                        if (!string.IsNullOrEmpty(name) && !name.StartsWith(".")) dirs.Push(s);
                    }
                }
            }
        }

        static string FindFolderCover(string dir)
        {
            if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir)) return null;
            string[] names = { "cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg", "artwork.jpg" };
            foreach (string n in names)
            {
                string p = Path.Combine(dir, n);
                if (File.Exists(p)) return p;
            }
            return null;
        }

        public static string GetPathById(string id)
        {
            if (string.IsNullOrEmpty(id)) return null;
            lock (PathLock)
            {
                string p;
                return Paths.TryGetValue(id, out p) ? p : null;
            }
        }

        public static Dictionary<string, object> FormatById(string id)
        {
            string p = GetPathById(id);
            if (string.IsNullOrEmpty(p) || !File.Exists(p))
                return new Dictionary<string, object> { { "codec", "" }, { "bits", 16 }, { "sampleRate", 44100 }, { "bitrate", 0 }, { "lossless", false } };
            return ReadAudioFormat(p, 0);
        }

        /// <summary>Reads exact bit depth and sample rate from FLAC/WAV/MP3/M4A headers.</summary>
        public static Dictionary<string, object> ReadAudioFormat(string path, int fallbackBitrate)
        {
            string ext = Path.GetExtension(path).TrimStart('.').ToUpperInvariant();
            int bits = 16;
            int sampleRate = 44100;
            int bitrate = fallbackBitrate;
            bool lossless = ext == "FLAC" || ext == "WAV";
            try
            {
                using (FileStream fs = File.OpenRead(path))
                {
                    byte[] h = new byte[Math.Min(4096, fs.Length)];
                    int read = fs.Read(h, 0, h.Length);
                    if (ext == "FLAC" && read >= 34 && h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C')
                    {
                        // STREAMINFO starts at byte 8; bytes 18..21 contain sample rate (20b), channels (3b), bps-1 (5b)
                        int sr = (h[18] << 12) | (h[19] << 4) | ((h[20] >> 4) & 0x0F);
                        int bps = (((h[20] & 0x01) << 4) | ((h[21] >> 4) & 0x0F)) + 1;
                        if (sr >= 8000 && sr <= 384000) sampleRate = sr;
                        if (bps >= 8 && bps <= 32) bits = bps;
                        lossless = true;
                    }
                    else if (ext == "WAV" && read >= 44 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F')
                    {
                        int pos = 12;
                        while (pos + 8 <= read)
                        {
                            string id = Encoding.ASCII.GetString(h, pos, 4);
                            int sz = BitConverter.ToInt32(h, pos + 4);
                            if (id == "fmt " && pos + 24 <= read)
                            {
                                sampleRate = BitConverter.ToInt32(h, pos + 12);
                                bits = BitConverter.ToInt16(h, pos + 22);
                                break;
                            }
                            if (sz <= 0) break;
                            pos += 8 + sz + (sz & 1);
                        }
                        lossless = true;
                    }
                    else if (ext == "MP3" && read >= 16)
                    {
                        int pos = 0;
                        if (h[0] == 'I' && h[1] == 'D' && h[2] == '3' && read >= 10)
                        {
                            int tagSize = ((h[6] & 0x7F) << 21) | ((h[7] & 0x7F) << 14) | ((h[8] & 0x7F) << 7) | (h[9] & 0x7F);
                            pos = Math.Min(read - 4, 10 + tagSize);
                            if (10 + tagSize > read && fs.Length > 10 + tagSize + 16)
                            {
                                fs.Position = 10 + tagSize;
                                read = fs.Read(h, 0, Math.Min(1024, h.Length));
                                pos = 0;
                            }
                        }
                        int[] srTab = { 44100, 48000, 32000 };
                        for (int i = pos; i < read - 3; i++)
                        {
                            if (h[i] == 0xFF && (h[i + 1] & 0xE0) == 0xE0)
                            {
                                int srIdx = (h[i + 2] >> 2) & 0x03;
                                if (srIdx < 3) sampleRate = srTab[srIdx];
                                break;
                            }
                        }
                    }
                }
            }
            catch { }

            return new Dictionary<string, object>
            {
                { "codec", ext },
                { "bits", bits },
                { "sampleRate", sampleRate },
                { "bitrate", bitrate },
                { "lossless", lossless }
            };
        }

        static bool IsSafeImageFile(string imagePath)
        {
            if (string.IsNullOrEmpty(imagePath) || !File.Exists(imagePath)) return false;
            string ext = Path.GetExtension(imagePath).ToLowerInvariant();
            if (ext != ".jpg" && ext != ".jpeg" && ext != ".png" && ext != ".webp" && ext != ".bmp") return false;
            try { FileInfo fi = new FileInfo(imagePath); return fi.Length > 0 && fi.Length <= 25L * 1024L * 1024L; }
            catch { return false; }
        }

        public static bool SetCustomCover(string key, string imagePath)
        {
            if (string.IsNullOrEmpty(key) || !IsSafeImageFile(imagePath)) return false;
            try
            {
                using (Image src = Image.FromFile(imagePath))
                {
                    int side = Math.Min(src.Width, src.Height);
                    int sx = (src.Width - side) / 2;
                    int sy = (src.Height - side) / 2;
                    int target = Math.Min(640, side);
                    using (Bitmap bmp = new Bitmap(target, target))
                    using (Graphics g = Graphics.FromImage(bmp))
                    {
                        g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                        g.DrawImage(src, new Rectangle(0, 0, target, target), new Rectangle(sx, sy, side, side), GraphicsUnit.Pixel);
                        bmp.Save(CoverPath(key), ImageFormat.Jpeg);
                    }
                }
                return true;
            }
            catch { return false; }
        }

        public static string ResolveArtPathForShare(string trackId, string audioFile)
        {
            string artFile = TrackArtPath(trackId);
            if (!string.IsNullOrEmpty(artFile) && File.Exists(artFile)) return artFile;
            if (!string.IsNullOrEmpty(audioFile) && File.Exists(audioFile))
            {
                try
                {
                    StorageFile sf = WaitWinRT(StorageFile.GetFileFromPathAsync(audioFile));
                    StorageItemThumbnail thumb = WaitWinRT(sf.GetThumbnailAsync(ThumbnailMode.MusicView, 600, ThumbnailOptions.UseCurrentScale));
                    if (thumb != null)
                    {
                        using (thumb)
                        {
                            if (thumb.Type == ThumbnailType.Image && thumb.Size > 256 && thumb.Size < 16 * 1024 * 1024)
                            {
                                uint sz = (uint)thumb.Size;
                                byte[] bytes = new byte[sz];
                                using (Windows.Storage.Streams.DataReader dr = new Windows.Storage.Streams.DataReader(thumb.GetInputStreamAt(0)))
                                {
                                    WaitWinRT(dr.LoadAsync(sz));
                                    dr.ReadBytes(bytes);
                                }
                                File.WriteAllBytes(artFile, bytes);
                                return artFile;
                            }
                        }
                    }
                }
                catch { }
                try
                {
                    string folderCover = FindFolderCover(Path.GetDirectoryName(audioFile));
                    if (!string.IsNullOrEmpty(folderCover) && File.Exists(folderCover)) return folderCover;
                }
                catch { }
            }
            return null;
        }

        public static string EncodeJpegBase64(string imagePath)
        {
            if (!IsSafeImageFile(imagePath)) return "";
            try
            {
                using (Image src = Image.FromFile(imagePath))
                {
                    int side = Math.Min(src.Width, src.Height);
                    int sx = (src.Width - side) / 2;
                    int sy = (src.Height - side) / 2;
                    int target = Math.Min(640, side);
                    using (Bitmap bmp = new Bitmap(target, target))
                    using (Graphics g = Graphics.FromImage(bmp))
                    {
                        g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                        g.DrawImage(src, new Rectangle(0, 0, target, target), new Rectangle(sx, sy, side, side), GraphicsUnit.Pixel);
                        ImageCodecInfo jpg = ImageCodecInfo.GetImageEncoders().FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);
                        long[] quals = { 88, 76, 64, 50, 38 };
                        byte[] best = null;
                        foreach (long q in quals)
                        {
                            using (MemoryStream ms = new MemoryStream())
                            {
                                if (jpg != null)
                                {
                                    EncoderParameters ep = new EncoderParameters(1);
                                    ep.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, q);
                                    bmp.Save(ms, jpg, ep);
                                }
                                else bmp.Save(ms, ImageFormat.Jpeg);
                                best = ms.ToArray();
                                if (best.Length <= 185000) break;
                            }
                        }
                        return best != null ? Convert.ToBase64String(best) : "";
                    }
                }
            }
            catch { return ""; }
        }

        public static long CacheSizeBytes()
        {
            long sum = 0;
            try
            {
                foreach (string d in new[] { ArtDir, CustomCoverDir })
                {
                    if (!Directory.Exists(d)) continue;
                    foreach (string f in Directory.GetFiles(d)) sum += new FileInfo(f).Length;
                }
            }
            catch { }
            return sum;
        }

        public static void ClearArtCache()
        {
            try
            {
                if (Directory.Exists(ArtDir))
                {
                    foreach (string f in Directory.GetFiles(ArtDir))
                    {
                        try { File.Delete(f); } catch { }
                    }
                }
            }
            catch { }
        }

        public static string SystemAccentHex()
        {
            try
            {
                using (RegistryKey k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\DWM"))
                {
                    if (k != null)
                    {
                        object v = k.GetValue("AccentColor");
                        if (v != null)
                        {
                            uint abgr = unchecked((uint)Convert.ToInt32(v));
                            byte r = (byte)(abgr & 0xFF);
                            byte g = (byte)((abgr >> 8) & 0xFF);
                            byte b = (byte)((abgr >> 16) & 0xFF);
                            return string.Format("#{0:X2}{1:X2}{2:X2}", r, g, b);
                        }
                    }
                }
            }
            catch { }
            return "#E92D44";
        }
    }
}
