using System;
using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using System.Threading;
using Windows.Media;
using Windows.Storage.Streams;

namespace PrismPC
{
    // Native Windows System Media Transport Controls (SMTC) owned by Prism.exe HWND.
    // Replaces WebView2's flaky multi-webview Chromium media session (which leaks URLs or drops SMTC).
    internal static class Smtc
    {
        [ComImport, Guid("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a"), InterfaceType(ComInterfaceType.InterfaceIsIInspectable)]
        interface ISystemMediaTransportControlsInterop
        {
            SystemMediaTransportControls GetForWindow(IntPtr appWindow, [In] ref Guid riid);
        }

        [DllImport("combase.dll")] static extern int RoGetActivationFactory(IntPtr activatableClassId, [In] ref Guid iid, out IntPtr factory);
        [DllImport("combase.dll", CharSet = CharSet.Unicode)] static extern int WindowsCreateString(string sourceString, int length, out IntPtr hstring);
        [DllImport("combase.dll")] static extern int WindowsDeleteString(IntPtr hstring);

        static readonly object SyncLock = new object();
        static SystemMediaTransportControls ctrl;
        static Action<string, double> onCommand;
        static string lastCoverKey = "";
        static InMemoryRandomAccessStream coverStream;
        static string remoteUrl;
        static byte[] remoteBytes;
        static byte[] defaultCover;

        [StructLayout(LayoutKind.Sequential)]
        struct PROPERTYKEY
        {
            public Guid fmtid;
            public uint pid;
            public PROPERTYKEY(string g, uint p) { fmtid = new Guid(g); pid = p; }
        }

        [StructLayout(LayoutKind.Explicit, Size = 24)]
        struct PROPVARIANT
        {
            [FieldOffset(0)] public ushort vt;
            [FieldOffset(8)] public IntPtr ptr;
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

        [DllImport("shell32.dll")]
        static extern int SHGetPropertyStoreForWindow(IntPtr hwnd, ref Guid riid, out IPropertyStore ppv);

        [ComImport, Guid("00021401-0000-0000-C000-000000000046")]
        class ShellLinkCoClass { }

        public static void RegisterAppIdentity(string appId, string displayName)
        {
            try
            {
                string icon = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app", "assets", "icon.png");
                if (!File.Exists(icon)) icon = System.Windows.Forms.Application.ExecutablePath;
                using (Microsoft.Win32.RegistryKey key = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(@"Software\Classes\AppUserModelId\" + appId))
                {
                    if (key == null) return;
                    if (!displayName.Equals(key.GetValue("DisplayName") as string)) key.SetValue("DisplayName", displayName);
                    if (!icon.Equals(key.GetValue("IconUri") as string, StringComparison.OrdinalIgnoreCase)) key.SetValue("IconUri", icon);
                    if (!"0".Equals(key.GetValue("IconBackgroundColor") as string)) key.SetValue("IconBackgroundColor", "0");
                }
                StampShortcutAumid(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), displayName + ".lnk"), appId);
            }
            catch (Exception ex) { Log("RegisterAppIdentity: " + ex); }
        }

        static void StampShortcutAumid(string lnkPath, string appId)
        {
            if (string.IsNullOrEmpty(lnkPath) || !File.Exists(lnkPath)) return;
            object shellLink = null;
            try
            {
                shellLink = new ShellLinkCoClass();
                System.Runtime.InteropServices.ComTypes.IPersistFile persistFile = (System.Runtime.InteropServices.ComTypes.IPersistFile)shellLink;
                persistFile.Load(lnkPath, 2 /* STGM_READWRITE */);
                IPropertyStore properties = (IPropertyStore)shellLink;
                PROPERTYKEY key = new PROPERTYKEY("{9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}", 5);
                PROPVARIANT cur;
                if (properties.GetValue(ref key, out cur) == 0 && cur.vt == 31 && cur.ptr != IntPtr.Zero)
                {
                    string existing = Marshal.PtrToStringUni(cur.ptr);
                    Marshal.FreeCoTaskMem(cur.ptr);
                    if (string.Equals(existing, appId, StringComparison.OrdinalIgnoreCase)) return;
                }
                SetPropStr(properties, key, appId);
                properties.Commit();
                persistFile.Save(lnkPath, true);
            }
            catch { }
            finally { if (shellLink != null) Marshal.ReleaseComObject(shellLink); }
        }

