using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace PrismPC
{
    public static class AppInfo
    {
        public const string Id = "Prism";
        public const string Title = "프리즘";
        public static readonly string Version = ReadVersion();
        public const string Repo = "Bundelldebug/prism-music-android";

        static string ReadVersion()
        {
            try
            {
                object[] attrs = typeof(AppInfo).Assembly.GetCustomAttributes(typeof(System.Reflection.AssemblyInformationalVersionAttribute), false);
                if (attrs != null && attrs.Length > 0)
                {
                    string v = ((System.Reflection.AssemblyInformationalVersionAttribute)attrs[0]).InformationalVersion;
                    if (!string.IsNullOrEmpty(v)) return v;
                }
            }
            catch { }
            return "9.5";
        }
    }

    static class Program
    {
        public static string DataDir;
#if PRISM_DEV_TOOLS
        public static string TestScript, Screenshot;
        public static int TestWidth, TestHeight;
        public static bool TestExit;
#else
        public static readonly string TestScript = null, Screenshot = null;
        public static readonly int TestWidth = 0, TestHeight = 0;
        public static readonly bool TestExit = false;
#endif
        public static string PendingCliAction = "";
        public static string PendingCliPeerId = "";
        static Mutex mutex;

        public static bool IsValidPeerId(string id)
        {
            return !string.IsNullOrEmpty(id) && Regex.IsMatch(id, @"^[A-Za-z0-9._:-]{1,64}$");
        }

        static string CliCmdFile { get { return Path.Combine(DataDir, "cli-cmd.json"); } }

        static void WriteCliCommand(string action, string peerId)
        {
            try
            {
                long ms = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
                Dictionary<string, object> d = new Dictionary<string, object>
                {
                    { "action", action ?? "open" },
                    { "peerId", IsValidPeerId(peerId) ? peerId : "" },
                    { "ts", ms }
                };
                string tmp = CliCmdFile + ".tmp";
                File.WriteAllText(tmp, Json.Stringify(d), new UTF8Encoding(false));
                if (File.Exists(CliCmdFile)) File.Delete(CliCmdFile);
                File.Move(tmp, CliCmdFile);
            }
            catch { }
        }

        public static bool ConsumeCliCommand(out string action, out string peerId)
        {
            action = ""; peerId = "";
            if (!string.IsNullOrEmpty(PendingCliAction))
            {
                action = PendingCliAction;
                peerId = PendingCliPeerId;
                PendingCliAction = "";
                PendingCliPeerId = "";
                return true;
            }
            try
            {
                if (!File.Exists(CliCmdFile)) return false;
                string raw = File.ReadAllText(CliCmdFile, Encoding.UTF8);
                try { File.Delete(CliCmdFile); } catch { }
                Dictionary<string, object> d = Json.Parse(raw);
                long nowMs = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
                long ts = Json.Long(d, "ts");
                if (Math.Abs(nowMs - ts) > 15000) return false;
                string act = Json.Str(d, "action");
                string pid = Json.Str(d, "peerId");
                if (act == "pull" && IsValidPeerId(pid)) { action = "pull"; peerId = pid; return true; }
                if (act == "open") { action = "open"; return true; }
            }
            catch { }
            return false;
        }

        [DllImport("shell32.dll")]
        static extern void SetCurrentProcessExplicitAppUserModelID([MarshalAs(UnmanagedType.LPWStr)] string id);

        [StructLayout(LayoutKind.Sequential)]
        struct PROCESS_POWER_THROTTLING_STATE
        {
            public uint Version;
            public uint ControlMask;
            public uint StateMask;
        }

        [DllImport("kernel32.dll")]
        static extern IntPtr GetCurrentProcess();

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool SetProcessInformation(IntPtr hProcess, int ProcessInformationClass, ref PROCESS_POWER_THROTTLING_STATE ProcessInformation, int ProcessInformationSize);

        [DllImport("kernel32.dll")]
        static extern uint SetThreadExecutionState(uint esFlags);

        const uint ES_CONTINUOUS = 0x80000000;
        const uint ES_SYSTEM_REQUIRED = 0x00000001;

        public static void DisableEcoQos()
        {
            try
            {
                PROCESS_POWER_THROTTLING_STATE state = new PROCESS_POWER_THROTTLING_STATE
                {
                    Version = 1,
                    ControlMask = 1, // PROCESS_POWER_THROTTLING_EXECUTION_SPEED
                    StateMask = 0    // Explicitly disable Efficiency Mode / EcoQoS
                };
                SetProcessInformation(GetCurrentProcess(), 4 /* ProcessPowerThrottling */, ref state, Marshal.SizeOf(state));
            }
            catch { }
        }

        public static void SetPlaybackKeepAlive(bool playing)
        {
            try { SetThreadExecutionState(playing ? (ES_CONTINUOUS | ES_SYSTEM_REQUIRED) : ES_CONTINUOUS); } catch { }
        }

        [STAThread]
        static void Main(string[] args)
        {
            DisableEcoQos();
            DataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "OneUIBook", AppInfo.Id);
            string envData = Environment.GetEnvironmentVariable("ONEUI_PRISM_DATA");
            if (!string.IsNullOrEmpty(envData)) DataDir = Path.GetFullPath(envData);

            for (int i = 0; i < args.Length; i++)
            {
                if (args[i] == "--data-dir" && i + 1 < args.Length) DataDir = Path.GetFullPath(args[++i]);
#if PRISM_DEV_TOOLS
                else if (args[i] == "--test-script" && i + 1 < args.Length)
                {
                    string sp = Path.GetFullPath(args[++i]);
                    if (File.Exists(sp)) TestScript = sp;
                }
                else if (args[i] == "--screenshot" && i + 1 < args.Length) Screenshot = Path.GetFullPath(args[++i]);
                else if (args[i] == "--test-exit") TestExit = true;
                else if (args[i] == "--test-width" && i + 1 < args.Length) int.TryParse(args[++i], out TestWidth);
                else if (args[i] == "--test-height" && i + 1 < args.Length) int.TryParse(args[++i], out TestHeight);
#endif
                else if (args[i] == "--override-pull" && i + 1 < args.Length)
                {
                    string pid = (args[++i] ?? "").Trim();
                    if (IsValidPeerId(pid)) { PendingCliAction = "pull"; PendingCliPeerId = pid; }
                }
                else if (args[i] == "--override-open") PendingCliAction = "open";
            }

            try { SetCurrentProcessExplicitAppUserModelID("OneUIBook.Prism"); } catch { }
            Smtc.RegisterAppIdentity("OneUIBook.Prism", "프리즘");
            Directory.CreateDirectory(DataDir);

            string key;
            using (System.Security.Cryptography.SHA256 sha = System.Security.Cryptography.SHA256.Create())
                key = BitConverter.ToString(sha.ComputeHash(Encoding.UTF8.GetBytes(DataDir.ToUpperInvariant()))).Replace("-", "").Substring(0, 20);

            bool created;
            mutex = new Mutex(true, "Local\\OneUIBookPrism_" + key, out created);
            if (!created)
            {
                if (!string.IsNullOrEmpty(PendingCliAction)) WriteCliCommand(PendingCliAction, PendingCliPeerId);
                for (int a = 0; a < 15; a++)
                {
                    try { using (EventWaitHandle ev = EventWaitHandle.OpenExisting("Local\\OneUIBookPrism_Act_" + key)) ev.Set(); return; }
                    catch (WaitHandleCannotBeOpenedException) { Thread.Sleep(80); }
                }
                return;
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            MediaServer.Start();
            PcUpdater.CleanUp();
            try
            {
                using (EventWaitHandle signal = new EventWaitHandle(false, EventResetMode.AutoReset, "Local\\OneUIBookPrism_Act_" + key))
                {
                    MainWindow w = new MainWindow();
                    RegisteredWaitHandle rwh = ThreadPool.RegisterWaitForSingleObject(signal, delegate(object st, bool to)
                    {
                        try { if (!w.IsDisposed) w.BeginInvoke((Action)delegate { w.HandleExternalActivation(); }); } catch { }
                    }, null, Timeout.Infinite, false);
                    Application.Run(w);
                    rwh.Unregister(null);
                }
            }
            catch (Exception ex)
            {
                MessageBox.Show(ex.Message, "프리즘 시작 오류");
            }
            finally
            {
                MediaServer.Stop();
                try { mutex.ReleaseMutex(); } catch { }
                mutex.Dispose();
            }
        }
    }

    public sealed class MainWindow : Form
    {
        CoreWebView2Environment env;
        WebView2 uiWeb;
        WebView2 spotifyWeb;
        WebView2 ytmWeb;
        WebView2 tidalWeb;
        readonly SemaphoreSlim wvInitLock = new SemaphoreSlim(1, 1);
        bool uiReady;
        bool ytmWebReady = false;
        bool ytmAdBlock = true;
        bool ytmUseFallbackHost = false;
        string ytmBridgeScriptId = null;
        bool ytmBridgeRegisteredAdBlock = false;
        string ytmTargetVid = "";
        volatile int ytmGen = 0;
        bool ytmWantPlay = false;
        int ytmEverStartedGen = -1;
        bool ytmLoadRetryDone = false;
        bool ytmAdNow = false;
        double ytmPendingSeek = 0;
        double ytmVol = 1.0;
        string spotifyBridgeNonce = "";
        string ytmBridgeNonce = "";
        string tidalBridgeNonce = "";
        bool tidalWebMode = false;
        string tidalQuality = "LOSSLESS";
        NotifyIcon trayIcon;
        bool overrideBgOpen = false;
        bool explicitExit = false;
        string queuedCliPullPeerId = "";
        Dictionary<string, object> pendingIncomingOverride;
        readonly HashSet<string> userPickedImages = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        static string NewNonce()
        {
            byte[] b = new byte[16];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(b);
            return BitConverter.ToString(b).Replace("-", "").ToLowerInvariant();
        }

        static bool ConstantTimeEquals(string a, string b)
        {
            if (a == null || b == null) return false;
            byte[] ba = Encoding.UTF8.GetBytes(a);
            byte[] bb = Encoding.UTF8.GetBytes(b);
            int diff = ba.Length ^ bb.Length;
            int len = Math.Min(ba.Length, bb.Length);
            for (int i = 0; i < len; i++) diff |= ba[i] ^ bb[i];
            return diff == 0;
        }

        static bool IsValidVideoId(string v)
        {
            return !string.IsNullOrEmpty(v) && Regex.IsMatch(v, "^[A-Za-z0-9_-]{6,20}$");
        }

        static bool IsHostMatch(string host, string domain)
        {
            return host.Equals(domain, StringComparison.OrdinalIgnoreCase)
                || host.EndsWith("." + domain, StringComparison.OrdinalIgnoreCase);
        }

        static bool IsYouTubeWebUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return false;
            Uri u;
            if (!Uri.TryCreate(url, UriKind.Absolute, out u) || u.Scheme != "https") return false;
            return IsHostMatch(u.Host ?? "", "youtube.com");
        }

        static bool IsSensitivePermission(CoreWebView2PermissionKind k)
        {
            return k == CoreWebView2PermissionKind.Microphone
                || k == CoreWebView2PermissionKind.Camera
                || k == CoreWebView2PermissionKind.Geolocation
                || k == CoreWebView2PermissionKind.Notifications
                || k == CoreWebView2PermissionKind.OtherSensors
                || k == CoreWebView2PermissionKind.ClipboardRead;
        }

        static readonly HashSet<string> AllowedVaultKeys = new HashSet<string>(StringComparer.Ordinal)
        {
            "sp_token", "sp_refresh", "sp_exp",
            "sp_pkce_verifier", "sp_pkce_state",
            "tidal_token", "tidal_refresh", "tidal_exp",
            "tidal_pkce_verifier", "tidal_pkce_state",
            "mxm_api_key", "translate_api_key",
            "override_device_id"
        };

        [StructLayout(LayoutKind.Sequential)]
        struct MARGINS { public int cxLeftWidth, cxRightWidth, cyTopHeight, cyBottomHeight; }
        [StructLayout(LayoutKind.Sequential)]
        struct RECT { public int left, top, right, bottom; }
        [StructLayout(LayoutKind.Sequential)]
        struct NCCALCSIZE_PARAMS { public RECT rgrc0, rgrc1, rgrc2; public IntPtr lppos; }

        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int val, int size);
        [DllImport("dwmapi.dll")] static extern int DwmExtendFrameIntoClientArea(IntPtr hwnd, ref MARGINS m);
        [DllImport("user32.dll")] static extern int GetSystemMetricsForDpi(int nIndex, uint dpi);
        [DllImport("user32.dll")] static extern bool ReleaseCapture();
        [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr hWnd, int msg, IntPtr wp, IntPtr lp);
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr hWnd);
        [DllImport("user32.dll")] static extern bool IsZoomed(IntPtr hWnd);

        string resizeEdge = "";
        Rectangle resizeStartBounds;
        Point resizeStartCur;
        bool dragActive;
        Point dragStartLoc;
        Point dragStartCur;
        Rectangle lastNormalBounds;
        FormWindowState lastWinState = FormWindowState.Normal;
        bool restoringMinBounds;

        protected override Size SizeFromClientSize(Size clientSize)
        {
            return clientSize;
        }

        const int WM_NCCALCSIZE = 0x0083;
        const int WM_NCHITTEST = 0x0084;
        const int WM_NCLBUTTONDOWN = 0x00A1;
        const int WM_SYSCOMMAND = 0x0112;
        const int WM_EXITSIZEMOVE = 0x0232;
        const int SC_MINIMIZE = 0xF020;
        const int SC_MAXIMIZE = 0xF030;
        const int WM_APPCOMMAND = 0x0319;
        const int HTCAPTION = 2;
        const int HTLEFT = 10, HTRIGHT = 11, HTTOP = 12, HTTOPLEFT = 13, HTTOPRIGHT = 14, HTBOTTOM = 15, HTBOTTOMLEFT = 16, HTBOTTOMRIGHT = 17;
        const int APPCOMMAND_BROWSER_BACKWARD = 1;
        const int APPCOMMAND_BROWSER_FORWARD = 2;
        const int APPCOMMAND_MEDIA_NEXTTRACK = 11;
        const int APPCOMMAND_MEDIA_PREVIOUSTRACK = 12;
        const int APPCOMMAND_MEDIA_STOP = 13;
        const int APPCOMMAND_MEDIA_PLAY_PAUSE = 14;

        public MainWindow()
        {
            Text = AppInfo.Title;
            BackColor = Color.FromArgb(245, 246, 250);
            FormBorderStyle = FormBorderStyle.Sizable;
            StartPosition = FormStartPosition.Manual;
            AutoScaleMode = AutoScaleMode.None;
            AllowDrop = true;

            double scale;
            using (Graphics g = Graphics.FromHwnd(IntPtr.Zero)) scale = g.DpiX / 96.0;
            Rectangle wa = Screen.PrimaryScreen.WorkingArea;
            int w = (Program.TestScript != null && Program.TestWidth > 400) ? (int)(Program.TestWidth * scale) : Math.Min((int)(1280 * scale), wa.Width - 48);
            int h = (Program.TestScript != null && Program.TestHeight > 400) ? (int)(Program.TestHeight * scale) : Math.Min((int)(840 * scale), wa.Height - 64);
            ClientSize = new Size(w, h);
            MinimumSize = new Size((int)(620 * scale), (int)(480 * scale));
            Location = new Point(wa.Left + (wa.Width - w) / 2, wa.Top + (wa.Height - h) / 2);
            if (Program.TestScript == null) LoadBounds();
            if (WindowState == FormWindowState.Normal) lastNormalBounds = Bounds;
            lastWinState = WindowState;

            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            Resize += delegate
            {
                if (!restoringMinBounds && WindowState == FormWindowState.Normal)
                {
                    if (lastWinState != FormWindowState.Normal && lastNormalBounds.Width >= 400 && lastNormalBounds.Height >= 300)
                    {
                        BeginInvoke((Action)delegate
                        {
                            if (!IsDisposed && WindowState == FormWindowState.Normal && Bounds != lastNormalBounds)
                            {
                                restoringMinBounds = true;
                                try { Bounds = lastNormalBounds; } finally { restoringMinBounds = false; }
                            }
                        });
                    }
                    else if (Bounds != lastNormalBounds && Width >= 400 && Height >= 300 && lastWinState == FormWindowState.Normal)
                    {
                        // Only update during user-initiated normal sizing, never during restore transition
                        if (!dragActive && string.IsNullOrEmpty(resizeEdge))
                        {
                            // leave explicit updates to dragEnd/resizeEnd/WM_EXITSIZEMOVE unless programmatic
                        }
                    }
                }
                lastWinState = WindowState;
                EmitEvent("window.state", new Dictionary<string, object> { { "maximized", WindowState == FormWindowState.Maximized } });
                SyncWindowVisibility();
            };
            VisibleChanged += delegate { SyncWindowVisibility(); };
            FormClosing += delegate(object s, FormClosingEventArgs e)
            {
                SaveBounds();
                if (overrideBgOpen && e.CloseReason == CloseReason.UserClosing && !explicitExit && Program.TestScript == null)
                {
                    StopPlaybackAndClearSmtc();
                    e.Cancel = true;
                    EnsureTrayIcon();
                    Hide();
                }
                else
                {
                    StopPlaybackAndClearSmtc();
                }
            };
            FormClosed += delegate
            {
                if (trayIcon != null) { try { trayIcon.Visible = false; trayIcon.Dispose(); } catch { } trayIcon = null; }
                OverrideService.Stop();
                AudioDevice.StopMonitor();
                Program.SetPlaybackKeepAlive(false);
                Smtc.Clear();
                if (spotifyWeb != null) { try { spotifyWeb.Dispose(); } catch { } }
                if (ytmWeb != null) { try { ytmWeb.Dispose(); } catch { } }
                if (uiWeb != null) { try { uiWeb.Dispose(); } catch { } }
            };

            OverrideService.OnPeersChanged = delegate(List<Dictionary<string, object>> peers)
            {
                EmitEvent("override.peersChanged", peers);
            };
            OverrideService.OnIncomingOverride = delegate(Dictionary<string, object> msg)
            {
                if (overrideBgOpen && !IsDisposed)
                {
                    BeginInvoke((Action)delegate { BringToFrontWindow(true); });
                }
                if (!uiReady)
                {
                    pendingIncomingOverride = msg;
                    return;
                }
                EmitEvent("override.incoming", msg);
            };
            OverrideService.OnRemoteControl = delegate(Dictionary<string, object> msg)
            {
                EmitEvent("override.remoteCmd", msg);
            };
            OverrideService.OnPullRequest = delegate(Dictionary<string, object> msg)
            {
                EmitEvent("override.pullRequest", msg);
            };

            AudioDevice.StartMonitor(delegate(Dictionary<string, object> dev)
            {
                EmitEvent("audio.deviceChanged", dev);
            });

            MediaServer.OnAuthCallback = delegate
            {
                try
                {
                    if (!IsDisposed) BeginInvoke((Action)delegate
                    {
                        EmitEvent("auth.callback", MediaServer.PollAuth());
                        BringToFrontWindow();
                    });
                }
                catch { }
            };

            DragEnter += delegate(object s, DragEventArgs e)
            {
                if (e.Data.GetDataPresent(DataFormats.FileDrop)) e.Effect = DragDropEffects.Copy;
            };
            DragDrop += delegate(object s, DragEventArgs e)
            {
                string[] files = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (files != null && files.Length > 0)
                {
                    Task.Run(delegate
                    {
                        List<Dictionary<string, object>> tracks = Library.ImportDroppedPaths(files);
                        if (tracks.Count > 0) EmitEvent("drop.tracks", tracks);
                    });
                }
            };

            Shown += delegate { InitWebViews(); };
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            try
            {
                MARGINS m = new MARGINS { cxLeftWidth = 1, cxRightWidth = 1, cyTopHeight = 1, cyBottomHeight = 1 };
                DwmExtendFrameIntoClientArea(Handle, ref m);
                ApplyDwmCornerAndTheme(false);
            }
            catch { }
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == WM_NCCALCSIZE)
            {
                if (m.WParam != IntPtr.Zero && (IsZoomed(Handle) || WindowState == FormWindowState.Maximized))
                {
                    NCCALCSIZE_PARAMS p = (NCCALCSIZE_PARAMS)Marshal.PtrToStructure(m.LParam, typeof(NCCALCSIZE_PARAMS));
                    Rectangle wa = Screen.FromHandle(Handle).WorkingArea;
                    p.rgrc0.left = wa.Left;
                    p.rgrc0.top = wa.Top;
                    p.rgrc0.right = wa.Right;
                    p.rgrc0.bottom = wa.Bottom;
                    Marshal.StructureToPtr(p, m.LParam, false);
                }
                m.Result = IntPtr.Zero;
                return;
            }
            if (m.Msg == WM_SYSCOMMAND)
            {
                int cmd = m.WParam.ToInt32() & 0xFFF0;
                if ((cmd == SC_MINIMIZE || cmd == SC_MAXIMIZE) && WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300)
                    lastNormalBounds = Bounds;
            }
            if (m.Msg == WM_EXITSIZEMOVE)
            {
                if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
            }
            if (m.Msg == WM_NCHITTEST && WindowState == FormWindowState.Normal)
            {
                base.WndProc(ref m);
                int lp = m.LParam.ToInt32();
                int sx = (short)(lp & 0xFFFF), sy = (short)((lp >> 16) & 0xFFFF);
                Point pt = PointToClient(new Point(sx, sy));
                int edge = 8, corner = 12;
                bool l = pt.X < edge, r = pt.X >= ClientSize.Width - edge;
                bool t = pt.Y < edge, b = pt.Y >= ClientSize.Height - edge;
                if (t && l || (pt.X < corner && pt.Y < corner)) { m.Result = (IntPtr)HTTOPLEFT; return; }
                if (t && r || (pt.X >= ClientSize.Width - corner && pt.Y < corner)) { m.Result = (IntPtr)HTTOPRIGHT; return; }
                if (b && l || (pt.X < corner && pt.Y >= ClientSize.Height - corner)) { m.Result = (IntPtr)HTBOTTOMLEFT; return; }
                if (b && r || (pt.X >= ClientSize.Width - corner && pt.Y >= ClientSize.Height - corner)) { m.Result = (IntPtr)HTBOTTOMRIGHT; return; }
                if (l) { m.Result = (IntPtr)HTLEFT; return; }
                if (r) { m.Result = (IntPtr)HTRIGHT; return; }
                if (t) { m.Result = (IntPtr)HTTOP; return; }
                if (b) { m.Result = (IntPtr)HTBOTTOM; return; }
                return;
            }
            if (m.Msg == WM_APPCOMMAND)
            {
                int cmd = ((int)m.LParam >> 16) & 0xFFF;
                if (cmd == APPCOMMAND_BROWSER_BACKWARD) { EmitEvent("nav.back", true); m.Result = (IntPtr)1; return; }
                if (cmd == APPCOMMAND_BROWSER_FORWARD) { EmitEvent("nav.forward", true); m.Result = (IntPtr)1; return; }
                if (cmd == APPCOMMAND_MEDIA_PLAY_PAUSE) { EmitEvent("media.key", "toggle"); m.Result = (IntPtr)1; return; }
                if (cmd == APPCOMMAND_MEDIA_NEXTTRACK) { EmitEvent("media.key", "next"); m.Result = (IntPtr)1; return; }
                if (cmd == APPCOMMAND_MEDIA_PREVIOUSTRACK) { EmitEvent("media.key", "prev"); m.Result = (IntPtr)1; return; }
                if (cmd == APPCOMMAND_MEDIA_STOP) { EmitEvent("media.key", "pause"); m.Result = (IntPtr)1; return; }
            }
            base.WndProc(ref m);
        }

        void ApplyDwmCornerAndTheme(bool dark)
        {
            try
            {
                int corner = 2; // DWMWCP_ROUND
                DwmSetWindowAttribute(Handle, 33, ref corner, sizeof(int));
                int d = dark ? 1 : 0;
                DwmSetWindowAttribute(Handle, 20, ref d, sizeof(int));
                Color bg = dark ? Color.Black : Color.FromArgb(245, 246, 250);
                BackColor = bg;
                if (uiWeb != null) uiWeb.DefaultBackgroundColor = bg;
            }
            catch { }
        }

        void EnsureTrayIcon()
        {
            if (trayIcon != null || Program.TestScript != null) return;
            try
            {
                trayIcon = new NotifyIcon
                {
                    Text = "프리즘 · 오버라이드 대기 중",
                    Icon = Icon ?? SystemIcons.Application,
                    Visible = true
                };
                ContextMenuStrip menu = new ContextMenuStrip();
                menu.Items.Add("프리즘 열기", null, delegate { BeginInvoke((Action)delegate { BringToFrontWindow(true); }); });
                menu.Items.Add("끝내기", null, delegate { explicitExit = true; BeginInvoke((Action)delegate { Close(); }); });
                trayIcon.ContextMenuStrip = menu;
                trayIcon.DoubleClick += delegate { BeginInvoke((Action)delegate { BringToFrontWindow(true); }); };
            }
            catch { }
        }

        bool lastUiVisible = true;
        void SyncWindowVisibility()
        {
            bool vis = Visible && WindowState != FormWindowState.Minimized;
            OverrideService.SetUiForeground(vis);
            if (vis == lastUiVisible) return;
            lastUiVisible = vis;
            try { EmitEvent("window.visibility", new Dictionary<string, object> { { "hidden", !vis } }); } catch { }
            try
            {
                if (ytmWeb != null && ytmWeb.CoreWebView2 != null)
                    ytmWeb.CoreWebView2.ExecuteScriptAsync("window.__pWinBg=" + (vis ? "false" : "true") + ";");
            }
            catch { }
        }

        void StopPlaybackAndClearSmtc()
        {
            Program.SetPlaybackKeepAlive(false);
            Smtc.Clear();
            try { EmitEvent("window.hidden", true); } catch { }
            try
            {
                if (spotifyWeb != null && spotifyWeb.CoreWebView2 != null)
                    spotifyWeb.CoreWebView2.ExecuteScriptAsync("if(window.__sp&&window.__sp.pause)window.__sp.pause();window.__setMeta&&window.__setMeta({hasTrack:false});");
            }
            catch { }
            try
            {
                if (ytmWeb != null && ytmWeb.CoreWebView2 != null)
                    ytmWeb.CoreWebView2.ExecuteScriptAsync("window.__pCmd&&window.__pCmd('pause');window.__setMeta&&window.__setMeta({hasTrack:false});");
            }
            catch { }
        }

        public void HandleExternalActivation()
        {
            BringToFrontWindow(true);
            string act, pid;
            if (Program.ConsumeCliCommand(out act, out pid) && act == "pull" && Program.IsValidPeerId(pid))
            {
                if (uiReady) EmitEvent("override.pullById", pid);
                else queuedCliPullPeerId = pid;
            }
        }

        public void BringToFrontWindow(bool wakeOverride = false)
        {
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            Show();
            Activate();
            if (wakeOverride)
            {
                try { TopMost = true; TopMost = false; } catch { }
            }
            try { SetForegroundWindow(Handle); } catch { }
        }

        async void InitWebViews()
        {
            try
            {
                // HardwareMediaKeyHandling disabled so WebView2 never leaks prism.local/__spotify_sdk.html;
                // IntensiveWakeUpThrottling/CalculateNativeWinOcclusion disabled so background/minimized playback never freezes.
                string args = "--use-angle=d3d11 --ignore-gpu-blocklist --enable-zero-copy --enable-native-gpu-memory-buffers --autoplay-policy=no-user-gesture-required --disable-features=HardwareMediaKeyHandling,MediaSessionService,IntensiveWakeUpThrottling,CalculateNativeWinOcclusion,OptGuideOnDeviceModel --disable-background-timer-throttling --disable-renderer-backgrounding --disable-backgrounding-occluded-windows";
                bool validDbgPort = false;
#if PRISM_DEV_TOOLS
                string dbgPort = Environment.GetEnvironmentVariable("PRISM_DEBUG_PORT");
                int parsedDbgPort = 0;
                validDbgPort = !string.IsNullOrEmpty(dbgPort) && int.TryParse(dbgPort, out parsedDbgPort) && parsedDbgPort >= 1024 && parsedDbgPort <= 65535;
                if (validDbgPort) args += " --remote-debugging-port=" + parsedDbgPort;
#endif
                string wvData = Path.Combine(Program.DataDir, "webview2");
                Directory.CreateDirectory(wvData);
                env = await CoreWebView2Environment.CreateAsync(null, wvData, new CoreWebView2EnvironmentOptions(args));

                uiWeb = new WebView2();
                uiWeb.Dock = DockStyle.Fill;
                uiWeb.DefaultBackgroundColor = BackColor;
                Controls.Add(uiWeb);
                await uiWeb.EnsureCoreWebView2Async(env);

                CoreWebView2 core = uiWeb.CoreWebView2;
                core.Settings.AreDefaultContextMenusEnabled = false;
                core.Settings.AreDevToolsEnabled = validDbgPort;
                core.Settings.IsStatusBarEnabled = false;
                core.Settings.IsZoomControlEnabled = false;
                core.Settings.IsSwipeNavigationEnabled = false;
                core.Settings.IsNonClientRegionSupportEnabled = false;
                core.Settings.AreHostObjectsAllowed = false;
                core.Settings.IsPasswordAutosaveEnabled = false;
                core.Settings.IsGeneralAutofillEnabled = false;
                core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
                {
                    string u = e.Uri ?? "";
                    if (!u.Equals("about:blank", StringComparison.OrdinalIgnoreCase) && !u.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase))
                        e.Cancel = true;
                };
                core.NewWindowRequested += delegate(object s, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
                core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e) { e.State = CoreWebView2PermissionState.Deny; };

                string appDir = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app");
                string icoPath = Path.Combine(appDir, "assets", "icon.ico");
                Smtc.SetWindowAppId(Handle, "OneUIBook.Prism", Application.ExecutablePath, File.Exists(icoPath) ? icoPath : Application.ExecutablePath, "프리즘");
                Smtc.Init(Handle, delegate(string cmd, double arg)
                {
                    if (cmd == "seek") EmitEvent("media.seek", Math.Round(arg * 1000.0));
                    else EmitEvent("media.key", cmd);
                });
                core.SetVirtualHostNameToFolderMapping("prism.local", appDir, CoreWebView2HostResourceAccessKind.Allow);
                core.SetVirtualHostNameToFolderMapping("art.prism.local", Library.ArtDir, CoreWebView2HostResourceAccessKind.Allow);
                core.SetVirtualHostNameToFolderMapping("covers.prism.local", Library.CustomCoverDir, CoreWebView2HostResourceAccessKind.Allow);
                core.WebMessageReceived += OnUiMessage;
                core.NavigationCompleted += async delegate
                {
                    uiReady = true;
                    try { await RefreshYtmCookiesFromWebViewAsync(); } catch { }
                    string cliAct, cliPid;
                    if (!string.IsNullOrEmpty(queuedCliPullPeerId))
                    {
                        string pid = queuedCliPullPeerId;
                        queuedCliPullPeerId = "";
                        EmitEvent("override.pullById", pid);
                    }
                    else if (Program.ConsumeCliCommand(out cliAct, out cliPid) && cliAct == "pull" && Program.IsValidPeerId(cliPid))
                    {
                        EmitEvent("override.pullById", cliPid);
                    }
                    if (pendingIncomingOverride != null)
                    {
                        Dictionary<string, object> ov = pendingIncomingOverride;
                        pendingIncomingOverride = null;
                        EmitEvent("override.incoming", ov);
                    }
#if PRISM_DEV_TOOLS
                    if (!string.IsNullOrEmpty(Program.TestScript) && File.Exists(Program.TestScript))
                    {
                        try
                        {
                            await Task.Delay(900);
                            string js = File.ReadAllText(Program.TestScript, Encoding.UTF8);
                            await core.ExecuteScriptAsync(js);
                            await Task.Delay(1100);
                            if (!string.IsNullOrEmpty(Program.Screenshot))
                            {
                                Directory.CreateDirectory(Path.GetDirectoryName(Program.Screenshot));
                                using (FileStream fs = File.Create(Program.Screenshot))
                                    await core.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png, fs);
                            }
                            string res = await core.ExecuteScriptAsync("JSON.stringify(window.__testResult || {ok:true})");
                            Console.WriteLine(res);
                            if (Program.TestExit) Close();
                        }
                        catch (Exception ex) { Console.WriteLine("TEST_ERR: " + ex.Message); if (Program.TestExit) Close(); }
                    }
#endif
                };
                core.Navigate("https://prism.local/index.html");
            }
            catch (Exception ex)
            {
                MessageBox.Show("WebView2 초기화 실패: " + ex.Message, AppInfo.Title);
            }
        }

        // ------------------------------------------------------------------ Hidden Spotify Web Playback SDK WebView2
        async Task EnsureSpotifyWeb(string deviceName)
        {
            if (spotifyWeb != null && spotifyWeb.CoreWebView2 != null) return;
            await wvInitLock.WaitAsync();
            try
            {
                if (spotifyWeb != null && spotifyWeb.CoreWebView2 != null) return;
                spotifyWeb = new WebView2();
                spotifyWeb.Size = new Size(160, 90);
                spotifyWeb.Location = new Point(0, 0);
                Controls.Add(spotifyWeb);
                spotifyWeb.SendToBack();
                await spotifyWeb.EnsureCoreWebView2Async(env);
                if (uiWeb != null) uiWeb.BringToFront();
            }
            finally { wvInitLock.Release(); }
            CoreWebView2 core = spotifyWeb.CoreWebView2;
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.IsScriptEnabled = true;
            core.Settings.AreHostObjectsAllowed = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            core.Settings.IsGeneralAutofillEnabled = false;
            spotifyBridgeNonce = NewNonce();

            core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
            {
                string u = e.Uri ?? "";
                if (!u.Equals("about:blank", StringComparison.OrdinalIgnoreCase) && !u.StartsWith("https://prism.local/__spotify_sdk.html", StringComparison.OrdinalIgnoreCase))
                    e.Cancel = true;
            };
            core.NewWindowRequested += delegate(object s, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };

            core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e)
            {
                if (IsSensitivePermission(e.PermissionKind)) { e.State = CoreWebView2PermissionState.Deny; return; }
                Uri org;
                if (Uri.TryCreate(e.Uri, UriKind.Absolute, out org) && org.Scheme == "https")
                {
                    string h = org.Host.ToLowerInvariant();
                    if (h == "prism.local" || IsHostMatch(h, "scdn.co") || IsHostMatch(h, "spotify.com") || IsHostMatch(h, "spotifycdn.com"))
                    {
                        e.State = CoreWebView2PermissionState.Allow;
                        return;
                    }
                }
                e.State = CoreWebView2PermissionState.Deny;
            };

            string safeName = (string.IsNullOrEmpty(deviceName) ? ("Prism (" + DeviceNames.GetLocalOfficialName() + ")") : deviceName)
                .Replace("\\", "\\\\").Replace("'", "\\'").Replace("<", "").Replace(">", "");

            string sdkHtml = "<!doctype html><html><head><meta charset='utf-8'><title>프리즘</title>"
                + "<script>\n"
                + "var __N = '" + spotifyBridgeNonce + "';\n"
                + "function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }\n"
                + "function __pickBestImg(imgs){ if(!imgs||!imgs.length) return ''; var b=imgs[0]; for(var i=1;i<imgs.length;i++){ if((imgs[i].width||0)>(b.width||0)) b=imgs[i]; } return (b&&b.url)||''; }\n"
                + "function __bindMsHandlers(){\n"
                + "  if(!('mediaSession' in navigator)) return;\n"
                + "  var post = function(cmd, arg){ __post({type:'mediaKey', cmd:cmd, arg:arg||0}); };\n"
                + "  try{ navigator.mediaSession.setActionHandler('play', function(){ post('play'); }); }catch(e){}\n"
                + "  try{ navigator.mediaSession.setActionHandler('pause', function(){ post('pause'); }); }catch(e){}\n"
                + "  try{ navigator.mediaSession.setActionHandler('nexttrack', function(){ post('next'); }); }catch(e){}\n"
                + "  try{ navigator.mediaSession.setActionHandler('previoustrack', function(){ post('prev'); }); }catch(e){}\n"
                + "  try{ navigator.mediaSession.setActionHandler('seekto', function(d){ if(d&&typeof d.seekTime==='number') post('seek', d.seekTime*1000); }); }catch(e){}\n"
                + "}\n"
                + "window.__setMeta = function(m){\n"
                + "  if(!('mediaSession' in navigator)) return;\n"
                + "  if(!m||!m.hasTrack){ try{ navigator.mediaSession.metadata=null; navigator.mediaSession.playbackState='none'; }catch(e){} return; }\n"
                + "  try{\n"
                + "    var artUrl = m.art || 'https://prism.local/assets/icon.png';\n"
                + "    navigator.mediaSession.metadata = new MediaMetadata({\n"
                + "      title: m.title || '프리즘', artist: m.artist || '', album: m.album || '',\n"
                + "      artwork: [{ src: artUrl, sizes: '640x640' }]\n"
                + "    });\n"
                + "    navigator.mediaSession.playbackState = m.playing ? 'playing' : 'paused';\n"
                + "    __bindMsHandlers();\n"
                + "  }catch(e){}\n"
                + "};\n"
                + "window.__setTimeline = function(pos, dur){\n"
                + "  if(!('mediaSession' in navigator)||!(dur>0)) return;\n"
                + "  try{ navigator.mediaSession.setPositionState({ duration: dur, playbackRate: 1, position: Math.max(0, Math.min(dur, pos||0)) }); }catch(e){}\n"
                + "};\n"
                + "window.onSpotifyWebPlaybackSDKReady = function() {\n"
                + "  var tokenCbs = [];\n"
                + "  window.__resolveToken = function(t){ var arr=tokenCbs.splice(0,tokenCbs.length); arr.forEach(function(f){ try{ f(t||''); }catch(e){} }); };\n"
                + "  var p = new Spotify.Player({ name: '" + safeName + "', volume: 1.0,\n"
                + "    getOAuthToken: function(cb){ tokenCbs.push(cb); __post({type:'needToken'}); } });\n"
                + "  window.__sp = p;\n"
                + "  p.addListener('ready', function(e){ try{ if(p.activateElement) p.activateElement(); }catch(_){} __post({type:'ready', deviceId:e.device_id}); });\n"
                + "  p.addListener('not_ready', function(e){ __post({type:'notReady', deviceId:e.device_id}); setTimeout(function(){ try{ if(window.__sp===p) p.connect(); }catch(_){} }, 2500); });\n"
                + "  ['initialization_error','authentication_error','account_error','playback_error'].forEach(function(ev){\n"
                + "    p.addListener(ev, function(e){ __post({type:'error', message:ev+': '+(e&&e.message||'') }); });\n"
                + "  });\n"
                + "  p.addListener('player_state_changed', function(s){\n"
                + "    if(!s) return;\n"
                + "    var t = s.track_window && s.track_window.current_track;\n"
                + "    var al = t && t.album;\n"
                + "    var ars = (t && t.artists) ? t.artists.map(function(a){ return {name:a.name||'', uri:a.uri||''}; }) : [];\n"
                + "    var imgs = (al && al.images) ? al.images.map(function(im){ return {url:im.url||'', width:im.width||0}; }) : [];\n"
                + "    if(t && t.name){\n"
                + "      window.__setMeta({ hasTrack:true, playing:!s.paused, title:t.name, artist:ars.map(function(a){return a.name;}).join(', '), album:(al&&al.name)||'', art:__pickBestImg(imgs) });\n"
                + "      window.__setTimeline((s.position||0)/1000, (s.duration||(t&&t.duration_ms)||0)/1000);\n"
                + "    }\n"
                + "    __post({ type:'state', data:{\n"
                + "      paused:!!s.paused, position:s.position||0, duration:s.duration||(t&&t.duration_ms)||0,\n"
                + "      shuffle:!!s.shuffle, repeat_mode:s.repeat_mode||0,\n"
                + "      context_uri:(s.context&&s.context.uri)||'',\n"
                + "      id:(t&&t.id)||'', uri:(t&&t.uri)||'', name:(t&&t.name)||'',\n"
                + "      album_name:(al&&al.name)||'', album_uri:(al&&al.uri)||'', images:imgs, artists:ars\n"
                + "    }});\n"
                + "  });\n"
                + "  p.connect();\n"
                + "};\n"
                + "</script><script src='https://sdk.scdn.co/spotify-player.js'></script></head><body></body></html>";

            core.AddWebResourceRequestedFilter("https://prism.local/__spotify_sdk.html*", CoreWebView2WebResourceContext.Document);
            core.WebResourceRequested += delegate(object s, CoreWebView2WebResourceRequestedEventArgs e)
            {
                if (e.Request.Uri.StartsWith("https://prism.local/__spotify_sdk.html", StringComparison.OrdinalIgnoreCase))
                {
                    MemoryStream ms = new MemoryStream(Encoding.UTF8.GetBytes(sdkHtml));
                    e.Response = env.CreateWebResourceResponse(ms, 200, "OK", "Content-Type: text/html; charset=utf-8");
                }
            };

            core.WebMessageReceived += delegate(object s, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (e.Source == null || !e.Source.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase)) return;
                try
                {
                    Dictionary<string, object> msg = Json.Parse(e.TryGetWebMessageAsString());
                    if (!ConstantTimeEquals(Json.Str(msg, "nonce"), spotifyBridgeNonce)) return;
                    msg.Remove("nonce");
                    if (Json.Str(msg, "type") == "mediaKey")
                    {
                        string cmd = Json.Str(msg, "cmd");
                        if (cmd == "seek") EmitEvent("media.seek", Json.Num(msg, "arg"));
                        else EmitEvent("media.key", cmd);
                        return;
                    }
                    EmitEvent("spotify.sdk", msg);
                }
                catch { }
            };

            core.Navigate("https://prism.local/__spotify_sdk.html");
        }

        // ------------------------------------------------------------------ Hidden TIDAL WebView2 (tidal.com Web Player or @tidal-music/player SDK)
        const string TIDAL_SDK_VER = "0.20.1";

        const string TIDAL_WEB_BRIDGE_JS = @"(function(){
