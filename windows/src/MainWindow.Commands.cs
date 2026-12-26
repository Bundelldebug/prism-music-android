using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;

namespace PrismPC
{
    /// <summary>The commands the UI page can send to the host, grouped by the part of the name before the dot.</summary>
    public sealed partial class MainWindow
    {
        object Dispatch(string method, Dictionary<string, object> args)
        {
            switch ((method ?? "").Split('.')[0])
            {
                case "app":
                case "audio":
                case "smtc":
                case "update":
                case "sys":
                case "device":
                case "net":
                case "listens":
                case "link":
                case "rust":
                    return DispatchSystem(method, args);
                case "win":
                    return DispatchWindow(method, args);
                case "vault":
                case "store":
                case "lib":
                case "playlist":
                case "backup":
                case "lyrics":
                case "cache":
                    return DispatchLibrary(method, args);
                case "auth":
                case "spotify":
                    return DispatchSpotify(method, args);
                case "ytm":
                    return DispatchYtm(method, args);
                case "tidal":
                    return DispatchTidal(method, args);
                case "override":
                case "localShare":
                case "hasOverridePasskey":
                case "get_override_passkey":
                case "set_override_passkey":
                    return DispatchOverride(method, args);
                default:
                    throw UnknownMethod(method);
            }
        }

        static ApiException UnknownMethod(string method)
        {
            return new ApiException("Unknown method: " + method);
        }

        // App, system media controls, updates, network
        object DispatchSystem(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "app.info": return ReadAppInfo();
                case "audio.outputDevice":
                    return AudioDevice.GetCurrent();
                case "smtc.update": return SmtcUpdate(args);
                case "smtc.state": return SmtcState(args);
                case "smtc.timeline": return SmtcTimeline(args);
                case "smtc.clear": return SmtcClear();
                case "update.check":
                    return PcUpdater.Check();
                case "update.install": return UpdateInstall();
                case "sys.openExternal": return SysOpenExternal(args);
                case "net.get":
                    return MediaServer.NetGet(Json.Str(args, "url"), Json.Str(args, "referer"), Json.Int(args, "timeout", 7000));
                // B1E2: the ListenBrainz token stays here; the page never gets it back
                case "listens.send":
                    return MediaServer.ListenBrainz("POST", "/1/submit-listens", Json.Str(args, "body"), Vault.GetSecret("lb_token"));
                case "listens.connect":
                    {
                        Dictionary<string, object> answer = MediaServer.ListenBrainz("GET", "/1/validate-token", null, Json.Str(args, "token"));
                        if (Json.Int(answer, "status") == 200 && Json.Bool(Json.Parse(Json.Str(answer, "body")), "valid")) Vault.SetSecret("lb_token", Json.Str(args, "token"));
                        return answer;
                    }
                case "listens.forget":
                    Vault.SetSecret("lb_token", "");
                    return true;
                case "device.resolveName":
                    return DeviceNames.ResolveFriendlyName(Json.Str(args, "name"));
                case "link.start":
                    DeviceLink.SetEmitter(delegate(string ev, Dictionary<string, object> payload) { EmitEvent(ev, payload); });
                    return DeviceLink.Start(Json.Str(args, "name"));
                case "link.agree":
                    DeviceLink.Agree();
                    return true;
                case "link.stop":
                    DeviceLink.Stop();
                    return true;
                case "rust.info":
                    return NativeRust.GetCoreInfo();
                case "rust.parseLyrics":
                    {
                        string pj = NativeRust.ParseLyricsJson(Json.Str(args, "raw"));
                        if (!string.IsNullOrEmpty(pj)) return new RawJsonResult(pj);
                        return null;
                    }
                case "rust.searchLocal":
                    {
                        string sj = NativeRust.SearchLocalJson(Library.IndexFile, Json.Str(args, "query"), Json.Int(args, "limit", 100));
                        if (!string.IsNullOrEmpty(sj)) return new RawJsonResult(sj);
                        return null;
                    }
                case "rust.extractPalette":
                    {
                        string key = Json.Str(args, "id");
                        string artPath = Library.TrackArtPath(key);
                        string ej = NativeRust.ExtractPaletteJson(artPath);
                        if (!string.IsNullOrEmpty(ej)) return new RawJsonResult(ej);
                        return null;
                    }
                default: throw UnknownMethod(method);
            }
        }

        object ReadAppInfo()
        {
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
        }

