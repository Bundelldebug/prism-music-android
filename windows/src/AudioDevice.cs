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

                return DescribeDevice(props);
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

        static Dictionary<string, object> DescribeDevice(IPropertyStore props)
        {
            string rawName = ReadStringProp(props, ref PKEY_Device_FriendlyName);
            if (string.IsNullOrEmpty(rawName)) rawName = ReadStringProp(props, ref PKEY_Device_DeviceDesc);
            uint formFactor = ReadUIntProp(props, ref PKEY_AudioEndpoint_FormFactor, 1);

            string kind = MapFormFactor(formFactor, rawName);
            string cleanName = CleanFriendlyName(rawName, kind);
            return new Dictionary<string, object>
            {
                { "name", string.IsNullOrEmpty(cleanName) ? Texts.T("이 PC") : cleanName },
                { "rawName", rawName ?? "" },
                { "kind", kind }
            };
        }

        static Dictionary<string, object> FallbackDevice()
        {
            return new Dictionary<string, object>
            {
                { "name", Texts.T("이 PC") },
                { "rawName", "" },
                { "kind", "speaker" }
            };
        }

        static string ReadStringProp(IPropertyStore props, ref PROPERTYKEY key)
        {
            PROPVARIANT value = new PROPVARIANT();
            try
            {
                if (props.GetValue(ref key, out value) == 0 && value.vt == 31 && value.ptrVal != IntPtr.Zero)
                    return (Marshal.PtrToStringUni(value.ptrVal) ?? "").Trim();
            }
            catch { }
            finally { try { PropVariantClear(ref value); } catch { } }
            return "";
        }

        static uint ReadUIntProp(IPropertyStore props, ref PROPERTYKEY key, uint fallback)
        {
            PROPVARIANT value = new PROPVARIANT();
            try
            {
                if (props.GetValue(ref key, out value) == 0 && (value.vt == 19 || value.vt == 23 || value.vt == 2 || value.vt == 3))
                    return value.uintVal;
            }
            catch { }
            finally { try { PropVariantClear(ref value); } catch { } }
            return fallback;
        }

        // EndpointFormFactor: 0=RemoteNetwork, 1=Speakers, 2=LineLevel, 3=Headphones,
        // 4=Microphone, 5=Headset, 6=Handset, 7=UnknownDigitalPassthrough, 8=SPDIF, 9=DigitalAudioDisplayDevice(HDMI)
        static string MapFormFactor(uint formFactor, string raw)
        {
            string lowerName = (raw ?? "").ToLowerInvariant();
            if (lowerName.Contains("dac") || lowerName.Contains("fiio") || lowerName.Contains("moondrop") || lowerName.Contains("dragonfly")
                || lowerName.Contains("topping") || lowerName.Contains("zen dac") || lowerName.Contains("ifi ") || lowerName.Contains("k11") || lowerName.Contains("k7"))
                return "dac";
            if (lowerName.Contains("pebble") || lowerName.Contains("edifier"))
                return "speaker";
            if (formFactor == 3) return "headphones";
            if (formFactor == 5) return "headset";
            if (formFactor == 9 || lowerName.Contains("display audio") || lowerName.Contains("displayport") || lowerName.Contains("hdmi")) return "hdmi";
            if (formFactor == 8 || formFactor == 7) return "dac";
            if (formFactor == 1 || formFactor == 2)
            {
                if (lowerName.Contains("headphone") || lowerName.Contains("헤드폰") || lowerName.Contains("earphone") || lowerName.Contains("이어폰") || lowerName.Contains("buds") || lowerName.Contains("airpods"))
                    return "headphones";
                if (lowerName.Contains("headset") || lowerName.Contains("헤드셋"))
                    return "headset";
                return "speaker";
            }
            return "device";
        }

        static string CleanFriendlyName(string raw, string kind)
        {
            if (string.IsNullOrEmpty(raw)) return Texts.T("이 PC");
            string name = raw.Trim();
            // e.g. "헤드폰 (AirPods Pro Stereo)" or "Headphones (Sony WH-1000XM5)" -> "AirPods Pro"
            Match match = Regex.Match(name, @"^(?<prefix>스피커|헤드폰|헤드셋|이어폰|Speakers|Headphones|Headset|Digital Audio|디지털 오디오)\s*\((?<inner>.+)\)$", RegexOptions.IgnoreCase);
            if (match.Success)
            {
                string prefix = match.Groups["prefix"].Value.Trim();
                string inner = match.Groups["inner"].Value.Trim();
                inner = Regex.Replace(inner, @"\s+(Stereo|Hands-Free AG Audio|Hands-Free|AG Audio)$", "", RegexOptions.IgnoreCase).Trim();
                inner = Regex.Replace(inner, @"\((R|TM|C)\)", "", RegexOptions.IgnoreCase).Trim();
                string lowerInner = inner.ToLowerInvariant();
                bool isGenericDriver = lowerInner.Contains("realtek") || lowerInner.Contains("high definition audio") || lowerInner.Contains("nvidia") || lowerInner.Contains("intel") || lowerInner.Contains("amd") || lowerInner.Contains("steam");
                if (!isGenericDriver && inner.Length >= 2)
                    return inner;
                return prefix + " (" + inner + ")";
            }
            name = Regex.Replace(name, @"\((R|TM|C)\)", "", RegexOptions.IgnoreCase).Trim();
            return name;
        }
    }
}
