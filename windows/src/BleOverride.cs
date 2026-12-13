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
        public const byte ProtoVer = 0x02;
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
                byte[] deviceHash = sha.ComputeHash(Encoding.UTF8.GetBytes(deviceId ?? ""));
                System.Buffer.BlockCopy(deviceHash, 0, outBuf, 8, 4);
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
                int start = seq * chunkMax;
                int len = Math.Min(chunkMax, total - start);
                byte[] packet = new byte[6 + len];
                packet[0] = 0x50;
                packet[1] = 0x52;
                packet[2] = (byte)(seq & 0xff);
                packet[3] = (byte)((seq >> 8) & 0xff);
                packet[4] = (byte)(total & 0xff);
                packet[5] = (byte)((total >> 8) & 0xff);
                if (len > 0) System.Buffer.BlockCopy(data, start, packet, 6, len);
                outList.Add(packet);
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

        static byte[] ReadIBuffer(IBuffer buffer)
        {
            if (buffer == null || buffer.Length == 0) return null;
            byte[] bytes = new byte[buffer.Length];
            DataReader reader = DataReader.FromBuffer(buffer);
            reader.ReadBytes(bytes);
            return bytes;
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
                    BluetoothLEManufacturerData filter = new BluetoothLEManufacturerData { CompanyId = ManufacturerId };
                    watcher.AdvertisementFilter.Advertisement.ManufacturerData.Add(filter);
                    watcher.Received += (w, args) =>
                    {
                        try
                        {
                            foreach (BluetoothLEManufacturerData data in args.Advertisement.ManufacturerData)
                            {
                                if (data.CompanyId != ManufacturerId) continue;
                                byte[] raw = ReadIBuffer(data.Data);
                                string tag = DecodeTagHex(raw);
                                if (string.IsNullOrEmpty(tag)) continue;
                                lock (LockObj) { TagToBleAddr[tag] = args.BluetoothAddress; }
                                Action<string, ulong> discovered = onPeerDiscovered;
                                if (discovered != null) discovered(tag, args.BluetoothAddress);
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
                        DataWriter writer = new DataWriter();
                        writer.WriteBytes(payload);
                        BluetoothLEManufacturerData data = new BluetoothLEManufacturerData(ManufacturerId, writer.DetachBuffer());
                        BluetoothLEAdvertisement advertisement = new BluetoothLEAdvertisement();
                        advertisement.ManufacturerData.Add(data);
                        wakePublisher = new BluetoothLEAdvertisementPublisher(advertisement);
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

        /// <summary>Collects the chunks of an answer until it is complete.</summary>
        sealed class GattReply
        {
            public readonly ManualResetEvent Done = new ManualResetEvent(false);
            public string Text;
            readonly ChunkRx chunks = new ChunkRx();

            public void OnValue(GattCharacteristic sender, GattValueChangedEventArgs args)
            {
                try
                {
                    string message = chunks.Feed(ReadIBuffer(args.CharacteristicValue));
                    if (message != null) { Text = message; Done.Set(); }
                }
                catch { }
            }
        }

        public static string SendGattEnvelopeBlocking(ulong bleAddress, string rawEnvJson)
        {
            if (bleAddress == 0 || string.IsNullOrEmpty(rawEnvJson)) return null;
            BluetoothLEDevice device = null;
            GattDeviceService service = null;
            GattReply reply = new GattReply();
            try
            {
                device = AwaitWinRt(BluetoothLEDevice.FromBluetoothAddressAsync(bleAddress), 4000);
                if (device == null) return null;
                GattDeviceServicesResult found = AwaitWinRt(device.GetGattServicesForUuidAsync(ServiceUuid, BluetoothCacheMode.Uncached), 4000);
                if (found == null || found.Status != GattCommunicationStatus.Success || found.Services.Count == 0) return null;
                service = found.Services[0];
                GattCharacteristic writeTo, notifyFrom;
                if (!FindCharacteristics(service, out writeTo, out notifyFrom)) return null;
                if (notifyFrom != null)
                {
                    notifyFrom.ValueChanged += reply.OnValue;
                    AwaitWinRt(notifyFrom.WriteClientCharacteristicConfigurationDescriptorAsync(
                        GattClientCharacteristicConfigurationDescriptorValue.Notify), 3000);
                }
                if (!WriteInChunks(writeTo, rawEnvJson)) return null;
                if (notifyFrom != null) reply.Done.WaitOne(5000);
                return reply.Text;
            }
            catch { return null; }
            finally
            {
                try { if (service != null) service.Dispose(); } catch { }
                try { if (device != null) device.Dispose(); } catch { }
                reply.Done.Dispose();
            }
        }

        static bool FindCharacteristics(GattDeviceService service, out GattCharacteristic writeTo, out GattCharacteristic notifyFrom)
        {
            writeTo = notifyFrom = null;
            GattCharacteristicsResult found = AwaitWinRt(service.GetCharacteristicsAsync(BluetoothCacheMode.Uncached), 3500);
            if (found == null || found.Status != GattCommunicationStatus.Success) return false;
            foreach (GattCharacteristic characteristic in found.Characteristics)
            {
                if (characteristic.Uuid == CharWriteUuid) writeTo = characteristic;
                else if (characteristic.Uuid == CharNotifyUuid) notifyFrom = characteristic;
            }
            return writeTo != null;
        }

        static bool WriteInChunks(GattCharacteristic writeTo, string text)
        {
            foreach (byte[] packet in SplitChunks(Encoding.UTF8.GetBytes(text), 180))
            {
                DataWriter writer = new DataWriter();
                writer.WriteBytes(packet);
                if (AwaitWinRt(writeTo.WriteValueAsync(writer.DetachBuffer()), 3000) != GattCommunicationStatus.Success) return false;
            }
            return true;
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