const __N = '__PRISM_TIDAL_NONCE__';
function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }
if (window.__prismTidalWebHooked) { __post({ type:'ready' }); return; }
window.__prismTidalWebHooked = true;
try {
  if (navigator.mediaSession) {
    navigator.mediaSession.metadata = null;
    navigator.mediaSession.playbackState = 'none';
  }
} catch(_) {}
const mediaSet = new Set();
try {
  const origPlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function(){
    try { mediaSet.add(this); } catch(_) {}
    return origPlay.apply(this, arguments);
  };
} catch(_) {}
let cachedStore = null;
function findStore(){
  if (cachedStore && cachedStore.dispatch && cachedStore.getState) return cachedStore;
  try {
    const els = document.body ? document.body.querySelectorAll('*') : [];
    for (let i = 0; i < els.length && i < 400; i++) {
      const el = els[i];
      const fk = Object.keys(el).find(k => k.startsWith('__reactFiber'));
      if (!fk) continue;
      let f = el[fk];
      while (f) {
        const st = f.memoizedProps && f.memoizedProps.store;
        if (st && typeof st.dispatch === 'function' && typeof st.getState === 'function') { cachedStore = st; return st; }
        f = f.return;
      }
    }
  } catch(_) {}
  return null;
}
function dispatchRedux(type, payload){
  const st = findStore();
  if (!st) return false;
  try { st.dispatch(payload === undefined ? { type } : { type, payload }); return true; } catch(_) { return false; }
}
function allPlayers(){
  const out = [];
  try { document.querySelectorAll('video, audio').forEach(p => out.push(p)); } catch(_) {}
  mediaSet.forEach(p => { if (out.indexOf(p) < 0) out.push(p); });
  return out;
}
function getActivePlayer(){
  const list = allPlayers();
  return list.find(p => !p.paused && Number.isFinite(p.duration) && p.duration > 0)
      || list.find(p => Number.isFinite(p.duration) && p.duration > 0)
      || document.getElementById('video-one')
      || list[0] || null;
}
function pauseAllMedia(){
  dispatchRedux('playbackControls/PAUSE');
  try { const b = document.querySelector('[data-test=""pause""]'); if (b) b.click(); } catch(_) {}
  allPlayers().forEach(p => { try { if (!p.paused) p.pause(); } catch(_) {} });
}
function findTrackRow(tid){
  const esc = (window.CSS && CSS.escape) ? CSS.escape(tid) : tid.replace(/""/g, '');
  let row = document.querySelector('[data-test=""tracklist-row""][data-track-id=""' + esc + '""]')
         || document.querySelector('[data-track-id=""' + esc + '""]');
  if (!row) {
    const link = document.querySelector('a[href*=""/track/' + esc + '""]');
    if (link) row = link.closest('[data-test=""tracklist-row""], [role=""row""], tr') || link.parentElement;
  }
  return row;
}
function findRowPlayBtn(row){
  if (!row) return null;
  return row.querySelector('[data-test=""play-button""], button[data-test*=""play""], [role=""button""][data-test*=""play""]');
}
let curGen = 0, targetId = '', sawTarget = false, clickedGen = -1, endedGen = -1, loggedCtxGen = -1, hardNavGen = -1, pendingSeekSec = 0, loadTimer = null;
window.__tidalLoad = function(trackId, seekMs, gen, albumId){
  curGen = gen; targetId = String(trackId || ''); sawTarget = false; clickedGen = -1; endedGen = -1; loggedCtxGen = -1;
  pendingSeekSec = Math.max(0, (seekMs || 0) / 1000);
  if (loadTimer) { clearInterval(loadTimer); loadTimer = null; }
  pauseAllMedia();
  const existingRow = findTrackRow(targetId);
  const desiredPath = '/track/' + encodeURIComponent(targetId);
  if (!existingRow && location.pathname !== desiredPath && !location.pathname.endsWith('/track/' + targetId)) {
    try { history.pushState({}, '', desiredPath); window.dispatchEvent(new PopStateEvent('popstate', { state: {} })); } catch(_) {}
  }
  const startAt = Date.now();
  let dblRetryAt = 0;
  loadTimer = setInterval(() => {
    if (gen !== curGen) { clearInterval(loadTimer); loadTimer = null; return; }
    const elapsed = Date.now() - startAt;
    const st = findStore();
    const pb = st && st.getState() && st.getState().playbackControls;
    const curProd = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';
    const curPb = pb ? String(pb.playbackState || '') : '';
    if (curProd === targetId && (curPb === 'PLAYING' || curPb === 'STALLED')) {
      sawTarget = true; clearInterval(loadTimer); loadTimer = null; return;
    }
    const row = findTrackRow(targetId);
    if (row) {
      if (clickedGen !== gen) {
        clickedGen = gen;
        try { row.scrollIntoView({ block: 'center' }); } catch(_) {}
        const btn = findRowPlayBtn(row);
        if (btn) btn.click(); else row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
        dblRetryAt = Date.now() + 1800;
      } else if (dblRetryAt > 0 && Date.now() > dblRetryAt && !sawTarget) {
        dblRetryAt = 0;
        row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
        const btn = findRowPlayBtn(row); if (btn) btn.click();
      }
    } else if (elapsed > 4500 && hardNavGen !== gen && location.pathname.indexOf(targetId) < 0) {
      hardNavGen = gen;
      const base = location.origin || 'https://tidal.com';
      const fbUrl = albumId ? (base + '/album/' + encodeURIComponent(albumId) + '/track/' + encodeURIComponent(targetId)) : (base + '/track/' + encodeURIComponent(targetId));
      clearInterval(loadTimer); loadTimer = null; location.href = fbUrl; return;
    }
    if (elapsed > 14000) {
      clearInterval(loadTimer); loadTimer = null;
      if (!sawTarget) __post({ type:'error', message:'tidal.com에서 트랙을 찾지 못했어요' });
    }
  }, 250);
};
window.__tidalCmd = function(cmd, arg){
  if (cmd === 'play') {
    if (!dispatchRedux('playbackControls/PLAY')) {
      const b = document.querySelector('[data-test=""play""]');
      if (b) b.click(); else { const me = getActivePlayer(); if (me) me.play().catch(()=>{}); }
    }
  } else if (cmd === 'pause') {
    pauseAllMedia();
  } else if (cmd === 'seek') {
    const sec = Math.max(0, (arg || 0) / 1000);
    if (!dispatchRedux('playbackControls/SEEK', sec)) { const me = getActivePlayer(); if (me) me.currentTime = sec; }
  } else if (cmd === 'vol') {
    const v = Math.max(0, Math.min(1, Number(arg || 0)));
    dispatchRedux('playbackControls/SET_VOLUME', { volume: Math.round(v * 100) });
    allPlayers().forEach(p => { try { p.volume = v; } catch(_) {} });
  }
};
setInterval(() => {
  try { if (navigator.mediaSession) { navigator.mediaSession.metadata = null; navigator.mediaSession.playbackState = 'none'; } } catch(_) {}
  if (curGen <= 0 || !targetId) return;
  try {
    const st = findStore();
    const pb = st && st.getState() && st.getState().playbackControls;
    const prodId = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';
    const pbState = pb ? String(pb.playbackState || '') : '';
    const ctx = pb && pb.playbackContext;
    const me = getActivePlayer();
    if (me && me.muted) me.muted = false;
    if (!sawTarget) {
      if (prodId && prodId === targetId) sawTarget = true;
      else if (!prodId && clickedGen === curGen && me && !me.paused && me.readyState >= 2 && me.currentTime > 0.1) sawTarget = true;
    }
    if (!sawTarget) return;
    if (pendingSeekSec > 0.5 && me && me.readyState >= 2) {
      const s = pendingSeekSec; pendingSeekSec = 0; window.__tidalCmd('seek', s * 1000);
    }
    const durSec = (ctx && ctx.actualDuration > 0) ? ctx.actualDuration : (me && Number.isFinite(me.duration) ? me.duration : 0);
    const durMs = durSec > 0 ? Math.round(durSec * 1000) : 0;
    const posMs = me && Number.isFinite(me.currentTime) ? Math.round(me.currentTime * 1000) : 0;
    if (loggedCtxGen !== curGen && durMs > 0) {
      loggedCtxGen = curGen;
      const aq = ctx && ctx.actualAudioQuality ? String(ctx.actualAudioQuality) : '';
      if (aq) __post({ type:'quality', quality: aq });
    }
    if (endedGen !== curGen) {
      if (prodId && prodId !== targetId) {
        endedGen = curGen; pauseAllMedia(); __post({ type:'ended', gen: curGen }); return;
      }
      if (me && (me.ended || (durMs > 15000 && posMs >= durMs - 700))) {
        endedGen = curGen; pauseAllMedia(); __post({ type:'ended', gen: curGen }); return;
      }
    }
    const playing = pbState ? (pbState === 'PLAYING') : (!!me && !me.paused && !me.ended && me.readyState >= 2);
    __post({ type:'state', gen: curGen, playing: playing, posMs: posMs, durMs: durMs });
  } catch(_) {}
}, 500);
__post({ type:'ready' });
})();";

        const string DETECT_TIDAL_QUALITY_JS = @"(function(){
