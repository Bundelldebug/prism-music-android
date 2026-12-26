using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace PrismPC
{
    /// <summary>The visible UI page, the hidden Spotify / TIDAL / YouTube Music players and their sign-in windows.</summary>
    public sealed partial class MainWindow
    {
        Task<CoreWebView2Environment> CreateWebViewEnvironmentAsync()
        {
            bool devTools;
            string browserArgs = BrowserArguments(out devTools);
            string wvData = Path.Combine(Program.DataDir, "webview2");
            Directory.CreateDirectory(wvData);
            return CoreWebView2Environment.CreateAsync(null, wvData, new CoreWebView2EnvironmentOptions(browserArgs));
        }

        async void InitWebViews()
        {
            try
            {
                bool devTools;
                BrowserArguments(out devTools);
                env = envTask != null ? await envTask : await CreateWebViewEnvironmentAsync();

                uiWeb = new WebView2();
                uiWeb.Dock = DockStyle.Fill;
                uiWeb.DefaultBackgroundColor = BackColor;
                Controls.Add(uiWeb);
                await uiWeb.EnsureCoreWebView2Async(env);

                CoreWebView2 core = uiWeb.CoreWebView2;
                LockDownUiPage(core, devTools);
                string appDir = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app");
                core.SetVirtualHostNameToFolderMapping("prism.local", appDir, CoreWebView2HostResourceAccessKind.Allow);
                core.SetVirtualHostNameToFolderMapping("art.prism.local", Library.ArtDir, CoreWebView2HostResourceAccessKind.Allow);
                core.SetVirtualHostNameToFolderMapping("covers.prism.local", Library.CustomCoverDir, CoreWebView2HostResourceAccessKind.Allow);
                core.WebMessageReceived += OnUiMessage;
                core.NavigationCompleted += async delegate
                {
                    uiReady = true;
                    try { await RefreshYtmCookiesFromWebViewAsync(); ytmCookiesSyncedOnce = true; } catch { }
                    DeliverPendingEvents();
#if PRISM_DEV_TOOLS
                    await RunTestScript(core);
#endif
                };
                core.Navigate("https://prism.local/index.html");
                ConnectMediaControls(appDir);
            }
            catch (Exception ex)
            {
                MessageBox.Show(Texts.T("WebView2 초기화 실패: ") + ex.Message, AppInfo.Title);
            }
        }

        static string BrowserArguments(out bool devTools)
        {
            // HardwareMediaKeyHandling disabled so WebView2 never leaks prism.local/__spotify_sdk.html;
            // IntensiveWakeUpThrottling/CalculateNativeWinOcclusion disabled so background/minimized playback never freezes.
            string browserArgs = "--use-angle=d3d11 --ignore-gpu-blocklist --enable-zero-copy --enable-native-gpu-memory-buffers --autoplay-policy=no-user-gesture-required --disable-features=HardwareMediaKeyHandling,MediaSessionService,IntensiveWakeUpThrottling,CalculateNativeWinOcclusion,OptGuideOnDeviceModel --disable-background-timer-throttling --disable-renderer-backgrounding --disable-backgrounding-occluded-windows";
            // Windows asks the network for a .local name and waits two seconds for an answer: these names only exist inside the app.
            browserArgs += " --host-resolver-rules=\"MAP prism.local 127.0.0.1, MAP *.prism.local 127.0.0.1\"";
            devTools = false;
#if PRISM_DEV_TOOLS
            string dbgPort = Environment.GetEnvironmentVariable("PRISM_DEBUG_PORT");
            int parsedDbgPort = 0;
            devTools = !string.IsNullOrEmpty(dbgPort) && int.TryParse(dbgPort, out parsedDbgPort) && parsedDbgPort >= 1024 && parsedDbgPort <= 65535;
            if (devTools) browserArgs += " --remote-debugging-port=" + parsedDbgPort;
#endif
            return browserArgs;
        }

        static void LockDownUiPage(CoreWebView2 core, bool devTools)
        {
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.AreDevToolsEnabled = devTools;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.IsZoomControlEnabled = false;
            core.Settings.IsSwipeNavigationEnabled = false;
            core.Settings.IsNonClientRegionSupportEnabled = false;
            core.Settings.AreHostObjectsAllowed = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            core.Settings.IsGeneralAutofillEnabled = false;
            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                string address = e.Uri ?? "";
                if (!address.Equals("about:blank", StringComparison.OrdinalIgnoreCase) && !address.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase))
                    e.Cancel = true;
            };
            core.NewWindowRequested += delegate(object sender, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
            core.PermissionRequested += delegate(object sender, CoreWebView2PermissionRequestedEventArgs e) { e.State = CoreWebView2PermissionState.Deny; };
        }

        void ConnectMediaControls(string appDir)
        {
            string icoPath = Path.Combine(appDir, "assets", "icon.ico");
            Smtc.SetWindowAppId(Handle, "OneUIBook.Prism", Application.ExecutablePath, File.Exists(icoPath) ? icoPath : Application.ExecutablePath, "프리즘");
            Smtc.Init(Handle, delegate(string cmd, double arg)
            {
                if (cmd == "seek") EmitEvent("media.seek", Math.Round(arg * 1000.0));
                else EmitEvent("media.key", cmd);
            });
        }

        /// <summary>Hands the page what arrived before it was ready: a pull asked for on the command line, an incoming Override.</summary>
        void DeliverPendingEvents()
        {
            PlayOpenedFiles();
            string cliAct, cliPid;
            if (!string.IsNullOrEmpty(queuedCliPullPeerId))
            {
                string peerId = queuedCliPullPeerId;
                queuedCliPullPeerId = "";
                EmitEvent("override.pullById", peerId);
            }
            else if (Program.ConsumeCliCommand(out cliAct, out cliPid) && cliAct == "pull" && Program.IsValidPeerId(cliPid))
            {
                EmitEvent("override.pullById", cliPid);
            }
            if (pendingIncomingOverride != null)
            {
                Dictionary<string, object> incoming = pendingIncomingOverride;
                pendingIncomingOverride = null;
                EmitEvent("override.incoming", incoming);
            }
        }

#if PRISM_DEV_TOOLS
        async Task RunTestScript(CoreWebView2 core)
        {
            if (string.IsNullOrEmpty(Program.TestScript) || !File.Exists(Program.TestScript)) return;
            try
            {
                await Task.Delay(900);
                string script = File.ReadAllText(Program.TestScript, Encoding.UTF8);
                await core.ExecuteScriptAsync(script);
                await Task.Delay(1100);
                if (!string.IsNullOrEmpty(Program.Screenshot))
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(Program.Screenshot));
                    using (FileStream file = File.Create(Program.Screenshot))
                        await core.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png, file);
                }
                string result = await core.ExecuteScriptAsync("JSON.stringify(window.__testResult || {ok:true})");
                Console.WriteLine(result);
                if (Program.TestExit) Close();
            }
            catch (Exception ex) { Console.WriteLine("TEST_ERR: " + ex.Message); if (Program.TestExit) Close(); }
        }
