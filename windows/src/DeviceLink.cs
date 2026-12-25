using System;
using System.Collections.Generic;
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
    /// B1C1: Windows PC side of DeviceLink ("폰에서 가져오기"), byte-for-byte compatible with Android's
    /// DeviceLink.PhoneSide and LinkCrypto (P-256 ECDH + HKDF-SHA256 + AES-256-GCM over 4B BE frames).
    /// Uses Windows BCrypt (bcrypt.dll) P/Invoke because .NET Framework 4.8 lacks managed AES-GCM / ECDH raw secret.
    /// </summary>
    public static class DeviceLink
    {
        const int ProtocolVersion = 1;
        const int MaxFrame = 1024 * 1024;
        static readonly byte[] SpkiHeader = {
            0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01,
            0x06, 0x08, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00, 0x04
        };

        static TcpListener listener;
        static volatile bool running;
        static volatile bool agreed;
        static byte[] token;
        static volatile LinkChannel activeChannel;
        static TcpClient activeClient;
        static readonly object sendLock = new object();
        static Action<string, Dictionary<string, object>> emit;

        public static void SetEmitter(Action<string, Dictionary<string, object>> emitter) { emit = emitter; }

        public static Dictionary<string, object> Start(string deviceName)
        {
            Stop();
            token = RandomBytes(16);
            agreed = false;
            listener = new TcpListener(IPAddress.Any, 0);
            listener.Start();
            int port = ((IPEndPoint)listener.LocalEndpoint).Port;
            running = true;

            List<string> ips = LocalIpv4List();
            string qr = "prismmusic://pair?h=" + string.Join(",", ips) + "&p=" + port + "&t=" + B64Url(token);
            string name = string.IsNullOrWhiteSpace(deviceName) ? DeviceNames.GetLocalOfficialName() : deviceName.Trim();

            Thread t = new Thread(() => AcceptLoop(name)) { IsBackground = true, Name = "prism-link" };
            t.Start();
            return new Dictionary<string, object> { { "ok", true }, { "qr", qr }, { "port", port }, { "hosts", ips } };
        }

        public static void Agree()
        {
            if (agreed) return;
            agreed = true;
            try
            {
                LinkChannel ch = activeChannel;
                TcpClient c = activeClient;
                if (ch != null && c != null && c.Connected)
                {
                    lock (sendLock) { WriteFrame(c.GetStream(), ch.Seal("{\"op\":\"agree\"}")); }
                }
            }
            catch { }
        }

        public static void Stop()
        {
            running = false;
            agreed = false;
            activeChannel = null;
            try { if (activeClient != null) activeClient.Close(); } catch { }
            activeClient = null;
            try { if (listener != null) listener.Stop(); } catch { }
            listener = null;
        }

        static void AcceptLoop(string deviceName)
        {
            try
            {
                while (running)
                {
                    TcpClient client = listener.AcceptTcpClient();
                    ServeClient(client, deviceName);
                }
            }
            catch
            {
                if (running) EmitEvent("link.failed", new Dictionary<string, object> { { "error", "listener_stopped" } });
            }
        }

        static void ServeClient(TcpClient client, string deviceName)
        {
            activeClient = client;
            agreed = false;
            try
            {
                client.ReceiveTimeout = 20000;
                client.SendTimeout = 20000;
                client.NoDelay = true;
                NetworkStream stream = client.GetStream();

                using (BCryptKeyPair myKeys = BCryptKeyPair.GenerateP256())
                {
                    byte[] myPub = myKeys.ExportSpki();
                    byte[] myNonce = RandomBytes(16);
                    byte[] commit = Sha256Parts(Encoding.UTF8.GetBytes("prism-link-commit-v1"), myPub, myNonce);

                    WriteFrame(stream, Json.Stringify(new Dictionary<string, object> {
                        { "v", ProtocolVersion }, { "name", deviceName }, { "ff", "pc" }, { "commit", B64Url(commit) }
                    }));

                    Dictionary<string, object> phoneHello = Json.Parse(ReadFrame(stream));
                    byte[] phonePub = UnB64Url(Json.Str(phoneHello, "pk"));
                    byte[] phoneNonce = UnB64Url(Json.Str(phoneHello, "n"));

                    WriteFrame(stream, Json.Stringify(new Dictionary<string, object> {
                        { "pk", B64Url(myPub) }, { "n", B64Url(myNonce) }
                    }));

                    byte[] secret = myKeys.DeriveRawSecret(phonePub);
                    LinkChannel ch = new LinkChannel(secret, myPub, myNonce, phonePub, phoneNonce, false);
                    activeChannel = ch;

                    Dictionary<string, object> sealedHello = Json.Parse(ch.Open(ReadFrame(stream)));
                    byte[] sentToken = UnB64Url(Json.Str(sealedHello, "t"));
                    bool trusted = ConstantTimeEquals(token, sentToken);
                    agreed = trusted;
                    string phoneName = Json.Str(sealedHello, "name", "Phone");
                    EmitEvent("link.phone", new Dictionary<string, object> {
                        { "name", phoneName }, { "digits", ch.Digits }, { "trusted", trusted }
                    });
                    if (trusted) { lock (sendLock) { WriteFrame(stream, ch.Seal("{\"op\":\"agree\"}")); } }

                    client.ReceiveTimeout = 300000;
                    while (running)
                    {
                        string frame = ReadFrame(stream);
                        if (frame == null) break;
                        Dictionary<string, object> msg = Json.Parse(ch.Open(frame));
                        string op = Json.Str(msg, "op");
                        if (op == "bundle")
                        {
                            if (!agreed) throw new InvalidOperationException("not agreed");
                            object data = msg.ContainsKey("data") ? msg["data"] : new Dictionary<string, object>();
                            ApplyBundle(data as Dictionary<string, object>);
                            lock (sendLock) { WriteFrame(stream, ch.Seal("{\"op\":\"got\"}")); }
                            EmitEvent("link.received", new Dictionary<string, object> { { "ok", true }, { "data", data } });
                            break;
                        }
                        if (op == "bye") break;
                    }
                }
            }
            catch (Exception ex)
            {
                if (running) EmitEvent("link.failed", new Dictionary<string, object> { { "error", ex.Message } });
            }
            finally
            {
                activeChannel = null;
                try { client.Close(); } catch { }
            }
        }

        static void ApplyBundle(Dictionary<string, object> bundle)
        {
            if (bundle == null) return;
            if (bundle.ContainsKey("override") && bundle["override"] is Dictionary<string, object>)
            {
                var ov = (Dictionary<string, object>)bundle["override"];
                string pk = Json.Str(ov, "passkey").Trim();
                if (pk.Length >= 6) Vault.SetSecret("override_passkey", pk);
                string custom = Json.Str(ov, "custom").Trim();
                if (!string.IsNullOrEmpty(custom)) Vault.SetSecret("override_custom_hosts", custom);
            }
            if (bundle.ContainsKey("ytm") && bundle["ytm"] is Dictionary<string, object>)
            {
                var ytm = (Dictionary<string, object>)bundle["ytm"];
                string cookie = Json.Str(ytm, "cookie");
                if (!string.IsNullOrEmpty(cookie)) Vault.SetSecret("ytm_cookie", cookie);
            }
        }

        static void EmitEvent(string name, Dictionary<string, object> data)
        {
            if (emit != null) try { emit(name, data); } catch { }
        }

        // ---- Public crypto helpers exposed for cross-platform loopback tests ----
        public static byte[] Sha256Parts(params byte[][] parts)
        {
            using (SHA256 sha = SHA256.Create())
            {
                foreach (byte[] p in parts)
                {
                    byte[] len = BitConverter.GetBytes(p.Length);
                    if (BitConverter.IsLittleEndian) Array.Reverse(len);
                    sha.TransformBlock(len, 0, 4, null, 0);
                    sha.TransformBlock(p, 0, p.Length, null, 0);
                }
                sha.TransformFinalBlock(new byte[0], 0, 0);
                return sha.Hash;
            }
        }

        public static byte[] Hkdf(byte[] secret, byte[] salt, string info)
        {
            byte[] prk;
            using (HMACSHA256 h = new HMACSHA256(salt)) prk = h.ComputeHash(secret);
            byte[] infoBytes = Encoding.UTF8.GetBytes(info);
            byte[] input = new byte[infoBytes.Length + 1];
            Buffer.BlockCopy(infoBytes, 0, input, 0, infoBytes.Length);
            input[input.Length - 1] = 1;
            using (HMACSHA256 h = new HMACSHA256(prk)) return h.ComputeHash(input);
        }

        public static string B64Url(byte[] b)
        {
            return Convert.ToBase64String(b).Replace('+', '-').Replace('/', '_').TrimEnd('=');
        }

        public static byte[] UnB64Url(string s)
        {
            if (string.IsNullOrEmpty(s)) return new byte[0];
            string p = s.Replace('-', '+').Replace('_', '/');
            while (p.Length % 4 != 0) p += "=";
            return Convert.FromBase64String(p);
        }

        static byte[] RandomBytes(int n)
        {
            byte[] b = new byte[n];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(b);
            return b;
        }

        static bool ConstantTimeEquals(byte[] a, byte[] b)
        {
            if (a == null || b == null || a.Length != b.Length) return false;
            int diff = 0;
            for (int i = 0; i < a.Length; i++) diff |= a[i] ^ b[i];
            return diff == 0;
        }

        static void WriteFrame(Stream s, string text)
        {
            byte[] data = Encoding.UTF8.GetBytes(text);
            byte[] hdr = BitConverter.GetBytes(data.Length);
            if (BitConverter.IsLittleEndian) Array.Reverse(hdr);
            s.Write(hdr, 0, 4);
            s.Write(data, 0, data.Length);
            s.Flush();
        }

        static string ReadFrame(Stream s)
        {
            byte[] hdr = ReadExact(s, 4);
            if (hdr == null) return null;
            if (BitConverter.IsLittleEndian) Array.Reverse(hdr);
            int len = BitConverter.ToInt32(hdr, 0);
            if (len < 0 || len > MaxFrame) throw new IOException("Bad frame length");
            byte[] data = ReadExact(s, len);
            return data == null ? null : Encoding.UTF8.GetString(data);
        }

        static byte[] ReadExact(Stream s, int len)
        {
            byte[] buf = new byte[len];
            int got = 0;
            while (got < len)
            {
                int r = s.Read(buf, got, len - got);
                if (r <= 0) { if (got == 0) return null; throw new EndOfStreamException(); }
                got += r;
            }
            return buf;
        }

        public static List<string> LocalIpv4List()
        {
            List<KeyValuePair<int, string>> ranked = new List<KeyValuePair<int, string>>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    string desc = ((ni.Name ?? "") + " " + (ni.Description ?? "")).ToLowerInvariant();
                    bool isVirtual = desc.Contains("wsl") || desc.Contains("hyper-v") || desc.Contains("vethernet")
                        || desc.Contains("docker") || desc.Contains("vmware") || desc.Contains("virtualbox")
                        || desc.Contains("bluetooth") || desc.Contains("loopback") || desc.Contains("teredo");
                    bool hasGateway = false;
                    IPInterfaceProperties props = ni.GetIPProperties();
                    if (props.GatewayAddresses != null)
                    {
                        foreach (GatewayIPAddressInformation gw in props.GatewayAddresses)
                        {
                            if (gw.Address != null && gw.Address.AddressFamily == AddressFamily.InterNetwork
                                && !IPAddress.Any.Equals(gw.Address)) { hasGateway = true; break; }
                        }
                    }
                    foreach (UnicastIPAddressInformation ua in props.UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork || IPAddress.IsLoopback(ua.Address)) continue;
                        string ip = ua.Address.ToString();
                        if (ip.StartsWith("169.254.")) continue; // skip APIPA link-local
                        int score = 0;
                        if (hasGateway) score += 100;
                        if (!isVirtual) score += 50;
                        if (ip.StartsWith("192.168.")) score += 20;
                        else if (ip.StartsWith("10.")) score += 15;
                        else if (ip.StartsWith("172.")) score += 5;
                        bool exists = false;
                        foreach (KeyValuePair<int, string> item in ranked) { if (item.Value == ip) { exists = true; break; } }
                        if (!exists) ranked.Add(new KeyValuePair<int, string>(score, ip));
                    }
                }
            }
            catch { }
            ranked.Sort(delegate(KeyValuePair<int, string> a, KeyValuePair<int, string> b) { return b.Key.CompareTo(a.Key); });
            List<string> ips = new List<string>();
            for (int i = 0; i < ranked.Count && ips.Count < 4; i++) ips.Add(ranked[i].Value);
            if (ips.Count == 0) ips.Add("127.0.0.1");
            return ips;
        }

        public sealed class LinkChannel
        {
            public readonly string Digits;
            readonly byte[] sendKey, readKey;
            long sent, read;
            readonly object sync = new object();

            public LinkChannel(byte[] secret, byte[] tvPub, byte[] tvNonce, byte[] phonePub, byte[] phoneNonce, bool isPhone)
            {
                byte[] salt = Sha256Parts(Encoding.UTF8.GetBytes("prism-link-v1"), tvPub, tvNonce, phonePub, phoneNonce);
                byte[] toTv = Hkdf(secret, salt, "phone>tv");
                byte[] toPhone = Hkdf(secret, salt, "tv>phone");
                sendKey = isPhone ? toTv : toPhone;
                readKey = isPhone ? toPhone : toTv;
                byte[] dBytes = Hkdf(secret, salt, "digits");
                ulong n = 0;
                for (int i = 0; i < 8; i++) n = (n << 8) | dBytes[i];
                n &= 0x7FFFFFFFFFFFFFFFUL;
                Digits = (n % 1000000UL).ToString("000000");
            }

            public string Seal(string plain)
            {
                lock (sync)
                {
                    byte[] iv = CounterIv(sent++);
                    return B64Url(AesGcmEncrypt(sendKey, iv, Encoding.UTF8.GetBytes(plain)));
                }
            }

            public string Open(string sealedB64)
            {
                lock (sync)
                {
                    byte[] iv = CounterIv(read++);
                    return Encoding.UTF8.GetString(AesGcmDecrypt(readKey, iv, UnB64Url(sealedB64)));
                }
            }

            static byte[] CounterIv(long counter)
            {
                byte[] iv = new byte[12];
                byte[] c = BitConverter.GetBytes(counter);
                if (BitConverter.IsLittleEndian) Array.Reverse(c);
                Buffer.BlockCopy(c, 0, iv, 4, 8);
                return iv;
            }
        }

        // ---- BCrypt P-256 ECDH & AES-256-GCM P/Invoke ----
        public sealed class BCryptKeyPair : IDisposable
        {
            IntPtr hAlg, hKey;

            public static BCryptKeyPair GenerateP256()
            {
                BCryptKeyPair kp = new BCryptKeyPair();
                Check(BCryptOpenAlgorithmProvider(out kp.hAlg, "ECDH_P256", null, 0), "Open ECDH_P256");
                Check(BCryptGenerateKeyPair(kp.hAlg, out kp.hKey, 256, 0), "GenerateKeyPair");
                Check(BCryptFinalizeKeyPair(kp.hKey, 0), "FinalizeKeyPair");
                return kp;
            }

            public byte[] ExportSpki()
            {
                int size = 0;
                Check(BCryptExportKey(hKey, IntPtr.Zero, "ECCPUBLICBLOB", null, 0, out size, 0), "ExportKey size");
                byte[] blob = new byte[size];
                Check(BCryptExportKey(hKey, IntPtr.Zero, "ECCPUBLICBLOB", blob, blob.Length, out size, 0), "ExportKey");
                // BCRYPT_ECCKEY_BLOB: [dwMagic:4][cbKey:4][X:cbKey][Y:cbKey]
                int cb = BitConverter.ToInt32(blob, 4);
                byte[] spki = new byte[SpkiHeader.Length + cb * 2];
                Buffer.BlockCopy(SpkiHeader, 0, spki, 0, SpkiHeader.Length);
                Buffer.BlockCopy(blob, 8, spki, SpkiHeader.Length, cb * 2);
                return spki;
            }

            public byte[] DeriveRawSecret(byte[] peerSpki)
            {
                if (peerSpki == null || peerSpki.Length != SpkiHeader.Length + 64)
                    throw new CryptographicException("Invalid P-256 SPKI length");
                for (int i = 0; i < SpkiHeader.Length; i++)
                    if (peerSpki[i] != SpkiHeader[i]) throw new CryptographicException("Invalid P-256 SPKI header");

                byte[] peerBlob = new byte[8 + 64];
                // BCRYPT_ECDH_PUBLIC_P256_MAGIC = 0x314B4345 ('ECK1')
                Buffer.BlockCopy(BitConverter.GetBytes(0x314B4345), 0, peerBlob, 0, 4);
                Buffer.BlockCopy(BitConverter.GetBytes(32), 0, peerBlob, 4, 4);
                Buffer.BlockCopy(peerSpki, SpkiHeader.Length, peerBlob, 8, 64);

                IntPtr hPeer = IntPtr.Zero, hSecret = IntPtr.Zero;
                try
                {
                    Check(BCryptImportKeyPair(hAlg, IntPtr.Zero, "ECCPUBLICBLOB", out hPeer, peerBlob, peerBlob.Length, 0), "ImportKeyPair");
                    Check(BCryptSecretAgreement(hKey, hPeer, out hSecret, 0), "SecretAgreement");
                    int len = 0;
                    Check(BCryptDeriveKey(hSecret, "TRUNCATE", IntPtr.Zero, null, 0, out len, 0), "DeriveKey size");
                    byte[] raw = new byte[len];
                    Check(BCryptDeriveKey(hSecret, "TRUNCATE", IntPtr.Zero, raw, raw.Length, out len, 0), "DeriveKey");
                    // BCrypt TRUNCATE returns raw X coordinate in little-endian; Java/Node expect big-endian.
                    Array.Reverse(raw);
                    return raw;
                }
                finally
                {
                    if (hSecret != IntPtr.Zero) BCryptDestroySecret(hSecret);
                    if (hPeer != IntPtr.Zero) BCryptDestroyKey(hPeer);
                }
            }

            public void Dispose()
            {
                if (hKey != IntPtr.Zero) { BCryptDestroyKey(hKey); hKey = IntPtr.Zero; }
                if (hAlg != IntPtr.Zero) { BCryptCloseAlgorithmProvider(hAlg, 0); hAlg = IntPtr.Zero; }
            }
        }

        [StructLayout(LayoutKind.Sequential)]
        struct BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO
        {
            public int cbSize;
            public int dwInfoVersion;
            public IntPtr pbNonce;
            public int cbNonce;
            public IntPtr pbAuthData;
            public int cbAuthData;
            public IntPtr pbTag;
            public int cbTag;
            public IntPtr pbMacContext;
            public int cbMacContext;
            public int cbAAD;
            public long cbData;
            public int dwFlags;
        }

        public static byte[] AesGcmEncrypt(byte[] key, byte[] iv, byte[] plain)
        {
            IntPtr hAlg = IntPtr.Zero, hKey = IntPtr.Zero;
            GCHandle hIv = default(GCHandle), hTag = default(GCHandle);
            try
            {
                Check(BCryptOpenAlgorithmProvider(out hAlg, "AES", null, 0), "Open AES");
                byte[] mode = Encoding.Unicode.GetBytes("ChainingModeGCM\0");
                Check(BCryptSetProperty(hAlg, "ChainingMode", mode, mode.Length, 0), "Set GCM");
                Check(BCryptGenerateSymmetricKey(hAlg, out hKey, IntPtr.Zero, 0, key, key.Length, 0), "Gen AES key");

                byte[] tag = new byte[16];
                byte[] cipher = new byte[plain.Length];
                hIv = GCHandle.Alloc(iv, GCHandleType.Pinned);
                hTag = GCHandle.Alloc(tag, GCHandleType.Pinned);
                var info = new BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO
                {
                    cbSize = Marshal.SizeOf(typeof(BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO)),
                    dwInfoVersion = 1,
                    pbNonce = hIv.AddrOfPinnedObject(),
                    cbNonce = iv.Length,
                    pbTag = hTag.AddrOfPinnedObject(),
                    cbTag = tag.Length
                };
                int outLen;
                Check(BCryptEncrypt(hKey, plain, plain.Length, ref info, null, 0, cipher, cipher.Length, out outLen, 0), "BCryptEncrypt");
                byte[] combined = new byte[outLen + 16];
                Buffer.BlockCopy(cipher, 0, combined, 0, outLen);
                Buffer.BlockCopy(tag, 0, combined, outLen, 16);
                return combined;
            }
            finally
            {
                if (hIv.IsAllocated) hIv.Free();
                if (hTag.IsAllocated) hTag.Free();
                if (hKey != IntPtr.Zero) BCryptDestroyKey(hKey);
                if (hAlg != IntPtr.Zero) BCryptCloseAlgorithmProvider(hAlg, 0);
            }
        }

        public static byte[] AesGcmDecrypt(byte[] key, byte[] iv, byte[] combined)
        {
            if (combined == null || combined.Length < 16) throw new CryptographicException("Ciphertext too short");
            int ctLen = combined.Length - 16;
            byte[] cipher = new byte[ctLen];
            byte[] tag = new byte[16];
            Buffer.BlockCopy(combined, 0, cipher, 0, ctLen);
            Buffer.BlockCopy(combined, ctLen, tag, 0, 16);

            IntPtr hAlg = IntPtr.Zero, hKey = IntPtr.Zero;
            GCHandle hIv = default(GCHandle), hTag = default(GCHandle);
            try
            {
                Check(BCryptOpenAlgorithmProvider(out hAlg, "AES", null, 0), "Open AES");
                byte[] mode = Encoding.Unicode.GetBytes("ChainingModeGCM\0");
                Check(BCryptSetProperty(hAlg, "ChainingMode", mode, mode.Length, 0), "Set GCM");
                Check(BCryptGenerateSymmetricKey(hAlg, out hKey, IntPtr.Zero, 0, key, key.Length, 0), "Gen AES key");

                byte[] plain = new byte[ctLen];
                hIv = GCHandle.Alloc(iv, GCHandleType.Pinned);
                hTag = GCHandle.Alloc(tag, GCHandleType.Pinned);
                var info = new BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO
                {
                    cbSize = Marshal.SizeOf(typeof(BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO)),
                    dwInfoVersion = 1,
                    pbNonce = hIv.AddrOfPinnedObject(),
                    cbNonce = iv.Length,
                    pbTag = hTag.AddrOfPinnedObject(),
                    cbTag = tag.Length
                };
                int outLen;
                Check(BCryptDecrypt(hKey, cipher, cipher.Length, ref info, null, 0, plain, plain.Length, out outLen, 0), "BCryptDecrypt");
                if (outLen == plain.Length) return plain;
                byte[] trimmed = new byte[outLen];
                Buffer.BlockCopy(plain, 0, trimmed, 0, outLen);
                return trimmed;
            }
            finally
            {
                if (hIv.IsAllocated) hIv.Free();
                if (hTag.IsAllocated) hTag.Free();
                if (hKey != IntPtr.Zero) BCryptDestroyKey(hKey);
                if (hAlg != IntPtr.Zero) BCryptCloseAlgorithmProvider(hAlg, 0);
            }
        }

        static void Check(int status, string step)
        {
            if (status != 0) throw new CryptographicException(step + " failed: 0x" + status.ToString("X8"));
        }

        [DllImport("bcrypt.dll", CharSet = CharSet.Unicode)] static extern int BCryptOpenAlgorithmProvider(out IntPtr phAlg, string pszAlgId, string pszImpl, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptCloseAlgorithmProvider(IntPtr hAlg, int dwFlags);
        [DllImport("bcrypt.dll", CharSet = CharSet.Unicode)] static extern int BCryptSetProperty(IntPtr hObj, string pszProp, byte[] pbInput, int cbInput, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptGenerateKeyPair(IntPtr hAlg, out IntPtr phKey, int dwLength, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptFinalizeKeyPair(IntPtr hKey, int dwFlags);
        [DllImport("bcrypt.dll", CharSet = CharSet.Unicode)] static extern int BCryptExportKey(IntPtr hKey, IntPtr hExportKey, string pszBlobType, byte[] pbOutput, int cbOutput, out int pcbResult, int dwFlags);
        [DllImport("bcrypt.dll", CharSet = CharSet.Unicode)] static extern int BCryptImportKeyPair(IntPtr hAlg, IntPtr hImportKey, string pszBlobType, out IntPtr phKey, byte[] pbInput, int cbInput, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptDestroyKey(IntPtr hKey);
        [DllImport("bcrypt.dll")] static extern int BCryptSecretAgreement(IntPtr hPrivKey, IntPtr hPubKey, out IntPtr phSecret, int dwFlags);
        [DllImport("bcrypt.dll", CharSet = CharSet.Unicode)] static extern int BCryptDeriveKey(IntPtr hSecret, string pwszKDF, IntPtr pParameterList, byte[] pbDerivedKey, int cbDerivedKey, out int pcbResult, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptDestroySecret(IntPtr hSecret);
        [DllImport("bcrypt.dll")] static extern int BCryptGenerateSymmetricKey(IntPtr hAlg, out IntPtr phKey, IntPtr pbKeyObject, int cbKeyObject, byte[] pbSecret, int cbSecret, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptEncrypt(IntPtr hKey, byte[] pbInput, int cbInput, ref BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO pPaddingInfo, byte[] pbIV, int cbIV, byte[] pbOutput, int cbOutput, out int pcbResult, int dwFlags);
        [DllImport("bcrypt.dll")] static extern int BCryptDecrypt(IntPtr hKey, byte[] pbInput, int cbInput, ref BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO pPaddingInfo, byte[] pbIV, int cbIV, byte[] pbOutput, int cbOutput, out int pcbResult, int dwFlags);
    }
}
