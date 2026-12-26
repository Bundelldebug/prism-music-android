using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace PrismPC
{
    /// <summary>
    /// Local Music Share (AirPlay / Samsung Music Share style) over Prism's encrypted Override TCP transport.
    /// - Host side: issues a 128-bit ephemeral shareToken allowlisting ONLY tracks in the active shared queue,
    ///   serving random-access audio byte ranges (local_open / local_chunk) and album art (local_art) encrypted end-to-end.
    /// - Client side: backs MediaServer's authenticated loopback /share-audio/ and /share-art/ endpoints with
    ///   a 128 KB LRU block cache and background read-ahead prefetch for smooth lossless playback & seeking.
    /// </summary>
    public static class LocalShare
    {
        public const int BlockSize = 131072; // 128 KB raw chunk
        const int MaxChunkLen = 196608; // 192 KB safety cap
        const long SessionTtlMs = 2L * 60L * 60L * 1000L; // 2 hours
        const int MaxHostSessions = 4;
        const int MaxRemoteSessions = 6;
        const int MaxCachedBlocks = 24; // ~3 MB

        sealed class HostSession
        {
            public string Token;
            public readonly Dictionary<string, string> AllowedPaths = new Dictionary<string, string>(StringComparer.Ordinal);
            public readonly Dictionary<string, string> RawIds = new Dictionary<string, string>(StringComparer.Ordinal);
            public long LastAccessMs;
        }

        sealed class RemoteSession
        {
            public string Id;
            public string Host;
            public int Port;
            public string AcctTag;
            public string ShareToken;
            public string PeerId;
            public string PeerName;
            public readonly Dictionary<string, RemoteTrackMeta> MetaCache = new Dictionary<string, RemoteTrackMeta>(StringComparer.Ordinal);
            public readonly Dictionary<string, byte[]> ArtCache = new Dictionary<string, byte[]>(StringComparer.Ordinal);
            public readonly Dictionary<string, byte[]> BlockCache = new Dictionary<string, byte[]>(StringComparer.Ordinal);
            public readonly LinkedList<string> BlockOrder = new LinkedList<string>();
            public readonly HashSet<string> InFlight = new HashSet<string>(StringComparer.Ordinal);
            public long LastAccessMs;
        }

        public sealed class RemoteTrackMeta
        {
            public long Size;
            public string Mime = "audio/mpeg";
        }

        static readonly object HostLock = new object();
        static readonly Dictionary<string, HostSession> HostSessions = new Dictionary<string, HostSession>(StringComparer.Ordinal);
        static readonly LinkedList<string> HostOrder = new LinkedList<string>();

        static readonly object RemoteLock = new object();
        static readonly Dictionary<string, RemoteSession> RemoteSessions = new Dictionary<string, RemoteSession>(StringComparer.Ordinal);
        static readonly LinkedList<string> RemoteOrder = new LinkedList<string>();

        static long NowMs()
        {
            return (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
        }

        static string NewHexToken(int bytes)
        {
            byte[] random = new byte[bytes];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(random);
            return BitConverter.ToString(random).Replace("-", "").ToLowerInvariant();
        }

        static string StripLocalPrefix(string id)
        {
            if (string.IsNullOrEmpty(id)) return "";
            return id.StartsWith("local:", StringComparison.OrdinalIgnoreCase) ? id.Substring(6) : id;
        }

        // ================================================================ Host (Sender) Side

        public static Dictionary<string, object> RegisterHostSession(ArrayList trackIds)
        {
            HostSession session = new HostSession { Token = NewHexToken(16), LastAccessMs = NowMs() };
            if (trackIds != null) AllowTracks(session, trackIds);
            lock (HostLock)
            {
                PruneHostLocked();
                HostSessions[session.Token] = session;
                HostOrder.AddLast(session.Token);
                while (HostOrder.Count > MaxHostSessions)
                {
                    string oldest = HostOrder.First.Value;
                    HostOrder.RemoveFirst();
                    HostSessions.Remove(oldest);
                }
            }
            return new Dictionary<string, object>
            {
                { "token", session.Token },
                { "peerId", OverrideService.MyDeviceId() },
                { "peerName", OverrideService.MyDeviceName() },
                { "port", OverrideService.CurrentTcpPort() }
            };
        }

        /// <summary>Lets a session read the files of up to 40 tracks, by the id given, the plain id and the "local:" id.</summary>
        static void AllowTracks(HostSession session, ArrayList trackIds)
        {
            int added = 0;
            foreach (object item in trackIds)
            {
                if (added >= 40) break;
                string trackId = Convert.ToString(item);
                if (string.IsNullOrEmpty(trackId)) continue;
                string rawId = StripLocalPrefix(trackId);
                string file = Library.GetPathById(rawId);
                if (string.IsNullOrEmpty(file) || !File.Exists(file)) continue;
                session.AllowedPaths[trackId] = file;
                session.RawIds[trackId] = rawId;
                foreach (string alias in new[] { rawId, "local:" + rawId })
                {
                    if (session.AllowedPaths.ContainsKey(alias)) continue;
                    session.AllowedPaths[alias] = file;
                    session.RawIds[alias] = rawId;
                }
                added++;
            }
        }

        static void PruneHostLocked()
        {
            long cutoff = NowMs() - SessionTtlMs;
            LinkedListNode<string> n = HostOrder.First;
            while (n != null)
            {
                LinkedListNode<string> next = n.Next;
                HostSession session;
                if (!HostSessions.TryGetValue(n.Value, out session) || session.LastAccessMs < cutoff)
                {
                    HostSessions.Remove(n.Value);
                    HostOrder.Remove(n);
                }
                n = next;
            }
        }

        static bool TryResolveAllowed(string token, string trackId, out string filePath, out string rawId)
        {
            filePath = null; rawId = null;
            if (string.IsNullOrEmpty(token) || string.IsNullOrEmpty(trackId)) return false;
            lock (HostLock)
            {
                PruneHostLocked();
                HostSession session;
                if (!HostSessions.TryGetValue(token, out session)) return false;
                session.LastAccessMs = NowMs();
                if (!session.AllowedPaths.TryGetValue(trackId, out filePath)) return false;
                session.RawIds.TryGetValue(trackId, out rawId);
                return !string.IsNullOrEmpty(filePath) && File.Exists(filePath);
            }
        }

        public static Dictionary<string, object> HandleLocalOpen(Dictionary<string, object> msg)
        {
            string token = Json.Str(msg, "shareToken");
            string trackId = Json.Str(msg, "trackId");
            string file, raw;
            if (!TryResolveAllowed(token, trackId, out file, out raw))
                return new Dictionary<string, object> { { "ok", false }, { "error", "Not authorized" } };
            try
            {
                FileInfo info = new FileInfo(file);
                if (!info.Exists || info.Length <= 0)
                    return new Dictionary<string, object> { { "ok", false }, { "error", "Unavailable" } };
                string artPath = Library.TrackArtPath(raw);
                return new Dictionary<string, object>
                {
                    { "ok", true },
                    { "size", info.Length },
                    { "mime", MimeForPath(file) },
                    { "hasArt", !string.IsNullOrEmpty(artPath) && File.Exists(artPath) }
                };
            }
            catch (Exception ex)
            {
                return new Dictionary<string, object> { { "ok", false }, { "error", ex.Message } };
            }
        }

        public static Dictionary<string, object> HandleLocalChunk(Dictionary<string, object> msg)
        {
            string token = Json.Str(msg, "shareToken");
            string trackId = Json.Str(msg, "trackId");
            long offset = Math.Max(0L, Json.Long(msg, "offset"));
            int wanted = Math.Max(1, Math.Min(MaxChunkLen, Json.Int(msg, "length", BlockSize)));
            string file, rawId;
            if (!TryResolveAllowed(token, trackId, out file, out rawId))
                return new Dictionary<string, object> { { "ok", false }, { "error", "Not authorized" } };
            try
            {
                using (FileStream stream = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
                    return ReadChunk(stream, offset, wanted);
            }
            catch (Exception ex)
            {
                return new Dictionary<string, object> { { "ok", false }, { "error", ex.Message } };
            }
        }

        static Dictionary<string, object> ReadChunk(FileStream stream, long offset, int wanted)
        {
            long total = stream.Length;
            if (offset >= total)
            {
                return new Dictionary<string, object>
                {
                    { "ok", true }, { "offset", offset }, { "total", total }, { "eof", true }, { "data", "" }
                };
            }
            byte[] buffer = new byte[(int)Math.Min(wanted, total - offset)];
            stream.Seek(offset, SeekOrigin.Begin);
            int got = 0;
            while (got < buffer.Length)
            {
                int count = stream.Read(buffer, got, buffer.Length - got);
                if (count <= 0) break;
                got += count;
            }
            return new Dictionary<string, object>
            {
                { "ok", true },
                { "offset", offset },
                { "total", total },
                { "eof", (offset + got) >= total },
                { "data", Convert.ToBase64String(buffer, 0, got) }
            };
        }

        public static Dictionary<string, object> HandleLocalArt(Dictionary<string, object> msg)
        {
            string token = Json.Str(msg, "shareToken");
            string trackId = Json.Str(msg, "trackId");
            string file, raw;
            if (!TryResolveAllowed(token, trackId, out file, out raw))
                return new Dictionary<string, object> { { "ok", false }, { "error", "Not authorized" } };
            return ArtReply(raw, file);
        }

        /// <summary>B1C3: the cover of the song playing on this PC right now, for a device that shows what this one plays.</summary>
        public static Dictionary<string, object> HandleNowArt(string trackId)
        {
            string raw = StripLocalPrefix(trackId ?? "");
            string file = raw.Length == 0 ? null : Library.GetPathById(raw);
            if (string.IsNullOrEmpty(file) || !File.Exists(file))
                return new Dictionary<string, object> { { "ok", false }, { "error", "Not playing" } };
            return ArtReply(raw, file);
        }

        static Dictionary<string, object> ArtReply(string raw, string file)
        {
            try
            {
                string artPath = Library.ResolveArtPathForShare(raw, file);
                if (string.IsNullOrEmpty(artPath) || !File.Exists(artPath))
                    return new Dictionary<string, object> { { "ok", false }, { "error", "No artwork" } };
                FileInfo info = new FileInfo(artPath);
                string ext = Path.GetExtension(artPath).ToLowerInvariant();
                bool isJpg = (ext == ".jpg" || ext == ".jpeg");
                if (!isJpg || info.Length <= 0 || info.Length > 220000)
                {
                    string b64Small = Library.EncodeJpegBase64(artPath);
                    if (string.IsNullOrEmpty(b64Small))
                        return new Dictionary<string, object> { { "ok", false }, { "error", "Art too large" } };
                    return new Dictionary<string, object> { { "ok", true }, { "mime", "image/jpeg" }, { "data", b64Small } };
                }
                byte[] bytes = File.ReadAllBytes(artPath);
                return new Dictionary<string, object>
                {
                    { "ok", true },
                    { "mime", "image/jpeg" },
                    { "data", Convert.ToBase64String(bytes) }
                };
            }
            catch
            {
                return new Dictionary<string, object> { { "ok", false }, { "error", "Art failed" } };
            }
        }

        static string MimeForPath(string path)
        {
            switch (Path.GetExtension(path ?? "").ToLowerInvariant())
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

        // ================================================================ Client (Receiver) Side

        public static string RegisterRemoteSession(string host, int port, string acctTag, string shareToken, string peerId, string peerName)
        {
            if (string.IsNullOrEmpty(host) || string.IsNullOrEmpty(shareToken)) return "";
            string sessionId = NewHexToken(12);
            RemoteSession session = new RemoteSession
            {
                Id = sessionId,
                Host = host,
                Port = port > 0 ? port : OverrideService.DefaultTcpPort,
                AcctTag = acctTag ?? "",
                ShareToken = shareToken,
                PeerId = peerId ?? "",
                PeerName = string.IsNullOrEmpty(peerName) ? "Prism" : peerName,
                LastAccessMs = NowMs()
            };
            lock (RemoteLock)
            {
                RemoteSessions[sessionId] = session;
                RemoteOrder.AddLast(sessionId);
                while (RemoteOrder.Count > MaxRemoteSessions)
                {
                    string drop = RemoteOrder.First.Value;
                    RemoteOrder.RemoveFirst();
                    RemoteSessions.Remove(drop);
                }
            }
            return sessionId;
        }

        static RemoteSession GetRemote(string sessionId)
        {
            if (string.IsNullOrEmpty(sessionId)) return null;
            lock (RemoteLock)
            {
                RemoteSession session;
                if (!RemoteSessions.TryGetValue(sessionId, out session)) return null;
                session.LastAccessMs = NowMs();
                return session;
            }
        }

        public static RemoteTrackMeta OpenRemote(string sessionId, string trackId)
        {
            RemoteSession session = GetRemote(sessionId);
            if (session == null || string.IsNullOrEmpty(trackId)) return null;
            lock (session)
            {
                RemoteTrackMeta cached;
                if (session.MetaCache.TryGetValue(trackId, out cached)) return cached;
            }
            try
            {
                Dictionary<string, object> resp = OverrideService.SendPayload(session.PeerId, session.Host, session.Port, session.AcctTag, new Dictionary<string, object>
                {
                    { "cmd", "local_open" },
                    { "shareToken", session.ShareToken },
                    { "trackId", trackId }
                });
                if (resp == null || !Json.Bool(resp, "ok")) return null;
                string resolvedHost = Json.Str(resp, "_resolvedHost");
                if (!string.IsNullOrEmpty(resolvedHost) && resolvedHost != session.Host) session.Host = resolvedHost;
                long size = Json.Long(resp, "size");
                if (size <= 0) return null;
                RemoteTrackMeta meta = new RemoteTrackMeta
                {
                    Size = size,
                    Mime = Json.Str(resp, "mime", "audio/mpeg")
                };
                lock (session) { session.MetaCache[trackId] = meta; }
                return meta;
            }
            catch
            {
                return null;
            }
        }

        static byte[] FetchRemoteBlock(RemoteSession session, string trackId, long blockIdx)
        {
            string key = trackId + "|" + blockIdx;
            lock (session)
            {
                byte[] cached;
                if (session.BlockCache.TryGetValue(key, out cached)) return cached;
            }
            long offset = blockIdx * (long)BlockSize;
            Dictionary<string, object> resp = OverrideService.SendPayload(session.PeerId, session.Host, session.Port, session.AcctTag, new Dictionary<string, object>
            {
                { "cmd", "local_chunk" },
                { "shareToken", session.ShareToken },
                { "trackId", trackId },
                { "offset", offset },
                { "length", BlockSize }
            });
            if (resp == null || !Json.Bool(resp, "ok")) return null;
            string resolvedHost = Json.Str(resp, "_resolvedHost");
            if (!string.IsNullOrEmpty(resolvedHost) && resolvedHost != session.Host) session.Host = resolvedHost;
            string encoded = Json.Str(resp, "data");
            byte[] bytes = string.IsNullOrEmpty(encoded) ? new byte[0] : Convert.FromBase64String(encoded);
            lock (session)
            {
                if (!session.BlockCache.ContainsKey(key))
                {
                    session.BlockCache[key] = bytes;
                    session.BlockOrder.AddLast(key);
                    while (session.BlockOrder.Count > MaxCachedBlocks)
                    {
                        string drop = session.BlockOrder.First.Value;
                        session.BlockOrder.RemoveFirst();
                        session.BlockCache.Remove(drop);
                    }
                }
            }
            return bytes;
        }

        static void SchedulePrefetch(RemoteSession session, string trackId, long nextBlock, long totalSize)
        {
            if (nextBlock * (long)BlockSize >= totalSize) return;
            string key = trackId + "|" + nextBlock;
            lock (session)
            {
                if (session.BlockCache.ContainsKey(key) || !session.InFlight.Add(key)) return;
            }
            ThreadPool.QueueUserWorkItem(delegate
            {
                try { FetchRemoteBlock(session, trackId, nextBlock); }
                catch { }
                finally { lock (session) { session.InFlight.Remove(key); } }
            });
        }

        public static byte[] ReadRemoteRange(string sessionId, string trackId, long start, int count, long totalSize)
        {
            RemoteSession session = GetRemote(sessionId);
            if (session == null || count <= 0 || start < 0 || start >= totalSize) return null;
            int want = (int)Math.Min(count, totalSize - start);
            byte[] outBuf = new byte[want];
            int copied = 0;
            long pos = start;
            while (copied < want)
            {
                long blkIdx = pos / BlockSize;
                int blkOff = (int)(pos % BlockSize);
                byte[] block = FetchRemoteBlock(session, trackId, blkIdx);
                if (block == null || block.Length <= blkOff) break;
                int take = Math.Min(want - copied, block.Length - blkOff);
                Buffer.BlockCopy(block, blkOff, outBuf, copied, take);
                copied += take;
                pos += take;
                SchedulePrefetch(session, trackId, blkIdx + 1, totalSize);
            }
            if (copied == want) return outBuf;
            byte[] trimmed = new byte[copied];
            Buffer.BlockCopy(outBuf, 0, trimmed, 0, copied);
            return trimmed;
        }

        public static byte[] ReadRemoteArt(string sessionId, string trackId)
        {
            RemoteSession session = GetRemote(sessionId);
            if (session == null || string.IsNullOrEmpty(trackId)) return null;
            lock (session)
            {
                byte[] cached;
                if (session.ArtCache.TryGetValue(trackId, out cached)) return cached;
            }
            try
            {
                Dictionary<string, object> resp = OverrideService.SendPayload(session.PeerId, session.Host, session.Port, session.AcctTag, new Dictionary<string, object>
                {
                    { "cmd", "local_art" },
                    { "shareToken", session.ShareToken },
                    { "trackId", trackId }
                });
                if (resp == null || !Json.Bool(resp, "ok")) return null;
                string resolvedHost = Json.Str(resp, "_resolvedHost");
                if (!string.IsNullOrEmpty(resolvedHost) && resolvedHost != session.Host) session.Host = resolvedHost;
                string encoded = Json.Str(resp, "data");
                if (string.IsNullOrEmpty(encoded)) return null;
                byte[] jpeg = Convert.FromBase64String(encoded);
                if (jpeg.Length > 300000) return null;
                lock (session)
                {
                    if (session.ArtCache.Count > 24) session.ArtCache.Clear();
                    session.ArtCache[trackId] = jpeg;
                }
                return jpeg;
            }
            catch
            {
                return null;
            }
        }
    }
}
