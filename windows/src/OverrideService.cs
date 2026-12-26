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
            string passkey = (value ?? "").Trim();
            if (passkey.Length > 0 && (passkey.Length < MinPasskeyLen || passkey.Length > 128)) return false;
            Vault.SetSecret(PasskeySecret, passkey);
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
                byte[] random = new byte[12];
                using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(random);
                saved = "pc-" + BitConverter.ToString(random).Replace("-", "").ToLowerInvariant();
                Vault.SetSecret("override_device_id", saved);
            }
            deviceId = saved;
        }

        static byte[] Hmac(byte[] key, string data)
        {
            using (HMACSHA256 hmac = new HMACSHA256(key)) return hmac.ComputeHash(Encoding.UTF8.GetBytes(data));
        }

        static readonly Dictionary<string, byte[]> Pbkdf2RawCache = new Dictionary<string, byte[]>(StringComparer.Ordinal);

        // Single-block PBKDF2-HMAC-SHA256 (dkLen 32); Rust fast-path with managed fallback, byte-identical to Android.
        static byte[] Pbkdf2Sha256(byte[] password, byte[] salt, int iterations)
        {
            string ckey = Convert.ToBase64String(password) + "|" + Convert.ToBase64String(salt) + "|" + iterations + "|32";
            lock (Sync)
            {
                byte[] hit;
                if (Pbkdf2RawCache.TryGetValue(ckey, out hit)) return hit;
            }
            byte[] result = NativeRust.Pbkdf2Sha256(password, salt, iterations, 32);
            if (result == null)
            {
                using (HMACSHA256 hmac = new HMACSHA256(password))
                {
                    byte[] firstInput = new byte[salt.Length + 4];
                    Buffer.BlockCopy(salt, 0, firstInput, 0, salt.Length);
                    firstInput[salt.Length + 3] = 1;
                    byte[] block = hmac.ComputeHash(firstInput);
                    result = (byte[])block.Clone();
                    for (int i = 1; i < iterations; i++)
                    {
                        block = hmac.ComputeHash(block);
                        for (int j = 0; j < result.Length; j++) result[j] ^= block[j];
                    }
                }
            }
            lock (Sync)
            {
                if (Pbkdf2RawCache.Count > 64) Pbkdf2RawCache.Clear();
                Pbkdf2RawCache[ckey] = result;
            }
            return result;
        }

        // Key set from the (public) account id AND the user-shared pairing passkey; null without a valid passkey.
        static DerivedKey DeriveKey(string rawKey, string passkey)
        {
            return DeriveKeyIter(rawKey, passkey, Pbkdf2Iterations);
        }

        static DerivedKey DeriveKeyIter(string rawKey, string passkey, int iterations)
        {
            string account = (rawKey ?? "").Trim().ToLowerInvariant();
            string secret = (passkey ?? "").Trim();
            if (account.Length == 0 || secret.Length < MinPasskeyLen) return null;
            string cacheKey = account + "|" + iterations + "|" + secret;
            lock (Sync)
            {
                DerivedKey cached;
                if (KeyCache.TryGetValue(cacheKey, out cached)) return cached;
            }
            byte[] master = Pbkdf2Sha256(Encoding.UTF8.GetBytes(secret), Encoding.UTF8.GetBytes("prism-override-v2|" + account), iterations);
            byte[] tagBytes = Hmac(master, "tag");
            DerivedKey derived = new DerivedKey
            {
                RawKey = account,
                Tag = BitConverter.ToString(tagBytes, 0, 8).Replace("-", "").ToLowerInvariant(),
                EncKey = Hmac(master, "enc"),
                MacKey = Hmac(master, "mac"),
                BeaconEncKey = Hmac(master, "beacon-enc"),
                BeaconMacKey = Hmac(master, "beacon-mac")
            };
            lock (Sync)
            {
                if (KeyCache.Count > 32) KeyCache.Clear();
                KeyCache[cacheKey] = derived;
            }
            return derived;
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
            Uri address;
            if (!Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != "https" || !string.IsNullOrEmpty(address.UserInfo)) return "";
            if (address.HostNameType != UriHostNameType.Dns) return "";
            string host = address.Host.ToLowerInvariant();
            if (host.Length == 0 || host == "localhost" || host.EndsWith(".local", StringComparison.Ordinal)) return "";
            foreach (string suffix in ArtHostSuffixes)
                if (host.EndsWith(suffix, StringComparison.Ordinal) || host == suffix.Substring(1)) return url;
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
            byte[] random = new byte[bytes];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(random);
            return BitConverter.ToString(random).Replace("-", "").ToLowerInvariant();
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

            byte[] plain = DecryptAes(dk.EncKey, Convert.FromBase64String(ivB64), Convert.FromBase64String(ctB64));
            Dictionary<string, object> inner = Json.Parse(Encoding.UTF8.GetString(plain));
            long ts = Json.Long(inner, "ts");
            string nonce = Json.Str(inner, "nonce");
            if (!AcceptReplay(ts, nonce)) return null;
            usedKey = dk;
            return inner;
        }

        static byte[] DecryptAes(byte[] key, byte[] iv, byte[] cipherText)
        {
            using (AesManaged aes = new AesManaged())
            {
                aes.KeySize = 256;
                aes.Mode = CipherMode.CBC;
                aes.Padding = PaddingMode.PKCS7;
                aes.Key = key;
                aes.IV = iv;
                using (ICryptoTransform decryptor = aes.CreateDecryptor())
                    return decryptor.TransformFinalBlock(cipherText, 0, cipherText.Length);
            }
        }

        static volatile string ownFormFactor = "pc";

        public static void Configure(bool isEnabled, ArrayList accountKeys, string devName, string src, bool playing, string customHosts = null, string ff = null, string ownName = null)
        {
            string cleanFormFactor = (ff ?? "").Trim().ToLowerInvariant();
            ownFormFactor = (cleanFormFactor == "phone" || cleanFormFactor == "foldable" || cleanFormFactor == "tablet" || cleanFormFactor == "watch" || cleanFormFactor == "pc" || cleanFormFactor == "tv") ? cleanFormFactor : "pc";
            EnsureDeviceId();
            bool shouldRun;
            bool peersChanged;
            lock (Sync)
            {
                enabled = isEnabled;
                deviceName = ChooseDeviceName(devName, ownName);
                if (!string.IsNullOrEmpty(src) || Json.Obj(lastSnapshot, "track") == null)
                {
                    activeSource = src ?? "";
                    activePlaying = playing;
                }
                LoadCustomHostsLocked(customHosts);
                DeriveKeysLocked(isEnabled, accountKeys);
                shouldRun = enabled && KeysByTag.Count > 0;
                peersChanged = shouldRun ? RefreshPeersLocked() : Peers.Count > 0;
                if (!shouldRun) Peers.Clear();
            }
            if (shouldRun) { StartListeners(); StartBleServer(); }
            else { Stop(); DeleteTaskbarState(); }
            if (peersChanged) NotifyPeersChanged();
        }

        /// <summary>A name the user gave this PC for Override wins over the official model name.</summary>
        static string ChooseDeviceName(string devName, string ownName)
        {
            string official = DeviceNames.GetLocalOfficialName();
            string own = (ownName ?? "").Trim();
            if (own.Length > 40) own = own.Substring(0, 40);
            if (own.Length > 0) return own;
            if (!string.IsNullOrEmpty(official)) return official;
            return !string.IsNullOrEmpty(devName) ? devName.Trim() : Environment.MachineName;
        }

        static void LoadCustomHostsLocked(string customHosts)
        {
            if (customHosts != null)
            {
                customHostsRaw = customHosts.Trim();
                Vault.SetSecret("override_custom_hosts", customHostsRaw);
                CustomHosts.Clear();
                foreach (string host in ParseHostList(customHostsRaw)) CustomHosts.Add(host);
            }
            else if (CustomHosts.Count == 0 && string.IsNullOrEmpty(customHostsRaw))
            {
                customHostsRaw = Vault.GetSecret("override_custom_hosts") ?? "";
                foreach (string host in ParseHostList(customHostsRaw)) CustomHosts.Add(host);
            }
        }

        static void DeriveKeysLocked(bool isEnabled, ArrayList accountKeys)
        {
            KeysByTag.Clear();
            string passkey = Passkey();
            if (!isEnabled || passkey.Length < MinPasskeyLen) return;
            if (accountKeys != null)
            {
                foreach (object item in accountKeys) AddKeyLocked(Convert.ToString(item), passkey);
            }
            AddKeyLocked("prism:shared", passkey);
        }

        /// <summary>The current key, and the one older versions derive from the same passkey.</summary>
        static void AddKeyLocked(string account, string passkey)
        {
            DerivedKey current = DeriveKey(account, passkey);
            if (current != null) KeysByTag[current.Tag] = current;
            DerivedKey legacy = DeriveKeyIter(account, passkey, Pbkdf2LegacyIterations);
            if (legacy != null && !KeysByTag.ContainsKey(legacy.Tag)) KeysByTag[legacy.Tag] = legacy;
        }

        /// <summary>Peers whose key is gone fall back to the shared key; true when the list changed.</summary>
        static bool RefreshPeersLocked()
        {
            bool changed = false;
            string fallbackTag = SharedOrPrimaryTagLocked();
            foreach (PeerInfo peer in Peers.Values)
            {
                if (!string.IsNullOrEmpty(peer.MatchTag) && KeysByTag.ContainsKey(peer.MatchTag)) continue;
                peer.MatchTag = fallbackTag;
                changed = true;
            }
            return LoadKnownPeersLocked() || changed;
        }

        static string SharedOrPrimaryTagLocked()
        {
            DerivedKey shared = SharedKeyLocked();
            return shared != null ? shared.Tag : PrimaryKeyTagLocked();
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
                Dictionary<string, object> track = Json.Obj(lastSnapshot, "track");
                activeTrackId = track != null ? Json.Str(track, "id", Json.Str(track, "uri")) : "";
                changed = (prevPlaying != activePlaying) || (prevTid != activeTrackId);
            }
            long now = NowMs();
            if (running && (changed || now - lastSnapshotBeaconMs > 1800))
            {
                lastSnapshotBeaconMs = now;
                ThreadPool.QueueUserWorkItem(delegate { SendBeacon(); });
            }
        }

        static string Trunc(string text, int max)
        {
            if (string.IsNullOrEmpty(text)) return "";
            return text.Length <= max ? text : text.Substring(0, max);
        }

        static void AppendTrackSummary(Dictionary<string, object> target, Dictionary<string, object> snap)
        {
            if (target == null || snap == null) return;
            string source = Json.Str(snap, "source");
            bool stream = (source == "spotify" || source == "ytm" || source == "tidal" || source == "local");
            target["st"] = stream;
            Dictionary<string, object> track = Json.Obj(snap, "track");
            if (track != null && stream)
            {
                target["tid"] = Trunc(Json.Str(track, "id", Json.Str(track, "uri")), 64);
                target["title"] = Trunc(Json.Str(track, "title", Json.Str(track, "name")), 60);
                target["artist"] = Trunc(Json.Str(track, "artist"), 48);
                target["art"] = Trunc(Json.Str(track, "art"), 260);
                target["posMs"] = Math.Max(0L, Json.Long(snap, "positionMs"));
                target["durMs"] = Math.Max(0L, Json.Long(track, "duration"));
            }
            else
            {
                target["tid"] = "";
                target["title"] = "";
                target["artist"] = "";
                target["art"] = "";
                target["posMs"] = 0L;
                target["durMs"] = 0L;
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
            foreach (DerivedKey key in KeysByTag.Values) if (key != null && key.RawKey == "prism:shared") return key;
            return null;
        }

        static string PrimaryKeyTagLocked()
        {
            string fallback = "";
            foreach (DerivedKey key in KeysByTag.Values)
            {
                if (key == null || string.IsNullOrEmpty(key.Tag)) continue;
                if (key.RawKey != "prism:shared") return key.Tag;
                if (fallback.Length == 0) fallback = key.Tag;
            }
            return fallback;
        }

        static bool LoadKnownPeersLocked()
        {
            bool added = false;
            try
            {
                Dictionary<string, object> root = Json.Parse(Vault.ReadStoreFile("override_known_peers", "{}"));
                long expiry = NowMs() - PeerExpireMs;
                foreach (object item in Json.Arr(root, "peers"))
                {
                    Dictionary<string, object> saved = item as Dictionary<string, object>;
                    if (saved == null) continue;
                    string peerId = Json.Str(saved, "id");
                    if (string.IsNullOrEmpty(peerId) || peerId == deviceId || KeysByTag.Count == 0
                        || Json.Int(saved, "port", DefaultTcpPort) <= 0 || Json.Long(saved, "lastSeenMs") < expiry) continue;
                    if (Peers.ContainsKey(peerId)) continue;
                    Peers[peerId] = ReadSavedPeerLocked(peerId, saved);
                    added = true;
                }
            }
            catch { }
            return added;
        }

        static PeerInfo ReadSavedPeerLocked(string peerId, Dictionary<string, object> saved)
        {
            string tag = Json.Str(saved, "acctTag");
            if (string.IsNullOrEmpty(tag) || !KeysByTag.ContainsKey(tag)) tag = SharedOrPrimaryTagLocked();
            PeerInfo peer = new PeerInfo
            {
                Id = peerId,
                Name = Json.Str(saved, "name", "Prism"),
                Platform = Json.Str(saved, "platform", "android"),
                FormFactor = Json.Str(saved, "formFactor"),
                Host = Json.Str(saved, "host"),
                Port = Json.Int(saved, "port", DefaultTcpPort),
                MatchTag = tag,
                Version = Json.Str(saved, "version"),
                LastSeenMs = Json.Long(saved, "lastSeenMs"),
                Online = false,
                Playing = false,
                Streamable = false
            };
            foreach (object item in Json.Arr(saved, "hosts"))
            {
                string host = CleanIpv4(Convert.ToString(item));
                if (IsAllowedPeerAdvertisedIp(host) && !peer.Hosts.Contains(host) && !IsOwnHost(host) && peer.Hosts.Count < MaxPeerHosts) peer.Hosts.Add(host);
            }
            if (IsOwnHost(peer.Host)) peer.Host = "";
            if (!string.IsNullOrEmpty(peer.Host) && !peer.Hosts.Contains(peer.Host)) peer.Hosts.Insert(0, peer.Host);
            return peer;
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
                    ArrayList saved = new ArrayList();
                    foreach (PeerInfo peer in copy)
                    {
                        if (saved.Count >= 12) break;
                        if (string.IsNullOrEmpty(peer.Id) || peer.LastSeenMs < expiry) continue;
                        saved.Add(new Dictionary<string, object>
                        {
                            { "id", peer.Id },
                            { "name", peer.Name ?? "Prism" },
                            { "platform", peer.Platform ?? "android" },
                            { "formFactor", peer.FormFactor ?? "" },
                            { "host", peer.Host ?? "" },
                            { "hosts", new ArrayList(peer.Hosts) },
                            { "port", peer.Port },
                            { "acctTag", peer.MatchTag ?? "" },
                            { "version", peer.Version ?? "" },
                            { "lastSeenMs", peer.LastSeenMs }
                        });
                    }
                    payload = Json.Stringify(new Dictionary<string, object> { { "peers", saved } });
                }
                catch { return; }
            }
            ThreadPool.QueueUserWorkItem(delegate { try { Vault.WriteStoreFile("override_known_peers", payload); } catch { } });
        }

        public static List<Dictionary<string, object>> GetPeers()
        {
            bool changed;
            List<PeerInfo> snap;
            lock (Sync)
            {
                changed = PrunePeersLocked(NowMs());
                snap = new List<PeerInfo>(Peers.Values);
            }
            snap.Sort(delegate(PeerInfo a, PeerInfo b)
            {
                if (a.Online != b.Online) return a.Online ? -1 : 1;
                return b.LastSeenMs.CompareTo(a.LastSeenMs);
            });
            List<Dictionary<string, object>> outList = new List<Dictionary<string, object>>(snap.Count);
            foreach (PeerInfo peer in snap) outList.Add(DescribePeer(peer));
            if (changed) NotifyPeersChanged();
            return outList;
        }

        /// <summary>Drops devices not seen for a long time and marks silent ones offline; true when something changed.</summary>
        static bool PrunePeersLocked(long now)
        {
            bool changed = false;
            List<string> dead = new List<string>();
            foreach (KeyValuePair<string, PeerInfo> kv in Peers)
            {
                PeerInfo peer = kv.Value;
                if (peer.LastSeenMs < now - PeerExpireMs) dead.Add(kv.Key);
                else if (peer.Online && peer.LastSeenMs < now - PeerOfflineCutoffMs)
                {
                    peer.Online = false;
                    peer.Playing = false;
                    peer.Streamable = false;
                    peer.TrackId = "";
                    peer.TrackTitle = "";
                    peer.TrackArtist = "";
                    peer.TrackArt = "";
                    peer.PosMs = 0L;
                    peer.DurMs = 0L;
                    changed = true;
                }
            }
            foreach (string peerId in dead) { Peers.Remove(peerId); changed = true; }
            return changed;
        }

        static Dictionary<string, object> DescribePeer(PeerInfo peer)
        {
            return new Dictionary<string, object>
            {
                { "id", peer.Id },
                { "name", peer.Name },
                { "platform", peer.Platform },
                { "formFactor", peer.FormFactor ?? "" },
                { "host", peer.Host },
                { "hosts", new List<string>(peer.Hosts) },
                { "port", peer.Port },
                { "acctTag", peer.MatchTag },
                { "source", peer.Source },
                { "playing", peer.Playing },
                { "online", peer.Online },
                { "lastSeenMs", peer.LastSeenMs },
                { "version", peer.Version },
                { "streamable", peer.Streamable },
                { "trackId", peer.TrackId ?? "" },
                { "trackTitle", peer.TrackTitle ?? "" },
                { "trackArtist", peer.TrackArtist ?? "" },
                { "trackArt", peer.TrackArt ?? "" },
                { "posMs", peer.PosMs },
                { "durMs", peer.DurMs }
            };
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

                ArrayList peersOut = DescribeTaskbarPeers(snap, selfId, cutoff);
                string signature = selfId + "|" + selfName + "|" + Json.Stringify(peersOut);
                long nowMs = NowMs();
                if (signature == lastTaskbarSig && (!activePlaying || nowMs - lastTaskbarWriteMs < 15000L)) return;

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

                if (!ReplaceTaskbarFile(Json.Stringify(doc))) return;
                lastTaskbarSig = signature;
                lastTaskbarWriteMs = nowMs;
            }
            catch { }
        }

        /// <summary>The other devices for One TaskBar, the one that is playing first.</summary>
        static ArrayList DescribeTaskbarPeers(List<PeerInfo> snap, string selfId, long cutoff)
        {
            snap.Sort(delegate(PeerInfo a, PeerInfo b)
            {
                bool aPlaying = a.Online && a.Playing && a.LastSeenMs >= cutoff;
                bool bPlaying = b.Online && b.Playing && b.LastSeenMs >= cutoff;
                if (aPlaying != bPlaying) return aPlaying ? -1 : 1;
                return b.LastSeenMs.CompareTo(a.LastSeenMs);
            });

            ArrayList peersOut = new ArrayList();
            foreach (PeerInfo peer in snap)
            {
                if (peer == null || string.IsNullOrEmpty(peer.Id) || peer.Id == selfId) continue;
                bool online = peer.Online && peer.LastSeenMs >= cutoff;
                bool playing = online && peer.Playing;
                peersOut.Add(new Dictionary<string, object>
                {
                    { "id", peer.Id },
                    { "name", peer.Name ?? "Prism" },
                    { "platform", peer.Platform ?? "android" },
                    { "formFactor", peer.FormFactor ?? "" },
                    { "online", online },
                    { "playing", playing },
                    { "source", playing ? (peer.Source ?? "") : "" },
                    { "title", playing ? (peer.TrackTitle ?? "") : "" },
                    { "artist", playing ? (peer.TrackArtist ?? "") : "" },
                    { "art", playing ? SanitizeRemoteArtUrl(peer.TrackArt) : "" },
                    { "positionMs", playing ? peer.PosMs : 0L },
                    { "durationMs", playing ? peer.DurMs : 0L }
                });
            }
            return peersOut;
        }

        static bool ReplaceTaskbarFile(string json)
        {
            string path = ResolveTaskbarStatePath();
            string dir = Path.GetDirectoryName(path);
            if (string.IsNullOrEmpty(dir)) return false;
            Directory.CreateDirectory(dir);
            if (HasReparsePoint(path)) return false;
            string tempFile = path + ".tmp";
            File.WriteAllText(tempFile, json, new UTF8Encoding(false));
            if (!MoveFileEx(tempFile, path, MOVEFILE_REPLACE_EXISTING))
            {
                try { if (File.Exists(path)) File.Delete(path); File.Move(tempFile, path); } catch { }
            }
            return true;
        }

        public static void DeleteTaskbarState()
        {
            try
            {
                string path = ResolveTaskbarStatePath();
                if (HasReparsePoint(path)) return;
                if (File.Exists(path)) File.Delete(path);
                string tempFile = path + ".tmp";
                if (File.Exists(tempFile)) File.Delete(tempFile);
            }
            catch { }
        }

        static void NotifyPeersChanged()
        {
            WriteTaskbarState();
            Action<List<Dictionary<string, object>>> callback = OnPeersChanged;
            if (callback != null)
            {
                try { callback(GetPeers()); } catch { }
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
                try { StartTcpListener(); }
                catch
                {
                    running = false;
                    return;
                }
                try { StartUdpListener(); } catch { }

                beaconTimer = new Timer(delegate { OnBeaconTimer(); }, null, 250, Timeout.Infinite);
                WriteTaskbarState();
                BleOverride.StartWatcher(OnBleAdvert);
                StartBleServer();
            }
        }

        static void StartTcpListener()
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
            new Thread(TcpAcceptLoop) { IsBackground = true }.Start();
        }

        static void StartUdpListener()
        {
            udpRx = new UdpClient();
            udpRx.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            udpRx.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));
            try { udpRx.JoinMulticastGroup(IPAddress.Parse(MulticastAddr)); } catch { }
            foreach (string localIp in GetLocalIpv4s())
            {
                IPAddress ip;
                if (!IPAddress.TryParse(localIp, out ip)) continue;
                try { udpRx.JoinMulticastGroup(IPAddress.Parse(MulticastAddr), ip); } catch { }
            }
            new Thread(UdpListenLoop) { IsBackground = true }.Start();
        }

        static void OnBeaconTimer()
        {
            if (!running) return;
            SendBeacon();
            ProbeDirectHostsIfDue();
            GetPeers(); // prunes expired peers
            WriteTaskbarState();
            int nextMs = (UiForeground || activePlaying) ? 5000 : 15000;
            try { if (running && beaconTimer != null) beaconTimer.Change(nextMs, Timeout.Infinite); } catch { }
        }

        // ------------------------------------------------------------------ B1B4: Bluetooth without a shared network
        static readonly Dictionary<ulong, long> BleHelloAt = new Dictionary<ulong, long>();

        /// <summary>An advert of a Prism device: a known one (same device hash) gets its Bluetooth address; an unknown one
        /// whose key we hold is greeted over GATT, and its answer makes it a device here (Android: OverrideService.bleHello).</summary>
        static void OnBleAdvert(string tagHex, string devHash, ulong bleAddr)
        {
            if (string.IsNullOrEmpty(devHash) || bleAddr == 0 || devHash == BleOverride.DevHash(deviceId)) return;
            bool known = false, changed = false;
            lock (Sync)
            {
                if (!enabled || !KeysByTag.ContainsKey(tagHex)) return;
                foreach (PeerInfo p in Peers.Values)
                {
                    if (BleOverride.DevHash(p.Id) != devHash) continue;
                    known = true;
                    if (p.BleAddr != bleAddr) { p.BleAddr = bleAddr; changed = true; }
                }
                if (!known)
                {
                    long at;
                    long now = NowMs();
                    if (BleHelloAt.TryGetValue(bleAddr, out at) && now - at < 45000) return;
                    BleHelloAt[bleAddr] = now;
                }
            }
            if (changed) NotifyPeersChanged();
            if (!known) ThreadPool.QueueUserWorkItem(delegate { BleHello(tagHex, bleAddr); });
        }

        static void BleHello(string tagHex, ulong bleAddr)
        {
            try
            {
                DerivedKey key;
                HelloRound round = new HelloRound();
                lock (Sync)
                {
                    if (!enabled || !KeysByTag.TryGetValue(tagHex, out key)) return;
                    round.Name = deviceName; round.Source = activeSource; round.Playing = activePlaying; round.Port = tcpPort;
                }
                round.OwnIps = GetLocalIpv4s();
                round.KnownHosts = ShareableHosts();
                string raw = BleOverride.SendGattEnvelopeBlocking(bleAddr, EncryptEnvelope(key, BuildHello(round)));
                if (string.IsNullOrEmpty(raw)) return;
                DerivedKey answerKey;
                Dictionary<string, object> answer = DecryptEnvelope(raw, out answerKey);
                if (answer == null || !Json.Bool(answer, "ok")) return;
                LearnHosts(Json.Arr(answer, "knownHosts"));
                string peerId = Json.Str(answer, "deviceId");
                UpsertPeer(peerId, Json.Str(answer, "deviceName", "Prism"), Json.Str(answer, "platform", "android"), Json.Str(answer, "ff", ""),
                    "", Json.Int(answer, "port", DefaultTcpPort), key.Tag,
                    Json.Str(answer, "src"), Json.Bool(answer, "playing"), Json.Str(answer, "ver"), Json.Arr(answer, "ips"), answer);
                SetBleAddress(peerId, bleAddr);
            }
            catch { }
        }

        static void SetBleAddress(string peerId, ulong bleAddr)
        {
            if (string.IsNullOrEmpty(peerId) || bleAddr == 0) return;
            lock (Sync)
            {
                PeerInfo p;
                if (Peers.TryGetValue(peerId, out p)) { p.BleAddr = bleAddr; p.Online = true; p.LastSeenMs = NowMs(); }
            }
        }

        static void StartBleServer()
        {
            string tag;
            bool playing;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) return;
                tag = SharedOrPrimaryTagLocked();
                playing = activePlaying;
            }
            BleOverride.StartServer(tag, deviceId, playing, HandleBleEnvelope);
        }

        /// <summary>A whole envelope that arrived over Bluetooth; the encrypted answer, or null. Song data (local_*) needs a
        /// network: a Bluetooth answer holds at most 64 KB.</summary>
        static string HandleBleEnvelope(string raw, ulong bleAddr)
        {
            try
            {
                lock (Sync) { if (!enabled) return null; }
                DerivedKey key;
                Dictionary<string, object> msg = DecryptEnvelope(raw, out key);
                if (msg == null || key == null) return null;
                Dictionary<string, object> resp = NewReply();
                string meantFor = Json.Str(msg, "to");
                string cmd = Json.Str(msg, "cmd");
                if (Json.Str(msg, "senderId") == deviceId || (meantFor.Length > 0 && meantFor != deviceId))
                {
                    resp["ok"] = false;
                    resp["error"] = "wrong_device";
                }
                else if (cmd.StartsWith("local_", StringComparison.Ordinal))
                {
                    resp["ok"] = false;
                    resp["error"] = "needs_network";
                }
                else if (!RunPeerCommand(msg, resp, key.Tag, "")) return null;
                SetBleAddress(Json.Str(msg, "senderId"), bleAddr);
                string answer = EncryptEnvelope(key, resp);
                return answer.Length > 60000 ? null : answer;
            }
            catch { return null; }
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
                string host = part.Trim();
                if (!string.IsNullOrEmpty(host) && !host.StartsWith("127.", StringComparison.Ordinal) && host != "::1" && !list.Contains(host))
                    list.Add(host);
            }
            return list;
        }

        static HashSet<string> ownIpCache = new HashSet<string>();
        static long ownIpCacheAt;

        /// <summary>B1B4: every IPv4 of this PC (all adapters, VPN and virtual ones too), cached for 15 s. Such an address
        /// is never another device's: a phone may list one (a shared VPN or host-only range, or an address that moved to us).</summary>
        static HashSet<string> OwnIpSet()
        {
            long now = NowMs();
            lock (ownIpCache)
            {
                if (now - ownIpCacheAt < 15000) return new HashSet<string>(ownIpCache);
            }
            HashSet<string> fresh = new HashSet<string>(GetLocalIpv4s());
            fresh.Add("127.0.0.1");
            lock (ownIpCache)
            {
                ownIpCache = fresh;
                ownIpCacheAt = now;
                return new HashSet<string>(fresh);
            }
        }

        static bool IsOwnHost(string host) { return !string.IsNullOrEmpty(host) && (host.StartsWith("127.", StringComparison.Ordinal) || OwnIpSet().Contains(host)); }

        const int MaxPeerHosts = 8;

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
            foreach (Environment.SpecialFolder folder in new[] { Environment.SpecialFolder.ProgramFiles, Environment.SpecialFolder.ProgramFilesX86 })
            {
                if (found.Count > 0) break;
                string exe = Path.Combine(Environment.GetFolderPath(folder), "Tailscale", "tailscale.exe");
                if (!File.Exists(exe)) continue;
                try { AddTailscalePeers(ReadTailscaleStatus(exe), found); } catch { }
            }
            lock (Sync)
            {
                TailscaleCache.Clear();
                TailscaleCache.AddRange(found);
            }
            return found;
        }

        static string ReadTailscaleStatus(string exe)
        {
            ProcessStartInfo startInfo = new ProcessStartInfo(exe, "status --json")
            {
                CreateNoWindow = true,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using (Process process = Process.Start(startInfo))
            {
                if (process == null) return "";
                string output = process.StandardOutput.ReadToEnd();
                process.WaitForExit(1800);
                return output;
            }
        }

        static void AddTailscalePeers(string statusJson, List<string> found)
        {
            if (string.IsNullOrEmpty(statusJson)) return;
            Dictionary<string, object> peers = Json.Obj(Json.Parse(statusJson), "Peer");
            if (peers == null) return;
            foreach (object value in peers.Values)
            {
                Dictionary<string, object> peer = value as Dictionary<string, object>;
                if (peer == null || !Json.Bool(peer, "Online", true)) continue;
                foreach (object item in Json.Arr(peer, "TailscaleIPs"))
                {
                    string ip = Convert.ToString(item);
                    if (!string.IsNullOrEmpty(ip) && ip.IndexOf('.') > 0 && !found.Contains(ip)) found.Add(ip);
                }
            }
        }

        static void RememberHost(string host)
        {
            if (string.IsNullOrEmpty(host) || IsOwnHost(host)) return;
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

        static string HostPart(string address)
        {
            if (string.IsNullOrEmpty(address)) return "";
            int colon = address.LastIndexOf(':');
            return colon > 0 ? address.Substring(0, colon) : address;
        }

        /** Addresses of every Prism device we know (and the whole tailnet), shared inside encrypted hellos. */
        static List<string> ShareableHosts()
        {
            List<string> outH = new List<string>();
            List<string> mine = GetLocalIpv4s();
            foreach (string address in CollectDirectHosts())
            {
                string host = HostPart(address);
                if (!IsAllowedPeerAdvertisedIp(host) || mine.Contains(host) || outH.Contains(address)) continue;
                outH.Add(address);
                if (outH.Count >= 24) break;
            }
            return outH;
        }

        static void LearnHosts(ArrayList addresses)
        {
            if (addresses == null) return;
            List<string> mine = GetLocalIpv4s();
            lock (Sync)
            {
                foreach (object item in addresses)
                {
                    string address = (item as string ?? "").Trim();
                    string host = HostPart(address);
                    if (address.Length == 0 || address.Length > 64 || !IsAllowedPeerAdvertisedIp(host) || mine.Contains(host) || GossipHosts.Contains(address)) continue;
                    GossipHosts.Add(address);
                    if (GossipHosts.Count > 32) GossipHosts.RemoveAt(0);
                }
            }
        }

        static List<string> CollectDirectHosts()
        {
            List<string> hosts = new List<string>();
            lock (Sync)
            {
                foreach (string host in CustomHosts) if (!hosts.Contains(host)) hosts.Add(host);
                foreach (string host in GossipHosts) if (!hosts.Contains(host)) hosts.Add(host);
                foreach (PeerInfo peer in Peers.Values)
                {
                    foreach (string host in peer.Hosts) if (!string.IsNullOrEmpty(host) && !hosts.Contains(host)) hosts.Add(host);
                }
            }
            foreach (string host in ParseHostList(Vault.GetSecret("override_known_hosts"))) if (!hosts.Contains(host)) hosts.Add(host);
            foreach (string host in GetTailscaleIps()) if (!hosts.Contains(host)) hosts.Add(host);
            hosts.RemoveAll(delegate(string h) { return IsOwnHost(HostPart(h)); });
            return hosts;
        }

        static string CleanIpv4(string raw)
        {
            if (string.IsNullOrEmpty(raw)) return "";
            string address = raw.Trim();
            if (address.StartsWith("::ffff:", StringComparison.OrdinalIgnoreCase)) address = address.Substring(7);
            return address.IndexOf(':') >= 0 ? "" : address;
        }

        static bool IsPrivateLanIpv4(string ip)
        {
            if (string.IsNullOrEmpty(ip)) return false;
            if (ip.StartsWith("192.168.", StringComparison.Ordinal) || ip.StartsWith("10.", StringComparison.Ordinal)) return true;
            if (ip.StartsWith("172.", StringComparison.Ordinal))
            {
                string[] parts = ip.Split('.');
                int second;
                return parts.Length == 4 && int.TryParse(parts[1], out second) && second >= 16 && second <= 31;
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

        static void UpsertPeer(string peerId, string name, string platform, string formFactor, string primaryHost, int port,
            string matchTag, string source, bool playing, string version, ArrayList otherHosts, Dictionary<string, object> meta)
        {
            primaryHost = CleanIpv4(primaryHost);
            if (string.IsNullOrEmpty(peerId) || peerId == deviceId || port <= 0 || port > 65535) return;
            string resolved = DeviceNames.ResolveFriendlyName(name);
            if (string.IsNullOrEmpty(resolved)) resolved = string.IsNullOrEmpty(name) ? "Prism" : name;
            PeerInfo heard = ReadPeerTrack(meta, source);
            heard.Name = resolved;
            heard.Platform = platform;
            heard.FormFactor = formFactor;
            heard.Host = primaryHost;
            heard.Port = port;
            heard.Source = source;
            heard.Playing = playing;
            heard.Version = version;

            bool changed;
            bool persist;
            lock (Sync)
            {
                PeerInfo known;
                bool isNew = !Peers.TryGetValue(peerId, out known);
                if (isNew) Peers[peerId] = known = new PeerInfo { Id = peerId };
                heard.MatchTag = PreferAccountTagLocked(known.MatchTag, matchTag);
                bool moved = !known.Online || known.Name != heard.Name || known.Host != heard.Host || known.Port != heard.Port;
                changed = isNew || moved || DiffersFrom(known, heard);
                CopyPeerState(heard, known);
                bool newHost = RememberPeerHosts(known, primaryHost, otherHosts);
                persist = isNew || moved || newHost;
            }
            RememberHost(primaryHost);
            if (persist) SaveKnownPeersAsync();
            if (changed) NotifyPeersChanged();
        }

        static PeerInfo ReadPeerTrack(Dictionary<string, object> meta, string source)
        {
            if (meta == null) return new PeerInfo { TrackId = "", TrackTitle = "", TrackArtist = "", TrackArt = SanitizeRemoteArtUrl("") };
            return new PeerInfo
            {
                TrackId = Json.Str(meta, "tid"),
                TrackTitle = Json.Str(meta, "title"),
                TrackArtist = Json.Str(meta, "artist"),
                TrackArt = SanitizeRemoteArtUrl(Json.Str(meta, "art")),
                PosMs = Math.Max(0L, Json.Long(meta, "posMs")),
                DurMs = Math.Max(0L, Json.Long(meta, "durMs")),
                Streamable = Json.Bool(meta, "st", source == "spotify" || source == "ytm" || source == "tidal" || source == "local")
            };
        }

        /// <summary>Keeps an account-specific (sp:/ytm:) tag over prism:shared so A1B7 and A1C1 peers stay compatible.</summary>
        static string PreferAccountTagLocked(string knownTag, string heardTag)
        {
            bool keepKnown = IsSharedKeyTagLocked(heardTag) && !string.IsNullOrEmpty(knownTag)
                && KeysByTag.ContainsKey(knownTag) && !IsSharedKeyTagLocked(knownTag);
            return keepKnown ? knownTag : heardTag;
        }

        static bool DiffersFrom(PeerInfo known, PeerInfo heard)
        {
            return known.MatchTag != heard.MatchTag || known.Source != heard.Source || known.Playing != heard.Playing
                || known.Streamable != heard.Streamable || known.TrackId != heard.TrackId || known.TrackArt != heard.TrackArt
                || (!string.IsNullOrEmpty(heard.FormFactor) && known.FormFactor != heard.FormFactor);
        }

        static void CopyPeerState(PeerInfo heard, PeerInfo known)
        {
            known.Online = true;
            known.Name = heard.Name;
            known.Platform = heard.Platform;
            if (!string.IsNullOrEmpty(heard.FormFactor)) known.FormFactor = heard.FormFactor;
            known.Host = heard.Host;
            known.Port = heard.Port;
            known.MatchTag = heard.MatchTag;
            known.Source = heard.Source;
            known.Playing = heard.Playing;
            known.Streamable = heard.Streamable;
            known.TrackId = heard.TrackId;
            known.TrackTitle = heard.TrackTitle;
            known.TrackArtist = heard.TrackArtist;
            known.TrackArt = heard.TrackArt;
            known.PosMs = heard.PosMs;
            known.DurMs = heard.DurMs;
            known.Version = heard.Version;
            known.LastSeenMs = NowMs();
        }

        /// <summary>Puts the address just used first and adds the other ones the device told us; true when one is new.</summary>
        static bool RememberPeerHosts(PeerInfo peer, string primaryHost, ArrayList otherHosts)
        {
            bool added = false;
            HashSet<string> mine = OwnIpSet();
            peer.Hosts.RemoveAll(delegate(string h) { return mine.Contains(h); });
            if (mine.Contains(primaryHost ?? "")) primaryHost = "";
            if (!string.IsNullOrEmpty(primaryHost))
            {
                if (!peer.Hosts.Contains(primaryHost)) { peer.Hosts.Insert(0, primaryHost); added = true; }
                else if (peer.Hosts[0] != primaryHost) { peer.Hosts.Remove(primaryHost); peer.Hosts.Insert(0, primaryHost); }
            }
            if (otherHosts == null) return added;
            foreach (object item in otherHosts)
            {
                string ip = CleanIpv4(Convert.ToString(item));
                if (!IsAllowedPeerAdvertisedIp(ip) || peer.Hosts.Contains(ip) || mine.Contains(ip) || peer.Hosts.Count >= MaxPeerHosts) continue;
                peer.Hosts.Add(ip);
                added = true;
            }
            // the current address first, then the newest; old ones fall off the end
            if (peer.Hosts.Count > MaxPeerHosts) peer.Hosts.RemoveRange(MaxPeerHosts, peer.Hosts.Count - MaxPeerHosts);
            return added;
        }

        public static void Probe()
        {
            if (!running) return;
            EnsureDeviceId();
            List<DerivedKey> keys;
            lock (Sync) { keys = new List<DerivedKey>(KeysByTag.Values); }
            foreach (DerivedKey key in keys) BroadcastUdp(Encoding.UTF8.GetBytes(BuildProbe(key)));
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
                try { SweepLan(); }
                catch { }
                finally { Interlocked.Exchange(ref sweeping, 0); }
            });
        }

        static void SweepLan()
        {
            List<string> targets = ListLanNeighbours();
            if (targets.Count == 0) return;
            List<string> found = FindOpenHosts(targets);
            if (found.Count == 0) return;
            bool added = false;
            lock (Sync)
            {
                foreach (string host in found)
                {
                    if (GossipHosts.Contains(host)) continue;
                    GossipHosts.Add(host);
                    added = true;
                    if (GossipHosts.Count > 32) GossipHosts.RemoveAt(0);
                }
            }
            if (added) ProbeDirectHostsNow();
        }

        static List<string> ListLanNeighbours()
        {
            List<string> targets = new List<string>();
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && IsPrivateLanIpv4(ua.Address.ToString())) AddSubnetHosts(ua, targets);
                }
            }
            return targets;
        }

        static void AddSubnetHosts(UnicastIPAddressInformation own, List<string> targets)
        {
            int prefix = 24;
            try { prefix = own.PrefixLength; } catch { }
            prefix = Math.Max(24, Math.Min(30, prefix));
            string[] parts = own.Address.ToString().Split('.');
            int ownLast = int.Parse(parts[3]);
            int size = 1 << (32 - prefix);
            int first = ownLast & ~(size - 1);
            for (int i = 1; i < size - 1; i++)
            {
                if (first + i == ownLast) continue;
                string target = parts[0] + "." + parts[1] + "." + parts[2] + "." + (first + i);
                if (!targets.Contains(target)) targets.Add(target);
            }
        }

        /// <summary>Knocks on the Override port of every address at once and returns those that answered within 0.7 s.</summary>
        static List<string> FindOpenHosts(List<string> targets)
        {
            List<string> found = new List<string>();
            List<TcpClient> clients = new List<TcpClient>();
            List<IAsyncResult> waits = new List<IAsyncResult>();
            foreach (string target in targets)
            {
                TcpClient client = new TcpClient();
                clients.Add(client);
                try { waits.Add(client.BeginConnect(target, DefaultTcpPort, null, null)); } catch { waits.Add(null); }
            }
            Thread.Sleep(700);
            for (int i = 0; i < clients.Count; i++)
            {
                try { if (waits[i] != null && waits[i].IsCompleted && clients[i].Connected) found.Add(targets[i]); } catch { }
                try { clients[i].Close(); } catch { }
            }
            return found;
        }

        /// <summary>What this device says about itself in one round of hellos.</summary>
        sealed class HelloRound
        {
            public List<DerivedKey> Keys;
            public string Name, Source;
            public bool Playing;
            public int Port;
            public List<string> OwnIps, KnownHosts;
        }

        static void ProbeDirectHostsNow()
        {
            if (!running) return;
            lastDirectProbeMs = NowMs();
            List<string> targets = CollectDirectHosts();
            if (targets.Count == 0 || Interlocked.CompareExchange(ref probing, 1, 0) != 0) return;
            HelloRound round = new HelloRound();
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) { Interlocked.Exchange(ref probing, 0); return; }
                round.Keys = new List<DerivedKey>(KeysByTag.Values);
                round.Name = deviceName; round.Source = activeSource; round.Playing = activePlaying; round.Port = tcpPort;
            }
            round.OwnIps = GetLocalIpv4s();
            round.KnownHosts = ShareableHosts();
            CountdownEvent done = new CountdownEvent(targets.Count);
            foreach (string target in targets)
            {
                string address = target;
                ThreadPool.QueueUserWorkItem(delegate
                {
                    try { GreetHost(address, round); }
                    finally { done.Signal(); }
                });
            }
            done.Wait(2200);
            Interlocked.Exchange(ref probing, 0);
        }

        static void GreetHost(string address, HelloRound round)
        {
            string host = address;
            int port = DefaultTcpPort;
            int colon = address.LastIndexOf(':');
            int parsed;
            if (colon > 0 && colon < address.Length - 1 && int.TryParse(address.Substring(colon + 1), out parsed))
            {
                port = parsed;
                host = address.Substring(0, colon);
            }
            if (round.OwnIps.Contains(host) || host.StartsWith("127.", StringComparison.Ordinal)) return;
            foreach (DerivedKey key in round.Keys)
            {
                try { SendHello(host, port, key, round); } catch { }
            }
        }

        static void SendHello(string host, int port, DerivedKey key, HelloRound round)
        {
            string envelope = EncryptEnvelope(key, BuildHello(round));
            using (TcpClient client = new TcpClient())
            {
                IAsyncResult connecting = client.BeginConnect(host, port, null, null);
                if (!connecting.AsyncWaitHandle.WaitOne(1200)) return;
                client.EndConnect(connecting);
                client.ReceiveTimeout = 2000;
                client.SendTimeout = 2000;
                NetworkStream stream = client.GetStream();
                WriteFrame(stream, envelope);
                string rawAnswer = ReadFrame(stream);
                if (string.IsNullOrEmpty(rawAnswer)) return;
                DerivedKey answerKey;
                Dictionary<string, object> answer = DecryptEnvelope(rawAnswer, out answerKey);
                if (answer == null || !Json.Bool(answer, "ok")) return;
                LearnHosts(Json.Arr(answer, "knownHosts"));
                UpsertPeer(
                    Json.Str(answer, "deviceId"), Json.Str(answer, "deviceName", "Prism"), Json.Str(answer, "platform", "android"), Json.Str(answer, "ff", ""),
                    host, Json.Int(answer, "port", port), key.Tag,
                    Json.Str(answer, "src"), Json.Bool(answer, "playing"), Json.Str(answer, "ver"), Json.Arr(answer, "ips"), answer);
            }
        }

        static Dictionary<string, object> BuildHello(HelloRound round)
        {
            Dictionary<string, object> body = new Dictionary<string, object>
            {
                { "cmd", "hello" },
                { "knownHosts", round.KnownHosts },
                { "senderId", deviceId },
                { "senderName", round.Name },
                { "senderPlatform", "windows" },
                { "ff", ownFormFactor },
                { "senderPort", round.Port },
                { "src", round.Source },
                { "playing", round.Playing },
                { "ips", round.OwnIps },
                { "ver", AppInfo.Version },
                { "ts", NowMs() },
                { "nonce", NewHexNonce(12) }
            };
            lock (Sync) { AppendTrackSummary(body, lastSnapshot); }
            return body;
        }

        static void SendBeacon()
        {
            if (!running || tcpPort <= 0) return;
            EnsureDeviceId();
            List<DerivedKey> keys;
            string name, source;
            bool playing;
            Dictionary<string, object> snapCopy;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) return;
                keys = new List<DerivedKey>(KeysByTag.Values);
                name = deviceName;
                source = activeSource;
                playing = activePlaying;
                snapCopy = lastSnapshot;
            }
            List<string> ips = GetLocalIpv4s();
            foreach (DerivedKey key in keys)
            {
                Dictionary<string, object> inner = new Dictionary<string, object>
                {
                    { "id", deviceId },
                    { "name", name },
                    { "plat", "windows" },
                    { "ff", ownFormFactor },
                    { "port", tcpPort },
                    { "ips", ips },
                    { "src", source },
                    { "playing", playing },
                    { "ver", AppInfo.Version }
                };
                AppendTrackSummary(inner, snapCopy);
                if (Encoding.UTF8.GetByteCount(Json.Stringify(inner)) > 900) inner.Remove("art");
                byte[] bytes = Encoding.UTF8.GetBytes(EncryptBeacon(key, inner));
                if (bytes.Length <= 1400) BroadcastUdp(bytes);
            }
        }

        static void BroadcastUdp(byte[] bytes)
        {
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        try { BroadcastFrom(ua, bytes); } catch { }
                    }
                }
                SendToKnownHosts(bytes);
            }
            catch { }
        }

        /// <summary>Binds the socket to the interface's own address, so a VPN default route doesn't capture local LAN broadcasts.</summary>
        static void BroadcastFrom(UnicastIPAddressInformation own, byte[] bytes)
        {
            using (UdpClient tx = new UdpClient(new IPEndPoint(own.Address, 0)))
            {
                tx.EnableBroadcast = true;
                if (own.IPv4Mask != null)
                {
                    byte[] address = own.Address.GetAddressBytes();
                    byte[] mask = own.IPv4Mask.GetAddressBytes();
                    byte[] subnet = new byte[4];
                    for (int i = 0; i < 4; i++) subnet[i] = (byte)(address[i] | (mask[i] ^ 255));
                    try { tx.Send(bytes, bytes.Length, new IPEndPoint(new IPAddress(subnet), DiscoveryPort)); } catch { }
                }
                try { tx.Send(bytes, bytes.Length, new IPEndPoint(IPAddress.Broadcast, DiscoveryPort)); } catch { }
                try { tx.Send(bytes, bytes.Length, new IPEndPoint(IPAddress.Parse(MulticastAddr), DiscoveryPort)); } catch { }
            }
        }

        static void SendToKnownHosts(byte[] bytes)
        {
            List<string> hosts = CollectDirectHosts();
            if (hosts.Count == 0) return;
            using (UdpClient tx = new UdpClient())
            {
                foreach (string address in hosts)
                {
                    int colon = address.LastIndexOf(':');
                    string host = colon > 0 ? address.Substring(0, colon) : address;
                    try { tx.Send(bytes, bytes.Length, host, DiscoveryPort); } catch { }
                }
            }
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
                    Dictionary<string, object> msg = Json.Parse(Encoding.UTF8.GetString(data));
                    string type = Json.Str(msg, "t");
                    lock (Sync) { if (!enabled) continue; }
                    if (type == "p") AnswerProbe(msg);
                    else if (type == "b") ReadBeacon(msg, remote);
                }
                catch
                {
                    if (!running) break;
                    Thread.Sleep(150);
                }
            }
        }

        /// <summary>Only authenticated probes are answered, and not more often than every 1.5 s.</summary>
        static void AnswerProbe(Dictionary<string, object> msg)
        {
            if (!VerifyProbe(msg) || NowMs() - lastProbeReplyMs <= 1500) return;
            lastProbeReplyMs = NowMs();
            SendBeacon();
        }

        static void ReadBeacon(Dictionary<string, object> msg, IPEndPoint remote)
        {
            DerivedKey used;
            Dictionary<string, object> inner = DecryptBeacon(msg, out used);
            if (inner == null || used == null) return;
            string peerId = Json.Str(inner, "id");
            if (string.IsNullOrEmpty(peerId) || peerId == deviceId) return;
            int port = Json.Int(inner, "port");
            if (port <= 0 || port > 65535) return;
            UpsertPeer(
                peerId,
                Json.Str(inner, "name", "Prism"),
                Json.Str(inner, "plat", "android"),
                Json.Str(inner, "ff", ""),
                remote.Address.ToString(),
                port,
                used.Tag,
                Json.Str(inner, "src"),
                Json.Bool(inner, "playing"),
                Json.Str(inner, "ver"),
                Json.Arr(inner, "ips"),
                inner
            );
        }

        static void TcpAcceptLoop()
        {
            while (running && tcpListener != null)
            {
                try
                {
                    TcpClient client = tcpListener.AcceptTcpClient();
                    Thread inbound = new Thread(delegate() { HandleTcpClient(client); });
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
            byte[] body = Encoding.UTF8.GetBytes(text ?? "{}");
            byte[] header = new byte[4];
            header[0] = (byte)((body.Length >> 24) & 0xFF);
            header[1] = (byte)((body.Length >> 16) & 0xFF);
            header[2] = (byte)((body.Length >> 8) & 0xFF);
            header[3] = (byte)(body.Length & 0xFF);
            ns.Write(header, 0, 4);
            ns.Write(body, 0, body.Length);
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
                    lock (Sync) { if (!enabled) return; }

                    string raw = ReadFrame(ns);
                    if (string.IsNullOrEmpty(raw)) return;
                    DerivedKey key;
                    Dictionary<string, object> msg = DecryptEnvelope(raw, out key);
                    if (msg == null || key == null) return;
                    Dictionary<string, object> resp = NewReply();
                    string senderAddress = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();
                    // an old address of another device may lead here: say so, and do nothing
                    string meantFor = Json.Str(msg, "to");
                    if (Json.Str(msg, "senderId") == deviceId || (meantFor.Length > 0 && meantFor != deviceId))
                    {
                        resp["ok"] = false;
                        resp["error"] = "wrong_device";
                    }
                    else if (!RunPeerCommand(msg, resp, key.Tag, senderAddress)) return;
                    string answer = EncryptEnvelope(key, resp);
                    WriteFrame(ns, answer);
                    if (answer.Length > BigAnswerChars) WaitForClose(client, ns);
                }
                catch { }
            }
        }

        const int BigAnswerChars = 60000;

        /// <summary>Lets the reader close first: closing right after a long answer loses its end inside some tunnels.</summary>
        static void WaitForClose(TcpClient client, NetworkStream ns)
        {
            client.ReceiveTimeout = 3000;
            try { ns.ReadByte(); } catch (IOException) { }
        }

        static Dictionary<string, object> NewReply()
        {
            return new Dictionary<string, object>
            {
                { "ok", true },
                { "ts", NowMs() },
                { "nonce", NewHexNonce(12) },
                { "deviceName", deviceName },
                { "deviceId", deviceId },
                { "platform", "windows" }
            };
        }

        /// <summary>Runs one command of another device and fills in the reply; false when it gets no reply at all.</summary>
        static bool RunPeerCommand(Dictionary<string, object> msg, Dictionary<string, object> resp, string keyTag, string senderAddress)
        {
            switch (Json.Str(msg, "cmd"))
            {
                case "override": return OnOverrideCommand(msg, keyTag, senderAddress);
                case "local_open": CopyInto(resp, LocalShare.HandleLocalOpen(msg)); break;
                case "local_chunk": CopyInto(resp, LocalShare.HandleLocalChunk(msg)); break;
                case "local_art": CopyInto(resp, LocalShare.HandleLocalArt(msg)); break;
                case "now_art": CopyInto(resp, LocalShare.HandleNowArt(PlayingFileId(Json.Str(msg, "trackId")))); break;
                case "pull_override": OnPullCommand(msg, resp, keyTag, senderAddress); break;
                case "hello": OnHelloCommand(msg, resp, keyTag, senderAddress); break;
                case "control": OnControlCommand(msg, resp, keyTag); break;
                default:
                    resp["ok"] = false;
                    resp["error"] = "Unknown command";
                    break;
            }
            return true;
        }

        static void CopyInto(Dictionary<string, object> target, Dictionary<string, object> values)
        {
            foreach (KeyValuePair<string, object> entry in values) target[entry.Key] = entry.Value;
        }

        static bool OnOverrideCommand(Dictionary<string, object> msg, string keyTag, string senderAddress)
        {
            string source = Json.Str(msg, "source");
            if (source != "spotify" && source != "ytm" && source != "tidal" && source != "local") return false;
            Dictionary<string, object> forwarded = new Dictionary<string, object>(msg);
            forwarded["senderHost"] = CleanIpv4(senderAddress);
            forwarded["acctTag"] = keyTag;
            Action<Dictionary<string, object>> callback = OnIncomingOverride;
            if (callback != null) callback(forwarded);
            return true;
        }

        static void UpsertSender(Dictionary<string, object> msg, string host, string keyTag, bool playing)
        {
            UpsertPeer(
                Json.Str(msg, "senderId"), Json.Str(msg, "senderName", "Prism"), Json.Str(msg, "senderPlatform", "android"), Json.Str(msg, "ff", ""),
                host, Json.Int(msg, "senderPort", DefaultTcpPort), keyTag,
                Json.Str(msg, "src"), playing, Json.Str(msg, "ver"), Json.Arr(msg, "ips"), msg);
        }

        static void OnPullCommand(Dictionary<string, object> msg, Dictionary<string, object> resp, string keyTag, string senderAddress)
        {
            string senderHost = CleanIpv4(senderAddress);
            Dictionary<string, object> forwarded = new Dictionary<string, object>(msg);
            forwarded["senderHost"] = senderHost;
            forwarded["acctTag"] = keyTag;
            UpsertSender(msg, senderHost, keyTag, false);
            // "inline": the puller takes the song from this very reply, so nothing has to connect back to it
            if (Json.Bool(msg, "inline") && !CopyLiveSnapshot(resp))
            {
                resp["ok"] = false;
                resp["error"] = "재생 중인 곡이 없어요";
                return;
            }
            Action<Dictionary<string, object>> callback = OnPullRequest;
            if (callback != null) callback(forwarded);
        }

        static void OnHelloCommand(Dictionary<string, object> msg, Dictionary<string, object> resp, string keyTag, string senderAddress)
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
            UpsertSender(msg, senderAddress, keyTag, Json.Bool(msg, "playing"));
        }

        static void OnControlCommand(Dictionary<string, object> msg, Dictionary<string, object> resp, string keyTag)
        {
            if (Json.Str(msg, "action") == "reclaim") CopyLiveSnapshot(resp);
            Dictionary<string, object> forwarded = new Dictionary<string, object>(msg);
            forwarded["acctTag"] = keyTag;
            Action<Dictionary<string, object>> callback = OnRemoteControl;
            if (callback != null) callback(forwarded);
        }

        /// <summary>The library id of the song playing now, if it is a file on this PC and the one announced as <paramref name="announcedId"/>.</summary>
        static string PlayingFileId(string announcedId)
        {
            lock (Sync)
            {
                Dictionary<string, object> track = Json.Obj(lastSnapshot, "track");
                if (track == null || Json.Str(lastSnapshot, "source") != "local") return "";
                string id = Json.Str(track, "id", Json.Str(track, "uri"));
                return Trunc(id, 64) == announcedId ? Json.Str(track, "rawId", id) : "";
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
            foreach (KeyValuePair<string, object> entry in snapCopy) resp[entry.Key] = entry.Value;
            if (deltaMs > 0)
                resp["positionMs"] = Json.Long(snapCopy, "positionMs") + deltaMs;
            if (Json.Str(snapCopy, "source") == "local" && Json.Obj(snapCopy, "share") == null) ShareLocalTracks(snapCopy, resp);
            return true;
        }

        /// <summary>Songs stored on this PC: opens a share session for them, so the other device can stream the files.</summary>
        static void ShareLocalTracks(Dictionary<string, object> snapshot, Dictionary<string, object> resp)
        {
            ArrayList trackIds = new ArrayList();
            ArrayList sharedQueue = new ArrayList();
            ArrayList queue = Json.Arr(snapshot, "queue");
            if (queue != null)
            {
                foreach (object item in queue)
                {
                    Dictionary<string, object> track = item as Dictionary<string, object>;
                    if (track == null) continue;
                    string id = Json.Str(track, "rawId", Json.Str(track, "id"));
                    if (!string.IsNullOrEmpty(id)) trackIds.Add(id);
                    sharedQueue.Add(DescribeSharedTrack(track, id));
                }
            }
            Dictionary<string, object> current = Json.Obj(snapshot, "track");
            if (current != null)
            {
                string id = Json.Str(current, "rawId", Json.Str(current, "id"));
                if (!string.IsNullOrEmpty(id) && !trackIds.Contains(id)) trackIds.Add(id);
                resp["track"] = DescribeSharedTrack(current, id);
            }
            if (sharedQueue.Count > 0) resp["queue"] = sharedQueue;
            if (trackIds.Count > 0) resp["share"] = LocalShare.RegisterHostSession(trackIds);
        }

        static Dictionary<string, object> DescribeSharedTrack(Dictionary<string, object> track, string id)
        {
            Dictionary<string, object> shared = new Dictionary<string, object>(track);
            shared["art"] = "";
            string libraryId = id.StartsWith("local:", StringComparison.OrdinalIgnoreCase) ? id.Substring(6) : id;
            string path = Library.GetPathById(libraryId);
            if (!string.IsNullOrEmpty(path) && File.Exists(path))
            {
                try { shared["fileSize"] = new FileInfo(path).Length; } catch { }
            }
            if (string.IsNullOrEmpty(Json.Str(shared, "originDeviceId"))) shared["originDeviceId"] = deviceId;
            if (string.IsNullOrEmpty(Json.Str(shared, "originTrackId"))) shared["originTrackId"] = libraryId;
            return shared;
        }

        sealed class Link
        {
            public TcpClient Client;
            public string Host;
            public int Port;
        }

        sealed class RaceState
        {
            public readonly object Gate = new object();
            public readonly ManualResetEvent Signal = new ManualResetEvent(false);
            public Link Winner;
            public bool Closed;
            public int Pending;
        }

        /// <summary>Connects to every candidate address at once (the first gets a head start) and keeps the first answer.</summary>
        static Link Race(List<KeyValuePair<string, int>> candidates)
        {
            RaceState race = new RaceState { Pending = candidates.Count };
            for (int i = 0; i < candidates.Count; i++)
            {
                KeyValuePair<string, int> address = candidates[i];
                int delay = i == 0 ? 0 : 220;
                new Thread(delegate() { RunRacer(race, address, delay); }) { IsBackground = true }.Start();
            }
            race.Signal.WaitOne(3400);
            lock (race.Gate) { race.Closed = true; return race.Winner; }
        }

        static void RunRacer(RaceState race, KeyValuePair<string, int> address, int delay)
        {
            TcpClient client = null;
            try
            {
                if (delay > 0) Thread.Sleep(delay);
                lock (race.Gate) { if (race.Closed || race.Winner != null) return; }
                client = new TcpClient();
                IAsyncResult connecting = client.BeginConnect(address.Key, address.Value, null, null);
                if (!connecting.AsyncWaitHandle.WaitOne(2600)) return;
                client.EndConnect(connecting);
                lock (race.Gate)
                {
                    if (race.Closed || race.Winner != null) return;
                    race.Winner = new Link { Client = client, Host = address.Key, Port = address.Value };
                    client = null;
                    race.Signal.Set();
                }
            }
            catch { }
            finally
            {
                if (client != null) { try { client.Close(); } catch { } }
                lock (race.Gate) { if (--race.Pending == 0) race.Signal.Set(); }
            }
        }

        /// <summary>One message on its way to another device: its key, its text and what went wrong so far.</summary>
        sealed class Delivery
        {
            public DerivedKey Key;
            public DerivedKey SharedKey;
            public bool SharedTried;
            public Dictionary<string, object> Body;
            public string TargetId = "";
            public string Envelope;
            public Exception LastError;

            public void Seal() { Envelope = EncryptEnvelope(Key, Body); }
        }

        public static Dictionary<string, object> SendPayload(string peerId, string host, int port, string acctTag, Dictionary<string, object> payload)
        {
            EnsureDeviceId();
            if (string.IsNullOrEmpty(host) || port <= 0 || port > 65535)
                throw new ApiException("잘못된 기기 주소");

            Delivery mail = new Delivery();
            List<string> hosts = new List<string> { host };
            ulong peerBleAddr = 0;
            lock (Sync)
            {
                if (!enabled) throw new ApiException("오버라이드가 꺼져 있어요");
                PeerInfo peer = FindPeerLocked(peerId, host);
                mail.Key = PickKeyLocked(peer, acctTag);
                if (mail.Key == null) throw new ApiException("계정 인증 키가 일치하지 않아요");
                mail.SharedKey = SharedKeyLocked();
                if (peer != null)
                {
                    mail.TargetId = peer.Id;
                    peerBleAddr = peer.BleAddr;
                    foreach (string other in peer.Hosts) if (!string.IsNullOrEmpty(other) && !hosts.Contains(other)) hosts.Add(other);
                }
            }
            hosts.RemoveAll(IsOwnHost);
            mail.SharedTried = mail.SharedKey == null || mail.SharedKey == mail.Key;
            mail.Body = AddressBody(payload);
            if (mail.TargetId.Length > 0) mail.Body["to"] = mail.TargetId;
            mail.Seal();

            Dictionary<string, object> answer = SendOverNetwork(mail, hosts, port) ?? SendOverBluetooth(mail, acctTag, peerBleAddr);
            if (answer != null) return answer;
            throw new ApiException(mail.LastError != null ? mail.LastError.Message : "대상 기기에 연결하지 못했어요");
        }

        static PeerInfo FindPeerLocked(string peerId, string host)
        {
            PeerInfo found;
            if (!string.IsNullOrEmpty(peerId) && Peers.TryGetValue(peerId, out found)) return found;
            foreach (PeerInfo peer in Peers.Values) if (peer.Host == host || peer.Hosts.Contains(host)) return peer;
            return null;
        }

        static DerivedKey PickKeyLocked(PeerInfo peer, string acctTag)
        {
            DerivedKey key = null;
            if (!string.IsNullOrEmpty(acctTag)) KeysByTag.TryGetValue(acctTag, out key);
            if (key == null && peer != null && !string.IsNullOrEmpty(peer.MatchTag)) KeysByTag.TryGetValue(peer.MatchTag, out key);
            if (key != null) return key;
            // not our own account key: the other device may not be signed into that account,
            // and the passkey-only shared key is the one every device with the same passkey holds
            key = SharedKeyLocked();
            if (key == null) foreach (DerivedKey any in KeysByTag.Values) return any;
            return key;
        }

        static Dictionary<string, object> AddressBody(Dictionary<string, object> payload)
        {
            Dictionary<string, object> body = payload != null ? new Dictionary<string, object>(payload) : new Dictionary<string, object>();
            body["v"] = 1;
            body["ts"] = NowMs();
            body["nonce"] = NewHexNonce(12);
            body["senderId"] = deviceId;
            body["senderName"] = deviceName;
            body["senderPlatform"] = "windows";
            body["ff"] = ownFormFactor;
            lock (Sync) { if (tcpPort > 0) body["senderPort"] = tcpPort; }
            return body;
        }

        static Dictionary<string, object> SendOverNetwork(Delivery mail, List<string> hosts, int port)
        {
            int[] ports = (port == DefaultTcpPort) ? new[] { port } : new[] { port, DefaultTcpPort };
            List<KeyValuePair<string, int>> candidates = new List<KeyValuePair<string, int>>();
            foreach (int candidatePort in ports)
                foreach (string host in hosts) candidates.Add(new KeyValuePair<string, int>(host, candidatePort));
            while (candidates.Count > 0)
            {
                Link link = Race(candidates);
                if (link == null) break;
                bool retryShared;
                Dictionary<string, object> answer = Exchange(link, mail, out retryShared);
                if (answer != null) return answer;
                if (retryShared)
                {
                    mail.SharedTried = true;
                    mail.Key = mail.SharedKey;
                    mail.Body["nonce"] = NewHexNonce(12);
                    mail.Body["ts"] = NowMs();
                    mail.Seal();
                    candidates.Insert(0, new KeyValuePair<string, int>(link.Host, link.Port));
                    continue;
                }
                string failedHost = link.Host;
                candidates.RemoveAll(delegate(KeyValuePair<string, int> candidate) { return candidate.Key == failedHost; });
            }
            return null;
        }

        /// <summary>Sends the message over an open connection; retryShared asks to send it again with the shared key.</summary>
        static Dictionary<string, object> Exchange(Link link, Delivery mail, out bool retryShared)
        {
            bool delivered = false;
            retryShared = false;
            try
            {
                using (link.Client)
                {
                    link.Client.ReceiveTimeout = 8000;
                    link.Client.SendTimeout = 5000;
                    NetworkStream ns = link.Client.GetStream();
                    WriteFrame(ns, mail.Envelope);
                    delivered = true;
                    string rawResp = ReadFrame(ns);
                    DerivedKey answerKey;
                    Dictionary<string, object> answer = string.IsNullOrEmpty(rawResp) ? null : DecryptEnvelope(rawResp, out answerKey);
                    if (answer != null && IsFromOtherDevice(answer, mail.TargetId))
                    {
                        // that address belongs to someone else now: stop trying it for this device
                        ForgetPeerHost(mail.TargetId, link.Host);
                        mail.LastError = new ApiException("대상 기기에 연결하지 못했어요");
                        return null;
                    }
                    if (answer != null) { answer["_resolvedHost"] = link.Host; RememberHost(link.Host); return answer; }
                    mail.LastError = new ApiException("응답 서명 검증 실패");
                    // an empty reply means the peer dropped it: most likely it lacks the key we used
                    retryShared = !mail.SharedTried;
                }
            }
            catch (IOException ex)
            {
                // a slow reply: the command may have arrived, and sending it again would be rejected as a replay
                SocketException socketError = ex.InnerException as SocketException;
                if (delivered && socketError != null && socketError.SocketErrorCode == SocketError.TimedOut)
                    throw new ApiException("대상 기기의 응답이 늦어요");
                mail.LastError = ex;
                retryShared = delivered && !mail.SharedTried;
            }
            catch (Exception ex) { mail.LastError = ex; }
            return null;
        }

        static void ForgetPeerHost(string peerId, string host)
        {
            if (string.IsNullOrEmpty(peerId) || string.IsNullOrEmpty(host)) return;
            bool removed = false;
            lock (Sync)
            {
                PeerInfo peer;
                if (Peers.TryGetValue(peerId, out peer))
                {
                    removed = peer.Hosts.Remove(host);
                    if (peer.Host == host) { peer.Host = peer.Hosts.Count > 0 ? peer.Hosts[0] : ""; removed = true; }
                }
            }
            if (removed) SaveKnownPeersAsync();
        }

        static bool IsFromOtherDevice(Dictionary<string, object> answer, string targetId)
        {
            string answeredBy = Json.Str(answer, "deviceId");
            return answeredBy == deviceId || Json.Str(answer, "error") == "wrong_device"
                || (targetId.Length > 0 && answeredBy.Length > 0 && answeredBy != targetId);
        }

        /// <summary>No network path (another Wi-Fi, a sleeping phone): wakes the device over Bluetooth and sends it there. Not for song data.</summary>
        static Dictionary<string, object> SendOverBluetooth(Delivery mail, string acctTag, ulong peerBleAddr)
        {
            if (Json.Str(mail.Body, "cmd").StartsWith("local_", StringComparison.Ordinal)) return null;
            BleOverride.EmitWakeBurst(acctTag, deviceId);
            ulong bleAddress = BleOverride.FindBleAddress(acctTag, peerBleAddr);
            if (bleAddress == 0) return null;
            string rawResp = BleOverride.SendGattEnvelopeBlocking(bleAddress, mail.Envelope);
            if (string.IsNullOrEmpty(rawResp)) return null;
            DerivedKey answerKey;
            return DecryptEnvelope(rawResp, out answerKey);
        }

        public static Dictionary<string, object> RequestPull(string peerId, string host, int port, string acctTag)
        {
            Dictionary<string, object> payload = new Dictionary<string, object>
            {
                { "cmd", "pull_override" },
                { "inline", true },
                { "ff", ownFormFactor },
                { "ips", GetLocalIpv4s() },
                { "ver", AppInfo.Version }
            };
            return SendPayload(peerId, host, port, acctTag, payload);
        }
    }
}