        public static void SetWindowAppId(IntPtr hwnd, string appId, string exePath, string iconPath, string displayName)
        {
            IPropertyStore properties = null;
            try
            {
                Guid iid = new Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99");
                if (SHGetPropertyStoreForWindow(hwnd, ref iid, out properties) != 0 || properties == null) return;
                string aumid = "{9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}";
                SetPropStr(properties, new PROPERTYKEY(aumid, 5), appId);
                SetPropStr(properties, new PROPERTYKEY(aumid, 2), "\"" + exePath + "\"");
                SetPropStr(properties, new PROPERTYKEY(aumid, 3), iconPath + ",0");
                SetPropStr(properties, new PROPERTYKEY(aumid, 4), displayName);
                properties.Commit();
            }
            catch (Exception ex) { Log("SetWindowAppId: " + ex); }
            finally { if (properties != null) Marshal.ReleaseComObject(properties); }
        }

        static void SetPropStr(IPropertyStore properties, PROPERTYKEY key, string value)
        {
            PROPVARIANT variant = new PROPVARIANT();
            variant.vt = 31; // VT_LPWSTR
            variant.ptr = Marshal.StringToCoTaskMemUni(value);
            try { properties.SetValue(ref key, ref variant); }
            finally { Marshal.FreeCoTaskMem(variant.ptr); }
        }

        static void Log(string message)
        {
            try
            {
                bool debug = "1".Equals(Environment.GetEnvironmentVariable("PRISM_DEBUG_SMTC"));
                if (!debug && (message == null || (!message.Contains("fail") && !message.Contains("Exception")))) return;
                if (string.IsNullOrEmpty(Program.DataDir)) return;
                string path = Path.Combine(Program.DataDir, "smtc.log");
                Directory.CreateDirectory(Program.DataDir);
                if (File.Exists(path))
                {
                    FileInfo info = new FileInfo(path);
                    if ((info.Attributes & FileAttributes.ReparsePoint) != 0) return;
                    if (info.Length > 262144) File.WriteAllText(path, "", System.Text.Encoding.UTF8);
                }
                File.AppendAllText(path, DateTime.Now.ToString("HH:mm:ss.fff") + " " + message + "\r\n");
            }
            catch { }
        }

        static T WaitOp<T>(Windows.Foundation.IAsyncOperation<T> op)
        {
            if (op.Status == Windows.Foundation.AsyncStatus.Completed) return op.GetResults();
            ManualResetEvent ev = new ManualResetEvent(false);
            op.Completed = delegate { ev.Set(); };
            ev.WaitOne(5000);
            return op.GetResults();
        }

        public static bool Init(IntPtr hwnd, Action<string, double> commandCallback)
        {
            try
            {
                onCommand = commandCallback;
                if (!CreateControls(hwnd)) return false;
                ctrl.IsEnabled = true;
                ctrl.IsPlayEnabled = true;
                ctrl.IsPauseEnabled = true;
                ctrl.IsStopEnabled = false;
                ctrl.IsNextEnabled = true;
                ctrl.IsPreviousEnabled = true;
                ctrl.PlaybackStatus = MediaPlaybackStatus.Closed;
                ctrl.ButtonPressed += OnButtonPressed;
                ctrl.PlaybackPositionChangeRequested += delegate(SystemMediaTransportControls s, PlaybackPositionChangeRequestedEventArgs e)
                {
                    if (onCommand != null) onCommand("seek", e.RequestedPlaybackPosition.TotalSeconds);
                };
                Log("Init OK hwnd=" + hwnd);
                return true;
            }
            catch (Exception ex)
            {
                Log("Init failed: " + ex);
                ctrl = null;
                return false;
            }
        }

