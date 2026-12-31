package com.oneuibook.prism;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Settings screens (grouped inset lists). */
final class Settings {
    private Settings() {}

    static boolean pref(Context c, String k, boolean def) { return MainActivity.prefs(c).getBoolean(k, def); }

    /** Has a hinge (Galaxy Z Fold…), or is showing a near-square unfolded screen right now. */
    static boolean isFoldable(Context c) {
        if (c.getPackageManager().hasSystemFeature("android.hardware.sensor.hinge_angle")) return true;
        float wd = Ui.screenW / Ui.density, hd = Ui.screenH / Ui.density;
        return Math.min(wd, hd) >= 600 && Math.max(wd, hd) / Math.max(1f, Math.min(wd, hd)) < 1.35f;
    }

    static String glassLabel(Context c, float t) {
        if (t <= 0.005f) return c.getString(R.string.glass_opaque);
        if (Math.abs(t - 0.5f) < 0.005f) return c.getString(R.string.glass_default);
        return Math.round(t * 100) + "%";
    }

    static View toggleRow(Widgets.Group g, int icon, String title, String key, boolean def, Runnable after) {
        View r = g.row(icon, Ui.ACCENT, title, null, false, null);
        Widgets.Toggle t = new Widgets.Toggle(g.getContext(), pref(g.getContext(), key, def));
        t.change = on -> {
            MainActivity.prefs(g.getContext()).edit().putBoolean(key, on).apply();
            if (after != null) after.run();
        };
        ((LinearLayout) r).addView(t);
        return r;
    }

    // ------------------------------------------------------------------ root
    static final class SettingsPage extends Page {
        SettingsPage(MainActivity m) {
            super(m, m.getString(R.string.tab_settings), true);
            headerIcons = new int[]{Icons.PROFILE};
            setGrouped(true);
        }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group acc = new Widgets.Group(m, m.getString(R.string.set_account));
            String who = Spotify.loggedIn() ? Widgets.nonEmpty(Spotify.userName, m.getString(R.string.connected)) : m.getString(R.string.not_connected);
            acc.row(Icons.PROFILE, Ui.ACCENT, "Spotify", who, true, v -> m.push(new AccountPage(m)));
            String ytmWho = YouTubeMusic.signedIn(m) ? YouTubeMusic.accountLabel(m) : m.getString(R.string.not_connected);
            acc.row(Icons.YTM, 0xFFFF2D55, m.getString(R.string.source_ytm), ytmWho, true, v -> m.push(new YouTubeMusicAccountPage(m)));
            String tidalWho = Tidal.loggedIn() ? Tidal.accountLabel(m) : m.getString(R.string.not_connected);
            acc.row(Icons.TIDAL, Tidal.brandColor(), m.getString(R.string.source_tidal), tidalWho, true, v -> m.push(new TidalAccountPage(m)));
            content.addView(acc, Widgets.MW);

            Widgets.Group app = new Widgets.Group(m, m.getString(R.string.set_application));
            app.row(Icons.SETTINGS, Ui.ACCENT, m.getString(R.string.set_general), null, true, v -> m.push(new GeneralPage(m)));
            app.row(Icons.APPEARANCE, Ui.ACCENT, m.getString(R.string.set_appearance), null, true, v -> m.push(new AppearancePage(m)));
            app.row(Icons.CONTENT, Ui.ACCENT, m.getString(R.string.set_content), null, true, v -> m.push(new ContentPage(m)));
            app.row(Icons.WAVE, Ui.ACCENT, m.getString(R.string.set_playback), null, true, v -> m.push(new PlaybackPage(m)));
            app.row(Icons.HEADPHONES, Ui.ACCENT, m.getString(R.string.bpa_title), NpuAudio.summary(m), true, v -> m.push(new BitPerfectAssistPage(m)));
            app.row(Icons.LYRICS, Ui.ACCENT, m.getString(R.string.set_lyrics), null, true, v -> m.push(new LyricsPage(m)));
            app.row(Icons.LABS, Ui.ACCENT, m.getString(R.string.set_labs), null, true, v -> m.push(new LabsPage(m)));
            app.row(Icons.STORAGE, Ui.ACCENT, m.getString(R.string.set_storage), null, true, v -> m.push(new StoragePage(m)));
            content.addView(app, Widgets.MW);

