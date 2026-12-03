using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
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
        const int MaxFrameBytes = 262144;
        const long MaxSkewMs = 30000;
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

        sealed class DerivedKey
        {
            public string RawKey;
            public string Tag;
            public byte[] EncKey;
            public byte[] MacKey;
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
        static readonly LinkedList<string> NonceQueue = new LinkedList<string>();
        static readonly HashSet<string> NonceSet = new HashSet<string>(StringComparer.Ordinal);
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

        static byte[] Sha256(string s)
        {
            using (SHA256 sha = SHA256.Create()) return sha.ComputeHash(Encoding.UTF8.GetBytes(s));
        }

        static DerivedKey DeriveKey(string rawKey)
        {
            string k = (rawKey ?? "").Trim();
            if (string.IsNullOrEmpty(k)) return null;
            byte[] tagHash = Sha256("prism-override-tag-v1|" + k);
            string tag = BitConverter.ToString(tagHash, 0, 8).Replace("-", "").ToLowerInvariant();
            return new DerivedKey
            {
                RawKey = k,
                Tag = tag,
                EncKey = Sha256("prism-override-enc-v1|" + k),
                MacKey = Sha256("prism-override-mac-v1|" + k)
            };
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
            if (string.IsNullOrEmpty(nonce) || nonce.Length < 8) return false;
            if (Math.Abs(NowMs() - ts) > MaxSkewMs) return false;
            lock (Sync)
            {
                if (NonceSet.Contains(nonce)) return false;
                NonceSet.Add(nonce);
                NonceQueue.AddLast(nonce);
                while (NonceQueue.Count > 128)
                {
                    string old = NonceQueue.First.Value;
                    NonceQueue.RemoveFirst();
                    NonceSet.Remove(old);
                }
                return true;
            }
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

        public static void Configure(bool isEnabled, ArrayList accountKeys, string devName, string src, bool playing, string customHosts = null)
        {
            EnsureDeviceId();
            bool shouldRun = false;
            bool clearPeers = false;
            lock (Sync)
            {
                enabled = isEnabled;
                string official = DeviceNames.GetLocalOfficialName();
                deviceName = !string.IsNullOrEmpty(official) ? official : (!string.IsNullOrEmpty(devName) ? devName.Trim() : Environment.MachineName);
                activeSource = src ?? "";
                activePlaying = playing;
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
                if (accountKeys != null)
                {
                    foreach (object item in accountKeys)
                    {
                        DerivedKey dk = DeriveKey(Convert.ToString(item));
                        if (dk != null) KeysByTag[dk.Tag] = dk;
                    }
                }
                shouldRun = enabled && KeysByTag.Count > 0;
                if (!shouldRun)
                {
                    clearPeers = Peers.Count > 0;
                    Peers.Clear();
                }
                else
                {
                    List<string> staleTags = new List<string>();
                    foreach (KeyValuePair<string, PeerInfo> kv in Peers)
                    {
                        if (string.IsNullOrEmpty(kv.Value.MatchTag) || !KeysByTag.ContainsKey(kv.Value.MatchTag))
                            staleTags.Add(kv.Key);
                    }
                    foreach (string k in staleTags) { Peers.Remove(k); clearPeers = true; }
                    if (LoadKnownPeersLocked()) clearPeers = true;
                }
            }
            if (shouldRun) StartListeners();
            else Stop();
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
            bool stream = (src == "spotify" || src == "ytm");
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
                { "tags", tags }
            };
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
                    if (string.IsNullOrEmpty(pid) || pid == deviceId || string.IsNullOrEmpty(tag) || !KeysByTag.ContainsKey(tag) || pPort <= 0 || seen < expiry)
                        continue;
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
                        string h = Convert.ToString(ho);
                        if (!string.IsNullOrEmpty(h) && !h.StartsWith("127.", StringComparison.Ordinal) && !p.Hosts.Contains(h)) p.Hosts.Add(h);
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

        static void NotifyPeersChanged()
        {
            Action<List<Dictionary<string, object>>> cb = OnPeersChanged;
            if (cb != null)
            {
                try { cb(GetPeers()); } catch { }
            }
        }

        static void StartListeners()
        {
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
                }, null, 250, 3500);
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
                "tailscale",
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Tailscale", "tailscale.exe")
            };
            foreach (string bin in tsBins)
            {
                if (found.Count > 0) break;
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

        static List<string> CollectDirectHosts()
        {
            List<string> hosts = new List<string>();
            lock (Sync)
            {
                foreach (string h in CustomHosts) if (!hosts.Contains(h)) hosts.Add(h);
                foreach (PeerInfo p in Peers.Values)
                {
                    foreach (string h in p.Hosts) if (!string.IsNullOrEmpty(h) && !hosts.Contains(h)) hosts.Add(h);
                }
            }
            foreach (string h in ParseHostList(Vault.GetSecret("override_known_hosts"))) if (!hosts.Contains(h)) hosts.Add(h);
            foreach (string h in GetTailscaleIps()) if (!hosts.Contains(h)) hosts.Add(h);
            return hosts;
        }

        static void UpsertPeer(string pid, string nm, string plat, string ff, string primaryHost, int pPort,
            string matchTag, string src, bool pl, string ver, ArrayList ipsArr, Dictionary<string, object> meta)
        {
            if (string.IsNullOrEmpty(pid) || pid == deviceId || pPort <= 0 || pPort > 65535) return;
            string resolved = DeviceNames.ResolveFriendlyName(nm);
            if (string.IsNullOrEmpty(resolved)) resolved = string.IsNullOrEmpty(nm) ? "Prism" : nm;
            string tid = meta != null ? Json.Str(meta, "tid") : "";
            string tTitle = meta != null ? Json.Str(meta, "title") : "";
            string tArtist = meta != null ? Json.Str(meta, "artist") : "";
            string tArt = meta != null ? Json.Str(meta, "art") : "";
            long posMs = meta != null ? Math.Max(0L, Json.Long(meta, "posMs")) : 0L;
            long durMs = meta != null ? Math.Max(0L, Json.Long(meta, "durMs")) : 0L;
            bool streamable = meta != null && Json.Bool(meta, "st", src == "spotify" || src == "ytm");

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
                if (!existing.Online || existing.Name != resolved || existing.Host != primaryHost || existing.Port != pPort)
                    persist = true;
                if (!existing.Online || existing.Name != resolved || existing.Host != primaryHost || existing.Port != pPort || existing.Source != src || existing.Playing != pl
                    || existing.Streamable != streamable || existing.TrackId != tid || existing.TrackArt != tArt
                    || (!string.IsNullOrEmpty(ff) && existing.FormFactor != ff))
                    changed = true;
                existing.Online = true;
                existing.Name = resolved;
                existing.Platform = plat;
                if (!string.IsNullOrEmpty(ff)) existing.FormFactor = ff;
                existing.Host = primaryHost;
                existing.Port = pPort;
                existing.MatchTag = matchTag;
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
                if (!string.IsNullOrEmpty(primaryHost) && !existing.Hosts.Contains(primaryHost)) { existing.Hosts.Insert(0, primaryHost); persist = true; }
                if (ipsArr != null)
                {
                    foreach (object ipObj in ipsArr)
                    {
                        string ip = Convert.ToString(ipObj);
                        if (!string.IsNullOrEmpty(ip) && !ip.StartsWith("127.", StringComparison.Ordinal) && !existing.Hosts.Contains(ip))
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
            string msg = Json.Stringify(new Dictionary<string, object> { { "t", "p" }, { "id", deviceId } });
            BroadcastUdp(Encoding.UTF8.GetBytes(msg));
            SendBeacon();
            ThreadPool.QueueUserWorkItem(delegate { ProbeDirectHostsNow(); });
        }

        static void ProbeDirectHostsIfDue()
        {
            long now = NowMs();
            if (now - lastDirectProbeMs < 5500) return;
            ThreadPool.QueueUserWorkItem(delegate { ProbeDirectHostsNow(); });
        }

        static void ProbeDirectHostsNow()
        {
            if (!running) return;
            lastDirectProbeMs = NowMs();
            List<string> targets = CollectDirectHosts();
            if (targets.Count == 0) return;
            List<DerivedKey> dks;
            string nm, src;
            bool pl;
            int myPort;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) return;
                dks = new List<DerivedKey>(KeysByTag.Values);
                nm = deviceName; src = activeSource; pl = activePlaying; myPort = tcpPort;
            }
            List<string> myIps = GetLocalIpv4s();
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
                                        { "senderId", deviceId },
                                        { "senderName", nm },
                                        { "senderPlatform", "windows" },
                                        { "ff", "pc" },
                                        { "senderPort", myPort },
                                        { "src", src },
                                        { "playing", pl },
                                        { "ips", myIps },
                                        { "ver", AppInfo.Version },
                                        { "ts", NowMs() },
                                        { "nonce", NewHexNonce(12) }
                                    };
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
        }

        static void SendBeacon()
        {
            if (!running || tcpPort <= 0) return;
            EnsureDeviceId();
            List<string> tags;
            string nm, src;
            bool pl;
            Dictionary<string, object> snapCopy;
            lock (Sync)
            {
                if (!enabled || KeysByTag.Count == 0) return;
                tags = new List<string>(KeysByTag.Keys);
                nm = deviceName;
                src = activeSource;
                pl = activePlaying;
                snapCopy = lastSnapshot;
            }
            Dictionary<string, object> pkt = new Dictionary<string, object>
            {
                { "t", "b" },
                { "id", deviceId },
                { "name", nm },
                { "plat", "windows" },
                { "ff", "pc" },
                { "port", tcpPort },
                { "tags", tags },
                { "ips", GetLocalIpv4s() },
                { "src", src },
                { "playing", pl },
                { "ver", AppInfo.Version }
            };
            AppendTrackSummary(pkt, snapCopy);
            string json = Json.Stringify(pkt);
            byte[] bytes = Encoding.UTF8.GetBytes(json);
            if (bytes.Length > 1400)
            {
                pkt.Remove("art");
                bytes = Encoding.UTF8.GetBytes(Json.Stringify(pkt));
            }
            if (bytes.Length <= 1400) BroadcastUdp(bytes);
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
                    string pid = Json.Str(msg, "id");
                    if (string.IsNullOrEmpty(pid) || pid == deviceId) continue;

                    if (t == "p")
                    {
                        SendBeacon();
                        continue;
                    }
                    if (t != "b") continue;

                    int pPort = Json.Int(msg, "port");
                    if (pPort <= 0 || pPort > 65535) continue;
                    ArrayList pTags = Json.Arr(msg, "tags");
                    string matchTag = null;
                    lock (Sync)
                    {
                        if (!enabled) continue;
                        foreach (object tk in pTags)
                        {
                            string tagStr = Convert.ToString(tk);
                            if (!string.IsNullOrEmpty(tagStr) && KeysByTag.ContainsKey(tagStr))
                            {
                                matchTag = tagStr;
                                break;
                            }
                        }
                    }
                    if (matchTag == null) continue;
                    UpsertPeer(
                        pid,
                        Json.Str(msg, "name", "Prism"),
                        Json.Str(msg, "plat", "android"),
                        Json.Str(msg, "ff", ""),
                        remote.Address.ToString(),
                        pPort,
                        matchTag,
                        Json.Str(msg, "src"),
                        Json.Bool(msg, "playing"),
                        Json.Str(msg, "ver"),
                        Json.Arr(msg, "ips"),
                        msg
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
                    ThreadPool.QueueUserWorkItem(delegate { HandleTcpClient(cl); });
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
                        if (src != "spotify" && src != "ytm") return;
                        Dictionary<string, object> fwd = new Dictionary<string, object>(msg);
                        fwd["senderHost"] = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();
                        fwd["acctTag"] = dk.Tag;
                        Action<Dictionary<string, object>> cb = OnIncomingOverride;
                        if (cb != null) cb(fwd);
                    }
                    else if (cmd == "pull_override")
                    {
                        string sh = ((IPEndPoint)client.Client.RemoteEndPoint).Address.ToString();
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
                        Action<Dictionary<string, object>> pcb = OnPullRequest;
                        if (pcb != null) pcb(fwd);
                    }
                    else if (cmd == "hello")
                    {
                        resp["port"] = tcpPort;
                        resp["ff"] = "pc";
                        resp["ips"] = GetLocalIpv4s();
                        resp["src"] = activeSource;
                        resp["playing"] = activePlaying;
                        resp["ver"] = AppInfo.Version;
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
                        if (act == "reclaim")
                        {
                            lock (Sync)
                            {
                                foreach (KeyValuePair<string, object> kv in lastSnapshot)
                                    resp[kv.Key] = kv.Value;
                            }
                        }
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

        public static Dictionary<string, object> SendPayload(string host, int port, string acctTag, Dictionary<string, object> payload)
        {
            EnsureDeviceId();
            if (string.IsNullOrEmpty(host) || port <= 0 || port > 65535)
                throw new ApiException("잘못된 기기 주소");

            DerivedKey dk;
            lock (Sync)
            {
                if (!enabled) throw new ApiException("오버라이드가 꺼져 있어요");
                if (string.IsNullOrEmpty(acctTag) || !KeysByTag.TryGetValue(acctTag, out dk))
                    throw new ApiException("계정 인증 키가 일치하지 않아요");
            }

            Dictionary<string, object> body = payload != null ? new Dictionary<string, object>(payload) : new Dictionary<string, object>();
            body["v"] = 1;
            body["ts"] = NowMs();
            body["nonce"] = NewHexNonce(12);
            body["senderId"] = deviceId;
            body["senderName"] = deviceName;
            body["senderPlatform"] = "windows";
            body["ff"] = "pc";
            lock (Sync) { if (tcpPort > 0) body["senderPort"] = tcpPort; }

            string env = EncryptEnvelope(dk, body);
            List<string> tryHosts = new List<string> { host };
            ulong peerBleAddr = 0;
            lock (Sync)
            {
                foreach (PeerInfo p in Peers.Values)
                {
                    if (p.MatchTag == acctTag && (p.Host == host || p.Hosts.Contains(host)))
                    {
                        foreach (string h in p.Hosts) if (!string.IsNullOrEmpty(h) && !tryHosts.Contains(h)) tryHosts.Add(h);
                        if (p.BleAddr != 0) peerBleAddr = p.BleAddr;
                    }
                }
            }
            int[] portsToTry = (port == DefaultTcpPort) ? new[] { port } : new[] { port, DefaultTcpPort };
            Exception lastErr = null;
            foreach (int tp in portsToTry)
            {
                foreach (string h in tryHosts)
                {
                    try
                    {
                        using (TcpClient cl = new TcpClient())
                        {
                            IAsyncResult ar = cl.BeginConnect(h, tp, null, null);
                            if (!ar.AsyncWaitHandle.WaitOne(2600)) continue;
                            cl.EndConnect(ar);
                            cl.ReceiveTimeout = 5000;
                            cl.SendTimeout = 5000;
                            NetworkStream ns = cl.GetStream();
                            WriteFrame(ns, env);
                            string rawResp = ReadFrame(ns);
                            if (string.IsNullOrEmpty(rawResp)) throw new ApiException("응답이 없어요");
                            DerivedKey rdk;
                            Dictionary<string, object> dec = DecryptEnvelope(rawResp, out rdk);
                            if (dec == null) throw new ApiException("응답 서명 검증 실패");
                            RememberHost(h);
                            return dec;
                        }
                    }
                    catch (ApiException) { throw; }
                    catch (Exception ex) { lastErr = ex; }
                }
            }
            // Cross-Wi-Fi / Sleeping Android Peer Fallback: BLE Wake burst + BLE GATT encrypted transfer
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
            throw new ApiException(lastErr != null ? lastErr.Message : "대상 기기에 연결하지 못했어요");
        }

        public static Dictionary<string, object> RequestPull(string host, int port, string acctTag)
        {
            Dictionary<string, object> payload = new Dictionary<string, object>
            {
                { "cmd", "pull_override" },
                { "ff", "pc" },
                { "ips", GetLocalIpv4s() },
                { "ver", AppInfo.Version }
            };
            return SendPayload(host, port, acctTag, payload);
        }
    }
}
