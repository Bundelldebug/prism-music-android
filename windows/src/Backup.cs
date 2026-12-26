using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;

namespace PrismPC
{
    /// <summary>
    /// B1C1: one-file backup and restore compatible with Android Prism's Backup.java (format 1 ZIP).
    /// Secrets, tokens, cookies and the override passkey are never included.
    /// </summary>
    public static class Backup
    {
        public const int Format = 1;
        const string MainEntry = "prism-backup.json";
        const string RecapEntry = "recap.json";
        const string SmartEntry = "smart.json";
        const string SharedEntry = "shared.json";
        const int MaxFile = 24 * 1024 * 1024;
        const int MaxEntries = 40000;
        const long MaxTotal = 400L * 1024 * 1024;

        static readonly Regex AssetPattern = new Regex(@"^(lyrics-own|lyrics-saved)/[0-9a-f_]{1,80}\.json$|^covers/[0-9a-z_]{1,40}\.jpg$", RegexOptions.Compiled);

        public static void Write(string outPath, string prefsJson, string recapJson, string smartJson, string sharedJson, string songsJson, IEnumerable lyrics)
        {
            string temp = outPath + ".tmp";
            if (File.Exists(temp)) File.Delete(temp);
            using (FileStream fs = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
            using (ZipArchive zip = new ZipArchive(fs, ZipArchiveMode.Create))
            {
                string mainObj = "{\"format\":" + Format
                    + ",\"platform\":\"windows\""
                    + ",\"app\":" + Json.Stringify(AppInfo.Version)
                    + ",\"made\":" + (long)(DateTime.UtcNow - new DateTime(1970, 1, 1)).TotalMilliseconds
                    + ",\"prefs\":" + (string.IsNullOrWhiteSpace(prefsJson) ? "{}" : prefsJson)
                    + ",\"songs\":" + (string.IsNullOrWhiteSpace(songsJson) ? "[]" : songsJson)
                    + "}";
                PutText(zip, MainEntry, mainObj);
                PutText(zip, RecapEntry, string.IsNullOrWhiteSpace(recapJson) ? "{}" : recapJson);
                PutText(zip, SmartEntry, string.IsNullOrWhiteSpace(smartJson) ? "[]" : smartJson);
                PutText(zip, SharedEntry, string.IsNullOrWhiteSpace(sharedJson) ? "[]" : sharedJson);
                PutLyrics(zip, lyrics);
                PutFolder(zip, Library.CustomCoverDir, "covers/", ".jpg");
            }
            if (File.Exists(outPath)) File.Delete(outPath);
            File.Move(temp, outPath);
        }

        public static Dictionary<string, object> Read(string zipPath)
        {
            string main = null, recap = null, smart = null, shared = null;
            List<string> lyrics = new List<string>();
            int coversRestored = 0;
            long total = 0;
            int count = 0;
            using (FileStream fs = new FileStream(zipPath, FileMode.Open, FileAccess.Read, FileShare.Read))
            using (ZipArchive zip = new ZipArchive(fs, ZipArchiveMode.Read))
            {
                foreach (ZipArchiveEntry entry in zip.Entries)
                {
                    if (++count > MaxEntries) throw new IOException("too many entries");
                    string name = entry.FullName.Replace('\\', '/');
                    if (name.Contains("..") || name.StartsWith("/")) continue;
                    bool isText = name == MainEntry || name == RecapEntry || name == SmartEntry || name == SharedEntry;
                    if (!isText && !AssetPattern.IsMatch(name)) continue;
                    byte[] data = ReadLimited(entry);
                    total += data.Length;
                    if (total > MaxTotal) throw new IOException("backup too large");
                    if (name == MainEntry) main = Encoding.UTF8.GetString(data);
                    else if (name == RecapEntry) recap = Encoding.UTF8.GetString(data);
                    else if (name == SmartEntry) smart = Encoding.UTF8.GetString(data);
                    else if (name == SharedEntry) shared = Encoding.UTF8.GetString(data);
                    else if (name.StartsWith("lyrics-own/")) lyrics.Add(Encoding.UTF8.GetString(data));
                    else if (name.StartsWith("covers/"))
                    {
                        string fileName = Path.GetFileName(name);
                        if (!string.IsNullOrEmpty(fileName) && Regex.IsMatch(fileName, @"^[0-9a-z_]{1,40}\.jpg$"))
                        {
                            Directory.CreateDirectory(Library.CustomCoverDir);
                            File.WriteAllBytes(Path.Combine(Library.CustomCoverDir, fileName), data);
                            coversRestored++;
                        }
                    }
                }
            }
            if (string.IsNullOrEmpty(main)) throw new IOException("not a Prism backup");
            Dictionary<string, object> mainObj = Json.Parse(main);
            int fmt = Json.Int(mainObj, "format", 0);
            if (fmt < 1) throw new IOException("not a Prism backup");
            if (fmt > Format) throw new IOException("made by a newer Prism");

            return new Dictionary<string, object>
            {
                { "ok", true },
                { "platform", Json.Str(mainObj, "platform", "android") },
                { "app", Json.Str(mainObj, "app", "") },
                { "prefs", mainObj.ContainsKey("prefs") ? mainObj["prefs"] : new Dictionary<string, object>() },
                { "songs", mainObj.ContainsKey("songs") ? mainObj["songs"] : new object[0] },
                { "recap", recap ?? "" },
                { "smart", smart ?? "" },
                { "shared", shared ?? "" },
                { "lyrics", lyrics },
                { "covers", coversRestored },
                { "coverDir", Library.CustomCoverDir }
            };
        }

        /// <summary>The user's own lyrics, one file per song, named like on the phone: SHA-256 of the song's key.</summary>
        static void PutLyrics(ZipArchive zip, IEnumerable lyrics)
        {
            if (lyrics == null) return;
            HashSet<string> written = new HashSet<string>();
            using (System.Security.Cryptography.SHA256 sha = System.Security.Cryptography.SHA256.Create())
            {
                foreach (object item in lyrics)
                {
                    Dictionary<string, object> one = item as Dictionary<string, object>;
                    string key = one == null ? "" : Json.Str(one, "key", "");
                    if (key.Length == 0 || !written.Add(key)) continue;
                    string hash = BitConverter.ToString(sha.ComputeHash(Encoding.UTF8.GetBytes(key))).Replace("-", "").ToLowerInvariant();
                    PutText(zip, "lyrics-own/" + hash + ".json", Json.Str(one, "data", "{}"));
                }
            }
        }

        static void PutText(ZipArchive zip, string name, string content)
        {
            ZipArchiveEntry e = zip.CreateEntry(name, CompressionLevel.Optimal);
            byte[] data = Encoding.UTF8.GetBytes(content ?? "");
            using (Stream s = e.Open()) s.Write(data, 0, data.Length);
        }

        static void PutFolder(ZipArchive zip, string dir, string prefix, string ext)
        {
            if (!Directory.Exists(dir)) return;
            foreach (string file in Directory.GetFiles(dir, "*" + ext))
            {
                FileInfo fi = new FileInfo(file);
                if (!fi.Exists || fi.Length == 0 || fi.Length > MaxFile) continue;
                string safeName = fi.Name.ToLowerInvariant();
                if (!Regex.IsMatch(safeName, @"^[0-9a-z_]{1,40}\.jpg$")) continue;
                ZipArchiveEntry e = zip.CreateEntry(prefix + safeName, CompressionLevel.Optimal);
                using (FileStream input = File.OpenRead(file))
                using (Stream output = e.Open()) input.CopyTo(output);
            }
        }

        static byte[] ReadLimited(ZipArchiveEntry entry)
        {
            using (Stream s = entry.Open())
            using (MemoryStream ms = new MemoryStream())
            {
                byte[] buf = new byte[16384];
                int n;
                while ((n = s.Read(buf, 0, buf.Length)) > 0)
                {
                    ms.Write(buf, 0, n);
                    if (ms.Length > MaxFile) throw new IOException("entry too large");
                }
                return ms.ToArray();
            }
        }
    }
}