#endif

        static void DenySensitivePermission(object sender, CoreWebView2PermissionRequestedEventArgs e)
        {
            if (IsSensitivePermission(e.PermissionKind)) e.State = CoreWebView2PermissionState.Deny;
        }

        /// <summary>Reads a message of one of our hidden pages; null when its nonce is not the one given to that page.</summary>
        static Dictionary<string, object> ReadBridgeMessage(CoreWebView2WebMessageReceivedEventArgs e, string nonce)
        {
            Dictionary<string, object> msg = Json.Parse(e.TryGetWebMessageAsString());
            if (!ConstantTimeEquals(Json.Str(msg, "nonce"), nonce)) return null;
            msg.Remove("nonce");
            return msg;
        }

        /// <summary>A media key pressed inside a hidden page goes to the UI page; false for any other message.</summary>
        bool ForwardMediaKey(Dictionary<string, object> msg)
        {
            if (Json.Str(msg, "type") != "mediaKey") return false;
            string cmd = Json.Str(msg, "cmd");
            if (cmd == "seek") EmitEvent("media.seek", Json.Num(msg, "arg"));
            else EmitEvent("media.key", cmd);
            return true;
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
            LockDownSpotifyPage(core);

            string sdkHtml = SpotifySdkPage(deviceName);
            core.AddWebResourceRequestedFilter("https://prism.local/__spotify_sdk.html*", CoreWebView2WebResourceContext.Document);
            core.WebResourceRequested += delegate(object sender, CoreWebView2WebResourceRequestedEventArgs e)
            {
                if (!e.Request.Uri.StartsWith("https://prism.local/__spotify_sdk.html", StringComparison.OrdinalIgnoreCase)) return;
                MemoryStream page = new MemoryStream(Encoding.UTF8.GetBytes(sdkHtml));
                e.Response = env.CreateWebResourceResponse(page, 200, "OK", "Content-Type: text/html; charset=utf-8");
            };

            core.WebMessageReceived += delegate(object sender, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (e.Source == null || !e.Source.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase)) return;
                try
                {
                    Dictionary<string, object> msg = ReadBridgeMessage(e, spotifyBridgeNonce);
                    if (msg != null && !ForwardMediaKey(msg)) EmitEvent("spotify.sdk", msg);
                }
                catch { }
            };

            core.Navigate("https://prism.local/__spotify_sdk.html");
        }

        string SpotifySdkPage(string deviceName)
        {
            string safeName = (string.IsNullOrEmpty(deviceName) ? ("Prism (" + DeviceNames.GetLocalOfficialName() + ")") : deviceName)
                .Replace("\\", "\\\\").Replace("'", "\\'").Replace("<", "").Replace(">", "");
            return SPOTIFY_SDK_HTML.Replace("__PRISM_SPOTIFY_NONCE__", spotifyBridgeNonce).Replace("__PRISM_DEVICE_NAME__", safeName);
        }

        void LockDownSpotifyPage(CoreWebView2 core)
        {
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.IsScriptEnabled = true;
            core.Settings.AreHostObjectsAllowed = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            core.Settings.IsGeneralAutofillEnabled = false;
            spotifyBridgeNonce = NewNonce();

            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                string address = e.Uri ?? "";
                if (!address.Equals("about:blank", StringComparison.OrdinalIgnoreCase) && !address.StartsWith("https://prism.local/__spotify_sdk.html", StringComparison.OrdinalIgnoreCase))
                    e.Cancel = true;
            };
            core.NewWindowRequested += delegate(object sender, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
            core.PermissionRequested += delegate(object sender, CoreWebView2PermissionRequestedEventArgs e)
            {
                if (IsSensitivePermission(e.PermissionKind)) { e.State = CoreWebView2PermissionState.Deny; return; }
                Uri origin;
                if (Uri.TryCreate(e.Uri, UriKind.Absolute, out origin) && origin.Scheme == "https")
                {
                    string host = origin.Host.ToLowerInvariant();
                    if (host == "prism.local" || IsHostMatch(host, "scdn.co") || IsHostMatch(host, "spotify.com") || IsHostMatch(host, "spotifycdn.com"))
                    {
                        e.State = CoreWebView2PermissionState.Allow;
                        return;
                    }
                }
                e.State = CoreWebView2PermissionState.Deny;
            };
        }

        // ------------------------------------------------------------------ Hidden TIDAL WebView2 (tidal.com Web Player or @tidal-music/player SDK)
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
                Size size = wantWebMode ? new Size(1024, 720) : new Size(320, 180);
                Point location = wantWebMode ? new Point(-2000, -2000) : new Point(-400, -400);
                tidalWeb = new WebView2 { Location = location, Size = size, Visible = true, TabStop = false };
                Controls.Add(tidalWeb);
                tidalWeb.SendToBack();
                await tidalWeb.EnsureCoreWebView2Async(env);
            }
            finally { wvInitLock.Release(); }

            CoreWebView2 core = tidalWeb.CoreWebView2;
            LockDownTidalPage(core);
            if (wantWebMode) OpenTidalWebPlayer(core);
            else OpenTidalSdkPage(core);
        }

        void LockDownTidalPage(CoreWebView2 core)
        {
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.IsWebMessageEnabled = true;

            core.PermissionRequested += delegate(object sender, CoreWebView2PermissionRequestedEventArgs e)
            {
                Uri page;
                if (Uri.TryCreate(e.Uri, UriKind.Absolute, out page) && page.Scheme == "https")
                {
                    string host = (page.Host ?? "").ToLowerInvariant();
                    if (!IsSensitivePermission(e.PermissionKind)
                        && (host == "prism.local" || IsHostMatch(host, "tidal.com") || host == "cdn.jsdelivr.net" || host == "esm.sh" || host == "unpkg.com"))
                    {
                        e.State = CoreWebView2PermissionState.Allow;
                        return;
                    }
                }
                e.State = CoreWebView2PermissionState.Deny;
            };
        }

        static bool IsTidalWebUrl(string url)
        {
            return url.StartsWith("https://tidal.com/", StringComparison.OrdinalIgnoreCase)
                || url.StartsWith("https://listen.tidal.com/", StringComparison.OrdinalIgnoreCase);
        }

        void OpenTidalWebPlayer(CoreWebView2 core)
        {
            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                Uri target;
                if (!Uri.TryCreate(e.Uri ?? "", UriKind.Absolute, out target) || target.Scheme != "https" || !IsHostMatch(target.Host ?? "", "tidal.com"))
                    e.Cancel = true;
            };
            core.NavigationCompleted += async delegate
            {
                try
                {
                    if (IsTidalWebUrl(core.Source ?? ""))
                        await core.ExecuteScriptAsync(TIDAL_WEB_BRIDGE_JS.Replace("__PRISM_TIDAL_NONCE__", tidalBridgeNonce));
                }
                catch { }
            };
            core.WebMessageReceived += delegate(object sender, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (IsTidalWebUrl(e.Source ?? "")) ForwardTidalMessage(e);
            };
            core.Navigate("https://tidal.com/");
        }

        void ForwardTidalMessage(CoreWebView2WebMessageReceivedEventArgs e)
        {
            try
            {
                Dictionary<string, object> msg = ReadBridgeMessage(e, tidalBridgeNonce);
                if (msg != null) EmitEvent("tidal.sdk", msg);
            }
            catch { }
        }

        void OpenTidalSdkPage(CoreWebView2 core)
        {
            string tidalHtml = TIDAL_SDK_HTML.Replace("__PRISM_TIDAL_NONCE__", tidalBridgeNonce).Replace("__PRISM_TIDAL_QUALITY__", tidalQuality);
            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                string address = e.Uri ?? "";
                if (!address.StartsWith("https://prism.local/__tidal_sdk.html", StringComparison.OrdinalIgnoreCase)) e.Cancel = true;
            };
            core.AddWebResourceRequestedFilter("https://prism.local/__tidal_sdk.html*", CoreWebView2WebResourceContext.Document);
            core.AddWebResourceRequestedFilter("https://cdn.jsdelivr.net/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("https://esm.sh/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("https://unpkg.com/*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += delegate(object sender, CoreWebView2WebResourceRequestedEventArgs e)
            {
                if (e.Request.Uri.StartsWith("https://prism.local/__tidal_sdk.html", StringComparison.OrdinalIgnoreCase))
                {
                    MemoryStream ms = new MemoryStream(Encoding.UTF8.GetBytes(tidalHtml));
                    e.Response = env.CreateWebResourceResponse(ms, 200, "OK", "Content-Type: text/html; charset=utf-8");
                    return;
                }
                if (!IsTidalSdkRequestAllowed(e.Request.Uri))
                    e.Response = env.CreateWebResourceResponse(new MemoryStream(new byte[0]), 403, "Forbidden", "");
            };
            core.WebMessageReceived += delegate(object sender, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (e.Source != null && e.Source.StartsWith("https://prism.local/", StringComparison.OrdinalIgnoreCase)) ForwardTidalMessage(e);
            };
            core.Navigate("https://prism.local/__tidal_sdk.html");
        }

        /// <summary>Only the TIDAL player package may come from the script CDNs; other hosts are not filtered here.</summary>
        static bool IsTidalSdkRequestAllowed(string url)
        {
            Uri uri;
            if (!Uri.TryCreate(url, UriKind.Absolute, out uri)) return true;
            string host = (uri.Host ?? "").ToLowerInvariant();
            string path = uri.AbsolutePath ?? "";
            if (host == "cdn.jsdelivr.net")
                return path.StartsWith("/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/", StringComparison.Ordinal);
            if (host == "esm.sh")
                return path == "/@tidal-music/player@" + TIDAL_SDK_VER
                    || path.StartsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/", StringComparison.Ordinal)
                    || (path.StartsWith("/@tidal-music/", StringComparison.Ordinal) && path.Contains("@"))
                    || (path.StartsWith("/v", StringComparison.Ordinal) && path.Contains("/@tidal-music/"))
                    || path.StartsWith("/node/", StringComparison.Ordinal);
            if (host == "unpkg.com")
                return path.StartsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/", StringComparison.Ordinal);
            return true;
        }

        // ------------------------------------------------------------------ In-App TIDAL WebView2 Dialog (Login / Settings / Dashboard / OAuth)
        void OpenTidalDialog(string mode, string url, string title)
        {
            TidalDialog dialog = new TidalDialog { Mode = mode, Window = new Form(), Web = new WebView2 { Dock = DockStyle.Fill } };
            dialog.Window.Text = string.IsNullOrEmpty(title) ? "TIDAL" : title;
            dialog.Window.Size = new Size(980, 740);
            dialog.Window.StartPosition = FormStartPosition.CenterParent;
            dialog.Window.Icon = Icon;
            dialog.Window.Controls.Add(dialog.Web);
            if (mode == "webLogin" || mode == "webSettings") dialog.Window.Controls.Add(MakeTidalDialogBar(dialog));

            dialog.Window.Shown += async delegate
            {
                try
                {
                    await dialog.Web.EnsureCoreWebView2Async(env);
                    CoreWebView2 core = dialog.Web.CoreWebView2;
                    core.Settings.AreDevToolsEnabled = false;
                    core.Settings.AreHostObjectsAllowed = false;
                    core.PermissionRequested += DenySensitivePermission;
                    core.NavigationCompleted += async delegate
                    {
                        if (dialog.Done) return;
                        try { await CloseTidalDialogWhenDone(dialog, core); } catch { }
                    };
                    core.Navigate(url);
                }
                catch { }
            };
            dialog.Window.FormClosed += delegate { try { dialog.Web.Dispose(); } catch { } };
            dialog.Window.Show(this);
        }

        sealed class TidalDialog
        {
            public string Mode;
            public Form Window;
            public WebView2 Web;
            public bool Done;
        }

        Panel MakeTidalDialogBar(TidalDialog dialog)
        {
            Panel topBar = new Panel { Dock = DockStyle.Top, Height = 44, BackColor = Color.FromArgb(24, 24, 28) };
            Button saveBtn = new Button
            {
                Text = Texts.T(dialog.Mode == "webLogin" ? "로그인 완료" : "저장"),
                Dock = DockStyle.Right,
                Width = 110,
                FlatStyle = FlatStyle.Flat,
                ForeColor = Color.White,
                BackColor = Color.FromArgb(224, 48, 72)
            };
            saveBtn.FlatAppearance.BorderSize = 0;
            saveBtn.Click += async delegate
            {
                if (dialog.Done) return;
                dialog.Done = true;
                string detected = "";
                if (dialog.Mode == "webSettings" && dialog.Web.CoreWebView2 != null)
                {
                    try
                    {
                        string raw = await dialog.Web.CoreWebView2.ExecuteScriptAsync(DETECT_TIDAL_QUALITY_JS);
                        detected = (raw ?? "").Trim().Trim('"');
                    }
                    catch { }
                }
                EmitEvent("tidal.webDialogDone", new Dictionary<string, object> { { "mode", dialog.Mode }, { "quality", detected } });
                dialog.Window.Close();
            };
            topBar.Controls.Add(saveBtn);
            return topBar;
        }

        /// <summary>Closes the window by itself after the sign-in has finished.</summary>
        async Task CloseTidalDialogWhenDone(TidalDialog dialog, CoreWebView2 core)
        {
            string url = core.Source ?? "";
            if (dialog.Mode == "oauth" && url.StartsWith("http://127.0.0.1:", StringComparison.OrdinalIgnoreCase) && url.Contains("/tidal-callback"))
            {
                dialog.Done = true;
                await Task.Delay(400);
                if (!dialog.Window.IsDisposed) dialog.Window.Close();
                return;
            }
            if (dialog.Mode != "webLogin" || !IsTidalWebUrl(url)) return;
            await Task.Delay(800);
            if (dialog.Done || dialog.Window.IsDisposed) return;
                string signedIn = await core.ExecuteScriptAsync("(function(){try{return !!(document.querySelector('[data-test^=\"profile-image-button\"],[data-test^=\"header-profile-menu-button\"],#footerPlayer')&&!document.querySelector('a[href*=\"login.tidal.com\"]'));}catch(e){return false;}})()");
            if (signedIn != "true") return;
            dialog.Done = true;
            EmitEvent("tidal.webDialogDone", new Dictionary<string, object> { { "mode", "webLogin" }, { "quality", "" } });
            dialog.Window.Close();
        }

        // ------------------------------------------------------------------ Hidden YouTube Music Official HTML5 WebView2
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
            string address = rawUrl.ToLowerInvariant();
            if (address.Contains("googlevideo.com/videoplayback")) return false;
            if (address.Contains("/youtubei/v1/player") || address.Contains("/youtubei/v1/next") || address.Contains("/youtubei/v1/browse")) return false;
            return address.Contains("doubleclick.net")
                || address.Contains("googlesyndication.com")
                || address.Contains("googleadservices.com")
                || address.Contains("adservice.google.");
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
                LockDownYtmPage(core);
                BlockYtmAds(core);
                ytmBridgeNonce = NewNonce();
                await RegisterYtmBridgeScriptAsync(core);
                LimitYtmNavigation(core);
                KeepYtmBridgeInSync(core);
                ytmWebReady = true;
            }
            finally { wvInitLock.Release(); }
        }

        static void LockDownYtmPage(CoreWebView2 core)
        {
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.AreHostObjectsAllowed = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            core.Settings.IsGeneralAutofillEnabled = false;
        }

        void BlockYtmAds(CoreWebView2 core)
        {
            core.AddWebResourceRequestedFilter("*://*.doubleclick.net/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("*://*.googlesyndication.com/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("*://*.googleadservices.com/*", CoreWebView2WebResourceContext.All);
            core.AddWebResourceRequestedFilter("*://adservice.google.*/*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += delegate(object sender, CoreWebView2WebResourceRequestedEventArgs e)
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
        }

        static void LimitYtmNavigation(CoreWebView2 core)
        {
            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                string rawU = e.Uri ?? "";
                if (rawU.Equals("about:blank", StringComparison.OrdinalIgnoreCase)) return;
                Uri target;
                if (!Uri.TryCreate(rawU, UriKind.Absolute, out target) || target.Scheme != "https") { e.Cancel = true; return; }
                string host = target.Host.ToLowerInvariant();
                if (!IsHostMatch(host, "youtube.com") && !IsHostMatch(host, "google.com") && !IsHostMatch(host, "googlevideo.com") && !IsHostMatch(host, "gstatic.com") && !IsHostMatch(host, "googleapis.com"))
                    e.Cancel = true;
            };
            core.NewWindowRequested += delegate(object sender, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
            core.PermissionRequested += delegate(object sender, CoreWebView2PermissionRequestedEventArgs e)
            {
                if (IsSensitivePermission(e.PermissionKind)) { e.State = CoreWebView2PermissionState.Deny; return; }
                Uri origin;
                if (Uri.TryCreate(e.Uri, UriKind.Absolute, out origin) && origin.Scheme == "https" && IsHostMatch(origin.Host.ToLowerInvariant(), "youtube.com"))
                    e.State = CoreWebView2PermissionState.Allow;
                else
                    e.State = CoreWebView2PermissionState.Deny;
            };
        }

        void KeepYtmBridgeInSync(CoreWebView2 core)
        {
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
            core.WebMessageReceived += delegate(object sender, CoreWebView2WebMessageReceivedEventArgs e)
            {
                if (!IsYouTubeWebUrl(e.Source ?? "")) return;
                try
                {
                    Dictionary<string, object> msg = ReadBridgeMessage(e, ytmBridgeNonce);
                    if (msg != null && !ForwardMediaKey(msg)) OnYtmMessage(core, msg);
                }
                catch { }
            };
        }

        void OnYtmMessage(CoreWebView2 core, Dictionary<string, object> msg)
        {
            string type = Json.Str(msg, "type");
            int gen = Json.Int(msg, "gen", 0);
            if (type == "fallback" || type == "needNav") { ReloadYtmVideo(Json.Str(msg, "videoId"), gen, type == "fallback"); return; }
            if (gen <= 0 || gen != ytmGen) return;
            if (type == "state") NoteYtmState(core, msg, gen);
            EmitEvent("ytm.sdk", msg);
        }

        /// <summary>The page could not play: load the song again, on www.youtube.com when it asked for the other site.</summary>
        void ReloadYtmVideo(string videoId, int gen, bool useFallbackHost)
        {
            if (!IsValidVideoId(videoId) || videoId != ytmTargetVid || !IsYtmRequestCurrent(gen) || ytmWeb == null || ytmWeb.CoreWebView2 == null) return;
            if (useFallbackHost) ytmUseFallbackHost = true;
            string watchUrl = YtmWatchUrl(videoId);
            BeginInvoke((Action)delegate { try { ytmWeb.CoreWebView2.Navigate(watchUrl); } catch { } });
        }

        void NoteYtmState(CoreWebView2 core, Dictionary<string, object> msg, int gen)
        {
            bool adShowing = Json.Bool(msg, "adShowing", false);
            bool isPlaying = Json.Bool(msg, "playing", false);
            double posMs = Json.Num(msg, "posMs");
            ytmAdNow = adShowing;
            if (!adShowing && isPlaying && posMs > 100) ytmEverStartedGen = gen;
            if (!adShowing && posMs > 500) ytmPendingSeek = 0;
            try { core.IsMuted = ytmAdBlock && adShowing; } catch { }
        }

        static string BuildMergedYtmCookieHeader(Dictionary<string, string> merged)
        {
            StringBuilder sb = new StringBuilder();
            foreach (KeyValuePair<string, string> cookie in merged)
            {
                if (sb.Length > 0) sb.Append("; ");
                sb.Append(cookie.Key).Append('=').Append(cookie.Value);
            }
            return sb.ToString();
        }

        static void ParseRawCookiePairs(string raw, Dictionary<string, string> target)
        {
            if (string.IsNullOrEmpty(raw)) return;
            foreach (string part in raw.Split(';'))
            {
                string pair = part.Trim();
                int equals = pair.IndexOf('=');
                if (equals > 0)
                {
                    string name = pair.Substring(0, equals).Trim();
                    string value = pair.Substring(equals + 1).Trim();
                    if (!string.IsNullOrEmpty(name)) target[name] = value;
                }
            }
        }

        static async Task ReadYtmCookies(CoreWebView2 core, Dictionary<string, string> merged)
        {
            foreach (string host in new[] { "https://www.youtube.com", "https://music.youtube.com" })
            {
                List<CoreWebView2Cookie> cookies = await core.CookieManager.GetCookiesAsync(host);
                foreach (CoreWebView2Cookie cookie in cookies) merged[cookie.Name] = cookie.Value;
            }
        }

        static bool HasGoogleSignIn(Dictionary<string, string> cookies)
        {
            bool hasAuth = cookies.ContainsKey("SAPISID") || cookies.ContainsKey("__Secure-3PAPISID") || cookies.ContainsKey("__Secure-1PAPISID");
            bool hasSid = cookies.ContainsKey("SID") || cookies.ContainsKey("__Secure-3PSID") || cookies.ContainsKey("__Secure-1PSID");
            return hasAuth && hasSid;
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
                await ReadYtmCookies(core, merged);
                if (HasGoogleSignIn(merged))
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
            Form dialog = new Form();
            dialog.Text = Texts.T("YouTube Music · Google 로그인");
            dialog.Size = new Size(480, 680);
            dialog.StartPosition = FormStartPosition.CenterParent;
            dialog.Icon = Icon;
            WebView2 page = new WebView2();
            page.Dock = DockStyle.Fill;
            dialog.Controls.Add(page);
            dialog.Shown += async delegate
            {
                try
                {
                    await page.EnsureCoreWebView2Async(env);
                    CoreWebView2 core = page.CoreWebView2;
                    LockDownGoogleSignIn(core);
                    CaptureYtmSignIn(core, dialog);
                    core.Navigate("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F");
                }
                catch { }
            };
            dialog.ShowDialog(this);
            try { page.Dispose(); } catch { }
        }

        static void LockDownGoogleSignIn(CoreWebView2 core)
        {
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.AreHostObjectsAllowed = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            core.NewWindowRequested += delegate(object sender, CoreWebView2NewWindowRequestedEventArgs e) { e.Handled = true; };
            core.NavigationStarting += delegate(object sender, CoreWebView2NavigationStartingEventArgs e)
            {
                string rawU = e.Uri ?? "";
                if (rawU.Equals("about:blank", StringComparison.OrdinalIgnoreCase)) return;
                Uri target;
                if (!Uri.TryCreate(rawU, UriKind.Absolute, out target) || target.Scheme != "https") { e.Cancel = true; return; }
                string host = (target.Host ?? "").ToLowerInvariant();
                bool trusted = IsHostMatch(host, "google.com") || IsHostMatch(host, "youtube.com")
                    || IsHostMatch(host, "youtu.be") || IsHostMatch(host, "gstatic.com")
                    || IsHostMatch(host, "googleusercontent.com") || IsHostMatch(host, "googleapis.com")
                    || IsHostMatch(host, "withgoogle.com") || IsHostMatch(host, "ytimg.com")
                    || IsHostMatch(host, "ggpht.com");
                if (!trusted) e.Cancel = true;
            };
            core.PermissionRequested += DenySensitivePermission;
        }

        /// <summary>Saves the cookies and closes the window once the YouTube Music page is open with a signed-in account.</summary>
        void CaptureYtmSignIn(CoreWebView2 core, Form dialog)
        {
            bool captured = false;
            core.NavigationCompleted += async delegate
            {
                if (captured) return;
                try
                {
                    if (!core.Source.Contains("music.youtube.com")) return;
                    await Task.Delay(700);
                    if (captured) return;
                    Dictionary<string, string> merged = new Dictionary<string, string>(StringComparer.Ordinal);
                    await ReadYtmCookies(core, merged);
                    if (HasGoogleSignIn(merged))
                    {
                        captured = true;
                        Vault.SetSecret("ytm_cookie", BuildMergedYtmCookieHeader(merged));
                        EmitEvent("ytm.signedIn", new Dictionary<string, object> { { "ok", true } });
                        dialog.Close();
                    }
                }
                catch { }
            };
        }
    }
}
