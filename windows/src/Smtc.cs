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
                using (Microsoft.Win32.RegistryKey k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(@"Software\Classes\AppUserModelId\" + appId))
                {
                    if (k == null) return;
                    if (!displayName.Equals(k.GetValue("DisplayName") as string)) k.SetValue("DisplayName", displayName);
                    if (!icon.Equals(k.GetValue("IconUri") as string, StringComparison.OrdinalIgnoreCase)) k.SetValue("IconUri", icon);
                    if (!"0".Equals(k.GetValue("IconBackgroundColor") as string)) k.SetValue("IconBackgroundColor", "0");
                }
                StampShortcutAumid(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), displayName + ".lnk"), appId);
            }
            catch (Exception ex) { Log("RegisterAppIdentity: " + ex); }
        }

        static void StampShortcutAumid(string lnkPath, string appId)
        {
            if (string.IsNullOrEmpty(lnkPath) || !File.Exists(lnkPath)) return;
            object sl = null;
            try
            {
                sl = new ShellLinkCoClass();
                System.Runtime.InteropServices.ComTypes.IPersistFile pf = (System.Runtime.InteropServices.ComTypes.IPersistFile)sl;
                pf.Load(lnkPath, 2 /* STGM_READWRITE */);
                IPropertyStore ps = (IPropertyStore)sl;
                PROPERTYKEY key = new PROPERTYKEY("{9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}", 5);
                PROPVARIANT cur;
                if (ps.GetValue(ref key, out cur) == 0 && cur.vt == 31 && cur.ptr != IntPtr.Zero)
                {
                    string existing = Marshal.PtrToStringUni(cur.ptr);
                    Marshal.FreeCoTaskMem(cur.ptr);
                    if (string.Equals(existing, appId, StringComparison.OrdinalIgnoreCase)) return;
                }
                SetPropStr(ps, key, appId);
                ps.Commit();
                pf.Save(lnkPath, true);
            }
            catch { }
            finally { if (sl != null) Marshal.ReleaseComObject(sl); }
        }

        public static void SetWindowAppId(IntPtr hwnd, string appId, string exePath, string iconPath, string displayName)
        {
            IPropertyStore ps = null;
            try
            {
                Guid iid = new Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99");
                if (SHGetPropertyStoreForWindow(hwnd, ref iid, out ps) != 0 || ps == null) return;
                string aumid = "{9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}";
                SetPropStr(ps, new PROPERTYKEY(aumid, 5), appId);
                SetPropStr(ps, new PROPERTYKEY(aumid, 2), "\"" + exePath + "\"");
                SetPropStr(ps, new PROPERTYKEY(aumid, 3), iconPath + ",0");
                SetPropStr(ps, new PROPERTYKEY(aumid, 4), displayName);
                ps.Commit();
            }
            catch (Exception ex) { Log("SetWindowAppId: " + ex); }
            finally { if (ps != null) Marshal.ReleaseComObject(ps); }
        }

        static void SetPropStr(IPropertyStore ps, PROPERTYKEY key, string value)
        {
            PROPVARIANT pv = new PROPVARIANT();
            pv.vt = 31; // VT_LPWSTR
            pv.ptr = Marshal.StringToCoTaskMemUni(value);
            try { ps.SetValue(ref key, ref pv); }
            finally { Marshal.FreeCoTaskMem(pv.ptr); }
        }

        static void Log(string m)
        {
            try
            {
                if (string.IsNullOrEmpty(Program.DataDir)) return;
                string p = Path.Combine(Program.DataDir, "smtc.log");
                Directory.CreateDirectory(Program.DataDir);
                if (File.Exists(p))
                {
                    FileInfo fi = new FileInfo(p);
                    if ((fi.Attributes & FileAttributes.ReparsePoint) != 0) return;
                    if (fi.Length > 262144) File.WriteAllText(p, "", System.Text.Encoding.UTF8);
                }
                File.AppendAllText(p, DateTime.Now.ToString("HH:mm:ss.fff") + " " + m + "\r\n");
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
                Guid interopIid = new Guid("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a");
                Guid smtcIid = new Guid("99FA3FF4-1742-42A6-902E-087D41F965EC");
                IntPtr hs;
                WindowsCreateString("Windows.Media.SystemMediaTransportControls", "Windows.Media.SystemMediaTransportControls".Length, out hs);
                IntPtr factory;
                int hr = RoGetActivationFactory(hs, ref interopIid, out factory);
                WindowsDeleteString(hs);
                if (hr != 0) { Log("RoGetActivationFactory hr=" + hr); return false; }
                ISystemMediaTransportControlsInterop interop = (ISystemMediaTransportControlsInterop)Marshal.GetObjectForIUnknown(factory);
                ctrl = interop.GetForWindow(hwnd, ref smtcIid);
                ctrl.IsEnabled = true;
                ctrl.IsPlayEnabled = true;
                ctrl.IsPauseEnabled = true;
                ctrl.IsStopEnabled = false;
                ctrl.IsNextEnabled = true;
                ctrl.IsPreviousEnabled = true;
                ctrl.PlaybackStatus = MediaPlaybackStatus.Closed;
                ctrl.ButtonPressed += delegate(SystemMediaTransportControls s, SystemMediaTransportControlsButtonPressedEventArgs e)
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
                };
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

        static bool IsAllowedArtHost(string host)
        {
            if (string.IsNullOrEmpty(host)) return false;
            string h = host.ToLowerInvariant();
            return h == "scdn.co" || h.EndsWith(".scdn.co")
                || h == "spotifycdn.com" || h.EndsWith(".spotifycdn.com")
                || h.EndsWith(".ytimg.com")
                || h.EndsWith(".googleusercontent.com")
                || h.EndsWith(".ggpht.com");
        }

        static byte[] DownloadBoundedArt(string url)
        {
            const int MaxArtBytes = 8 * 1024 * 1024;
            Uri cur;
            if (!Uri.TryCreate(url, UriKind.Absolute, out cur) || cur.Scheme != Uri.UriSchemeHttps || !IsAllowedArtHost(cur.Host))
                return null;
            ServicePointManager.SecurityProtocol |= (SecurityProtocolType)3072;
            for (int hop = 0; hop <= 2; hop++)
            {
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(cur);
                req.Method = "GET";
                req.AllowAutoRedirect = false;
                req.Timeout = 8000;
                req.ReadWriteTimeout = 8000;
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                {
                    int code = (int)resp.StatusCode;
                    if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && hop < 2)
                    {
                        string loc = resp.Headers["Location"];
                        Uri next;
                        if (!string.IsNullOrEmpty(loc) && Uri.TryCreate(cur, loc, out next)
                            && next.Scheme == Uri.UriSchemeHttps && IsAllowedArtHost(next.Host))
                        {
                            cur = next;
                            continue;
                        }
                        return null;
                    }
                    if (code != 200) return null;
                    if (resp.ContentLength > MaxArtBytes) return null;
                    using (Stream s = resp.GetResponseStream())
                    using (MemoryStream ms = new MemoryStream())
                    {
                        if (s == null) return null;
                        byte[] buf = new byte[16384];
                        int n, total = 0;
                        while ((n = s.Read(buf, 0, buf.Length)) > 0)
                        {
                            total += n;
                            if (total > MaxArtBytes) return null;
                            ms.Write(buf, 0, n);
                        }
                        return ms.ToArray();
                    }
                }
            }
            return null;
        }

        static byte[] ResolveArtBytes(string artUrl, out string key)
        {
            key = "default";
            if (string.IsNullOrEmpty(artUrl)) return null;
            try
            {
                Uri uri;
                if (Uri.TryCreate(artUrl, UriKind.Absolute, out uri))
                {
                    string host = (uri.Host ?? "").ToLowerInvariant();
                    if (host == "art.prism.local" || host == "covers.prism.local")
                    {
                        string fileName = Path.GetFileName(Uri.UnescapeDataString(uri.AbsolutePath));
                        string dir = host == "art.prism.local" ? Library.ArtDir : Library.CustomCoverDir;
                        string full = Path.Combine(dir, fileName);
                        if (File.Exists(full))
                        {
                            key = "file:" + full;
                            return File.ReadAllBytes(full);
                        }
                        return null;
                    }
                    if (uri.Scheme == Uri.UriSchemeHttps && IsAllowedArtHost(host))
                    {
                        string hdUrl = artUrl;
                        if (host.EndsWith(".googleusercontent.com") || host.EndsWith(".ggpht.com"))
                        {
                            hdUrl = System.Text.RegularExpressions.Regex.Replace(hdUrl, @"=w\d+-h\d+[^&]*", "=w1000-h1000-l90-rj");
                            hdUrl = System.Text.RegularExpressions.Regex.Replace(hdUrl, @"=s\d+[^&]*", "=s1000-l90-rj");
                        }
                        key = "url:" + hdUrl;
                        if (hdUrl == remoteUrl && remoteBytes != null) return remoteBytes;
                        byte[] b = DownloadBoundedArt(hdUrl);
                        if (b != null)
                        {
                            remoteUrl = hdUrl;
                            remoteBytes = b;
                            return b;
                        }
                    }
                }
            }
            catch { }
            return null;
        }

        // Builds the WinRT stream on a background MTA thread so WaitOp NEVER blocks the STA UI thread!
        public static InMemoryRandomAccessStream PrepareArtStream(string artUrl, out string key)
        {
            key = "default";
            try
            {
                byte[] b = ResolveArtBytes(artUrl, out key);
                if (b == null || b.Length == 0) { key = "default"; b = DefaultCoverPng(); }
                if (key == lastCoverKey && coverStream != null) return coverStream;
                InMemoryRandomAccessStream ras = new InMemoryRandomAccessStream();
                using (DataWriter dw = new DataWriter(ras.GetOutputStreamAt(0)))
                {
                    dw.WriteBytes(b);
                    WaitOp(dw.StoreAsync());
                    WaitOp(dw.FlushAsync());
                    dw.DetachStream();
                }
                ras.Seek(0);
                return ras;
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
                    SystemMediaTransportControlsDisplayUpdater u = ctrl.DisplayUpdater;
                    u.Type = MediaPlaybackType.Music;
                    u.AppMediaId = "OneUIBook.Prism";
                    u.MusicProperties.Title = string.IsNullOrEmpty(title) ? "프리즘" : title;
                    u.MusicProperties.Artist = artist ?? "";
                    u.MusicProperties.AlbumTitle = album ?? "";
                    if (ras != null)
                    {
                        coverStream = ras;
                        lastCoverKey = artKey;
                        u.Thumbnail = RandomAccessStreamReference.CreateFromStream(coverStream);
                    }
                    u.Update();
                    ctrl.PlaybackStatus = playing ? MediaPlaybackStatus.Playing : MediaPlaybackStatus.Paused;
                    Log("ApplyUpdate OK title=" + u.MusicProperties.Title + " playing=" + playing + " hasArt=" + (ras != null));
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
                SystemMediaTransportControlsTimelineProperties tp = new SystemMediaTransportControlsTimelineProperties();
                tp.StartTime = TimeSpan.Zero;
                tp.MinSeekTime = TimeSpan.Zero;
                tp.EndTime = TimeSpan.FromSeconds(durSec);
                tp.MaxSeekTime = TimeSpan.FromSeconds(durSec);
                tp.Position = TimeSpan.FromSeconds(Math.Max(0, Math.Min(posSec, durSec)));
                ctrl.UpdateTimelineProperties(tp);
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
            using (System.Drawing.Bitmap bmp = new System.Drawing.Bitmap(256, 256))
            using (System.Drawing.Graphics g = System.Drawing.Graphics.FromImage(bmp))
            using (MemoryStream ms = new MemoryStream())
            {
                g.Clear(System.Drawing.Color.FromArgb(0xE9, 0x2D, 0x44));
                bmp.Save(ms, System.Drawing.Imaging.ImageFormat.Png);
                defaultCover = ms.ToArray();
            }
            return defaultCover;
        }
    }
}
