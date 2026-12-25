using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace PrismPC
{
    /// <summary>
    /// Wrapper around pre-serialized JSON emitted by the Rust core (`prism_scan.dll`) so
    /// MainWindow.Reply can forward it straight to WebView2 without JavaScriptSerializer round-tripping.
    /// </summary>
    public sealed class RawJsonResult
    {
        public readonly string Json;
        public RawJsonResult(string json)
        {
            Json = string.IsNullOrEmpty(json) ? "null" : json;
        }
    }

    /// <summary>
    /// High-speed zero-dependency Rust core bridge (`prism_scan.dll`).
    /// Offloads startup cached library loading, incremental directory scanning, embedded/sidecar lyrics,
    /// ReplayGain tag extraction, LRC/YRC parsing, Korean chosung search, and BMP palette hints.
    /// Every method degrades cleanly to null/false when the DLL is absent.
    /// </summary>
    public static class NativeRust
    {
        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_read_cached_library(
            byte[] indexPtr, UIntPtr indexLen,
            out IntPtr outJsonPtr, out UIntPtr outJsonLen,
            out IntPtr outMapPtr, out UIntPtr outMapLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_scan_incremental(
            byte[] rootsPtr, UIntPtr rootsLen,
            byte[] indexPtr, UIntPtr indexLen,
            byte[] artDirPtr, UIntPtr artDirLen,
            int rescan,
            out IntPtr outJsonPtr, out UIntPtr outJsonLen,
            out IntPtr outMapPtr, out UIntPtr outMapLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_read_embedded_lyrics(
            byte[] pathPtr, UIntPtr pathLen,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_read_replaygain(
            byte[] pathPtr, UIntPtr pathLen,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_parse_lyrics(
            byte[] rawPtr, UIntPtr rawLen,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_search_tracks(
            byte[] jsonPtr, UIntPtr jsonLen,
            byte[] queryPtr, UIntPtr queryLen,
            int limit,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_extract_palette(
            byte[] imgPathPtr, UIntPtr imgPathLen,
            out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_pbkdf2_sha256(
            byte[] passPtr, UIntPtr passLen,
            byte[] saltPtr, UIntPtr saltLen,
            uint iterations,
            byte[] outPtr, UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern int prism_core_info(out IntPtr outPtr, out UIntPtr outLen);

        [DllImport("prism_scan.dll", CallingConvention = CallingConvention.Cdecl)]
        static extern void prism_free_buf(IntPtr ptr, UIntPtr len);

        static volatile bool available = true;
        static readonly object PrewarmLock = new object();
        static Task<string> prewarmTask;
        static string cachedRawLibraryJson;
        static string lastCachedIndexPath;

        public static bool Available { get { return available; } }
        public static long LastCachedLoadMs;
        public static long LastScanMs;
        public static long LastSearchMs;
        public static long LastLyricsParseMs;

        static string TakeString(IntPtr ptr, UIntPtr len)
        {
            if (ptr == IntPtr.Zero) return "";
            try
            {
                int n = (int)len.ToUInt64();
                if (n <= 0) return "";
                byte[] buf = new byte[n];
                Marshal.Copy(ptr, buf, 0, n);
                return Encoding.UTF8.GetString(buf);
            }
            finally
            {
                try { prism_free_buf(ptr, len); } catch { }
            }
        }

        static void ApplyIdPathMap(string map)
        {
            if (string.IsNullOrEmpty(map)) return;
            string[] lines = map.Split('\n');
            lock (Library.Paths)
            {
                for (int i = 0; i < lines.Length; i++)
                {
                    string line = lines[i];
                    if (string.IsNullOrEmpty(line)) continue;
                    int tab = line.IndexOf('\t');
                    if (tab <= 0 || tab + 1 >= line.Length) continue;
                    string id = line.Substring(0, tab);
                    string path = line.Substring(tab + 1).TrimEnd('\r');
                    if (id.Length > 0 && path.Length > 0) Library.Paths[id] = path;
                }
            }
        }

        public static void InvalidateCachedLibrary()
        {
            lock (PrewarmLock)
            {
                cachedRawLibraryJson = null;
                prewarmTask = null;
                lastCachedIndexPath = null;
            }
        }

        /// <summary>
        /// Starts reading library.json and populating Library.Paths in Rust concurrently with WebView2 startup.
        /// </summary>
        public static void PrewarmLibraryAsync(string indexPath)
        {
            if (!available || string.IsNullOrEmpty(indexPath)) return;
            lock (PrewarmLock)
            {
                if (prewarmTask != null && string.Equals(lastCachedIndexPath, indexPath, StringComparison.OrdinalIgnoreCase)) return;
                lastCachedIndexPath = indexPath;
                prewarmTask = Task.Run<string>(delegate
                {
                    return ReadCachedLibraryJsonDirect(indexPath);
                });
            }
        }

        public static string ReadCachedLibraryJson(string indexPath)
        {
            if (!available || string.IsNullOrEmpty(indexPath)) return null;
            Task<string> pending = null;
            lock (PrewarmLock)
            {
                if (cachedRawLibraryJson != null && string.Equals(lastCachedIndexPath, indexPath, StringComparison.OrdinalIgnoreCase))
                    return cachedRawLibraryJson;
                if (prewarmTask != null && string.Equals(lastCachedIndexPath, indexPath, StringComparison.OrdinalIgnoreCase))
                    pending = prewarmTask;
            }
            if (pending != null)
            {
                try
                {
                    string val = pending.Result;
                    if (!string.IsNullOrEmpty(val)) return val;
                }
                catch { }
            }
            return ReadCachedLibraryJsonDirect(indexPath);
        }

        static string ReadCachedLibraryJsonDirect(string indexPath)
        {
            if (!available || string.IsNullOrEmpty(indexPath)) return null;
            Stopwatch sw = Stopwatch.StartNew();
            try
            {
                byte[] idxBytes = Encoding.UTF8.GetBytes(indexPath);
                IntPtr jsonPtr, mapPtr;
                UIntPtr jsonLen, mapLen;
                int rc = prism_read_cached_library(idxBytes, (UIntPtr)idxBytes.Length, out jsonPtr, out jsonLen, out mapPtr, out mapLen);
                string json = TakeString(jsonPtr, jsonLen);
                string map = TakeString(mapPtr, mapLen);
                sw.Stop();
                LastCachedLoadMs = sw.ElapsedMilliseconds;
                if (rc != 0 || string.IsNullOrEmpty(json)) return null;
                ApplyIdPathMap(map);
                lock (PrewarmLock)
                {
                    cachedRawLibraryJson = json;
                    lastCachedIndexPath = indexPath;
                }
                return json;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static string ScanIncremental(List<string> roots, string indexPath, string artDir, bool rescan, out string rawMap)
        {
            rawMap = "";
            if (!available || roots == null || roots.Count == 0 || string.IsNullOrEmpty(indexPath)) return null;
            Stopwatch sw = Stopwatch.StartNew();
            try
            {
                byte[] rootsBytes = Encoding.UTF8.GetBytes(string.Join("\n", roots));
                byte[] idxBytes = Encoding.UTF8.GetBytes(indexPath);
                byte[] artBytes = Encoding.UTF8.GetBytes(artDir ?? "");
                IntPtr jsonPtr, mapPtr;
                UIntPtr jsonLen, mapLen;
                int rc = prism_scan_incremental(
                    rootsBytes, (UIntPtr)rootsBytes.Length,
                    idxBytes, (UIntPtr)idxBytes.Length,
                    artBytes, (UIntPtr)artBytes.Length,
                    rescan ? 1 : 0,
                    out jsonPtr, out jsonLen, out mapPtr, out mapLen);
                string json = TakeString(jsonPtr, jsonLen);
                rawMap = TakeString(mapPtr, mapLen);
                sw.Stop();
                LastScanMs = sw.ElapsedMilliseconds;
                if (rc != 0 || string.IsNullOrEmpty(json)) return null;
                ApplyIdPathMap(rawMap);
                InvalidateCachedLibrary();
                return json;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static string ReadEmbeddedLyricsJson(string path)
        {
            if (!available || string.IsNullOrEmpty(path)) return null;
            try
            {
                byte[] pBytes = Encoding.UTF8.GetBytes(path);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_read_embedded_lyrics(pBytes, (UIntPtr)pBytes.Length, out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                return rc == 0 && !string.IsNullOrEmpty(json) ? json : null;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static bool TryReadReplayGain(string path, out double? trackGain, out double? albumGain)
        {
            trackGain = null;
            albumGain = null;
            if (!available || string.IsNullOrEmpty(path)) return false;
            try
            {
                byte[] pBytes = Encoding.UTF8.GetBytes(path);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_read_replaygain(pBytes, (UIntPtr)pBytes.Length, out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                if (rc != 0 || string.IsNullOrEmpty(json)) return false;
                Dictionary<string, object> obj = Json.Parse(json);
                object tv, av;
                if (obj.TryGetValue("track", out tv) && tv != null) trackGain = Convert.ToDouble(tv);
                if (obj.TryGetValue("album", out av) && av != null) albumGain = Convert.ToDouble(av);
                return true;
            }
            catch (DllNotFoundException) { available = false; return false; }
            catch (BadImageFormatException) { available = false; return false; }
            catch (EntryPointNotFoundException) { return false; }
            catch { return false; }
        }

        public static string ParseLyricsJson(string rawLyrics)
        {
            if (!available || rawLyrics == null) return null;
            Stopwatch sw = Stopwatch.StartNew();
            try
            {
                byte[] rBytes = Encoding.UTF8.GetBytes(rawLyrics);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_parse_lyrics(rBytes, (UIntPtr)rBytes.Length, out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                sw.Stop();
                LastLyricsParseMs = sw.ElapsedMilliseconds;
                return rc == 0 && !string.IsNullOrEmpty(json) ? json : null;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static string SearchLocalJson(string indexPath, string query, int limit)
        {
            if (!available || string.IsNullOrEmpty(indexPath) || string.IsNullOrEmpty(query)) return null;
            Stopwatch sw = Stopwatch.StartNew();
            try
            {
                string libJson = File.Exists(indexPath) ? File.ReadAllText(indexPath, Encoding.UTF8) : "[]";
                byte[] jBytes = Encoding.UTF8.GetBytes(libJson);
                byte[] qBytes = Encoding.UTF8.GetBytes(query);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_search_tracks(jBytes, (UIntPtr)jBytes.Length, qBytes, (UIntPtr)qBytes.Length, limit, out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                sw.Stop();
                LastSearchMs = sw.ElapsedMilliseconds;
                return rc == 0 && !string.IsNullOrEmpty(json) ? json : null;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static string ExtractPaletteJson(string imagePath)
        {
            if (!available || string.IsNullOrEmpty(imagePath) || !File.Exists(imagePath)) return null;
            try
            {
                byte[] pBytes = Encoding.UTF8.GetBytes(imagePath);
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_extract_palette(pBytes, (UIntPtr)pBytes.Length, out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                return rc == 0 && !string.IsNullOrEmpty(json) ? json : null;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static byte[] Pbkdf2Sha256(byte[] pass, byte[] salt, int iterations, int outLen)
        {
            if (!available || iterations <= 0 || outLen <= 0) return null;
            try
            {
                byte[] p = pass ?? new byte[0];
                byte[] s = salt ?? new byte[0];
                byte[] output = new byte[outLen];
                int rc = prism_pbkdf2_sha256(p, (UIntPtr)(uint)p.Length, s, (UIntPtr)(uint)s.Length, (uint)iterations, output, (UIntPtr)(uint)output.Length);
                return rc == 0 ? output : null;
            }
            catch (DllNotFoundException) { available = false; return null; }
            catch (BadImageFormatException) { available = false; return null; }
            catch (EntryPointNotFoundException) { return null; }
            catch { return null; }
        }

        public static Dictionary<string, object> GetCoreInfo()
        {
            Dictionary<string, object> res = new Dictionary<string, object>();
            res["available"] = available;
            res["lastCachedLoadMs"] = LastCachedLoadMs;
            res["lastScanMs"] = LastScanMs;
            res["lastSearchMs"] = LastSearchMs;
            res["lastLyricsParseMs"] = LastLyricsParseMs;
            if (!available) return res;
            try
            {
                IntPtr outPtr;
                UIntPtr outLen;
                int rc = prism_core_info(out outPtr, out outLen);
                string json = TakeString(outPtr, outLen);
                if (rc == 0 && !string.IsNullOrEmpty(json))
                {
                    Dictionary<string, object> info = Json.Parse(json);
                    foreach (KeyValuePair<string, object> kv in info) res[kv.Key] = kv.Value;
                }
            }
            catch (DllNotFoundException) { available = false; res["available"] = false; }
            catch (BadImageFormatException) { available = false; res["available"] = false; }
            catch (EntryPointNotFoundException) { }
            catch { }
            return res;
        }
    }
}
