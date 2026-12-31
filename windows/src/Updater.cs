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
        const string Repo = "bundelldebug/prism-music-android";   // GitHub ignores the case; the asset check below compares in lower case
        const string LatestApi = "https://api.github.com/repos/" + Repo + "/releases/latest";
        const string AssetPath = "/" + Repo + "/releases/download/";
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
            Release release = Latest();
            return new Dictionary<string, object>
            {
                { "current", AppInfo.Version },
                { "latest", release.Version },
                { "newer", IsNewer(release.Version, AppInfo.Version) },
                { "installable", IsInstalled() && release.Url.Length > 0 && release.Sha256.Length == 64 }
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
                Release release = Latest();
                if (!IsNewer(release.Version, AppInfo.Version)) throw new ApiException("이미 최신 버전이에요");
                if (release.Url.Length == 0 || release.Sha256.Length != 64) throw new ApiException("릴리스에서 확인 가능한 설치 파일을 찾지 못했어요");
                string dir = Path.Combine(TempRoot, Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                string file = Path.Combine(dir, AssetName);
                using (HttpWebResponse resp = Open(new Uri(release.Url)))
                    SaveVerified(resp.GetResponseStream(), file, release.Size, release.Sha256, progress);
                ProcessStartInfo startInfo = new ProcessStartInfo(file,
                    "--update \"" + InstallRoot + "\" --wait " + Process.GetCurrentProcess().Id);
                startInfo.UseShellExecute = false;
                startInfo.WorkingDirectory = dir;
                Process.Start(startInfo);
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
                    foreach (string folder in Directory.GetDirectories(TempRoot))
                        try { Directory.Delete(folder, true); } catch { }
                }
                catch { }
            });
        }

        static Release Latest()
        {
            Dictionary<string, object> answer = MediaServer.NetGet(LatestApi, null, 9000);
            if (Convert.ToInt32(answer["status"]) != 200) throw new ApiException("업데이트를 확인하지 못했어요 (" + answer["status"] + ")");
            return Parse(Convert.ToString(answer["body"]));
        }

        static Release Parse(string body)
        {
            var json = new JavaScriptSerializer { MaxJsonLength = 8 * 1024 * 1024 };
            var j = json.Deserialize<Dictionary<string, object>>(body);
            Release release = new Release();
            release.Version = DisplayVersion(Text(j, "tag_name"));
            object assets;
            if (!j.TryGetValue("assets", out assets) || !(assets is IEnumerable)) return release;
            foreach (object item in (IEnumerable)assets)
            {
                var asset = item as Dictionary<string, object>;
                if (asset == null || !string.Equals(Text(asset, "name"), AssetName, StringComparison.OrdinalIgnoreCase)) continue;
                string url = Text(asset, "browser_download_url"), digest = Text(asset, "digest");
                Uri address;
                if (!Uri.TryCreate(url, UriKind.Absolute, out address) || !IsReleaseAsset(address)) continue;
                release.Url = url;
                if (digest.StartsWith("sha256:", StringComparison.OrdinalIgnoreCase)) release.Sha256 = digest.Substring(7).ToLowerInvariant();
                long size;
                if (long.TryParse(Text(asset, "size"), out size)) release.Size = size;
            }
            return release;
        }

        static string Text(Dictionary<string, object> d, string key)
        {
            object v;
            return d.TryGetValue(key, out v) && v != null ? Convert.ToString(v) : "";
        }

        /// <summary>"v9.5-A1B7" becomes "9.5 A1B7", "v9.5.31" stays numeric.</summary>
        public static string DisplayVersion(string tag)
        {
            string text = (tag ?? "").Trim().TrimStart('v', 'V').Replace('-', ' ').Replace('_', ' ');
            return Regex.Replace(text, @"^(\d+\.\d+)\.(?=[A-Za-z]\d[A-Za-z]\d$)", "$1 ").ToUpperInvariant();
        }

        /// <summary>
        /// Same order as the Android Updater: every code version (9.5 A1B7) is newer than every numeric one (9.5.31),
        /// and codes compare letter by letter. Anything unreadable is never "newer".
        /// </summary>
        public static bool IsNewer(string candidate, string current)
        {
            string left = Key(candidate), right = Key(current);
            return left != null && right != null && string.CompareOrdinal(left, right) > 0;
        }

        static string Key(string version)
        {
            Match match = Regex.Match(DisplayVersion(version), @"^(\d{1,4})\.(\d{1,4})(?:\.(\d{1,6})| ([A-Z]\d[A-Z]\d))?$");
            if (!match.Success) return null;
            string head = match.Groups[1].Value.PadLeft(4, '0') + "." + match.Groups[2].Value.PadLeft(4, '0');
            if (match.Groups[4].Success) return head + ".1." + match.Groups[4].Value;
            return head + ".0." + (match.Groups[3].Success ? match.Groups[3].Value : "0").PadLeft(6, '0');
        }

        static bool IsReleaseAsset(Uri address)
        {
            return address.Scheme == "https" && address.Host.Equals("github.com", StringComparison.OrdinalIgnoreCase)
                && address.AbsolutePath.StartsWith(AssetPath, StringComparison.OrdinalIgnoreCase);
        }

        static bool IsAssetStore(Uri address)
        {
            return address.Scheme == "https" && (address.Host.Equals("objects.githubusercontent.com", StringComparison.OrdinalIgnoreCase)
                || address.Host.Equals("release-assets.githubusercontent.com", StringComparison.OrdinalIgnoreCase));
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
                string location = resp.Headers["Location"];
                resp.Close();
                Uri next;
                if (code < 300 || code > 399 || string.IsNullOrEmpty(location) || !Uri.TryCreate(cur, location, out next)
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
                        int percent = (int)(total * 100 / size);
                        if (percent != shown && progress != null) { shown = percent; progress(percent); }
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