        object SmtcUpdate(Dictionary<string, object> args)
        {
            string title = Json.Str(args, "title"), artist = Json.Str(args, "artist"), album = Json.Str(args, "album"), art = Json.Str(args, "art");
            bool hasTrack = Json.Bool(args, "hasTrack", true), isPlaying = Json.Bool(args, "playing", false);
            Program.SetPlaybackKeepAlive(hasTrack && isPlaying);
            string artKey = "";
            Windows.Storage.Streams.InMemoryRandomAccessStream artStream = hasTrack ? Smtc.PrepareArtStream(art, out artKey) : null;
            if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.ApplyUpdateStream(title, artist, album, artStream, artKey, hasTrack, isPlaying); });
            return true;
        }

        object SmtcState(Dictionary<string, object> args)
        {
            bool isPlaying = Json.Bool(args, "playing", false);
            Program.SetPlaybackKeepAlive(isPlaying);
            if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.SetPlaying(isPlaying); });
            return true;
        }

        object SmtcTimeline(Dictionary<string, object> args)
        {
            double position = Json.Num(args, "pos", 0), duration = Json.Num(args, "dur", 0);
            if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.SetTimeline(position, duration); });
            return true;
        }

        object SmtcClear()
        {
            Program.SetPlaybackKeepAlive(false);
            if (!IsDisposed) BeginInvoke((Action)delegate { Smtc.Clear(); });
            return true;
        }

        object UpdateInstall()
        {
            PcUpdater.Install(delegate(int pct) { EmitEvent("update.progress", pct); });
            // the setup program waits for this process, so leave once the reply has gone out
            ThreadPool.QueueUserWorkItem(delegate
            {
                Thread.Sleep(900);
                try { BeginInvoke((Action)delegate { explicitExit = true; Close(); }); } catch { }
            });
            return true;
        }

        object SysOpenExternal(Dictionary<string, object> args)
        {
            string url = Json.Str(args, "url");
            Uri address;
            if (string.IsNullOrEmpty(url) || !Uri.TryCreate(url, UriKind.Absolute, out address) || address.Scheme != "https")
                throw new ApiException("Disallowed external URL");
            string host = (address.Host ?? "").ToLowerInvariant();
            bool allowed = IsHostMatch(host, "spotify.com") || IsHostMatch(host, "youtube.com")
                || IsHostMatch(host, "tidal.com")
                || IsHostMatch(host, "github.com") || host == "namu.wiki" || IsHostMatch(host, "bandsintown.com");
            if (!allowed) throw new ApiException("Disallowed external host");
            Process.Start(new ProcessStartInfo(address.AbsoluteUri) { UseShellExecute = true });
            return true;
        }

        // Window chrome
        object DispatchWindow(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "win.drag": return WinDrag();
                case "win.dragMove": return WinDragMove();
                case "win.dragEnd": return WinDragEnd();
                case "win.resize": return WinResize(args);
                case "win.resizeMove": return WinResizeMove();
                case "win.resizeEnd": return WinResizeEnd();
                case "win.min": return WinMin();
                case "win.max": return WinMax();
                case "win.lang": Texts.Use(Json.Str(args, "lang", "ko")); Invoke((Action)NameTray); return true;
                case "win.mini": return WinMini(Json.Bool(args, "on"));
                case "win.hotkeys": return WinHotkeys(Json.Bool(args, "on"));
                case "win.defaultApps": Process.Start(new ProcessStartInfo("ms-settings:defaultapps?registeredAppUser=OneUIBookPrism") { UseShellExecute = true }); return true;
                case "win.close": return WinClose();
                case "win.theme": return WinTheme(args);
                default: throw UnknownMethod(method);
            }
        }

        object WinDrag()
        {
            if (!IsDisposed) Invoke((Action)delegate
            {
                if (WindowState == FormWindowState.Maximized) return;
                dragActive = true;
                dragStartLoc = Location;
                dragStartCur = Cursor.Position;
            });
            return true;
        }

        object WinDragMove()
        {
            if (!IsDisposed) Invoke((Action)delegate
            {
                if (!dragActive || WindowState != FormWindowState.Normal) return;
                Point cursor = Cursor.Position;
                Location = new Point(dragStartLoc.X + (cursor.X - dragStartCur.X), dragStartLoc.Y + (cursor.Y - dragStartCur.Y));
            });
            return true;
        }

        object WinDragEnd()
        {
            dragActive = false;
            if (!IsDisposed) Invoke((Action)delegate { if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds; });
            return true;
        }

        object WinResize(Dictionary<string, object> args)
        {
            string edge = (Json.Str(args, "edge") ?? "").ToLowerInvariant();
            if (!IsDisposed) Invoke((Action)delegate
            {
                if (WindowState != FormWindowState.Normal) return;
                resizeEdge = edge;
                resizeStartBounds = Bounds;
                resizeStartCur = Cursor.Position;
            });
            return true;
        }

        object WinResizeMove()
        {
            if (!IsDisposed) Invoke((Action)ResizeToCursor);
            return true;
        }

        void ResizeToCursor()
        {
            if (string.IsNullOrEmpty(resizeEdge) || WindowState != FormWindowState.Normal) return;
            Point cursor = Cursor.Position;
            int dx = cursor.X - resizeStartCur.X;
            int dy = cursor.Y - resizeStartCur.Y;
            Rectangle start = resizeStartBounds;
            int minW = Math.Max(400, MinimumSize.Width);
            int minH = Math.Max(300, MinimumSize.Height);
            int left = start.Left, top = start.Top, right = start.Right, bottom = start.Bottom;
            if (resizeEdge.Contains("e") || resizeEdge == "right") right = Math.Max(left + minW, start.Right + dx);
            if (resizeEdge.Contains("s") || resizeEdge == "bottom") bottom = Math.Max(top + minH, start.Bottom + dy);
            if (resizeEdge.Contains("w") || resizeEdge == "left") left = Math.Min(right - minW, start.Left + dx);
            if (resizeEdge.Contains("n") || resizeEdge == "top") top = Math.Min(bottom - minH, start.Top + dy);
            Bounds = new Rectangle(left, top, right - left, bottom - top);
        }

        object WinResizeEnd()
        {
            resizeEdge = "";
            if (!IsDisposed) Invoke((Action)delegate { if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds; });
            return true;
        }

        object WinMin()
        {
            Invoke((Action)delegate
            {
                if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
                WindowState = FormWindowState.Minimized;
            });
            return true;
        }

        object WinMax()
        {
            Invoke((Action)delegate
            {
                if (WindowState == FormWindowState.Normal && Width >= 400 && Height >= 300) lastNormalBounds = Bounds;
                WindowState = (WindowState == FormWindowState.Maximized) ? FormWindowState.Normal : FormWindowState.Maximized;
            });
            return true;
        }

        /// <summary>A small window above other apps; switched off, the window is back where and how it was.</summary>
        object WinMini(bool on)
        {
            Invoke((Action)delegate
            {
                if (on == miniMode) return;
                if (on) ShrinkToMini(); else LeaveMini();
            });
            return true;
        }

        void ShrinkToMini()
        {
            RememberNormalBounds();
            miniWasMaximized = WindowState == FormWindowState.Maximized;
            Rectangle area = Screen.FromHandle(Handle).WorkingArea;
            float scale;
            using (Graphics graphics = CreateGraphics()) scale = graphics.DpiX / 96f;
            Size size = new Size((int)(384 * scale), (int)(88 * scale));
            int gap = (int)(16 * scale);
            miniMode = true;
            fullMinimumSize = MinimumSize;
            MinimumSize = Size.Empty;
            MaximizeBox = false;
            WindowState = FormWindowState.Normal;
            Point place = miniPlace ?? new Point(area.Right - size.Width - gap, area.Bottom - size.Height - gap);
            // the screen it was on last time may be gone
            if (!Screen.FromPoint(place).WorkingArea.Contains(place)) place = new Point(area.Right - size.Width - gap, area.Bottom - size.Height - gap);
            Bounds = new Rectangle(place, size);
            TopMost = true;
        }

        void LeaveMini()
        {
            miniPlace = Location;
            TopMost = false;
            MaximizeBox = true;
            if (WindowState != FormWindowState.Normal) WindowState = FormWindowState.Normal;
            MinimumSize = fullMinimumSize;
            if (lastNormalBounds.Width >= 400 && lastNormalBounds.Height >= 300) Bounds = lastNormalBounds;
            miniMode = false;
            if (miniWasMaximized) WindowState = FormWindowState.Maximized;
        }

        [System.Runtime.InteropServices.DllImport("user32.dll", SetLastError = true)]
        static extern bool RegisterHotKey(IntPtr window, int id, uint modifiers, uint key);
        [System.Runtime.InteropServices.DllImport("user32.dll")]
        static extern bool UnregisterHotKey(IntPtr window, int id);

        const uint MOD_ALT = 1, MOD_CONTROL = 2, MOD_NOREPEAT = 0x4000;
        const int FIRST_HOTKEY = 0x5052;
        /// <summary>Ctrl + Alt + these keys work while another app is in front. Volume keys may repeat, the others not.</summary>
        static readonly Keys[] HotkeyKeys = { Keys.P, Keys.Right, Keys.Left, Keys.Up, Keys.Down, Keys.W };
        static readonly string[] HotkeyNames = { "toggle", "next", "prev", "louder", "quieter", "mini" };
        bool hotkeysOn;

        /// <summary>Answers with the names of the keys another app already holds.</summary>
        object WinHotkeys(bool on)
        {
            List<string> taken = new List<string>();
            Invoke((Action)delegate
            {
                hotkeysOn = on;
                if (on) taken = RegisterHotkeys(); else UnregisterHotkeys();
            });
            return taken;
        }

        List<string> RegisterHotkeys()
        {
            UnregisterHotkeys();
            List<string> taken = new List<string>();
            for (int i = 0; i < HotkeyKeys.Length; i++)
            {
                bool repeats = HotkeyKeys[i] == Keys.Up || HotkeyKeys[i] == Keys.Down;
                uint modifiers = MOD_CONTROL | MOD_ALT | (repeats ? 0 : MOD_NOREPEAT);
                if (!RegisterHotKey(Handle, FIRST_HOTKEY + i, modifiers, (uint)HotkeyKeys[i])) taken.Add(HotkeyNames[i]);
            }
            return taken;
        }

        void UnregisterHotkeys()
        {
            for (int i = 0; i < HotkeyKeys.Length; i++) UnregisterHotKey(Handle, FIRST_HOTKEY + i);
        }

        void SendHotkey(int id)
        {
            int i = id - FIRST_HOTKEY;
            if (i >= 0 && i < HotkeyNames.Length) EmitEvent("hotkey", HotkeyNames[i]);
        }

        object WinClose()
        {
            Invoke((Action)delegate { Close(); });
            return true;
        }

        object WinTheme(Dictionary<string, object> args)
        {
            bool dark = Json.Bool(args, "dark");
            Invoke((Action)delegate { ApplyDwmCornerAndTheme(dark); });
            return true;
        }

        // Vault, stored files and the local library
        object DispatchLibrary(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "vault.get": return VaultGet(args);
                case "vault.set": return VaultSet(args);
                case "vault.has": return VaultHas(args);
                case "store.read": return Vault.ReadStoreFile(Json.Str(args, "name"), Json.Str(args, "fallback", "{}"));
                case "store.write": return Vault.WriteStoreFile(Json.Str(args, "name"), Json.Str(args, "data", "{}"));
                case "lib.cached": return Library.GetCachedRaw();
                case "lib.scan": return Library.ScanRaw(Json.Arr(args, "folders"), Json.Bool(args, "rescan"));
                case "lib.defaultFolder": return Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
                case "lib.format": return Library.FormatById(Json.Str(args, "id"));
                case "lib.setCover": return LibSetCover(args);
                case "lib.clearCover": return LibClearCover(args);
                case "lib.jpegB64": return LibJpegB64(args);
                case "lib.pickFolder": return LibPickFolder();
                case "lib.pickImage": return LibPickImage();
                case "lib.paths": return LibPaths();
                case "playlist.pickM3u": return PlaylistPickM3u();
                case "image.save": return ImageSave(args);
                case "playlist.saveM3u": return PlaylistSaveM3u(args);
                case "lyrics.pickFile": return LyricsPickFile();
                case "lyrics.embedded": return EmbeddedLyrics.ReadByIdRaw(Json.Str(args, "id"));
                case "cache.size": return Library.CacheSizeBytes();
                case "cache.clear": Library.ClearArtCache(); return true;
                case "backup.export": return BackupExport(args);
                case "backup.import": return BackupImport();
                default: throw UnknownMethod(method);
            }
        }

        object VaultGet(Dictionary<string, object> args)
        {
            string key = Json.Str(args, "key");
            if (!AllowedVaultKeys.Contains(key)) throw new ApiException("Disallowed vault key");
            return Vault.GetSecret(key);
        }

        object VaultSet(Dictionary<string, object> args)
        {
            string key = Json.Str(args, "key");
            if (!AllowedVaultKeys.Contains(key)) throw new ApiException("Disallowed vault key");
            Vault.SetSecret(key, Json.Str(args, "val"));
            return true;
        }

        object VaultHas(Dictionary<string, object> args)
        {
            string key = Json.Str(args, "key");
            if (key != "ytm_cookie" && !AllowedVaultKeys.Contains(key)) throw new ApiException("Disallowed vault key");
            return Vault.HasSecret(key);
        }

        object LibSetCover(Dictionary<string, object> args)
        {
            string imagePath = Json.Str(args, "path");
            if (!IsAuthorizedImagePath(imagePath)) throw new ApiException("Unauthorized image path");
            string key = Json.Str(args, "key");
            if (!Library.SetCustomCover(key, imagePath)) return false;
            return Path.GetFileName(Library.CoverPath(key));
        }

        object LibClearCover(Dictionary<string, object> args)
        {
            string coverFile = Library.CoverPath(Json.Str(args, "key"));
            try { if (File.Exists(coverFile)) File.Delete(coverFile); } catch { }
            return true;
        }

        object LibJpegB64(Dictionary<string, object> args)
        {
            string imagePath = Json.Str(args, "path");
            if (!IsAuthorizedImagePath(imagePath)) throw new ApiException("Unauthorized image path");
            return Library.EncodeJpegBase64(imagePath);
        }

        object LibPickFolder()
        {
            return Invoke((Func<object>)delegate
            {
                using (FolderBrowserDialog dialog = new FolderBrowserDialog())
                {
                    dialog.Description = Texts.T("음악 폴더 선택");
                    return dialog.ShowDialog(this) == DialogResult.OK ? dialog.SelectedPath : null;
                }
            });
        }

        object LibPickImage()
        {
            return Invoke((Func<object>)delegate
            {
                using (OpenFileDialog dialog = new OpenFileDialog())
                {
                    dialog.Title = Texts.T("커버 이미지 선택");
                    dialog.Filter = Texts.T("이미지") + "|*.jpg;*.jpeg;*.png;*.webp;*.bmp" + "|" + Texts.T("모든 파일") + "|*.*";
                    if (dialog.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(dialog.FileName)) return null;
                    try { lock (userPickedImages) { userPickedImages.Add(Path.GetFullPath(dialog.FileName)); } } catch { }
                    return dialog.FileName;
                }
            });
        }

        object BackupExport(Dictionary<string, object> args)
        {
            string stamp = DateTime.Now.ToString("yyyyMMdd");
            string filePath = (string)Invoke((Func<object>)delegate
            {
                using (SaveFileDialog d = new SaveFileDialog())
                {
                    d.Title = Texts.T("백업 파일 저장");
                    d.Filter = Texts.T("프리즘 백업") + "|*.zip";
                    d.FileName = "Prism_Backup_" + stamp + ".zip";
                    return d.ShowDialog(this) == DialogResult.OK ? d.FileName : null;
                }
            });
            if (string.IsNullOrEmpty(filePath)) return new Dictionary<string, object> { { "ok", false }, { "canceled", true } };
            Backup.Write(filePath, Json.Str(args, "prefs", "{}"), Json.Str(args, "recap", "{}"),
                Json.Str(args, "smart", "[]"), Json.Str(args, "shared", "[]"), Json.Str(args, "songs", "[]"),
                args.ContainsKey("lyrics") ? args["lyrics"] as System.Collections.IEnumerable : null);
            return new Dictionary<string, object> { { "ok", true }, { "path", filePath } };
        }

        object BackupImport()
        {
            string filePath = (string)Invoke((Func<object>)delegate
            {
                using (OpenFileDialog d = new OpenFileDialog())
                {
                    d.Title = Texts.T("백업 파일에서 복원");
                    d.Filter = Texts.T("프리즘 백업") + "|*.zip" + "|" + Texts.T("모든 파일") + "|*.*";
                    return d.ShowDialog(this) == DialogResult.OK ? d.FileName : null;
                }
            });
            if (string.IsNullOrEmpty(filePath)) return new Dictionary<string, object> { { "ok", false }, { "canceled", true } };
            return Backup.Read(filePath);
        }

        object LibPaths()
        {
            Dictionary<string, string> copy = new Dictionary<string, string>();
            lock (Library.Paths) { foreach (var kv in Library.Paths) copy[kv.Key] = kv.Value; }
            return copy;
        }

        object PlaylistPickM3u()
        {
            return Invoke((Func<object>)delegate
            {
                using (OpenFileDialog dialog = new OpenFileDialog())
                {
                    dialog.Title = Texts.T("M3U / M3U8 플레이리스트 가져오기");
                    dialog.Filter = Texts.T("플레이리스트") + "|*.m3u;*.m3u8" + "|" + Texts.T("모든 파일") + "|*.*";
                    if (dialog.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(dialog.FileName)) return null;
                    FileInfo file = new FileInfo(dialog.FileName);
                    if (!file.Exists || file.Length > 4 * 1024 * 1024) throw new ApiException("플레이리스트 파일은 4MB 이하만 불러올 수 있어요");
                    byte[] rawBytes = File.ReadAllBytes(dialog.FileName);
                    string text;
                    try { text = new UTF8Encoding(false, true).GetString(rawBytes); }
                    catch { text = Encoding.GetEncoding(949).GetString(rawBytes); }
                    return new Dictionary<string, object> {
                        { "name", Path.GetFileNameWithoutExtension(file.Name) },
                        { "dir", file.DirectoryName ?? "" },
                        { "text", text }
                    };
                }
            });
        }

        object PlaylistSaveM3u(Dictionary<string, object> args)
        {
            string suggested = Json.Str(args, "name", "playlist");
            string text = Json.Str(args, "text", "#EXTM3U\n");
            foreach (char ch in Path.GetInvalidFileNameChars()) suggested = suggested.Replace(ch, '_');
            return Invoke((Func<object>)delegate
            {
                using (SaveFileDialog dialog = new SaveFileDialog())
                {
                    dialog.Title = Texts.T("M3U8 플레이리스트 내보내기");
                    dialog.Filter = Texts.T("M3U8 플레이리스트") + "|*.m3u8" + "|" + Texts.T("M3U 플레이리스트") + "|*.m3u";
                    dialog.FileName = suggested + ".m3u8";
                    if (dialog.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(dialog.FileName)) return new Dictionary<string, object> { { "ok", false } };
                    File.WriteAllText(dialog.FileName, text, new UTF8Encoding(false));
                    return new Dictionary<string, object> { { "ok", true }, { "path", dialog.FileName } };
                }
            });
        }

        /// <summary>Saves a picture the page has drawn (PNG as base64) where the person chooses.</summary>
        object ImageSave(Dictionary<string, object> args)
        {
            string data = Json.Str(args, "data", "");
            if (data.Length == 0 || data.Length > 40 * 1024 * 1024) throw new ApiException("이미지를 저장하지 못했어요");
            byte[] png = Convert.FromBase64String(data);
            if (png.Length < 8 || png[0] != 0x89 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') throw new ApiException("이미지를 저장하지 못했어요");
            string suggested = Json.Str(args, "name", "lyrics");
            foreach (char ch in Path.GetInvalidFileNameChars()) suggested = suggested.Replace(ch, '_');
            if (suggested.Length > 120) suggested = suggested.Substring(0, 120);
            return Invoke((Func<object>)delegate
            {
                using (SaveFileDialog dialog = new SaveFileDialog())
                {
                    dialog.Title = Texts.T("가사 이미지 저장");
                    dialog.Filter = Texts.T("이미지") + "|*.png";
                    dialog.FileName = suggested + ".png";
                    if (dialog.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(dialog.FileName)) return new Dictionary<string, object> { { "ok", false } };
                    File.WriteAllBytes(dialog.FileName, png);
                    return new Dictionary<string, object> { { "ok", true }, { "path", dialog.FileName } };
                }
            });
        }

        object LyricsPickFile()
        {
            return Invoke((Func<object>)delegate
            {
                using (OpenFileDialog dialog = new OpenFileDialog())
                {
                    dialog.Title = Texts.T("로컬 가사 파일 선택");
                    dialog.Filter = Texts.T("가사 파일") + "|*.lrc;*.txt;*.srt" + "|" + Texts.T("모든 파일") + "|*.*";
                    if (dialog.ShowDialog(this) != DialogResult.OK || string.IsNullOrEmpty(dialog.FileName)) return null;
                    FileInfo file = new FileInfo(dialog.FileName);
                    if (!file.Exists || file.Length > 2 * 1024 * 1024) throw new ApiException("가사 파일은 2MB 이하만 불러올 수 있어요");
                    byte[] rawBytes = File.ReadAllBytes(dialog.FileName);
                    string text;
                    try
                    {
                        text = new UTF8Encoding(false, true).GetString(rawBytes);
                    }
                    catch
                    {
                        text = Encoding.GetEncoding(949).GetString(rawBytes);
                    }
                    return new Dictionary<string, object> { { "name", file.Name }, { "text", text } };
                }
            });
        }

        // Spotify sign-in, Web API and hidden player
        object DispatchSpotify(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "auth.reset": MediaServer.ResetAuth(Json.Str(args, "state", "")); return true;
                case "auth.poll": return MediaServer.PollAuth();
                case "spotify.tokenReq": return MediaServer.SpotifyTokenRequest(Json.Str(args, "form"));
                case "spotify.api":
                    return MediaServer.SpotifyApiRequest(Json.Str(args, "method", "GET"), Json.Str(args, "path"),
                        args.ContainsKey("body") ? Json.Str(args, "body", null) : null, Json.Str(args, "contentType"), Json.Str(args, "token"),
                        Json.Str(args, "acceptLanguage"));
                case "spotify.sdkStart": return SpotifySdkStart(args);
                case "spotify.sdkStop": return SpotifySdkStop();
                case "spotify.sdkToken": return SpotifySdkToken(args);
                case "spotify.sdkCmd": return SpotifySdkCmd(args);
                default: throw UnknownMethod(method);
            }
        }

        object SpotifySdkStart(Dictionary<string, object> args)
        {
            string deviceName = Json.Str(args, "deviceName");
            if (!IsDisposed) BeginInvoke((Action)delegate { var _ = EnsureSpotifyWeb(deviceName); });
            return true;
        }

        object SpotifySdkStop()
        {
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
        }

        object SpotifySdkToken(Dictionary<string, object> args)
        {
            string token = Json.Str(args, "token");
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (spotifyWeb != null && spotifyWeb.CoreWebView2 != null)
                    spotifyWeb.CoreWebView2.ExecuteScriptAsync("window.__resolveToken&&window.__resolveToken(" + Json.Stringify(token) + ")");
            });
            return true;
        }

        object SpotifySdkCmd(Dictionary<string, object> args)
        {
            string cmd = Json.Str(args, "cmd");
            double arg = Json.Num(args, "arg");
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

        // YouTube Music API and hidden official player
        object DispatchYtm(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "ytm.syncCookies": return YtmSyncCookies();
                case "ytm.api": return YtmApi(args);
                case "ytm.login": return YtmLogin();
                case "ytm.logout": return YtmLogout();
                case "ytm.play": return YtmPlay(args);
                case "ytm.cmd": return YtmCmd(args);
                default: throw UnknownMethod(method);
            }
        }

        object YtmSyncCookies()
        {
            if (ytmCookiesSyncedOnce) return Vault.HasSecret("ytm_cookie");
            if (!IsDisposed)
            {
                Task<bool> refresh = null;
                Invoke((Action)delegate { refresh = RefreshYtmCookiesFromWebViewAsync(); });
                if (refresh != null) refresh.GetAwaiter().GetResult();
                ytmCookiesSyncedOnce = true;
            }
            return Vault.HasSecret("ytm_cookie");
        }

        object YtmApi(Dictionary<string, object> args)
        {
            string endpoint = Json.Str(args, "endpoint");
            string body = Json.Str(args, "body", "{}");
            bool auth = Json.Bool(args, "auth", true);
            string continuation = Json.Str(args, "continuation", "");
            Dictionary<string, object> answer = MediaServer.YtmPost(endpoint, body, auth, continuation);
            int status = Json.Int(answer, "status", 200);
            string answerBody = Json.Str(answer, "body", "");
            if (auth && !IsDisposed && (status == 401 || status == 403 || (status == 200 && IsYtmEmptyAuthenticatedBrowse(endpoint, answerBody))))
            {
                try
                {
                    Task<bool> refresh = null;
                    Invoke((Action)delegate { refresh = RefreshYtmCookiesFromWebViewAsync(); });
                    if (refresh != null && refresh.GetAwaiter().GetResult())
                        answer = MediaServer.YtmPost(endpoint, body, true, continuation);
                }
                catch { }
            }
            return answer;
        }

        object YtmLogin()
        {
            Invoke((Action)delegate { OpenYtmLoginDialog(); });
            return Vault.HasSecret("ytm_cookie");
        }

        object YtmLogout()
        {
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
        }

        System.Threading.Timer ytmIdleDisposeTimer;
        System.Threading.Timer tidalIdleDisposeTimer;

        void CancelYtmIdleDispose()
        {
            System.Threading.Timer t = Interlocked.Exchange(ref ytmIdleDisposeTimer, null);
            if (t != null) try { t.Dispose(); } catch { }
        }

        void ScheduleYtmIdleDispose()
        {
            CancelYtmIdleDispose();
            ytmIdleDisposeTimer = new System.Threading.Timer(delegate
            {
                CancelYtmIdleDispose();
                if (ytmWantPlay || IsDisposed) return;
                try
                {
                    BeginInvoke((Action)delegate
                    {
                        if (ytmWantPlay || ytmWeb == null) return;
                        try { Controls.Remove(ytmWeb); ytmWeb.Dispose(); } catch { }
                        ytmWeb = null;
                        ytmBridgeRegisteredAdBlock = !ytmAdBlock;
                    });
                }
                catch { }
            }, null, 45000, Timeout.Infinite);
        }

        void CancelTidalIdleDispose()
        {
            System.Threading.Timer t = Interlocked.Exchange(ref tidalIdleDisposeTimer, null);
            if (t != null) try { t.Dispose(); } catch { }
        }

        void ScheduleTidalIdleDispose()
        {
            CancelTidalIdleDispose();
            tidalIdleDisposeTimer = new System.Threading.Timer(delegate
            {
                CancelTidalIdleDispose();
                if (IsDisposed) return;
                try
                {
                    BeginInvoke((Action)delegate
                    {
                        if (tidalWeb == null) return;
                        try { Controls.Remove(tidalWeb); tidalWeb.Dispose(); } catch { }
                        tidalWeb = null;
                    });
                }
                catch { }
            }, null, 45000, Timeout.Infinite);
        }

        object YtmPlay(Dictionary<string, object> args)
        {
            CancelYtmIdleDispose();
            string videoId = Json.Str(args, "videoId");
            if (!IsValidVideoId(videoId)) throw new ApiException("Invalid videoId");
            int gen = Json.Int(args, "gen");
            double seekSec = Json.Num(args, "seekSec");
            if (args != null && args.ContainsKey("volume"))
                ytmVol = Math.Max(0.0, Math.Min(1.0, Json.Num(args, "volume", ytmVol)));
            ytmAdBlock = Json.Bool(args, "adBlock", false);
            ytmTargetVid = videoId;
            ytmGen = gen;
            ytmPendingSeek = seekSec;
            ytmWantPlay = true;
            ytmEverStartedGen = -1;
            ytmLoadRetryDone = false;
            ytmAdNow = false;
            if (!IsDisposed) BeginInvoke((Action)delegate { LoadYtmVideo(videoId, seekSec, gen); });
            return true;
        }

        /// <summary>True while the song asked for is still the one wanted; another song or a pause makes it stale.</summary>
        bool IsYtmRequestCurrent(int gen)
        {
            return gen == ytmGen && ytmWantPlay;
        }

        async void LoadYtmVideo(string videoId, double seekSec, int gen)
        {
            try
            {
                if (!IsYtmRequestCurrent(gen)) return;
                await EnsureYtmWeb();
                if (!IsYtmRequestCurrent(gen)) return;
                if (ytmWeb == null || ytmWeb.CoreWebView2 == null) return;
                try { ytmWeb.CoreWebView2.IsMuted = false; } catch { }
                if (ytmBridgeRegisteredAdBlock != ytmAdBlock)
                {
                    await RegisterYtmBridgeScriptAsync(ytmWeb.CoreWebView2);
                    if (!IsYtmRequestCurrent(gen)) return;
                }
                string answer = await LoadYtmInPage(videoId, seekSec, gen);
                if (answer != null && !IsYtmRequestCurrent(gen)) return;
                if (answer == null || !answer.Contains("SPA")) ytmWeb.CoreWebView2.Navigate(YtmWatchUrl(videoId));
                var _ = Task.Run(delegate { return RetryYtmLoad(videoId, gen); });
            }
            catch { }
        }

        string YtmWatchUrl(string videoId)
        {
            string baseWatch = ytmUseFallbackHost ? "https://www.youtube.com/watch?v=" : "https://music.youtube.com/watch?v=";
            return baseWatch + Uri.EscapeDataString(videoId);
        }

        /// <summary>Asks the page that is already open to switch songs. Its answer holds "SPA" when it did; null when it could not be asked.</summary>
        async Task<string> LoadYtmInPage(string videoId, double seekSec, int gen)
        {
            string currentUrl = ytmWeb.CoreWebView2.Source ?? "";
            if (currentUrl.IndexOf("music.youtube.com/watch", StringComparison.OrdinalIgnoreCase) < 0
                && currentUrl.IndexOf("www.youtube.com/watch", StringComparison.OrdinalIgnoreCase) < 0) return null;
            try
            {
                return await ytmWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                    "window.__pLoad ? window.__pLoad({0},{1},{2},{3},{4}) : 'NEED_NAV';",
                    Json.Stringify(videoId), seekSec, gen, ytmAdBlock ? "true" : "false", ytmVol));
            }
            catch { return null; }
        }

        /// <summary>When nothing has started after 6 s, tries www.youtube.com; after 12 s, loads the page once more.</summary>
        async Task RetryYtmLoad(string videoId, int gen)
        {
            await Task.Delay(6000);
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (ytmUseFallbackHost || !IsYtmLoadStuck(gen)) return;
                ytmUseFallbackHost = true;
                try { ytmWeb.CoreWebView2.Navigate(YtmWatchUrl(videoId)); } catch { }
            });
            await Task.Delay(6000);
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (ytmLoadRetryDone || !IsYtmLoadStuck(gen)) return;
                ytmLoadRetryDone = true;
                try { ytmWeb.CoreWebView2.Navigate(YtmWatchUrl(videoId)); } catch { }
            });
        }

        bool IsYtmLoadStuck(int gen)
        {
            return IsYtmRequestCurrent(gen) && ytmEverStartedGen != gen && !ytmAdNow && ytmWeb != null && ytmWeb.CoreWebView2 != null;
        }

        object YtmCmd(Dictionary<string, object> args)
        {
            string cmd = Json.Str(args, "cmd");
            double arg = Json.Num(args, "arg");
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
                    ScheduleYtmIdleDispose();
                    return;
                }
                await ytmWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                    "window.__pCmd&&window.__pCmd({0},{1});", Json.Stringify(cmd), arg));
            });
            return true;
        }

        // TIDAL sign-in, API and hidden player
        object DispatchTidal(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "tidal.tokenReq": return MediaServer.TidalTokenRequest(Json.Str(args, "form"));
                case "tidal.api":
                    return MediaServer.TidalApiRequest(Json.Str(args, "method", "GET"), Json.Str(args, "path"),
                        args.ContainsKey("body") ? Json.Str(args, "body", null) : null, Json.Str(args, "token"));
                case "tidal.sdkStart": return TidalSdkStart(args);
                case "tidal.sdkStop": return TidalSdkStop();
                case "tidal.sdkCreds": return TidalSdkCreds(args);
                case "tidal.sdkLoad": return TidalSdkLoad(args);
                case "tidal.sdkCmd": return TidalSdkCmd(args);
                case "tidal.openDialog": return TidalOpenDialog(args);
                case "tidal.webSignOut": return TidalWebSignOut();
                default: throw UnknownMethod(method);
            }
        }

        object TidalSdkStart(Dictionary<string, object> args)
        {
            CancelTidalIdleDispose();
            bool webMode = Json.Bool(args, "webMode", false);
            string quality = Json.Str(args, "quality", "LOSSLESS");
            if (!string.IsNullOrEmpty(quality)) tidalQuality = quality;
            if (!IsDisposed) BeginInvoke((Action)delegate { var _ = EnsureTidalWeb(webMode); });
            return true;
        }

        object TidalSdkStop()
        {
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
        }

        object TidalSdkCreds(Dictionary<string, object> args)
        {
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                    tidalWeb.CoreWebView2.ExecuteScriptAsync("window.__resolveTidalCreds&&window.__resolveTidalCreds(" + Json.Stringify(args) + ")");
            });
            return true;
        }

        object TidalSdkLoad(Dictionary<string, object> args)
        {
            CancelTidalIdleDispose();
            string trackId = Json.Str(args, "trackId");
            string albumId = Json.Str(args, "albumId");
            double seekMs = Json.Num(args, "seekMs");
            int gen = Json.Int(args, "gen");
            bool webMode = Json.Bool(args, "webMode", tidalWebMode);
            if (!IsDisposed) BeginInvoke((Action)async delegate
            {
                try
                {
                    await EnsureTidalWeb(webMode);
                    if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                        await tidalWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                            "window.__tidalLoad&&window.__tidalLoad({0},{1},{2},{3});", Json.Stringify(trackId), seekMs, gen, Json.Stringify(albumId)));
                }
                catch { }
            });
            return true;
        }

        object TidalSdkCmd(Dictionary<string, object> args)
        {
            string cmd = Json.Str(args, "cmd");
            double arg = Json.Num(args, "arg");
            string text = Json.Str(args, "str");
            if (cmd == "quality" && !string.IsNullOrEmpty(text)) tidalQuality = text;
            if (cmd == "stop") ScheduleTidalIdleDispose();
            else CancelTidalIdleDispose();
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (tidalWeb != null && tidalWeb.CoreWebView2 != null)
                    tidalWeb.CoreWebView2.ExecuteScriptAsync(string.Format(System.Globalization.CultureInfo.InvariantCulture,
                        "window.__tidalCmd&&window.__tidalCmd({0},{1},{2});", Json.Stringify(cmd), arg, Json.Stringify(text)));
            });
            return true;
        }

        object TidalOpenDialog(Dictionary<string, object> args)
        {
            string mode = Json.Str(args, "mode", "webLogin");
            string url = Json.Str(args, "url", "https://tidal.com/");
            string title = Json.Str(args, "title", "TIDAL");
            if (!IsDisposed) BeginInvoke((Action)delegate { OpenTidalDialog(mode, url, title); });
            return true;
        }

        object TidalWebSignOut()
        {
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
        }

        // Cross-device Override and local music sharing
        object DispatchOverride(string method, Dictionary<string, object> args)
        {
            switch (method)
            {
                case "localShare.registerHost":
                    return LocalShare.RegisterHostSession(Json.Arr(args, "trackIds"));
                case "localShare.registerRemote": return LocalShareRegisterRemote(args);
                case "override.config": return OverrideConfig(args);
                case "hasOverridePasskey":
                    return OverrideService.HasValidPasskey();
                case "get_override_passkey":
                    return OverrideService.Passkey();
                case "set_override_passkey": return OverrideSetPasskey(args);
                case "override.setBgPolicy": return OverrideSetBgPolicy(args);
                case "override.selfInfo":
                    return OverrideService.SelfInfo();
                case "override.peers":
                    return OverrideService.GetPeers();
                case "override.probe": return OverrideProbe();
                case "override.snapshot": return OverrideSnapshot(args);
                case "override.send":
                    return OverrideService.SendPayload(Json.Str(args, "peerId"), Json.Str(args, "host"), Json.Int(args, "port"),
                        Json.Str(args, "acctTag"), Json.Obj(args, "payload"));
                case "override.pull":
                    return OverrideService.RequestPull(Json.Str(args, "peerId"), Json.Str(args, "host"), Json.Int(args, "port"),
                        Json.Str(args, "acctTag"));
                case "override.control":
                    return OverrideService.SendPayload(Json.Str(args, "peerId"), Json.Str(args, "host"), Json.Int(args, "port"),
                        Json.Str(args, "acctTag"), Json.Obj(args, "payload"));
                default: throw UnknownMethod(method);
            }
        }

        object LocalShareRegisterRemote(Dictionary<string, object> args)
        {
            string sessionId = LocalShare.RegisterRemoteSession(
                Json.Str(args, "host"), Json.Int(args, "port", OverrideService.DefaultTcpPort),
                Json.Str(args, "acctTag"), Json.Str(args, "token"),
                Json.Str(args, "peerId"), Json.Str(args, "peerName"));
            return new Dictionary<string, object> { { "sessionId", sessionId } };
        }

        object OverrideConfig(Dictionary<string, object> args)
        {
            OverrideService.Configure(Json.Bool(args, "enabled", false), Json.Arr(args, "accounts"),
                Json.Str(args, "deviceName", DeviceNames.GetLocalOfficialName()), Json.Str(args, "src"), Json.Bool(args, "playing"),
                args != null && args.ContainsKey("customHosts") ? Json.Str(args, "customHosts") : null,
                Json.Str(args, "ff", "pc"), Json.Str(args, "ownName", ""));
            return OverrideService.SelfInfo();
        }

        object OverrideSetPasskey(Dictionary<string, object> args)
        {
            if (!OverrideService.SetPasskey(Json.Str(args, "val"))) throw new ApiException("Passkey must be 6-128 characters");
            return true;
        }

        object OverrideSetBgPolicy(Dictionary<string, object> args)
        {
            overrideBgOpen = Json.Bool(args, "enabled", false);
            if (!IsDisposed) BeginInvoke((Action)delegate
            {
                if (overrideBgOpen) EnsureTrayIcon();
                else if (trayIcon != null) { try { trayIcon.Visible = false; trayIcon.Dispose(); } catch { } trayIcon = null; }
            });
            return overrideBgOpen;
        }

        object OverrideProbe()
        {
            OverrideService.Probe();
            return OverrideService.GetPeers();
        }

        object OverrideSnapshot(Dictionary<string, object> args)
        {
            OverrideService.UpdateSnapshot(args);
            return true;
        }
    }
}
