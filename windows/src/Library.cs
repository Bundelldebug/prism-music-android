using System;
using System.Collections;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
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
        public static IEnumerable<string> AudioExtensions { get { return Exts; } }
        public static bool IsAudioFile(string path) { return Exts.Contains(Path.GetExtension(path).ToLowerInvariant()); }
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
                byte[] hash = sha.ComputeHash(Encoding.UTF8.GetBytes((path ?? "").ToLowerInvariant()));
                return BitConverter.ToString(hash, 0, 10).Replace("-", "").ToLowerInvariant();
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

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_scan_batch(
            byte[] pathsPtr, UIntPtr pathsLen,
            byte[] artDirPtr, UIntPtr artDirLen,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern void prism_free_buf(IntPtr ptr, UIntPtr len);

        static volatile bool rustScannerAvailable = true;

        static List<Dictionary<string, object>> ScanBatchWithRust(List<string> files)
        {
            if (!rustScannerAvailable || files == null || files.Count == 0) return null;
            try
            {
                byte[] pathsBytes = Encoding.UTF8.GetBytes(string.Join("\n", files));
                byte[] artDirBytes = Encoding.UTF8.GetBytes(ArtDir);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_scan_batch(pathsBytes, (UIntPtr)pathsBytes.Length, artDirBytes, (UIntPtr)artDirBytes.Length, out outPtr, out outLen);
                if (rc != 0 || outPtr == IntPtr.Zero) return null;
                try
                {
                    int len = (int)outLen.ToUInt64();
                    byte[] raw = new byte[len];
                    Marshal.Copy(outPtr, raw, 0, len);
                    string json = Encoding.UTF8.GetString(raw);
                    IEnumerable parsed = Json.ParseAny(json) as IEnumerable;
                    if (parsed == null) return null;
                    List<Dictionary<string, object>> results = new List<Dictionary<string, object>>(files.Count);
                    foreach (object item in parsed)
                    {
                        Dictionary<string, object> d = item as Dictionary<string, object>;
                        if (d != null) results.Add(d);
                    }
                    return results;
                }
                finally
                {
                    prism_free_buf(outPtr, outLen);
                }
            }
            catch (DllNotFoundException) { rustScannerAvailable = false; return null; }
            catch (BadImageFormatException) { rustScannerAvailable = false; return null; }
            catch { return null; }
        }

        static T WaitWinRT<T>(Windows.Foundation.IAsyncOperation<T> op)
        {
            if (op.Status == Windows.Foundation.AsyncStatus.Started)
            {
                using (ManualResetEventSlim done = new ManualResetEventSlim(false))
                {
                    op.Completed = delegate { try { done.Set(); } catch { } };
                    if (op.Status == Windows.Foundation.AsyncStatus.Started) done.Wait();
                }
            }
            if (op.Status != Windows.Foundation.AsyncStatus.Completed) throw new InvalidOperationException("WinRT failed");
            return op.GetResults();
        }

        public static object GetCachedRaw()
        {
            string rustJson = NativeRust.ReadCachedLibraryJson(IndexFile);
            if (!string.IsNullOrEmpty(rustJson)) return new RawJsonResult(rustJson);
            return GetCached();
        }

        public static object ScanRaw(ArrayList folders, bool rescan)
        {
            List<string> roots = ListMusicRoots(folders);
            string rawMap;
            string rustJson = NativeRust.ScanIncremental(roots, IndexFile, ArtDir, rescan, out rawMap);
            if (!string.IsNullOrEmpty(rustJson))
            {
                if (rustJson.Contains("\"winrt\":[]"))
                {
                    return new RawJsonResult(rustJson);
                }
                try
                {
                    Dictionary<string, object> parsed = Json.Parse(rustJson);
                    ArrayList winrt = Json.Arr(parsed, "winrt");
                    ArrayList tracks = Json.Arr(parsed, "tracks");
                    if (tracks != null && winrt != null)
                    {
                        Dictionary<string, Dictionary<string, object>> emptyCache = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
                        foreach (object item in winrt)
                        {
                            string fp = Convert.ToString(item);
                            if (string.IsNullOrEmpty(fp)) continue;
                            Dictionary<string, object> fb = ScanSingleFile(fp, emptyCache, true);
                            if (fb != null) tracks.Add(fb);
                        }
                        try
                        {
                            Directory.CreateDirectory(Program.DataDir);
                            string tmp = IndexFile + ".tmp";
                            File.WriteAllText(tmp, Json.Stringify(tracks), new UTF8Encoding(false));
                            if (File.Exists(IndexFile)) File.Replace(tmp, IndexFile, null);
                            else File.Move(tmp, IndexFile);
                            NativeRust.InvalidateCachedLibrary();
                        }
                        catch { }
                        return new Dictionary<string, object> { { "tracks", tracks }, { "count", tracks.Count } };
                    }
                }
                catch { }
            }
            return Scan(folders, rescan);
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
                        Dictionary<string, object> track = item as Dictionary<string, object>;
                        if (track == null) continue;
                        string id = Json.Str(track, "id");
                        string path = Json.Str(track, "path");
                        if (!string.IsNullOrEmpty(id) && !string.IsNullOrEmpty(path)) Paths[id] = path;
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
            List<string> roots = ListMusicRoots(folders);
            Dictionary<string, Dictionary<string, object>> cache = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
            if (!rescan && File.Exists(IndexFile)) LoadIndex(cache);

            List<Dictionary<string, object>> tracks = new List<Dictionary<string, object>>();
            List<string> toScan = new List<string>();
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            bool dirty = rescan;
            foreach (string root in roots)
            {
                foreach (string file in EnumerateAudioFiles(root))
                {
                    if (!seen.Add(file)) continue;
                    if (!rescan)
                    {
                        Dictionary<string, object> cached;
                        if (cache.TryGetValue(file, out cached))
                        {
                            try
                            {
                                FileInfo fi = new FileInfo(file);
                                if (fi.Exists && fi.Length >= 128 && Json.Long(cached, "mtime") == fi.LastWriteTimeUtc.Ticks && cached.ContainsKey("disc"))
                                {
                                    string cid = Json.Str(cached, "id");
                                    if (string.IsNullOrEmpty(cid)) cid = IdOf(file);
                                    lock (PathLock) { Paths[cid] = file; }
                                    if (!cached.ContainsKey("rgTrack")) { AddGains(cached, file); dirty = true; }
                                    tracks.Add(cached);
                                    continue;
                                }
                            }
                            catch { }
                        }
                    }
                    toScan.Add(file);
                }
            }
            if (seen.Count != cache.Count) dirty = true;

            if (toScan.Count > 0)
            {
                dirty = true;
                List<Dictionary<string, object>> rustTracks = ScanBatchWithRust(toScan);
                if (rustTracks != null)
                {
                    HashSet<string> handled = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    foreach (Dictionary<string, object> rt in rustTracks)
                    {
                        string fp = Json.Str(rt, "path");
                        string id = Json.Str(rt, "id");
                        bool needWinrt = Json.Bool(rt, "needWinrt", false);
                        rt.Remove("needWinrt");
                        if (!string.IsNullOrEmpty(fp)) handled.Add(fp);
                        if (needWinrt && !string.IsNullOrEmpty(fp))
                        {
                            Dictionary<string, object> fb = ScanSingleFile(fp, cache, true);
                            if (fb != null) tracks.Add(fb);
                            continue;
                        }
                        if (!string.IsNullOrEmpty(id) && !string.IsNullOrEmpty(fp))
                        {
                            lock (PathLock) { Paths[id] = fp; }
                        }
                        tracks.Add(rt);
                    }
                    foreach (string fp in toScan)
                    {
                        if (handled.Contains(fp)) continue;
                        Dictionary<string, object> fb = ScanSingleFile(fp, cache, true);
                        if (fb != null) tracks.Add(fb);
                    }
                }
                else
                {
                    Dictionary<string, Dictionary<string, object>> emptyCache = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
                    foreach (string fp in toScan)
                    {
                        Dictionary<string, object> track = ScanSingleFile(fp, emptyCache, true);
                        if (track != null) tracks.Add(track);
                    }
                }
            }

            if (dirty || !File.Exists(IndexFile))
            {
                try
                {
                    Directory.CreateDirectory(Program.DataDir);
                    File.WriteAllText(IndexFile, Json.Stringify(tracks), new UTF8Encoding(false));
                    NativeRust.InvalidateCachedLibrary();
                }
                catch { }
            }

            return new Dictionary<string, object> { { "tracks", tracks }, { "count", tracks.Count } };
        }

        /// <summary>The folders the user chose that still exist, or else the Windows music folder.</summary>
        static List<string> ListMusicRoots(ArrayList folders)
        {
            List<string> roots = new List<string>();
            if (folders != null)
            {
                foreach (object item in folders)
                {
                    string folder = Convert.ToString(item);
                    if (!string.IsNullOrEmpty(folder) && Directory.Exists(folder)) roots.Add(folder);
                }
            }
            if (roots.Count > 0) return roots;
            string musicFolder = Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
            if (!string.IsNullOrEmpty(musicFolder) && Directory.Exists(musicFolder)) roots.Add(musicFolder);
            return roots;
        }

        /// <summary>Tracks found by the last scan, by file path.</summary>
        static void LoadIndex(Dictionary<string, Dictionary<string, object>> cache)
        {
            try
            {
                IEnumerable items = Json.ParseAny(File.ReadAllText(IndexFile, Encoding.UTF8)) as IEnumerable;
                if (items == null) return;
                foreach (object item in items)
                {
                    Dictionary<string, object> track = item as Dictionary<string, object>;
                    if (track == null) continue;
                    string path = Json.Str(track, "path");
                    if (!string.IsNullOrEmpty(path)) cache[path] = track;
                }
            }
            catch { }
        }

        public static List<Dictionary<string, object>> ImportDroppedPaths(string[] rawPaths)
        {
            List<Dictionary<string, object>> added = new List<Dictionary<string, object>>();
            if (rawPaths == null) return added;
            Dictionary<string, Dictionary<string, object>> emptyCache = new Dictionary<string, Dictionary<string, object>>();
            foreach (string path in rawPaths)
            {
                if (File.Exists(path))
                {
                    string ext = Path.GetExtension(path).ToLowerInvariant();
                    if (Exts.Contains(ext))
                    {
                        Dictionary<string, object> track = ScanSingleFile(path, emptyCache, true);
                        if (track != null) added.Add(track);
                    }
                }
                else if (Directory.Exists(path))
                {
                    foreach (string file in EnumerateAudioFiles(path))
                    {
                        Dictionary<string, object> track = ScanSingleFile(file, emptyCache, true);
                        if (track != null) added.Add(track);
                    }
                }
            }
            return added;
        }

        sealed class TrackTags
        {
            public string Title, Artist = "", Album = "", AlbumArtist = "", Genre = "";
            public int TrackNo, Disc, Year, Bitrate;
            public long DurationMs;
            public bool HasArt;
        }

        static Dictionary<string, object> ScanSingleFile(string file, Dictionary<string, Dictionary<string, object>> cache, bool force)
        {
            try
            {
                FileInfo info = new FileInfo(file);
                if (!info.Exists || info.Length < 128) return null;
                long modified = info.LastWriteTimeUtc.Ticks;
                string id = IdOf(file);
                lock (PathLock) { Paths[id] = file; }

                Dictionary<string, object> cached;
                if (!force && cache.TryGetValue(file, out cached) && Json.Long(cached, "mtime") == modified && cached.ContainsKey("disc"))
                {
                    // library files written before 9.5 B1B8 do not have the loudness values yet
                    if (!cached.ContainsKey("rgTrack")) AddGains(cached, file);
                    return cached;
                }

                TrackTags tags = new TrackTags { Title = Path.GetFileNameWithoutExtension(file) };
                try { ReadTags(file, TrackArtPath(id), tags); } catch { }
                if (!tags.HasArt) UseFolderCover(file, TrackArtPath(id), tags);
                if (string.IsNullOrEmpty(tags.Artist)) tags.Artist = string.IsNullOrEmpty(tags.AlbumArtist) ? "알 수 없는 아티스트" : tags.AlbumArtist;
                if (string.IsNullOrEmpty(tags.Album)) tags.Album = Path.GetFileName(Path.GetDirectoryName(file)) ?? "알 수 없는 앨범";
                return DescribeTrack(file, id, info, modified, tags);
            }
            catch { return null; }
        }

        /// <summary>Reads what Windows knows about the song; values read before a failure are kept.</summary>
        static void ReadTags(string file, string artFile, TrackTags tags)
        {
            StorageFile storageFile = WaitWinRT(StorageFile.GetFileFromPathAsync(file));
            MusicProperties music = WaitWinRT(storageFile.Properties.GetMusicPropertiesAsync());
            if (!string.IsNullOrWhiteSpace(music.Title)) tags.Title = music.Title.Trim();
            if (!string.IsNullOrWhiteSpace(music.Artist)) tags.Artist = music.Artist.Trim();
            if (!string.IsNullOrWhiteSpace(music.Album)) tags.Album = music.Album.Trim();
            if (!string.IsNullOrWhiteSpace(music.AlbumArtist)) tags.AlbumArtist = music.AlbumArtist.Trim();
            tags.TrackNo = (int)music.TrackNumber;
            tags.Year = (int)music.Year;
            tags.Disc = ReadDisc(music);
            if (music.Genre != null && music.Genre.Count > 0) tags.Genre = (music.Genre[0] ?? "").Trim();
            tags.DurationMs = (long)music.Duration.TotalMilliseconds;
            tags.Bitrate = (int)(music.Bitrate / 1000);

            if (File.Exists(artFile)) tags.HasArt = true;
            else
            {
                try { SaveThumbnail(storageFile, artFile, tags); } catch { }
            }
        }

        /// <summary>0 when the file does not say.</summary>
        static int ReadDisc(MusicProperties music)
        {
            try
            {
                const string name = "System.Music.DiscNumber";
                IDictionary<string, object> found = WaitWinRT(music.RetrievePropertiesAsync(new[] { name }));
                object value;
                return found != null && found.TryGetValue(name, out value) && value != null ? Convert.ToInt32(value) : 0;
            }
            catch { return 0; }
        }

        static void SaveThumbnail(StorageFile storageFile, string artFile, TrackTags tags)
        {
            StorageItemThumbnail thumb = WaitWinRT(storageFile.GetThumbnailAsync(ThumbnailMode.MusicView, 600, ThumbnailOptions.UseCurrentScale));
            if (thumb != null && thumb.Type == ThumbnailType.Image && thumb.Size > 256 && thumb.Size < 16 * 1024 * 1024)
            {
                uint size = (uint)thumb.Size;
                byte[] bytes = new byte[size];
                using (Windows.Storage.Streams.DataReader reader = new Windows.Storage.Streams.DataReader(thumb.GetInputStreamAt(0)))
                {
                    WaitWinRT(reader.LoadAsync(size));
                    reader.ReadBytes(bytes);
                }
                File.WriteAllBytes(artFile, bytes);
                tags.HasArt = true;
            }
            if (thumb != null) thumb.Dispose();
        }

        static void UseFolderCover(string file, string artFile, TrackTags tags)
        {
            string folderCover = FindFolderCover(Path.GetDirectoryName(file));
            if (folderCover == null) return;
            try
            {
                File.Copy(folderCover, artFile, true);
                tags.HasArt = true;
            }
            catch { }
        }

        static Dictionary<string, object> DescribeTrack(string file, string id, FileInfo info, long modified, TrackTags tags)
        {
            Dictionary<string, object> format = ReadAudioFormat(file, tags.Bitrate);
            Dictionary<string, object> track = new Dictionary<string, object>
            {
                { "id", id },
                { "path", file },
                { "mtime", modified },
                { "added", info.CreationTimeUtc.Ticks / 10000 },
                { "title", tags.Title },
                { "artist", tags.Artist },
                { "album", tags.Album },
                { "albumArtist", string.IsNullOrEmpty(tags.AlbumArtist) ? tags.Artist : tags.AlbumArtist },
                { "trackNo", tags.TrackNo },
                { "disc", tags.Disc },
                { "year", tags.Year },
                { "genre", tags.Genre },
                { "duration", tags.DurationMs },
                { "hasArt", tags.HasArt },
                { "ext", Path.GetExtension(file).TrimStart('.').ToUpperInvariant() },
                { "bits", format["bits"] },
                { "sampleRate", format["sampleRate"] },
                { "bitrate", format["bitrate"] },
                { "codec", format["codec"] },
                { "lossless", format["lossless"] }
            };
            AddGains(track, file);
            return track;
        }

        /// <summary>ReplayGain values in dB, null where the file has none.</summary>
        static void AddGains(Dictionary<string, object> track, string file)
        {
            ReplayGain.Tags gains = ReplayGain.Read(file);
            track["rgTrack"] = gains.Track;
            track["rgAlbum"] = gains.Album;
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
                    foreach (string file in files)
                    {
                        string ext = Path.GetExtension(file).ToLowerInvariant();
                        if (Exts.Contains(ext)) yield return file;
                    }
                }
                string[] subFolders = null;
                try { subFolders = Directory.GetDirectories(dir); } catch { }
                if (subFolders != null)
                {
                    foreach (string subFolder in subFolders)
                    {
                        string name = Path.GetFileName(subFolder);
                        if (!string.IsNullOrEmpty(name) && !name.StartsWith(".")) dirs.Push(subFolder);
                    }
                }
            }
        }

        static string FindFolderCover(string dir)
        {
            if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir)) return null;
            string[] names = { "cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg", "artwork.jpg" };
            foreach (string name in names)
            {
                string path = Path.Combine(dir, name);
                if (File.Exists(path)) return path;
            }
            return null;
        }

        public static string GetPathById(string id)
        {
            if (string.IsNullOrEmpty(id)) return null;
            lock (PathLock)
            {
                string path;
                return Paths.TryGetValue(id, out path) ? path : null;
            }
        }

        public static Dictionary<string, object> FormatById(string id)
        {
            string path = GetPathById(id);
            if (string.IsNullOrEmpty(path) || !File.Exists(path))
                return new Dictionary<string, object> { { "codec", "" }, { "bits", 0 }, { "sampleRate", 0 }, { "bitrate", 0 }, { "lossless", false } };
            return ReadAudioFormat(path, 0);
        }

        sealed class AudioFormat
        {
            public int Bits, SampleRate;   // 0: the file does not say
            public bool Lossless;
        }

        /// <summary>Reads exact bit depth and sample rate from FLAC/WAV/MP3/M4A headers.</summary>
        public static Dictionary<string, object> ReadAudioFormat(string path, int fallbackBitrate)
        {
            string ext = Path.GetExtension(path).TrimStart('.').ToUpperInvariant();
            AudioFormat format = new AudioFormat { Lossless = ext == "FLAC" || ext == "WAV" };
            try
            {
                using (FileStream stream = File.OpenRead(path))
                {
                    byte[] head = new byte[Math.Min(4096, stream.Length)];
                    int length = stream.Read(head, 0, head.Length);
                    if (ext == "FLAC" && length >= 34 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') ReadFlacHeader(head, format);
                    else if (ext == "WAV" && length >= 44 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F') ReadWavHeader(head, length, format);
                    else if (ext == "MP3" && length >= 16) ReadMp3Header(stream, head, length, format);
                }
            }
            catch { }

            return new Dictionary<string, object>
            {
                { "codec", ext },
                { "bits", format.Bits },
                { "sampleRate", format.SampleRate },
                { "bitrate", fallbackBitrate },
                { "lossless", format.Lossless }
            };
        }

        static void ReadFlacHeader(byte[] head, AudioFormat format)
        {
            // STREAMINFO starts at byte 8; bytes 18..21 contain sample rate (20b), channels (3b), bps-1 (5b)
            int sampleRate = (head[18] << 12) | (head[19] << 4) | ((head[20] >> 4) & 0x0F);
            int bits = (((head[20] & 0x01) << 4) | ((head[21] >> 4) & 0x0F)) + 1;
            if (sampleRate >= 8000 && sampleRate <= 384000) format.SampleRate = sampleRate;
            if (bits >= 8 && bits <= 32) format.Bits = bits;
        }

        static void ReadWavHeader(byte[] head, int length, AudioFormat format)
        {
            int pos = 12;
            while (pos + 8 <= length)
            {
                string chunkId = Encoding.ASCII.GetString(head, pos, 4);
                int chunkSize = BitConverter.ToInt32(head, pos + 4);
                if (chunkId == "fmt " && pos + 24 <= length)
                {
                    format.SampleRate = BitConverter.ToInt32(head, pos + 12);
                    format.Bits = BitConverter.ToInt16(head, pos + 22);
                    break;
                }
                if (chunkSize <= 0) break;
                pos += 8 + chunkSize + (chunkSize & 1);
            }
        }

        static void ReadMp3Header(FileStream stream, byte[] head, int length, AudioFormat format)
        {
            int pos = 0;
            if (head[0] == 'I' && head[1] == 'D' && head[2] == '3')
            {
                int tagSize = ((head[6] & 0x7F) << 21) | ((head[7] & 0x7F) << 14) | ((head[8] & 0x7F) << 7) | (head[9] & 0x7F);
                pos = Math.Min(length - 4, 10 + tagSize);
                if (10 + tagSize > length && stream.Length > 10 + tagSize + 16)
                {
                    stream.Position = 10 + tagSize;
                    length = stream.Read(head, 0, Math.Min(1024, head.Length));
                    pos = 0;
                }
            }
            int[] sampleRates = { 44100, 48000, 32000 };   // MPEG 1; MPEG 2 has half of these, MPEG 2.5 a quarter
            for (int i = pos; i < length - 3; i++)
            {
                if (head[i] != 0xFF || (head[i + 1] & 0xE0) != 0xE0) continue;
                int rateIndex = (head[i + 2] >> 2) & 0x03, mpeg = (head[i + 1] >> 3) & 0x03;
                if (rateIndex < 3 && mpeg != 1) format.SampleRate = sampleRates[rateIndex] / (mpeg == 3 ? 1 : mpeg == 2 ? 2 : 4);
                break;
            }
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
                using (Image image = Image.FromFile(imagePath))
                {
                    int side = Math.Min(image.Width, image.Height);
                    int cropLeft = (image.Width - side) / 2;
                    int cropTop = (image.Height - side) / 2;
                    int target = Math.Min(640, side);
                    using (Bitmap bitmap = new Bitmap(target, target))
                    using (Graphics graphics = Graphics.FromImage(bitmap))
                    {
                        graphics.InterpolationMode = InterpolationMode.HighQualityBicubic;
                        graphics.DrawImage(image, new Rectangle(0, 0, target, target), new Rectangle(cropLeft, cropTop, side, side), GraphicsUnit.Pixel);
                        bitmap.Save(CoverPath(key), ImageFormat.Jpeg);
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
                    StorageFile storageFile = WaitWinRT(StorageFile.GetFileFromPathAsync(audioFile));
                    StorageItemThumbnail thumb = WaitWinRT(storageFile.GetThumbnailAsync(ThumbnailMode.MusicView, 600, ThumbnailOptions.UseCurrentScale));
                    if (thumb != null)
                    {
                        using (thumb)
                        {
                            if (thumb.Type == ThumbnailType.Image && thumb.Size > 256 && thumb.Size < 16 * 1024 * 1024)
                            {
                                uint size = (uint)thumb.Size;
                                byte[] bytes = new byte[size];
                                using (Windows.Storage.Streams.DataReader reader = new Windows.Storage.Streams.DataReader(thumb.GetInputStreamAt(0)))
                                {
                                    WaitWinRT(reader.LoadAsync(size));
                                    reader.ReadBytes(bytes);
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
                using (Image image = Image.FromFile(imagePath))
                {
                    int side = Math.Min(image.Width, image.Height);
                    int cropLeft = (image.Width - side) / 2;
                    int cropTop = (image.Height - side) / 2;
                    int target = Math.Min(640, side);
                    using (Bitmap bitmap = new Bitmap(target, target))
                    using (Graphics graphics = Graphics.FromImage(bitmap))
                    {
                        graphics.InterpolationMode = InterpolationMode.HighQualityBicubic;
                        graphics.DrawImage(image, new Rectangle(0, 0, target, target), new Rectangle(cropLeft, cropTop, side, side), GraphicsUnit.Pixel);
                        ImageCodecInfo jpegCodec = ImageCodecInfo.GetImageEncoders().FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);
                        long[] qualities = { 88, 76, 64, 50, 38 };
                        byte[] best = null;
                        foreach (long quality in qualities)
                        {
                            using (MemoryStream ms = new MemoryStream())
                            {
                                if (jpegCodec != null)
                                {
                                    EncoderParameters parameters = new EncoderParameters(1);
                                    parameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
                                    bitmap.Save(ms, jpegCodec, parameters);
                                }
                                else bitmap.Save(ms, ImageFormat.Jpeg);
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
            long total = 0;
            try
            {
                foreach (string folder in new[] { ArtDir })   // the user's own covers are no cache
                {
                    if (!Directory.Exists(folder)) continue;
                    foreach (string file in Directory.GetFiles(folder)) total += new FileInfo(file).Length;
                }
            }
            catch { }
            return total;
        }

        public static void ClearArtCache()
        {
            try
            {
                if (Directory.Exists(ArtDir))
                {
                    foreach (string file in Directory.GetFiles(ArtDir))
                    {
                        try { File.Delete(file); } catch { }
                    }
                }
            }
            catch { }
        }

        public static string SystemAccentHex()
        {
            try
            {
                using (RegistryKey key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\DWM"))
                {
                    if (key != null)
                    {
                        object value = key.GetValue("AccentColor");
                        if (value != null)
                        {
                            uint abgr = unchecked((uint)Convert.ToInt32(value));
                            byte red = (byte)(abgr & 0xFF);
                            byte green = (byte)((abgr >> 8) & 0xFF);
                            byte blue = (byte)((abgr >> 16) & 0xFF);
                            return string.Format("#{0:X2}{1:X2}{2:X2}", red, green, blue);
                        }
                    }
                }
            }
            catch { }
            return "#E92D44";
        }
    }
}