            Widgets.Group about = new Widgets.Group(m, null);
            about.row(Icons.INFO, Ui.ACCENT, m.getString(R.string.set_about), MainActivity.version(), true, v -> m.push(new AboutPage(m)));
            content.addView(about, Widgets.MW);
        }
    }

    abstract static class Sub extends Page {
        Sub(MainActivity m, int title) {
            super(m, m.getString(title), true);
            back = true;
            headerIcons = new int[0];
            setGrouped(true);
        }
    }

    // ------------------------------------------------------------------ account
    static final class AccountPage extends Sub {
        AccountPage(MainActivity m) { super(m, R.string.set_spotify_account); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group st = new Widgets.Group(m, m.getString(R.string.set_status));
            if (Spotify.loggedIn()) {
                String plan = Spotify.product == null ? "" : ("premium".equals(Spotify.product) ? "Premium" : "Free");
                st.row(Icons.PROFILE, Ui.ACCENT, Widgets.nonEmpty(Spotify.userName, m.getString(R.string.connected)), plan, false, null);
                st.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.reconnect), Spotify.hasScope("streaming") ? null : m.getString(R.string.needed_for_inapp), true, v -> Spotify.login(m));
                st.row(Icons.LOGOUT, Ui.ACCENT, m.getString(R.string.logout), null, false, v -> {
                    Spotify.logout();
                    Player.track = null;
                    Player.notifyAll0();
                    m.reloadAll();
                    rebuild();
                });
            } else {
                st.row(Icons.PROFILE, Ui.ACCENT, m.getString(R.string.not_connected), null, false, null);
                st.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.connect_spotify), null, true, v -> {
                    if (!Spotify.configured()) { editClientId(); return; }
                    Spotify.login(m);
                });
            }
            content.addView(st, Widgets.MW);
            if (Spotify.loggedIn() && !Spotify.isPremium())
                content.addView(Widgets.caption(m, m.getString(R.string.free_note)));

            Widgets.Group dev = new Widgets.Group(m, m.getString(R.string.set_developer));
            String id = Spotify.clientId();
            dev.row(Icons.KEY, Ui.ACCENT, "Client ID", id.isEmpty() ? m.getString(R.string.not_set) : mask(id), true, v -> editClientId());
            dev.row(Icons.LINK, Ui.ACCENT, "Redirect URI", Spotify.REDIRECT, false, v -> {
                ClipboardManager cm = (ClipboardManager) m.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Redirect URI", Spotify.REDIRECT));
                Toast.makeText(m, R.string.copied, Toast.LENGTH_SHORT).show();
            });
            dev.row(Icons.GLOBE, Ui.ACCENT, m.getString(R.string.open_dashboard), null, true, v -> {
                try { m.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard"))); } catch (Exception ignored) {}
            });
            content.addView(dev, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.setup_steps, Spotify.REDIRECT, m.getPackageName())));
        }

        private static String mask(String s) { return s.length() <= 8 ? s : s.substring(0, 4) + "…" + s.substring(s.length() - 4); }

        private void editClientId() {
            MainActivity m = main;
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setText(Spotify.clientId());
            field.setHint("0123456789abcdef…");
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle("Spotify Client ID")
                    .setMessage(R.string.client_id_help)
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        String v = field.getText().toString().trim().replaceAll("[^A-Za-z0-9]", "");
                        MainActivity.prefs(m).edit().putString("client_id", v).apply();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ YouTube Music Account & Built-in VPN
    static final class YouTubeMusicAccountPage extends Sub {
        private final Runnable vpnListener = () -> { if (isAttachedToWindow()) rebuild(); };

        YouTubeMusicAccountPage(MainActivity m) { super(m, R.string.ytm_account); }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            YtmVpn.listeners.add(vpnListener);
            YtmVpn.checkEgressRegion(main, false, null);
        }

        @Override protected void onDetachedFromWindow() {
            YtmVpn.listeners.remove(vpnListener);
            super.onDetachedFromWindow();
        }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group st = new Widgets.Group(m, m.getString(R.string.set_status));
            addYtmAccountRow(m, st);
            content.addView(st, Widgets.MW);

            // Built-in YouTube Music Regional VPN (US / Japan) + Accurate IP Check
            addVpnGroup(m);

            Widgets.Group pb = new Widgets.Group(m, m.getString(R.string.set_playback));
            toggleRow(pb, Icons.YTM, m.getString(R.string.ytm_direct), YtmDirect.PREF, true, null);
            toggleRow(pb, Icons.YTM, m.getString(R.string.ytm_adblock), YouTubeMusic.PREF_ADBLOCK, true, YouTubeMusic::syncAdBlock);
            content.addView(pb, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.ytm_direct_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.ytm_adblock_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.ytm_guest_note)));
        }

        private void addYtmAccountRow(MainActivity m, Widgets.Group st) {
            if (YouTubeMusic.signedIn(m)) {
                st.row(Icons.YTM, 0xFFFF2D55, YouTubeMusic.accountLabel(m), m.getString(R.string.connected), false, null);
                st.row(Icons.LOGOUT, Ui.ACCENT, m.getString(R.string.logout), null, false, v -> {
                    YouTubeMusic.signOut(m);
                    rebuild();
                });
            } else {
                st.row(Icons.YTM, 0xFFFF2D55, m.getString(R.string.not_connected), null, false, null);
                st.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.ytm_sign_in), null, true, v ->
                        YouTubeMusic.showSignInDialog(m, () -> { m.reloadAll(); rebuild(); }));
            }
        }

        private void addVpnGroup(MainActivity m) {
            Widgets.Group vpn = new Widgets.Group(m, m.getString(R.string.ytm_vpn_group));
            String curReg = YtmVpn.region(m);
            vpn.row(Icons.GLOBE, Ui.ACCENT, m.getString(R.string.ytm_vpn_status), YtmVpn.summaryText(m), false, null);
            String[][] regOpts = {
                    {YtmVpn.REGION_OFF, m.getString(R.string.ytm_vpn_off)},
                    {YtmVpn.REGION_US, m.getString(R.string.ytm_vpn_us)},
                    {YtmVpn.REGION_JP, m.getString(R.string.ytm_vpn_jp)}
            };
            addRegionOption(regOpts, vpn, curReg, m);
            vpn.row(Icons.REPEAT, Ui.ACCENT, m.getString(R.string.ytm_vpn_check_ip), null, false, v -> {
                Toast.makeText(m, R.string.loading, Toast.LENGTH_SHORT).show();
                YtmVpn.checkEgressRegion(m, true, ri -> {
                    if (isAttachedToWindow()) rebuild();
                    if (ri != null && !ri.country.isEmpty()) {
                        Toast.makeText(m, m.getString(R.string.ytm_kr_block_loc, ri.country, ri.ip.isEmpty() ? "-" : ri.ip), Toast.LENGTH_SHORT).show();
                    }
                });
            });
            String customReg = YtmVpn.REGION_JP.equals(curReg) ? YtmVpn.REGION_JP : YtmVpn.REGION_US;
            String curCustom = YtmVpn.customProxy(m, customReg);
            vpn.row(Icons.KEY, Ui.ACCENT, m.getString(R.string.ytm_vpn_custom_proxy) + " (" + customReg.toUpperCase(java.util.Locale.US) + ")",
                    curCustom.isEmpty() ? m.getString(R.string.not_set) : curCustom, true, v -> editCustomProxy(customReg));
            vpn.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.ytm_vpn_open_external), null, true, v ->
                    YtmVpn.openExternalVpn(m, () -> { if (isAttachedToWindow()) rebuild(); m.reloadContent(); }));
            content.addView(vpn, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.ytm_vpn_note)));
        }

        private void addRegionOption(String[][] regOpts, Widgets.Group vpn, String curReg, MainActivity m) {
            for (String[] o : regOpts) {
                final String target = o[0];
                vpn.option(o[1], target.equals(curReg), v -> {
                    if (target.equals(YtmVpn.region(m)) && (YtmVpn.REGION_OFF.equals(target) || YtmVpn.isBuiltInConnected())) return;
                    YtmVpn.setRegion(m, target, ok -> {
                        if (isAttachedToWindow()) rebuild();
                        if (!YtmVpn.REGION_OFF.equals(target)) {
                            Toast.makeText(m, ok
                                    ? m.getString(R.string.ytm_vpn_connected, YtmVpn.regionLabel(m, target))
                                    : m.getString(R.string.ytm_vpn_connect_failed, YtmVpn.regionLabel(m, target)), Toast.LENGTH_LONG).show();
                            if (ok) m.reloadContent();
                        } else {
                            m.reloadContent();
                        }
                    });
                    rebuild();
                });
            }
        }

        private void editCustomProxy(String reg) {
            MainActivity m = main;
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setText(YtmVpn.customProxy(m, reg));
            field.setHint(R.string.ytm_vpn_custom_hint);
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle(m.getString(R.string.ytm_vpn_custom_proxy) + " (" + reg.toUpperCase(java.util.Locale.US) + ")")
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        YtmVpn.setCustomProxy(m, reg, field.getText().toString().trim());
                        if (reg.equals(YtmVpn.region(m))) YtmVpn.setRegion(m, reg, ok -> { if (isAttachedToWindow()) rebuild(); });
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ TIDAL Account
    static final class TidalAccountPage extends Sub {
        TidalAccountPage(MainActivity m) { super(m, R.string.tidal_account); }

        @Override void build() {
            MainActivity m = main;
            boolean apiOn = Tidal.loggedIn();
            boolean webOn = Tidal.webSignedIn();

            // 1) Current status & playback quality only
            addTidalStatus(m, apiOn, webOn);

            // 2) Ordered account connection & developer setup flow (all in-app)
            addTidalSetup(m, webOn, apiOn);
            content.addView(Widgets.caption(m, m.getString(R.string.tidal_setup_steps, Tidal.REDIRECT)));
        }

        private void addTidalStatus(MainActivity m, boolean apiOn, boolean webOn) {
            Widgets.Group st = new Widgets.Group(m, m.getString(R.string.set_status));
            String statusSub = apiOn
                    ? (Tidal.country + " · " + m.getString(webOn ? R.string.tidal_web_connected : R.string.tidal_web_connect_hint))
                    : (webOn ? m.getString(R.string.tidal_web_connected) : null);
            st.row(Icons.TIDAL, Tidal.brandColor(),
                    apiOn ? Tidal.accountLabel(m) : m.getString(R.string.not_connected),
                    statusSub, false, null);
            String webQual = Tidal.detectedWebQuality();
            String qualSub;
            if (webOn) {
                qualSub = !webQual.isEmpty()
                        ? (Tidal.audioQualityShortLabel(webQual) + " · " + m.getString(R.string.tidal_quality_web_hint))
                        : m.getString(R.string.tidal_quality_web_hint);
            } else {
                qualSub = Tidal.audioQualityLabel(m, Tidal.audioQuality());
            }
            st.row(Icons.WAVE, Ui.ACCENT,
                    m.getString(R.string.tidal_audio_quality), qualSub, true, v -> {
                        if (Tidal.webSignedIn()) Tidal.showWebSettingsDialog(m, this::rebuild);
                        else pickQuality();
                    });
            if (apiOn || webOn) {
                st.row(Icons.LOGOUT, Ui.ACCENT, m.getString(R.string.logout), null, false, v -> {
                    Tidal.logout();
                    Tidal.signOutWeb(m);
                    if (Player.tidal()) { Player.track = null; Player.notifyAll0(); }
                    m.syncOverride();
                    m.reloadAll();
                    rebuild();
                });
            }
            content.addView(st, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(webOn ? R.string.tidal_quality_web_note : R.string.tidal_quality_note)));
        }

        private void addTidalSetup(MainActivity m, boolean webOn, boolean apiOn) {
            Widgets.Group dev = new Widgets.Group(m, m.getString(R.string.tidal_connect_group));
            addTidalSteps(dev, m, webOn);
            String id = Tidal.clientId();
            String masked = id.length() <= 8 ? id : (id.substring(0, 4) + "…" + id.substring(id.length() - 4));
            dev.row(Icons.KEY, Ui.ACCENT, m.getString(R.string.tidal_step_client_id),
                    id.isEmpty() ? m.getString(R.string.not_set) : masked, true, v -> editClientId());
            dev.row(Icons.LINK, Ui.ACCENT,
                    apiOn ? m.getString(R.string.reconnect) : m.getString(R.string.tidal_step_api_connect),
                    apiOn ? Tidal.accountLabel(m) : null, true, v -> {
                        if (!Tidal.configured()) { editClientId(); return; }
                        Tidal.login(m, this::rebuild);
                    });
            content.addView(dev, Widgets.MW);
        }

        private void addTidalSteps(Widgets.Group dev, MainActivity m, boolean webOn) {
            dev.row(Icons.GLOBE, Ui.ACCENT,
                    m.getString(R.string.tidal_step_web_login),
                    m.getString(webOn ? R.string.tidal_web_connected : R.string.tidal_web_connect_hint),
                    true, v -> {
                        if (!Tidal.webSignedIn()) {
                            Tidal.showWebSignInDialog(m, this::rebuild);
                        } else {
                            new AlertDialog.Builder(m)
                                    .setTitle(R.string.tidal_web_player)
                                    .setItems(new String[]{
                                            m.getString(R.string.tidal_web_open),
                                            m.getString(R.string.tidal_web_disconnect)
                                    }, (d, w) -> {
                                        if (w == 0) Tidal.showWebSettingsDialog(m, this::rebuild);
                                        else { Tidal.signOutWeb(m); rebuild(); }
                                    })
                                    .setNegativeButton(R.string.cancel, null)
                                    .show();
                        }
                    });
            dev.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.tidal_step_redirect), Tidal.REDIRECT, false, v -> {
                ClipboardManager cm = (ClipboardManager) m.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Redirect URI", Tidal.REDIRECT));
                Toast.makeText(m, R.string.copied, Toast.LENGTH_SHORT).show();
            });
            dev.row(Icons.GLOBE, Ui.ACCENT, m.getString(R.string.tidal_step_dashboard), "developer.tidal.com", true,
                    v -> Tidal.showDeveloperDashboardDialog(m));
        }

        private void pickQuality() {
            MainActivity m = main;
            String cur = Tidal.audioQuality();
            String[] labels = new String[Tidal.AUDIO_QUALITIES.length];
            int checked = 1;
            for (int i = 0; i < Tidal.AUDIO_QUALITIES.length; i++) {
                String q = Tidal.AUDIO_QUALITIES[i];
                labels[i] = Tidal.audioQualityLabel(m, q);
                if (q.equals(cur)) checked = i;
            }
            new AlertDialog.Builder(m)
                    .setTitle(R.string.tidal_audio_quality)
                    .setSingleChoiceItems(labels, checked, (d, w) -> {
                        Tidal.setAudioQuality(m, Tidal.AUDIO_QUALITIES[w]);
                        d.dismiss();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private void editClientId() {
            MainActivity m = main;
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setText(Tidal.clientId());
            field.setHint("TIDAL Client ID");
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle("TIDAL Client ID")
                    .setMessage(R.string.tidal_client_id_help)
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        Tidal.setClientId(m, field.getText().toString());
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ general (language)
    static final class GeneralPage extends Sub {
        GeneralPage(MainActivity m) { super(m, R.string.set_general); }

        @Override void build() {
            MainActivity m = main;
            String cur = MainActivity.prefs(m).getString("lang", "system");
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.set_language));
            String[][] opts = {{"system", m.getString(R.string.lang_system)}, {"ko", "한국어"}, {"en", "English"}, {"ja", "日本語"}};
            for (String[] o : opts) g.option(o[1], o[0].equals(cur), v -> {
                MainActivity.prefs(m).edit().putString("lang", o[0]).apply();
                m.recreate();
            });
            content.addView(g, Widgets.MW);
            addBatteryGroup(m);
        }

        /** B1B8: follows the phone's power saver unless the user decides otherwise. */
        private void addBatteryGroup(MainActivity m) {
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.battery_title));
            String[][] opts = {{Power.AUTO, m.getString(R.string.battery_auto)}, {Power.ON, m.getString(R.string.battery_on)},
                    {Power.OFF, m.getString(R.string.battery_off)}};
            for (String[] o : opts) g.option(o[1], o[0].equals(Power.mode()), v -> { Power.setMode(m, o[0]); rebuild(); });
            content.addView(g, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.battery_note)));
        }
    }

    // ------------------------------------------------------------------ appearance
    static final class AppearancePage extends Sub {
        private String accentEditSource;

        AppearancePage(MainActivity m) {
            super(m, R.string.set_appearance);
            accentEditSource = MainActivity.source(m);
        }

        @Override void build() {
            MainActivity m = main;
            String cur = MainActivity.prefs(m).getString("theme", "system");
            addThemeGroup(m, cur);
            // app style: A (glass), G (One UI 9.5 frosted pills), or E (Google AI Energy)
            addStyleGroup(m);
            // app launcher icon switcher (new Rainbow Prism default vs Classic Prism)
            addIconGroup(m);
            content.addView(Widgets.caption(m, m.getString(R.string.app_icon_note)));
            addFoldableGroup(m);
            addTabletGroup(m);
            addCoverGroup(m);
            Widgets.Group lv = new Widgets.Group(m, null);
            View lr = lv.row(Icons.APPEARANCE, Ui.ACCENT, m.getString(R.string.glass_level), glassLabel(m, Ui.glassT), false, null);
            addGlassGroup(m, lr, lv);
        }

        private void addThemeGroup(MainActivity m, String cur) {
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.set_theme));
            String[][] opts = {{"system", m.getString(R.string.theme_system)}, {"light", m.getString(R.string.theme_light)}, {"dark", m.getString(R.string.theme_dark)}};
            for (String[] o : opts) g.option(o[1], o[0].equals(cur), v -> {
                MainActivity.prefs(m).edit().putString("theme", o[0]).apply();
                m.recreate();
            });
            content.addView(g, Widgets.MW);
        }

        private void addStyleGroup(MainActivity m) {
            Widgets.Group sg = new Widgets.Group(m, m.getString(R.string.player_style));
            String curSt = MainActivity.prefs(m).getString("player_style", "prism");
            String[][] sts = {{"prism", m.getString(R.string.player_style_prism)}, {"oneui", m.getString(R.string.player_style_oneui)}, {"google", m.getString(R.string.player_style_google)}};
            for (String[] o : sts) sg.option(o[1], o[0].equals(curSt), v -> {
                if (o[0].equals(MainActivity.prefs(m).getString("player_style", "prism"))) return;
                MainActivity.prefs(m).edit().putString("player_style", o[0]).apply();
                Ui.eStyle = "google".equals(o[0]);
                AiStyle.introRequested = Ui.eStyle;
                Ui.gStyle = "oneui".equals(o[0]) || Ui.eStyle;
                Ui.syncAccent(m);
                m.refreshAppearance();
            });
            content.addView(sg, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.style_note)));
            if (Ui.eStyle) {
                // the Android style has one main colour of its own, for every source
                Widgets.Group mg = new Widgets.Group(m, m.getString(R.string.set_main_color));
                mg.card.addView(buildMainColorPicker(m), Widgets.MW);
                content.addView(mg, Widgets.MW);
                content.addView(Widgets.caption(m, m.getString(R.string.main_color_note)));
            } else {
                // accent color palette (8 presets per source including system dynamic color)
                Widgets.Group cg = new Widgets.Group(m, m.getString(R.string.set_accent));
                cg.card.addView(buildAccentPicker(m), Widgets.MW);
                content.addView(cg, Widgets.MW);
                content.addView(Widgets.caption(m, m.getString(R.string.accent_per_source_note)));
            }
        }

        private void addIconGroup(MainActivity m) {
            Widgets.Group ig = new Widgets.Group(m, m.getString(R.string.set_app_icon));
            ig.card.addView(buildIconPicker(m), Widgets.MW);
            content.addView(ig, Widgets.MW);
        }

        private void addFoldableGroup(MainActivity m) {
            if (isFoldable(m)) {
                // unfolded inner screen: the foldable layout (right-hand tab rail) or the tablet one (top tabs + sidebar)
                Widgets.Group uf = new Widgets.Group(m, m.getString(R.string.unfold_ui));
                String curUf = MainActivity.prefs(m).getString("unfold_ui", "fold");
                String[][] ufs = {{"fold", m.getString(R.string.unfold_fold)}, {"tablet", m.getString(R.string.unfold_tablet)}};
                for (String[] o : ufs) uf.option(o[1], o[0].equals(curUf), v -> {
                    if (o[0].equals(MainActivity.prefs(m).getString("unfold_ui", "fold"))) return;
                    MainActivity.prefs(m).edit().putString("unfold_ui", o[0]).apply();
                    m.recreate();
                });
                content.addView(uf, Widgets.MW);
                content.addView(Widgets.caption(m, m.getString(R.string.unfold_note)));
            }
        }

        private void addTabletGroup(MainActivity m) {
            if (Ui.isGoogleBook || Ui.screenW / Ui.density >= 600 || Ui.screenH / Ui.density >= 600) {
                Widgets.Group dg = new Widgets.Group(m, m.getString(R.string.desktop_ui_group));
                String curDm = MainActivity.prefs(m).getString("desktop_ui_mode", "auto");
                String[][] dms = {
                        {"auto", m.getString(R.string.desktop_ui_auto)},
                        {"desktop", m.getString(R.string.desktop_ui_pc)},
                        {"tablet", m.getString(R.string.desktop_ui_tablet)}
                };
                for (String[] o : dms) dg.option(o[1], o[0].equals(curDm), v -> {
                    if (o[0].equals(MainActivity.prefs(m).getString("desktop_ui_mode", "auto"))) return;
                    MainActivity.prefs(m).edit().putString("desktop_ui_mode", o[0]).apply();
                    Ui.desktopUiMode = o[0];
                    Ui.desktopUi = Ui.computeDesktopUi(m, Ui.screenW, Ui.screenH);
                    m.syncDesktopChrome();
                    m.refreshAppearance();
                    if (Ui.desktopUi) m.openSidebar(false);
                    else m.closeSidebar();
                    rebuild();
                });
                content.addView(dg, Widgets.MW);
                content.addView(Widgets.caption(m, m.getString(R.string.desktop_ui_note)));
            }
        }

        private void addCoverGroup(MainActivity m) {
            Widgets.Group ui = new Widgets.Group(m, m.getString(R.string.set_interface));
            toggleRow(ui, Icons.CONTENT, m.getString(R.string.keep_expanded), "keep_expanded", false, () -> m.dock.setCollapsed(false));
            toggleRow(ui, Icons.SIDEBAR, m.getString(R.string.cover_right_rail), "cover_right_rail", false, () -> {
                Ui.coverRightRail = MainActivity.prefs(m).getBoolean("cover_right_rail", false);
                m.recreate();
            });
            int raise = MainActivity.prefs(m).getInt("raise_dp", Dock.RAISE_DEFAULT);
            View rr = ui.row(Icons.CHEVRON_UP, Ui.ACCENT, m.getString(R.string.raise_controls), raise + " dp", false, null);
            Widgets.GlassSlider sl = new Widgets.GlassSlider(m, raise / 24f, 12);
            sl.change = v -> {
                int dp = Math.round(v * 24);
                MainActivity.prefs(m).edit().putInt("raise_dp", dp).apply();
                Object tv = rr.getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(dp + " dp");
                m.dock.requestLayout();
                m.dock.invalidate();
            };
            ui.card.addView(sl, Widgets.MW);
            content.addView(ui, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.raise_note)));
        }

        private void addGlassGroup(MainActivity m, View lr, Widgets.Group lv) {
            // 0 = opaque, middle = default, 1 = the old "high" transparency; snaps to the middle near it
            Widgets.GlassSlider gs = new Widgets.GlassSlider(m, Ui.glassT, 10);
            gs.change = v -> {
                float t = Math.abs(v - 0.5f) < 0.03f ? 0.5f : v;
                Ui.glassT = t;
                MainActivity.prefs(m).edit().putFloat("glass_t", t).apply();
                Object tv = lr.getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(glassLabel(m, t));
                m.invalidateChrome();
            };
            lv.card.addView(gs, Widgets.MW);
            content.addView(lv, Widgets.MW);
            Widgets.Group fx = new Widgets.Group(m, m.getString(R.string.set_effects));
            toggleRow(fx, Icons.APPEARANCE, m.getString(R.string.glass_effect), "glass", true, () -> { Ui.glass = pref(m, "glass", true); m.invalidateChrome(); });
            content.addView(fx, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.glass_note)));
        }

        private View buildIconPicker(MainActivity m) {
            String cur = MainActivity.prefs(m).getString("app_icon", "classic");
            if (!"classic".equals(cur) && !"neon".equals(cur) && !"bloom".equals(cur)) cur = "classic";
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(12), Ui.dp(14), Ui.dp(12), Ui.dp(14));
            String[][] icons = {
                    {"classic", m.getString(R.string.app_icon_classic)},
                    {"neon", m.getString(R.string.app_icon_neon)},
                    {"bloom", m.getString(R.string.app_icon_bloom)}
            };
            int[] resIds = {R.mipmap.ic_launcher_classic, R.mipmap.ic_launcher_neon, R.mipmap.ic_launcher_bloom};
            for (int i = 0; i < icons.length; i++) {
                addIconChoice(icons, i, cur, m, resIds, row);
            }
            return row;
        }

        private void addIconChoice(String[][] icons, int i, String cur, MainActivity m, int[] resIds, LinearLayout row) {
            final String key = icons[i][0];
            final boolean selected = key.equals(cur);
            LinearLayout card = new LinearLayout(m);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            card.setPadding(Ui.dp(8), Ui.dp(13), Ui.dp(8), Ui.dp(11));
            android.graphics.drawable.GradientDrawable bg = Ui.round(selected ? Ui.alpha(Ui.ACCENT, 0.11f) : Ui.chip(), 18);
            bg.setStroke(Ui.dp(selected ? 2f : 0.8f), selected ? Ui.ACCENT : Ui.separator());
            card.setBackground(bg);

            android.widget.ImageView iv = new android.widget.ImageView(m);
            iv.setImageResource(resIds[i]);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(16));
                }
            });
            iv.setClipToOutline(true);
            iv.setElevation(Ui.dpf(4));
            card.addView(iv, new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(56)));

            TextView lbl = Ui.text(m, icons[i][1], 12.5f, selected ? Ui.semibold : Ui.medium, selected ? Ui.ACCENT : Ui.text());
            lbl.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = Ui.dp(8);
            card.addView(lbl, llp);

            card.setOnClickListener(v -> {
                String saved = MainActivity.prefs(m).getString("app_icon", "classic");
                if (key.equals(saved)) return;
                applyAppIcon(m, key);
                rebuild();
            });
            Ui.press(card, 0.96f);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < icons.length - 1) clp.rightMargin = Ui.dp(8);
            row.addView(card, clp);
        }

        static void applyAppIcon(Context c, String key) {
            if (!"neon".equals(key) && !"bloom".equals(key)) key = "classic";
            MainActivity.prefs(c).edit().putString("app_icon", key).apply();
            try {
                android.content.pm.PackageManager pm = c.getPackageManager();
                String pkg = c.getPackageName();
                String[][] map = {
                        {"classic", pkg + ".LauncherClassic"},
                        {"neon", pkg + ".LauncherNeon"},
                        {"bloom", pkg + ".LauncherBloom"}
                };
                // Enable target alias FIRST before disabling the others so Android never sees 0 launcher activities
                for (String[] m : map) {
                    if (m[0].equals(key)) {
                        pm.setComponentEnabledSetting(new android.content.ComponentName(pkg, m[1]),
                                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                                android.content.pm.PackageManager.DONT_KILL_APP);
                    }
                }
                for (String[] m : map) {
                    if (!m[0].equals(key)) {
                        pm.setComponentEnabledSetting(new android.content.ComponentName(pkg, m[1]),
                                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                android.content.pm.PackageManager.DONT_KILL_APP);
                    }
                }
                Toast.makeText(c, R.string.app_icon_changed, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
        }

        private View buildMainColorPicker(MainActivity m) {
            final android.content.SharedPreferences prefs = MainActivity.prefs(m);
            if (accentEditSource == null || accentEditSource.isEmpty()) accentEditSource = MainActivity.source(m);
            final String editSource = accentEditSource;
            final String cur = GFx.mainColorKey(prefs, editSource);
            final int[] labels = {R.string.main_color_google, R.string.accent_blue, R.string.accent_indigo, R.string.accent_pink,
                    R.string.main_color_red, R.string.accent_orange, R.string.accent_yellow, R.string.accent_green,
                    R.string.accent_teal, R.string.accent_dynamic};
            LinearLayout grid = new LinearLayout(m);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(10));

            // 3-way per-source segmented selector (Local / Spotify / YT Music) with live main color dots
            addSourcePills(m, editSource, prefs, grid);

            LinearLayout row = null;
            for (int i = 0; i < GFx.MAIN_KEYS.length; i++) {
                if (i % 5 == 0) {
                    row = new LinearLayout(m);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) rlp.topMargin = Ui.dp(10);
                    grid.addView(row, rlp);
                }
                fillColorCell(i, cur, m, labels, editSource, row);
            }
            return grid;
        }

        private void addSourcePills(MainActivity m, String editSource, android.content.SharedPreferences prefs, LinearLayout grid) {
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(m);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setFillViewport(true);
            LinearLayout srcRow = new LinearLayout(m);
            srcRow.setOrientation(LinearLayout.HORIZONTAL);
            srcRow.setPadding(Ui.dp(4), Ui.dp(2), Ui.dp(4), Ui.dp(12));
            String[][] srcs = {
                    {"local", m.getString(R.string.source_local_short)},
                    {"spotify", "Spotify"},
                    {"ytm", "YT Music"},
                    {"tidal", "TIDAL"}
            };
            for (int s = 0; s < srcs.length; s++) {
                addSourcePill(srcs, s, editSource, prefs, m, srcRow);
            }
            hsv.addView(srcRow);
            grid.addView(hsv, Widgets.MW);
        }

        private void addSourcePill(String[][] srcs, int s, String editSource, android.content.SharedPreferences prefs, MainActivity m,
                LinearLayout srcRow) {
            final String sk = srcs[s][0];
            final boolean sSel = sk.equals(editSource);
            String sKey = GFx.mainColorKey(prefs, sk);
            int[] sPair = GFx.pairFor(m, sKey);
            int srcCol = sPair != null ? sPair[0] : ("google".equals(sKey) ? 0xFF3186FF : 0xFF8A8A8E);
            int[] dotSwatches = sPair != null ? new int[]{sPair[0], sPair[1]}
                    : ("google".equals(sKey) ? new int[]{0xFF3186FF, 0xFFFC413D, 0xFFFFC700, 0xFF00AF57}
                    : new int[]{0xFF8A8A8E, 0xFF8A8A8E});
            LinearLayout pill = new LinearLayout(m);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            pill.setTag("ecolor_src:" + sk);
            android.graphics.drawable.GradientDrawable bg = Ui.round(sSel ? Ui.alpha(srcCol, Ui.dark ? 0.24f : 0.14f) : Ui.chip(), 100);
            if (sSel) bg.setStroke(Math.max(1, Ui.dp(1.4f)), srcCol);
            pill.setBackground(bg);

            View dot = new View(m);
            android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, dotSwatches);
            dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setBackground(dotBg);
            pill.addView(dot, new LinearLayout.LayoutParams(Ui.dp(9), Ui.dp(9)));

            TextView stv = Ui.text(m, srcs[s][1], 12f, sSel ? Ui.bold : Ui.medium, sSel ? Ui.text() : Ui.text2());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = Ui.dp(6);
            pill.addView(stv, tlp);

            pill.setOnClickListener(v -> {
                if (sk.equals(accentEditSource)) return;
                accentEditSource = sk;
                rebuild();
            });
            Ui.press(pill, 0.95f);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pill.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(8));
            if (s > 0) plp.leftMargin = Ui.dp(6);
            srcRow.addView(pill, plp);
        }

        private void fillColorCell(int i, String cur, MainActivity m, int[] labels, String editSource, LinearLayout row) {
            final String key = GFx.MAIN_KEYS[i];
            final boolean selected = key.equals(cur);
            int[] pair = GFx.pairFor(m, key);
            int[] swatch = pair != null ? new int[]{pair[0], pair[0], pair[1]}
                    : "google".equals(key) ? new int[]{0xFF3186FF, 0xFFFC413D, 0xFFFFC700, 0xFF00AF57}
                    : new int[]{0xFF8A8A8E, 0xFF8A8A8E};
            LinearLayout cell = new LinearLayout(m);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            cell.setPadding(Ui.dp(1), Ui.dp(4), Ui.dp(1), Ui.dp(4));
            cell.setTag("ecolor:" + key);
            FrameLayout ring = new FrameLayout(m);
            TextView lbl = addColorDot(selected, swatch, ring, m, cell, labels, i);
            lbl.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = Ui.dp(4);
            cell.addView(lbl, llp);
            cell.setOnClickListener(v -> {
                if (key.equals(GFx.mainColorKey(MainActivity.prefs(m), editSource))) return;
                GFx.setMainColorForSource(m, editSource, key);
                if (editSource.equals(MainActivity.source(m))) m.refreshAppearance();
                else rebuild();
            });
            Ui.press(cell, 0.92f);
            row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        private TextView addColorDot(boolean selected, int[] swatch, FrameLayout ring, MainActivity m, LinearLayout cell, int[] labels, int i) {
            if (selected) {
                android.graphics.drawable.GradientDrawable rg = Ui.round(0x00000000, 100);
                rg.setStroke(Ui.dp(2.2f), swatch[0]);
                ring.setBackground(rg);
            }
            FrameLayout dot = new FrameLayout(m);
            android.graphics.drawable.GradientDrawable fill = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, swatch);
            fill.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setBackground(fill);
            if (selected) {
                Icons.IconView ck = new Icons.IconView(m, Icons.CHECK, 18,
                        GFx.isLight(swatch[0]) ? 0xFF2A2200 : 0xFFFFFFFF);
                dot.addView(ck, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), android.view.Gravity.CENTER));
            }
            ring.addView(dot, new FrameLayout.LayoutParams(Ui.dp(36), Ui.dp(36), android.view.Gravity.CENTER));
            cell.addView(ring, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
            TextView lbl = Ui.text(m, m.getString(labels[i]), 11.5f, selected ? Ui.semibold : Ui.regular, selected ? Ui.text() : Ui.text2());
            return lbl;
        }

        private View buildAccentPicker(MainActivity m) {
            android.content.SharedPreferences prefs = MainActivity.prefs(m);
            if (accentEditSource == null || accentEditSource.isEmpty()) accentEditSource = MainActivity.source(m);
            final String editSource = accentEditSource;
            String curKey = Ui.accentKey(prefs, editSource);
            LinearLayout grid = new LinearLayout(m);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(10));

            // 3-way per-source segmented selector (Local / Spotify / YT Music) with live color dots
            addAccentSourcePills(m, editSource, prefs, grid);

            int cols = 4;
            LinearLayout row = null;
            for (int i = 0; i < Ui.ACCENT_KEYS.length; i++) {
                if (i % cols == 0) {
                    row = new LinearLayout(m);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) rlp.topMargin = Ui.dp(10);
                    grid.addView(row, rlp);
                }
                addAccentCell(i, m, curKey, editSource, row);
            }
            return grid;
        }

        private void addAccentSourcePills(MainActivity m, String editSource, android.content.SharedPreferences prefs, LinearLayout grid) {
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(m);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setFillViewport(true);
            LinearLayout srcRow = new LinearLayout(m);
            srcRow.setOrientation(LinearLayout.HORIZONTAL);
            srcRow.setPadding(Ui.dp(4), Ui.dp(2), Ui.dp(4), Ui.dp(12));
            String[][] srcs = {
                    {"local", m.getString(R.string.source_local_short)},
                    {"spotify", "Spotify"},
                    {"ytm", "YT Music"},
                    {"tidal", "TIDAL"}
            };
            for (int s = 0; s < srcs.length; s++) {
                addAccentSourcePill(srcs, s, editSource, m, prefs, srcRow);
            }
            hsv.addView(srcRow);
            grid.addView(hsv, Widgets.MW);
        }

        private void addAccentSourcePill(String[][] srcs, int s, String editSource, MainActivity m,
                android.content.SharedPreferences prefs, LinearLayout srcRow) {
            final String sk = srcs[s][0];
            final boolean sSel = sk.equals(editSource);
            int srcCol = Ui.resolveAccent(m, Ui.accentKey(prefs, sk));
            LinearLayout pill = new LinearLayout(m);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            android.graphics.drawable.GradientDrawable bg = Ui.round(sSel ? Ui.alpha(srcCol, Ui.dark ? 0.24f : 0.14f) : Ui.chip(), 100);
            if (sSel) bg.setStroke(Math.max(1, Ui.dp(1.4f)), srcCol);
            pill.setBackground(bg);

            View dot = new View(m);
            dot.setBackground(Ui.round(srcCol, 100));
            pill.addView(dot, new LinearLayout.LayoutParams(Ui.dp(9), Ui.dp(9)));

            TextView stv = Ui.text(m, srcs[s][1], 12f, sSel ? Ui.bold : Ui.medium, sSel ? Ui.text() : Ui.text2());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = Ui.dp(6);
            pill.addView(stv, tlp);

            pill.setOnClickListener(v -> {
                if (sk.equals(accentEditSource)) return;
                accentEditSource = sk;
                rebuild();
            });
            Ui.press(pill, 0.95f);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pill.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(8));
            if (s > 0) plp.leftMargin = Ui.dp(6);
            srcRow.addView(pill, plp);
        }

        private void addAccentCell(int i, MainActivity m, String curKey, String editSource, LinearLayout row) {
            final String key = Ui.ACCENT_KEYS[i];
            final int color = Ui.resolveAccent(m, key);
            final boolean selected = key.equals(curKey);
            LinearLayout cell = new LinearLayout(m);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            cell.setPadding(Ui.dp(2), Ui.dp(4), Ui.dp(2), Ui.dp(4));
            cell.setTag("accent:" + key);

            FrameLayout ring = new FrameLayout(m);
            if (selected) {
                android.graphics.drawable.GradientDrawable rg = Ui.round(0x00000000, 100);
                rg.setStroke(Ui.dp(2.2f), color);
                ring.setBackground(rg);
            }
            FrameLayout dot = new FrameLayout(m);
            dot.setBackground(Ui.round(color, 100));
            if (selected) {
                Icons.IconView ck = new Icons.IconView(m, Icons.CHECK, 18, 0xFFFFFFFF);
                dot.addView(ck, new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20), android.view.Gravity.CENTER));
            }
            ring.addView(dot, new FrameLayout.LayoutParams(Ui.dp(36), Ui.dp(36), android.view.Gravity.CENTER));
            cell.addView(ring, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));

            TextView lbl = Ui.text(m, m.getString(Ui.ACCENT_LABELS[i]), 11.5f, selected ? Ui.semibold : Ui.regular, selected ? Ui.text() : Ui.text2());
            lbl.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = Ui.dp(4);
            cell.addView(lbl, llp);

            cell.setOnClickListener(v -> {
                if (key.equals(Ui.accentKey(MainActivity.prefs(m), editSource))) return;
                Ui.setAccentForSource(m, editSource, key);
                if (editSource.equals(MainActivity.source(m))) m.refreshAppearance();
                else rebuild();
            });
            Ui.press(cell, 0.92f);
            row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ------------------------------------------------------------------ content
    static final class ContentPage extends Sub {
        ContentPage(MainActivity m) { super(m, R.string.set_content); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group group = new Widgets.Group(m, m.getString(R.string.set_home_sections));
            toggleRow(group, Icons.RECAP, m.getString(R.string.home_recap), "home_recap", true, m::reloadContent);
            toggleRow(group, Icons.ARTIST, m.getString(R.string.home_artists), "home_artists", true, m::reloadContent);
            content.addView(group, Widgets.MW);

            // device music: albums tagged "Name Disc 1", "Name Disc 2"… shown as one album
            Widgets.Group dg = new Widgets.Group(m, m.getString(R.string.source_local));
            dg.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.nas_title), NasMusic.status(m), true, v -> {
                markDirty();
                m.push(new NasPage(m, null));
            });
            toggleRow(dg, Icons.HOME, m.getString(R.string.showcase_home_title), "local_home_toggle", LocalHome.showcaseOn(m), () -> {
                boolean on = MainActivity.prefs(m).getBoolean("local_home_toggle", true);
                MainActivity.prefs(m).edit().putString("local_home", on ? "showcase" : "classic").apply();
                m.reloadContent();
            });
            toggleRow(dg, Icons.ALBUM, m.getString(R.string.merge_discs), "merge_discs", true, () -> LocalMusic.reload(m, m::reloadContent));
            toggleRow(dg, Icons.NOTE, m.getString(R.string.dup_hide), Duplicates.PREF_HIDE, false, () -> LocalMusic.reload(m, m::reloadContent));
            dg.row(Icons.LIST, Ui.ACCENT, m.getString(R.string.dup_files), LocalMusic.duplicates.isEmpty() ? m.getString(R.string.filter_none)
                    : Ui.songs(m, LocalMusic.duplicates.size()), true, v -> m.push(new DuplicatesPage(m)));
            int curMin = LocalMusic.minDurationSec(m);
            String minLabel = curMin <= 0 ? m.getString(R.string.filter_off) : m.getString(R.string.filter_seconds, curMin);
            dg.row(Icons.CLOCK, Ui.ACCENT, m.getString(R.string.local_min_dur_title), minLabel, true, v -> {
                int[] opts = {0, 15, 30, 60};
                String[] labels = {
                        m.getString(R.string.filter_off),
                        m.getString(R.string.filter_seconds, 15),
                        m.getString(R.string.filter_seconds, 30),
                        m.getString(R.string.filter_seconds, 60)
                };
                int sel = 0;
                for (int i = 0; i < opts.length; i++) if (opts[i] == curMin) sel = i;
                new android.app.AlertDialog.Builder(m)
                        .setTitle(R.string.local_min_dur_title)
                        .setSingleChoiceItems(labels, sel, (d, idx) -> {
                            MainActivity.prefs(m).edit().putInt(LocalMusic.PREF_MIN_DUR, opts[idx]).apply();
                            d.dismiss();
                            LocalMusic.reload(m, () -> { m.reloadContent(); if (isAttachedToWindow()) rebuild(); });
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            });
            java.util.Set<String> excl = LocalMusic.excludedFolders(m);
            String exclLabel = excl.isEmpty() ? m.getString(R.string.filter_none) : m.getString(R.string.local_excluded_count, excl.size());
            dg.row(Icons.STORAGE, Ui.ACCENT, m.getString(R.string.local_excluded_folders_title), exclLabel, true, v -> {
                java.util.List<String> folders = new ArrayList<>(LocalMusic.allFolders.keySet());
                for (String ex : excl) if (!folders.contains(ex)) folders.add(ex);
                if (folders.isEmpty()) { Player.toast(R.string.folder_empty); return; }
                CharSequence[] names = new CharSequence[folders.size()];
                boolean[] checked = new boolean[folders.size()];
                for (int i = 0; i < folders.size(); i++) {
                    String f = folders.get(i);
                    int cnt = LocalMusic.allFolders.getOrDefault(f, 0);
                    names[i] = f + " (" + cnt + ")";
                    checked[i] = excl.contains(f);
                }
                new android.app.AlertDialog.Builder(m)
                        .setTitle(R.string.local_excluded_folders_title)
                        .setMultiChoiceItems(names, checked, (d, i, ch) -> checked[i] = ch)
                        .setPositiveButton(R.string.save, (d, w) -> {
                            java.util.List<String> out = new ArrayList<>();
                            for (int i = 0; i < folders.size(); i++) if (checked[i]) out.add(folders.get(i));
                            LocalMusic.setExcludedFolders(m, out);
                            LocalMusic.reload(m, () -> { m.reloadContent(); if (isAttachedToWindow()) rebuild(); });
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            });
            content.addView(dg, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.dup_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.merge_discs_note)));

            if (LocalHome.showcaseOn(m)) addLocalRows(m);

            // home order: each section with up / down buttons
            Widgets.Group og = new Widgets.Group(m, m.getString(R.string.home_order));
            String[] order = Pages.homeOrder(m);
            for (int i = 0; i < order.length; i++) {
                final int idx = i;
                View r = og.row(0, 0, m.getString(Pages.homeTitle(order[i])), null, false, null);
                LinearLayout row = (LinearLayout) r;
                row.addView(moveButton(m, true, idx > 0, () -> moveHome(order, idx, -1)));
                row.addView(moveButton(m, false, idx < order.length - 1, () -> moveHome(order, idx, 1)));
            }
            content.addView(og, Widgets.MW);
            Widgets.Group rg = new Widgets.Group(m, null);
            rg.row(Icons.REPEAT, Ui.ACCENT, m.getString(R.string.home_order_reset), null, false, v -> {
                MainActivity.prefs(m).edit().remove("home_order").apply();
                m.reloadContent();
                rebuild();
            });
            content.addView(rg, Widgets.MW);
        }

        /** B1E2: the rows of the home of on-device music: order, and shown or not. */
        private void addLocalRows(MainActivity m) {
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.local_rows));
            String[] rows = LocalHome.rows(m);
            for (int i = 0; i < rows.length; i++) {
                final int at = i;
                boolean shown = !rows[i].startsWith("-");
                String key = shown ? rows[i] : rows[i].substring(1);
                int title = LocalHome.ROW_TITLES[java.util.Arrays.asList(LocalHome.ROWS).indexOf(key)];
                LinearLayout row = (LinearLayout) g.row(0, 0, m.getString(title), null, false, null);
                row.addView(moveButton(m, true, at > 0, () -> { swap(rows, at, at - 1); saveRows(m, rows); }));
                row.addView(moveButton(m, false, at < rows.length - 1, () -> { swap(rows, at, at + 1); saveRows(m, rows); }));
                Widgets.Toggle t = new Widgets.Toggle(m, shown);
                t.setContentDescription(m.getString(title));
                t.change = on -> {
                    rows[at] = on ? key : "-" + key;
                    MainActivity.prefs(m).edit().putString(LocalHome.PREF_ROWS, String.join(",", rows)).apply();
                    m.reloadContent();
                };
                row.addView(t);
            }
            g.row(Icons.REPEAT, Ui.ACCENT, m.getString(R.string.home_order_reset), null, false, v -> saveRows(m, new String[0]));
            content.addView(g, Widgets.MW);
        }

        private void saveRows(MainActivity m, String[] rows) {
            MainActivity.prefs(m).edit().putString(LocalHome.PREF_ROWS, String.join(",", rows)).apply();
            m.reloadContent();
            rebuild();
        }

        private static void swap(String[] a, int i, int j) { String t = a[i]; a[i] = a[j]; a[j] = t; }

        private void moveHome(String[] order, int i, int d) {
            int j = i + d;
            if (j < 0 || j >= order.length) return;
            String t = order[i]; order[i] = order[j]; order[j] = t;
            MainActivity.prefs(main).edit().putString("home_order", String.join(",", order)).apply();
            main.reloadContent();
            rebuild();
        }

        private static View moveButton(MainActivity m, boolean up, boolean enabled, Runnable r) {
            Icons.IconView b = new Icons.IconView(m, Icons.CHEVRON_UP, 18, enabled ? Ui.ACCENT : Ui.text3());
            if (!up) b.setRotation(180);
            b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
            if (enabled) {
                b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.pressed()), null, Ui.round(0xFFFFFFFF, 100)));
                b.setOnClickListener(v -> r.run());
            }
            return b;
        }
    }

    // ------------------------------------------------------------------ playback (devices)
    static final class PlaybackPage extends Sub {
        PlaybackPage(MainActivity m) { super(m, R.string.set_playback); }

        /** Opens with the box for the Override security key, for pages that need the key first. */
        static void askPasskey(MainActivity m) {
            PlaybackPage page = new PlaybackPage(m);
            m.push(page);
            page.promptOverridePasskey(m, false);
        }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.devices));
            content.addView(g, Widgets.MW);
            View sp = Widgets.spinner(m, 80);
            content.addView(sp);
            loadAccount(sp, g, m);
            addPlayerRows(m);
            addTransitionGroup(m);
            addListensGroup(m);
            addOverrideGroup(m);
            addAodGroup(m);
            addAudioGroups(m);
        }

        private void loadAccount(View sp, Widgets.Group group, MainActivity m) {
            if (!Spotify.loggedIn()) { content.removeView(sp); group.row(0, 0, m.getString(R.string.login_needed), null, false, null); }
            else Player.devices(new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    content.removeView(sp);
                    JSONArray ds = o.optJSONArray("devices");
                    if (ds == null || ds.length() == 0) group.row(0, 0, m.getString(R.string.no_devices), null, false, null);
                    else for (int i = 0; i < ds.length(); i++) {
                        JSONObject d = ds.optJSONObject(i);
                        group.option(d.optString("name") + "  ·  " + d.optString("type"), d.optBoolean("is_active"), v -> { Player.transfer(d.optString("id")); m.pop(); });
                    }
                }
                @Override public void err(int c, String e) { content.removeView(sp); group.row(0, 0, m.getString(R.string.load_failed), null, false, null); }
            });
        }

        private void addPlayerRows(MainActivity m) {
            Widgets.Group a = new Widgets.Group(m, null);
            a.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.open_spotify_app), null, true, v -> Player.openInSpotify("spotify:"));
            content.addView(a, Widgets.MW);
            Widgets.Group fx = new Widgets.Group(m, m.getString(R.string.set_player_screen));
            toggleRow(fx, Icons.YTM, m.getString(R.string.ytm_adblock), YouTubeMusic.PREF_ADBLOCK, true, YouTubeMusic::syncAdBlock);
            toggleRow(fx, Icons.ALBUM, m.getString(R.string.shrink_paused), "shrink_paused", true, null);
            toggleRow(fx, Icons.ALBUM_STACK, m.getString(R.string.fullscreen_cover), "fullscreen_cover", false, () -> {
                if (m.np != null) m.np.applyStyle();
            });
            toggleRow(fx, Icons.CLOCK, m.getString(R.string.show_total), "show_total", false, Player::notifyAll0);
            toggleRow(fx, Icons.PLAY_SMALL, m.getString(R.string.haptics), Ui.PREF_HAPTICS, true, null);
            toggleRow(fx, Icons.DEVICE_PHONE, m.getString(R.string.player_screen_on), "player_screen_on", false, Player::notifyAll0);
            toggleRow(fx, Icons.EARBUDS, m.getString(R.string.resume_headphones), HeadphoneResume.PREF, false, null);
            if (android.os.Build.VERSION.SDK_INT >= 33) fx.row(Icons.PLUS, Ui.ACCENT, m.getString(R.string.tile_add), null, false, v -> QuickTile.offer(m));
            toggleRow(fx, Icons.NOTE, m.getString(R.string.media_notif_source_icon), LocalMusic.PlaybackService.PREF_NOTIF_SOURCE_ICON, false,
                    () -> LocalMusic.PlaybackService.update(m));
            fx.row(Icons.WAVE, Ui.ACCENT, m.getString(R.string.eq_title), m.getString(Eq.on(m) ? R.string.eq_state_on : R.string.eq_state_off), true, v -> m.push(new EqPage(m)));
            content.addView(fx, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.media_notif_source_icon_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.resume_headphones_note)));
        }

        /** B1E2: the listener's own ListenBrainz account. */
        private void addListensGroup(MainActivity m) {
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.listens_title));
            String user = Listens.on(m) ? MainActivity.prefs(m).getString(Listens.USER, "") : m.getString(R.string.listens_off);
            g.row(Icons.RECAP, Ui.ACCENT, "ListenBrainz", Listens.refused(m) ? m.getString(R.string.listens_refused) : user, true, v -> editListens(m));
            content.addView(g, Widgets.MW);
            int waiting = Listens.waiting(m);
            content.addView(Widgets.caption(m, m.getString(R.string.listens_note) + (waiting > 0 ? "\n" + m.getString(R.string.listens_waiting, waiting) : "")));
        }

        private void editListens(MainActivity m) {
            android.widget.EditText field = new android.widget.EditText(m);
            field.setSingleLine(true);
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            field.setHint(R.string.listens_token);
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(m).setTitle("ListenBrainz").setMessage(R.string.listens_help).setView(frame)
                    .setPositiveButton(R.string.listens_connect, (d, w) -> connectListens(m, field.getText().toString().trim()))
                    .setNegativeButton(R.string.cancel, null);
            if (Listens.on(m)) b.setNeutralButton(R.string.listens_disconnect, (d, w) -> { Listens.disconnect(m); rebuild(); });
            b.show();
        }

        private void connectListens(MainActivity m, String token) {
            if (token.isEmpty()) return;
            Spotify.IO.execute(() -> {
                String name = null;
                try { name = Listens.nameOf(token); } catch (Exception offline) { /* told below */ }
                String user = name;
                Spotify.MAIN.post(() -> {
                    if (user == null) { Player.toast(R.string.listens_unreachable); return; }
                    if (user.isEmpty()) { Player.toast(R.string.listens_wrong); return; }
                    Listens.connect(m, token, user);
                    if (isAttachedToWindow()) rebuild();
                });
            });
        }

        /** B1B4: gapless playback and crossfade for music on this device. */
        private void addTransitionGroup(MainActivity m) {
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.set_transitions));
            toggleRow(g, Icons.WAVE, m.getString(R.string.gapless_title), LocalMusic.PREF_GAPLESS, true, LocalMusic.Transitions::arm);
            int secs = LocalMusic.crossfadeSeconds();
            View row = g.row(Icons.SHUFFLE, Ui.ACCENT, m.getString(R.string.crossfade_title), crossfadeLabel(m, secs), false, null);
            Widgets.GlassSlider sl = new Widgets.GlassSlider(m, secs / (float) LocalMusic.CROSSFADE_MAX_S, LocalMusic.CROSSFADE_MAX_S);
            sl.change = v -> {
                int s = Math.round(v * LocalMusic.CROSSFADE_MAX_S);
                if (s == LocalMusic.crossfadeSeconds()) return;
                MainActivity.prefs(m).edit().putInt(LocalMusic.PREF_CROSSFADE, s).apply();
                Object tv = row.getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(crossfadeLabel(m, s));
                LocalMusic.Transitions.arm();
            };
            g.card.addView(sl, Widgets.MW);
            toggleRow(g, Icons.ALBUM, m.getString(R.string.crossfade_album), LocalMusic.PREF_CROSSFADE_ALBUM, true, LocalMusic.Transitions::arm);
            toggleRow(g, Icons.NEXT, m.getString(R.string.skip_silence), SilenceSkip.PREF, false, () -> { LocalMusic.Transitions.arm(); LocalMusic.silenceChanged(); });
            toggleRow(g, Icons.CLOCK, m.getString(R.string.resume_long), LongSongs.PREF, true, LocalMusic.Transitions::arm);
            content.addView(g, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.transitions_note)));
        }

        static String crossfadeLabel(MainActivity m, int secs) {
            return secs <= 0 ? m.getString(R.string.crossfade_off) : m.getString(R.string.crossfade_secs, secs);
        }

        private void addOverrideGroup(MainActivity m) {
            Widgets.Group ovG = new Widgets.Group(m, m.getString(R.string.override_group));
            toggleRow(ovG, Icons.OVERRIDE, m.getString(R.string.override_title), OverrideService.PREF_ENABLED, false, () -> {
                if (OverrideService.enabled(m) && !OverrideService.hasValidPasskey(m)) promptOverridePasskey(m, true);
                m.syncOverride();
                if (OverrideService.hasValidPasskey(m)) m.promptBgOverrideOnce();
            });
            ovG.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.override_passkey_title),
                    m.getString(OverrideService.hasValidPasskey(m) ? R.string.override_passkey_set : R.string.override_passkey_unset),
                    true, v -> promptOverridePasskey(m, false));
            // B1A3: how this device appears on the others — its own name and icon
            ovG.row(AudioInfo.connectDeviceIcon(DeviceNames.localDeviceName(m), "android", OverrideService.detectFormFactor(m)), Ui.ACCENT,
                    m.getString(R.string.override_own_name), DeviceNames.localDeviceName(m), true, v -> promptOwnName(m));
            ovG.row(Icons.SPARKLE, Ui.ACCENT, m.getString(R.string.override_own_icon),
                    ownIconLabel(m, MainActivity.prefs(m).getString(OverrideService.PREF_OWN_ICON, "")), true, v -> promptOwnIcon(m));
            toggleRow(ovG, Icons.CHEVRON_UP, m.getString(R.string.override_bg_open), OverrideService.PREF_BG_OPEN, false, () -> {
                if (OverrideService.bgOpenEnabled(m)) m.requestBgOverridePermissions();
                OverrideKeepAliveService.clearLegacyNotifications(m);
            });
            boolean permOk = android.provider.Settings.canDrawOverlays(m);
            ovG.row(Icons.INFO, Ui.ACCENT, m.getString(R.string.override_bg_perm_status),
                    m.getString(permOk ? R.string.override_bg_perm_ok : R.string.override_bg_perm_needed), true, v -> m.requestBgOverridePermissions());
            String curHosts = OverrideService.getCustomHosts(m);
            ovG.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.override_custom_hosts),
                    curHosts.isEmpty() ? m.getString(R.string.not_set) : curHosts, true, v -> promptOverrideHosts(m));
            if (OverrideService.enabled(m) && OverrideService.needsLocalNetworkPermission(m)) {
                ovG.row(Icons.INFO, Ui.ACCENT, m.getString(R.string.override_lan_perm), m.getString(R.string.override_lan_perm_needed), true,
                        v -> m.maybeAskLocalNetworkForOverride(true));
            }
            ovG.row(Icons.DEVICE_WATCH, Ui.ACCENT, m.getString(R.string.link_title), m.getString(R.string.link_from_phone_sub), true, v -> m.push(new LinkPage(m, null)));
            ovG.row(Icons.INFO, Ui.ACCENT, m.getString(R.string.override_diag), m.getString(R.string.override_diag_sub), true, v -> showOverrideDiag(m));
            content.addView(ovG, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.override_bg_open_sub)));
            content.addView(Widgets.caption(m, m.getString(R.string.override_note)));
        }

        private void addAodGroup(MainActivity m) {
            Widgets.Group aodG = new Widgets.Group(m, m.getString(R.string.aod_title));
            aodG.row(Icons.AOD, Ui.ACCENT, m.getString(R.string.aod_open), null, true, v -> m.openAod());
            toggleRow(aodG, Icons.AOD, m.getString(R.string.aod_auto_screen_off), AodOverlay.PREF_AUTO_SCREEN_OFF, false, m::syncAutoAodReceiver);
            toggleRow(aodG, Icons.APPEARANCE, m.getString(R.string.aod_auto_bright), "aod_auto_bright", false, null);
            toggleRow(aodG, Icons.APPEARANCE, m.getString(R.string.aod_dim), "aod_dim", true, null);
            content.addView(aodG, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.aod_note)));
        }

        private void addAudioGroups(MainActivity m) {
            content.addView(Widgets.caption(m, m.getString(R.string.devices_note)));
            Widgets.Group bp = new Widgets.Group(m, m.getString(R.string.bp_group));
            View bpRow = toggleRow(bp, Icons.DEVICE, m.getString(R.string.bp_title), BitPerfect.PREF, false, () -> {
                if (!BitPerfect.enabled(m)) BitPerfect.clear(m);
                // the open stream keeps its format: reopen the current song where it is
                LocalMusic.reopen();
                // refresh the status line once the switch has finished its own animation
                Spotify.MAIN.postDelayed(() -> { if (isAttachedToWindow()) rebuild(); }, 450);
            });
            bp.row(0, 0, BitPerfect.status(m), null, false, null);
            content.addView(bp, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.bp_note)));
            Widgets.Group npu = new Widgets.Group(m, m.getString(R.string.npu_group));
            npu.row(Icons.HEADPHONES, Ui.ACCENT, m.getString(R.string.bpa_title), NpuAudio.summary(m), true, v -> m.push(new BitPerfectAssistPage(m)));
            content.addView(npu, Widgets.MW);
        }

        private void promptOverridePasskey(MainActivity m, boolean prefill) {
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setTypeface(android.graphics.Typeface.MONOSPACE);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setHint(R.string.override_passkey_hint);
            String cur = OverrideService.passkey(m);
            field.setText(cur.isEmpty() && prefill ? OverrideService.generateRandomPasskey() : cur);
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            col.addView(field);
            LinearLayout row = new LinearLayout(m);
            Button copy = addPasskeyButtons(m, field, row);
            row.addView(copy);
            col.addView(row);
            showPasskeyDialog(m, col, field);
        }

        private Button addPasskeyButtons(MainActivity m, EditText field, LinearLayout row) {
            Button gen = new Button(m);
            gen.setText(R.string.override_passkey_generate);
            gen.setOnClickListener(v -> field.setText(OverrideService.generateRandomPasskey()));
            Button copy = new Button(m);
            copy.setText(R.string.override_passkey_copy);
            copy.setOnClickListener(v -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) m.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("prism-passkey", field.getText().toString().trim()));
            });
            row.addView(gen);
            return copy;
        }

        private void showPasskeyDialog(MainActivity m, LinearLayout col, EditText field) {
            new AlertDialog.Builder(m)
                    .setTitle(R.string.override_passkey_title)
                    .setView(col)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        String v = field.getText().toString().trim();
                        if (v.length() < OverrideService.MIN_PASSKEY_LEN) {
                            android.widget.Toast.makeText(m, R.string.override_passkey_short, android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        OverrideService.setPasskey(m, v);
                        m.syncOverride();
                        OverrideService.probe();
                        rebuild();
                        m.promptBgOverrideOnce();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private static String ownIconLabel(MainActivity m, String key) {
            int[] ids = {R.string.override_icon_auto, R.string.override_icon_phone, R.string.override_icon_foldable,
                    R.string.override_icon_tablet, R.string.override_icon_pc, R.string.override_icon_watch, R.string.override_icon_tv};
            for (int i = 0; i < OverrideService.OWN_ICONS.length; i++) if (OverrideService.OWN_ICONS[i].equals(key)) return m.getString(ids[i]);
            return m.getString(R.string.override_icon_auto);
        }

        private void promptOwnName(MainActivity m) {
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
            field.setText(MainActivity.prefs(m).getString(OverrideService.PREF_OWN_NAME, ""));
            field.setHint(DeviceNames.localDeviceNameAuto(m));
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle(R.string.override_own_name)
                    .setMessage(R.string.override_own_name_hint)
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        MainActivity.prefs(m).edit().putString(OverrideService.PREF_OWN_NAME, field.getText().toString().trim()).apply();
                        OverrideService.syncConfig(m);
                        OverrideService.probe();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private void promptOwnIcon(MainActivity m) {
            String cur = MainActivity.prefs(m).getString(OverrideService.PREF_OWN_ICON, "");
            String[] labels = new String[OverrideService.OWN_ICONS.length];
            int sel = 0;
            for (int i = 0; i < labels.length; i++) {
                labels[i] = ownIconLabel(m, OverrideService.OWN_ICONS[i]);
                if (OverrideService.OWN_ICONS[i].equals(cur)) sel = i;
            }
            new AlertDialog.Builder(m)
                    .setTitle(R.string.override_own_icon)
                    .setSingleChoiceItems(labels, sel, (d, w) -> {
                        MainActivity.prefs(m).edit().putString(OverrideService.PREF_OWN_ICON, OverrideService.OWN_ICONS[w]).apply();
                        OverrideService.syncConfig(m);
                        OverrideService.probe();
                        d.dismiss();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        /** B1A7: the Override diagnostic log, selectable and copyable so it can be sent back. */
        private void showOverrideDiag(MainActivity m) {
            android.widget.TextView tv = new android.widget.TextView(m);
            tv.setTextIsSelectable(true);
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setTextSize(10.5f);
            tv.setPadding(Ui.dp(18), Ui.dp(8), Ui.dp(18), Ui.dp(8));
            tv.setText(OverrideService.diagText());
            android.widget.ScrollView scroll = new android.widget.ScrollView(m);
            scroll.addView(tv);
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(m)
                    .setTitle(R.string.override_diag)
                    .setView(scroll)
                    .setPositiveButton(R.string.override_diag_copy, null)
                    .setNeutralButton(R.string.override_diag_probe, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create();
            d.setOnShowListener(x -> {
                d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) m.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Prism Override", OverrideService.diagText()));
                    android.widget.Toast.makeText(m, R.string.override_diag_copied, android.widget.Toast.LENGTH_SHORT).show();
                });
                d.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(b -> {
                    OverrideService.probe();
                    tv.postDelayed(() -> tv.setText(OverrideService.diagText()), 4000);
                });
            });
            d.show();
        }

                private void promptOverrideHosts(MainActivity m) {
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setText(OverrideService.getCustomHosts(m));
            field.setHint(R.string.override_custom_hosts_hint);
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle(R.string.override_custom_hosts)
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        OverrideService.setCustomHosts(m, field.getText().toString().trim());
                        OverrideService.probe();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ Bit-Perfect Assist (Overhauled Audiophile + NPU Hub)
    static final class BitPerfectAssistPage extends Sub {
        BitPerfectAssistPage(MainActivity m) { super(m, R.string.bpa_title); }

        @Override void build() {
            MainActivity m = main;
            boolean supported = NpuAudio.isSupported();
            boolean active = NpuAudio.enabled(m);
            AudioInfo.OutputSpec spec = AudioInfo.current(m);
            int tier = AudioInfo.hiResTier(m, spec);

            // 1) Crisp Signal-Path Telemetry Card (Source -> Processing -> Output)
            Widgets.Group spg = new Widgets.Group(m, m.getString(R.string.bpa_signal_path));
            spg.card.addView(buildSignalPathCard(m, spec, tier, active), Widgets.MW);
            content.addView(spg, Widgets.MW);

            // 2) Flagship SoC NPU Enhancement Hero + Master LiquidToggle
            addAssistHero(m, supported);

            // 3) Grouped sub-pages below NPU 음질 향상 for crisp readability & scannability
            addAssistPages(m, supported, active);
        }

        private void addAssistHero(MainActivity m, boolean supported) {
            Widgets.Group mg = new Widgets.Group(m, m.getString(R.string.npu_group));
            LinearLayout hero = new LinearLayout(m);
            hero.setOrientation(LinearLayout.HORIZONTAL);
            hero.setGravity(android.view.Gravity.CENTER_VERTICAL);
            hero.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
            NpuAudio.ChipSpec curChip = NpuAudio.currentChipSpec();
            hero.addView(new NpuAudio.ChipArtView(m, curChip, NpuAudio.displaySoc(m)), new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(56)));
            LinearLayout hcol = new LinearLayout(m);
            hcol.setOrientation(LinearLayout.VERTICAL);
            hcol.setPadding(Ui.dp(14), 0, 0, 0);
            hcol.addView(Ui.text(m, NpuAudio.displaySoc(m), 16f, Ui.bold, Ui.text()), Widgets.MW);
            hero.addView(hcol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            mg.card.addView(hero, Widgets.MW);

            if (supported) {
                toggleRow(mg, Icons.HEADPHONES, m.getString(R.string.npu_title), NpuAudio.PREF_ON, false, () -> {
                    NpuAudio.apply(m);
                    Player.notifyAll0();
                    Spotify.MAIN.postDelayed(() -> { if (isAttachedToWindow()) rebuild(); }, 350);
                });
            } else {
                View r = mg.row(Icons.HEADPHONES, Ui.text3(), m.getString(R.string.npu_title), m.getString(R.string.eq_state_off), false, null);
                r.setAlpha(0.55f);
            }
            toggleRow(mg, Icons.APPEARANCE, m.getString(R.string.bpa_hires_glow), NpuAudio.PREF_HIRES_GLOW, true, Player::notifyAll0);
            content.addView(mg, Widgets.MW);
        }

        private void addAssistPages(MainActivity m, boolean supported, boolean active) {
            Widgets.Group subG = new Widgets.Group(m, m.getString(R.string.bpa_categories));
            String dacSub = BitPerfect.enabled(m) ? m.getString(R.string.eq_state_on) : m.getString(R.string.eq_state_off);
            subG.row(Icons.DAC, Ui.ACCENT, m.getString(R.string.bpa_dac_section), dacSub, true, v -> m.push(new BitPerfectDacPage(m)));
            String dspSub = formatDspSummary(m);
            subG.row(Icons.SLIDERS, Ui.ACCENT, m.getString(R.string.bpa_dsp_section), dspSub, true, v -> m.push(new BitPerfectDspPage(m)));
            String tuneSub = supported ? (active ? (NpuAudio.strength(m) + "%") : m.getString(R.string.eq_state_off)) : m.getString(R.string.bpa_sub_unsupported);
            subG.row(Icons.WAVE, Ui.ACCENT, m.getString(R.string.bpa_tuning_page), tuneSub, true, v -> m.push(new BitPerfectTuningPage(m)));
            content.addView(subG, Widgets.MW);
        }

        private static String formatDspSummary(Context c) {
            int activeCount = 0;
            if (BitPerfect.replayGain(c)) activeCount++;
            if (BitPerfect.crossfeed(c)) activeCount++;
            if (BitPerfect.balance(c) != 0) activeCount++;
            if (!"off".equals(BitPerfect.dither(c))) activeCount++;
            return activeCount == 0 ? c.getString(R.string.glass_default) : c.getString(R.string.bpa_active_count, activeCount);
        }

        static String formatBalance(Context c, int b) {
            if (b == 0) return c.getString(R.string.bpa_balance_center);
            return b < 0 ? ("L " + (-b) + "%") : ("R " + b + "%");
        }

        private static View buildSignalPathCard(MainActivity m, AudioInfo.OutputSpec spec, int tier, boolean npuOn) {
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));

            String srcFmt = BitPerfect.sourceRate > 0
                    ? (BitPerfect.sourceBits + "-bit / " + String.format(java.util.Locale.US, "%.1f kHz", BitPerfect.sourceRate / 1000f))
                    : (Player.local() ? m.getString(R.string.source_local) : (Player.ytm() ? "YouTube Music" : "Spotify"));
            String procLabel = BitPerfect.isActive()
                    ? (BitPerfect.activeBitPerfect ? m.getString(R.string.bpa_proc_bp) : m.getString(R.string.bpa_proc_direct))
                    : (npuOn ? ("NPU DSP · " + BitPerfect.filter(m).toUpperCase(java.util.Locale.US)) : m.getString(R.string.bpa_proc_default));
            String outName = spec.deviceName.isEmpty() ? m.getString(R.string.this_device) : spec.deviceName;
            String outFmt = spec.formatLine().isEmpty() ? (spec.bits + "bit / " + spec.khzText()) : spec.formatLine();

            int tierColor = tier == AudioInfo.TIER_MASTER ? 0xFFA855F7
                    : (tier == AudioInfo.TIER_BLUE ? 0xFF38BDF8
                    : (tier == AudioInfo.TIER_GOLD ? 0xFFD4A017 : Ui.ACCENT));

            col.addView(pathStep(m, Icons.NOTE, Ui.text2(), m.getString(R.string.bpa_step_source), srcFmt), Widgets.MW);
            col.addView(pathConnector(m), Widgets.MW);
            col.addView(pathStep(m, Icons.WAVE, tierColor, m.getString(R.string.bpa_step_engine), procLabel), Widgets.MW);
            col.addView(pathConnector(m), Widgets.MW);
            col.addView(pathStep(m, AudioInfo.deviceIcon(spec), Ui.ACCENT, m.getString(R.string.bpa_step_output), outName + " · " + outFmt), Widgets.MW);
            return col;
        }

        private static View pathStep(Context c, int icon, int color, String tag, String value) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            FrameLayout dot = new FrameLayout(c);
            dot.setBackground(Ui.round(Ui.alpha(color, 0.16f), 100));
            dot.addView(new Icons.IconView(c, icon, 15, color), new FrameLayout.LayoutParams(Ui.dp(17), Ui.dp(17), android.view.Gravity.CENTER));
            row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(30), Ui.dp(30)));
            LinearLayout txt = new LinearLayout(c);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.setPadding(Ui.dp(11), 0, 0, 0);
            txt.addView(Ui.text(c, tag, 11f, Ui.semibold, Ui.text2()), Widgets.MW);
            txt.addView(Ui.text(c, value, 14f, Ui.semibold, Ui.text()), Widgets.MW);
            row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return row;
        }

        private static View pathConnector(Context c) {
            View v = new View(c);
            v.setBackgroundColor(Ui.separator());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(2), Ui.dp(10));
            lp.leftMargin = Ui.dp(14);
            lp.topMargin = Ui.dp(2);
            lp.bottomMargin = Ui.dp(2);
            v.setLayoutParams(lp);
            return v;
        }

        static View pillSectionLabel(Context c, String label) {
            TextView tv = Ui.text(c, label, 12.5f, Ui.semibold, Ui.text2());
            tv.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(4));
            return tv;
        }

        static View pillSelectorRow(Context c, String[] values, int[] labelRes, String current, boolean enabled, java.util.function.Consumer<String> onPick) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(14), Ui.dp(4), Ui.dp(14), Ui.dp(10));
            for (int i = 0; i < values.length; i++) {
                final String val = values[i];
                boolean selected = val.equals(current);
                TextView pill = Ui.text(c, c.getString(labelRes[i]), 13f, selected ? Ui.bold : Ui.medium, selected ? 0xFFFFFFFF : Ui.text());
                pill.setGravity(android.view.Gravity.CENTER);
                pill.setPadding(Ui.dp(13), Ui.dp(8), Ui.dp(13), Ui.dp(8));
                pill.setBackground(Expressive.chip(selected));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) plp.leftMargin = Ui.dp(8);
                if (enabled) {
                    pill.setOnClickListener(v -> onPick.accept(val));
                    Ui.press(pill, 0.94f);
                } else {
                    pill.setAlpha(0.5f);
                }
                row.addView(pill, plp);
            }
            hs.addView(row);
            return hs;
        }

        static View sampleRateRow(MainActivity m, Runnable onChange) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(m);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(14), Ui.dp(4), Ui.dp(14), Ui.dp(10));
            int cur = BitPerfect.targetSampleRate(m);
            for (int i = 0; i < BitPerfect.SAMPLE_RATES.length; i++) {
                final int rate = BitPerfect.SAMPLE_RATES[i];
                boolean selected = rate == cur;
                TextView pill = Ui.text(m, BitPerfect.formatRateLabel(m, rate), 13f, selected ? Ui.bold : Ui.medium, selected ? 0xFFFFFFFF : Ui.text());
                pill.setGravity(android.view.Gravity.CENTER);
                pill.setPadding(Ui.dp(13), Ui.dp(8), Ui.dp(13), Ui.dp(8));
                pill.setBackground(Expressive.chip(selected));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) plp.leftMargin = Ui.dp(8);
                pill.setOnClickListener(v -> {
                    MainActivity.prefs(m).edit().putInt(BitPerfect.PREF_SAMPLE_RATE, rate).apply();
                    LocalMusic.reopen();
                    if (onChange != null) onChange.run();
                });
                Ui.press(pill, 0.94f);
                row.addView(pill, plp);
            }
            hs.addView(row);
            return hs;
        }

        static void addTuningSlider(Widgets.Group group, MainActivity m, int titleRes, String key, int curPct, boolean interactive, NpuAudio.CurveView curve) {
            View row = group.row(0, 0, m.getString(titleRes), curPct + "%", false, null);
            Widgets.GlassSlider sl = new Widgets.GlassSlider(m, curPct / 100f, 20);
            if (!interactive) {
                row.setAlpha(0.5f);
                sl.setAlpha(0.45f);
                sl.setEnabled(false);
            } else {
                sl.change = v -> {
                    int pct = Math.round(v * 100f);
                    NpuAudio.setParam(m, key, pct);
                    Object tv = row.getTag();
                    if (tv instanceof TextView) ((TextView) tv).setText(pct + "%");
                    if (curve != null) curve.invalidate();
                };
            }
            group.card.addView(sl, Widgets.MW);
        }
    }

    // ---- Sub-page 1: USB DAC & Hardware Output ----
    static final class BitPerfectDacPage extends Sub {
        BitPerfectDacPage(MainActivity m) { super(m, R.string.bpa_dac_section); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group dacG = new Widgets.Group(m, m.getString(R.string.bpa_dac_section));
            dacG.row(Icons.DAC, Ui.ACCENT, m.getString(R.string.bpa_dac_specs), BitPerfect.dacProfileSummary(m), false, null);
            toggleRow(dacG, Icons.DEVICE, m.getString(R.string.bp_title), BitPerfect.PREF, false, () -> {
                if (!BitPerfect.enabled(m)) BitPerfect.clear(m);
                LocalMusic.reopen();
                Spotify.MAIN.postDelayed(() -> { if (isAttachedToWindow()) rebuild(); }, 400);
            });
            content.addView(dacG, Widgets.MW);

            Widgets.Group cfgG = new Widgets.Group(m, m.getString(R.string.bpa_output_mode));
            cfgG.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_output_mode)), Widgets.MW);
            cfgG.card.addView(BitPerfectAssistPage.pillSelectorRow(m, BitPerfect.OUTPUT_MODES, BitPerfect.OUTPUT_MODE_LABELS, BitPerfect.outputMode(m), true, val -> {
                MainActivity.prefs(m).edit().putString(BitPerfect.PREF_OUTPUT_MODE, val).apply();
                LocalMusic.reopen();
                rebuild();
            }), Widgets.MW);
            cfgG.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_sample_rate)), Widgets.MW);
            cfgG.card.addView(BitPerfectAssistPage.sampleRateRow(m, this::rebuild), Widgets.MW);
            cfgG.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_buffer)), Widgets.MW);
            String[] bufKeys = {"20", "45", "90"};
            cfgG.card.addView(BitPerfectAssistPage.pillSelectorRow(m, bufKeys, BitPerfect.BUFFER_LABELS, String.valueOf(BitPerfect.bufferMs(m)), true, val -> {
                MainActivity.prefs(m).edit().putInt(BitPerfect.PREF_BUFFER_MS, Integer.parseInt(val)).apply();
                rebuild();
            }), Widgets.MW);
            content.addView(cfgG, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.bp_note)));
        }
    }

    // ---- Sub-page 2: Sound Fine-Tuning (DSP & Filters) ----
    static final class BitPerfectDspPage extends Sub {
        BitPerfectDspPage(MainActivity m) { super(m, R.string.bpa_dsp_section); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group filtG = new Widgets.Group(m, m.getString(R.string.bpa_filter));
            filtG.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_dither)), Widgets.MW);
            filtG.card.addView(BitPerfectAssistPage.pillSelectorRow(m, BitPerfect.DITHERS, BitPerfect.DITHER_LABELS, BitPerfect.dither(m), true, val -> {
                MainActivity.prefs(m).edit().putString(BitPerfect.PREF_DITHER, val).apply();
                NpuAudio.apply(m, true);
                rebuild();
            }), Widgets.MW);
            filtG.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_filter)), Widgets.MW);
            filtG.card.addView(BitPerfectAssistPage.pillSelectorRow(m, BitPerfect.FILTERS, BitPerfect.FILTER_LABELS, BitPerfect.filter(m), true, val -> {
                MainActivity.prefs(m).edit().putString(BitPerfect.PREF_FILTER, val).apply();
                NpuAudio.apply(m, true);
                rebuild();
            }), Widgets.MW);
            content.addView(filtG, Widgets.MW);

            Widgets.Group dspG = new Widgets.Group(m, m.getString(R.string.bpa_dsp_section));
            toggleRow(dspG, Icons.WAVE, m.getString(R.string.bpa_replaygain), BitPerfect.PREF_REPLAYGAIN, false, LocalMusic::levelingChanged);
            String rgSub = ReplayGain.isAnalyzing()
                    ? m.getString(R.string.rg_analyzing_running)
                    : m.getString(R.string.rg_measured_count, ReplayGain.measuredCount(m));
            dspG.row(Icons.RECAP, Ui.ACCENT, m.getString(R.string.rg_analyze_title), rgSub, false, v -> {
                if (ReplayGain.isAnalyzing()) {
                    ReplayGain.cancelAnalysis();
                    Player.toast(R.string.rg_analyze_stopped);
                    rebuild();
                    return;
                }
                if (!LocalMusic.hasPermission(m)) { LocalMusic.requestPermission(m); return; }
                Player.toast(R.string.rg_analyze_started);
                ReplayGain.analyzeMissing(m, new ArrayList<>(LocalMusic.songs), (done, total) -> {
                    Object tv = v.getTag();
                    if (tv instanceof TextView) ((TextView) tv).setText(m.getString(R.string.rg_analyze_progress, done, total));
                }, () -> {
                    Player.toast(R.string.rg_analyze_done);
                    if (isAttachedToWindow()) rebuild();
                });
            });
            toggleRow(dspG, Icons.HEADPHONES, m.getString(R.string.bpa_crossfeed), BitPerfect.PREF_CROSSFEED, false, () -> NpuAudio.apply(m, true));
            // a phone app cannot mix two channels of its own player; Android does it for every app
            dspG.row(Icons.VOLUME, Ui.ACCENT, m.getString(R.string.bpa_mono), m.getString(R.string.bpa_mono_sub), true, v -> {
                try { m.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (android.content.ActivityNotFoundException e) { Player.toast(R.string.action_failed); }
            });
            int curBal = BitPerfect.balance(m);
            View balRow = dspG.row(Icons.SLIDERS, Ui.ACCENT, m.getString(R.string.bpa_balance), BitPerfectAssistPage.formatBalance(m, curBal), false, null);
            Widgets.GlassSlider balSl = new Widgets.GlassSlider(m, (curBal + 100) / 200f, 20);
            balSl.change = v -> {
                int b = Math.round(v * 200f) - 100;
                if (Math.abs(b) < 6) b = 0;
                MainActivity.prefs(m).edit().putInt(BitPerfect.PREF_BALANCE, b).apply();
                Object tv = balRow.getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(BitPerfectAssistPage.formatBalance(m, b));
                LocalMusic.applyChannelBalance();
                YouTubeMusic.applyChannelBalance();
            };
            dspG.card.addView(balSl, Widgets.MW);
            content.addView(dspG, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.replaygain_note)));
        }
    }

    // ---- Sub-page 3: NPU Profile, Curve, A/B Compare & 6-Band Tuning ----
    static final class BitPerfectTuningPage extends Sub {
        BitPerfectTuningPage(MainActivity m) { super(m, R.string.bpa_tuning_page); }

        @Override void build() {
            MainActivity m = main;
            boolean supported = NpuAudio.isSupported();
            boolean active = NpuAudio.enabled(m);

            NpuAudio.CurveView curveView = new NpuAudio.CurveView(m);
            Widgets.Group cg = new Widgets.Group(m, m.getString(R.string.bpa_curve));
            cg.card.addView(curveView, Widgets.MW);
            addBypassButton(supported, active, m, curveView, cg);
            content.addView(cg, Widgets.MW);
            addProfileGroup(m, supported, active);
            addTuningGroup(m, supported, active, curveView);
        }

        private void addBypassButton(boolean supported, boolean active, MainActivity m, NpuAudio.CurveView curveView, Widgets.Group cg) {
            if (supported && active) {
                TextView abBtn = Ui.text(m, m.getString(R.string.bpa_ab_hold), 13.5f, Ui.semibold, Ui.ACCENT);
                abBtn.setClickable(true);
                abBtn.setGravity(android.view.Gravity.CENTER);
                abBtn.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
                abBtn.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 0.14f), 14));
                LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                abLp.setMargins(Ui.dp(14), Ui.dp(4), Ui.dp(14), Ui.dp(14));
                abBtn.setOnTouchListener((v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == android.view.MotionEvent.ACTION_DOWN) {
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        NpuAudio.setBypassHold(m, true);
                        abBtn.setText(R.string.bpa_ab_bypassing);
                        abBtn.setBackground(Ui.round(Ui.alpha(0xFFFF9F0A, 0.28f), 14));
                        abBtn.setTextColor(0xFFFF9F0A);
                        curveView.invalidate();
                        return true;
                    } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                        NpuAudio.setBypassHold(m, false);
                        abBtn.setText(R.string.bpa_ab_hold);
                        abBtn.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 0.14f), 14));
                        abBtn.setTextColor(Ui.ACCENT);
                        curveView.invalidate();
                        return true;
                    }
                    return true;
                });
                cg.card.addView(abBtn, abLp);
            }
        }

        private void addProfileGroup(MainActivity m, boolean supported, boolean active) {

            Widgets.Group pg = new Widgets.Group(m, m.getString(R.string.bpa_profile));
            pg.card.addView(BitPerfectAssistPage.pillSelectorRow(m, NpuAudio.PROFILES, NpuAudio.PROFILE_NAMES, NpuAudio.profile(m), supported, val -> {
                for (int i = 0; i < NpuAudio.PROFILES.length; i++) {
                    if (NpuAudio.PROFILES[i].equals(val)) {
                        NpuAudio.setProfile(m, i);
                        if (!NpuAudio.enabled(m)) NpuAudio.setEnabled(m, true);
                        rebuild();
                        return;
                    }
                }
            }), Widgets.MW);
            pg.card.addView(BitPerfectAssistPage.pillSectionLabel(m, m.getString(R.string.bpa_harmonics)), Widgets.MW);
            pg.card.addView(BitPerfectAssistPage.pillSelectorRow(m, NpuAudio.HARMONICS, NpuAudio.HARMONIC_NAMES, NpuAudio.harmonics(m), supported && active, val -> {
                NpuAudio.setHarmonics(m, val);
                rebuild();
            }), Widgets.MW);
            content.addView(pg, Widgets.MW);
        }

        private void addTuningGroup(MainActivity m, boolean supported, boolean active, NpuAudio.CurveView curveView) {

            Widgets.Group tg = new Widgets.Group(m, m.getString(R.string.bpa_tuning));
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_strength, NpuAudio.PREF_STRENGTH, NpuAudio.strength(m), supported && active, curveView);
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_air, NpuAudio.PREF_AIR, NpuAudio.air(m), supported && active, curveView);
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_dyn, NpuAudio.PREF_DYN, NpuAudio.dyn(m), supported && active, curveView);
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_vocal, NpuAudio.PREF_VOCAL, NpuAudio.vocal(m), supported && active, curveView);
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_bass, NpuAudio.PREF_BASS, NpuAudio.bass(m), supported && active, curveView);
            BitPerfectAssistPage.addTuningSlider(tg, m, R.string.bpa_space, NpuAudio.PREF_SPACE, NpuAudio.space(m), supported && active, curveView);
            if (supported) {
                toggleRow(tg, Icons.HEADPHONES, m.getString(R.string.bpa_bt_deess), NpuAudio.PREF_BT_DEESS, true, () -> {
                    NpuAudio.apply(m, true);
                    curveView.invalidate();
                });
                toggleRow(tg, Icons.WAVE, m.getString(R.string.bpa_limiter), NpuAudio.PREF_LIMITER, true, () -> NpuAudio.apply(m, true));
                toggleRow(tg, Icons.DEVICE, m.getString(R.string.bpa_per_device), NpuAudio.PREF_PER_DEVICE, true, null);
            }
            content.addView(tg, Widgets.MW);
            if (supported) content.addView(Widgets.caption(m, m.getString(R.string.bpa_bt_deess_sub)));
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            NpuAudio.setBypassHold(main, false);
        }
    }

    // ------------------------------------------------------------------ Supported Chipsets (15 Flagship SoCs)
    static final class SupportedChipsetsPage extends Sub {
        SupportedChipsetsPage(MainActivity m) { super(m, R.string.bpa_supported_socs); }

        @Override void build() {
            MainActivity m = main;
            NpuAudio.ChipSpec current = NpuAudio.currentChipSpec();
            addVendorGroup(m, "Qualcomm Snapdragon", NpuAudio.VENDOR_QUALCOMM, current);
            addVendorGroup(m, "MediaTek Dimensity", NpuAudio.VENDOR_MEDIATEK, current);
            addVendorGroup(m, "Samsung Exynos", NpuAudio.VENDOR_SAMSUNG, current);
            addVendorGroup(m, "Google Tensor", NpuAudio.VENDOR_GOOGLE, current);
        }

        /** 9.5.31: one row per silicon family (model number), e.g. "MT6991 계열 — 디멘시티 9400 / 9400+ / 9500s". */
        private void addVendorGroup(MainActivity m, String title, int vendor, NpuAudio.ChipSpec current) {
            Widgets.Group g = new Widgets.Group(m, title);
            boolean first = true;
            for (java.util.List<NpuAudio.ChipSpec> fam : NpuAudio.chipFamilies(vendor)) {
                first = addChipFamily(fam, current, first, m, g);
            }
            content.addView(g, Widgets.MW);
        }

        private boolean addChipFamily(List<NpuAudio.ChipSpec> fam, NpuAudio.ChipSpec current, boolean first, MainActivity m, Widgets.Group group) {
            NpuAudio.ChipSpec cs = fam.get(0);
            boolean here = false;
            for (NpuAudio.ChipSpec x : fam) if (current != null && current.id.equals(x.id)) { cs = x; here = true; }
            if (!here) for (NpuAudio.ChipSpec x : fam) if (x.drawableRes != 0) { cs = x; break; }
            if (!first && !Ui.eStyle) {
                View div = new View(m);
                div.setBackgroundColor(Ui.separator());
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.6f)));
                dlp.leftMargin = Ui.dp(76);
                group.card.addView(div, dlp);
            }
            first = false;
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(16), Ui.dp(10));
            boolean showArt = cs.drawableRes != 0 || !"S5E9975".equals(cs.id);
            if (showArt) {
                row.addView(new NpuAudio.ChipArtView(m, cs, cs.id), new LinearLayout.LayoutParams(Ui.dp(50), Ui.dp(50)));
            }
            addChipNames(m, showArt, cs, fam, row);
            if (current != null && current.id.equals(cs.id)) {
                TextView tag = Ui.text(m, m.getString(R.string.bpa_current_device), 11.5f, Ui.semibold, Ui.ACCENT);
                tag.setPadding(Ui.dp(9), Ui.dp(4), Ui.dp(9), Ui.dp(4));
                tag.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 0.14f), 100));
                row.addView(tag, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            group.card.addView(row, Widgets.MW);
            return first;
        }

        private void addChipNames(MainActivity m, boolean showArt, NpuAudio.ChipSpec cs, List<NpuAudio.ChipSpec> fam, LinearLayout row) {
            LinearLayout col = new LinearLayout(m);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(showArt ? Ui.dp(12) : Ui.dp(2), 0, Ui.dp(8), 0);
            String famName = cs.family().isEmpty() ? m.getString(R.string.bpa_family_unknown) : m.getString(R.string.bpa_family, cs.family());
            col.addView(Ui.text(m, famName, 15f, Ui.semibold, Ui.text()), Widgets.MW);
            // "디멘시티 9400 / 9400+ / 9500s": the vendor name once, then the variants
            StringBuilder names = new StringBuilder();
            String firstName = fam.get(0).displayName(m);
            int cut = firstName.lastIndexOf(' ');
            String prefix = cut > 0 ? firstName.substring(0, cut + 1) : "";
            for (NpuAudio.ChipSpec x : fam) {
                String n = x.displayName(m);
                if (names.length() > 0) { names.append(" / "); if (!prefix.isEmpty() && n.startsWith(prefix)) n = n.substring(prefix.length()); }
                names.append(n);
            }
            TextView variants = Ui.text(m, names.toString(), 13.5f, Ui.medium, Ui.text());
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.topMargin = Ui.dp(1);
            col.addView(variants, vlp);
            TextView sub = Ui.text(m, cs.npu, 12f, Ui.regular, Ui.text2());
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(2);
            col.addView(sub, slp);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ------------------------------------------------------------------ equalizer
    static final class EqPage extends Sub {
        EqPage(MainActivity m) { super(m, R.string.eq_title); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group group = new Widgets.Group(m, null);
            toggleRow(group, Icons.WAVE, m.getString(R.string.eq_use), Eq.PREF_ON, false, () -> { Eq.apply(m); rebuildSoon(); });
            content.addView(group, Widgets.MW);
            // the ten bands in a card
            Widgets.Group bg = new Widgets.Group(m, m.getString(R.string.eq_bands));
            Eq.Bands bands = new Eq.Bands(m);
            bands.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            bands.changed = this::rebuildSoon;
            bg.card.addView(bands, Widgets.MW);
            content.addView(bg, Widgets.MW);
            Widgets.Group pg = new Widgets.Group(m, m.getString(R.string.eq_presets));
            int cur = MainActivity.prefs(m).getInt(Eq.PREF_PRESET, 0);
            for (int i = 0; i < Eq.PRESET_NAMES.length; i++) {
                final int idx = i;
                pg.option(m.getString(Eq.PRESET_NAMES[i]), i == cur, v -> {
                    Eq.setPreset(m, idx);
                    if (!Eq.on(m)) Eq.setOn(m, true);
                    rebuild();
                });
            }
            if (cur < 0) pg.option(m.getString(R.string.eq_custom), true, null);
            content.addView(pg, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.eq_note)));
        }

        /** Refresh the preset ticks once a slider or switch has settled (not mid-gesture). */
        private void rebuildSoon() { Spotify.MAIN.postDelayed(() -> { if (isAttachedToWindow()) rebuild(); }, 350); }
    }

    // ------------------------------------------------------------------ lyrics
    static final class LyricsPage extends Sub {
        LyricsPage(MainActivity m) { super(m, R.string.set_lyrics); }

        @Override void build() {
            MainActivity m = main;
            addLyricsOptions(m);

            // 9.5.31: "Namuwiki first" became a general "ask this provider first"
            addPriorityGroup(m);
            addProviderGroup(m);

            // machine translation (off by default)
            addTranslationGroup(m);
            addCacheGroup(m);
        }

        private void addLyricsOptions(MainActivity m) {
            Widgets.Group g = new Widgets.Group(m, null);
            toggleRow(g, Icons.LYRICS, m.getString(R.string.lyrics_online), "lyrics", true, Lyrics::settingsChanged);
            toggleRow(g, Icons.GLOBE, m.getString(R.string.lyrics_ko_trans), Lyrics.PREF_KO_TRANS, true, () -> Lyrics.clearCache(m));
            toggleRow(g, Icons.DOWNLOAD, m.getString(R.string.lyrics_keep), Lyrics.PREF_KEEP, true, null);
            g.row(Icons.LYRICS, Ui.ACCENT, m.getString(R.string.lyrics_size), sizeName(MainActivity.prefs(m).getInt(NowPlaying.PREF_LYRICS_SIZE, 100)), true, v -> pickSize());
            content.addView(g, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.lyrics_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.lyrics_keep_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.lyrics_ko_trans_note)));
        }

        private void addPriorityGroup(MainActivity m) {
            Widgets.Group prg = new Widgets.Group(m, m.getString(R.string.lyrics_priority));
            String prio = Lyrics.priority(m);
            prg.row(Icons.STAR, Ui.ACCENT, m.getString(R.string.lyrics_priority),
                    Lyrics.PRIORITY_AUTO.equals(prio) ? m.getString(R.string.lyrics_priority_auto) : Lyrics.providerName(prio), true, v -> pickPriority());
            content.addView(prg, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.lyrics_priority_note)));
        }

        private void addProviderGroup(MainActivity m) {

            Widgets.Group pg = new Widgets.Group(m, m.getString(R.string.lyrics_providers));
            for (int i = 0; i < Lyrics.PROVIDER_IDS.length; i++) {
                String id = Lyrics.PROVIDER_IDS[i];
                String label = Lyrics.shownSource(m, Lyrics.PROVIDER_NAMES[i]);
                boolean def = Lyrics.isProviderEnabled(m, id);   // Namuwiki: off unless it was on in 9.5.30
                toggleRow(pg, Lyrics.SRC_NAMU.equals(id) ? Icons.LINK : Icons.NOTE, label, Lyrics.providerPrefKey(id), def, () -> { Lyrics.clearCache(m); rebuild(); });
            }
            pg.row(Icons.LINK, Ui.ACCENT, m.getString(R.string.mxm_key),
                    Lyrics.musixmatchKeySet(m) ? m.getString(R.string.key_set) : m.getString(R.string.not_set), true,
                    v -> editSecret(m.getString(R.string.mxm_key), m.getString(R.string.mxm_key_help), Lyrics.PREF_MXM_KEY));
            content.addView(pg, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.mxm_key_note)));
            content.addView(Widgets.caption(m, m.getString(R.string.lyrics_namuwiki_note)));
        }

        private void addTranslationGroup(MainActivity m) {
            Widgets.Group mg = new Widgets.Group(m, m.getString(R.string.mt_group));
            String eng = LyricsTranslate.engine(m);
            mg.row(Icons.GLOBE, Ui.ACCENT, m.getString(R.string.mt_engine), LyricsTranslate.engineName(m, eng), true, v -> pickEngine());
            if (LyricsTranslate.DEEPL.equals(eng))
                mg.row(Icons.LINK, Ui.ACCENT, "DeepL " + m.getString(R.string.mt_key), keyState(LyricsTranslate.KEY_DEEPL), true,
                        v -> editSecret("DeepL " + m.getString(R.string.mt_key), m.getString(R.string.mt_key_help_deepl), LyricsTranslate.KEY_DEEPL));
            if (LyricsTranslate.GOOGLE.equals(eng))
                mg.row(Icons.LINK, Ui.ACCENT, "Google " + m.getString(R.string.mt_key), keyState(LyricsTranslate.KEY_GOOGLE), true,
                        v -> editSecret("Google " + m.getString(R.string.mt_key), m.getString(R.string.mt_key_help_google), LyricsTranslate.KEY_GOOGLE));
            if (LyricsTranslate.PAPAGO.equals(eng)) {
                mg.row(Icons.LINK, Ui.ACCENT, "Papago Client ID", keyState(LyricsTranslate.KEY_PAPAGO_ID), true,
                        v -> editSecret("Papago Client ID", m.getString(R.string.mt_key_help_papago), LyricsTranslate.KEY_PAPAGO_ID));
                mg.row(Icons.LINK, Ui.ACCENT, "Papago Client Secret", keyState(LyricsTranslate.KEY_PAPAGO_SECRET), true,
                        v -> editSecret("Papago Client Secret", m.getString(R.string.mt_key_help_papago), LyricsTranslate.KEY_PAPAGO_SECRET));
            }
            content.addView(mg, Widgets.MW);
            if (LyricsTranslate.DEVICE.equals(eng) && !LyricsTranslate.deviceAvailable(m))
                content.addView(Widgets.caption(m, m.getString(R.string.mt_device_unavailable)));
            content.addView(Widgets.caption(m, m.getString(R.string.mt_note)));
        }

        private void addCacheGroup(MainActivity m) {

            Widgets.Group cg = new Widgets.Group(m, null);
            cg.row(Icons.CLOSE, Ui.ACCENT, m.getString(R.string.lyrics_clear_cache), null, false, v -> {
                Lyrics.clearCache(m);
                Toast.makeText(m, R.string.cleared, Toast.LENGTH_SHORT).show();
            });
            content.addView(cg, Widgets.MW);
        }

        private String keyState(String key) {
            return SecureVault.has(MainActivity.prefs(main), key) ? main.getString(R.string.key_set) : main.getString(R.string.not_set);
        }

        private String sizeName(int percent) {
            int[] names = {R.string.lyrics_size_s, R.string.lyrics_size_m, R.string.lyrics_size_l, R.string.lyrics_size_xl};
            for (int i = 0; i < names.length; i++) if (NowPlaying.LYRICS_SIZES[i] == percent) return main.getString(names[i]);
            return percent + "%";
        }

        private void pickSize() {
            MainActivity m = main;
            String[] names = new String[NowPlaying.LYRICS_SIZES.length];
            int cur = -1, now = MainActivity.prefs(m).getInt(NowPlaying.PREF_LYRICS_SIZE, 100);
            for (int i = 0; i < names.length; i++) {
                names[i] = sizeName(NowPlaying.LYRICS_SIZES[i]);
                if (NowPlaying.LYRICS_SIZES[i] == now) cur = i;
            }
            new AlertDialog.Builder(m)
                    .setTitle(R.string.lyrics_size)
                    .setSingleChoiceItems(names, cur, (d, w) -> {
                        MainActivity.prefs(m).edit().putInt(NowPlaying.PREF_LYRICS_SIZE, NowPlaying.LYRICS_SIZES[w]).apply();
                        d.dismiss();
                        if (m.np != null) m.np.lyricsSizeChanged();
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private void pickPriority() {
            MainActivity m = main;
            List<String> ids = new ArrayList<>(), names = new ArrayList<>();
            ids.add(Lyrics.PRIORITY_AUTO); names.add(m.getString(R.string.lyrics_priority_auto));
            for (int i = 0; i < Lyrics.PROVIDER_IDS.length; i++) {
                if (!Lyrics.isProviderEnabled(m, Lyrics.PROVIDER_IDS[i])) continue;   // only providers that are switched on
                ids.add(Lyrics.PROVIDER_IDS[i]); names.add(Lyrics.shownSource(m, Lyrics.PROVIDER_NAMES[i]));
            }
            int cur = Math.max(0, ids.indexOf(Lyrics.priority(m)));
            new AlertDialog.Builder(m)
                    .setTitle(R.string.lyrics_priority)
                    .setSingleChoiceItems(names.toArray(new String[0]), cur, (d, w) -> {
                        MainActivity.prefs(m).edit().putString(Lyrics.PREF_PRIORITY, ids.get(w)).apply();
                        d.dismiss();
                        Lyrics.clearCache(m);
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private void pickEngine() {
            MainActivity m = main;
            String[] names = new String[LyricsTranslate.ENGINES.length];
            for (int i = 0; i < names.length; i++) names[i] = LyricsTranslate.engineName(m, LyricsTranslate.ENGINES[i]);
            int cur = Math.max(0, java.util.Arrays.asList(LyricsTranslate.ENGINES).indexOf(LyricsTranslate.engine(m)));
            new AlertDialog.Builder(m)
                    .setTitle(R.string.mt_engine)
                    .setSingleChoiceItems(names, cur, (d, w) -> {
                        MainActivity.prefs(m).edit().putString(LyricsTranslate.PREF_ENGINE, LyricsTranslate.ENGINES[w]).apply();
                        d.dismiss();
                        Lyrics.clearCache(m);
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        /** API keys are stored encrypted (SecureVault) and never shown back in full. */
        private void editSecret(String title, String help, String key) {
            MainActivity m = main;
            EditText field = new EditText(m);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            field.setHint(SecureVault.has(MainActivity.prefs(m), key) ? m.getString(R.string.key_set) : "");
            FrameLayout frame = new FrameLayout(m);
            frame.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            frame.addView(field);
            new AlertDialog.Builder(m)
                    .setTitle(title)
                    .setMessage(help)
                    .setView(frame)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        String v = field.getText().toString().trim();
                        if (v.isEmpty()) return;
                        SecureVault.put(MainActivity.prefs(m), key, v);
                        Lyrics.clearCache(m);
                        rebuild();
                    })
                    .setNeutralButton(R.string.key_remove, (d, w) -> {
                        SecureVault.remove(MainActivity.prefs(m), key);
                        Lyrics.clearCache(m);
                        rebuild();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ storage
    static final class StoragePage extends Sub {
        StoragePage(MainActivity m) { super(m, R.string.set_storage); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group group = new Widgets.Group(m, m.getString(R.string.image_cache));
            View r = group.row(Icons.STORAGE, Ui.ACCENT, m.getString(R.string.cache_size), size(Img.dir), false, null);
            group.row(Icons.CLOSE, Ui.ACCENT, m.getString(R.string.clear_cache), null, false, v -> {
                File[] fs = Img.dir.listFiles();
                if (fs != null) for (File f : fs) f.delete();
                Object tv = r.getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(size(Img.dir));
                Toast.makeText(m, R.string.cleared, Toast.LENGTH_SHORT).show();
            });
            content.addView(group, Widgets.MW);
            Widgets.Group b = new Widgets.Group(m, m.getString(R.string.backup_title));
            b.row(Icons.DOWNLOAD, Ui.ACCENT, m.getString(R.string.backup_save), null, true, v -> m.saveBackup());
            b.row(Icons.STORAGE, Ui.ACCENT, m.getString(R.string.backup_restore), null, true, v -> m.restoreBackup());
            content.addView(b, Widgets.MW);
            content.addView(Widgets.caption(m, m.getString(R.string.backup_note)));
        }

        static String size(File dir) {
            long n = 0;
            File[] fs = dir == null ? null : dir.listFiles();
            if (fs != null) for (File f : fs) n += f.length();
            return n < 1024 * 1024 ? (n / 1024) + " KB" : String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
        }
    }

    // ------------------------------------------------------------------ about
    // ------------------------------------------------------------------ Labs (Item 13)
    static final class LabsPage extends Sub {
        LabsPage(MainActivity m) { super(m, R.string.set_labs); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group g = new Widgets.Group(m, m.getString(R.string.set_labs));
            toggleRow(g, Icons.OVERRIDE, m.getString(R.string.labs_remote_nowbar_title), RemoteNowBar.PREF_ENABLED, false, () -> {
                boolean on = RemoteNowBar.enabled(m);
                RemoteNowBar.setEnabled(m, on);
                if (on && !OverrideService.enabled(m)) {
                    Toast.makeText(m, R.string.override_passkey_unset, Toast.LENGTH_SHORT).show();
                }
                rebuild();
            });
            boolean ok = RemoteNowBar.canPostPromoted(m);
            g.row(Icons.INFO, ok ? 0xFF28B457 : Ui.ACCENT,
                    m.getString(R.string.labs_promoted_perm_title),
                    m.getString(ok ? R.string.labs_promoted_perm_ok : R.string.labs_promoted_perm_need),
                    true, v -> RemoteNowBar.openPromotedSettings(m));
            content.addView(g, Widgets.MW);
            TextView note = Widgets.caption(m, m.getString(R.string.labs_remote_nowbar_note));
            note.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(16));
            content.addView(note, Widgets.MW);
        }
    }

    static final class AboutPage extends Sub {
        AboutPage(MainActivity m) { super(m, R.string.set_about); }

        @Override void build() {
            MainActivity m = main;
            Widgets.Group group = new Widgets.Group(m, null);
            group.row(Icons.INFO, Ui.ACCENT, m.getString(R.string.version), MainActivity.version(), false, null);
            String platInfo = (Ui.isGoogleBook ? "Googlebook OS" : "Android " + android.os.Build.VERSION.RELEASE)
                    + " (API " + android.os.Build.VERSION.SDK_INT + ")";
            group.row(Icons.DEVICE_PC, Ui.ACCENT, m.getString(R.string.about_platform), platInfo, false, null);
            group.row(Icons.NOTE, Ui.ACCENT, m.getString(R.string.music_service), "Spotify · YouTube Music · " + m.getString(R.string.source_local), false, null);
            group.row(Icons.LYRICS, Ui.ACCENT, m.getString(R.string.lyrics_source), "LRCLIB · NetEase · QQ · Kugou · SimpMusic · lyrics.ovh", false, null);
            content.addView(group, Widgets.MW);
            // updates from the GitHub releases
            Widgets.Group u = new Widgets.Group(m, m.getString(R.string.upd_group));
            View[] holder = new View[1];
            View checkRow = u.row(Icons.DOWNLOAD, Ui.ACCENT, m.getString(R.string.upd_check), MainActivity.version(), true, v -> {
                Object tv = holder[0].getTag();
                if (tv instanceof TextView) ((TextView) tv).setText(R.string.loading);
                Updater.check((r, err) -> {
                    String s = err != null ? m.getString(R.string.upd_failed) : r == null ? m.getString(R.string.upd_latest) : m.getString(R.string.upd_available, r.version);
                    if (tv instanceof TextView) ((TextView) tv).setText(s);
                    else Toast.makeText(m, s, Toast.LENGTH_SHORT).show();
                    if (r != null) Updater.offer(m, r);
                });
            });
            holder[0] = checkRow;
            toggleRow(u, Icons.CLOCK, m.getString(R.string.upd_auto), Updater.PREF_AUTO, true, null);
            content.addView(u, Widgets.MW);
            TextView t = (TextView) Widgets.caption(m, m.getString(R.string.about_note));
            content.addView(t);
        }
    }
}