try {
  const norm = (s) => {
    const u = String(s || '').toUpperCase();
    if (u.includes('HI_RES') || u.includes('HIRES') || u.includes('24-BIT') || u.includes('MAX')) return 'HI_RES_LOSSLESS';
    if (u.includes('LOSSLESS') || u.includes('16-BIT') || u.includes('FLAC')) return 'LOSSLESS';
    if (u.includes('LOW') || u.includes('96')) return 'LOW';
    if (u.includes('HIGH') || u.includes('320')) return 'HIGH';
    return '';
  };
  const els = document.body ? document.body.querySelectorAll('*') : [];
  for (let i = 0; i < els.length && i < 400; i++) {
    const fk = Object.keys(els[i]).find(k => k.startsWith('__reactFiber'));
    if (!fk) continue;
    let f = els[i][fk];
    while (f) {
      const st = f.memoizedProps && f.memoizedProps.store;
      if (st && typeof st.getState === 'function') {
        const s = st.getState();
        const cand = JSON.stringify(s.settings || s.userSettings || s.playbackControls || '');
        if (/HI_RES_LOSSLESS|HI_RES/i.test(cand)) return 'HI_RES_LOSSLESS';
        if (/""LOSSLESS""/i.test(cand)) return 'LOSSLESS';
        if (/""HIGH""/i.test(cand)) return 'HIGH';
        if (/""LOW""/i.test(cand)) return 'LOW';
        break;
      }
      f = f.return;
    }
  }
  const checked = document.querySelectorAll('input[type=""radio""]:checked, [role=""radio""][aria-checked=""true""], button[aria-pressed=""true""]');
  for (let i = 0; i < checked.length; i++) {
    const el = checked[i];
    const box = el.closest('label, [role=""radio""], li, div') || el;
    const q = norm((el.value || '') + ' ' + (box.innerText || ''));
    if (q) return q;
  }
  for (let i = 0; i < localStorage.length; i++) {
    const k = localStorage.key(i) || '';
    if (!/qual|audio|stream/i.test(k)) continue;
    const v = localStorage.getItem(k) || '';
    if (/HI_RES_LOSSLESS|HI_RES/i.test(v)) return 'HI_RES_LOSSLESS';
    if (/LOSSLESS/i.test(v)) return 'LOSSLESS';
    if (/HIGH/i.test(v)) return 'HIGH';
    if (/LOW/i.test(v)) return 'LOW';
  }
} catch(_) {}
return '';
})()";

        async Task EnsureTidalWeb(bool wantWebMode)
        {
            if (tidalWeb != null && tidalWeb.CoreWebView2 != null && tidalWebMode == wantWebMode) return;
            await wvInitLock.WaitAsync();
            try
            {
                if (tidalWeb != null && tidalWeb.CoreWebView2 != null && tidalWebMode == wantWebMode) return;
                if (tidalWeb != null)
                {
                    Controls.Remove(tidalWeb);
                    try { tidalWeb.Dispose(); } catch { }
                    tidalWeb = null;
                }
                if (env == null) return;
                tidalWebMode = wantWebMode;
                tidalBridgeNonce = NewNonce();
                Size sz = wantWebMode ? new Size(1024, 720) : new Size(320, 180);
                Point loc = wantWebMode ? new Point(-2000, -2000) : new Point(-400, -400);
                tidalWeb = new WebView2 { Location = loc, Size = sz, Visible = true, TabStop = false };
                Controls.Add(tidalWeb);
                tidalWeb.SendToBack();
                await tidalWeb.EnsureCoreWebView2Async(env);
            }
            finally { wvInitLock.Release(); }

            CoreWebView2 core = tidalWeb.CoreWebView2;
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.IsWebMessageEnabled = true;

            core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e)
            {
                Uri pu;
                if (Uri.TryCreate(e.Uri, UriKind.Absolute, out pu) && pu.Scheme == "https")
                {
                    string h = (pu.Host ?? "").ToLowerInvariant();
                    if (!IsSensitivePermission(e.PermissionKind)
                        && (h == "prism.local" || IsHostMatch(h, "tidal.com") || h == "cdn.jsdelivr.net" || h == "esm.sh" || h == "unpkg.com"))
                    {
                        e.State = CoreWebView2PermissionState.Allow;
                        return;
                    }
                }
                e.State = CoreWebView2PermissionState.Deny;
            };

            if (wantWebMode)
            {
                core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
                {
                    Uri nu;
                    if (!Uri.TryCreate(e.Uri ?? "", UriKind.Absolute, out nu) || nu.Scheme != "https" || !IsHostMatch(nu.Host ?? "", "tidal.com"))
                        e.Cancel = true;
                };
                core.NavigationCompleted += async delegate
                {
                    try
                    {
                        string src = core.Source ?? "";
                        if (src.StartsWith("https://tidal.com/", StringComparison.OrdinalIgnoreCase)
                            || src.StartsWith("https://listen.tidal.com/", StringComparison.OrdinalIgnoreCase))
                        {
                            await core.ExecuteScriptAsync(TIDAL_WEB_BRIDGE_JS.Replace("__PRISM_TIDAL_NONCE__", tidalBridgeNonce));
                        }
                    }
                    catch { }
                };
                core.WebMessageReceived += delegate(object s, CoreWebView2WebMessageReceivedEventArgs e)
                {
                    string src = e.Source ?? "";
                    if (!src.StartsWith("https://tidal.com/", StringComparison.OrdinalIgnoreCase)
                        && !src.StartsWith("https://listen.tidal.com/", StringComparison.OrdinalIgnoreCase)) return;
                    try
                    {
                        Dictionary<string, object> msg = Json.Parse(e.TryGetWebMessageAsString());
                        if (!ConstantTimeEquals(Json.Str(msg, "nonce"), tidalBridgeNonce)) return;
                        msg.Remove("nonce");
                        EmitEvent("tidal.sdk", msg);
                    }
                    catch { }
                };
                core.Navigate("https://tidal.com/");
                return;
            }

            string tidalHtml = "<!doctype html><html><head><meta charset='utf-8'><title>프리즘 TIDAL</title>"
                + "<script>try{Object.defineProperty(navigator,'mediaSession',{configurable:true,get:function(){return {metadata:null,playbackState:'none',setActionHandler:function(){},setPositionState:function(){}};}});}catch(e){}</script>"
                + "<script type='module'>\n"
                + "const __N = '" + tidalBridgeNonce + "';\n"
                + "function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }\n"
                + "let playerMod = null; let ready = false; let curGen = 0; let endedGen = -1; let previewGen = -1; let curDurMs = 0;\n"
                + "let credWaiters = [];\n"
                + "window.__resolveTidalCreds = function(c){ const list = credWaiters.splice(0, credWaiters.length); list.forEach(fn => { try{ fn(c); }catch(_){} }); };\n"
                + "function requestCreds(){ return new Promise(resolve => { credWaiters.push(resolve); __post({ type: 'needCreds' }); }); }\n"
                + "async function boot(){\n"
                + "  try {\n"
                + "    const urls = ['https://cdn.jsdelivr.net/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://unpkg.com/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://esm.sh/@tidal-music/player@" + TIDAL_SDK_VER + "'];\n"
                + "    let lastErr = null;\n"
                + "    for (const u of urls) { try { playerMod = await import(u); if (playerMod) break; } catch(e) { lastErr = e; } }\n"
                + "    if (!playerMod) throw (lastErr || new Error('TIDAL SDK unavailable'));\n"
                + "    const initCreds = await requestCreds();\n"
                + "    const credProvider = { bus: () => ({ unsubscribe: () => {} }), getCredentials: async () => {\n"
                + "      const c = await requestCreds();\n"
                + "      return { clientId: (c&&c.clientId)||'', token: (c&&c.token)||'', userId: (c&&c.userId)||'', expires: (c&&c.expires)||(Date.now()+3600000), requestedScopes: ((c&&c.scopes)||'').split(' ').filter(Boolean) };\n"
                + "    }};\n"
                + "    if (playerMod.setCredentialsProvider) playerMod.setCredentialsProvider(credProvider);\n"
                + "    if (playerMod.setEventSender) playerMod.setEventSender({ sendEvent: async () => {} });\n"
                + "    if (playerMod.setStreamingWifiAudioQuality) playerMod.setStreamingWifiAudioQuality((initCreds && initCreds.quality) || '" + tidalQuality + "');\n"
                + "    if (playerMod.setVolumeLevel) playerMod.setVolumeLevel(1.0);\n"
                + "    if (playerMod.events) {\n"
                + "      const onEv = (n, fn) => { try{ playerMod.events.addEventListener(n, fn); }catch(e){ try{ playerMod.events.on(n, fn); }catch(_){} } };\n"
                + "      onEv('ended', () => { if (endedGen !== curGen) { endedGen = curGen; __post({ type:'ended', gen:curGen }); } });\n"
                + "      onEv('media-product-transition', (ev) => { try{ const pc = ev && ev.detail && ev.detail.playbackContext; const d = pc && pc.actualDuration; if (d > 0) curDurMs = Math.round(d*1000); if (pc && pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) { previewGen = curGen; __post({ type:'preview' }); } }catch(_){} });\n"
                + "      onEv('playback-state-change', () => pushState());\n"
                + "      onEv('error', (ev) => { try{ const m = ev && ev.detail && (ev.detail.message || ev.detail.errorCode); if (m) __post({ type:'error', message:String(m) }); }catch(_){} });\n"
                + "    }\n"
                + "    ready = true; __post({ type:'ready' }); setInterval(pushState, 600);\n"
                + "  } catch(err) { __post({ type:'error', message: String(err && err.message || err) }); }\n"
                + "}\n"
                + "function pushState(){ if(!ready||!playerMod) return; try{ const st = playerMod.getPlaybackState ? playerMod.getPlaybackState() : 'IDLE'; const pos = playerMod.getAssetPosition ? playerMod.getAssetPosition() : 0; __post({ type:'state', gen:curGen, playing: st==='PLAYING', posMs: Math.round((pos||0)*1000), durMs: curDurMs }); }catch(_){} }\n"
                + "window.__tidalLoad = async function(id, seekMs, gen){ curGen=gen; endedGen=-1; previewGen=-1; curDurMs=0; if(!ready||!playerMod){ __post({type:'error',message:'SDK not ready'}); return; } try{ await playerMod.load({ productId:String(id), productType:'track', sourceId:'', sourceType:'' }, Math.max(0,(seekMs||0)/1000)); const pc = playerMod.getPlaybackContext ? playerMod.getPlaybackContext() : null; if (pc && pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) { previewGen = curGen; __post({ type:'preview' }); } await playerMod.play(); pushState(); }catch(e){ __post({type:'error',message:String(e&&e.message||e)}); } };\n"
                + "window.__tidalCmd = function(cmd, arg, str){ if(!playerMod) return; try{ if(cmd==='play') playerMod.play(); else if(cmd==='pause') playerMod.pause(); else if(cmd==='seek') playerMod.seek(Math.max(0,(arg||0)/1000)); else if(cmd==='vol' && playerMod.setVolumeLevel) playerMod.setVolumeLevel(Math.max(0,Math.min(1,arg))); else if(cmd==='quality' && str && playerMod.setStreamingWifiAudioQuality) playerMod.setStreamingWifiAudioQuality(String(str)); }catch(_){} };\n"
                + "boot();\n"
                + "</script></head><body></body></html>";

            core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
            {
                string u = e.Uri ?? "";
                if (!u.StartsWith("https://prism.local/__tidal_sdk.html", StringComparison.OrdinalIgnoreCase)) e.Cancel = true;
            };
            core.AddWebResourceRequestedFilter("https://prism.local/__tidal_sdk.html*", CoreWebView2WebResourceContext.Document);
            core.AddWebResourceRequestedFilter("https://cdn.jsdelivr.net/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("https://esm.sh/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("https://unpkg.com/*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += delegate(object s, CoreWebView2WebResourceRequestedEventArgs e)
            {
                if (e.Request.Uri.StartsWith("https://prism.local/__tidal_sdk.html", StringComparison.OrdinalIgnoreCase))
                {
                    MemoryStream ms = new MemoryStream(Encoding.UTF8.GetBytes(tidalHtml));
                    e.Response = env.CreateWebResourceResponse(ms, 200, "OK", "Content-Type: text/html; charset=utf-8");
                    return;
                }
                Uri ru;
                if (Uri.TryCreate(e.Request.Uri, UriKind.Absolute, out ru))
                {
                    string h = (ru.Host ?? "").ToLowerInvariant();
                    string p = ru.AbsolutePath ?? "";
                    bool ok = true;
                    if (h == "cdn.jsdelivr.net")
                    {
                        ok = p.StartsWith("/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/", StringComparison.Ordinal);
                    }
                    else if (h == "esm.sh")
                    {
                        ok = p == "/@tidal-music/player@" + TIDAL_SDK_VER
                            || p.StartsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/", StringComparison.Ordinal)
                            || (p.StartsWith("/@tidal-music/", StringComparison.Ordinal) && p.Contains("@"))
                            || (p.StartsWith("/v", StringComparison.Ordinal) && p.Contains("/@tidal-music/"))
                            || p.StartsWith("/node/", StringComparison.Ordinal);
                    }
                    else if (h == "unpkg.com")
                    {
                        ok = p.StartsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/", StringComparison.Ordinal);
                    }
                    if (!ok) e.Response = env.CreateWebResourceResponse(new MemoryStream(new byte[0]), 403, "Forbidden", "");
                }
            };

            core.WebMessageReceived += delegate(object s, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (e.Source == null || !e.Source.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase)) return;
                try
                {
                    Dictionary<string, object> msg = Json.Parse(e.TryGetWebMessageAsString());
                    if (!ConstantTimeEquals(Json.Str(msg, "nonce"), tidalBridgeNonce)) return;
                    msg.Remove("nonce");
                    EmitEvent("tidal.sdk", msg);
                }
                catch { }
            };

            core.Navigate("https://prism.local/__tidal_sdk.html");
        }

        // ------------------------------------------------------------------ In-App TIDAL WebView2 Dialog (Login / Settings / Dashboard / OAuth)
        void OpenTidalDialog(string mode, string url, string title)
        {
            Form dlg = new Form();
            dlg.Text = string.IsNullOrEmpty(title) ? "TIDAL" : title;
            dlg.Size = new Size(980, 740);
            dlg.StartPosition = FormStartPosition.CenterParent;
            dlg.Icon = Icon;

            WebView2 wv = new WebView2 { Dock = DockStyle.Fill };
            bool done = false;

            if (mode == "webLogin" || mode == "webSettings")
            {
                Panel topBar = new Panel { Dock = DockStyle.Top, Height = 44, BackColor = Color.FromArgb(24, 24, 28) };
                Button saveBtn = new Button
                {
                    Text = mode == "webLogin" ? "로그인 완료" : "저장",
                    Dock = DockStyle.Right,
                    Width = 110,
                    FlatStyle = FlatStyle.Flat,
                    ForeColor = Color.White,
                    BackColor = Color.FromArgb(224, 48, 72)
                };
                saveBtn.FlatAppearance.BorderSize = 0;
                saveBtn.Click += async delegate
                {
                    if (done) return;
                    done = true;
                    string detected = "";
                    if (mode == "webSettings" && wv.CoreWebView2 != null)
                    {
                        try
                        {
                            string raw = await wv.CoreWebView2.ExecuteScriptAsync(DETECT_TIDAL_QUALITY_JS);
                            detected = (raw ?? "").Trim().Trim('"');
                        }
                        catch { }
                    }
                    EmitEvent("tidal.webDialogDone", new Dictionary<string, object> { { "mode", mode }, { "quality", detected } });
                    dlg.Close();
                };
                topBar.Controls.Add(saveBtn);
                dlg.Controls.Add(wv);
                dlg.Controls.Add(topBar);
            }
            else
            {
                dlg.Controls.Add(wv);
            }

            dlg.Shown += async delegate
            {
                try
                {
                    await wv.EnsureCoreWebView2Async(env);
                    CoreWebView2 core = wv.CoreWebView2;
                    core.Settings.AreDevToolsEnabled = false;
                    core.Settings.AreHostObjectsAllowed = false;
                    core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e)
                    {
                        if (IsSensitivePermission(e.PermissionKind)) e.State = CoreWebView2PermissionState.Deny;
                    };
                    core.NavigationCompleted += async delegate
                    {
                        if (done) return;
                        try
                        {
                            string src = core.Source ?? "";
                            if (mode == "oauth" && src.StartsWith("http://127.0.0.1:", StringComparison.OrdinalIgnoreCase) && src.Contains("/tidal-callback"))
                            {
                                done = true;
                                await Task.Delay(400);
                                if (!dlg.IsDisposed) dlg.Close();
                                return;
                            }
                            if (mode == "webLogin" && (src.StartsWith("https://tidal.com/", StringComparison.OrdinalIgnoreCase) || src.StartsWith("https://listen.tidal.com/", StringComparison.OrdinalIgnoreCase)))
                            {
                                await Task.Delay(800);
                                if (done || dlg.IsDisposed) return;
                                string res = await core.ExecuteScriptAsync("(function(){try{return !!(document.querySelector('[data-test^=\"profile-image-button\"],[data-test^=\"header-profile-menu-button\"],#footerPlayer')&&!document.querySelector('a[href*=\"login.tidal.com\"]'));}catch(e){return false;}})()");
                                if (res == "true")
                                {
                                    done = true;
                                    EmitEvent("tidal.webDialogDone", new Dictionary<string, object> { { "mode", "webLogin" }, { "quality", "" } });
                                    dlg.Close();
                                }
                            }
                        }
                        catch { }
                    };
                    core.Navigate(url);
                }
                catch { }
            };
            dlg.FormClosed += delegate { try { wv.Dispose(); } catch { } };
            dlg.Show(this);
        }

        // ------------------------------------------------------------------ Hidden YouTube Music Official HTML5 WebView2
        const string YTM_BRIDGE_JS = @"(function(){
