using System;
using System.Collections.Generic;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Foundation;
using Windows.Storage.Streams;

namespace PrismPC
{
    /// <summary>
    /// Windows BLE Wake + Encrypted GATT Direct Client for cross-network Override (shared 0x7052 wire spec
    /// with Android Phone &amp; Wear OS). Safe no-op on desktops without a BLE adapter.
    /// </summary>
    public static class BleOverride
    {
        public const ushort ManufacturerId = 0x7052; // "Pr"
        public const byte ProtoVer = 0x01;
        public static readonly Guid ServiceUuid = new Guid("70726973-6d00-4f76-8001-000000000001");
        public static readonly Guid CharWriteUuid = new Guid("70726973-6d00-4f76-8001-000000000002");
        public static readonly Guid CharNotifyUuid = new Guid("70726973-6d00-4f76-8001-000000000003");

        static readonly object LockObj = new object();
        static BluetoothLEAdvertisementWatcher watcher;
        static BluetoothLEAdvertisementPublisher wakePublisher;
        static readonly Dictionary<string, ulong> TagToBleAddr = new Dictionary<string, ulong>(StringComparer.OrdinalIgnoreCase);
        static Action<string, ulong> onPeerDiscovered;

        public static byte[] EncodeMfgPayload(string tagHex, string deviceId, bool playing, bool wakeReq, bool gattReady)
        {
            byte[] outBuf = new byte[14];
            if (!string.IsNullOrEmpty(tagHex) && tagHex.Length >= 16)
            {
                for (int i = 0; i < 8; i++)
                {
                    try { outBuf[i] = Convert.ToByte(tagHex.Substring(i * 2, 2), 16); } catch { }
                }
            }
            using (SHA256 sha = SHA256.Create())
            {
                byte[] dh = sha.ComputeHash(Encoding.UTF8.GetBytes(deviceId ?? ""));
                System.Buffer.BlockCopy(dh, 0, outBuf, 8, 4);
            }
            // PC form factor code = 3 (bits 3..5)
            int flags = (playing ? 1 : 0) | (wakeReq ? 2 : 0) | (gattReady ? 4 : 0) | (3 << 3);
            outBuf[12] = (byte)flags;
            outBuf[13] = ProtoVer;
            return outBuf;
        }

        public static string DecodeTagHex(byte[] raw)
        {
            if (raw == null || raw.Length < 14 || raw[13] != ProtoVer) return "";
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.Append(raw[i].ToString("x2"));
            return sb.ToString();
        }

        public static List<byte[]> SplitChunks(byte[] data, int maxPayloadBytes)
        {
            List<byte[]> outList = new List<byte[]>();
            if (data == null) return outList;
            int chunkMax = Math.Max(20, Math.Min(220, maxPayloadBytes));
            int total = data.Length;
            int count = Math.Max(1, (total + chunkMax - 1) / chunkMax);
            for (int seq = 0; seq < count; seq++)
            {
                int off = seq * chunkMax;
                int len = Math.Min(chunkMax, total - off);
                byte[] pkt = new byte[6 + len];
                pkt[0] = 0x50;
                pkt[1] = 0x52;
                pkt[2] = (byte)(seq & 0xff);
                pkt[3] = (byte)((seq >> 8) & 0xff);
                pkt[4] = (byte)(total & 0xff);
                pkt[5] = (byte)((total >> 8) & 0xff);
                if (len > 0) System.Buffer.BlockCopy(data, off, pkt, 6, len);
                outList.Add(pkt);
            }
            return outList;
        }

        sealed class ChunkRx
        {
            byte[] buf;
            int totalLen = -1;
            int received = 0;
            int expectedSeq = 0;

            public string Feed(byte[] pkt)
            {
                if (pkt == null || pkt.Length < 6 || pkt[0] != 0x50 || pkt[1] != 0x52) { Reset(); return null; }
                int seq = pkt[2] | (pkt[3] << 8);
                int total = pkt[4] | (pkt[5] << 8);
                if (total <= 0 || total > 262144) { Reset(); return null; }
                if (seq == 0) { buf = new byte[total]; totalLen = total; received = 0; expectedSeq = 0; }
                if (buf == null || seq != expectedSeq || total != totalLen) { Reset(); return null; }
                int payLen = pkt.Length - 6;
                if (received + payLen > totalLen) { Reset(); return null; }
                System.Buffer.BlockCopy(pkt, 6, buf, received, payLen);
                received += payLen;
                expectedSeq++;
                if (received == totalLen)
                {
                    string res = Encoding.UTF8.GetString(buf);
                    Reset();
                    return res;
                }
                return null;
            }

            void Reset() { buf = null; totalLen = -1; received = 0; expectedSeq = 0; }
        }

        static byte[] ReadIBuffer(IBuffer ib)
        {
            if (ib == null || ib.Length == 0) return null;
            byte[] arr = new byte[ib.Length];
            DataReader dr = DataReader.FromBuffer(ib);
            dr.ReadBytes(arr);
            return arr;
        }

        static T AwaitWinRt<T>(IAsyncOperation<T> op, int timeoutMs)
        {
            if (op == null) return default(T);
            using (ManualResetEvent ev = new ManualResetEvent(false))
            {
                op.Completed = (o, st) => { try { ev.Set(); } catch { } };
                if (!ev.WaitOne(timeoutMs)) return default(T);
                return op.GetResults();
            }
        }

