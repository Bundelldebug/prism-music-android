using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;

namespace PrismPC
{
    /// <summary>
    /// Loopback HTTP media & OAuth server (127.0.0.1:43821) + allowlisted HTTPS API clients
    /// for Spotify, YouTube Music InnerTube (WEB_REMIX + SAPISIDHASH), Lyrics (7 providers), and GitHub Releases.
    /// </summary>
    public static class MediaServer
    {
        public static int Port = 43821;
        public static string SessionToken = "";
        static TcpListener listener;
        static volatile bool running;
        static readonly object AuthLock = new object();
        static string authCode, authState, authError;
        static bool authArmed;
        static string expectedAuthState = "";
        public static Action OnAuthCallback;

        static readonly HashSet<string> AllowedGetHosts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "lrclib.net",
            "music.163.com",
            "interface.music.163.com",
            "c.y.qq.com",
            "u.y.qq.com",
            "krcs.kugou.com",
            "lyrics.kugou.com",
            "api-lyrics.simpmusic.org",
            "api.lyrics.ovh",
            "api.musixmatch.com",
            "namu.wiki",
            "rest.bandsintown.com",
            "api.github.com",
            // B1A1 lyrics sources (BitChord set)
            "lrc.red",
            "lyrics-api.binimum.org",
            "lyrics-api.boidu.dev",
            "unison.boidu.dev",
            "lyricsplus.prjktla.my.id",
            "lyricsplus.atomix.one",
            "lyricsplus.binimum.org",
            "lyricsplus.prjktla.workers.dev",
            "lyricsplus-seven.vercel.app",
            "lyrics-plus-backend.vercel.app",
            "genius.com"
        };

        /** BiniLyrics hands back TTML links on its own hosts: any subdomain of these is allowed too. */
        static readonly string[] AllowedGetSuffixes = { ".binimum.org", ".boidu.dev" };

        static bool IsAllowedGetHost(string host)
        {
            if (string.IsNullOrEmpty(host)) return false;
            if (AllowedGetHosts.Contains(host)) return true;
            foreach (string suffix in AllowedGetSuffixes)
                if (host.EndsWith(suffix, StringComparison.OrdinalIgnoreCase)) return true;
            return false;
        }

        static MediaServer()
        {
            try { ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12 | (SecurityProtocolType)12288; }
            catch { try { ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12; } catch { } }
        }

        static string NewHexToken(int byteCount)
        {
            byte[] random = new byte[byteCount];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(random);
            return BitConverter.ToString(random).Replace("-", "").ToLowerInvariant();
        }

        static bool ConstantTimeEquals(string a, string b)
        {
            if (a == null || b == null) return false;
            byte[] left = Encoding.UTF8.GetBytes(a);
            byte[] right = Encoding.UTF8.GetBytes(b);
            int diff = left.Length ^ right.Length;
            int len = Math.Min(left.Length, right.Length);
            for (int i = 0; i < len; i++) diff |= left[i] ^ right[i];
            return diff == 0;
        }

        static bool HasCrLf(string text)
        {
            return !string.IsNullOrEmpty(text) && (text.IndexOf('\r') >= 0 || text.IndexOf('\n') >= 0);
        }

        static string EnsureTrailingSep(string path)
        {
            if (string.IsNullOrEmpty(path)) return path;
            return path.EndsWith(Path.DirectorySeparatorChar.ToString()) ? path : (path + Path.DirectorySeparatorChar);
        }

        public static int Start()
        {
            if (running && listener != null) return Port;
            if (string.IsNullOrEmpty(SessionToken)) SessionToken = NewHexToken(16);
            int[] ports = { 43821, 43822, 43823, 0 };
            foreach (int port in ports)
            {
                try
                {
                    TcpListener candidate = new TcpListener(IPAddress.Loopback, port);
                    candidate.ExclusiveAddressUse = true;
                    candidate.Start();
                    listener = candidate;
                    Port = ((IPEndPoint)candidate.LocalEndpoint).Port;
                    running = true;
                    Thread thread = new Thread(AcceptLoop);
                    thread.IsBackground = true;
                    thread.Start();
                    return Port;
                }
                catch { }
            }
            return 0;
        }

        public static void Stop()
        {
            running = false;
            try { if (listener != null) listener.Stop(); } catch { }
            listener = null;
        }

        public static void ResetAuth(string expectedState = null)
        {
            lock (AuthLock)
            {
                authCode = authState = authError = null;
                authArmed = true;
                expectedAuthState = expectedState ?? "";
            }
        }

        public static Dictionary<string, object> PollAuth()
        {
            lock (AuthLock)
            {
                if (authCode == null && authError == null) return null;
                Dictionary<string, object> answer = new Dictionary<string, object>
                {
                    { "code", authCode },
                    { "state", authState },
                    { "error", authError }
                };
                authCode = authState = authError = null;
                return answer;
            }
        }

