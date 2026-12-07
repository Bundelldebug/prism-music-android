using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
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
            "api.github.com"
        };

        // Machine-translation APIs (NetPost only) — mirrors Android LyricsTranslate engines.
        static readonly HashSet<string> AllowedMtHosts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "api.deepl.com",          // DeepL Pro key
            "api-free.deepl.com",     // DeepL Free key (":fx" suffix)
            "translation.googleapis.com", // Google Cloud Translation v2
            "papago.apigw.ntruss.com"     // Papago NCP (id + secret)
        };

        static MediaServer()
        {
            try { ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12 | (SecurityProtocolType)12288; }
            catch { try { ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12; } catch { } }
        }

        static string NewHexToken(int byteCount)
        {
            byte[] b = new byte[byteCount];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(b);
            return BitConverter.ToString(b).Replace("-", "").ToLowerInvariant();
        }

        static bool ConstantTimeEquals(string a, string b)
        {
            if (a == null || b == null) return false;
            byte[] ba = Encoding.UTF8.GetBytes(a);
            byte[] bb = Encoding.UTF8.GetBytes(b);
            int diff = ba.Length ^ bb.Length;
            int len = Math.Min(ba.Length, bb.Length);
            for (int i = 0; i < len; i++) diff |= ba[i] ^ bb[i];
            return diff == 0;
        }

        static bool HasCrLf(string s)
        {
            return !string.IsNullOrEmpty(s) && (s.IndexOf('\r') >= 0 || s.IndexOf('\n') >= 0);
        }

        static string EnsureTrailingSep(string p)
        {
            if (string.IsNullOrEmpty(p)) return p;
            return p.EndsWith(Path.DirectorySeparatorChar.ToString()) ? p : (p + Path.DirectorySeparatorChar);
        }

        public static int Start()
        {
            if (running && listener != null) return Port;
            if (string.IsNullOrEmpty(SessionToken)) SessionToken = NewHexToken(16);
            int[] ports = { 43821, 43822, 43823, 0 };
            foreach (int p in ports)
            {
                try
                {
                    TcpListener l = new TcpListener(IPAddress.Loopback, p);
                    l.ExclusiveAddressUse = true;
                    l.Start();
                    listener = l;
                    Port = ((IPEndPoint)l.LocalEndpoint).Port;
                    running = true;
                    Thread t = new Thread(AcceptLoop);
                    t.IsBackground = true;
                    t.Start();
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
                Dictionary<string, object> r = new Dictionary<string, object>
                {
                    { "code", authCode },
                    { "state", authState },
                    { "error", authError }
                };
                authCode = authState = authError = null;
                return r;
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

        static void HandleClient(TcpClient client)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 10000;
                    client.SendTimeout = 30000;
                    NetworkStream ns = client.GetStream();
                    StreamReader sr = new StreamReader(ns, Encoding.ASCII, false, 4096, true);
                    string reqLine = sr.ReadLine();
                    if (string.IsNullOrEmpty(reqLine) || reqLine.Length > 4096) return;
                    string[] parts = reqLine.Split(' ');
                    if (parts.Length < 2) return;
                    string method = parts[0];
                    string target = parts[1];

                    string rangeHeader = null;
                    string originHeader = null;
                    string secFetchSite = null;
                    string tokenHeader = null;
                    string line;
                    int headerLines = 0;
                    while (!string.IsNullOrEmpty(line = sr.ReadLine()))
                    {
                        if (++headerLines > 64 || line.Length > 4096) return;
                        if (line.StartsWith("Range:", StringComparison.OrdinalIgnoreCase))
                            rangeHeader = line.Substring(6).Trim();
                        else if (line.StartsWith("Origin:", StringComparison.OrdinalIgnoreCase))
                            originHeader = line.Substring(7).Trim();
                        else if (line.StartsWith("Sec-Fetch-Site:", StringComparison.OrdinalIgnoreCase))
                            secFetchSite = line.Substring(15).Trim();
                        else if (line.StartsWith("X-Prism-Token:", StringComparison.OrdinalIgnoreCase))
                            tokenHeader = line.Substring(14).Trim();
                    }

                    if (method == "OPTIONS")
                    {
                        WriteStatus(ns, 204, "No Content", "text/plain", 0, null);
                        return;
                    }

                    string path = target;
                    string query = "";
                    int qIdx = target.IndexOf('?');
                    if (qIdx >= 0) { path = target.Substring(0, qIdx); query = target.Substring(qIdx + 1); }

                    if (path.Equals("/callback", StringComparison.OrdinalIgnoreCase))
                    {
                        HandleOAuthCallback(ns, query, "Spotify 연결 완료");
                        return;
                    }
                    if (path.Equals("/tidal-callback", StringComparison.OrdinalIgnoreCase))
                    {
                        HandleOAuthCallback(ns, query, "TIDAL 연결 완료");
                        return;
                    }
                    if (path.StartsWith("/share-audio/", StringComparison.OrdinalIgnoreCase))
                    {
                        if (!IsAuthorizedMediaRequest(query, tokenHeader, originHeader, secFetchSite))
                        {
                            WriteText(ns, 403, "Forbidden", "forbidden");
                            return;
                        }
                        string rest = path.Substring(13);
                        int sl = rest.IndexOf('/');
                        if (sl <= 0 || sl >= rest.Length - 1) { WriteText(ns, 400, "Bad Request", "bad path"); return; }
                        string sid = Uri.UnescapeDataString(rest.Substring(0, sl));
                        string tid = Uri.UnescapeDataString(rest.Substring(sl + 1));
                        ServeRemoteShareAudio(ns, sid, tid, rangeHeader, method == "HEAD");
                        return;
                    }
                    if (path.StartsWith("/share-art/", StringComparison.OrdinalIgnoreCase))
                    {
                        if (!IsAuthorizedMediaRequest(query, tokenHeader, originHeader, secFetchSite))
                        {
                            WriteText(ns, 403, "Forbidden", "forbidden");
                            return;
                        }
                        string rest = path.Substring(11);
                        int sl = rest.IndexOf('/');
                        if (sl <= 0 || sl >= rest.Length - 1) { WriteText(ns, 400, "Bad Request", "bad path"); return; }
                        string sid = Uri.UnescapeDataString(rest.Substring(0, sl));
                        string tid = Uri.UnescapeDataString(rest.Substring(sl + 1));
                        byte[] jpeg = LocalShare.ReadRemoteArt(sid, tid);
                        if (jpeg == null || jpeg.Length == 0) { WriteText(ns, 404, "Not Found", ""); return; }
                        WriteStatus(ns, 200, "OK", "image/jpeg", jpeg.Length, null);
                        if (method != "HEAD") ns.Write(jpeg, 0, jpeg.Length);
                        ns.Flush();
                        return;
                    }
                    if (path.StartsWith("/audio/", StringComparison.OrdinalIgnoreCase))
                    {
                        if (!IsAuthorizedMediaRequest(query, tokenHeader, originHeader, secFetchSite))
                        {
                            WriteText(ns, 403, "Forbidden", "forbidden");
                            return;
                        }
                        string id = Uri.UnescapeDataString(path.Substring(7));
                        string file = Library.GetPathById(id);
                        if (string.IsNullOrEmpty(file) || !File.Exists(file))
                        {
                            WriteText(ns, 404, "Not Found", "not found");
                            return;
                        }
                        ServeFileWithRange(ns, file, AudioMime(file), rangeHeader);
                        return;
                    }
                    if (path.StartsWith("/cover/", StringComparison.OrdinalIgnoreCase))
                    {
                        if (!IsAuthorizedMediaRequest(query, tokenHeader, originHeader, secFetchSite))
                        {
                            WriteText(ns, 403, "Forbidden", "forbidden");
                            return;
                        }
                        string key = Uri.UnescapeDataString(path.Substring(7));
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
                        return;
                    }

                    WriteText(ns, 404, "Not Found", "not found");
                }
                catch { }
            }
        }

        static bool IsAuthorizedMediaRequest(string query, string tokenHeader, string originHeader, string secFetchSite)
        {
            if (string.Equals(secFetchSite, "cross-site", StringComparison.OrdinalIgnoreCase)) return false;
            if (!string.IsNullOrEmpty(originHeader)
                && !string.Equals(originHeader, "null", StringComparison.OrdinalIgnoreCase)
                && !string.Equals(originHeader, "https://app.prism.local", StringComparison.OrdinalIgnoreCase)
                && !string.Equals(originHeader, "http://127.0.0.1:" + Port, StringComparison.OrdinalIgnoreCase))
                return false;
            if (!string.IsNullOrEmpty(tokenHeader) && ConstantTimeEquals(tokenHeader, SessionToken)) return true;
            Dictionary<string, string> q = ParseQuery(query);
            string tok;
            return q.TryGetValue("t", out tok) && ConstantTimeEquals(tok, SessionToken);
        }

        static void HandleOAuthCallback(NetworkStream ns, string query, string title)
        {
            Dictionary<string, string> q = ParseQuery(query);
            lock (AuthLock)
            {
                if (!authArmed)
                {
                    WriteText(ns, 403, "Forbidden", "oauth not armed");
                    return;
                }
                string incomingState, incomingErr;
                q.TryGetValue("state", out incomingState);
                q.TryGetValue("error", out incomingErr);
                if (string.IsNullOrEmpty(incomingErr) && !string.IsNullOrEmpty(expectedAuthState) && !ConstantTimeEquals(incomingState, expectedAuthState))
                {
                    WriteText(ns, 403, "Forbidden", "invalid state");
                    return;
                }
                q.TryGetValue("code", out authCode);
                authState = incomingState;
                authError = incomingErr;
                authArmed = false;
                expectedAuthState = "";
            }
            string html = "<!doctype html><html><head><meta charset='utf-8'><title>프리즘</title>"
                + "<style>body{font-family:'Segoe UI',sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;background:#0b0b0e;color:#fff;text-align:center}"
                + ".card{background:#18181d;border:1px solid rgba(255,255,255,.12);padding:32px 40px;border-radius:24px}"
                + "h2{margin:0 0 8px}p{margin:0;color:rgba(255,255,255,.68);font-size:14px}</style></head>"
                + "<body><div class='card'><h2>" + (string.IsNullOrEmpty(title) ? "연결 완료" : title) + "</h2><p>이 탭을 닫고 프리즘 앱으로 돌아가세요.</p></div>"
                + "<script>setTimeout(function(){try{window.close();}catch(e){}},1200);</script></body></html>";
            byte[] data = Encoding.UTF8.GetBytes(html);
            WriteStatus(ns, 200, "OK", "text/html; charset=utf-8", data.Length,
                "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'\r\n");
            ns.Write(data, 0, data.Length);
            ns.Flush();
            Action cb = OnAuthCallback;
            if (cb != null) { try { cb(); } catch { } }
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
                long s;
                if (long.TryParse(segs[0], out s) && s >= 0 && s < len)
                {
                    start = s;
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
            using (FileStream fs = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            {
                long len = fs.Length;
                long start = 0, end = len - 1;
                bool partial = false;
                if (!string.IsNullOrEmpty(rangeHeader) && rangeHeader.StartsWith("bytes="))
                {
                    string[] segs = rangeHeader.Substring(6).Split('-');
                    long s;
                    if (long.TryParse(segs[0], out s) && s >= 0 && s < len)
                    {
                        start = s;
                        long e;
                        if (segs.Length > 1 && long.TryParse(segs[1], out e) && e >= start && e < len) end = e;
                        partial = true;
                    }
                }
                long count = Math.Max(0, end - start + 1);
                string extra = "Accept-Ranges: bytes\r\n" + (partial ? string.Format("Content-Range: bytes {0}-{1}/{2}\r\n", start, end, len) : "");
                WriteStatus(ns, partial ? 206 : 200, partial ? "Partial Content" : "OK", mime, count, extra);
                fs.Position = start;
                byte[] buf = new byte[65536];
                long left = count;
                while (left > 0)
                {
                    int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, left));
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
            byte[] h = Encoding.ASCII.GetBytes(sb.ToString());
            ns.Write(h, 0, h.Length);
        }

        static void WriteText(NetworkStream ns, int code, string reason, string text)
        {
            byte[] b = Encoding.UTF8.GetBytes(text ?? "");
            WriteStatus(ns, code, reason, "text/plain; charset=utf-8", b.Length, null);
            ns.Write(b, 0, b.Length);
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

        static Dictionary<string, string> ParseQuery(string q)
        {
            Dictionary<string, string> map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            if (string.IsNullOrEmpty(q)) return map;
            foreach (string pair in q.Split('&'))
            {
                int eq = pair.IndexOf('=');
                if (eq > 0) map[Uri.UnescapeDataString(pair.Substring(0, eq))] = Uri.UnescapeDataString(pair.Substring(eq + 1));
            }
            return map;
        }

        // ------------------------------------------------------------------ Allowlisted HTTPS proxy (Lyrics / Events / Updater)
        public static Dictionary<string, object> NetGet(string url, string referer, int timeoutMs)
        {
            if (HasCrLf(referer)) throw new ApiException("Invalid referer");
            Uri u;
            if (string.IsNullOrEmpty(url) || !Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https")
                throw new ApiException("Disallowed URL");
            if (!AllowedGetHosts.Contains(u.Host))
                throw new ApiException("Host not allowlisted: " + u.Host);

            int tout = Math.Max(2000, Math.Min(20000, timeoutMs));
            Uri cur = u;
            for (int hop = 0; hop <= 2; hop++)
            {
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(cur);
                req.Method = "GET";
                req.AllowAutoRedirect = false;
                req.Timeout = tout;
                req.ReadWriteTimeout = tout;
                req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
                req.UserAgent = "PrismPC/9.5-A1A5";
                if (!string.IsNullOrEmpty(referer)) req.Referer = referer;
                if (cur.Host.Equals("api.github.com", StringComparison.OrdinalIgnoreCase)) req.Accept = "application/vnd.github+json";

                try
                {
                    using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                    {
                        int code = (int)resp.StatusCode;
                        if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && hop < 2)
                        {
                            string loc = resp.Headers["Location"];
                            Uri next;
                            if (!string.IsNullOrEmpty(loc) && Uri.TryCreate(cur, loc, out next) && next.Scheme == "https" && AllowedGetHosts.Contains(next.Host))
                            {
                                cur = next;
                                continue;
                            }
                            throw new ApiException("Disallowed redirect target");
                        }
                        return new Dictionary<string, object>
                        {
                            { "status", code },
                            { "body", ReadBounded(resp.GetResponseStream(), 4 * 1024 * 1024) }
                        };
                    }
                }
                catch (WebException we)
                {
                    HttpWebResponse er = we.Response as HttpWebResponse;
                    if (er != null)
                    {
                        using (er)
                        {
                            int code = (int)er.StatusCode;
                            if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && hop < 2)
                            {
                                string loc = er.Headers["Location"];
                                Uri next;
                                if (!string.IsNullOrEmpty(loc) && Uri.TryCreate(cur, loc, out next) && next.Scheme == "https" && AllowedGetHosts.Contains(next.Host))
                                {
                                    cur = next;
                                    continue;
                                }
                                throw new ApiException("Disallowed redirect target");
                            }
                            return new Dictionary<string, object>
                            {
                                { "status", code },
                                { "body", ReadBounded(er.GetResponseStream(), 512 * 1024) }
                            };
                        }
                    }
                    throw new ApiException(we.Message);
                }
            }
            throw new ApiException("Too many redirects");
        }

        // ------------------------------------------------------------------ lyrics MT (POST only, host-allowlisted)
        // JSON body in, {status, body} out — even on HTTP errors (caller parses the error body).
        // Mirrors Android LyricsTranslate: DeepL (form-free JSON POST), Google v2 translate, Papago ncu.
        public static Dictionary<string, object> NetPost(Dictionary<string, object> j)
        {
            string url = Json.Str(j, "url", "");
            if (!url.StartsWith("https://")) throw new ApiException("https only");
            Uri u;
            if (!Uri.TryCreate(url, UriKind.Absolute, out u) || !AllowedMtHosts.Contains(u.Host))
                throw new ApiException("host not allowed");
            string body = Json.Str(j, "body", "");
            string ctype = Json.Str(j, "contentType", "");
            int timeout = Json.Int(j, "timeout", 15000);
            if (timeout < 1000) timeout = 1000;
            if (timeout > 30000) timeout = 30000;

            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(u);
            req.Method = "POST";
            req.Timeout = timeout;
            req.ReadWriteTimeout = timeout;
            req.Accept = "application/json";
            req.UserAgent = "PrismMusic/9.5";
            req.ContentType = string.IsNullOrEmpty(ctype) ? "application/json; charset=utf-8" : ctype;
            Dictionary<string, object> hdrs = Json.Obj(j, "headers");
            if (hdrs != null)
            {
                foreach (KeyValuePair<string, object> kv in hdrs)
                {
                    if (string.IsNullOrEmpty(kv.Key) || kv.Value == null) continue;
                    string hv = Convert.ToString(kv.Value, System.Globalization.CultureInfo.InvariantCulture);
                    if (hv == null) continue;
                    if (HasCrLf(kv.Key) || HasCrLf(hv)) continue; // header-injection guard
                    req.Headers[kv.Key] = hv;
                }
            }
            byte[] bodyBytes = Encoding.UTF8.GetBytes(body);
            req.ContentLength = bodyBytes.Length;
            using (Stream st = req.GetRequestStream()) st.Write(bodyBytes, 0, bodyBytes.Length);

            try
            {
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                {
                    return new Dictionary<string, object>
                    {
                        { "status", (int)resp.StatusCode },
                        { "body", ReadBounded(resp.GetResponseStream(), 4 * 1024 * 1024) }
                    };
                }
            }
            catch (WebException we)
            {
                HttpWebResponse er = we.Response as HttpWebResponse;
                if (er != null)
                {
                    using (er)
                    {
                        return new Dictionary<string, object>
                        {
                            { "status", (int)er.StatusCode },
                            { "body", ReadBounded(er.GetResponseStream(), 512 * 1024) }
                        };
                    }
                }
                throw new ApiException(we.Message);
            }
        }

        // ------------------------------------------------------------------ YouTube Music InnerTube WEB_REMIX (SAPISIDHASH)
        static readonly object YtmCookieLock = new object();

        static void ParseCookiePairs(string raw, Dictionary<string, string> dst)
        {
            if (string.IsNullOrEmpty(raw)) return;
            foreach (string part in raw.Split(';'))
            {
                string t = part.Trim();
                int eq = t.IndexOf('=');
                if (eq > 0)
                {
                    string k = t.Substring(0, eq).Trim();
                    string v = t.Substring(eq + 1).Trim();
                    if (!string.IsNullOrEmpty(k)) dst[k] = v;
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
            foreach (string sc in setCookies)
            {
                if (string.IsNullOrEmpty(sc)) continue;
                int semi = sc.IndexOf(';');
                string kv = (semi >= 0 ? sc.Substring(0, semi) : sc).Trim();
                int eq = kv.IndexOf('=');
                if (eq <= 0) continue;
                string name = kv.Substring(0, eq).Trim();
                string val = kv.Substring(eq + 1).Trim();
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
            foreach (KeyValuePair<string, string> p in jar)
            {
                if (sb.Length > 0) sb.Append("; ");
                sb.Append(p.Key).Append('=').Append(p.Value);
            }
            return sb.ToString();
        }

        public static Dictionary<string, object> YtmPost(string endpoint, string jsonBody, bool withAuth, string continuation = null)
        {
            if (HasCrLf(continuation)) throw new ApiException("Invalid continuation");
            if (string.IsNullOrEmpty(endpoint) || (endpoint != "browse" && endpoint != "search" && endpoint != "next" && endpoint != "music/get_search_suggestions" && endpoint != "like/like" && endpoint != "like/removelike" && endpoint != "account/account_menu"))
                throw new ApiException("Invalid YTM endpoint");

            string url = "https://music.youtube.com/youtubei/v1/" + endpoint + "?prettyPrint=false";
            if (!string.IsNullOrEmpty(continuation) && endpoint == "browse")
            {
                string c = Uri.EscapeDataString(continuation);
                url = "https://music.youtube.com/youtubei/v1/browse?ctoken=" + c + "&continuation=" + c + "&type=next&prettyPrint=false";
            }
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
            req.Headers["X-YouTube-Client-Version"] = "1.20260301.01.00";
            req.Headers["Accept-Language"] = "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7";

            string cookieUsed = null;
            if (withAuth)
            {
                lock (YtmCookieLock) { cookieUsed = Vault.GetSecret("ytm_cookie"); }
                if (!string.IsNullOrEmpty(cookieUsed))
                {
                    req.Headers["Cookie"] = cookieUsed;
                    req.Headers["X-Goog-AuthUser"] = "0";
                    req.Headers["X-YouTube-Bootstrap-Logged-In"] = "true";
                    string auth = BuildSapisidHash(cookieUsed, "https://music.youtube.com");
                    if (!string.IsNullOrEmpty(auth)) req.Headers["Authorization"] = auth;
                }
            }

            byte[] payload = Encoding.UTF8.GetBytes(jsonBody ?? "{}");
            req.ContentLength = payload.Length;
            using (Stream os = req.GetRequestStream()) os.Write(payload, 0, payload.Length);

            try
            {
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                {
                    if (withAuth && !string.IsNullOrEmpty(cookieUsed))
                    {
                        string updated = MergeYtmSetCookies(cookieUsed, resp);
                        if (updated != cookieUsed) lock (YtmCookieLock) { Vault.SetSecret("ytm_cookie", updated); }
                    }
                    return new Dictionary<string, object>
                    {
                        { "status", (int)resp.StatusCode },
                        { "retryAfter", resp.Headers["Retry-After"] ?? "" },
                        { "body", ReadBounded(resp.GetResponseStream(), 8 * 1024 * 1024) }
                    };
                }
            }
            catch (WebException we)
            {
                HttpWebResponse er = we.Response as HttpWebResponse;
                if (er != null)
                {
                    using (er)
                    {
                        return new Dictionary<string, object>
                        {
                            { "status", (int)er.StatusCode },
                            { "retryAfter", er.Headers["Retry-After"] ?? "" },
                            { "body", ReadBounded(er.GetResponseStream(), 512 * 1024) }
                        };
                    }
                }
                throw new ApiException(we.Message);
            }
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
            string m = string.IsNullOrEmpty(method) ? "GET" : method.Trim().ToUpperInvariant();
            if (m != "GET" && m != "POST" && m != "PUT" && m != "DELETE")
                throw new ApiException("Disallowed HTTP method");
            string url = (!string.IsNullOrEmpty(path) && path.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                ? path
                : ("https://api.spotify.com/v1" + (path ?? ""));
            Uri u;
            if (!Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https" || !u.Host.Equals("api.spotify.com", StringComparison.OrdinalIgnoreCase))
                throw new ApiException("Disallowed Spotify API host");

            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(u);
            req.Method = m;
            req.AllowAutoRedirect = false;
            req.Timeout = 12000;
            req.ReadWriteTimeout = 15000;
            req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            req.Accept = "application/json";
            string lang = !string.IsNullOrWhiteSpace(acceptLanguage) ? acceptLanguage.Trim() : System.Globalization.CultureInfo.CurrentUICulture.Name;
            if (!string.IsNullOrWhiteSpace(lang)) req.Headers["Accept-Language"] = lang;
            if (!string.IsNullOrEmpty(bearerToken)) req.Headers["Authorization"] = "Bearer " + bearerToken;

            if (body != null || m == "PUT" || m == "POST")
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
            string m = string.IsNullOrEmpty(method) ? "GET" : method.Trim().ToUpperInvariant();
            if (m != "GET" && m != "POST" && m != "PUT" && m != "DELETE")
                throw new ApiException("Disallowed HTTP method");
            string url = (!string.IsNullOrEmpty(path) && path.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                ? path
                : ("https://openapi.tidal.com/v2" + (path ?? ""));
            Uri u;
            if (!Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https" || !u.Host.Equals("openapi.tidal.com", StringComparison.OrdinalIgnoreCase))
                throw new ApiException("Disallowed TIDAL API host");

            HttpWebRequest req = (HttpWebRequest)WebRequest.Create(u);
            req.Method = m;
            req.AllowAutoRedirect = false;
            req.Timeout = 14000;
            req.ReadWriteTimeout = 18000;
            req.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            req.Accept = "application/vnd.api+json";
            if (!string.IsNullOrEmpty(bearerToken)) req.Headers["Authorization"] = "Bearer " + bearerToken;
            if (body != null || m == "POST" || m == "PUT")
            {
                req.ContentType = "application/vnd.api+json";
                byte[] data = Encoding.UTF8.GetBytes(body ?? "");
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
            catch (WebException we)
            {
                HttpWebResponse er = we.Response as HttpWebResponse;
                if (er != null)
                {
                    using (er)
                    {
                        return new Dictionary<string, object>
                        {
                            { "status", (int)er.StatusCode },
                            { "retryAfter", er.Headers["Retry-After"] ?? "" },
                            { "body", ReadBounded(er.GetResponseStream(), 512 * 1024) }
                        };
                    }
                }
                throw new ApiException(we.Message);
            }
        }

        static string BuildSapisidHash(string cookieHeader, string origin)
        {
            string s0 = ExtractCookie(cookieHeader, "SAPISID");
            string s1 = ExtractCookie(cookieHeader, "__Secure-1PAPISID");
            string s3 = ExtractCookie(cookieHeader, "__Secure-3PAPISID");
            string primary = !string.IsNullOrEmpty(s0) ? s0 : (!string.IsNullOrEmpty(s3) ? s3 : s1);
            if (string.IsNullOrEmpty(primary)) return null;
            long ts = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;
            StringBuilder sb = new StringBuilder();
            sb.Append("SAPISIDHASH ").Append(ts).Append('_').Append(Sha1Hex(ts + " " + primary + " " + origin));
            if (!string.IsNullOrEmpty(s1)) sb.Append(" SAPISID1PHASH ").Append(ts).Append('_').Append(Sha1Hex(ts + " " + s1 + " " + origin));
            if (!string.IsNullOrEmpty(s3)) sb.Append(" SAPISID3PHASH ").Append(ts).Append('_').Append(Sha1Hex(ts + " " + s3 + " " + origin));
            return sb.ToString();
        }

        static string ExtractCookie(string all, string name)
        {
            if (string.IsNullOrEmpty(all)) return null;
            foreach (string part in all.Split(';'))
            {
                string t = part.Trim();
                int eq = t.IndexOf('=');
                if (eq > 0 && t.Substring(0, eq).Trim() == name) return t.Substring(eq + 1).Trim();
            }
            return null;
        }

        static string Sha1Hex(string s)
        {
            using (SHA1 sha = SHA1.Create())
            {
                byte[] d = sha.ComputeHash(Encoding.UTF8.GetBytes(s));
                return BitConverter.ToString(d).Replace("-", "").ToLowerInvariant();
            }
        }

        static string ReadBounded(Stream s, int maxBytes)
        {
            if (s == null) return "";
            using (s)
            using (MemoryStream ms = new MemoryStream())
            {
                byte[] buf = new byte[16384];
                int n, total = 0;
                while ((n = s.Read(buf, 0, buf.Length)) > 0)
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