        public static void StartWatcher(Action<string, ulong> discoveredCb)
        {
            lock (LockObj)
            {
                onPeerDiscovered = discoveredCb;
                if (watcher != null) return;
                try
                {
                    watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Passive };
                    BluetoothLEManufacturerData mf = new BluetoothLEManufacturerData { CompanyId = ManufacturerId };
                    watcher.AdvertisementFilter.Advertisement.ManufacturerData.Add(mf);
                    watcher.Received += (w, args) =>
                    {
                        try
                        {
                            foreach (BluetoothLEManufacturerData md in args.Advertisement.ManufacturerData)
                            {
                                if (md.CompanyId != ManufacturerId) continue;
                                byte[] raw = ReadIBuffer(md.Data);
                                string tag = DecodeTagHex(raw);
                                if (string.IsNullOrEmpty(tag)) continue;
                                lock (LockObj) { TagToBleAddr[tag] = args.BluetoothAddress; }
                                Action<string, ulong> cb = onPeerDiscovered;
                                if (cb != null) cb(tag, args.BluetoothAddress);
                            }
                        }
                        catch { }
                    };
                    watcher.Start();
                }
                catch { watcher = null; }
            }
        }

        public static void EmitWakeBurst(string tagHex, string deviceId)
        {
            if (string.IsNullOrEmpty(tagHex)) return;
            ThreadPool.QueueUserWorkItem(delegate
            {
                lock (LockObj)
                {
                    try
                    {
                        if (wakePublisher != null) { try { wakePublisher.Stop(); } catch { } wakePublisher = null; }
                        byte[] payload = EncodeMfgPayload(tagHex, deviceId, false, true, false);
                        DataWriter dw = new DataWriter();
                        dw.WriteBytes(payload);
                        BluetoothLEManufacturerData md = new BluetoothLEManufacturerData(ManufacturerId, dw.DetachBuffer());
                        BluetoothLEAdvertisement adv = new BluetoothLEAdvertisement();
                        adv.ManufacturerData.Add(md);
                        wakePublisher = new BluetoothLEAdvertisementPublisher(adv);
                        wakePublisher.Start();
                    }
                    catch { wakePublisher = null; }
                }
                Thread.Sleep(2600);
                lock (LockObj)
                {
                    try { if (wakePublisher != null) wakePublisher.Stop(); } catch { }
                    wakePublisher = null;
                }
            });
        }

        public static ulong FindBleAddress(string acctTag, ulong explicitAddr)
        {
            if (explicitAddr != 0) return explicitAddr;
            if (string.IsNullOrEmpty(acctTag)) return 0;
            lock (LockObj)
            {
                ulong found;
                return TagToBleAddr.TryGetValue(acctTag, out found) ? found : 0;
            }
        }

        public static string SendGattEnvelopeBlocking(ulong bleAddress, string rawEnvJson)
        {
            if (bleAddress == 0 || string.IsNullOrEmpty(rawEnvJson)) return null;
            BluetoothLEDevice dev = null;
            GattDeviceService svc = null;
            GattCharacteristic wrCh = null;
            GattCharacteristic ntCh = null;
            ManualResetEvent done = new ManualResetEvent(false);
            ChunkRx rx = new ChunkRx();
            string respStr = null;
            try
            {
                dev = AwaitWinRt(BluetoothLEDevice.FromBluetoothAddressAsync(bleAddress), 4000);
                if (dev == null) return null;
                GattDeviceServicesResult svcRes = AwaitWinRt(dev.GetGattServicesForUuidAsync(ServiceUuid, BluetoothCacheMode.Uncached), 4000);
                if (svcRes == null || svcRes.Status != GattCommunicationStatus.Success || svcRes.Services.Count == 0) return null;
                svc = svcRes.Services[0];
                GattCharacteristicsResult chRes = AwaitWinRt(svc.GetCharacteristicsAsync(BluetoothCacheMode.Uncached), 3500);
                if (chRes == null || chRes.Status != GattCommunicationStatus.Success) return null;
                foreach (GattCharacteristic c in chRes.Characteristics)
                {
                    if (c.Uuid == CharWriteUuid) wrCh = c;
                    else if (c.Uuid == CharNotifyUuid) ntCh = c;
                }
                if (wrCh == null) return null;
                if (ntCh != null)
                {
                    ntCh.ValueChanged += (sender, args) =>
                    {
                        try
                        {
                            byte[] raw = ReadIBuffer(args.CharacteristicValue);
                            string msg = rx.Feed(raw);
                            if (msg != null) { respStr = msg; done.Set(); }
                        }
                        catch { }
                    };
                    AwaitWinRt(ntCh.WriteClientCharacteristicConfigurationDescriptorAsync(
                        GattClientCharacteristicConfigurationDescriptorValue.Notify), 3000);
                }

                byte[] envBytes = Encoding.UTF8.GetBytes(rawEnvJson);
                List<byte[]> chunks = SplitChunks(envBytes, 180);
                foreach (byte[] pkt in chunks)
                {
                    DataWriter dw = new DataWriter();
                    dw.WriteBytes(pkt);
                    GattCommunicationStatus st = AwaitWinRt(wrCh.WriteValueAsync(dw.DetachBuffer()), 3000);
                    if (st != GattCommunicationStatus.Success) return null;
                }
                if (ntCh != null) done.WaitOne(5000);
                return respStr;
            }
            catch { return null; }
            finally
            {
                try { if (svc != null) svc.Dispose(); } catch { }
                try { if (dev != null) dev.Dispose(); } catch { }
                done.Dispose();
            }
        }

        public static void Stop()
        {
            lock (LockObj)
            {
                try { if (watcher != null) watcher.Stop(); } catch { }
                watcher = null;
                try { if (wakePublisher != null) wakePublisher.Stop(); } catch { }
                wakePublisher = null;
            }
        }
    }
}