        static void AcceptLoop()
        {
            while (running)
            {
                try
                {
                    TcpClient client = listener.AcceptTcpClient();
                    ThreadPool.QueueUserWorkItem(delegate { HandleClient(client); });
                }
                catch
                {
                    if (!running) break;
                }
            }
        }

        /// <summary>The parts of a request the server looks at.</summary>
        sealed class MediaRequest
        {
            public string Method, Target, Path, Query, Range, Origin, FetchSite, Token;
        }

        static void HandleClient(TcpClient client)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 10000;
                    client.SendTimeout = 30000;
                    NetworkStream ns = client.GetStream();
                    StreamReader reader = new StreamReader(ns, Encoding.ASCII, false, 4096, true);
                    MediaRequest request = ReadRequest(reader);
                    if (request == null) return;
                    if (request.Method == "OPTIONS") WriteStatus(ns, 204, "No Content", "text/plain", 0, null);
                    else AnswerRequest(ns, request);
                }
                catch { }
            }
        }

        /// <summary>Null when the request is malformed or too large; such a client gets no answer.</summary>
        static MediaRequest ReadRequest(StreamReader reader)
        {
            string requestLine = reader.ReadLine();
            if (string.IsNullOrEmpty(requestLine) || requestLine.Length > 4096) return null;
            string[] parts = requestLine.Split(' ');
            if (parts.Length < 2) return null;
            MediaRequest request = new MediaRequest { Method = parts[0], Target = parts[1], Path = parts[1], Query = "" };
            string line;
            int headerLines = 0;
            while (!string.IsNullOrEmpty(line = reader.ReadLine()))
            {
                if (++headerLines > 64 || line.Length > 4096) return null;
                if (line.StartsWith("Range:", StringComparison.OrdinalIgnoreCase))
                    request.Range = line.Substring(6).Trim();
                else if (line.StartsWith("Origin:", StringComparison.OrdinalIgnoreCase))
                    request.Origin = line.Substring(7).Trim();
                else if (line.StartsWith("Sec-Fetch-Site:", StringComparison.OrdinalIgnoreCase))
                    request.FetchSite = line.Substring(15).Trim();
                else if (line.StartsWith("X-Prism-Token:", StringComparison.OrdinalIgnoreCase))
                    request.Token = line.Substring(14).Trim();
            }
            int queryStart = request.Target.IndexOf('?');
            if (queryStart >= 0)
            {
                request.Path = request.Target.Substring(0, queryStart);
                request.Query = request.Target.Substring(queryStart + 1);
            }
            return request;
        }

        static void AnswerRequest(NetworkStream ns, MediaRequest request)
        {
            string path = request.Path;
            if (path.Equals("/callback", StringComparison.OrdinalIgnoreCase)) HandleOAuthCallback(ns, request.Query, Texts.T("Spotify 연결 완료"));
            else if (path.Equals("/tidal-callback", StringComparison.OrdinalIgnoreCase)) HandleOAuthCallback(ns, request.Query, Texts.T("TIDAL 연결 완료"));
            else if (path.StartsWith("/share-audio/", StringComparison.OrdinalIgnoreCase)) ServeMedia(ns, request, ServeSharedAudio);
            else if (path.StartsWith("/share-art/", StringComparison.OrdinalIgnoreCase)) ServeMedia(ns, request, ServeSharedArt);
            else if (path.StartsWith("/audio/", StringComparison.OrdinalIgnoreCase)) ServeMedia(ns, request, ServeLibraryAudio);
            else if (path.StartsWith("/cover/", StringComparison.OrdinalIgnoreCase)) ServeMedia(ns, request, ServeCover);
            else WriteText(ns, 404, "Not Found", "not found");
        }

        static void ServeMedia(NetworkStream ns, MediaRequest request, Action<NetworkStream, MediaRequest> serve)
        {
            if (IsAllowedSender(request) && HasSessionToken(request)) serve(ns, request);
            else WriteText(ns, 403, "Forbidden", "forbidden");
        }

        /// <summary>Splits "session/track"; answers 400 and returns false when a part is missing.</summary>
        static bool SplitSharePath(NetworkStream ns, string rest, out string sessionId, out string trackId)
        {
            sessionId = trackId = null;
            int slash = rest.IndexOf('/');
            if (slash <= 0 || slash >= rest.Length - 1) { WriteText(ns, 400, "Bad Request", "bad path"); return false; }
            sessionId = Uri.UnescapeDataString(rest.Substring(0, slash));
            trackId = Uri.UnescapeDataString(rest.Substring(slash + 1));
            return true;
        }

        static void ServeSharedAudio(NetworkStream ns, MediaRequest request)
        {
            string sessionId, trackId;
            if (!SplitSharePath(ns, request.Path.Substring(13), out sessionId, out trackId)) return;
            ServeRemoteShareAudio(ns, sessionId, trackId, request.Range, request.Method == "HEAD");
        }

        static void ServeSharedArt(NetworkStream ns, MediaRequest request)
        {
            string sessionId, trackId;
            if (!SplitSharePath(ns, request.Path.Substring(11), out sessionId, out trackId)) return;
            byte[] jpeg = LocalShare.ReadRemoteArt(sessionId, trackId);
            if (jpeg == null || jpeg.Length == 0) { WriteText(ns, 404, "Not Found", ""); return; }
            WriteStatus(ns, 200, "OK", "image/jpeg", jpeg.Length, null);
            if (request.Method != "HEAD") ns.Write(jpeg, 0, jpeg.Length);
            ns.Flush();
        }

        static void ServeLibraryAudio(NetworkStream ns, MediaRequest request)
        {
            string file = Library.GetPathById(Uri.UnescapeDataString(request.Path.Substring(7)));
            if (string.IsNullOrEmpty(file) || !File.Exists(file)) WriteText(ns, 404, "Not Found", "not found");
            else ServeFileWithRange(ns, file, AudioMime(file), request.Range);
        }

        static void ServeCover(NetworkStream ns, MediaRequest request)
        {
            string key = Uri.UnescapeDataString(request.Path.Substring(7));
            string custom = Library.CoverPath(key);
            string trackArt = Library.TrackArtPath(key);
            string file = File.Exists(custom) ? custom : (File.Exists(trackArt) ? trackArt : null);
            if (file == null)
            {
                WriteText(ns, 404, "Not Found", "");
                return;
            }
            string full = Path.GetFullPath(file);
            string customRoot = EnsureTrailingSep(Path.GetFullPath(Library.CustomCoverDir));
            string artRoot = EnsureTrailingSep(Path.GetFullPath(Library.ArtDir));
            if (!full.StartsWith(customRoot, StringComparison.OrdinalIgnoreCase) && !full.StartsWith(artRoot, StringComparison.OrdinalIgnoreCase))
            {
                WriteText(ns, 403, "Forbidden", "forbidden");
                return;
            }
            ServeFileWithRange(ns, full, "image/jpeg", null);
        }

        /// <summary>
        /// Prism's own page only. That page is another site than 127.0.0.1, so its sound requests arrive as "cross-site" with
        /// its origin; its pictures arrive as "cross-site" without any origin.
        /// </summary>
        static bool IsAllowedSender(MediaRequest request)
        {
            if (string.Equals(request.Origin, "https://prism.local", StringComparison.OrdinalIgnoreCase)) return true;
            bool picture = request.Path.StartsWith("/cover/", StringComparison.OrdinalIgnoreCase)
                || request.Path.StartsWith("/share-art/", StringComparison.OrdinalIgnoreCase);
            if (string.Equals(request.FetchSite, "cross-site", StringComparison.OrdinalIgnoreCase))
                return picture && string.IsNullOrEmpty(request.Origin);
            return string.IsNullOrEmpty(request.Origin)
                || string.Equals(request.Origin, "null", StringComparison.OrdinalIgnoreCase)
                || string.Equals(request.Origin, "http://127.0.0.1:" + Port, StringComparison.OrdinalIgnoreCase);
        }

        static bool HasSessionToken(MediaRequest request)
        {
            if (!string.IsNullOrEmpty(request.Token) && ConstantTimeEquals(request.Token, SessionToken)) return true;
            Dictionary<string, string> parameters = ParseQuery(request.Query);
            string token;
            return parameters.TryGetValue("t", out token) && ConstantTimeEquals(token, SessionToken);
        }

        static void HandleOAuthCallback(NetworkStream ns, string query, string title)
        {
            Dictionary<string, string> parameters = ParseQuery(query);
            lock (AuthLock)
            {
                if (!authArmed)
                {
                    WriteText(ns, 403, "Forbidden", "oauth not armed");
                    return;
                }
                string incomingState, incomingErr;
                parameters.TryGetValue("state", out incomingState);
                parameters.TryGetValue("error", out incomingErr);
                if (string.IsNullOrEmpty(incomingErr) && !string.IsNullOrEmpty(expectedAuthState) && !ConstantTimeEquals(incomingState, expectedAuthState))
                {
                    WriteText(ns, 403, "Forbidden", "invalid state");
                    return;
                }
                parameters.TryGetValue("code", out authCode);
                authState = incomingState;
                authError = incomingErr;
                authArmed = false;
                expectedAuthState = "";
            }
            string html = "<!doctype html><html><head><meta charset='utf-8'><title>" + Texts.T("프리즘") + "</title>"
                + "<style>body{font-family:'Segoe UI',sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;background:#0b0b0e;color:#fff;text-align:center}"
                + ".card{background:#18181d;border:1px solid rgba(255,255,255,.12);padding:32px 40px;border-radius:24px}"
                + "h2{margin:0 0 8px}p{margin:0;color:rgba(255,255,255,.68);font-size:14px}</style></head>"
                + "<body><div class='card'><h2>" + (string.IsNullOrEmpty(title) ? Texts.T("연결 완료") : title) + "</h2><p>" + Texts.T("이 탭을 닫고 프리즘 앱으로 돌아가세요.") + "</p></div>"
                + "<script>setTimeout(function(){try{window.close();}catch(e){}},1200);</script></body></html>";
            byte[] data = Encoding.UTF8.GetBytes(html);
            WriteStatus(ns, 200, "OK", "text/html; charset=utf-8", data.Length,
                "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'\r\n");
            ns.Write(data, 0, data.Length);
            ns.Flush();
            Action callback = OnAuthCallback;
            if (callback != null) { try { callback(); } catch { } }
        }

        static void ServeRemoteShareAudio(NetworkStream ns, string sessionId, string trackId, string rangeHeader, bool headOnly)
        {
            LocalShare.RemoteTrackMeta meta = LocalShare.OpenRemote(sessionId, trackId);
            if (meta == null || meta.Size <= 0) { WriteText(ns, 404, "Not Found", "share unavailable"); return; }
            long len = meta.Size;
            long start = 0, end = len - 1;
            bool partial = false;
            if (!string.IsNullOrEmpty(rangeHeader) && rangeHeader.StartsWith("bytes="))
            {
                string[] segs = rangeHeader.Substring(6).Split('-');
                long parsed;
                if (long.TryParse(segs[0], out parsed) && parsed >= 0 && parsed < len)
                {
                    start = parsed;
                    long e;
                    if (segs.Length > 1 && long.TryParse(segs[1], out e) && e >= start && e < len) end = e;
                    partial = true;
                }
            }
            // Cap single partial burst to 512 KB (4 blocks) and flush every 128 KB block so playback starts immediately
            long maxEnd = Math.Min(end, start + (512 * 1024) - 1);
            if (partial) end = maxEnd;
            long count = Math.Max(0, end - start + 1);
            string extra = "Accept-Ranges: bytes\r\n" + (partial ? string.Format("Content-Range: bytes {0}-{1}/{2}\r\n", start, end, len) : "");
            WriteStatus(ns, partial ? 206 : 200, partial ? "Partial Content" : "OK", meta.Mime, count, extra);
            if (headOnly) { ns.Flush(); return; }
            long pos = start;
            long left = count;
            while (left > 0)
            {
                int step = (int)Math.Min(LocalShare.BlockSize, left);
                byte[] chunk = LocalShare.ReadRemoteRange(sessionId, trackId, pos, step, len);
                if (chunk == null || chunk.Length == 0) break;
                ns.Write(chunk, 0, chunk.Length);
                ns.Flush();
                pos += chunk.Length;
                left -= chunk.Length;
            }
        }

        static void ServeFileWithRange(NetworkStream ns, string file, string mime, string rangeHeader)
        {
            using (FileStream stream = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            {
                long len = stream.Length;
                long start = 0, end = len - 1;
                bool partial = false;
                if (!string.IsNullOrEmpty(rangeHeader) && rangeHeader.StartsWith("bytes="))
                {
                    string[] segs = rangeHeader.Substring(6).Split('-');
                    long parsed;
                    if (long.TryParse(segs[0], out parsed) && parsed >= 0 && parsed < len)
                    {
                        start = parsed;
                        long e;
                        if (segs.Length > 1 && long.TryParse(segs[1], out e) && e >= start && e < len) end = e;
                        partial = true;
                    }
                }
                long count = Math.Max(0, end - start + 1);
                string extra = "Accept-Ranges: bytes\r\n" + (partial ? string.Format("Content-Range: bytes {0}-{1}/{2}\r\n", start, end, len) : "");
                WriteStatus(ns, partial ? 206 : 200, partial ? "Partial Content" : "OK", mime, count, extra);
                stream.Position = start;
                byte[] buf = new byte[65536];
                long left = count;
                while (left > 0)
                {
                    int n = stream.Read(buf, 0, (int)Math.Min(buf.Length, left));
                    if (n <= 0) break;
                    ns.Write(buf, 0, n);
                    left -= n;
                }
                ns.Flush();
            }
        }

        static void WriteStatus(NetworkStream ns, int code, string reason, string mime, long len, string extra)
        {
            StringBuilder sb = new StringBuilder();
            sb.AppendFormat("HTTP/1.1 {0} {1}\r\n", code, reason);
            sb.AppendFormat("Content-Type: {0}\r\n", mime);
            sb.AppendFormat("Content-Length: {0}\r\n", len);
            sb.Append("Access-Control-Allow-Origin: https://prism.local\r\n");
            sb.Append("Access-Control-Allow-Methods: GET, OPTIONS\r\n");
            sb.Append("Access-Control-Allow-Headers: Range\r\n");
            sb.Append("Access-Control-Expose-Headers: Content-Range, Content-Length, Accept-Ranges\r\n");
            sb.Append("X-Content-Type-Options: nosniff\r\n");
            sb.Append("Referrer-Policy: no-referrer\r\n");
            sb.Append("Cache-Control: no-cache\r\n");
            if (!string.IsNullOrEmpty(extra)) sb.Append(extra);
            sb.Append("Connection: close\r\n\r\n");
            byte[] header = Encoding.ASCII.GetBytes(sb.ToString());
            ns.Write(header, 0, header.Length);
        }

        static void WriteText(NetworkStream ns, int code, string reason, string text)
        {
            byte[] body = Encoding.UTF8.GetBytes(text ?? "");
            WriteStatus(ns, code, reason, "text/plain; charset=utf-8", body.Length, null);
            ns.Write(body, 0, body.Length);
            ns.Flush();
        }

        static string AudioMime(string path)
        {
            switch (Path.GetExtension(path).ToLowerInvariant())
            {
                case ".mp3": return "audio/mpeg";
                case ".flac": return "audio/flac";
                case ".m4a":
                case ".aac": return "audio/mp4";
                case ".wav": return "audio/wav";
                case ".ogg": return "audio/ogg";
                case ".opus": return "audio/opus";
                default: return "application/octet-stream";
            }
        }

        static Dictionary<string, string> ParseQuery(string query)
        {
            Dictionary<string, string> values = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            if (string.IsNullOrEmpty(query)) return values;
            foreach (string pair in query.Split('&'))
            {
                int equals = pair.IndexOf('=');
                if (equals > 0) values[Uri.UnescapeDataString(pair.Substring(0, equals))] = Uri.UnescapeDataString(pair.Substring(equals + 1));
            }
            return values;
        }

        // ------------------------------------------------------------------ Allowlisted HTTPS proxy (Lyrics / Events / Updater)
        public static Dictionary<string, object> NetGet(string url, string referer, int timeoutMs)
        {
            if (HasCrLf(referer)) throw new ApiException("Invalid referer");
            Uri u;
            if (string.IsNullOrEmpty(url) || !Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https")
                throw new ApiException("Disallowed URL");
            if (!IsAllowedGetHost(u.Host))
                throw new ApiException("Host not allowlisted: " + u.Host);

            int timeout = Math.Max(2000, Math.Min(20000, timeoutMs));
            Uri address = u;
            for (int hop = 0; hop <= 2; hop++)
            {
                HttpWebRequest request = NewGetRequest(address, referer, timeout);
                try
                {
                    using (HttpWebResponse response = (HttpWebResponse)request.GetResponse())
                    {
                        if (!IsRedirect(response) || hop >= 2) return DescribeResponse(response, 4 * 1024 * 1024);
                        address = RedirectTarget(address, response);
                    }
                }
                catch (WebException ex)
                {
                    HttpWebResponse errorResponse = ex.Response as HttpWebResponse;
                    if (errorResponse == null) throw new ApiException(ex.Message);
                    using (errorResponse)
                    {
                        if (!IsRedirect(errorResponse) || hop >= 2) return DescribeResponse(errorResponse, 512 * 1024);
                        address = RedirectTarget(address, errorResponse);
                    }
                }
            }
            throw new ApiException("Too many redirects");
        }

        static HttpWebRequest NewGetRequest(Uri address, string referer, int timeout)
        {
            HttpWebRequest request = (HttpWebRequest)WebRequest.Create(address);
            request.Method = "GET";
            request.AllowAutoRedirect = false;
            request.Timeout = timeout;
            request.ReadWriteTimeout = timeout;
            request.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            request.UserAgent = "PrismPC/" + AppInfo.Version.Replace(' ', '-');
            if (!string.IsNullOrEmpty(referer)) request.Referer = referer;
            if (address.Host.Equals("api.github.com", StringComparison.OrdinalIgnoreCase)) request.Accept = "application/vnd.github+json";
            return request;
        }

        static bool IsRedirect(HttpWebResponse response)
        {
            int code = (int)response.StatusCode;
            return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
        }

        /// <summary>Redirects are followed only to https addresses on the allowlist.</summary>
        static Uri RedirectTarget(Uri from, HttpWebResponse response)
        {
            string location = response.Headers["Location"];
            Uri next;
            if (!string.IsNullOrEmpty(location) && Uri.TryCreate(from, location, out next) && next.Scheme == "https" && IsAllowedGetHost(next.Host))
                return next;
            throw new ApiException("Disallowed redirect target");
        }

        static Dictionary<string, object> DescribeResponse(HttpWebResponse response, int maxBytes)
        {
            return new Dictionary<string, object>
            {
                { "status", (int)response.StatusCode },
                { "body", ReadBounded(response.GetResponseStream(), maxBytes) }
            };
        }

        // ------------------------------------------------------------------ YouTube Music InnerTube WEB_REMIX (SAPISIDHASH)
        static readonly object YtmCookieLock = new object();

        static void ParseCookiePairs(string raw, Dictionary<string, string> target)
        {
            if (string.IsNullOrEmpty(raw)) return;
            foreach (string part in raw.Split(';'))
            {
                string pair = part.Trim();
                int equals = pair.IndexOf('=');
                if (equals > 0)
                {
                    string name = pair.Substring(0, equals).Trim();
                    string value = pair.Substring(equals + 1).Trim();
                    if (!string.IsNullOrEmpty(name)) target[name] = value;
                }
            }
        }

        static string MergeYtmSetCookies(string currentCookie, HttpWebResponse resp)
        {
            if (resp == null) return currentCookie;
            string[] setCookies = null;
            try { setCookies = resp.Headers.GetValues("Set-Cookie"); } catch { }
            if (setCookies == null || setCookies.Length == 0) return currentCookie;

            Dictionary<string, string> jar = new Dictionary<string, string>(StringComparer.Ordinal);
            ParseCookiePairs(currentCookie, jar);
            bool changed = false;
            foreach (string setCookie in setCookies)
            {
                if (string.IsNullOrEmpty(setCookie)) continue;
                int semi = setCookie.IndexOf(';');
                string pair = (semi >= 0 ? setCookie.Substring(0, semi) : setCookie).Trim();
                int equals = pair.IndexOf('=');
                if (equals <= 0) continue;
                string name = pair.Substring(0, equals).Trim();
                string val = pair.Substring(equals + 1).Trim();
                if (string.IsNullOrEmpty(name)) continue;
                string prev;
                if (!jar.TryGetValue(name, out prev) || prev != val)
                {
                    jar[name] = val;
                    changed = true;
                }
            }
            if (!changed) return currentCookie;
            StringBuilder sb = new StringBuilder();
            foreach (KeyValuePair<string, string> cookie in jar)
            {
                if (sb.Length > 0) sb.Append("; ");
                sb.Append(cookie.Key).Append('=').Append(cookie.Value);
            }
            return sb.ToString();
        }

        public static Dictionary<string, object> YtmPost(string endpoint, string jsonBody, bool withAuth, string continuation = null)
        {
            if (HasCrLf(continuation)) throw new ApiException("Invalid continuation");
            if (string.IsNullOrEmpty(endpoint) || (endpoint != "browse" && endpoint != "search" && endpoint != "next" && endpoint != "music/get_search_suggestions" && endpoint != "music/get_queue"
                && endpoint != "subscription/subscribe" && endpoint != "subscription/unsubscribe" && endpoint != "playlist/create" && endpoint != "like/like" && endpoint != "like/removelike" && endpoint != "account/account_menu"))
                throw new ApiException("Invalid YTM endpoint");

            HttpWebRequest request = NewYtmRequest(YtmEndpointUrl(endpoint, continuation));
            // the header names the version the page (ytm.js) puts into the body
            Match clientVersion = Regex.Match(jsonBody ?? "", "\"clientVersion\":\"([\\w.]+)\"");
            if (clientVersion.Success) request.Headers["X-YouTube-Client-Version"] = clientVersion.Groups[1].Value;
            string cookieUsed = withAuth ? AddYtmCookie(request) : null;
            byte[] payload = Encoding.UTF8.GetBytes(jsonBody ?? "{}");
            request.ContentLength = payload.Length;
            using (Stream body = request.GetRequestStream()) body.Write(payload, 0, payload.Length);

            try
            {
                using (HttpWebResponse response = (HttpWebResponse)request.GetResponse())
                {
                    if (!string.IsNullOrEmpty(cookieUsed))
                    {
                        string updated = MergeYtmSetCookies(cookieUsed, response);
                        if (updated != cookieUsed) lock (YtmCookieLock) { Vault.SetSecret("ytm_cookie", updated); }
                    }
                    return DescribeYtmResponse(response, 8 * 1024 * 1024);
                }
            }
            catch (WebException ex)
            {
                HttpWebResponse errorResponse = ex.Response as HttpWebResponse;
                if (errorResponse == null) throw new ApiException(ex.Message);
                using (errorResponse) return DescribeYtmResponse(errorResponse, 512 * 1024);
            }
        }

        static string YtmEndpointUrl(string endpoint, string continuation)
        {
            if (string.IsNullOrEmpty(continuation) || endpoint != "browse")
                return "https://music.youtube.com/youtubei/v1/" + endpoint + "?prettyPrint=false";
            string token = Uri.EscapeDataString(continuation);
            return "https://music.youtube.com/youtubei/v1/browse?ctoken=" + token + "&continuation=" + token + "&type=next&prettyPrint=false";
        }

        static HttpWebRequest NewYtmRequest(string url)
        {
            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
            req.Method = "POST";
            req.AllowAutoRedirect = false;
            req.Timeout = 10000;
            req.ReadWriteTimeout = 12000;
            req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            req.ContentType = "application/json; charset=UTF-8";
            req.Headers["Origin"] = "https://music.youtube.com";
            req.Headers["X-Origin"] = "https://music.youtube.com";
            req.Referer = "https://music.youtube.com/";
            req.Headers["X-YouTube-Client-Name"] = "67";
            req.Headers["Accept-Language"] = "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7";
            return req;
        }

        /// <summary>Signs the request in with the saved cookie, if there is one, and returns that cookie.</summary>
        static string AddYtmCookie(HttpWebRequest request)
        {
            string cookie;
            lock (YtmCookieLock) { cookie = Vault.GetSecret("ytm_cookie"); }
            if (string.IsNullOrEmpty(cookie)) return cookie;
            request.Headers["Cookie"] = cookie;
            request.Headers["X-Goog-AuthUser"] = "0";
            request.Headers["X-YouTube-Bootstrap-Logged-In"] = "true";
            string auth = BuildSapisidHash(cookie, "https://music.youtube.com");
            if (!string.IsNullOrEmpty(auth)) request.Headers["Authorization"] = auth;
            return cookie;
        }

        static Dictionary<string, object> DescribeYtmResponse(HttpWebResponse response, int maxBytes)
        {
            return new Dictionary<string, object>
            {
                { "status", (int)response.StatusCode },
                { "retryAfter", response.Headers["Retry-After"] ?? "" },
                { "body", ReadBounded(response.GetResponseStream(), maxBytes) }
            };
        }

        // ------------------------------------------------------------------ Spotify Token & API (secure, no redirect leaks)
        public static Dictionary<string, object> SpotifyTokenRequest(string formBody)
        {
            HttpWebRequest req = (HttpWebRequest)WebRequest.Create("https://accounts.spotify.com/api/token");
            req.Method = "POST";
            req.AllowAutoRedirect = false;
            req.Timeout = 15000;
            req.ContentType = "application/x-www-form-urlencoded";
            byte[] data = Encoding.UTF8.GetBytes(formBody ?? "");
            req.ContentLength = data.Length;
            using (Stream os = req.GetRequestStream()) os.Write(data, 0, data.Length);
            return ExecuteResponse(req);
        }

        public static Dictionary<string, object> SpotifyApiRequest(string method, string path, string body, string contentType, string bearerToken, string acceptLanguage = null)
        {
            if (HasCrLf(bearerToken) || HasCrLf(contentType) || HasCrLf(acceptLanguage))
                throw new ApiException("Invalid Spotify API header");
            string verb = string.IsNullOrEmpty(method) ? "GET" : method.Trim().ToUpperInvariant();
            if (verb != "GET" && verb != "POST" && verb != "PUT" && verb != "DELETE")
                throw new ApiException("Disallowed HTTP method");
            string url = (!string.IsNullOrEmpty(path) && path.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                ? path
                : ("https://api.spotify.com/v1" + (path ?? ""));
            Uri address;
            if (!Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != "https" || !address.Host.Equals("api.spotify.com", StringComparison.OrdinalIgnoreCase))
                throw new ApiException("Disallowed Spotify API host");

            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(address);
            req.Method = verb;
            req.AllowAutoRedirect = false;
            req.Timeout = 12000;
            req.ReadWriteTimeout = 15000;
            req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            req.Accept = "application/json";
            string lang = !string.IsNullOrWhiteSpace(acceptLanguage) ? acceptLanguage.Trim() : System.Globalization.CultureInfo.CurrentUICulture.Name;
            if (!string.IsNullOrWhiteSpace(lang)) req.Headers["Accept-Language"] = lang;
            if (!string.IsNullOrEmpty(bearerToken)) req.Headers["Authorization"] = "Bearer " + bearerToken;

            if (body != null || verb == "PUT" || verb == "POST")
            {
                req.ContentType = string.IsNullOrEmpty(contentType) ? "application/json" : contentType;
                byte[] data = Encoding.UTF8.GetBytes(body ?? "");
                req.ContentLength = data.Length;
                using (Stream os = req.GetRequestStream()) os.Write(data, 0, data.Length);
            }
            return ExecuteResponse(req);
        }

        // ------------------------------------------------------------------ TIDAL OAuth 2.1 & OpenAPI v2 (JSON:API)
        public static Dictionary<string, object> TidalTokenRequest(string formBody)
        {
            HttpWebRequest req = (HttpWebRequest)WebRequest.Create("https://auth.tidal.com/v1/oauth2/token");
            req.Method = "POST";
            req.AllowAutoRedirect = false;
            req.Timeout = 15000;
            req.ContentType = "application/x-www-form-urlencoded";
            byte[] data = Encoding.UTF8.GetBytes(formBody ?? "");
            req.ContentLength = data.Length;
            using (Stream os = req.GetRequestStream()) os.Write(data, 0, data.Length);
            return ExecuteResponse(req);
        }

        public static Dictionary<string, object> TidalApiRequest(string method, string path, string body, string bearerToken)
        {
            if (HasCrLf(bearerToken)) throw new ApiException("Invalid TIDAL header");
            string verb = string.IsNullOrEmpty(method) ? "GET" : method.Trim().ToUpperInvariant();
            if (verb != "GET" && verb != "POST" && verb != "PUT" && verb != "DELETE")
                throw new ApiException("Disallowed HTTP method");
            string url = (!string.IsNullOrEmpty(path) && path.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                ? path
                : ("https://openapi.tidal.com/v2" + (path ?? ""));
            Uri address;
            if (!Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != "https" || !address.Host.Equals("openapi.tidal.com", StringComparison.OrdinalIgnoreCase))
                throw new ApiException("Disallowed TIDAL API host");

            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(address);
            req.Method = verb;
            req.AllowAutoRedirect = false;
            req.Timeout = 14000;
            req.ReadWriteTimeout = 18000;
            req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            req.Accept = "application/vnd.api+json";
            if (!string.IsNullOrEmpty(bearerToken)) req.Headers["Authorization"] = "Bearer " + bearerToken;
            if (body != null || verb == "POST" || verb == "PUT")
            {
                req.ContentType = "application/vnd.api+json";
                byte[] data = Encoding.UTF8.GetBytes(body ?? "");
                req.ContentLength = data.Length;
                using (Stream os = req.GetRequestStream()) os.Write(data, 0, data.Length);
            }
            return ExecuteResponse(req);
        }

        public static Dictionary<string, object> ListenBrainz(string method, string path, string body, string token)
        {
            if (string.IsNullOrEmpty(token) || HasCrLf(token)) throw new ApiException("Invalid ListenBrainz token");
            HttpWebRequest req = (HttpWebRequest)WebRequest.Create("https://api.listenbrainz.org" + path);
            req.Method = method;
            req.AllowAutoRedirect = false;
            req.Timeout = 12000;
            req.ReadWriteTimeout = 15000;
            req.UserAgent = "PrismPC/" + AppInfo.Version.Replace(' ', '-');
            req.Headers["Authorization"] = "Token " + token;
            if (body != null)
            {
                req.ContentType = "application/json";
                byte[] data = Encoding.UTF8.GetBytes(body);
                req.ContentLength = data.Length;
                using (Stream os = req.GetRequestStream()) os.Write(data, 0, data.Length);
            }
            return ExecuteResponse(req);
        }

        static Dictionary<string, object> ExecuteResponse(HttpWebRequest req)
        {
            try
            {
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                {
                    return new Dictionary<string, object>
                    {
                        { "status", (int)resp.StatusCode },
                        { "retryAfter", resp.Headers["Retry-After"] ?? "" },
                        { "body", ReadBounded(resp.GetResponseStream(), 6 * 1024 * 1024) }
                    };
                }
            }
            catch (WebException ex)
            {
                HttpWebResponse errorResponse = ex.Response as HttpWebResponse;
                if (errorResponse != null)
                {
                    using (errorResponse)
                    {
                        return new Dictionary<string, object>
                        {
                            { "status", (int)errorResponse.StatusCode },
                            { "retryAfter", errorResponse.Headers["Retry-After"] ?? "" },
                            { "body", ReadBounded(errorResponse.GetResponseStream(), 512 * 1024) }
                        };
                    }
                }
                throw new ApiException(ex.Message);
            }
        }

        static string BuildSapisidHash(string cookieHeader, string origin)
        {
            string plainSid = ExtractCookie(cookieHeader, "SAPISID");
            string firstPartySid = ExtractCookie(cookieHeader, "__Secure-1PAPISID");
            string thirdPartySid = ExtractCookie(cookieHeader, "__Secure-3PAPISID");
            string primary = !string.IsNullOrEmpty(plainSid) ? plainSid : (!string.IsNullOrEmpty(thirdPartySid) ? thirdPartySid : firstPartySid);
            if (string.IsNullOrEmpty(primary)) return null;
            long seconds = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;
            StringBuilder sb = new StringBuilder();
            sb.Append("SAPISIDHASH ").Append(seconds).Append('_').Append(Sha1Hex(seconds + " " + primary + " " + origin));
            if (!string.IsNullOrEmpty(firstPartySid)) sb.Append(" SAPISID1PHASH ").Append(seconds).Append('_').Append(Sha1Hex(seconds + " " + firstPartySid + " " + origin));
            if (!string.IsNullOrEmpty(thirdPartySid)) sb.Append(" SAPISID3PHASH ").Append(seconds).Append('_').Append(Sha1Hex(seconds + " " + thirdPartySid + " " + origin));
            return sb.ToString();
        }

        static string ExtractCookie(string all, string name)
        {
            if (string.IsNullOrEmpty(all)) return null;
            foreach (string part in all.Split(';'))
            {
                string pair = part.Trim();
                int equals = pair.IndexOf('=');
                if (equals > 0 && pair.Substring(0, equals).Trim() == name) return pair.Substring(equals + 1).Trim();
            }
            return null;
        }

        static string Sha1Hex(string text)
        {
            using (SHA1 sha = SHA1.Create())
            {
                byte[] digest = sha.ComputeHash(Encoding.UTF8.GetBytes(text));
                return BitConverter.ToString(digest).Replace("-", "").ToLowerInvariant();
            }
        }

        static string ReadBounded(Stream stream, int maxBytes)
        {
            if (stream == null) return "";
            using (stream)
            using (MemoryStream ms = new MemoryStream())
            {
                byte[] buf = new byte[16384];
                int n, total = 0;
                while ((n = stream.Read(buf, 0, buf.Length)) > 0)
                {
                    total += n;
                    if (total > maxBytes) break;
                    ms.Write(buf, 0, n);
                }
                return Encoding.UTF8.GetString(ms.ToArray());
            }
        }
    }
}