if(window.__prismYtmHooked) return;
window.__prismYtmHooked = true;
// Prism: neutralize the site leave-page guard so host-driven navigation (track change / stop / logout) never triggers a Chromium leave-site dialog. Runs at document start, before page scripts.
try {
  var __prismAddEL = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (t, h, o) {
    try { if (t === 'beforeunload' || t === 'unload') return; } catch (e0) {}
    return __prismAddEL.call(this, t, h, o);
  };
  try {
    Object.defineProperty(window, 'onbeforeunload', {
      configurable: true, enumerable: true,
      get: function () { return null; },
      set: function () {}
    });
  } catch (e1) {}
} catch (e) {}
window.__pNonce = '__PRISM_YTM_NONCE__';
function __post(o){ try{ o.nonce=window.__pNonce; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }
window.__pTarget = ''; window.__pGen = 0; window.__pWant = false; window.__pSeek = 0; window.__pVid = '';
window.__pSawTarget = false; window.__pSwitchUntil = 0; window.__pSyncAt = 0; window.__pNudgeLeft = 0;
window.__pAdBlock = __PRISM_YTM_ADBLOCK__; window.__pVol = 1.0; window.__pEndedGen = -1; window.__pErrGen = -1;
(function(){
 if(window.__prismPrune)return; window.__prismPrune=1;
 var K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];
 function on(){return !!(window.__pAdBlock||window.__prismAdBlock);}
 function prune(o){
  if(!o||typeof o!=='object')return o;
  for(var i=0;i<K.length;i++){if(K[i] in o){try{delete o[K[i]];}catch(e){}}}
  if(o.playerResponse)prune(o.playerResponse);
  return o;
 }
 window.__prismPruneAds=prune;
 var of=window.fetch;
 if(of){window.fetch=function(input,init){
  var url='';try{url=(input&&input.url)||String(input||'');}catch(e){}
  var pr=of.apply(this,arguments);
  if(url.indexOf('/youtubei/v1/player')<0)return pr;
  return pr.then(function(r){
   if(!on()||!r||!r.ok)return r;
   return r.clone().text().then(function(t){
    try{var j=JSON.parse(t);var had=false;for(var i=0;i<K.length;i++)if(K[i] in j)had=true;
     if(!had)return r;prune(j);
     return new Response(JSON.stringify(j),{status:r.status,statusText:r.statusText,headers:r.headers});
    }catch(e){return r;}
   },function(){return r;});
  });
 };}
 var ip;try{Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return ip;},set:function(v){ip=on()?prune(v):v;}});}catch(e){}
})();
window.__pNavAt = 0; window.__pQualGen = -1; window.__pBootAt = Date.now(); window.__pFbGen = -1;
function getP(){ return document.getElementById('movie_player') || document.querySelector('.html5-video-player'); }
function getV(){ return document.querySelector('video.html5-main-video') || document.querySelector('video'); }
function isVisEl(el){ if(!el || el.offsetParent === null) return false; try{ var r = el.getBoundingClientRect(); return r.width > 1 && r.height > 1; }catch(e){ return false; } }
function getCurVid(p){
  var cv = '';
  try { if(p && p.getVideoData) cv = (p.getVideoData() && p.getVideoData().video_id) || ''; } catch(e){}
  if(cv) return cv;
  try {
    var u = new URL(location.href);
    if(u.pathname === '/watch' || u.pathname === '/embed/') return u.searchParams.get('v') || '';
  } catch(e){}
  return '';
}
function getPlayError(){
  try {
    if(location.pathname.indexOf('music_premium') >= 0 || location.pathname.indexOf('/premium') === 0) return 'YouTube Music Premium required';
    var er = document.querySelector('.ytp-error-content-wrap-reason,.ytp-error-content-wrap-subreason,.ytm-playability-error-supported-renderers,yt-player-error-message-renderer #reason');
    if(er && er.textContent && er.textContent.trim().length > 3) return er.textContent.trim();
    if(window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.playabilityStatus){
      var ps = window.ytInitialPlayerResponse.playabilityStatus;
      if(ps.status && ps.status !== 'OK') return ps.reason || ps.status || '';
    }
  } catch(e){}
  return '';
}
function isUnsupportedYtm(){
  try {
    if(location.hostname !== 'music.youtube.com') return false;
    if(document.querySelector('a[href*=""google.com/chrome""]')) return true;
    var txt = (document.body && document.body.innerText) || '';
    return txt.indexOf('최적화되지 않았') >= 0 || txt.indexOf('not optimized') >= 0 || txt.indexOf('unsupported browser') >= 0;
  } catch(e){ return false; }
}
function isAd(){
  var p = getP();
  if(p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) return true;
  var mp = document.querySelector('.html5-video-player');
  if(mp && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting'))) return true;
  var ov = document.querySelector('.ytp-ad-player-overlay,.ytp-ad-player-overlay-layout');
  if(isVisEl(ov) && ((ov.textContent && ov.textContent.trim().length > 0) || ov.querySelector('button,a'))) return true;
  if(document.querySelector('ytmusic-player-bar[is-advertisement]')){
    var cur = ''; try { if(p && p.getVideoData) cur = (p.getVideoData() && p.getVideoData().video_id) || ''; } catch(e){}
    if(cur && window.__pTarget && cur !== window.__pTarget) return true;
  }
  return false;
}
function tryClickSkip(){
  try {
    var sels = '.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button,button[id^=""skip-button""],.ytp-skip-ad-button__text';
    var list = document.querySelectorAll(sels);
    for(var i = 0; i < list.length; i++){
      var sb = list[i]; if(!sb || sb.disabled) continue;
      var cs = window.getComputedStyle ? getComputedStyle(sb) : null;
      if(cs && (cs.display === 'none' || cs.visibility === 'hidden')) continue;
      var btn = sb.closest('button') || sb;
      if(btn && !btn.disabled) btn.click();
    }
    var cb = document.querySelector('.ytp-ad-overlay-close-button');
    if(cb && cb.offsetParent !== null) cb.click();
  } catch(e){}
}
function enforceAdMute(p, v){
  if(!window.__pAdBlock || !isAd()) return false;
  window.__pWasAd = true;
  try { if(v) v.muted = true; if(p && p.mute) p.mute(); } catch(e){}
  tryClickSkip();
  try {
    var now = Date.now();
    var mp = document.querySelector('.html5-video-player');
    var mpAd = !!((p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) || (mp && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting'))));
    if(mpAd && v){
      try { if(v.playbackRate !== 16) v.playbackRate = 16; } catch(e){}
      if(v.readyState >= 1 && isFinite(v.duration) && v.duration > 0.5 && v.duration < 86400 && isFinite(v.currentTime) && v.currentTime < v.duration - 0.25 && now - (window.__pLastAdSeek || 0) > 450){
        window.__pLastAdSeek = now;
        v.currentTime = Math.max(v.currentTime, v.duration - 0.15);
        tryClickSkip();
      }
    }
  } catch(e){}
  return true;
}
function suppressMS(){
  try {
    if('mediaSession' in navigator && (navigator.mediaSession.metadata !== null || navigator.mediaSession.playbackState !== 'none')){
      navigator.mediaSession.metadata = null;
      navigator.mediaSession.playbackState = 'none';
    }
  } catch(e){}
}
function fireEnded(){
  if(window.__pGen <= 0 || window.__pEndedGen === window.__pGen) return;
  window.__pEndedGen = window.__pGen;
  window.__pWant = false;
  var p = getP(), v = getV();
  try { if(p && p.pauseVideo) p.pauseVideo(); if(v) v.pause(); } catch(e){}
  __post({ type: 'ended', gen: window.__pGen });
}
function hookV(v){
  if(!v || v.__pEvHooked) return;
  v.__pEvHooked = true;
  var onEv = function(){ enforceAdMute(getP(), v); };
  v.addEventListener('play', function(){ onEv(); if(window.__pSchedule) window.__pSchedule(60); });
  v.addEventListener('playing', function(){ onEv(); if(window.__pSchedule) window.__pSchedule(60); });
  v.addEventListener('volumechange', onEv);
  v.addEventListener('loadedmetadata', onEv);
  v.addEventListener('durationchange', onEv);
  v.addEventListener('timeupdate', onEv);
  v.addEventListener('ended', function(){
    if(!isAd() && window.__pSawTarget && isFinite(v.duration) && v.duration > 5) fireEnded();
  });
}
function ensureObs(){
  if(window.__pObs || typeof MutationObserver !== 'function' || !document.documentElement) return;
  try {
    window.__pObs = new MutationObserver(function(){
      if(!window.__pAdBlock) return;
      var v = getV();
      if(v) hookV(v);
      if(!window.__pWant && (!v || v.paused)) return;
      enforceAdMute(getP(), v);
    });
    window.__pObs.observe(document.documentElement, { attributes: true, attributeFilter: ['class'], childList: true, subtree: true });
  } catch(e){}
}
ensureObs();
document.addEventListener('DOMContentLoaded', ensureObs);
function preferHighAudio(p){
  try {
    if(!p || window.__pQualGen === window.__pGen) return;
    var q = p.getPlaybackQuality ? p.getPlaybackQuality() : '';
    if(q === 'tiny' || q === 'small' || q === 'medium'){
      window.__pQualGen = window.__pGen;
      if(p.setPlaybackQualityRange) p.setPlaybackQualityRange('hd720', 'hd1080');
      else if(p.setPlaybackQuality) p.setPlaybackQuality('hd720');
    } else if(q) {
      window.__pQualGen = window.__pGen;
    }
  } catch(e){}
}
window.__pSync = function(vid, seekSec, gen, want, adBlock, vol, isSpaLoading){
  var gNum = gen || 0;
  var sameTrack = !!(vid && window.__pTarget === vid && window.__pGen === gNum);
  window.__pTarget = vid || '';
  window.__pGen = gNum;
  window.__pWant = !!want;
  if (typeof adBlock !== 'undefined') window.__pAdBlock = !!adBlock;
  if (typeof vol === 'number' && isFinite(vol)) window.__pVol = Math.max(0, Math.min(1, vol));
  if (!sameTrack) {
    window.__pSeek = seekSec || 0;
    window.__pSawTarget = false;
    window.__pEndedGen = -1;
    window.__pErrGen = -1;
    window.__pQualGen = -1;
    window.__pFbGen = -1;
    window.__pLastStateKey = '';
    window.__pNavAt = Date.now();
    window.__pSwitchUntil = Date.now() + 3500;
    window.__pNudgeLeft = want ? 24 : 0;
  } else if (want) {
    window.__pNudgeLeft = Math.max(window.__pNudgeLeft || 0, 12);
  }
  window.__pVid = vid || '';
  window.__pSyncAt = Date.now();
  var p = getP(), v = getV();
  var curV = getCurVid(p);
  var staleDoc = !isSpaLoading && !!(curV && vid && curV !== vid);
  ensureObs();
  if(v) hookV(v);
  var adMuted = enforceAdMute(p, v);
  if(p){
    if(!adMuted){
      try { if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol > 0 && p.unMute) p.unMute(); else if(window.__pVol === 0 && p.mute) p.mute(); } catch(e){}
    }
    if(want && !staleDoc && !isSpaLoading){ try{ if(p.playVideo) p.playVideo(); if(!adMuted) preferHighAudio(p); }catch(e){} }
    else if(!want || staleDoc){ try{ if(p.pauseVideo) p.pauseVideo(); }catch(e){} }
  }
  if(v){
    if(!adMuted){
      try { v.volume = window.__pVol; v.muted = (window.__pVol === 0); } catch(e){}
      if(window.__pSeek > 0 && !staleDoc && !isSpaLoading && isFinite(v.duration) && v.duration > window.__pSeek) {
        try{ if(p && p.seekTo) p.seekTo(window.__pSeek, true); v.currentTime = window.__pSeek; window.__pSeek = 0; }catch(e){}
      }
    }
    if(want && !staleDoc && !isSpaLoading) { try{ v.play().catch(function(){}); }catch(e){} if(window.__pSchedule) window.__pSchedule(80); }
    else if(!want || staleDoc) { try{ v.pause(); }catch(e){} }
  }
};
window.__pLoad = function(vid, seekSec, gen, adBlock, vol){
  var p = getP(), v = getV();
  if(location.hostname === 'music.youtube.com'){
    if(getCurVid(p) === vid && v && v.readyState >= 1){
      window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
      try { if(seekSec > 0 && isFinite(v.duration) && v.duration > seekSec){ if(p && p.seekTo) p.seekTo(seekSec, true); v.currentTime = seekSec; window.__pSeek = 0; } } catch(e){}
      try { if(p && p.playVideo) p.playVideo(); v.play().catch(function(){}); } catch(e){}
      if(window.__pSchedule) window.__pSchedule(80);
      return 'SPA';
    }
    window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
    return 'NEED_NAV';
  }
  if(p && typeof p.loadVideoById === 'function'){
    try {
      window.__pSync(vid, seekSec, gen, true, adBlock, vol, true);
      p.loadVideoById({ videoId: vid, startSeconds: seekSec || 0, suggestedQuality: 'hd720' });
      if(!enforceAdMute(p, v)){
        if(window.__pVol > 0 && p.unMute) p.unMute();
        if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100));
        preferHighAudio(p);
      }
      if(p.playVideo) p.playVideo();
      if(window.__pSchedule) window.__pSchedule(80);
      return 'SPA';
    } catch(e){}
  }
  window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
  return 'NEED_NAV';
};
window.__pCmd = function(cmd, arg){
  var p = getP(), v = getV();
  if(cmd === 'vol'){
    window.__pVol = Math.max(0, Math.min(1, arg));
    if(enforceAdMute(p, v)) return;
    if(p){ try{ if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol === 0 && p.mute) p.mute(); else if(window.__pVol > 0 && p.unMute) p.unMute(); }catch(e){} }
    if(v){ try{ v.volume = window.__pVol; v.muted = (window.__pVol === 0); }catch(e){} }
    return;
  }
  if(cmd === 'adblock'){
    window.__pAdBlock = !!arg;
    if(isAd()){
      if(window.__pAdBlock){ enforceAdMute(p, v); }
      else {
        window.__pWasAd = false;
        try{ if(v){ v.playbackRate = 1; v.muted = (window.__pVol === 0); v.volume = window.__pVol; } }catch(e){}
        if(p){ try{ if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol > 0 && p.unMute) p.unMute(); }catch(e){} }
      }
    }
    return;
  }
  if(cmd === 'play'){
    window.__pWant = true;
    window.__pNudgeLeft = 12;
    var adMuted = enforceAdMute(p, v);
    if(p){ try{ if(!adMuted && p.unMute && window.__pVol > 0) p.unMute(); if(!adMuted && p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(p.playVideo) p.playVideo(); }catch(e){} }
    if(v){ try{ if(!adMuted){ v.muted = (window.__pVol === 0); v.volume = window.__pVol; } v.play().catch(function(){}); }catch(e){} }
    if(window.__pSchedule) window.__pSchedule(80);
  } else if(cmd === 'pause'){
    window.__pWant = false;
    window.__pNudgeLeft = 0;
    if(p){ try{ if(p.pauseVideo) p.pauseVideo(); }catch(e){} }
    if(v){ try{ v.pause(); }catch(e){} }
  } else if(cmd === 'seek'){
    var sec = Math.max(0, arg / 1000);
    window.__pSeek = 0;
    window.__pSeekGuardUntil = Date.now() + 950;
    if(p && p.seekTo){ try{ p.seekTo(sec, true); }catch(e){} }
    if(v){ try{ v.currentTime = isFinite(v.duration) && v.duration > 0 ? Math.min(sec, Math.max(0, v.duration - 0.4)) : sec; }catch(e){} }
  } else if(cmd === 'skipAd'){
    tryClickSkip();
  }
};
window.__pMeta = null;
window.__pLastMetaKey = '';
window.__pLastStateKey = '';
function __applyYtmMeta(){
  if(!('mediaSession' in navigator) || !window.__pMeta) return;
  var m = window.__pMeta;
  var mk = (m.hasTrack?'1':'0')+'|'+(m.playing?'1':'0')+'|'+(m.title||'')+'|'+(m.artist||'')+'|'+(m.art||'');
  if(mk === window.__pLastMetaKey) return;
  window.__pLastMetaKey = mk;
  try{
    if(!m.hasTrack){ navigator.mediaSession.metadata=null; navigator.mediaSession.playbackState='none'; return; }
    var art = (m.art||'').replace(/=w\d+-h\d+[^&]*/,'=w1000-h1000-l90-rj').replace(/=s\d+[^&]*/,'=s1000-l90-rj');
    navigator.mediaSession.metadata = new MediaMetadata({
      title: m.title || '프리즘', artist: m.artist || '', album: m.album || '',
      artwork: art ? [{ src: art, sizes: '1000x1000' }] : []
    });
    navigator.mediaSession.playbackState = m.playing ? 'playing' : 'paused';
  }catch(e){}
}
window.__setMeta = function(m){ window.__pLastMetaKey = ''; window.__pMeta = m; __applyYtmMeta(); };
enforceAdMute(getP(), getV());
function __pTick(){
  ensureObs();
  suppressMS();
  var p = getP(), v = getV();
  if(!p && !v){
    if(window.__pWant && window.__pTarget && window.__pGen > 0){
      var unsup = isUnsupportedYtm();
      if(window.__pFbGen !== window.__pGen && (unsup || (location.hostname === 'music.youtube.com' && Date.now() - Math.max(window.__pBootAt || 0, window.__pNavAt || 0) > 4500))){
        window.__pFbGen = window.__pGen;
        __post({type:'fallback', videoId:window.__pTarget, gen:window.__pGen});
      } else if(Date.now() - (window.__pNavAt || 0) > 6500){
        window.__pNavAt = Date.now() + 999999;
        __post({type:'needNav', videoId:window.__pTarget, gen:window.__pGen});
      }
    }
    return;
  }
  if(v) hookV(v);
  var adShowing = isAd();
  var curVid = getCurVid(p);
  var pState = -99, pDur = 0, pCt = 0;
  try { if(p && p.getPlayerState) pState = p.getPlayerState(); } catch(e){}
  try { if(p && p.getDuration) pDur = p.getDuration() || 0; } catch(e){}
  try { if(p && p.getCurrentTime) pCt = p.getCurrentTime() || 0; } catch(e){}
  var vDur = (v && isFinite(v.duration)) ? v.duration : 0;
  var vCt = (v && isFinite(v.currentTime)) ? v.currentTime : 0;
  var skipBtn = adShowing ? document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button') : null;
  var adSkippable = !!(skipBtn && skipBtn.offsetParent !== null && !skipBtn.disabled);
  var adRemain = 0;
  if(adShowing){
    var adD = vDur > 0 ? vDur : pDur;
    var adC = vDur > 0 ? vCt : pCt;
    if(adD > 0) adRemain = Math.max(0, Math.ceil(adD - adC));
    if(window.__pAdBlock){
      enforceAdMute(p, v);
    }
  } else {
    if(window.__pWasAd){
      window.__pWasAd = false;
      try { if(v){ v.playbackRate = 1; v.muted = (window.__pVol === 0); v.volume = window.__pVol; } } catch(e){}
      try { if(p && p.unMute && window.__pVol > 0) p.unMute(); if(p && p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); } catch(e){}
    }
    try {
      if(v){
        if(v.playbackRate !== 1) v.playbackRate = 1;
        if(Math.abs(v.volume - window.__pVol) > 0.02) v.volume = window.__pVol;
        if(window.__pVol > 0 && v.muted) v.muted = false;
      }
      if(p && window.__pVol > 0 && p.isMuted && p.isMuted()){ if(p.unMute) p.unMute(); if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); }
    } catch(e){}
  }
  if(window.__pWant){
    try {
      var dlg = document.querySelector('yt-confirm-dialog-renderer #confirm-button button,yt-confirm-dialog-renderer yt-button-renderer#confirm-button button');
      if(dlg && dlg.offsetParent !== null) dlg.click();
    } catch(e){}
  }
  var target = window.__pTarget;
  var pendingSwitch = !!(curVid && target && curVid !== target && !window.__pSawTarget);
  if(window.__pWant && !pendingSwitch){
    if((v && (v.paused || (!adShowing && window.__pVol > 0 && v.muted))) || pState === -1 || pState === 5 || pState === 2){
      try{
        if(!adShowing && p){
          if(window.__pVol > 0 && p.unMute) p.unMute();
          if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100));
        }
        if(p && p.playVideo) p.playVideo();
      }catch(e){}
      try{
        if(v){
          if(!adShowing){ v.muted = (window.__pVol === 0); v.volume = window.__pVol; }
          if(v.paused) v.play().catch(function(){});
        }
      }catch(e){}
      if(Date.now() - (window.__pSyncAt || 0) > 700 && Date.now() - (window.__pLastPlayClick || 0) > 1400){
        try{
          var pbs = document.querySelectorAll('ytmusic-player-bar #play-pause-button,.ytp-large-play-button,.ytp-play-button');
          for(var bi = 0; bi < pbs.length; bi++){
            var b = pbs[bi]; if(!isVisEl(b)) continue;
            var lbl = (b.getAttribute('aria-label') || b.getAttribute('title') || '').toLowerCase();
            if(lbl.indexOf('pause') >= 0 || lbl.indexOf('일시') >= 0) continue;
            window.__pLastPlayClick = Date.now();
            b.click(); break;
          }
        }catch(e){}
      }
      if(window.__pNudgeLeft > 0) window.__pNudgeLeft--;
    }
  }
  var dur = pDur > 0 ? pDur : vDur;
  var ct = (!adShowing && pCt > 0) ? pCt : vCt;
  if(!adShowing && target && (!curVid || curVid === target)){
    if((v && !v.paused && vCt > 0.05) || pState === 1 || pCt > 0.2){
      var firstStart = !window.__pSawTarget;
      window.__pSawTarget = true;
      window.__pVid = target;
      if(firstStart) preferHighAudio(p);
      if(window.__pSeek > 0.5 && dur > window.__pSeek){
        try{
          if(p && p.seekTo) p.seekTo(window.__pSeek, true);
          if(v) v.currentTime = window.__pSeek;
          window.__pSeek = 0;
        }catch(e){}
      }
    }
  }
  if(!adShowing && window.__pSawTarget && curVid && target && curVid !== target && Date.now() > (window.__pSwitchUntil || 0)){
    fireEnded();
    return;
  }
  if(window.__pWant && !adShowing && target && !window.__pSawTarget && window.__pGen > 0){
    var stalledMs = Date.now() - Math.max(window.__pNavAt || 0, window.__pBootAt || 0);
    var errMsg = getPlayError();
    if(location.hostname === 'music.youtube.com' && window.__pFbGen !== window.__pGen && (isUnsupportedYtm() || errMsg || (stalledMs > 4000 && vCt < 0.2 && (!v || v.paused || v.readyState < 2)))){
      window.__pFbGen = window.__pGen;
      __post({type:'fallback', videoId:target, gen:window.__pGen});
    } else if(Date.now() - (window.__pNavAt || 0) > 6500 && vCt < 0.2 && (!v || v.readyState < 2)){
      window.__pNavAt = Date.now() + 999999;
      __post({type:'needNav', videoId:target, gen:window.__pGen});
    }
  }
  var isPl = !!(v && !v.paused && !v.ended) || pState === 1;
  if(!adShowing && window.__pSawTarget && (pState === 0 || (v && v.ended && dur > 5) || (window.__pWant && dur > 8 && ct >= dur - 0.35 && (isPl || (v && v.paused))))){
    fireEnded();
    return;
  }
  if(Date.now() < (window.__pSeekGuardUntil || 0)) return;
  var posMs = isFinite(ct) ? Math.round(ct * 1000) : 0;
  var durMs = (isFinite(dur) && dur > 0) ? Math.round(dur * 1000) : 0;
  var sk = window.__pGen+'|'+(isPl?'1':'0')+'|'+Math.floor(posMs/500)+'|'+Math.round(durMs/1000)+'|'+(adShowing?1:0)+'|'+adRemain+'|'+(adSkippable?1:0);
  if(sk === window.__pLastStateKey) return;
  window.__pLastStateKey = sk;
  __post({
    type:'state', gen:window.__pGen, playing:isPl,
    posMs:posMs, durMs:durMs, adShowing:adShowing, adRemainSec:adRemain, adSkippable:adSkippable
  });
}
var __pTid = 0;
function __pSchedule(ms){
  if(__pTid){ clearTimeout(__pTid); __pTid = 0; }
  if(typeof ms !== 'number'){
    var v = getV();
    var active = window.__pWant || (v && !v.paused && !v.ended);
    ms = active ? (window.__pWinBg ? 1200 : 400) : 3000;
  }
  __pTid = setTimeout(function(){ __pTid = 0; __pTick(); __pSchedule(); }, ms);
}
window.__pSchedule = __pSchedule;
__pTick();
__pSchedule();
})();";

        string BuildYtmBridgeScript()
        {
            return YTM_BRIDGE_JS
                .Replace("__PRISM_YTM_NONCE__", ytmBridgeNonce)
                .Replace("__PRISM_YTM_ADBLOCK__", ytmAdBlock ? "true" : "false");
        }

        async Task RegisterYtmBridgeScriptAsync(CoreWebView2 core)
        {
            if (core == null) return;
            if (!string.IsNullOrEmpty(ytmBridgeScriptId))
            {
                try { core.RemoveScriptToExecuteOnDocumentCreated(ytmBridgeScriptId); } catch { }
                ytmBridgeScriptId = null;
            }
            ytmBridgeScriptId = await core.AddScriptToExecuteOnDocumentCreatedAsync(BuildYtmBridgeScript());
            ytmBridgeRegisteredAdBlock = ytmAdBlock;
        }

        async Task SyncYtmBridgeStateAsync(CoreWebView2 core)
        {
            if (core == null) return;
            await core.ExecuteScriptAsync(BuildYtmBridgeScript());
            string safeVid = IsValidVideoId(ytmTargetVid) ? ytmTargetVid : "";
            await core.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                "window.__pSync && window.__pSync({0},{1},{2},{3},{4},{5},false);",
                Json.Stringify(safeVid), ytmPendingSeek, ytmGen, ytmWantPlay ? "true" : "false", ytmAdBlock ? "true" : "false", ytmVol));
        }

        static bool IsYtmAdUrl(string rawUrl)
        {
            if (string.IsNullOrEmpty(rawUrl)) return false;
            string u = rawUrl.ToLowerInvariant();
            if (u.Contains("googlevideo.com/videoplayback")) return false;
            if (u.Contains("/youtubei/v1/player") || u.Contains("/youtubei/v1/next") || u.Contains("/youtubei/v1/browse")) return false;
            return u.Contains("doubleclick.net")
                || u.Contains("googlesyndication.com")
                || u.Contains("googleadservices.com")
                || u.Contains("adservice.google.");
        }

        async Task EnsureYtmWeb()
        {
            if (ytmWebReady && ytmWeb != null && ytmWeb.CoreWebView2 != null) return;
            await wvInitLock.WaitAsync();
            try
            {
                if (ytmWebReady && ytmWeb != null && ytmWeb.CoreWebView2 != null) return;
                if (ytmWeb == null)
                {
                    ytmWeb = new WebView2();
                    ytmWeb.Size = new Size(960, 540);
                    ytmWeb.Location = new Point(0, 0);
                    ytmWeb.TabStop = false;
                    Controls.Add(ytmWeb);
                    ytmWeb.SendToBack();
                }
                if (ytmWeb.CoreWebView2 == null)
                {
                    await ytmWeb.EnsureCoreWebView2Async(env);
                    if (uiWeb != null) uiWeb.BringToFront();
                }
                CoreWebView2 core = ytmWeb.CoreWebView2;
                if (core == null) return;
                core.Settings.AreDefaultContextMenusEnabled = false;
                core.Settings.AreHostObjectsAllowed = false;
                core.Settings.IsPasswordAutosaveEnabled = false;
                core.Settings.IsGeneralAutofillEnabled = false;
                core.AddWebResourceRequestedFilter("*://*.doubleclick.net/*", CoreWebView2WebResourceContext.All);
                core.AddWebResourceRequestedFilter("*://*.googlesyndication.com/*", CoreWebView2WebResourceContext.All);
                core.AddWebResourceRequestedFilter("*://*.googleadservices.com/*", CoreWebView2WebResourceContext.All);
                core.AddWebResourceRequestedFilter("*://adservice.google.*/*", CoreWebView2WebResourceContext.All);
                core.WebResourceRequested += delegate(object s, CoreWebView2WebResourceRequestedEventArgs e)
                {
                    try
                    {
                        if (ytmAdBlock && e.Request != null && IsYtmAdUrl(e.Request.Uri))
                        {
                            e.Response = env.CreateWebResourceResponse(new MemoryStream(new byte[0]), 200, "OK", "Content-Type: text/plain");
                        }
                    }
                    catch { }
                };
                ytmBridgeNonce = NewNonce();
                await RegisterYtmBridgeScriptAsync(core);
                core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
                {
                    string rawU = e.Uri ?? "";
                    if (rawU.Equals("about:blank", StringComparison.OrdinalIgnoreCase)) return;
                    Uri u;
                    if (!Uri.TryCreate(rawU, UriKind.Absolute, out u) || u.Scheme != "https") { e.Cancel = true; return; }
                    string h = u.Host.ToLowerInvariant();
                    if (!IsHostMatch(h, "youtube.com") && !IsHostMatch(h, "google.com") && !IsHostMatch(h, "googlevideo.com") && !IsHostMatch(h, "gstatic.com") && !IsHostMatch(h, "googleapis.com"))
                        e.Cancel = true;
                };
                core.NewWindowRequested += delegate(object s, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
                core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e)
                {
                    if (IsSensitivePermission(e.PermissionKind)) { e.State = CoreWebView2PermissionState.Deny; return; }
                    Uri org;
                    if (Uri.TryCreate(e.Uri, UriKind.Absolute, out org) && org.Scheme == "https" && IsHostMatch(org.Host.ToLowerInvariant(), "youtube.com"))
                        e.State = CoreWebView2PermissionState.Allow;
                    else
                        e.State = CoreWebView2PermissionState.Deny;
                };
                core.DOMContentLoaded += async delegate
                {
                    try
                    {
                        if (IsYouTubeWebUrl(core.Source))
                            await SyncYtmBridgeStateAsync(core);
                    }
                    catch { }
                };
                core.NavigationCompleted += async delegate
                {
                    try
                    {
                        if (!IsYouTubeWebUrl(core.Source)) return;
                        await SyncYtmBridgeStateAsync(core);
                        await RefreshYtmCookiesFromWebViewAsync();
                    }
                    catch { }
                };
                core.WebMessageReceived += delegate(object s, CoreWebView2WebMessageReceivedEventArgs e)
                {
                    string src = e.Source ?? "";
                    if (!IsYouTubeWebUrl(src)) return;
                    try
                    {
                        Dictionary<string, object> msg = Json.Parse(e.TryGetWebMessageAsString());
                        if (!ConstantTimeEquals(Json.Str(msg, "nonce"), ytmBridgeNonce)) return;
                        msg.Remove("nonce");
                        string mType = Json.Str(msg, "type");
                        if (mType == "mediaKey")
                        {
                            string cmd = Json.Str(msg, "cmd");
                            if (cmd == "seek") EmitEvent("media.seek", Json.Num(msg, "arg"));
                            else EmitEvent("media.key", cmd);
                            return;
                        }
                        int msgGen = Json.Int(msg, "gen", 0);
                        if (mType == "fallback")
                        {
                            string vid = Json.Str(msg, "videoId");
                            if (IsValidVideoId(vid) && vid == ytmTargetVid && msgGen == ytmGen && ytmWantPlay && ytmWeb != null && ytmWeb.CoreWebView2 != null)
                            {
                                ytmUseFallbackHost = true;
                                BeginInvoke((Action)delegate { try { ytmWeb.CoreWebView2.Navigate("https://www.youtube.com/watch?v=" + Uri.EscapeDataString(vid)); } catch { } });
                            }
                            return;
                        }
                        if (mType == "needNav")
                        {
                            string vid = Json.Str(msg, "videoId");
                            if (IsValidVideoId(vid) && vid == ytmTargetVid && msgGen == ytmGen && ytmWantPlay && ytmWeb != null && ytmWeb.CoreWebView2 != null)
                            {
                                string baseWatch = ytmUseFallbackHost ? "https://www.youtube.com/watch?v=" : "https://music.youtube.com/watch?v=";
                                BeginInvoke((Action)delegate { try { ytmWeb.CoreWebView2.Navigate(baseWatch + Uri.EscapeDataString(vid)); } catch { } });
                            }
                            return;
                        }
                        if (msgGen <= 0 || msgGen != ytmGen) return;
                        if (mType == "state")
                        {
                            bool adNow = Json.Bool(msg, "adShowing", false);
                            bool isPl = Json.Bool(msg, "playing", false);
                            double pMs = Json.Num(msg, "posMs");
                            ytmAdNow = adNow;
                            if (!adNow && isPl && pMs > 100) ytmEverStartedGen = msgGen;
                            if (!adNow && pMs > 500) ytmPendingSeek = 0;
                            try { core.IsMuted = ytmAdBlock && adNow; } catch { }
                        }
                        EmitEvent("ytm.sdk", msg);
                    }
                    catch { }
                };
                ytmWebReady = true;
            }
            finally { wvInitLock.Release(); }
        }

        static string BuildMergedYtmCookieHeader(Dictionary<string, string> merged)
        {
            StringBuilder sb = new StringBuilder();
            foreach (KeyValuePair<string, string> kv in merged)
            {
                if (sb.Length > 0) sb.Append("; ");
                sb.Append(kv.Key).Append('=').Append(kv.Value);
            }
            return sb.ToString();
        }

        static void ParseRawCookiePairs(string raw, Dictionary<string, string> dst)
        {
            if (string.IsNullOrEmpty(raw)) return;
            foreach (string part in raw.Split(';'))
            {
                string t = part.Trim();
                int eq = t.IndexOf('=');
                if (eq > 0)
                {
                    string k = t.Substring(0, eq).Trim();
                    string v = t.Substring(eq + 1).Trim();
                    if (!string.IsNullOrEmpty(k)) dst[k] = v;
                }
            }
        }

        async Task<bool> RefreshYtmCookiesFromWebViewAsync()
        {
            try
            {
                CoreWebView2 core = (ytmWeb != null && ytmWeb.CoreWebView2 != null) ? ytmWeb.CoreWebView2
                    : ((uiWeb != null && uiWeb.CoreWebView2 != null) ? uiWeb.CoreWebView2 : null);
                if (core == null) return false;
                Dictionary<string, string> merged = new Dictionary<string, string>(StringComparer.Ordinal);
                string prev = Vault.GetSecret("ytm_cookie");
                ParseRawCookiePairs(prev, merged);
                foreach (string host in new[] { "https://www.youtube.com", "https://music.youtube.com" })
                {
                    List<CoreWebView2Cookie> cookies = await core.CookieManager.GetCookiesAsync(host);
                    foreach (CoreWebView2Cookie ck in cookies) merged[ck.Name] = ck.Value;
                }
                bool hasAuth = merged.ContainsKey("SAPISID") || merged.ContainsKey("__Secure-3PAPISID") || merged.ContainsKey("__Secure-1PAPISID");
                bool hasSid = merged.ContainsKey("SID") || merged.ContainsKey("__Secure-3PSID") || merged.ContainsKey("__Secure-1PSID");
                if (hasAuth && hasSid)
                {
                    string next = BuildMergedYtmCookieHeader(merged);
                    if (!string.IsNullOrEmpty(next) && next != prev)
                        Vault.SetSecret("ytm_cookie", next);
                    return true;
                }
            }
            catch { }
            return false;
        }

        static bool IsYtmEmptyAuthenticatedBrowse(string endpoint, string body)
        {
            if (endpoint != "browse") return false;
            if (string.IsNullOrEmpty(body) || body.Length < 40) return true;
            return !body.Contains("musicCarouselShelfRenderer")
                && !body.Contains("musicShelfRenderer")
                && !body.Contains("musicPlaylistShelfRenderer")
                && !body.Contains("musicResponsiveListItemRenderer")
                && !body.Contains("musicTwoRowItemRenderer")
                && !body.Contains("gridRenderer")
                && !body.Contains("musicResponsiveHeaderRenderer")
                && !body.Contains("musicDetailHeaderRenderer");
        }

        // ------------------------------------------------------------------ Google Sign-In Dialog for YouTube Music
        void OpenYtmLoginDialog()
        {
            Form dlg = new Form();
            dlg.Text = "YouTube Music · Google 로그인";
            dlg.Size = new Size(480, 680);
            dlg.StartPosition = FormStartPosition.CenterParent;
            dlg.Icon = Icon;
            WebView2 wv = new WebView2();
            wv.Dock = DockStyle.Fill;
            dlg.Controls.Add(wv);

            bool captured = false;
            dlg.Shown += async delegate
            {
                try
                {
                    await wv.EnsureCoreWebView2Async(env);
                    CoreWebView2 core = wv.CoreWebView2;
                    core.Settings.AreDefaultContextMenusEnabled = false;
                    core.Settings.AreDevToolsEnabled = false;
                    core.Settings.AreHostObjectsAllowed = false;
                    core.Settings.IsPasswordAutosaveEnabled = false;
                    core.NewWindowRequested += delegate(object s, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
                    core.NavigationStarting += delegate(object s, CoreWebView2NavigationStartingEventArgs e)
                    {
                        string rawU = e.Uri ?? "";
                        if (rawU.Equals("about:blank", StringComparison.OrdinalIgnoreCase)) return;
                        Uri u;
                        if (!Uri.TryCreate(rawU, UriKind.Absolute, out u) || u.Scheme != "https") { e.Cancel = true; return; }
                        string h = (u.Host ?? "").ToLowerInvariant();
                        bool trusted = IsHostMatch(h, "google.com") || IsHostMatch(h, "youtube.com")
                            || IsHostMatch(h, "youtu.be") || IsHostMatch(h, "gstatic.com")
                            || IsHostMatch(h, "googleusercontent.com") || IsHostMatch(h, "googleapis.com")
                            || IsHostMatch(h, "withgoogle.com") || IsHostMatch(h, "ytimg.com")
                            || IsHostMatch(h, "ggpht.com");
                        if (!trusted) e.Cancel = true;
                    };
                    core.PermissionRequested += delegate(object s, CoreWebView2PermissionRequestedEventArgs e)
                    {
                        if (IsSensitivePermission(e.PermissionKind)) e.State = CoreWebView2PermissionState.Deny;
                    };
                    core.NavigationCompleted += async delegate
                    {
                        if (captured) return;
                        try
                        {
                            if (!core.Source.Contains("music.youtube.com")) return;
                            await Task.Delay(700);
                            if (captured) return;
                            Dictionary<string, string> merged = new Dictionary<string, string>(StringComparer.Ordinal);
                            foreach (string host in new[] { "https://www.youtube.com", "https://music.youtube.com" })
                            {
                                List<CoreWebView2Cookie> cookies = await core.CookieManager.GetCookiesAsync(host);
                                foreach (CoreWebView2Cookie ck in cookies) merged[ck.Name] = ck.Value;
                            }
                            bool hasAuth = merged.ContainsKey("SAPISID") || merged.ContainsKey("__Secure-3PAPISID") || merged.ContainsKey("__Secure-1PAPISID");
                            bool hasSid = merged.ContainsKey("SID") || merged.ContainsKey("__Secure-3PSID") || merged.ContainsKey("__Secure-1PSID");
                            if (hasAuth && hasSid)
                            {
                                captured = true;
                                Vault.SetSecret("ytm_cookie", BuildMergedYtmCookieHeader(merged));
                                EmitEvent("ytm.signedIn", new Dictionary<string, object> { { "ok", true } });
                                dlg.Close();
                            }
                        }
                        catch { }
                    };
                    core.Navigate("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F");
                }
                catch { }
            };
            dlg.ShowDialog(this);
            try { wv.Dispose(); } catch { }
        }

        // ------------------------------------------------------------------ UI JSON-RPC Bridge
        bool IsAuthorizedImagePath(string rawPath)
        {
            if (string.IsNullOrEmpty(rawPath)) return false;
            try
            {
                string full = Path.GetFullPath(rawPath);
                lock (userPickedImages) { if (userPickedImages.Contains(full)) return true; }
                string artRoot = Path.GetFullPath(Library.ArtDir).TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
                string covRoot = Path.GetFullPath(Library.CustomCoverDir).TrimEnd(Path.DirectorySeparatorChar) + Path.DirectorySeparatorChar;
                return full.StartsWith(artRoot, StringComparison.OrdinalIgnoreCase)
                    || full.StartsWith(covRoot, StringComparison.OrdinalIgnoreCase);
            }
            catch { return false; }
        }

        void OnUiMessage(object sender, CoreWebView2WebMessageReceivedEventArgs e)
        {
            if (e.Source == null || !e.Source.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase)) return;
            string raw;
            try { raw = e.TryGetWebMessageAsString(); } catch { return; }
            Dictionary<string, object> req;
            try { req = Json.Parse(raw); } catch { return; }
            int id = Json.Int(req, "id", -1);
            string method = Json.Str(req, "method");
            Dictionary<string, object> args = Json.Obj(req, "args") ?? new Dictionary<string, object>();

            Task.Run(delegate
            {
                try
                {
                    object result = Dispatch(method, args);
                    Reply(id, true, result, null);
                }
                catch (Exception ex)
                {
                    Reply(id, false, null, ex.Message);
                }
            });
        }

        object Dispatch(string method, Dictionary<string, object> a)
        {
            switch (method)
            {
                case "app.info":
                    return new Dictionary<string, object>
                    {
                        { "version", AppInfo.Version },
                        { "port", MediaServer.Port },
                        { "token", MediaServer.SessionToken },
                        { "machine", DeviceNames.GetLocalOfficialName() },
                        { "rawMachine", Environment.MachineName },
                        { "accent", Library.SystemAccentHex() },
                        { "maximized", WindowState == FormWindowState.Maximized },
                        { "ytmSignedIn", Vault.HasSecret("ytm_cookie") },
                        { "outputDevice", AudioDevice.GetCurrent() }
                    };

                case "audio.outputDevice":
                    return AudioDevice.GetCurrent();

                case "smtc.update":
                    {
                        string title = Json.Str(a, "title"), artist = Json.Str(a, "artist"), album = Json.Str(a, "album"), art = Json.Str(a, "art");
                        bool hasTrack = Json.Bool(a, "hasTrack", true), isPlaying = Json.Bool(a, "playing", false);
                        Program.SetPlaybackKeepAlive(hasTrack && isPlaying);
                        string artKey = "";
                        Windows.Storage.Streams.InMemoryRandomAccessStream ras = hasTrack ? Smtc.PrepareArtStream(art, out artKey) : null;
                        if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.ApplyUpdateStream(title, artist, album, ras, artKey, hasTrack, isPlaying); });
                        return true;
                    }

                case "smtc.state":
                    {
                        bool isPlaying = Json.Bool(a, "playing", false);
                        Program.SetPlaybackKeepAlive(isPlaying);
                        if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.SetPlaying(isPlaying); });
                        return true;
                    }

                case "smtc.timeline":
                    {
                        double pos = Json.Num(a, "pos", 0), dur = Json.Num(a, "dur", 0);
                        if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.SetTimeline(pos, dur); });
                        return true;
                    }

                case "smtc.clear":
                    {
                        Program.SetPlaybackKeepAlive(false);
                        if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.Clear(); });
                        return true;
                    }

                // Window chrome
                case "win.drag":
                    if (!IsDisposed) Invoke((Action)delegate
                    {
                        if (WindowState == FormWindowState.Maximized) return;
                        dragActive = true;
                        dragStartLoc = Location;
                        dragStartCur = Cursor.Position;
                    });
                    return true;
                case "win.dragMove":
                    if (!IsDisposed) Invoke((Action)delegate
                    {
                        if (!dragActive || WindowState != FormWindowState.Normal) return;
                        Point cp = Cursor.Position;
                        Location = new Point(dragStartLoc.X + (cp.X - dragStartCur.X), dragStartLoc.Y + (cp.Y - dragStartCur.Y));
                    });
                    return true;
                case "win.dragEnd":
                    dragActive = false;
                    if (!IsDisposed) Invoke((Action)delegate { if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds; });
                    return true;
                case "win.resize":
                    {
                        string edge = (Json.Str(a, "edge") ?? "").ToLowerInvariant();
                        if (!IsDisposed) Invoke((Action)delegate
                        {
                            if (WindowState != FormWindowState.Normal) return;
                            resizeEdge = edge;
                            resizeStartBounds = Bounds;
                            resizeStartCur = Cursor.Position;
                        });
                        return true;
                    }
                case "win.resizeMove":
                    if (!IsDisposed) Invoke((Action)delegate
                    {
                        if (string.IsNullOrEmpty(resizeEdge) || WindowState != FormWindowState.Normal) return;
                        Point cp = Cursor.Position;
                        int dx = cp.X - resizeStartCur.X;
                        int dy = cp.Y - resizeStartCur.Y;
                        Rectangle b = resizeStartBounds;
                        int minW = Math.Max(400, MinimumSize.Width);
                        int minH = Math.Max(300, MinimumSize.Height);
                        int l = b.Left, t = b.Top, r = b.Right, bot = b.Bottom;
                        if (resizeEdge.Contains("e") || resizeEdge == "right") r = Math.Max(l + minW, b.Right + dx);
                        if (resizeEdge.Contains("s") || resizeEdge == "bottom") bot = Math.Max(t + minH, b.Bottom + dy);
                        if (resizeEdge.Contains("w") || resizeEdge == "left") l = Math.Min(r - minW, b.Left + dx);
                        if (resizeEdge.Contains("n") || resizeEdge == "top") t = Math.Min(bot - minH, b.Top + dy);
                        Bounds = new Rectangle(l, t, r - l, bot - t);
                    });
                    return true;
                case "win.resizeEnd":
                    resizeEdge = "";
                    if (!IsDisposed) Invoke((Action)delegate { if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds; });
                    return true;
                case "win.min":
                    Invoke((Action)delegate
                    {
                        if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
                        WindowState = FormWindowState.Minimized;
                    });
                    return true;
                case "win.max":
                    Invoke((Action)delegate
                    {
                        if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
                        WindowState = (WindowState == FormWindowState.Maximized) ? FormWindowState.Normal : FormWindowState.Maximized;
                    });
                    return true;
                case "win.close":
                    Invoke((Action)delegate { Close(); });
                    return true;
                case "win.theme":
                    bool dark = Json.Bool(a, "dark");
                    Invoke((Action)delegate { ApplyDwmCornerAndTheme(dark); });
                    return true;
                // Updates: the host alone decides what is downloaded and run
                case "update.check":
                    return PcUpdater.Check();
                case "update.install":
                    PcUpdater.Install(delegate(int pct) { EmitEvent("update.progress", pct); });
                    // the setup program waits for this process, so leave once the reply has gone out
                    ThreadPool.QueueUserWorkItem(delegate
                    {
                        Thread.Sleep(900);
                        try { BeginInvoke((Action)delegate { explicitExit = true; Close(); }); } catch { }
                    });
                    return true;

                case "sys.openExternal":
                    {
                        string extUrl = Json.Str(a, "url");
                        Uri eu;
                        if (string.IsNullOrEmpty(extUrl) || !Uri.TryCreate(extUrl, UriKind.Absolute, out eu) || eu.Scheme != "https")
                            throw new ApiException("Disallowed external URL");
                        string eh = (eu.Host ?? "").ToLowerInvariant();
                        bool okHost = IsHostMatch(eh, "spotify.com") || IsHostMatch(eh, "youtube.com")
                            || IsHostMatch(eh, "tidal.com")
                            || IsHostMatch(eh, "github.com") || eh == "namu.wiki" || IsHostMatch(eh, "bandsintown.com");
                        if (!okHost) throw new ApiException("Disallowed external host");
                        Process.Start(new ProcessStartInfo(eu.AbsoluteUri) { UseShellExecute = true });
                        return true;
                    }

                // Vault & Store
                case "vault.get":
                    {
                        string vk = Json.Str(a, "key");
                        if (!AllowedVaultKeys.Contains(vk)) throw new ApiException("Disallowed vault key");
                        return Vault.GetSecret(vk);
                    }
                case "vault.set":
                    {
                        string vk = Json.Str(a, "key");
                        if (!AllowedVaultKeys.Contains(vk)) throw new ApiException("Disallowed vault key");
                        Vault.SetSecret(vk, Json.Str(a, "val"));
                        return true;
                    }
                case "vault.has":
                    {
                        string vk = Json.Str(a, "key");
                        if (vk != "ytm_cookie" && !AllowedVaultKeys.Contains(vk)) throw new ApiException("Disallowed vault key");
                        return Vault.HasSecret(vk);
                    }
                case "store.read": return Vault.ReadStoreFile(Json.Str(a, "name"), Json.Str(a, "fallback", "{}"));
                case "store.write": return Vault.WriteStoreFile(Json.Str(a, "name"), Json.Str(a, "data", "{}"));

                // Local Library
                case "lib.cached": return Library.GetCached();
                case "lib.scan": return Library.Scan(Json.Arr(a, "folders"), Json.Bool(a, "rescan"));
                case "lib.defaultFolder": return Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
                case "lib.format": return Library.FormatById(Json.Str(a, "id"));
                case "lib.setCover":
                    {
                        string imgP = Json.Str(a, "path");
                        if (!IsAuthorizedImagePath(imgP)) throw new ApiException("Unauthorized image path");
                        return Library.SetCustomCover(Json.Str(a, "key"), imgP);
                    }
                case "lib.clearCover":
                    {
                        string cf = Library.CoverPath(Json.Str(a, "key"));
                        try { if (File.Exists(cf)) File.Delete(cf); } catch { }
                        return true;
                    }
                case "lib.jpegB64":
                    {
                        string imgP = Json.Str(a, "path");
                        if (!IsAuthorizedImagePath(imgP)) throw new ApiException("Unauthorized image path");
                        return Library.EncodeJpegBase64(imgP);
                    }
                case "lib.pickFolder":
                    return Invoke((Func<object>)delegate
                    {
                        using (FolderBrowserDialog d = new FolderBrowserDialog())
                        {
                            d.Description = "음악 폴더 선택";
                            return d.ShowDialog(this) == DialogResult.OK ? d.SelectedPath : null;
                        }
                    });
                case "lib.pickImage":
                    return Invoke((Func<object>)delegate
                    {
                        using (OpenFileDialog d = new OpenFileDialog())
                        {
                            d.Title = "커버 이미지 선택";
                            d.Filter = "이미지|*.jpg;*.jpeg;*.png;*.webp;*.bmp|모든 파일|*.*";
                            if (d.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(d.FileName)) return null;
                            try { lock (userPickedImages) { userPickedImages.Add(Path.GetFullPath(d.FileName)); } } catch { }
                            return d.FileName;
                        }
                    });
                case "lyrics.pickFile":
                    return Invoke((Func<object>)delegate
                    {
                        using (OpenFileDialog d = new OpenFileDialog())
                        {
                            d.Title = "로컬 가사 파일 선택";
                            d.Filter = "가사 파일|*.lrc;*.txt;*.srt|모든 파일|*.*";
                            if (d.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(d.FileName)) return null;
                            FileInfo fi = new FileInfo(d.FileName);
                            if (!fi.Exists || fi.Length > 2 * 1024 * 1024) throw new ApiException("가사 파일은 2MB 이하만 불러올 수 있어요");
                            byte[] rawBytes = File.ReadAllBytes(d.FileName);
                            string text;
                            try
                            {
                                text = new UTF8Encoding(false, true).GetString(rawBytes);
                            }
                            catch
                            {
                                text = Encoding.GetEncoding(949).GetString(rawBytes);
                            }
                            return new Dictionary<string, object> { { "name", fi.Name }, { "text", text } };
                        }
                    });
                case "cache.size": return Library.CacheSizeBytes();
                case "cache.clear": Library.ClearArtCache(); return true;

                // Spotify OAuth + API + Hidden WebView2 SDK
                case "auth.reset": MediaServer.ResetAuth(Json.Str(a, "state", "")); return true;
                case "auth.poll": return MediaServer.PollAuth();
                case "spotify.tokenReq": return MediaServer.SpotifyTokenRequest(Json.Str(a, "form"));
                case "spotify.api":
                    return MediaServer.SpotifyApiRequest(Json.Str(a, "method", "GET"), Json.Str(a, "path"),
                        a.ContainsKey("body") ? Json.Str(a, "body", null) : null, Json.Str(a, "contentType"), Json.Str(a, "token"),
                        Json.Str(a, "acceptLanguage"));
                case "spotify.sdkStart":
                    {
                        string dn = Json.Str(a, "deviceName");
                        if (!IsDisposed) BeginInvoke((Action)delegate { var _ = EnsureSpotifyWeb(dn); });
                        return true;
                    }
                case "spotify.sdkStop":
                    if (!IsDisposed) BeginInvoke((Action)delegate
                    {
                        if (spotifyWeb != null)
                        {
                            try { if (spotifyWeb.CoreWebView2 != null) spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__sp&&window.__sp.disconnect()"); } catch { }
                            Controls.Remove(spotifyWeb);
                            try { spotifyWeb.Dispose(); } catch { }
                            spotifyWeb = null;
                        }
                    });
                    return true;
                case "spotify.sdkToken":
                    {
                        string tok = Json.Str(a, "token");
                        if (!IsDisposed) BeginInvoke((Action)delegate
                        {
                            if (spotifyWeb != null && spotifyWeb.CoreWebView2 != null)
                                spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__resolveToken&&window.__resolveToken(" + Json.Stringify(tok) + ")");
                        });
                        return true;
                    }
                case "spotify.sdkCmd":
                    {
                        string cmd = Json.Str(a, "cmd");
                        double arg = Json.Num(a, "arg");
                        if (!IsDisposed) BeginInvoke((Action)delegate
                        {
                            if (spotifyWeb == null || spotifyWeb.CoreWebView2 == null) return;
                            if (cmd == "toggle") spotifyWeb.CoreWebView2.ExecuteScriptAsync("if(window.__sp){try{window.__sp.activateElement&&window.__sp.activateElement();}catch(_){}window.__sp.togglePlay();}");
                            else if (cmd == "pause") spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__sp&&window.__sp.pause()");
                            else if (cmd == "resume") spotifyWeb.CoreWebView2.ExecuteScriptAsync("if(window.__sp){try{window.__sp.activateElement&&window.__sp.activateElement();}catch(_){}window.__sp.resume();}");
                            else if (cmd == "next") spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__sp&&window.__sp.nextTrack()");
                            else if (cmd == "prev") spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__sp&&window.__sp.previousTrack()");
                            else if (cmd == "seek") spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__sp&&window.__sp.seek(" + (long)Math.Max(0, arg) + ")");
                            else if (cmd == "vol") spotifyWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture, "window.__sp&&window.__sp.setVolume({0})", Math.Max(0.0001, Math.Min(1.0, arg))));
                        });
                        return true;
                    }

                // YouTube Music InnerTube + Official HTML5 WebView2
                case "ytm.syncCookies":
                    if (!IsDisposed)
                    {
                        Task<bool> tk = null;
                        Invoke((Action)delegate { tk = RefreshYtmCookiesFromWebViewAsync(); });
                        if (tk != null) tk.GetAwaiter().GetResult();
                    }
                    return Vault.HasSecret("ytm_cookie");
                case "ytm.api":
                    {
                        string ep = Json.Str(a, "endpoint");
                        string bd = Json.Str(a, "body", "{}");
                        bool auth = Json.Bool(a, "auth", true);
                        string cont = Json.Str(a, "continuation", "");
                        Dictionary<string, object> res = MediaServer.YtmPost(ep, bd, auth, cont);
                        int stCode = Json.Int(res, "status", 200);
                        string bodyStr = Json.Str(res, "body", "");
                        if (auth && !IsDisposed && (stCode == 401 || stCode == 403 || (stCode == 200 && IsYtmEmptyAuthenticatedBrowse(ep, bodyStr))))
                        {
                            try
                            {
                                Task<bool> tk = null;
                                Invoke((Action)delegate { tk = RefreshYtmCookiesFromWebViewAsync(); });
                                if (tk != null && tk.GetAwaiter().GetResult())
                                    res = MediaServer.YtmPost(ep, bd, true, cont);
                            }
                            catch { }
                        }
                        return res;
                    }
                case "ytm.login":
                    Invoke((Action)delegate { OpenYtmLoginDialog(); });
                    return Vault.HasSecret("ytm_cookie");
                case "ytm.logout":
                    Vault.SetSecret("ytm_cookie", "");
                    ytmUseFallbackHost = false;
                    Invoke((Action)delegate
                    {
                        if (ytmWeb != null && ytmWeb.CoreWebView2 != null)
                        {
                            try { ytmWeb.CoreWebView2.CookieManager.DeleteAllCookies(); } catch { }
                            ytmWeb.CoreWebView2.Navigate("about:blank");
                        }
                    });
                    return true;
                case "ytm.play":
                    {
                        string vid = Json.Str(a, "videoId");
                        if (!IsValidVideoId(vid)) throw new ApiException("Invalid videoId");
                        int gen = Json.Int(a, "gen");
                        double seekSec = Json.Num(a, "seekSec");
                        if (a != null && a.ContainsKey("volume"))
                            ytmVol = Math.Max(0.0, Math.Min(1.0, Json.Num(a, "volume", ytmVol)));
                        ytmAdBlock = Json.Bool(a, "adBlock", false);
                        ytmTargetVid = vid;
                        ytmGen = gen;
                        ytmPendingSeek = seekSec;
                        ytmWantPlay = true;
                        ytmEverStartedGen = -1;
                        ytmLoadRetryDone = false;
                        ytmAdNow = false;
                        if (!IsDisposed) BeginInvoke((Action)async delegate
                        {
                            try
                            {
                                if (gen != ytmGen || !ytmWantPlay) return;
                                await EnsureYtmWeb();
                                if (gen != ytmGen || !ytmWantPlay) return;
                                if (ytmWeb != null && ytmWeb.CoreWebView2 != null)
                                {
                                    try { ytmWeb.CoreWebView2.IsMuted = false; } catch { }
                                    if (ytmBridgeRegisteredAdBlock != ytmAdBlock)
                                    {
                                        await RegisterYtmBridgeScriptAsync(ytmWeb.CoreWebView2);
                                        if (gen != ytmGen || !ytmWantPlay) return;
                                    }
                                    bool handledSpa = false;
                                    string curSrc = ytmWeb.CoreWebView2.Source ?? "";
                                    if (curSrc.IndexOf("music.youtube.com/watch", StringComparison.OrdinalIgnoreCase) >= 0
                                        || curSrc.IndexOf("www.youtube.com/watch", StringComparison.OrdinalIgnoreCase) >= 0)
                                    {
                                        try
                                        {
                                            string res = await ytmWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                                                "window.__pLoad ? window.__pLoad({0},{1},{2},{3},{4}) : 'NEED_NAV';",
                                                Json.Stringify(vid), seekSec, gen, ytmAdBlock ? "true" : "false", ytmVol));
                                            if (gen != ytmGen || !ytmWantPlay) return;
                                            if (res != null && res.Contains("SPA")) handledSpa = true;
                                        }
                                        catch { }
                                    }
                                    if (!handledSpa)
                                    {
                                        string baseWatch = ytmUseFallbackHost ? "https://www.youtube.com/watch?v=" : "https://music.youtube.com/watch?v=";
                                        ytmWeb.CoreWebView2.Navigate(baseWatch + Uri.EscapeDataString(vid));
                                    }
                                    var _ = Task.Run(async delegate
                                    {
                                        await Task.Delay(6000);
                                        if (!IsDisposed) BeginInvoke((Action)delegate
                                        {
                                            if (!ytmUseFallbackHost && gen == ytmGen && ytmWantPlay && ytmEverStartedGen != gen && !ytmAdNow && ytmWeb != null && ytmWeb.CoreWebView2 != null)
                                            {
                                                ytmUseFallbackHost = true;
                                                try { ytmWeb.CoreWebView2.Navigate("https://www.youtube.com/watch?v=" + Uri.EscapeDataString(vid)); } catch { }
                                            }
                                        });
                                        await Task.Delay(6000);
                                        if (!IsDisposed) BeginInvoke((Action)delegate
                                        {
                                            if (gen == ytmGen && ytmWantPlay && ytmEverStartedGen != gen && !ytmLoadRetryDone && !ytmAdNow && ytmWeb != null && ytmWeb.CoreWebView2 != null)
                                            {
                                                ytmLoadRetryDone = true;
                                                string retryWatch = ytmUseFallbackHost ? "https://www.youtube.com/watch?v=" : "https://music.youtube.com/watch?v=";
                                                try { ytmWeb.CoreWebView2.Navigate(retryWatch + Uri.EscapeDataString(vid)); } catch { }
                                            }
                                        });
                                    });
                                }
                            }
                            catch { }
                        });
                        return true;
                    }
                case "ytm.cmd":
                    {
                        string cmd = Json.Str(a, "cmd");
                        double arg = Json.Num(a, "arg");
                        if (cmd == "adblock") ytmAdBlock = arg > 0.5;
                        if (cmd == "vol") ytmVol = Math.Max(0.0, Math.Min(1.0, arg));
                        if (cmd == "pause") ytmWantPlay = false;
                        if (cmd == "play") ytmWantPlay = true;
                        if (cmd == "stop")
                        {
                            ytmWantPlay = false;
                            ytmTargetVid = "";
                            ytmGen = -1;
                            ytmEverStartedGen = -1;
                            ytmAdNow = false;
                        }
                        if (!IsDisposed) BeginInvoke((Action)async delegate
                        {
                            if (ytmWeb == null || ytmWeb.CoreWebView2 == null) return;
                            if (cmd == "adblock")
                            {
                                if (!ytmAdBlock) try { ytmWeb.CoreWebView2.IsMuted = false; } catch { }
                                if (ytmBridgeRegisteredAdBlock != ytmAdBlock)
                                    try { await RegisterYtmBridgeScriptAsync(ytmWeb.CoreWebView2); } catch { }
                            }
                            if (cmd == "stop")
                            {
                                try { ytmWeb.CoreWebView2.IsMuted = false; } catch { }
                                ytmWeb.CoreWebView2.Navigate("about:blank");
                                return;
                            }
                            await ytmWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                                "window.__pCmd&&window.__pCmd({0},{1});", Json.Stringify(cmd), arg));
                        });
                        return true;
                    }

                // TIDAL OAuth + OpenAPI v2 + Hidden WebView2 SDK
                case "tidal.tokenReq": return MediaServer.TidalTokenRequest(Json.Str(a, "form"));
                case "tidal.api":
                    return MediaServer.TidalApiRequest(Json.Str(a, "method", "GET"), Json.Str(a, "path"),
                        a.ContainsKey("body") ? Json.Str(a, "body", null) : null, Json.Str(a, "token"));
                case "tidal.sdkStart":
                    {
                        bool wm = Json.Bool(a, "webMode", false);
                        string q = Json.Str(a, "quality", "LOSSLESS");
                        if (!string.IsNullOrEmpty(q)) tidalQuality = q;
                        if (!IsDisposed) BeginInvoke((Action)delegate { var _ = EnsureTidalWeb(wm); });
                        return true;
                    }
                case "tidal.sdkStop":
                    if (!IsDisposed) BeginInvoke((Action)delegate
                    {
                        if (tidalWeb != null)
                        {
                            Controls.Remove(tidalWeb);
                            try { tidalWeb.Dispose(); } catch { }
                            tidalWeb = null;
                        }
                    });
                    return true;
                case "tidal.sdkCreds":
                    if (!IsDisposed) BeginInvoke((Action)delegate
                    {
                        if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                            tidalWeb.CoreWebView2.ExecuteScriptAsync("window.__resolveTidalCreds&&window.__resolveTidalCreds(" + Json.Stringify(a) + ")");
                    });
                    return true;
                case "tidal.sdkLoad":
                    {
                        string tid = Json.Str(a, "trackId");
                        string alId = Json.Str(a, "albumId");
                        double seekMs = Json.Num(a, "seekMs");
                        int gen = Json.Int(a, "gen");
                        bool wm = Json.Bool(a, "webMode", tidalWebMode);
                        if (!IsDisposed) BeginInvoke((Action)async delegate
                        {
                            try
                            {
                                await EnsureTidalWeb(wm);
                                if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                                    await tidalWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                                        "window.__tidalLoad&&window.__tidalLoad({0},{1},{2},{3});", Json.Stringify(tid), seekMs, gen, Json.Stringify(alId)));
                            }
                            catch { }
                        });
                        return true;
                    }
                case "tidal.sdkCmd":
                    {
                        string cmd = Json.Str(a, "cmd");
                        double arg = Json.Num(a, "arg");
                        string str = Json.Str(a, "str");
                        if (cmd == "quality" && !string.IsNullOrEmpty(str)) tidalQuality = str;
                        if (!IsDisposed) BeginInvoke((Action)delegate
                        {
                            if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                                tidalWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                                    "window.__tidalCmd&&window.__tidalCmd({0},{1},{2});", Json.Stringify(cmd), arg, Json.Stringify(str)));
                        });
                        return true;
                    }
                case "tidal.openDialog":
                    {
                        string mode = Json.Str(a, "mode", "webLogin");
                        string url = Json.Str(a, "url", "https://tidal.com/");
                        string title = Json.Str(a, "title", "TIDAL");
                        if (!IsDisposed) BeginInvoke((Action)delegate { OpenTidalDialog(mode, url, title); });
                        return true;
                    }
                case "tidal.webSignOut":
                    if (!IsDisposed) BeginInvoke((Action)async delegate
                    {
                        try
                        {
                            if (uiWeb != null && uiWeb.CoreWebView2 != null)
                            {
                                uiWeb.CoreWebView2.CookieManager.DeleteCookies("sessionId", "https://tidal.com");
                                uiWeb.CoreWebView2.CookieManager.DeleteCookies("sessionId", "https://listen.tidal.com");
                            }
                        }
                        catch { }
                        if (tidalWeb != null)
                        {
                            Controls.Remove(tidalWeb);
                            try { tidalWeb.Dispose(); } catch { }
                            tidalWeb = null;
                        }
                        await Task.CompletedTask;
                    });
                    return true;

                // Local Music Share (Encrypted LAN/VPN Audio Streaming over Override TCP)
                case "localShare.registerHost":
                    return LocalShare.RegisterHostSession(Json.Arr(a, "trackIds"));
                case "localShare.registerRemote":
                    {
                        string sid = LocalShare.RegisterRemoteSession(
                            Json.Str(a, "host"), Json.Int(a, "port", OverrideService.DefaultTcpPort),
                            Json.Str(a, "acctTag"), Json.Str(a, "token"),
                            Json.Str(a, "peerId"), Json.Str(a, "peerName"));
                        return new Dictionary<string, object> { { "sessionId", sid } };
                    }

                // Allowlisted HTTPS GET (7 lyrics providers, Bandsintown, GitHub Releases)
                case "net.get":
                    return MediaServer.NetGet(Json.Str(a, "url"), Json.Str(a, "referer"), Json.Int(a, "timeout", 7000));

                // Cross-Device Encrypted Override
                case "override.config":
                    OverrideService.Configure(Json.Bool(a, "enabled", false), Json.Arr(a, "accounts"),
                        Json.Str(a, "deviceName", DeviceNames.GetLocalOfficialName()), Json.Str(a, "src"), Json.Bool(a, "playing"),
                        a != null && a.ContainsKey("customHosts") ? Json.Str(a, "customHosts") : null,
                        Json.Str(a, "ff", "pc"), Json.Str(a, "ownName", ""));
                    return OverrideService.SelfInfo();
                case "hasOverridePasskey":
                    return OverrideService.HasValidPasskey();
                case "get_override_passkey":
                    return OverrideService.Passkey();
                case "set_override_passkey":
                    if (!OverrideService.SetPasskey(Json.Str(a, "val"))) throw new ApiException("Passkey must be 6-128 characters");
                    return true;
                case "override.setBgPolicy":
                    overrideBgOpen = Json.Bool(a, "enabled", false);
                    if (!IsDisposed) BeginInvoke((Action)delegate
                    {
                        if (overrideBgOpen) EnsureTrayIcon();
                        else if (trayIcon != null) { try { trayIcon.Visible = false; trayIcon.Dispose(); } catch { } trayIcon = null; }
                    });
                    return overrideBgOpen;
                case "override.selfInfo":
                    return OverrideService.SelfInfo();
                case "override.peers":
                    return OverrideService.GetPeers();
                case "override.probe":
                    OverrideService.Probe();
                    return OverrideService.GetPeers();
                case "override.snapshot":
                    OverrideService.UpdateSnapshot(a);
                    return true;
                case "override.send":
                    return OverrideService.SendPayload(Json.Str(a, "host"), Json.Int(a, "port"),
                        Json.Str(a, "acctTag"), Json.Obj(a, "payload"));
                case "override.pull":
                    return OverrideService.RequestPull(Json.Str(a, "host"), Json.Int(a, "port"),
                        Json.Str(a, "acctTag"));
                case "override.control":
                    return OverrideService.SendPayload(Json.Str(a, "host"), Json.Int(a, "port"),
                        Json.Str(a, "acctTag"), Json.Obj(a, "payload"));
                case "device.resolveName":
                    return DeviceNames.ResolveFriendlyName(Json.Str(a, "name"));

                default:
                    throw new ApiException("Unknown method: " + method);
            }
        }

        void Reply(int id, bool ok, object data, string err)
        {
            if (id < 0 || IsDisposed || uiWeb == null) return;
            Dictionary<string, object> msg = new Dictionary<string, object>
            {
                { "id", id },
                { "ok", ok },
                { "data", data },
                { "error", err }
            };
            PostToUi(Json.Stringify(msg));
        }

        public void EmitEvent(string name, object data)
        {
            if (!uiReady || IsDisposed || uiWeb == null) return;
            Dictionary<string, object> msg = new Dictionary<string, object>
            {
                { "event", name },
                { "data", data }
            };
            PostToUi(Json.Stringify(msg));
        }

        void PostToUi(string json)
        {
            try
            {
                if (InvokeRequired) BeginInvoke((Action)delegate { PostToUi(json); });
                else if (!IsDisposed && uiWeb != null && uiWeb.CoreWebView2 != null) uiWeb.CoreWebView2.PostWebMessageAsJson(json);
            }
            catch { }
        }

        string BoundsFile { get { return Path.Combine(Program.DataDir, "window.json"); } }

        void LoadBounds()
        {
            try
            {
                if (!File.Exists(BoundsFile)) return;
                Dictionary<string, object> b = Json.Parse(File.ReadAllText(BoundsFile, Encoding.UTF8));
                int x = Json.Int(b, "x"), y = Json.Int(b, "y"), w = Json.Int(b, "w"), h = Json.Int(b, "h");
                if (w >= 520 && h >= 560)
                {
                    Rectangle r = new Rectangle(x, y, w, h);
                    foreach (Screen sc in Screen.AllScreens)
                    {
                        if (sc.WorkingArea.IntersectsWith(r)) { Bounds = r; break; }
                    }
                }
                if (Json.Bool(b, "max")) WindowState = FormWindowState.Maximized;
            }
            catch { }
        }

        void SaveBounds()
        {
            try
            {
                Rectangle r = (WindowState == FormWindowState.Normal)
                    ? Bounds
                    : ((lastNormalBounds.Width >= 400 && lastNormalBounds.Height >= 300) ? lastNormalBounds : RestoreBounds);
                Dictionary<string, object> b = new Dictionary<string, object>
                {
                    { "x", r.X }, { "y", r.Y }, { "w", r.Width }, { "h", r.Height },
                    { "max", WindowState == FormWindowState.Maximized }
                };
                File.WriteAllText(BoundsFile, Json.Stringify(b), new UTF8Encoding(false));
            }
            catch { }
        }
    }
}
