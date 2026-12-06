using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;

namespace PrismPC
{
    /// <summary>
    /// In-app update of an installed copy: reads the latest GitHub release of this repository, downloads its
    /// Prism_Setup.exe, checks size and SHA-256 against what GitHub reports for the asset and runs it with
    /// --update, which replaces the program files and starts the app again. The page can only ask for this;
    /// it never chooses the address or the file.
    /// </summary>
    public static class PcUpdater
    {
        const string LatestApi = "https://api.github.com/repos/Bundelldebug/prism-music-android/releases/latest";
        const string AssetPath = "/bundelldebug/prism-music-android/releases/download/";
        const string AssetName = "Prism_Setup.exe";
        const long MaxBytes = 64L * 1024 * 1024;
        static int busy;

        sealed class Release
        {
            public string Version = "";
            public string Url = "";
            public string Sha256 = "";
            public long Size;
        }

        public static string InstallRoot { get { return AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\'); } }

        /// <summary>True when this copy was put here by the setup program, so the setup program may replace it.</summary>
        public static bool IsInstalled()
        {
            try
            {
                string manifest = Path.Combine(InstallRoot, "install-manifest.json");
                if (!File.Exists(manifest)) return false;
                var j = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(File.ReadAllText(manifest));
                return j.ContainsKey("product") && Convert.ToString(j["product"]) == "OneUIBook" + AppInfo.Id;
            }
            catch { return false; }
        }

        public static Dictionary<string, object> Check()
        {
            Release r = Latest();
            return new Dictionary<string, object>
            {
                { "current", AppInfo.Version },
                { "latest", r.Version },
                { "newer", IsNewer(r.Version, AppInfo.Version) },
                { "installable", IsInstalled() && r.Url.Length > 0 && r.Sha256.Length == 64 }
            };
        }

        /// <summary>Downloads and starts the update. The caller closes the app when this returns.</summary>
        public static void Install(Action<int> progress)
        {
            if (Interlocked.CompareExchange(ref busy, 1, 0) != 0) throw new ApiException("이미 업데이트를 받고 있어요");
            bool started = false;
            try
            {
                if (!IsInstalled()) throw new ApiException("설치 파일로 설치한 프리즘에서만 자동 업데이트할 수 있어요");
                Release r = Latest();
                if (!IsNewer(r.Version, AppInfo.Version)) throw new ApiException("이미 최신 버전이에요");
                if (r.Url.Length == 0 || r.Sha256.Length != 64) throw new ApiException("릴리스에서 확인 가능한 설치 파일을 찾지 못했어요");
                string dir = Path.Combine(TempRoot, Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                string file = Path.Combine(dir, AssetName);
                using (HttpWebResponse resp = Open(new Uri(r.Url)))
                    SaveVerified(resp.GetResponseStream(), file, r.Size, r.Sha256, progress);
                ProcessStartInfo run = new ProcessStartInfo(file,
                    "--update \"" + InstallRoot + "\" --wait " + Process.GetCurrentProcess().Id);
                run.UseShellExecute = false;
                run.WorkingDirectory = dir;
                Process.Start(run);
                started = true;
            }
            finally
            {
                if (!started) Interlocked.Exchange(ref busy, 0);
            }
        }

        static string TempRoot { get { return Path.Combine(Path.GetTempPath(), "PrismUpdate"); } }

        /// <summary>Removes setup files left behind by earlier updates (a running one stays locked and is skipped).</summary>
        public static void CleanUp()
        {
            ThreadPool.QueueUserWorkItem(delegate
            {
                try
                {
                    Thread.Sleep(15000);
                    if (!Directory.Exists(TempRoot)) return;
                    foreach (string d in Directory.GetDirectories(TempRoot))
                        try { Directory.Delete(d, true); } catch { }
                }
                catch { }
            });
        }

        static Release Latest()
        {
            Dictionary<string, object> res = MediaServer.NetGet(LatestApi, null, 9000);
            if (Convert.ToInt32(res["status"]) != 200) throw new ApiException("업데이트를 확인하지 못했어요 (" + res["status"] + ")");
            return Parse(Convert.ToString(res["body"]));
        }

        static Release Parse(string body)
        {
            var json = new JavaScriptSerializer { MaxJsonLength = 8 * 1024 * 1024 };
            var j = json.Deserialize<Dictionary<string, object>>(body);
            Release r = new Release();
            r.Version = DisplayVersion(Text(j, "tag_name"));
            object assets;
            if (!j.TryGetValue("assets", out assets) || !(assets is IEnumerable)) return r;
            foreach (object o in (IEnumerable)assets)
            {
                var a = o as Dictionary<string, object>;
                if (a == null || !string.Equals(Text(a, "name"), AssetName, StringComparison.OrdinalIgnoreCase)) continue;
                string url = Text(a, "browser_download_url"), digest = Text(a, "digest");
                Uri u;
                if (!Uri.TryCreate(url, UriKind.Absolute, out u) || !IsReleaseAsset(u)) continue;
                r.Url = url;
                if (digest.StartsWith("sha256:", StringComparison.OrdinalIgnoreCase)) r.Sha256 = digest.Substring(7).ToLowerInvariant();
                long size;
                if (long.TryParse(Text(a, "size"), out size)) r.Size = size;
            }
            return r;
        }

        static string Text(Dictionary<string, object> d, string key)
        {
            object v;
            return d.TryGetValue(key, out v) && v != null ? Convert.ToString(v) : "";
        }

        /// <summary>"v9.5-A1B7" becomes "9.5 A1B7", "v9.5.31" stays numeric.</summary>
        public static string DisplayVersion(string tag)
        {
            string s = (tag ?? "").Trim().TrimStart('v', 'V').Replace('-', ' ').Replace('_', ' ');
            return Regex.Replace(s, @"^(\d+\.\d+)\.(?=[A-Za-z]\d[A-Za-z]\d$)", "$1 ").ToUpperInvariant();
        }

        /// <summary>
        /// Same order as the Android Updater: every code version (9.5 A1B7) is newer than every numeric one (9.5.31),
        /// and codes compare letter by letter. Anything unreadable is never "newer".
        /// </summary>
        public static bool IsNewer(string candidate, string current)
        {
            string a = Key(candidate), b = Key(current);
            return a != null && b != null && string.CompareOrdinal(a, b) > 0;
        }

        static string Key(string version)
        {
            Match m = Regex.Match(DisplayVersion(version), @"^(\d{1,4})\.(\d{1,4})(?:\.(\d{1,6})| ([A-Z]\d[A-Z]\d))?$");
            if (!m.Success) return null;
            string head = m.Groups[1].Value.PadLeft(4, '0') + "." + m.Groups[2].Value.PadLeft(4, '0');
            if (m.Groups[4].Success) return head + ".1." + m.Groups[4].Value;
            return head + ".0." + (m.Groups[3].Success ? m.Groups[3].Value : "0").PadLeft(6, '0');
        }

        static bool IsReleaseAsset(Uri u)
        {
            return u.Scheme == "https" && u.Host.Equals("github.com", StringComparison.OrdinalIgnoreCase)
                && u.AbsolutePath.StartsWith(AssetPath, StringComparison.OrdinalIgnoreCase);
        }

        static bool IsAssetStore(Uri u)
        {
            return u.Scheme == "https" && (u.Host.Equals("objects.githubusercontent.com", StringComparison.OrdinalIgnoreCase)
                || u.Host.Equals("release-assets.githubusercontent.com", StringComparison.OrdinalIgnoreCase));
        }

        static HttpWebResponse Open(Uri first)
        {
            if (!IsReleaseAsset(first)) throw new ApiException("Disallowed download address");
            Uri cur = first;
            for (int hop = 0; hop < 4; hop++)
            {
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(cur);
                req.AllowAutoRedirect = false;
                req.Timeout = 30000;
                req.ReadWriteTimeout = 30000;
                req.UserAgent = "PrismPC-Updater";
                HttpWebResponse resp = (HttpWebResponse)req.GetResponse();
                int code = (int)resp.StatusCode;
                if (code == 200) return resp;
                string loc = resp.Headers["Location"];
                resp.Close();
                Uri next;
                if (code < 300 || code > 399 || string.IsNullOrEmpty(loc) || !Uri.TryCreate(cur, loc, out next)
                    || !(IsAssetStore(next) || IsReleaseAsset(next)))
                    throw new ApiException("업데이트 파일을 받지 못했어요 (" + code + ")");
                cur = next;
            }
            throw new ApiException("Too many redirects");
        }

        /// <summary>Writes the stream to a file and keeps it only if its length and SHA-256 are the announced ones.</summary>
        static void SaveVerified(Stream source, string file, long size, string sha256, Action<int> progress)
        {
            bool good = false;
            try
            {
                if (size <= 0 || size > MaxBytes) throw new ApiException("설치 파일 크기가 올바르지 않아요");
                long total = 0;
                int shown = -1;
                using (source)
                using (FileStream output = new FileStream(file, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                using (SHA256 sha = SHA256.Create())
                {
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = source.Read(buffer, 0, buffer.Length)) > 0)
                    {
                        total += n;
                        if (total > size) throw new ApiException("설치 파일 크기가 릴리스 정보와 달라요");
                        output.Write(buffer, 0, n);
                        sha.TransformBlock(buffer, 0, n, null, 0);
                        int pct = (int)(total * 100 / size);
                        if (pct != shown && progress != null) { shown = pct; progress(pct); }
                    }
                    sha.TransformFinalBlock(buffer, 0, 0);
                    StringBuilder hex = new StringBuilder(64);
                    foreach (byte b in sha.Hash) hex.Append(b.ToString("x2"));
                    if (total != size || !string.Equals(hex.ToString(), sha256, StringComparison.OrdinalIgnoreCase))
                        throw new ApiException("설치 파일 검증에 실패했어요. 설치하지 않았어요");
                }
                good = true;
            }
            finally
            {
                if (!good) try { File.Delete(file); } catch { }
            }
        }
    }
}