        /// <summary>Gets the media controls of this window from Windows; false when Windows has none to give.</summary>
        static bool CreateControls(IntPtr hwnd)
        {
            const string ControlsClass = "Windows.Media.SystemMediaTransportControls";
            Guid interopIid = new Guid("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a");
            Guid smtcIid = new Guid("99FA3FF4-1742-42A6-902E-087D41F965EC");
            IntPtr className;
            WindowsCreateString(ControlsClass, ControlsClass.Length, out className);
            IntPtr factory;
            int hr = RoGetActivationFactory(className, ref interopIid, out factory);
            WindowsDeleteString(className);
            if (hr != 0) { Log("RoGetActivationFactory hr=" + hr); return false; }
            ISystemMediaTransportControlsInterop interop = (ISystemMediaTransportControlsInterop)Marshal.GetObjectForIUnknown(factory);
            ctrl = interop.GetForWindow(hwnd, ref smtcIid);
            return true;
        }

        static void OnButtonPressed(SystemMediaTransportControls sender, SystemMediaTransportControlsButtonPressedEventArgs e)
        {
            string cmd = null;
            switch (e.Button)
            {
                case SystemMediaTransportControlsButton.Play: cmd = "play"; break;
                case SystemMediaTransportControlsButton.Pause: cmd = "pause"; break;
                case SystemMediaTransportControlsButton.Stop: cmd = "pause"; break;
                case SystemMediaTransportControlsButton.Next: cmd = "next"; break;
                case SystemMediaTransportControlsButton.Previous: cmd = "prev"; break;
            }
            if (cmd != null && onCommand != null) onCommand(cmd, 0);
        }

        static bool IsAllowedArtHost(string host)
        {
            if (string.IsNullOrEmpty(host)) return false;
            string lowerHost = host.ToLowerInvariant();
            return lowerHost == "scdn.co" || lowerHost.EndsWith(".scdn.co")
                || lowerHost == "spotifycdn.com" || lowerHost.EndsWith(".spotifycdn.com")
                || lowerHost.EndsWith(".ytimg.com")
                || lowerHost.EndsWith(".googleusercontent.com")
                || lowerHost.EndsWith(".ggpht.com");
        }

        const int MaxArtBytes = 8 * 1024 * 1024;

        static byte[] DownloadBoundedArt(string url)
        {
            Uri address;
            if (!Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != Uri.UriSchemeHttps || !IsAllowedArtHost(address.Host))
                return null;
            ServicePointManager.SecurityProtocol |= (SecurityProtocolType)3072;
            for (int hop = 0; hop <= 2; hop++)
            {
                HttpWebRequest request = (HttpWebRequest)WebRequest.Create(address);
                request.Method = "GET";
                request.AllowAutoRedirect = false;
                request.Timeout = 8000;
                request.ReadWriteTimeout = 8000;
                using (HttpWebResponse response = (HttpWebResponse)request.GetResponse())
                {
                    int code = (int)response.StatusCode;
                    bool redirect = code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
                    if (!redirect || hop >= 2) return code == 200 ? ReadArt(response) : null;
                    address = RedirectedArtAddress(address, response);
                    if (address == null) return null;
                }
            }
            return null;
        }

        static Uri RedirectedArtAddress(Uri from, HttpWebResponse response)
        {
            string location = response.Headers["Location"];
            Uri next;
            if (!string.IsNullOrEmpty(location) && Uri.TryCreate(from, location, out next)
                && next.Scheme == Uri.UriSchemeHttps && IsAllowedArtHost(next.Host)) return next;
            return null;
        }

