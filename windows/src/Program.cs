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
        static readonly List<string> FilesToOpen = new List<string>();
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
                Dictionary<string, object> command = new Dictionary<string, object>
                {
                    { "action", action ?? "open" },
                    { "peerId", IsValidPeerId(peerId) ? peerId : "" },
                    { "ts", ms }
                };
                string tempFile = CliCmdFile + ".tmp";
                File.WriteAllText(tempFile, Json.Stringify(command), new UTF8Encoding(false));
                if (File.Exists(CliCmdFile)) File.Delete(CliCmdFile);
                File.Move(tempFile, CliCmdFile);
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
                Dictionary<string, object> command = Json.Parse(raw);
                long nowMs = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;
                long writtenAt = Json.Long(command, "ts");
                if (Math.Abs(nowMs - writtenAt) > 15000) return false;
                string act = Json.Str(command, "action");
                string pid = Json.Str(command, "peerId");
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
            ReadArguments(args);
            try { SetCurrentProcessExplicitAppUserModelID("OneUIBook.Prism"); } catch { }
            System.Threading.Tasks.Task.Run(delegate { Smtc.RegisterAppIdentity("OneUIBook.Prism", "프리즘"); OpenedFiles.Register("프리즘"); });
            Directory.CreateDirectory(DataDir);

            OpenedFiles.Leave(FilesToOpen);
            string key = InstanceKey();
            bool created;
            mutex = new Mutex(true, "Local\\OneUIBookPrism_" + key, out created);
            if (!created)
            {
                if (!string.IsNullOrEmpty(PendingCliAction)) WriteCliCommand(PendingCliAction, PendingCliPeerId);
                WakeRunningInstance(key);
                return;
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            MediaServer.Start();
            PcUpdater.CleanUp();
            try { RunMainWindow(key); }
            catch (Exception ex)
            {
                MessageBox.Show(ex.Message, Texts.T("프리즘 시작 오류"));
            }
            finally
            {
                MediaServer.Stop();
                try { mutex.ReleaseMutex(); } catch { }
                mutex.Dispose();
            }
        }

        static void ReadArguments(string[] args)
        {
            DataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "OneUIBook", AppInfo.Id);
            string envData = Environment.GetEnvironmentVariable("ONEUI_PRISM_DATA");
            if (!string.IsNullOrEmpty(envData)) DataDir = Path.GetFullPath(envData);

            for (int i = 0; i < args.Length; i++)
            {
                if (args[i] == "--data-dir" && i + 1 < args.Length) DataDir = Path.GetFullPath(args[++i]);
#if PRISM_DEV_TOOLS
                else if (args[i] == "--test-script" && i + 1 < args.Length)
                {
                    string scriptPath = Path.GetFullPath(args[++i]);
                    if (File.Exists(scriptPath)) TestScript = scriptPath;
                }
                else if (args[i] == "--screenshot" && i + 1 < args.Length) Screenshot = Path.GetFullPath(args[++i]);
                else if (args[i] == "--test-exit") TestExit = true;
                else if (args[i] == "--test-width" && i + 1 < args.Length) int.TryParse(args[++i], out TestWidth);
                else if (args[i] == "--test-height" && i + 1 < args.Length) int.TryParse(args[++i], out TestHeight);
#endif
                else if (args[i] == "--override-pull" && i + 1 < args.Length)
                {
                    string peerId = (args[++i] ?? "").Trim();
                    if (IsValidPeerId(peerId)) { PendingCliAction = "pull"; PendingCliPeerId = peerId; }
                }
                else if (args[i] == "--override-open") PendingCliAction = "open";
                else if (!args[i].StartsWith("--") && OpenedFiles.IsMusic(args[i])) FilesToOpen.Add(Path.GetFullPath(args[i]));
            }
        }

        /// <summary>One running copy per data folder: the folder decides the name of the mutex and of the wake-up event.</summary>
        static string InstanceKey()
        {
            using (SHA256 sha = SHA256.Create())
                return BitConverter.ToString(sha.ComputeHash(Encoding.UTF8.GetBytes(DataDir.ToUpperInvariant()))).Replace("-", "").Substring(0, 20);
        }

        static void WakeRunningInstance(string key)
        {
            for (int attempt = 0; attempt < 15; attempt++)
            {
                try { using (EventWaitHandle ev = EventWaitHandle.OpenExisting("Local\\OneUIBookPrism_Act_" + key)) ev.Set(); return; }
                catch (WaitHandleCannotBeOpenedException) { Thread.Sleep(80); }
            }
        }

        static void RunMainWindow(string key)
        {
            using (EventWaitHandle signal = new EventWaitHandle(false, EventResetMode.AutoReset, "Local\\OneUIBookPrism_Act_" + key))
            {
                MainWindow window = new MainWindow();
                RegisteredWaitHandle waitHandle = ThreadPool.RegisterWaitForSingleObject(signal, delegate(object st, bool to)
                {
                    try { if (!window.IsDisposed) window.BeginInvoke((Action)delegate { window.HandleExternalActivation(); }); } catch { }
                }, null, Timeout.Infinite, false);
                Application.Run(window);
                waitHandle.Unregister(null);
            }
        }
    }

    public sealed partial class MainWindow : Form
    {
        CoreWebView2Environment env;
        System.Threading.Tasks.Task<CoreWebView2Environment> envTask;
        volatile bool ytmCookiesSyncedOnce;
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
            byte[] random = new byte[16];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(random);
            return BitConverter.ToString(random).Replace("-", "").ToLowerInvariant();
        }

        static bool ConstantTimeEquals(string a, string b)
        {
            if (a == null || b == null) return false;
            byte[] left = Encoding.UTF8.GetBytes(a);
            byte[] right = Encoding.UTF8.GetBytes(b);
            int diff = left.Length ^ right.Length;
            int len = Math.Min(left.Length, right.Length);
            for (int i = 0; i < len; i++) diff |= left[i] ^ right[i];
            return diff == 0;
        }

        static bool IsValidVideoId(string videoId)
        {
            return !string.IsNullOrEmpty(videoId) && Regex.IsMatch(videoId, "^[A-Za-z0-9_-]{6,20}$");
        }

        static bool IsHostMatch(string host, string domain)
        {
            return host.Equals(domain, StringComparison.OrdinalIgnoreCase)
                || host.EndsWith("." + domain, StringComparison.OrdinalIgnoreCase);
        }

        static bool IsYouTubeWebUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return false;
            Uri address;
            if (!Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != "https") return false;
            return IsHostMatch(address.Host ?? "", "youtube.com");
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
        [StructLayout(LayoutKind.Sequential)] struct POINT { public int X, Y; }
        [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(POINT point);
        [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr hWnd, uint flags);
        [DllImport("user32.dll")] static extern IntPtr MonitorFromPoint(POINT point, uint flags);
        [DllImport("user32.dll", EntryPoint = "GetWindowLongW")] static extern int GetWindowLong(IntPtr hWnd, int index);
        [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(IntPtr hWnd, int attribute, out int value, int size);
        const uint GA_ROOT = 2, MONITOR_DEFAULTTONULL = 0;
        const int GWL_EXSTYLE = -20, WS_EX_LAYERED = 0x80000, DWMWA_CLOAKED = 14;

        string resizeEdge = "";
        Rectangle resizeStartBounds;
        Point resizeStartCur;
        bool dragActive;
        Point dragStartLoc;
        Point dragStartCur;
        Rectangle lastNormalBounds;
        FormWindowState lastWinState = FormWindowState.Normal;
        bool restoringMinBounds;
        bool miniMode, miniWasMaximized;
        Size fullMinimumSize;
        Point? miniPlace;

        protected override Size SizeFromClientSize(Size clientSize)
        {
            return clientSize;
        }

        const int WM_NCCALCSIZE = 0x0083;
        const int WM_NCHITTEST = 0x0084;
        const int WM_SYSCOMMAND = 0x0112;
        const int WM_EXITSIZEMOVE = 0x0232;
        const int SC_MINIMIZE = 0xF020;
        const int SC_MAXIMIZE = 0xF030;
        const int WM_APPCOMMAND = 0x0319;
        const int WM_HOTKEY = 0x0312;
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

            SetInitialBounds();
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            // Start Rust streaming library prewarm + WebView2 environment in parallel with form creation
            NativeRust.PrewarmLibraryAsync(Library.IndexFile);
            envTask = CreateWebViewEnvironmentAsync();

            HookWindowEvents();
            HookServices();
            HookFileDrop();
            Shown += delegate { InitWebViews(); };
        }

        void SetInitialBounds()
        {
            double scale;
            using (Graphics graphics = Graphics.FromHwnd(IntPtr.Zero)) scale = graphics.DpiX / 96.0;
            Rectangle workArea = Screen.PrimaryScreen.WorkingArea;
            int width = (Program.TestScript != null && Program.TestWidth > 400) ? (int)(Program.TestWidth * scale) : Math.Min((int)(1280 * scale), workArea.Width - 48);
            int height = (Program.TestScript != null && Program.TestHeight > 400) ? (int)(Program.TestHeight * scale) : Math.Min((int)(840 * scale), workArea.Height - 64);
            ClientSize = new Size(width, height);
            MinimumSize = new Size((int)(620 * scale), (int)(480 * scale));
            Location = new Point(workArea.Left + (workArea.Width - width) / 2, workArea.Top + (workArea.Height - height) / 2);
            if (Program.TestScript == null) LoadBounds();
            if (WindowState == FormWindowState.Normal) lastNormalBounds = Bounds;
            lastWinState = WindowState;
        }

        void HookWindowEvents()
        {
            Resize += delegate
            {
                RestoreNormalBounds();
                lastWinState = WindowState;
                EmitEvent("window.state", new Dictionary<string, object> { { "maximized", WindowState == FormWindowState.Maximized } });
                SyncWindowVisibility();
            };
            VisibleChanged += delegate { SyncWindowVisibility(); };
            Activated += delegate { SyncWindowVisibility(); };
            coverTimer = new System.Windows.Forms.Timer { Interval = COVER_LOOK_MS, Enabled = true };
            coverTimer.Tick += delegate { SyncWindowVisibility(); };
            FormClosing += delegate(object sender, FormClosingEventArgs e)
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
            FormClosed += delegate { StopServices(); };
        }

        /// <summary>Coming back from minimized or maximized, the window returns to the size it had before.</summary>
        void RestoreNormalBounds()
        {
            if (miniMode || restoringMinBounds || WindowState != FormWindowState.Normal) return;
            if (lastWinState == FormWindowState.Normal || lastNormalBounds.Width < 400 || lastNormalBounds.Height < 300) return;
            BeginInvoke((Action)delegate
            {
                if (!IsDisposed && !miniMode && WindowState == FormWindowState.Normal && Bounds != lastNormalBounds)
                {
                    restoringMinBounds = true;
                    try { Bounds = lastNormalBounds; } finally { restoringMinBounds = false; }
                }
            });
        }

        void StopServices()
        {
            if (coverTimer != null) { coverTimer.Dispose(); coverTimer = null; }
            if (trayIcon != null) { try { trayIcon.Visible = false; trayIcon.Dispose(); } catch { } trayIcon = null; }
            OverrideService.Stop();
            AudioDevice.StopMonitor();
            Program.SetPlaybackKeepAlive(false);
            Smtc.Clear();
            if (spotifyWeb != null) { try { spotifyWeb.Dispose(); } catch { } }
            if (ytmWeb != null) { try { ytmWeb.Dispose(); } catch { } }
            if (uiWeb != null) { try { uiWeb.Dispose(); } catch { } }
        }

        void HookServices()
        {
            OverrideService.OnPeersChanged = delegate(List<Dictionary<string, object>> peers)
            {
                EmitEvent("override.peersChanged", peers);
            };
            OverrideService.OnIncomingOverride = OnIncomingOverride;
            OverrideService.OnRemoteControl = delegate(Dictionary<string, object> msg)
            {
                EmitEvent("override.remoteCmd", msg);
            };
            OverrideService.OnPullRequest = delegate(Dictionary<string, object> msg)
            {
                EmitEvent("override.pullRequest", msg);
            };

            System.Threading.Tasks.Task.Run(delegate
            {
                AudioDevice.StartMonitor(delegate(Dictionary<string, object> device)
                {
                    EmitEvent("audio.deviceChanged", device);
                });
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
        }

        void OnIncomingOverride(Dictionary<string, object> msg)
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
        }

        void HookFileDrop()
        {
            DragEnter += delegate(object sender, DragEventArgs e)
            {
                if (e.Data.GetDataPresent(DataFormats.FileDrop)) e.Effect = DragDropEffects.Copy;
            };
            DragDrop += delegate(object sender, DragEventArgs e)
            {
                string[] files = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (files != null && files.Length > 0)
                {
                    PlayDropped(files);
                }
            };
        }

        System.Windows.Forms.Timer openedFilesTimer;

        /// <summary>Waits a moment for the other files of the same selection, which arrive one by one.</summary>
        void PlayOpenedFiles()
        {
            if (openedFilesTimer == null)
            {
                openedFilesTimer = new System.Windows.Forms.Timer { Interval = 450 };
                openedFilesTimer.Tick += delegate
                {
                    openedFilesTimer.Stop();
                    string[] files = OpenedFiles.Collect();
                    if (files.Length > 0) PlayDropped(files);
                };
            }
            openedFilesTimer.Stop();
            openedFilesTimer.Start();
        }

        void PlayDropped(string[] paths)
        {
            Task.Run(delegate
            {
                List<Dictionary<string, object>> tracks = Library.ImportDroppedPaths(paths);
                if (tracks.Count > 0) EmitEvent("drop.tracks", tracks);
            });
        }

        /// <summary>Files dropped on the page, which covers the whole window; the page itself never sees their paths.</summary>
        static string[] DroppedPaths(CoreWebView2WebMessageReceivedEventArgs e)
        {
            List<string> paths = new List<string>();
            foreach (object item in e.AdditionalObjects)
            {
                CoreWebView2File file = item as CoreWebView2File;
                if (file != null && !string.IsNullOrEmpty(file.Path)) paths.Add(file.Path);
            }
            return paths.ToArray();
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            try
            {
                MARGINS margins = new MARGINS { cxLeftWidth = 1, cxRightWidth = 1, cyTopHeight = 1, cyBottomHeight = 1 };
                DwmExtendFrameIntoClientArea(Handle, ref margins);
                ApplyDwmCornerAndTheme(false);
            }
            catch { }
            if (hotkeysOn) RegisterHotkeys();   // the keys belong to the window handle
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == WM_NCCALCSIZE) { FitClientArea(ref m); return; }
            if (m.Msg == WM_SYSCOMMAND)
            {
                int cmd = m.WParam.ToInt32() & 0xFFF0;
                if (cmd == SC_MINIMIZE || cmd == SC_MAXIMIZE) RememberNormalBounds();
            }
            if (m.Msg == WM_EXITSIZEMOVE) RememberNormalBounds();
            if (m.Msg == WM_HOTKEY) { SendHotkey(m.WParam.ToInt32()); return; }
            if (m.Msg == WM_NCHITTEST && !miniMode && WindowState == FormWindowState.Normal)
            {
                base.WndProc(ref m);
                int edge = ResizeEdgeAt(m.LParam.ToInt32());
                if (edge != 0) m.Result = (IntPtr)edge;
                return;
            }
            if (m.Msg == WM_APPCOMMAND && SendAppCommand(((int)m.LParam >> 16) & 0xFFF)) { m.Result = (IntPtr)1; return; }
            base.WndProc(ref m);
        }

        void RememberNormalBounds()
        {
            if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
        }

        /// <summary>The page draws the title bar, so the client area is the whole window; maximized, it stops at the taskbar.</summary>
        void FitClientArea(ref Message m)
        {
            if (m.WParam != IntPtr.Zero && (IsZoomed(Handle) || WindowState == FormWindowState.Maximized))
            {
                NCCALCSIZE_PARAMS sizes = (NCCALCSIZE_PARAMS)Marshal.PtrToStructure(m.LParam, typeof(NCCALCSIZE_PARAMS));
                Rectangle workArea = Screen.FromHandle(Handle).WorkingArea;
                sizes.rgrc0.left = workArea.Left;
                sizes.rgrc0.top = workArea.Top;
                sizes.rgrc0.right = workArea.Right;
                sizes.rgrc0.bottom = workArea.Bottom;
                Marshal.StructureToPtr(sizes, m.LParam, false);
            }
            m.Result = IntPtr.Zero;
        }

        /// <summary>The hit-test code of the window edge or corner under a screen point, 0 in the middle.</summary>
        int ResizeEdgeAt(int packedPoint)
        {
            int screenX = (short)(packedPoint & 0xFFFF), screenY = (short)((packedPoint >> 16) & 0xFFFF);
            Point point = PointToClient(new Point(screenX, screenY));
            int edge = 8, corner = 12;
            bool left = point.X < edge, right = point.X >= ClientSize.Width - edge;
            bool top = point.Y < edge, bottom = point.Y >= ClientSize.Height - edge;
            bool nearLeft = point.X < corner, nearRight = point.X >= ClientSize.Width - corner;
            bool nearTop = point.Y < corner, nearBottom = point.Y >= ClientSize.Height - corner;
            if (top && left || (nearLeft && nearTop)) return HTTOPLEFT;
            if (top && right || (nearRight && nearTop)) return HTTOPRIGHT;
            if (bottom && left || (nearLeft && nearBottom)) return HTBOTTOMLEFT;
            if (bottom && right || (nearRight && nearBottom)) return HTBOTTOMRIGHT;
            if (left) return HTLEFT;
            if (right) return HTRIGHT;
            if (top) return HTTOP;
            return bottom ? HTBOTTOM : 0;
        }

        /// <summary>Back / forward and media buttons of a mouse or keyboard; false when Windows should handle it.</summary>
        bool SendAppCommand(int command)
        {
            if (command == APPCOMMAND_BROWSER_BACKWARD) EmitEvent("nav.back", true);
            else if (command == APPCOMMAND_BROWSER_FORWARD) EmitEvent("nav.forward", true);
            else if (command == APPCOMMAND_MEDIA_PLAY_PAUSE) EmitEvent("media.key", "toggle");
            else if (command == APPCOMMAND_MEDIA_NEXTTRACK) EmitEvent("media.key", "next");
            else if (command == APPCOMMAND_MEDIA_PREVIOUSTRACK) EmitEvent("media.key", "prev");
            else if (command == APPCOMMAND_MEDIA_STOP) EmitEvent("media.key", "pause");
            else return false;
            return true;
        }

        void ApplyDwmCornerAndTheme(bool dark)
        {
            try
            {
                int corner = 2; // DWMWCP_ROUND
                DwmSetWindowAttribute(Handle, 33, ref corner, sizeof(int));
                int d = dark ? 1 : 0;
                DwmSetWindowAttribute(Handle, 20, ref d, sizeof(int));
                Color background = dark ? Color.Black : Color.FromArgb(245, 246, 250);
                BackColor = background;
                if (uiWeb != null) uiWeb.DefaultBackgroundColor = background;
            }
            catch { }
        }

        /// <summary>The tray texts in the language of the app; again when the page changes it.</summary>
        void NameTray()
        {
            if (trayIcon == null || trayIcon.ContextMenuStrip == null) return;
            trayIcon.Text = Texts.T("프리즘 · 오버라이드 대기 중");
            trayIcon.ContextMenuStrip.Items[0].Text = Texts.T("프리즘 열기");
            trayIcon.ContextMenuStrip.Items[1].Text = Texts.T("끝내기");
        }

        void EnsureTrayIcon()
        {
            if (trayIcon != null || Program.TestScript != null) return;
            try
            {
                trayIcon = new NotifyIcon
                {
                    Icon = Icon ?? SystemIcons.Application,
                    Visible = true
                };
                ContextMenuStrip menu = new ContextMenuStrip();
                menu.Items.Add("", null, delegate { BeginInvoke((Action)delegate { BringToFrontWindow(true); }); });
                menu.Items.Add("", null, delegate { explicitExit = true; BeginInvoke((Action)delegate { Close(); }); });
                trayIcon.ContextMenuStrip = menu;
                NameTray();
                trayIcon.DoubleClick += delegate { BeginInvoke((Action)delegate { BringToFrontWindow(true); }); };
            }
            catch { }
        }

        const int COVER_LOOK_MS = 500, COVER_GRID = 5;
        System.Windows.Forms.Timer coverTimer;
        bool lastUiVisible = true, lastUiSeen = true;
        void SyncWindowVisibility()
        {
            bool visible = Visible && WindowState != FormWindowState.Minimized, seen = visible && !IsCovered();
            OverrideService.SetUiForeground(visible);
            if (seen != lastUiSeen)
            {
                lastUiSeen = seen;
                try { EmitEvent("window.visibility", new Dictionary<string, object> { { "hidden", !seen } }); } catch { }
            }
            if (visible == lastUiVisible) return;
            lastUiVisible = visible;
            RestUiPage(!visible);
            try
            {
                if (ytmWeb != null && ytmWeb.CoreWebView2 != null)
                    ytmWeb.CoreWebView2.ExecuteScriptAsync("window.__pWinBg=" + (visible ? "false" : "true") + ";");
            }
            catch { }
        }

        /// <summary>
        /// Whether other windows lie over all of this one, or it is on another desktop: nothing needs to move then. A window that may be
        /// see-through does not count, and the last picture stays, so a corner that comes free is never empty.
        /// </summary>
        bool IsCovered()
        {
            int cloaked;
            if (DwmGetWindowAttribute(Handle, DWMWA_CLOAKED, out cloaked, sizeof(int)) == 0 && cloaked != 0) return true;
            Rectangle box = Bounds;
            bool onScreen = false;
            for (int i = 0; i < COVER_GRID * COVER_GRID; i++)
            {
                POINT at;
                at.X = box.Left + (box.Width - 1) * (2 * (i % COVER_GRID) + 1) / (2 * COVER_GRID);
                at.Y = box.Top + (box.Height - 1) * (2 * (i / COVER_GRID) + 1) / (2 * COVER_GRID);
                if (MonitorFromPoint(at, MONITOR_DEFAULTTONULL) == IntPtr.Zero) continue;
                onScreen = true;
                IntPtr top = GetAncestor(WindowFromPoint(at), GA_ROOT);
                if (top == IntPtr.Zero || top == Handle || (GetWindowLong(top, GWL_EXSTYLE) & WS_EX_LAYERED) != 0) return false;
            }
            return onScreen;
        }

        /// <summary>
        /// A page nobody sees draws nothing, gives its pictures back and is asked to hold less memory. Its scripts and the sound go on.
        /// </summary>
        void RestUiPage(bool rest)
        {
            if (uiWeb == null || uiWeb.CoreWebView2 == null) return;
            try
            {
                uiWeb.Visible = !rest;
                uiWeb.CoreWebView2.MemoryUsageTargetLevel = rest ? CoreWebView2MemoryUsageTargetLevel.Low : CoreWebView2MemoryUsageTargetLevel.Normal;
                if (!rest) BeginInvoke((Action)delegate { if (!IsDisposed && Form.ActiveForm == this) uiWeb.Focus(); });   // the keys belong to the page again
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
            if (uiReady) PlayOpenedFiles();
            string action, peerId;
            if (Program.ConsumeCliCommand(out action, out peerId) && action == "pull" && Program.IsValidPeerId(peerId))
            {
                if (uiReady) EmitEvent("override.pullById", peerId);
                else queuedCliPullPeerId = peerId;
            }
        }

        public void BringToFrontWindow(bool wakeOverride = false)
        {
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            Show();
            Activate();
            if (wakeOverride)
            {
                try { TopMost = true; TopMost = miniMode; } catch { }
            }
            try { SetForegroundWindow(Handle); } catch { }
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
            if (method == "lib.drop") { PlayDropped(DroppedPaths(e)); return; }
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

        void Reply(int id, bool ok, object data, string error)
        {
            if (id < 0 || IsDisposed || uiWeb == null) return;
            RawJsonResult raw = data as RawJsonResult;
            if (ok && raw != null)
            {
                PostToUi("{\"id\":" + id + ",\"ok\":true,\"data\":" + raw.Json + ",\"error\":null}");
                return;
            }
            Dictionary<string, object> msg = new Dictionary<string, object>
            {
                { "id", id },
                { "ok", ok },
                { "data", data },
                { "error", error }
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
                Dictionary<string, object> saved = Json.Parse(File.ReadAllText(BoundsFile, Encoding.UTF8));
                int x = Json.Int(saved, "x"), y = Json.Int(saved, "y"), w = Json.Int(saved, "w"), h = Json.Int(saved, "h");
                if (w >= 520 && h >= 560)
                {
                    Rectangle bounds = new Rectangle(x, y, w, h);
                    foreach (Screen screen in Screen.AllScreens)
                    {
                        if (screen.WorkingArea.IntersectsWith(bounds)) { Bounds = bounds; break; }
                    }
                }
                if (Json.Bool(saved, "max")) WindowState = FormWindowState.Maximized;
            }
            catch { }
        }

        void SaveBounds()
        {
            try
            {
                Rectangle bounds = (WindowState == FormWindowState.Normal && !miniMode)
                    ? Bounds
                    : ((lastNormalBounds.Width >= 400 && lastNormalBounds.Height >= 300) ? lastNormalBounds : RestoreBounds);
                Dictionary<string, object> saved = new Dictionary<string, object>
                {
                    { "x", bounds.X }, { "y", bounds.Y }, { "w", bounds.Width }, { "h", bounds.Height },
                    { "max", miniMode ? miniWasMaximized : WindowState == FormWindowState.Maximized }
                };
                File.WriteAllText(BoundsFile, Json.Stringify(saved), new UTF8Encoding(false));
            }
            catch { }
        }
    }
}