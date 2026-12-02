using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;

namespace PrismPC
{
    public static class AudioDevice
    {
        [StructLayout(LayoutKind.Sequential)]
        public struct PROPERTYKEY
        {
            public Guid fmtid;
            public uint pid;
            public PROPERTYKEY(Guid g, uint id) { fmtid = g; pid = id; }
        }

        [StructLayout(LayoutKind.Explicit, Size = 24)]
        struct PROPVARIANT
        {
            [FieldOffset(0)] public ushort vt;
            [FieldOffset(8)] public IntPtr ptrVal;
            [FieldOffset(8)] public uint uintVal;
        }

        [DllImport("ole32.dll")]
        static extern int PropVariantClear(ref PROPVARIANT pvar);

        [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
        class MMDeviceEnumeratorCom { }

        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IMMDeviceEnumerator
        {
            [PreserveSig] int EnumAudioEndpoints(int dataFlow, int dwStateMask, out IntPtr ppDevices);
            [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, [MarshalAs(UnmanagedType.Interface)] out IMMDevice ppDevice);
            [PreserveSig] int GetDevice([MarshalAs(UnmanagedType.LPWStr)] string pwstrId, [MarshalAs(UnmanagedType.Interface)] out IMMDevice ppDevice);
            [PreserveSig] int RegisterEndpointNotificationCallback([MarshalAs(UnmanagedType.Interface)] IMMNotificationClient pClient);
            [PreserveSig] int UnregisterEndpointNotificationCallback([MarshalAs(UnmanagedType.Interface)] IMMNotificationClient pClient);
        }

        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IMMDevice
        {
            [PreserveSig] int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
            [PreserveSig] int OpenPropertyStore(int stgmAccess, [MarshalAs(UnmanagedType.Interface)] out IPropertyStore ppProperties);
            [PreserveSig] int GetId([MarshalAs(UnmanagedType.LPWStr)] out string ppstrId);
            [PreserveSig] int GetState(out int pdwState);
        }

        [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IPropertyStore
        {
            [PreserveSig] int GetCount(out uint cProps);
            [PreserveSig] int GetAt(uint iProp, out PROPERTYKEY pkey);
            [PreserveSig] int GetValue(ref PROPERTYKEY key, out PROPVARIANT pv);
            [PreserveSig] int SetValue(ref PROPERTYKEY key, ref PROPVARIANT pv);
            [PreserveSig] int Commit();
        }

        [ComImport, Guid("7991EEC9-7E89-4D85-8390-6C703CEC60C0"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface IMMNotificationClient
        {
            [PreserveSig] int OnDeviceStateChanged([MarshalAs(UnmanagedType.LPWStr)] string pwstrDeviceId, int dwNewState);
            [PreserveSig] int OnDeviceAdded([MarshalAs(UnmanagedType.LPWStr)] string pwstrDeviceId);
            [PreserveSig] int OnDeviceRemoved([MarshalAs(UnmanagedType.LPWStr)] string pwstrDeviceId);
            [PreserveSig] int OnDefaultDeviceChanged(int flow, int role, [MarshalAs(UnmanagedType.LPWStr)] string pwstrDefaultDeviceId);
            [PreserveSig] int OnPropertyValueChanged([MarshalAs(UnmanagedType.LPWStr)] string pwstrDeviceId, PROPERTYKEY key);
        }

        [ClassInterface(ClassInterfaceType.None)]
        sealed class NotificationClient : IMMNotificationClient
        {
            readonly Action onChanged;
            public NotificationClient(Action onChanged) { this.onChanged = onChanged; }
            public int OnDeviceStateChanged(string pwstrDeviceId, int dwNewState) { if (onChanged != null) onChanged(); return 0; }
            public int OnDeviceAdded(string pwstrDeviceId) { return 0; }
            public int OnDeviceRemoved(string pwstrDeviceId) { return 0; }
            public int OnDefaultDeviceChanged(int flow, int role, string pwstrDefaultDeviceId) { if (flow == 0 && onChanged != null) onChanged(); return 0; }
            public int OnPropertyValueChanged(string pwstrDeviceId, PROPERTYKEY key) { if (onChanged != null) onChanged(); return 0; }
        }

        static PROPERTYKEY PKEY_Device_FriendlyName = new PROPERTYKEY(new Guid("A45C254E-DF1C-4EFD-8020-67D146A850E0"), 14);
        static PROPERTYKEY PKEY_AudioEndpoint_FormFactor = new PROPERTYKEY(new Guid("1DA5D803-D492-4EDD-8C23-E0C0FFEE7F0E"), 0);
        static PROPERTYKEY PKEY_Device_DeviceDesc = new PROPERTYKEY(new Guid("A45C254E-DF1C-4EFD-8020-67D146A850E0"), 2);

        static readonly object MonitorLock = new object();
        static IMMDeviceEnumerator monitorEnum;
        static NotificationClient monitorClient;

        public static void StartMonitor(Action<Dictionary<string, object>> onChanged)
        {
            lock (MonitorLock)
            {
                if (monitorEnum != null) return;
                try
                {
                    monitorEnum = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
                    monitorClient = new NotificationClient(delegate
                    {
                        try { if (onChanged != null) onChanged(GetCurrent()); } catch { }
                    });
                    monitorEnum.RegisterEndpointNotificationCallback(monitorClient);
                }
                catch
                {
                    monitorEnum = null;
                    monitorClient = null;
                }
            }
        }

        public static void StopMonitor()
        {
            lock (MonitorLock)
            {
                try
                {
                    if (monitorEnum != null && monitorClient != null)
                        monitorEnum.UnregisterEndpointNotificationCallback(monitorClient);
                }
                catch { }
                try
                {
                    if (monitorEnum != null) Marshal.ReleaseComObject(monitorEnum);
                }
                catch { }
                monitorEnum = null;
                monitorClient = null;
            }
        }

        public static Dictionary<string, object> GetCurrent()
        {
            IMMDeviceEnumerator enumerator = null;
            IMMDevice dev = null;
            IPropertyStore props = null;
            try
            {
                enumerator = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
                // eRender = 0, eMultimedia = 1
                int hr = enumerator.GetDefaultAudioEndpoint(0, 1, out dev);
                if (hr != 0 || dev == null)
                    hr = enumerator.GetDefaultAudioEndpoint(0, 0, out dev); // fallback eConsole = 0
                if (hr != 0 || dev == null)
                    return FallbackDevice();

                if (dev.OpenPropertyStore(0, out props) != 0 || props == null)
                    return FallbackDevice();

                string rawName = ReadStringProp(props, ref PKEY_Device_FriendlyName);
                if (string.IsNullOrEmpty(rawName)) rawName = ReadStringProp(props, ref PKEY_Device_DeviceDesc);
                uint formFactor = ReadUIntProp(props, ref PKEY_AudioEndpoint_FormFactor, 1);

                string kind = MapFormFactor(formFactor, rawName);
                string cleanName = CleanFriendlyName(rawName, kind);
                return new Dictionary<string, object>
                {
                    { "name", string.IsNullOrEmpty(cleanName) ? "이 PC" : cleanName },
                    { "rawName", rawName ?? "" },
                    { "kind", kind }
                };
            }
            catch
            {
                return FallbackDevice();
            }
            finally
            {
                try { if (props != null) Marshal.ReleaseComObject(props); } catch { }
                try { if (dev != null) Marshal.ReleaseComObject(dev); } catch { }
                try { if (enumerator != null) Marshal.ReleaseComObject(enumerator); } catch { }
            }
        }

        static Dictionary<string, object> FallbackDevice()
        {
            return new Dictionary<string, object>
            {
                { "name", "이 PC" },
                { "rawName", "" },
                { "kind", "speaker" }
            };
        }

        static string ReadStringProp(IPropertyStore props, ref PROPERTYKEY key)
        {
            PROPVARIANT pv = new PROPVARIANT();
            try
            {
                if (props.GetValue(ref key, out pv) == 0 && pv.vt == 31 && pv.ptrVal != IntPtr.Zero)
                    return (Marshal.PtrToStringUni(pv.ptrVal) ?? "").Trim();
            }
            catch { }
            finally { try { PropVariantClear(ref pv); } catch { } }
            return "";
        }

        static uint ReadUIntProp(IPropertyStore props, ref PROPERTYKEY key, uint fallback)
        {
            PROPVARIANT pv = new PROPVARIANT();
            try
            {
                if (props.GetValue(ref key, out pv) == 0 && (pv.vt == 19 || pv.vt == 23 || pv.vt == 2 || pv.vt == 3))
                    return pv.uintVal;
            }
            catch { }
            finally { try { PropVariantClear(ref pv); } catch { } }
            return fallback;
        }

        // EndpointFormFactor: 0=RemoteNetwork, 1=Speakers, 2=LineLevel, 3=Headphones,
        // 4=Microphone, 5=Headset, 6=Handset, 7=UnknownDigitalPassthrough, 8=SPDIF, 9=DigitalAudioDisplayDevice(HDMI)
        static string MapFormFactor(uint ff, string raw)
        {
            string low = (raw ?? "").ToLowerInvariant();
            if (low.Contains("dac") || low.Contains("fiio") || low.Contains("moondrop") || low.Contains("dragonfly")
                || low.Contains("topping") || low.Contains("zen dac") || low.Contains("ifi ") || low.Contains("k11") || low.Contains("k7"))
                return "dac";
            if (low.Contains("pebble") || low.Contains("edifier"))
                return "speaker";
            if (ff == 3) return "headphones";
            if (ff == 5) return "headset";
            if (ff == 9 || low.Contains("display audio") || low.Contains("displayport") || low.Contains("hdmi")) return "hdmi";
            if (ff == 8 || ff == 7) return "dac";
            if (ff == 1 || ff == 2)
            {
                if (low.Contains("headphone") || low.Contains("헤드폰") || low.Contains("earphone") || low.Contains("이어폰") || low.Contains("buds") || low.Contains("airpods"))
                    return "headphones";
                if (low.Contains("headset") || low.Contains("헤드셋"))
                    return "headset";
                return "speaker";
            }
            return "device";
        }

        static string CleanFriendlyName(string raw, string kind)
        {
            if (string.IsNullOrEmpty(raw)) return "이 PC";
            string s = raw.Trim();
            // e.g. "헤드폰 (AirPods Pro Stereo)" or "Headphones (Sony WH-1000XM5)" -> "AirPods Pro"
            Match m = Regex.Match(s, @"^(?<prefix>스피커|헤드폰|헤드셋|이어폰|Speakers|Headphones|Headset|Digital Audio|디지털 오디오)\s*\((?<inner>.+)\)$", RegexOptions.IgnoreCase);
            if (m.Success)
            {
                string prefix = m.Groups["prefix"].Value.Trim();
                string inner = m.Groups["inner"].Value.Trim();
                inner = Regex.Replace(inner, @"\s+(Stereo|Hands-Free AG Audio|Hands-Free|AG Audio)$", "", RegexOptions.IgnoreCase).Trim();
                inner = Regex.Replace(inner, @"\((R|TM|C)\)", "", RegexOptions.IgnoreCase).Trim();
                string il = inner.ToLowerInvariant();
                bool isGenericDriver = il.Contains("realtek") || il.Contains("high definition audio") || il.Contains("nvidia") || il.Contains("intel") || il.Contains("amd") || il.Contains("steam");
                if (!isGenericDriver && inner.Length >= 2)
                    return inner;
                return prefix + " (" + inner + ")";
            }
            s = Regex.Replace(s, @"\((R|TM|C)\)", "", RegexOptions.IgnoreCase).Trim();
            return s;
        }
    }
}