        static byte[] ReadArt(HttpWebResponse response)
        {
            if (response.ContentLength > MaxArtBytes) return null;
            using (Stream body = response.GetResponseStream())
            using (MemoryStream bytes = new MemoryStream())
            {
                if (body == null) return null;
                byte[] buffer = new byte[16384];
                int count, total = 0;
                while ((count = body.Read(buffer, 0, buffer.Length)) > 0)
                {
                    total += count;
                    if (total > MaxArtBytes) return null;
                    bytes.Write(buffer, 0, count);
                }
                return bytes.ToArray();
            }
        }

        static byte[] ResolveArtBytes(string artUrl, out string key)
        {
            key = "default";
            if (string.IsNullOrEmpty(artUrl)) return null;
            try
            {
                Uri uri;
                if (!Uri.TryCreate(artUrl, UriKind.Absolute, out uri)) return null;
                string host = (uri.Host ?? "").ToLowerInvariant();
                if (host == "art.prism.local" || host == "covers.prism.local") return ReadCoverFile(uri, host, ref key);
                if (uri.Scheme == Uri.UriSchemeHttps && IsAllowedArtHost(host)) return ReadRemoteCover(artUrl, host, ref key);
            }
            catch { }
            return null;
        }

        static byte[] ReadCoverFile(Uri uri, string host, ref string key)
        {
            string fileName = Path.GetFileName(Uri.UnescapeDataString(uri.AbsolutePath));
            string dir = host == "art.prism.local" ? Library.ArtDir : Library.CustomCoverDir;
            string full = Path.Combine(dir, fileName);
            if (!File.Exists(full)) return null;
            key = "file:" + full;
            return File.ReadAllBytes(full);
        }

        static byte[] ReadRemoteCover(string artUrl, string host, ref string key)
        {
            string largeUrl = artUrl;
            if (host.EndsWith(".googleusercontent.com") || host.EndsWith(".ggpht.com"))
            {
                largeUrl = System.Text.RegularExpressions.Regex.Replace(largeUrl, @"=w\d+-h\d+[^&]*", "=w1000-h1000-l90-rj");
                largeUrl = System.Text.RegularExpressions.Regex.Replace(largeUrl, @"=s\d+[^&]*", "=s1000-l90-rj");
            }
            key = "url:" + largeUrl;
            if (largeUrl == remoteUrl && remoteBytes != null) return remoteBytes;
            byte[] bytes = DownloadBoundedArt(largeUrl);
            if (bytes == null) return null;
            remoteUrl = largeUrl;
            remoteBytes = bytes;
            return bytes;
        }

        // Builds the WinRT stream on a background MTA thread so WaitOp NEVER blocks the STA UI thread!
        public static InMemoryRandomAccessStream PrepareArtStream(string artUrl, out string key)
        {
            key = "default";
            try
            {
                byte[] bytes = ResolveArtBytes(artUrl, out key);
                if (bytes == null || bytes.Length == 0) { key = "default"; bytes = DefaultCoverPng(); }
                if (key == lastCoverKey && coverStream != null) return coverStream;
                InMemoryRandomAccessStream stream = new InMemoryRandomAccessStream();
                using (DataWriter writer = new DataWriter(stream.GetOutputStreamAt(0)))
                {
                    writer.WriteBytes(bytes);
                    WaitOp(writer.StoreAsync());
                    WaitOp(writer.FlushAsync());
                    writer.DetachStream();
                }
                stream.Seek(0);
                return stream;
            }
            catch (Exception ex) { Log("PrepareArtStream: " + ex); return null; }
        }

