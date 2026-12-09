using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace PrismPC
{
    /// <summary>
    /// Cross-device Override discovery (UDP 48392 multicast/broadcast) + encrypted TCP handoff
    /// (AES-256-CBC + HMAC-SHA256) between Prism instances signed into the same Spotify or YouTube Music account.
    /// </summary>
    public static class OverrideService
    {
        public const int DiscoveryPort = 48392;
        public const int DefaultTcpPort = 48393;
        const string MulticastAddr = "239.255.77.83";
        const int MaxFrameBytes = 524288;
        const long MaxSkewMs = 90000;
        const long PeerOfflineCutoffMs = 35000;
        const long PeerExpireMs = 30L * 86400000L;

        static readonly object Sync = new object();
        static string deviceId = "";
        static string deviceName = DeviceNames.GetLocalOfficialName();
        static bool enabled = false;
        static string activeSource = "";
        static bool activePlaying = false;
        static string activeTrackId = "";
        static long lastSnapshotBeaconMs = 0;
        static string customHostsRaw = "";
        static readonly List<string> CustomHosts = new List<string>();
        static readonly List<string> TailscaleCache = new List<string>();
        static long tailscaleCacheMs = 0;
        static long lastDirectProbeMs = 0;
        static int probing = 0;
        static long lastSnapshotAtMs = 0;

        sealed class DerivedKey
        {
            public string RawKey;
            public string Tag;
            public byte[] EncKey;
            public byte[] MacKey;
            public byte[] BeaconEncKey;
            public byte[] BeaconMacKey;
        }

        public const int MinPasskeyLen = 6;
        const int Pbkdf2Iterations = 120000;
        const int Pbkdf2LegacyIterations = 10000;
        const string PasskeySecret = "override_passkey";
        const int MaxNonceCache = 4096;
        static readonly Dictionary<string, DerivedKey> KeyCache = new Dictionary<string, DerivedKey>(StringComparer.Ordinal);
        static readonly Dictionary<string, long> BeaconNonceTs = new Dictionary<string, long>(StringComparer.Ordinal);
        static readonly LinkedList<string> BeaconNonceOrder = new LinkedList<string>();
        static long lastProbeReplyMs = 0;

        public static string Passkey()
        {
            return (Vault.GetSecret(PasskeySecret) ?? "").Trim();
        }

        public static bool HasValidPasskey()
        {
            return Passkey().Length >= MinPasskeyLen;
        }

        public static bool SetPasskey(string value)
        {
            string v = (value ?? "").Trim();
            if (v.Length > 0 && (v.Length < MinPasskeyLen || v.Length > 128)) return false;
            Vault.SetSecret(PasskeySecret, v);
            lock (Sync) { KeyCache.Clear(); }
            return true;
        }

        sealed class PeerInfo
        {
            public string Id;
            public string Name;
            public string Platform;
            public string FormFactor;
            public string Host;
            public ulong BleAddr;
            public readonly List<string> Hosts = new List<string>();
            public int Port;
            public string MatchTag;
            public string Source;
            public bool Playing;
            public string Version;
            public string TrackId;
            public string TrackTitle;
            public string TrackArtist;
            public string TrackArt;
            public long PosMs;
            public long DurMs;
            public bool Streamable;
            public bool Online = true;
            public long LastSeenMs;
        }

        static readonly Dictionary<string, DerivedKey> KeysByTag = new Dictionary<string, DerivedKey>(StringComparer.Ordinal);
        static readonly Dictionary<string, PeerInfo> Peers = new Dictionary<string, PeerInfo>(StringComparer.Ordinal);
        static readonly Dictionary<string, long> NonceTs = new Dictionary<string, long>(StringComparer.Ordinal);
        static readonly LinkedList<string> NonceOrder = new LinkedList<string>();
        static Dictionary<string, object> lastSnapshot = new Dictionary<string, object>();

        static TcpListener tcpListener;
        static int tcpPort;
        static UdpClient udpRx;
        static volatile bool running;
        static Timer beaconTimer;

        public static Action<List<Dictionary<string, object>>> OnPeersChanged;
        public static Action<Dictionary<string, object>> OnIncomingOverride;
        public static Action<Dictionary<string, object>> OnRemoteControl;
        public static Action<Dictionary<string, object>> OnPullRequest;

        static long NowMs()
        {
            return (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
        }

        public static string MyDeviceId() { EnsureDeviceId(); return deviceId; }
        public static string MyDeviceName() { return deviceName; }
        public static int CurrentTcpPort() { lock (Sync) { return tcpPort > 0 ? tcpPort : DefaultTcpPort; } }

        static void EnsureDeviceId()
        {
            if (!string.IsNullOrEmpty(deviceId)) return;
            string saved = Vault.GetSecret("override_device_id");
            if (string.IsNullOrEmpty(saved))
            {
                byte[] b = new byte[12];
                using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(b);
                saved = "pc-" + BitConverter.ToString(b).Replace("-", "").ToLowerInvariant();
                Vault.SetSecret("override_device_id", saved);
            }
            deviceId = saved;
        }

        static byte[] Hmac(byte[] key, string data)
        {
            using (HMACSHA256 h = new HMACSHA256(key)) return h.ComputeHash(Encoding.UTF8.GetBytes(data));
        }

        // Single-block PBKDF2-HMAC-SHA256 (dkLen 32); identical to the Android implementation byte for byte.
        static byte[] Pbkdf2Sha256(byte[] password, byte[] salt, int iterations)
        {
            using (HMACSHA256 h = new HMACSHA256(password))
            {
                byte[] s1 = new byte[salt.Length + 4];
                Buffer.BlockCopy(salt, 0, s1, 0, salt.Length);
                s1[salt.Length + 3] = 1;
                byte[] u = h.ComputeHash(s1);
                byte[] t = (byte[])u.Clone();
                for (int i = 1; i < iterations; i++)
                {
                    u = h.ComputeHash(u);
                    for (int j = 0; j < t.Length; j++) t[j] ^= u[j];
                }
                return t;
            }
        }

        // Key set from the (public) account id AND the user-shared pairing passkey; null without a valid passkey.
        static DerivedKey DeriveKey(string rawKey, string passkey)
        {
            return DeriveKeyIter(rawKey, passkey, Pbkdf2Iterations);
        }

        static DerivedKey DeriveKeyIter(string rawKey, string passkey, int iterations)
        {
            string k = (rawKey ?? "").Trim().ToLowerInvariant();
            string pk = (passkey ?? "").Trim();
            if (k.Length == 0 || pk.Length < MinPasskeyLen) return null;
            string cacheKey = k + "|" + iterations + "|" + pk;
            lock (Sync)
            {
                DerivedKey hit;
                if (KeyCache.TryGetValue(cacheKey, out hit)) return hit;
            }
            byte[] master = Pbkdf2Sha256(Encoding.UTF8.GetBytes(pk), Encoding.UTF8.GetBytes("prism-override-v2|" + k), iterations);
            byte[] tagBytes = Hmac(master, "tag");
            DerivedKey dk = new DerivedKey
            {
                RawKey = k,
                Tag = BitConverter.ToString(tagBytes, 0, 8).Replace("-", "").ToLowerInvariant(),
                EncKey = Hmac(master, "enc"),
                MacKey = Hmac(master, "mac"),
                BeaconEncKey = Hmac(master, "beacon-enc"),
                BeaconMacKey = Hmac(master, "beacon-mac")
            };
            lock (Sync)
            {
                if (KeyCache.Count > 32) KeyCache.Clear();
                KeyCache[cacheKey] = dk;
            }
            return dk;
        }

        // ---- encrypted discovery beacons (v2) ----

        static bool RecordNonce(Dictionary<string, long> map, LinkedList<string> order, long ts, string nonce)
        {
            long now = NowMs();
            if (string.IsNullOrEmpty(nonce) || nonce.Length < 8) return false;
            if (Math.Abs(now - ts) > MaxSkewMs) return false;
            lock (Sync)
            {
                while (order.Count > 0)
                {
                    string oldest = order.First.Value;
                    long seenAt;
                    if (!map.TryGetValue(oldest, out seenAt) || now - seenAt > MaxSkewMs)
                    {
                        order.RemoveFirst();
                        map.Remove(oldest);
                    }
                    else break;
                }
                if (map.ContainsKey(nonce)) return false;
                map[nonce] = now;
                order.AddLast(nonce);
                while (order.Count > MaxNonceCache)
                {
                    string drop = order.First.Value;
                    order.RemoveFirst();
                    map.Remove(drop);
                }
                return true;
            }
        }

        static bool AcceptBeaconReplay(long ts, string nonce)
        {
            return RecordNonce(BeaconNonceTs, BeaconNonceOrder, ts, nonce);
        }

        static byte[] AesCbc(byte[] key, byte[] iv, byte[] data, bool encrypt)
        {
            using (AesManaged aes = new AesManaged())
            {
                aes.KeySize = 256;
                aes.Mode = CipherMode.CBC;
                aes.Padding = PaddingMode.PKCS7;
                aes.Key = key;
                aes.IV = iv;
                using (ICryptoTransform tr = encrypt ? aes.CreateEncryptor() : aes.CreateDecryptor())
                    return tr.TransformFinalBlock(data, 0, data.Length);
            }
        }

        static string EncryptBeacon(DerivedKey dk, Dictionary<string, object> inner)
        {
            inner["ts"] = NowMs();
            inner["nonce"] = NewHexNonce(8);
            byte[] iv = new byte[16];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(iv);
            string ivB64 = Convert.ToBase64String(iv);
            string ctB64 = Convert.ToBase64String(AesCbc(dk.BeaconEncKey, iv, Encoding.UTF8.GetBytes(Json.Stringify(inner)), true));
            string mac = Convert.ToBase64String(Hmac(dk.BeaconMacKey, "b2|" + dk.Tag + "|" + ivB64 + "|" + ctB64));
            return Json.Stringify(new Dictionary<string, object>
            {
                { "t", "b" }, { "v", 2 }, { "tag", dk.Tag }, { "iv", ivB64 }, { "ct", ctB64 }, { "mac", mac }
            });
        }

        static Dictionary<string, object> DecryptBeacon(Dictionary<string, object> env, out DerivedKey usedKey)
        {
            usedKey = null;
            try
            {
                if (Json.Int(env, "v") != 2) return null;
                string tag = Json.Str(env, "tag"), ivB64 = Json.Str(env, "iv"), ctB64 = Json.Str(env, "ct"), macB64 = Json.Str(env, "mac");
                if (string.IsNullOrEmpty(tag) || string.IsNullOrEmpty(ivB64) || string.IsNullOrEmpty(ctB64) || string.IsNullOrEmpty(macB64)) return null;
                DerivedKey dk;
                lock (Sync) { if (!KeysByTag.TryGetValue(tag, out dk)) return null; }
                if (!ConstantTimeEquals(Hmac(dk.BeaconMacKey, "b2|" + tag + "|" + ivB64 + "|" + ctB64), Convert.FromBase64String(macB64))) return null;
                byte[] plain = AesCbc(dk.BeaconEncKey, Convert.FromBase64String(ivB64), Convert.FromBase64String(ctB64), false);
                Dictionary<string, object> inner = Json.Parse(Encoding.UTF8.GetString(plain));
                if (!AcceptBeaconReplay(Json.Long(inner, "ts"), Json.Str(inner, "nonce"))) return null;
                usedKey = dk;
                return inner;
            }
            catch { return null; }
        }

        static string BuildProbe(DerivedKey dk)
        {
            long ts = NowMs();
            string mac = Convert.ToBase64String(Hmac(dk.BeaconMacKey, "p|" + dk.Tag + "|" + ts.ToString(System.Globalization.CultureInfo.InvariantCulture)));
            return Json.Stringify(new Dictionary<string, object> { { "t", "p" }, { "v", 2 }, { "tag", dk.Tag }, { "ts", ts }, { "mac", mac } });
        }

        static bool VerifyProbe(Dictionary<string, object> msg)
        {
            try
            {
                if (Json.Int(msg, "v") != 2) return false;
                string tag = Json.Str(msg, "tag");
                long ts = Json.Long(msg, "ts");
                DerivedKey dk;
                lock (Sync) { if (!KeysByTag.TryGetValue(tag, out dk)) return false; }
                if (Math.Abs(NowMs() - ts) > MaxSkewMs) return false;
                byte[] expected = Hmac(dk.BeaconMacKey, "p|" + tag + "|" + ts.ToString(System.Globalization.CultureInfo.InvariantCulture));
                return ConstantTimeEquals(expected, Convert.FromBase64String(Json.Str(msg, "mac")));
            }
            catch { return false; }
        }

        static readonly string[] ArtHostSuffixes = { ".scdn.co", ".spotifycdn.com", ".ytimg.com", ".ggpht.com", ".googleusercontent.com", ".mzstatic.com", ".tidal.com" };

        // Remote artwork must be a short https URL on a known music/artwork CDN; everything else becomes "".
        public static string SanitizeRemoteArtUrl(string url)
        {
            if (string.IsNullOrEmpty(url) || url.Length > 512) return "";
            Uri u;
            if (!Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https" || !string.IsNullOrEmpty(u.UserInfo)) return "";
            if (u.HostNameType != UriHostNameType.Dns) return "";
            string host = u.Host.ToLowerInvariant();
            if (host.Length == 0 || host == "localhost" || host.EndsWith(".local", StringComparison.Ordinal)) return "";
            foreach (string suf in ArtHostSuffixes)
                if (host.EndsWith(suf, StringComparison.Ordinal) || host == suf.Substring(1)) return url;
            return "";
        }

        static bool ConstantTimeEquals(byte[] a, byte[] b)
        {
            if (a == null || b == null) return false;
            int diff = a.Length ^ b.Length;
            int n = Math.Min(a.Length, b.Length);
            for (int i = 0; i < n; i++) diff |= a[i] ^ b[i];
            return diff == 0;
        }

        static string NewHexNonce(int bytes)
        {
            byte[] b = new byte[bytes];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(b);
            return BitConverter.ToString(b).Replace("-", "").ToLowerInvariant();
        }

        static bool AcceptReplay(long ts, string nonce)
        {
            return RecordNonce(NonceTs, NonceOrder, ts, nonce);
        }

        static string EncryptEnvelope(DerivedKey dk, Dictionary<string, object> payload)
        {
            string json = Json.Stringify(payload);
            byte[] plain = Encoding.UTF8.GetBytes(json);
            byte[] iv = new byte[16];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(iv);
            byte[] cipher;
            using (AesManaged aes = new AesManaged())
            {
                aes.KeySize = 256;
                aes.Mode = CipherMode.CBC;
                aes.Padding = PaddingMode.PKCS7;
                aes.Key = dk.EncKey;
                aes.IV = iv;
                using (ICryptoTransform enc = aes.CreateEncryptor())
                    cipher = enc.TransformFinalBlock(plain, 0, plain.Length);
            }
            string ivB64 = Convert.ToBase64String(iv);
            string ctB64 = Convert.ToBase64String(cipher);
            string macInput = dk.Tag + "|" + ivB64 + "|" + ctB64;
            byte[] macBytes;
            using (HMACSHA256 hmac = new HMACSHA256(dk.MacKey))
                macBytes = hmac.ComputeHash(Encoding.UTF8.GetBytes(macInput));

            Dictionary<string, object> env = new Dictionary<string, object>
            {
                { "tag", dk.Tag },
                { "iv", ivB64 },
                { "ct", ctB64 },
                { "mac", Convert.ToBase64String(macBytes) }
            };
            return Json.Stringify(env);
        }

        static Dictionary<string, object> DecryptEnvelope(string rawEnvJson, out DerivedKey usedKey)
        {
            usedKey = null;
            Dictionary<string, object> env = Json.Parse(rawEnvJson);
            string tag = Json.Str(env, "tag");
            string ivB64 = Json.Str(env, "iv");
            string ctB64 = Json.Str(env, "ct");
            string macB64 = Json.Str(env, "mac");
            if (string.IsNullOrEmpty(tag) || string.IsNullOrEmpty(ivB64) || string.IsNullOrEmpty(ctB64) || string.IsNullOrEmpty(macB64))
                return null;

            DerivedKey dk;
            lock (Sync)
            {
                if (!KeysByTag.TryGetValue(tag, out dk)) return null;
            }
            byte[] expectedMac;
            using (HMACSHA256 hmac = new HMACSHA256(dk.MacKey))
                expectedMac = hmac.ComputeHash(Encoding.UTF8.GetBytes(tag + "|" + ivB64 + "|" + ctB64));
            byte[] gotMac = Convert.FromBase64String(macB64);
            if (!ConstantTimeEquals(expectedMac, gotMac)) return null;

            byte[] iv = Convert.FromBase64String(ivB64);
            byte[] ct = Convert.FromBase64String(ctB64);
            byte[] plain;
            using (AesManaged aes = new AesManaged())
            {
                aes.KeySize = 256;
                aes.Mode = CipherMode.CBC;
                aes.Padding = PaddingMode.PKCS7;
                aes.Key = dk.EncKey;
                aes.IV = iv;
                using (ICryptoTransform dec = aes.CreateDecryptor())
                    plain = dec.TransformFinalBlock(ct, 0, ct.Length);
            }
            Dictionary<string, object> inner = Json.Parse(Encoding.UTF8.GetString(plain));
            long ts = Json.Long(inner, "ts");
            string nonce = Json.Str(inner, "nonce");
            if (!AcceptReplay(ts, nonce)) return null;
            usedKey = dk;
            return inner;
        }

        static volatile string ownFormFactor = "pc";

        public static void Configure(bool isEnabled, ArrayList accountKeys, string devName, string src, bool playing, string customHosts = null, string ff = null, string ownName = null)
        {
            string ffc = (ff ?? "").Trim().ToLowerInvariant();
            ownFormFactor = (ffc == "phone" || ffc == "foldable" || ffc == "tablet" || ffc == "watch" || ffc == "pc") ? ffc : "pc";
            EnsureDeviceId();
            bool shouldRun = false;
            bool clearPeers = false;
            lock (Sync)
            {
                enabled = isEnabled;
                string official = DeviceNames.GetLocalOfficialName();
                string own = (ownName ?? "").Trim();
                if (own.Length > 40) own = own.Substring(0, 40);
                // a name the user gave this PC for Override wins over the official model name
                deviceName = own.Length > 0 ? own : (!string.IsNullOrEmpty(official) ? official : (!string.IsNullOrEmpty(devName) ? devName.Trim() : Environment.MachineName));
                if (!string.IsNullOrEmpty(src) || Json.Obj(lastSnapshot, "track") == null)
                {
                    activeSource = src ?? "";
                    activePlaying = playing;
                }
                if (customHosts != null)
                {
                    customHostsRaw = customHosts.Trim();
                    Vault.SetSecret("override_custom_hosts", customHostsRaw);
                    CustomHosts.Clear();
                    foreach (string h in ParseHostList(customHostsRaw)) CustomHosts.Add(h);
                }
                else if (CustomHosts.Count == 0 && string.IsNullOrEmpty(customHostsRaw))
                {
                    customHostsRaw = Vault.GetSecret("override_custom_hosts") ?? "";
                    foreach (string h in ParseHostList(customHostsRaw)) CustomHosts.Add(h);
                }
                KeysByTag.Clear();
                string passkey = Passkey();
                if (isEnabled && passkey.Length >= MinPasskeyLen)
                {
                    if (accountKeys != null)
                    {
                        foreach (object item in accountKeys)
                        {
                            string ks = Convert.ToString(item);
                            DerivedKey dk = DeriveKey(ks, passkey);
                            if (dk != null) KeysByTag[dk.Tag] = dk;
                            DerivedKey leg = DeriveKeyIter(ks, passkey, Pbkdf2LegacyIterations);
                            if (leg != null && !KeysByTag.ContainsKey(leg.Tag)) KeysByTag[leg.Tag] = leg;
                        }
                    }
                    DerivedKey sharedDk = DeriveKey("prism:shared", passkey);
                    if (sharedDk != null) KeysByTag[sharedDk.Tag] = sharedDk;
                    DerivedKey sharedLeg = DeriveKeyIter("prism:shared", passkey, Pbkdf2LegacyIterations);
                    if (sharedLeg != null && !KeysByTag.ContainsKey(sharedLeg.Tag)) KeysByTag[sharedLeg.Tag] = sharedLeg;
                }
                shouldRun = enabled && KeysByTag.Count > 0;
                if (!shouldRun)
                {
                    clearPeers = Peers.Count > 0;
                    Peers.Clear();
                }
                else
                {
                    DerivedKey fbShared = SharedKeyLocked();
                    string fallbackTag = fbShared != null ? fbShared.Tag : PrimaryKeyTagLocked();
                    foreach (KeyValuePair<string, PeerInfo> kv in Peers)
                    {
                        if (string.IsNullOrEmpty(kv.Value.MatchTag) || !KeysByTag.ContainsKey(kv.Value.MatchTag))
                        {
                            kv.Value.MatchTag = fallbackTag;
                            clearPeers = true;
                        }
                    }
                    if (LoadKnownPeersLocked()) clearPeers = true;
                }
            }
            if (shouldRun) StartListeners();
            else { Stop(); DeleteTaskbarState(); }
            if (clearPeers) NotifyPeersChanged();
        }

        public static void UpdateSnapshot(Dictionary<string, object> snap)
        {
            bool changed;
            lock (Sync)
            {
                bool prevPlaying = activePlaying;
                string prevTid = activeTrackId;
                lastSnapshot = snap ?? new Dictionary<string, object>();
                lastSnapshotAtMs = NowMs();
                activeSource = Json.Str(lastSnapshot, "source");
                activePlaying = Json.Bool(lastSnapshot, "playing");
                Dictionary<string, object> tr = Json.Obj(lastSnapshot, "track");
                activeTrackId = tr != null ? Json.Str(tr, "id", Json.Str(tr, "uri")) : "";
                changed = (prevPlaying != activePlaying) || (prevTid != activeTrackId);
            }
            long now = NowMs();
            if (running && (changed || now - lastSnapshotBeaconMs > 1800))
            {
                lastSnapshotBeaconMs = now;
                ThreadPool.QueueUserWorkItem(delegate { SendBeacon(); });
            }
        }

        static string Trunc(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "";
            return s.Length <= max ? s : s.Substring(0, max);
        }

        static void AppendTrackSummary(Dictionary<string, object> dst, Dictionary<string, object> snap)
        {
            if (dst == null || snap == null) return;
            string src = Json.Str(snap, "source");
            bool stream = (src == "spotify" || src == "ytm" || src == "tidal" || src == "local");
            dst["st"] = stream;
            Dictionary<string, object> tr = Json.Obj(snap, "track");
            if (tr != null && stream)
            {
                dst["tid"] = Trunc(Json.Str(tr, "id", Json.Str(tr, "uri")), 64);
                dst["title"] = Trunc(Json.Str(tr, "title", Json.Str(tr, "name")), 60);
                dst["artist"] = Trunc(Json.Str(tr, "artist"), 48);
                dst["art"] = Trunc(Json.Str(tr, "art"), 260);
                dst["posMs"] = Math.Max(0L, Json.Long(snap, "positionMs"));
                dst["durMs"] = Math.Max(0L, Json.Long(tr, "duration"));
            }
            else
            {
                dst["tid"] = "";
                dst["title"] = "";
                dst["artist"] = "";
                dst["art"] = "";
                dst["posMs"] = 0L;
                dst["durMs"] = 0L;
            }
        }

        public static Dictionary<string, object> SelfInfo()
        {
            EnsureDeviceId();
            List<string> tags = new List<string>();
            bool isEn;
            int port;
            lock (Sync)
            {
                isEn = enabled;
                port = tcpPort;
                tags.AddRange(KeysByTag.Keys);
            }
            return new Dictionary<string, object>
            {
                { "id", deviceId },
                { "name", deviceName },
                { "port", port },
                { "enabled", isEn },
                { "running", running },
                { "hasPasskey", HasValidPasskey() },
                { "tags", tags }
            };
        }

        static bool IsSharedKeyTagLocked(string tag)
        {
            DerivedKey dk;
            return !string.IsNullOrEmpty(tag) && KeysByTag.TryGetValue(tag, out dk) && dk.RawKey == "prism:shared";
        }

        static DerivedKey SharedKeyLocked()
        {
            foreach (DerivedKey k in KeysByTag.Values) if (k != null && k.RawKey == "prism:shared") return k;
            return null;
        }

        static string PrimaryKeyTagLocked()
        {
            string fallback = "";
            foreach (DerivedKey dk in KeysByTag.Values)
            {
                if (dk == null || string.IsNullOrEmpty(dk.Tag)) continue;
                if (dk.RawKey != "prism:shared") return dk.Tag;
                if (fallback.Length == 0) fallback = dk.Tag;
            }
            return fallback;
        }

        static bool LoadKnownPeersLocked()
        {
            bool added = false;
            try
            {
                string raw = Vault.ReadStoreFile("override_known_peers", "{}");
                Dictionary<string, object> root = Json.Parse(raw);
                ArrayList arr = Json.Arr(root, "peers");
                long expiry = NowMs() - PeerExpireMs;
                foreach (object obj in arr)
                {
                    Dictionary<string, object> o = obj as Dictionary<string, object>;
                    if (o == null) continue;
                    string pid = Json.Str(o, "id");
                    string tag = Json.Str(o, "acctTag");
                    int pPort = Json.Int(o, "port", DefaultTcpPort);
                    long seen = Json.Long(o, "lastSeenMs");
                    if (string.IsNullOrEmpty(pid) || pid == deviceId || KeysByTag.Count == 0 || pPort <= 0 || seen < expiry)
                        continue;
                    if (string.IsNullOrEmpty(tag) || !KeysByTag.ContainsKey(tag)) { DerivedKey shk = SharedKeyLocked(); tag = shk != null ? shk.Tag : PrimaryKeyTagLocked(); }
                    if (Peers.ContainsKey(pid)) continue;
                    PeerInfo p = new PeerInfo
                    {
                        Id = pid,
                        Name = Json.Str(o, "name", "Prism"),
                        Platform = Json.Str(o, "platform", "android"),
                        FormFactor = Json.Str(o, "formFactor"),
                        Host = Json.Str(o, "host"),
                        Port = pPort,
                        MatchTag = tag,
                        Version = Json.Str(o, "version"),
                        LastSeenMs = seen,
                        Online = false,
                        Playing = false,
                        Streamable = false
                    };
                    ArrayList hs = Json.Arr(o, "hosts");
                    foreach (object ho in hs)
                    {
                        string h = CleanIpv4(Convert.ToString(ho));
                        if (IsAllowedPeerAdvertisedIp(h) && !p.Hosts.Contains(h)) p.Hosts.Add(h);
                    }
                    if (!string.IsNullOrEmpty(p.Host) && !p.Hosts.Contains(p.Host)) p.Hosts.Insert(0, p.Host);
                    Peers[pid] = p;
                    added = true;
                }
            }
            catch { }
            return added;
        }

        static void SaveKnownPeersAsync()
        {
            string payload;
            lock (Sync)
            {
                try
                {
                    List<PeerInfo> copy = new List<PeerInfo>(Peers.Values);
                    copy.Sort(delegate(PeerInfo a, PeerInfo b) { return b.LastSeenMs.CompareTo(a.LastSeenMs); });
                    long expiry = NowMs() - PeerExpireMs;
                    ArrayList arr = new ArrayList();
                    foreach (PeerInfo p in copy)
                    {
                        if (arr.Count >= 12) break;
                        if (string.IsNullOrEmpty(p.Id) || p.LastSeenMs < expiry) continue;
                        arr.Add(new Dictionary<string, object>
                        {
                            { "id", p.Id },
                            { "name", p.Name ?? "Prism" },
                            { "platform", p.Platform ?? "android" },
                            { "formFactor", p.FormFactor ?? "" },
                            { "host", p.Host ?? "" },
                            { "hosts", new ArrayList(p.Hosts) },
                            { "port", p.Port },
                            { "acctTag", p.MatchTag ?? "" },
                            { "version", p.Version ?? "" },
                            { "lastSeenMs", p.LastSeenMs }
                        });
                    }
                    payload = Json.Stringify(new Dictionary<string, object> { { "peers", arr } });
                }
                catch { return; }
            }
            ThreadPool.QueueUserWorkItem(delegate { try { Vault.WriteStoreFile("override_known_peers", payload); } catch { } });
        }

        public static List<Dictionary<string, object>> GetPeers()
        {
            long now = NowMs();
            long cutoff = now - PeerOfflineCutoffMs;
            long expiry = now - PeerExpireMs;
            bool changed = false;
            List<PeerInfo> snap = new List<PeerInfo>();
            lock (Sync)
            {
                List<string> dead = new List<string>();
                foreach (KeyValuePair<string, PeerInfo> kv in Peers)
                {
                    PeerInfo p = kv.Value;
                    if (p.LastSeenMs < expiry) dead.Add(kv.Key);
                    else if (p.Online && p.LastSeenMs < cutoff)
                    {
                        p.Online = false;
                        p.Playing = false;
                        p.Streamable = false;
                        p.TrackId = "";
                        p.TrackTitle = "";
                        p.TrackArtist = "";
                        p.TrackArt = "";
                        p.PosMs = 0L;
                        p.DurMs = 0L;
                        changed = true;
                    }
                }
                foreach (string k in dead) { Peers.Remove(k); changed = true; }
                snap.AddRange(Peers.Values);
            }
            snap.Sort(delegate(PeerInfo a, PeerInfo b)
            {
                if (a.Online != b.Online) return a.Online ? -1 : 1;
                return b.LastSeenMs.CompareTo(a.LastSeenMs);
            });
            List<Dictionary<string, object>> outList = new List<Dictionary<string, object>>(snap.Count);
            foreach (PeerInfo p in snap)
            {
                outList.Add(new Dictionary<string, object>
                {
                    { "id", p.Id },
                    { "name", p.Name },
                    { "platform", p.Platform },
                    { "formFactor", p.FormFactor ?? "" },
                    { "host", p.Host },
                    { "hosts", new List<string>(p.Hosts) },
                    { "port", p.Port },
                    { "acctTag", p.MatchTag },
                    { "source", p.Source },
                    { "playing", p.Playing },
                    { "online", p.Online },
                    { "lastSeenMs", p.LastSeenMs },
                    { "version", p.Version },
                    { "streamable", p.Streamable },
                    { "trackId", p.TrackId ?? "" },
                    { "trackTitle", p.TrackTitle ?? "" },
                    { "trackArtist", p.TrackArtist ?? "" },
                    { "trackArt", p.TrackArt ?? "" },
                    { "posMs", p.PosMs },
                    { "durMs", p.DurMs }
                });
            }
            if (changed) NotifyPeersChanged();
            return outList;
        }

        public static Dictionary<string, object> GetPeerById(string peerId)
        {
            if (string.IsNullOrEmpty(peerId)) return null;
            foreach (Dictionary<string, object> d in GetPeers())
            {
                if (string.Equals(Json.Str(d, "id"), peerId, StringComparison.Ordinal)) return d;
            }
            return null;
        }

        [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
        static extern bool MoveFileEx(string lpExistingFileName, string lpNewFileName, uint dwFlags);
        const uint MOVEFILE_REPLACE_EXISTING = 0x1;

        public static string ResolveTaskbarStatePath()
        {
            string custom = Environment.GetEnvironmentVariable("PRISM_OTB_STATE_FILE");
            if (!string.IsNullOrEmpty(custom)) return Path.GetFullPath(custom);
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Prism", "override-state.json");
        }

        static bool HasReparsePoint(string path)
        {
            try
            {
                if (File.Exists(path) && (File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0) return true;
                string dir = Path.GetDirectoryName(path);
                if (!string.IsNullOrEmpty(dir) && Directory.Exists(dir) && (new DirectoryInfo(dir).Attributes & FileAttributes.ReparsePoint) != 0) return true;
            }
            catch { }
            return false;
        }

        static volatile bool UiForeground = true;
        static long lastTaskbarWriteMs;
        static string lastTaskbarSig = "";

        public static void SetUiForeground(bool fg)
        {
            bool woke = fg && !UiForeground;
            UiForeground = fg;
            if (woke && running && beaconTimer != null)
            {
                try { beaconTimer.Change(100, Timeout.Infinite); } catch { }
            }
        }

        /// <summary>Atomically writes %LOCALAPPDATA%\Prism\override-state.json (schema 1) for One TaskBar.</summary>
        public static void WriteTaskbarState()
        {
            try
            {
                bool active;
                string selfId, selfName;
                List<PeerInfo> snap = new List<PeerInfo>();
                long cutoff = NowMs() - PeerOfflineCutoffMs;
                lock (Sync)
                {
                    active = running && enabled && KeysByTag.Count > 0;
                    selfId = deviceId ?? "";
                    selfName = deviceName ?? "Prism PC";
                    if (active) snap.AddRange(Peers.Values);
                }
                if (!active) { DeleteTaskbarState(); return; }

                snap.Sort(delegate(PeerInfo a, PeerInfo b)
                {
                    bool ap = a.Online && a.Playing && a.LastSeenMs >= cutoff;
                    bool bp = b.Online && b.Playing && b.LastSeenMs >= cutoff;
                    if (ap != bp) return ap ? -1 : 1;
                    return b.LastSeenMs.CompareTo(a.LastSeenMs);
                });

                ArrayList peersOut = new ArrayList();
                foreach (PeerInfo p in snap)
                {
                    if (p == null || string.IsNullOrEmpty(p.Id) || p.Id == selfId) continue;
                    bool online = p.Online && p.LastSeenMs >= cutoff;
                    bool pl = online && p.Playing;
                    peersOut.Add(new Dictionary<string, object>
                    {
                        { "id", p.Id },
                        { "name", p.Name ?? "Prism" },
                        { "platform", p.Platform ?? "android" },
                        { "formFactor", p.FormFactor ?? "" },
                        { "online", online },
                        { "playing", pl },
                        { "source", pl ? (p.Source ?? "") : "" },
                        { "title", pl ? (p.TrackTitle ?? "") : "" },
                        { "artist", pl ? (p.TrackArtist ?? "") : "" },
                        { "art", pl ? SanitizeRemoteArtUrl(p.TrackArt) : "" },
                        { "positionMs", pl ? p.PosMs : 0L },
                        { "durationMs", pl ? p.DurMs : 0L }
                    });
                }

                string sig = selfId + "|" + selfName + "|" + Json.Stringify(peersOut);
                long nowMs = NowMs();
                if (sig == lastTaskbarSig && (!activePlaying || nowMs - lastTaskbarWriteMs < 15000L)) return;

                string exePath = "";
                try { exePath = System.Windows.Forms.Application.ExecutablePath ?? ""; } catch { }
                Dictionary<string, object> doc = new Dictionary<string, object>
                {
                    { "schema", 1 },
                    { "updatedMs", nowMs },
                    { "program", exePath },
                    { "self", new Dictionary<string, object> { { "id", selfId }, { "name", selfName } } },
                    { "peers", peersOut }
                };

                string dst = ResolveTaskbarStatePath();
                string dir = Path.GetDirectoryName(dst);
                if (string.IsNullOrEmpty(dir)) return;
                Directory.CreateDirectory(dir);
                if (HasReparsePoint(dst)) return;
                string tmp = dst + ".tmp";
                File.WriteAllText(tmp, Json.Stringify(doc), new UTF8Encoding(false));
                if (!MoveFileEx(tmp, dst, MOVEFILE_REPLACE_EXISTING))
                {
                    try { if (File.Exists(dst)) File.Delete(dst); File.Move(tmp, dst); } catch { }
                }
                lastTaskbarSig = sig;
                lastTaskbarWriteMs = nowMs;
            }
            catch { }
        }

        public static void DeleteTaskbarState()
        {
            try
            {
                string dst = ResolveTaskbarStatePath();
                if (HasReparsePoint(dst)) return;
                if (File.Exists(dst)) File.Delete(dst);
                string tmp = dst + ".tmp";
                if (File.Exists(tmp)) File.Delete(tmp);
            }
            catch { }
        }

        static void NotifyPeersChanged()
        {
            WriteTaskbarState();
            Action<List<Dictionary<string, object>>> cb = OnPeersChanged;
            if (cb != null)
            {
                try { cb(GetPeers()); } catch { }
            }
        }

        static void StartListeners()
        {
            // probes of unreachable hosts block pool threads: keep enough of them that handoffs never queue behind
            int workers, io;
            ThreadPool.GetMinThreads(out workers, out io);
            if (workers < 48) ThreadPool.SetMinThreads(48, io);
            if (running) { SendBeacon(); return; }
            lock (Sync)
            {
                if (running) return;
                running = true;
                try
                {
                    try
                    {
                        tcpListener = new TcpListener(IPAddress.Any, DefaultTcpPort);
                        tcpListener.Start();
                    }
                    catch
                    {
                        tcpListener = new TcpListener(IPAddress.Any, 0);
                        tcpListener.Start();
                    }
                    tcpPort = ((IPEndPoint)tcpListener.LocalEndpoint).Port;
                    Thread tt = new Thread(TcpAcceptLoop) { IsBackground = true };
                    tt.Start();
                }
                catch
                {
                    running = false;
                    return;
                }

                try
                {
                    udpRx = new UdpClient();
                    udpRx.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                    udpRx.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));
                    try { udpRx.JoinMulticastGroup(IPAddress.Parse(MulticastAddr)); } catch { }
                    try
                    {
                        foreach (string ipStr in GetLocalIpv4s())
                        {
                            IPAddress ip;
                            if (IPAddress.TryParse(ipStr, out ip))
                            {
                                try { udpRx.JoinMulticastGroup(IPAddress.Parse(MulticastAddr), ip); } catch { }
                            }
                        }
                    }
                    catch { }
                    Thread ut = new Thread(UdpListenLoop) { IsBackground = true };
                    ut.Start();
                }
                catch { }

                beaconTimer = new Timer(delegate
                {
                    if (!running) return;
                    SendBeacon();
                    ProbeDirectHostsIfDue();
                    GetPeers(); // prunes expired peers
                    WriteTaskbarState();
                    int nextMs = (UiForeground || activePlaying) ? 5000 : 15000;
                    try { if (running && beaconTimer != null) beaconTimer.Change(nextMs, Timeout.Infinite); } catch { }
                }, null, 250, Timeout.Infinite);
                WriteTaskbarState();
                BleOverride.StartWatcher(delegate(string tagHex, ulong bleAddr)
                {
                    lock (Sync)
                    {
                        foreach (PeerInfo p in Peers.Values)
                        {
                            if (p.MatchTag == tagHex && p.BleAddr == 0) p.BleAddr = bleAddr;
                        }
                    }
                });
            }
        }

        public static void Stop()
        {
            running = false;
            BleOverride.Stop();
            DeleteTaskbarState();
            lock (Sync)
            {
                try { if (beaconTimer != null) beaconTimer.Dispose(); } catch { }
                beaconTimer = null;
                try { if (tcpListener != null) tcpListener.Stop(); } catch { }
                tcpListener = null;
                tcpPort = 0;
                try { if (udpRx != null) udpRx.Close(); } catch { }
                udpRx = null;
            }
        }

        static List<string> ParseHostList(string raw)
        {
            List<string> list = new List<string>();
            if (string.IsNullOrWhiteSpace(raw)) return list;
            foreach (string part in raw.Split(new[] { ',', ';', ' ', '\t', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
            {
                string h = part.Trim();
                if (!string.IsNullOrEmpty(h) && !h.StartsWith("127.", StringComparison.Ordinal) && h != "::1" && !list.Contains(h))
                    list.Add(h);
            }
            return list;
        }

        static List<string> GetLocalIpv4s()
        {
            List<string> ips = new List<string>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                        {
                            string ip = ua.Address.ToString();
                            if (!ips.Contains(ip)) ips.Add(ip);
                        }
                    }
                }
            }
            catch { }
            return ips;
        }

        static List<string> GetTailscaleIps()
        {
            long now = NowMs();
            lock (Sync)
            {
                if (now - tailscaleCacheMs < 20000) return new List<string>(TailscaleCache);
                tailscaleCacheMs = now;
            }
            List<string> found = new List<string>();
            string[] tsBins = {
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Tailscale", "tailscale.exe"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Tailscale", "tailscale.exe")
            };
            foreach (string bin in tsBins)
            {
                if (found.Count > 0) break;
                if (string.IsNullOrEmpty(bin) || !File.Exists(bin)) continue;
                try
                {
                    ProcessStartInfo psi = new ProcessStartInfo(bin, "status --json")
                {
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true
                };
                using (Process pr = Process.Start(psi))
                {
                    if (pr != null)
                    {
                        string outStr = pr.StandardOutput.ReadToEnd();
                        pr.WaitForExit(1800);
                        if (!string.IsNullOrEmpty(outStr))
                        {
                            Dictionary<string, object> j = Json.Parse(outStr);
                            Dictionary<string, object> peerMap = Json.Obj(j, "Peer");
                            if (peerMap != null)
                            {
                                foreach (object pv in peerMap.Values)
                                {
                                    Dictionary<string, object> pm = pv as Dictionary<string, object>;
                                    if (pm == null || !Json.Bool(pm, "Online", true)) continue;
                                    ArrayList tsIps = Json.Arr(pm, "TailscaleIPs");
                                    foreach (object ipObj in tsIps)
                                    {
                                        string ip = Convert.ToString(ipObj);
                                        if (!string.IsNullOrEmpty(ip) && ip.IndexOf('.') > 0 && !found.Contains(ip))
                                            found.Add(ip);
                                    }
                                }
                            }
                        }
                    }
                }
                }
                catch { }
            }
            lock (Sync)
            {
                TailscaleCache.Clear();
                TailscaleCache.AddRange(found);
            }
            return found;
        }

        static void RememberHost(string host)
        {
            if (string.IsNullOrEmpty(host) || host.StartsWith("127.", StringComparison.Ordinal)) return;
            try
            {
                List<string> cur = ParseHostList(Vault.GetSecret("override_known_hosts"));
                cur.Remove(host);
                cur.Insert(0, host);
                if (cur.Count > 8) cur = cur.GetRange(0, 8);
                Vault.SetSecret("override_known_hosts", string.Join(",", cur.ToArray()));
            }
            catch { }
        }

        // B1A4: addresses other devices told us about (a phone cannot list the tailnet like "tailscale status" here)
        static readonly List<string> GossipHosts = new List<string>();

        static string HostPart(string h)
        {
            if (string.IsNullOrEmpty(h)) return "";
            int col = h.LastIndexOf(':');
            return col > 0 ? h.Substring(0, col) : h;
        }

        /** Addresses of every Prism device we know (and the whole tailnet), shared inside encrypted hellos. */
        static List<string> ShareableHosts()
        {
            List<string> outH = new List<string>();
            List<string> mine = GetLocalIpv4s();
            foreach (string h in CollectDirectHosts())
            {
                string hp = HostPart(h);
                if (!IsAllowedPeerAdvertisedIp(hp) || mine.Contains(hp) || outH.Contains(h)) continue;
                outH.Add(h);
                if (outH.Count >= 24) break;
            }
            return outH;
        }

        static void LearnHosts(ArrayList arr)
        {
            if (arr == null) return;
            List<string> mine = GetLocalIpv4s();
            lock (Sync)
            {
                foreach (object o in arr)
                {
                    string h = (o as string ?? "").Trim();
                    string hp = HostPart(h);
                    if (h.Length == 0 || h.Length > 64 || !IsAllowedPeerAdvertisedIp(hp) || mine.Contains(hp) || GossipHosts.Contains(h)) continue;
                    GossipHosts.Add(h);
                    if (GossipHosts.Count > 32) GossipHosts.RemoveAt(0);
                }
            }
        }

        static List<string> CollectDirectHosts()
        {
            List<string> hosts = new List<string>();
            lock (Sync)
            {
                foreach (string h in CustomHosts) if (!hosts.Contains(h)) hosts.Add(h);
                foreach (string h in GossipHosts) if (!hosts.Contains(h)) hosts.Add(h);
                foreach (PeerInfo p in Peers.Values)
                {
                    foreach (string h in p.Hosts) if (!string.IsNullOrEmpty(h) && !hosts.Contains(h)) hosts.Add(h);
                }
            }
            foreach (string h in ParseHostList(Vault.GetSecret("override_known_hosts"))) if (!hosts.Contains(h)) hosts.Add(h);
            foreach (string h in GetTailscaleIps()) if (!hosts.Contains(h)) hosts.Add(h);
            return hosts;
        }

        static string CleanIpv4(string raw)
        {
            if (string.IsNullOrEmpty(raw)) return "";
            string s = raw.Trim();
            if (s.StartsWith("::ffff:", StringComparison.OrdinalIgnoreCase)) s = s.Substring(7);
            return s.IndexOf(':') >= 0 ? "" : s;
        }

        static bool IsPrivateLanIpv4(string ip)
        {
            if (string.IsNullOrEmpty(ip)) return false;
            if (ip.StartsWith("192.168.", StringComparison.Ordinal) || ip.StartsWith("10.", StringComparison.Ordinal)) return true;
            if (ip.StartsWith("172.", StringComparison.Ordinal))
            {
                string[] p = ip.Split('.');
                int b;
                return p.Length == 4 && int.TryParse(p[1], out b) && b >= 16 && b <= 31;
            }
            return false;
        }

        static bool IsAllowedPeerAdvertisedIp(string ip)
        {
            if (string.IsNullOrEmpty(ip)) return false;
            string[] parts = ip.Split('.');
            if (parts.Length != 4) return false;
            int a, b, c, d;
            if (!int.TryParse(parts[0], out a) || !int.TryParse(parts[1], out b)
                || !int.TryParse(parts[2], out c) || !int.TryParse(parts[3], out d)) return false;
            if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255 || d < 0 || d > 255) return false;
            if (a == 10) return true;
            if (a == 192 && b == 168) return true;
            if (a == 172 && b >= 16 && b <= 31) return true;
            if (a == 100 && b >= 64 && b <= 127) return true;
            if (a == 169 && b == 254) return true;
            return false;
        }

        static void UpsertPeer(string pid, string nm, string plat, string ff, string primaryHost, int pPort,
            string matchTag, string src, bool pl, string ver, ArrayList ipsArr, Dictionary<string, object> meta)
        {
            primaryHost = CleanIpv4(primaryHost);
            if (string.IsNullOrEmpty(pid) || pid == deviceId || pPort <= 0 || pPort > 65535) return;
            string resolved = DeviceNames.ResolveFriendlyName(nm);
            if (string.IsNullOrEmpty(resolved)) resolved = string.IsNullOrEmpty(nm) ? "Prism" : nm;
            string tid = meta != null ? Json.Str(meta, "tid") : "";
            string tTitle = meta != null ? Json.Str(meta, "title") : "";
            string tArtist = meta != null ? Json.Str(meta, "artist") : "";
            string tArt = SanitizeRemoteArtUrl(meta != null ? Json.Str(meta, "art") : "");
            long posMs = meta != null ? Math.Max(0L, Json.Long(meta, "posMs")) : 0L;
            long durMs = meta != null ? Math.Max(0L, Json.Long(meta, "durMs")) : 0L;
            bool streamable = meta != null && Json.Bool(meta, "st", src == "spotify" || src == "ytm" || src == "tidal" || src == "local");

            bool changed = false;
            bool persist = false;
            lock (Sync)
            {
                PeerInfo existing;
                if (!Peers.TryGetValue(pid, out existing))
                {
                    existing = new PeerInfo { Id = pid };
                    Peers[pid] = existing;
                    changed = true;
                    persist = true;
                }
                // Preserve account-specific (sp:/ytm:) tag over prism:shared so A1B7 & A1C1 peers stay 100% compatible
                string effectiveTag = matchTag;
                if (IsSharedKeyTagLocked(matchTag) && !string.IsNullOrEmpty(existing.MatchTag)
                    && KeysByTag.ContainsKey(existing.MatchTag) && !IsSharedKeyTagLocked(existing.MatchTag))
                {
                    effectiveTag = existing.MatchTag;
                }
                if (!existing.Online || existing.Name != resolved || existing.Host != primaryHost || existing.Port != pPort)
                    persist = true;
                if (!existing.Online || existing.Name != resolved || existing.Host != primaryHost || existing.Port != pPort || existing.MatchTag != effectiveTag || existing.Source != src || existing.Playing != pl
                    || existing.Streamable != streamable || existing.TrackId != tid || existing.TrackArt != tArt
                    || (!string.IsNullOrEmpty(ff) && existing.FormFactor != ff))
                    changed = true;
                existing.Online = true;
                existing.Name = resolved;
                existing.Platform = plat;
                if (!string.IsNullOrEmpty(ff)) existing.FormFactor = ff;
                existing.Host = primaryHost;
                existing.Port = pPort;
                existing.MatchTag = effectiveTag;
                existing.Source = src;
                existing.Playing = pl;
                existing.Streamable = streamable;
                existing.TrackId = tid;
                existing.TrackTitle = tTitle;
                existing.TrackArtist = tArtist;
                existing.TrackArt = tArt;
                existing.PosMs = posMs;
                existing.DurMs = durMs;
                existing.Version = ver;
                existing.LastSeenMs = NowMs();
                if (!string.IsNullOrEmpty(primaryHost))
                {
                    if (!existing.Hosts.Contains(primaryHost)) { existing.Hosts.Insert(0, primaryHost); persist = true; }
                    else if (existing.Hosts[0] != primaryHost) { existing.Hosts.Remove(primaryHost); existing.Hosts.Insert(0, primaryHost); }
                }
                if (ipsArr != null)
                {
                    foreach (object ipObj in ipsArr)
                    {
                        string ip = CleanIpv4(Convert.ToString(ipObj));
                        if (IsAllowedPeerAdvertisedIp(ip) && !existing.Hosts.Contains(ip))
                        {
                            existing.Hosts.Add(ip);
                            persist = true;
                        }
                    }
                }
            }
            RememberHost(primaryHost);
            if (persist) SaveKnownPeersAsync();
            if (changed) NotifyPeersChanged();
        }

        public static void Probe()
        {
            if (!running) return;
            EnsureDeviceId();
            List<DerivedKey> dks;
            lock (Sync) { dks = new List<DerivedKey>(KeysByTag.Values); }
            foreach (DerivedKey dk in dks) BroadcastUdp(Encoding.UTF8.GetBytes(BuildProbe(dk)));
            SendBeacon();
            ThreadPool.QueueUserWorkItem(delegate { ProbeDirectHostsNow(); });
            lastSweepMs = 0;
            MaybeSweepLan();
        }

        static void ProbeDirectHostsIfDue()
        {
            long now = NowMs();
            long interval = (UiForeground || activePlaying) ? 15000L : 60000L;
            MaybeSweepLan();
            if (now - lastDirectProbeMs < interval) return;
            ThreadPool.QueueUserWorkItem(delegate { ProbeDirectHostsNow(); });
        }

        // B1A4: same-LAN discovery without Tailscale. Routers often drop broadcast/multicast between clients,
        // so knock on the override TCP port of every address in our own /24 (or smaller) LAN subnets.
        static int sweeping = 0;
        static long lastSweepMs = 0;

        static void MaybeSweepLan()
        {
            long now = NowMs();
            if (now - lastSweepMs < (UiForeground ? 90000L : 600000L)) return;
            if (Interlocked.CompareExchange(ref sweeping, 1, 0) != 0) return;
            lastSweepMs = now;
            ThreadPool.QueueUserWorkItem(delegate
            {
                try
                {
                    List<string> targets = new List<string>();
                    foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                    {
                        if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                        foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                        {
                            if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                            string ip = ua.Address.ToString();
                            if (!IsPrivateLanIpv4(ip)) continue;
                            int prefix = 24;
                            try { prefix = ua.PrefixLength; } catch { }
                            prefix = Math.Max(24, Math.Min(30, prefix));
                            string[] p = ip.Split('.');
                            int d = int.Parse(p[3]);
                            int size = 1 << (32 - prefix);
                            int bse = d & ~(size - 1);
                            for (int i = 1; i < size - 1; i++)
                            {
                                int h = bse + i;
                                if (h == d) continue;
                                string t = p[0] + "." + p[1] + "." + p[2] + "." + h;
                                if (!targets.Contains(t)) targets.Add(t);
                            }
                        }
                    }
                    if (targets.Count == 0) return;
                    List<string> found = new List<string>();
                    List<TcpClient> clients = new List<TcpClient>();
                    List<IAsyncResult> waits = new List<IAsyncResult>();
                    foreach (string t in targets)
                    {
                        TcpClient cl = new TcpClient();
                        clients.Add(cl);
                        try { waits.Add(cl.BeginConnect(t, DefaultTcpPort, null, null)); } catch { waits.Add(null); }
                    }
                    Thread.Sleep(700);
                    for (int i = 0; i < clients.Count; i++)
                    {
                        try { if (waits[i] != null && waits[i].IsCompleted && clients[i].Connected) found.Add(targets[i]); } catch { }
                        try { clients[i].Close(); } catch { }
                    }
                    if (found.Count == 0) return;
                    bool added = false;
                    lock (Sync)
                    {
                        foreach (string h in found)
                        {
                            if (GossipHosts.Contains(h)) continue;
                            GossipHosts.Add(h);
                            added = true;
                            if (GossipHosts.Count > 32) GossipHosts.RemoveAt(0);
                        }
                    }
                    if (added) ProbeDirectHostsNow();
                }
                catch { }
                finally { Interlocked.Exchange(ref sweeping, 0); }
            });
        }

        static void ProbeDirectHostsNow()
        {
            if (!running) return;
            lastDirectProbeMs = NowMs();
            List<string> targets = CollectDirectHosts();
            if (targets.Count == 0 || Interlocked.CompareExchange(ref probing, 1, 0) != 0) return;
            List<DerivedKey> dks;
            string nm, src;
            bool pl;
            int myPort;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) { Interlocked.Exchange(ref probing, 0); return; }
                dks = new List<DerivedKey>(KeysByTag.Values);
                nm = deviceName; src = activeSource; pl = activePlaying; myPort = tcpPort;
            }
            List<string> myIps = GetLocalIpv4s();
            List<string> shareHosts = ShareableHosts();
            CountdownEvent done = new CountdownEvent(targets.Count);
            foreach (string rawTarget in targets)
            {
                string targetStr = rawTarget;
                ThreadPool.QueueUserWorkItem(delegate
                {
                    try
                    {
                        string host = targetStr;
                        int tPort = DefaultTcpPort;
                        int col = targetStr.LastIndexOf(':');
                        int parsed;
                        if (col > 0 && col < targetStr.Length - 1 && int.TryParse(targetStr.Substring(col + 1), out parsed))
                        {
                            tPort = parsed;
                            host = targetStr.Substring(0, col);
                        }
                        if (!myIps.Contains(host) && !host.StartsWith("127.", StringComparison.Ordinal))
                        {
                            foreach (DerivedKey dk in dks)
                            {
                                try
                                {
                                    Dictionary<string, object> body = new Dictionary<string, object>
                                    {
                                        { "cmd", "hello" },
                                        { "knownHosts", shareHosts },
                                        { "senderId", deviceId },
                                        { "senderName", nm },
                                        { "senderPlatform", "windows" },
                                        { "ff", ownFormFactor },
                                        { "senderPort", myPort },
                                        { "src", src },
                                        { "playing", pl },
                                        { "ips", myIps },
                                        { "ver", AppInfo.Version },
                                        { "ts", NowMs() },
                                        { "nonce", NewHexNonce(12) }
                                    };
                                    lock (Sync) { AppendTrackSummary(body, lastSnapshot); }
                                    string env = EncryptEnvelope(dk, body);
                                    using (TcpClient cl = new TcpClient())
                                    {
                                        IAsyncResult ar = cl.BeginConnect(host, tPort, null, null);
                                        if (!ar.AsyncWaitHandle.WaitOne(1200)) continue;
                                        cl.EndConnect(ar);
                                        cl.ReceiveTimeout = 2000;
                                        cl.SendTimeout = 2000;
                                        NetworkStream ns = cl.GetStream();
                                        WriteFrame(ns, env);
                                        string rawResp = ReadFrame(ns);
                                        if (string.IsNullOrEmpty(rawResp)) continue;
                                        DerivedKey rdk;
                                        Dictionary<string, object> dec = DecryptEnvelope(rawResp, out rdk);
                                        if (dec != null && Json.Bool(dec, "ok"))
                                        {
                                            LearnHosts(Json.Arr(dec, "knownHosts"));
                                            UpsertPeer(
                                                Json.Str(dec, "deviceId"),
                                                Json.Str(dec, "deviceName", "Prism"),
                                                Json.Str(dec, "platform", "android"),
                                                Json.Str(dec, "ff", ""),
                                                host,
                                                Json.Int(dec, "port", tPort),
                                                dk.Tag,
                                                Json.Str(dec, "src"),
                                                Json.Bool(dec, "playing"),
                                                Json.Str(dec, "ver"),
                                                Json.Arr(dec, "ips"),
                                                dec
                                            );
                                        }
                                    }
                                }
                                catch { }
                            }
                        }
                    }
                    finally { done.Signal(); }
                });
            }
            done.Wait(2200);
            Interlocked.Exchange(ref probing, 0);
        }

        static void SendBeacon()
        {
            if (!running || tcpPort <= 0) return;
            EnsureDeviceId();
            List<DerivedKey> dks;
            string nm, src;
            bool pl;
            Dictionary<string, object> snapCopy;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) return;
                dks = new List<DerivedKey>(KeysByTag.Values);
                nm = deviceName;
                src = activeSource;
                pl = activePlaying;
                snapCopy = lastSnapshot;
            }
            List<string> ips = GetLocalIpv4s();
            foreach (DerivedKey dk in dks)
            {
                Dictionary<string, object> inner = new Dictionary<string, object>
                {
                    { "id", deviceId },
                    { "name", nm },
                    { "plat", "windows" },
                    { "ff", ownFormFactor },
                    { "port", tcpPort },
                    { "ips", ips },
                    { "src", src },
                    { "playing", pl },
                    { "ver", AppInfo.Version }
                };
                AppendTrackSummary(inner, snapCopy);
                if (Encoding.UTF8.GetByteCount(Json.Stringify(inner)) > 900) inner.Remove("art");
                byte[] bytes = Encoding.UTF8.GetBytes(EncryptBeacon(dk, inner));
                if (bytes.Length <= 1400) BroadcastUdp(bytes);
            }
        }

        static void BroadcastUdp(byte[] bytes)
        {
            try
            {
                IPEndPoint mEp = new IPEndPoint(IPAddress.Parse(MulticastAddr), DiscoveryPort);
                IPEndPoint bEp = new IPEndPoint(IPAddress.Broadcast, DiscoveryPort);
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        // Bind TX socket per interface IP so VPN default routes don't capture local LAN broadcasts
                        try
                        {
                            using (UdpClient tx = new UdpClient(new IPEndPoint(ua.Address, 0)))
                            {
                                tx.EnableBroadcast = true;
                                if (ua.IPv4Mask != null)
                                {
                                    byte[] ipB = ua.Address.GetAddressBytes();
                                    byte[] maskB = ua.IPv4Mask.GetAddressBytes();
                                    byte[] bc = new byte[4];
                                    for (int i = 0; i < 4; i++) bc[i] = (byte)(ipB[i] | (maskB[i] ^ 255));
                                    try { tx.Send(bytes, bytes.Length, new IPEndPoint(new IPAddress(bc), DiscoveryPort)); } catch { }
                                }
                                try { tx.Send(bytes, bytes.Length, bEp); } catch { }
                                try { tx.Send(bytes, bytes.Length, mEp); } catch { }
                            }
                        }
                        catch { }
                    }
                }
                List<string> direct = CollectDirectHosts();
                if (direct.Count > 0)
                {
                    using (UdpClient utx = new UdpClient())
                    {
                        foreach (string rawH in direct)
                        {
                            int cIdx = rawH.LastIndexOf(':');
                            string h = cIdx > 0 ? rawH.Substring(0, cIdx) : rawH;
                            try { utx.Send(bytes, bytes.Length, h, DiscoveryPort); } catch { }
                        }
                    }
                }
            }
            catch { }
        }

        static void UdpListenLoop()
        {
            while (running && udpRx != null)
            {
                try
                {
                    IPEndPoint remote = new IPEndPoint(IPAddress.Any, 0);
                    byte[] data = udpRx.Receive(ref remote);
                    if (data == null || data.Length == 0 || data.Length > 2048) continue;
                    string s = Encoding.UTF8.GetString(data);
                    Dictionary<string, object> msg = Json.Parse(s);
                    string t = Json.Str(msg, "t");
                    lock (Sync) { if (!enabled) continue; }

                    if (t == "p")
                    {
                        // only answer authenticated probes, and not more often than every 1.5 s
                        if (VerifyProbe(msg) && NowMs() - lastProbeReplyMs > 1500)
                        {
                            lastProbeReplyMs = NowMs();
                            SendBeacon();
                        }
                        continue;
                    }
                    if (t != "b") continue;

                    DerivedKey used;
                    Dictionary<string, object> inner = DecryptBeacon(msg, out used);
                    if (inner == null || used == null) continue;
                    string pid = Json.Str(inner, "id");
                    if (string.IsNullOrEmpty(pid) || pid == deviceId) continue;
                    int pPort = Json.Int(inner, "port");
                    if (pPort <= 0 || pPort > 65535) continue;
                    UpsertPeer(
                        pid,
                        Json.Str(inner, "name", "Prism"),
                        Json.Str(inner, "plat", "android"),
                        Json.Str(inner, "ff", ""),
                        remote.Address.ToString(),
                        pPort,
                        used.Tag,
                        Json.Str(inner, "src"),
                        Json.Bool(inner, "playing"),
                        Json.Str(inner, "ver"),
                        Json.Arr(inner, "ips"),
                        inner
                    );
                }
                catch
                {
                    if (!running) break;
                    Thread.Sleep(150);
                }
            }
        }

        static void TcpAcceptLoop()
        {
            while (running && tcpListener != null)
            {
                try
                {
                    TcpClient cl = tcpListener.AcceptTcpClient();
                    Thread inbound = new Thread(delegate() { HandleTcpClient(cl); });
                    inbound.IsBackground = true;
                    inbound.Start();
                }
                catch
                {
                    if (!running) break;
                    Thread.Sleep(100);
                }
            }
        }

        static string ReadFrame(NetworkStream ns)
        {
            byte[] lenBuf = ReadExact(ns, 4);
            if (lenBuf == null) return null;
            int len = (lenBuf[0] << 24) | (lenBuf[1] << 16) | (lenBuf[2] << 8) | lenBuf[3];
            if (len <= 0 || len > MaxFrameBytes) return null;
            byte[] body = ReadExact(ns, len);
            return body == null ? null : Encoding.UTF8.GetString(body);
        }

        static void WriteFrame(NetworkStream ns, string text)
        {
            byte[] b = Encoding.UTF8.GetBytes(text ?? "{}");
            byte[] hdr = new byte[4];
            hdr[0] = (byte)((b.Length >> 24) & 0xFF);
            hdr[1] = (byte)((b.Length >> 16) & 0xFF);
            hdr[2] = (byte)((b.Length >> 8) & 0xFF);
            hdr[3] = (byte)(b.Length & 0xFF);
            ns.Write(hdr, 0, 4);
            ns.Write(b, 0, b.Length);
            ns.Flush();
        }

        static byte[] ReadExact(NetworkStream ns, int count)
        {
            byte[] buf = new byte[count];
            int off = 0;
            while (off < count)
            {
                int n = ns.Read(buf, off, count - off);
                if (n <= 0) return null;
                off += n;
            }
            return buf;
        }

        static void HandleTcpClient(TcpClient client)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 6000;
                    client.SendTimeout = 6000;
                    NetworkStream ns = client.GetStream();
                    bool isEn;
                    lock (Sync) { isEn = enabled; }
                    if (!isEn) return;

                    string raw = ReadFrame(ns);
                    if (string.IsNullOrEmpty(raw)) return;
                    DerivedKey dk;
                    Dictionary<string, object> msg = DecryptEnvelope(raw, out dk);
                    if (msg == null || dk == null) return;

                    string cmd = Json.Str(msg, "cmd");
                    Dictionary<string, object> resp = new Dictionary<string, object>
                    {
                        { "ok", true },
                        { "ts", NowMs() },
                        { "nonce", NewHexNonce(12) },
                        { "deviceName", deviceName },
                        { "deviceId", deviceId },
                        { "platform", "windows" }
                    };

                    if (cmd == "override")
                    {
                        string src = Json.Str(msg, "source");
                        if (src != "spotify" && src != "ytm" && src != "tidal" && src != "local") return;
                        Dictionary<string, object> fwd = new Dictionary<string, object>(msg);
                        fwd["senderHost"] = CleanIpv4(((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString());
                        fwd["acctTag"] = dk.Tag;
                        Action<Dictionary<string, object>> cb = OnIncomingOverride;
                        if (cb != null) cb(fwd);
                    }
                    else if (cmd == "local_open")
                    {
                        foreach (KeyValuePair<string, object> kv in LocalShare.HandleLocalOpen(msg)) resp[kv.Key] = kv.Value;
                    }
                    else if (cmd == "local_chunk")
                    {
                        foreach (KeyValuePair<string, object> kv in LocalShare.HandleLocalChunk(msg)) resp[kv.Key] = kv.Value;
                    }
                    else if (cmd == "local_art")
                    {
                        foreach (KeyValuePair<string, object> kv in LocalShare.HandleLocalArt(msg)) resp[kv.Key] = kv.Value;
                    }
                    else if (cmd == "pull_override")
                    {
                        string sh = CleanIpv4(((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString());
                        Dictionary<string, object> fwd = new Dictionary<string, object>(msg);
                        fwd["senderHost"] = sh;
                        fwd["acctTag"] = dk.Tag;
                        UpsertPeer(
                            Json.Str(msg, "senderId"),
                            Json.Str(msg, "senderName", "Prism"),
                            Json.Str(msg, "senderPlatform", "android"),
                            Json.Str(msg, "ff", ""),
                            sh,
                            Json.Int(msg, "senderPort", DefaultTcpPort),
                            dk.Tag,
                            Json.Str(msg, "src"),
                            false,
                            Json.Str(msg, "ver"),
                            Json.Arr(msg, "ips"),
                            msg
                        );
                        // "inline": the puller takes the song from this very reply, so nothing has to connect back to it
                        if (Json.Bool(msg, "inline") && !CopyLiveSnapshot(resp))
                        {
                            resp["ok"] = false;
                            resp["error"] = "재생 중인 곡이 없어요";
                        }
                        else
                        {
                            Action<Dictionary<string, object>> pcb = OnPullRequest;
                            if (pcb != null) pcb(fwd);
                        }
                    }
                    else if (cmd == "hello")
                    {
                        resp["port"] = tcpPort;
                        resp["ff"] = ownFormFactor;
                        resp["ips"] = GetLocalIpv4s();
                        resp["src"] = activeSource;
                        resp["playing"] = activePlaying;
                        resp["ver"] = AppInfo.Version;
                        resp["knownHosts"] = ShareableHosts();
                        LearnHosts(Json.Arr(msg, "knownHosts"));
                        lock (Sync) { AppendTrackSummary(resp, lastSnapshot); }
                        string sh = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();
                        UpsertPeer(
                            Json.Str(msg, "senderId"),
                            Json.Str(msg, "senderName", "Prism"),
                            Json.Str(msg, "senderPlatform", "android"),
                            Json.Str(msg, "ff", ""),
                            sh,
                            Json.Int(msg, "senderPort", DefaultTcpPort),
                            dk.Tag,
                            Json.Str(msg, "src"),
                            Json.Bool(msg, "playing"),
                            Json.Str(msg, "ver"),
                            Json.Arr(msg, "ips"),
                            msg
                        );
                    }
                    else if (cmd == "control")
                    {
                        string act = Json.Str(msg, "action");
                        if (act == "reclaim") CopyLiveSnapshot(resp);
                        Dictionary<string, object> fwd = new Dictionary<string, object>(msg);
                        fwd["acctTag"] = dk.Tag;
                        Action<Dictionary<string, object>> cb = OnRemoteControl;
                        if (cb != null) cb(fwd);
                    }
                    else
                    {
                        resp["ok"] = false;
                        resp["error"] = "Unknown command";
                    }

                    WriteFrame(ns, EncryptEnvelope(dk, resp));
                }
                catch { }
            }
        }

        /// <summary>Puts the current song into a reply, with the position moved up to this moment.</summary>
        static bool CopyLiveSnapshot(Dictionary<string, object> resp)
        {
            Dictionary<string, object> snapCopy = null;
            long deltaMs = 0;
            lock (Sync)
            {
                if (Json.Obj(lastSnapshot, "track") == null) return false;
                snapCopy = new Dictionary<string, object>(lastSnapshot);
                if (Json.Bool(lastSnapshot, "playing"))
                    deltaMs = Math.Max(0L, Math.Min(600000L, NowMs() - lastSnapshotAtMs));
            }
            foreach (KeyValuePair<string, object> kv in snapCopy) resp[kv.Key] = kv.Value;
            if (deltaMs > 0)
                resp["positionMs"] = Json.Long(snapCopy, "positionMs") + deltaMs;
            if (Json.Str(snapCopy, "source") == "local" && Json.Obj(snapCopy, "share") == null)
            {
                ArrayList tids = new ArrayList();
                ArrayList q = Json.Arr(snapCopy, "queue");
                ArrayList normQ = new ArrayList();
                if (q != null)
                {
                    foreach (object item in q)
                    {
                        Dictionary<string, object> t = item as Dictionary<string, object>;
                        if (t != null)
                        {
                            string id = Json.Str(t, "rawId", Json.Str(t, "id"));
                            if (!string.IsNullOrEmpty(id)) tids.Add(id);
                            Dictionary<string, object> tc = new Dictionary<string, object>(t);
                            tc["art"] = "";
                            string rawClean = id.StartsWith("local:", StringComparison.OrdinalIgnoreCase) ? id.Substring(6) : id;
                            string fp = Library.GetPathById(rawClean);
                            if (!string.IsNullOrEmpty(fp) && File.Exists(fp))
                            {
                                try { tc["fileSize"] = new FileInfo(fp).Length; } catch { }
                            }
                            if (string.IsNullOrEmpty(Json.Str(tc, "originDeviceId"))) tc["originDeviceId"] = deviceId;
                            if (string.IsNullOrEmpty(Json.Str(tc, "originTrackId"))) tc["originTrackId"] = rawClean;
                            normQ.Add(tc);
                        }
                    }
                }
                Dictionary<string, object> curT = Json.Obj(snapCopy, "track");
                if (curT != null)
                {
                    string cid = Json.Str(curT, "rawId", Json.Str(curT, "id"));
                    if (!string.IsNullOrEmpty(cid) && !tids.Contains(cid)) tids.Add(cid);
                    Dictionary<string, object> cc = new Dictionary<string, object>(curT);
                    cc["art"] = "";
                    string rawClean = cid.StartsWith("local:", StringComparison.OrdinalIgnoreCase) ? cid.Substring(6) : cid;
                    string fp = Library.GetPathById(rawClean);
                    if (!string.IsNullOrEmpty(fp) && File.Exists(fp))
                    {
                        try { cc["fileSize"] = new FileInfo(fp).Length; } catch { }
                    }
                    if (string.IsNullOrEmpty(Json.Str(cc, "originDeviceId"))) cc["originDeviceId"] = deviceId;
                    if (string.IsNullOrEmpty(Json.Str(cc, "originTrackId"))) cc["originTrackId"] = rawClean;
                    resp["track"] = cc;
                }
                if (normQ.Count > 0) resp["queue"] = normQ;
                if (tids.Count > 0) resp["share"] = LocalShare.RegisterHostSession(tids);
            }
            return true;
        }

        sealed class Link
        {
            public TcpClient Client;
            public string Host;
            public int Port;
        }

        /// <summary>Connects to every candidate address at once (the first gets a head start) and keeps the first answer.</summary>
        static Link Race(List<KeyValuePair<string, int>> candidates)
        {
            object gate = new object();
            Link winner = null;
            bool closed = false;
            int pending = candidates.Count;
            ManualResetEvent signal = new ManualResetEvent(false);
            for (int i = 0; i < candidates.Count; i++)
            {
                KeyValuePair<string, int> at = candidates[i];
                int delay = i == 0 ? 0 : 220;
                Thread t = new Thread(delegate()
                {
                    TcpClient cl = null;
                    try
                    {
                        if (delay > 0) Thread.Sleep(delay);
                        bool skip;
                        lock (gate) { skip = closed || winner != null; }
                        if (!skip)
                        {
                            cl = new TcpClient();
                            IAsyncResult ar = cl.BeginConnect(at.Key, at.Value, null, null);
                            if (ar.AsyncWaitHandle.WaitOne(2600))
                            {
                                cl.EndConnect(ar);
                                lock (gate)
                                {
                                    if (!closed && winner == null)
                                    {
                                        winner = new Link { Client = cl, Host = at.Key, Port = at.Value };
                                        cl = null;
                                        signal.Set();
                                    }
                                }
                            }
                        }
                    }
                    catch { }
                    finally
                    {
                        if (cl != null) { try { cl.Close(); } catch { } }
                        lock (gate) { if (--pending == 0) signal.Set(); }
                    }
                });
                t.IsBackground = true;
                t.Start();
            }
            signal.WaitOne(3400);
            lock (gate) { closed = true; return winner; }
        }

        public static Dictionary<string, object> SendPayload(string host, int port, string acctTag, Dictionary<string, object> payload)
        {
            EnsureDeviceId();
            if (string.IsNullOrEmpty(host) || port <= 0 || port > 65535)
                throw new ApiException("잘못된 기기 주소");

            DerivedKey dk = null;
            lock (Sync)
            {
                if (!enabled) throw new ApiException("오버라이드가 꺼져 있어요");
                if (!string.IsNullOrEmpty(acctTag)) KeysByTag.TryGetValue(acctTag, out dk);
                if (dk == null)
                {
                    foreach (PeerInfo p in Peers.Values)
                    {
                        if ((p.Host == host || p.Hosts.Contains(host)) && !string.IsNullOrEmpty(p.MatchTag) && KeysByTag.TryGetValue(p.MatchTag, out dk))
                            break;
                    }
                }
                // not our own account key: the other device may not be signed into that account,
                // and the passkey-only shared key is the one every device with the same passkey holds
                if (dk == null) dk = SharedKeyLocked();
                if (dk == null) foreach (DerivedKey any in KeysByTag.Values) { dk = any; break; }
                if (dk == null)
                    throw new ApiException("계정 인증 키가 일치하지 않아요");
            }
            DerivedKey sharedDk;
            lock (Sync) { sharedDk = SharedKeyLocked(); }
            bool sharedTried = sharedDk == null || sharedDk == dk;

            Dictionary<string, object> body = payload != null ? new Dictionary<string, object>(payload) : new Dictionary<string, object>();
            body["v"] = 1;
            body["ts"] = NowMs();
            body["nonce"] = NewHexNonce(12);
            body["senderId"] = deviceId;
            body["senderName"] = deviceName;
            body["senderPlatform"] = "windows";
            body["ff"] = ownFormFactor;
            lock (Sync) { if (tcpPort > 0) body["senderPort"] = tcpPort; }

            string env = EncryptEnvelope(dk, body);
            List<string> tryHosts = new List<string> { host };
            ulong peerBleAddr = 0;
            lock (Sync)
            {
                foreach (PeerInfo p in Peers.Values)
                {
                    if (p.Host == host || p.Hosts.Contains(host))
                    {
                        foreach (string h in p.Hosts) if (!string.IsNullOrEmpty(h) && !tryHosts.Contains(h)) tryHosts.Add(h);
                        if (p.BleAddr != 0) peerBleAddr = p.BleAddr;
                    }
                }
            }
            int[] portsToTry = (port == DefaultTcpPort) ? new[] { port } : new[] { port, DefaultTcpPort };
            Exception lastErr = null;
            List<KeyValuePair<string, int>> candidates = new List<KeyValuePair<string, int>>();
            foreach (int tp in portsToTry)
                foreach (string h in tryHosts) candidates.Add(new KeyValuePair<string, int>(h, tp));
            while (candidates.Count > 0)
            {
                Link link = Race(candidates);
                if (link == null) break;
                bool delivered = false;
                bool retryShared = false;
                try
                {
                    using (link.Client)
                    {
                        link.Client.ReceiveTimeout = 8000;
                        link.Client.SendTimeout = 5000;
                        NetworkStream ns = link.Client.GetStream();
                        WriteFrame(ns, env);
                        delivered = true;
                        string rawResp = ReadFrame(ns);
                        DerivedKey rdk;
                        Dictionary<string, object> dec = string.IsNullOrEmpty(rawResp) ? null : DecryptEnvelope(rawResp, out rdk);
                        if (dec != null) { dec["_resolvedHost"] = link.Host; RememberHost(link.Host); return dec; }
                        lastErr = new ApiException("응답 서명 검증 실패");
                        // an empty reply means the peer dropped it: most likely it lacks the key we used
                        retryShared = !sharedTried;
                    }
                }
                catch (IOException ex)
                {
                    // a slow reply: the command may have arrived, and sending it again would be rejected as a replay
                    SocketException se = ex.InnerException as SocketException;
                    if (delivered && se != null && se.SocketErrorCode == SocketError.TimedOut)
                        throw new ApiException("대상 기기의 응답이 늦어요");
                    lastErr = ex;
                    retryShared = delivered && !sharedTried;
                }
                catch (Exception ex) { lastErr = ex; }
                if (retryShared)
                {
                    sharedTried = true;
                    dk = sharedDk;
                    body["nonce"] = NewHexNonce(12);
                    body["ts"] = NowMs();
                    env = EncryptEnvelope(dk, body);
                    candidates.Insert(0, new KeyValuePair<string, int>(link.Host, link.Port));
                    continue;
                }
                string bad = link.Host;
                candidates.RemoveAll(delegate(KeyValuePair<string, int> c) { return c.Key == bad; });
            }
            // Cross-Wi-Fi / Sleeping Android Peer Fallback: BLE Wake burst + BLE GATT encrypted transfer (skip for high-bandwidth local_* streams)
            string cmdName = Json.Str(body, "cmd");
            if (!cmdName.StartsWith("local_", StringComparison.Ordinal))
            {
                BleOverride.EmitWakeBurst(acctTag, deviceId);
                ulong resolvedBle = BleOverride.FindBleAddress(acctTag, peerBleAddr);
                if (resolvedBle != 0)
                {
                    string bleRespRaw = BleOverride.SendGattEnvelopeBlocking(resolvedBle, env);
                    if (!string.IsNullOrEmpty(bleRespRaw))
                    {
                        DerivedKey rdk;
                        Dictionary<string, object> bleDec = DecryptEnvelope(bleRespRaw, out rdk);
                        if (bleDec != null) return bleDec;
                    }
                }
            }
            throw new ApiException(lastErr != null ? lastErr.Message : "대상 기기에 연결하지 못했어요");
        }

        public static Dictionary<string, object> RequestPull(string host, int port, string acctTag)
        {
            Dictionary<string, object> payload = new Dictionary<string, object>
            {
                { "cmd", "pull_override" },
                { "inline", true },
                { "ff", ownFormFactor },
                { "ips", GetLocalIpv4s() },
                { "ver", AppInfo.Version }
            };
            return SendPayload(host, port, acctTag, payload);
        }
    }
}