        public static void ApplyUpdateStream(string title, string artist, string album, InMemoryRandomAccessStream ras, string artKey, bool hasTrack, bool playing)
        {
            if (ctrl == null) return;
            lock (SyncLock)
            {
                try
                {
                    if (!hasTrack)
                    {
                        Clear();
                        return;
                    }
                    ctrl.IsEnabled = true;
                    ctrl.IsPlayEnabled = true;
                    ctrl.IsPauseEnabled = true;
                    ctrl.IsNextEnabled = true;
                    ctrl.IsPreviousEnabled = true;
                    SystemMediaTransportControlsDisplayUpdater updater = ctrl.DisplayUpdater;
                    updater.Type = MediaPlaybackType.Music;
                    updater.AppMediaId = "OneUIBook.Prism";
                    updater.MusicProperties.Title = string.IsNullOrEmpty(title) ? "프리즘" : title;
                    updater.MusicProperties.Artist = artist ?? "";
                    updater.MusicProperties.AlbumTitle = album ?? "";
                    if (ras != null)
                    {
                        coverStream = ras;
                        lastCoverKey = artKey;
                        updater.Thumbnail = RandomAccessStreamReference.CreateFromStream(coverStream);
                    }
                    updater.Update();
                    ctrl.PlaybackStatus = playing ? MediaPlaybackStatus.Playing : MediaPlaybackStatus.Paused;
                    Log("ApplyUpdate OK title=" + updater.MusicProperties.Title + " playing=" + playing + " hasArt=" + (ras != null));
                }
                catch (Exception ex) { Log("ApplyUpdateStream failed: " + ex); }
            }
        }

        public static void Clear()
        {
            if (ctrl == null) return;
            lock (SyncLock)
            {
                try
                {
                    ctrl.PlaybackStatus = MediaPlaybackStatus.Closed;
                    ctrl.DisplayUpdater.ClearAll();
                    ctrl.DisplayUpdater.Update();
                    ctrl.IsPlayEnabled = false;
                    ctrl.IsPauseEnabled = false;
                    ctrl.IsNextEnabled = false;
                    ctrl.IsPreviousEnabled = false;
                    ctrl.IsEnabled = false;
                    lastCoverKey = "";
                    if (coverStream != null) { try { coverStream.Dispose(); } catch { } coverStream = null; }
                }
                catch (Exception ex) { Log("Clear failed: " + ex); }
            }
        }

        public static void SetPlaying(bool playing)
        {
            if (ctrl == null) return;
            try
            {
                if (ctrl.PlaybackStatus != MediaPlaybackStatus.Closed)
                    ctrl.PlaybackStatus = playing ? MediaPlaybackStatus.Playing : MediaPlaybackStatus.Paused;
            }
            catch { }
        }

        public static void SetTimeline(double posSec, double durSec)
        {
            if (ctrl == null || durSec <= 0) return;
            try
            {
                SystemMediaTransportControlsTimelineProperties timeline = new SystemMediaTransportControlsTimelineProperties();
                timeline.StartTime = TimeSpan.Zero;
                timeline.MinSeekTime = TimeSpan.Zero;
                timeline.EndTime = TimeSpan.FromSeconds(durSec);
                timeline.MaxSeekTime = TimeSpan.FromSeconds(durSec);
                timeline.Position = TimeSpan.FromSeconds(Math.Max(0, Math.Min(posSec, durSec)));
                ctrl.UpdateTimelineProperties(timeline);
            }
            catch { }
        }

        static byte[] DefaultCoverPng()
        {
            if (defaultCover != null) return defaultCover;
            try
            {
                string iconPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app", "assets", "icon.png");
                if (File.Exists(iconPath))
                {
                    defaultCover = File.ReadAllBytes(iconPath);
                    return defaultCover;
                }
            }
            catch { }
            using (System.Drawing.Bitmap bitmap = new System.Drawing.Bitmap(256, 256))
            using (System.Drawing.Graphics graphics = System.Drawing.Graphics.FromImage(bitmap))
            using (MemoryStream ms = new MemoryStream())
            {
                graphics.Clear(System.Drawing.Color.FromArgb(0xE9, 0x2D, 0x44));
                bitmap.Save(ms, System.Drawing.Imaging.ImageFormat.Png);
                defaultCover = ms.ToArray();
            }
            return defaultCover;
        }
    }
}
