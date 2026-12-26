package com.oneuibook.prism;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * B1A2: "Audio output" bottom sheet (YouTube Music style) — play here or on a connected Bluetooth / wired / USB
 * output, cast, other Prism devices (Override) and Spotify Connect speakers, the volume, and the audio pipeline.
 *
 * Prism's own players (on-device songs, YouTube Music direct stream) are routed with
 * {@link MediaPlayer#setPreferredDevice}. Web players (Spotify, YouTube Music web, TIDAL) can't be routed by an app,
 * so picking an output there opens Android's own output switcher.
 */
final class OutputSheet extends FrameLayout {

    // ---------------------------------------------------------------- routing of Prism's own players
    /** Output chosen in the sheet for Prism's own players (null = Android decides). */
    static AudioDeviceInfo preferred;

    /** Called by every MediaPlayer Prism creates. */
    static void applyRoute(MediaPlayer mp) {
        if (mp == null) return;
        if (BitPerfect.isActive()) return;   // bit-perfect picks its own USB device
        AudioDeviceInfo d = preferred;
        if (d != null && !stillConnected(d)) { preferred = null; d = null; }
        try { mp.setPreferredDevice(d); } catch (Throwable ignored) {}
    }

    private static boolean stillConnected(AudioDeviceInfo d) {
        Context c = Img.appContext;
        if (c == null) return true;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo x : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (x.getId() == d.getId()) return true;
        return false;
    }

    /** Whether the song playing right now comes out of a player Prism can route itself. */
    static boolean routable() {
        if (Player.overrideRemote != null) return false;
        if (Player.local()) return LocalMusic.mp != null && !BitPerfect.isActive();
        if (Player.ytm()) return YouTubeMusic.direct();
        return false;
    }

    private static void routeNow(AudioDeviceInfo d) {
        preferred = d;
        applyRoute(LocalMusic.mp);
        YtmDirect.applyRoute();
        Player.notifyAll0();
    }

    /** This device's outputs, the speaker first. */
    static List<AudioDeviceInfo> outputsOf(Context c) {
        List<AudioDeviceInfo> outs = new ArrayList<>();
        AudioDeviceInfo speaker = collectOutputs((AudioManager) c.getSystemService(Context.AUDIO_SERVICE), null, new ArrayList<>(), outs);
        if (speaker != null) outs.add(0, speaker);
        return outs;
    }

    /** False when the song plays in a web player, which only Android itself can move. */
    static boolean route(AudioDeviceInfo d) {
        if (!routable()) return false;
        routeNow(d);
        return true;
    }

    /** Android's own output picker (Bluetooth, phone speaker and — where the system supports it — cast). */
    static void openSystemSwitcher(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 34 && android.media.MediaRouter2.getInstance(c).showSystemOutputSwitcher()) return;
        } catch (Throwable ignored) {}
        try {
            Intent i = new Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG");
            i.setPackage("com.android.systemui");
            i.putExtra("package_name", c.getPackageName());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.sendBroadcast(i);
            return;
        } catch (Throwable ignored) {}
        try {
            c.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {}
    }

    static void openCast(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 34 && android.media.MediaRouter2.getInstance(c).showSystemOutputSwitcher()) return;
        } catch (Throwable ignored) {}
        try {
            c.startActivity(new Intent("android.settings.CAST_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            openSystemSwitcher(c);
        }
    }

    // ---------------------------------------------------------------- sheet
    private final MainActivity main;
    private final NowPlaying np;
    private LinearLayout panel, body, others;
    private final ScrollView scroll;
    private boolean closing;
    private float dragY0 = -1f, dragT0;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private final Runnable playerListener = this::refreshRows;
    private LinearLayout outputs;

    static OutputSheet show(MainActivity m, NowPlaying np) {
        dismissAny(m.root);
        OutputSheet s = new OutputSheet(m, np);
        m.root.addView(s, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return s;
    }

    static boolean dismissAny(ViewGroup root) {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (v instanceof OutputSheet) { ((OutputSheet) v).dismiss(); return true; }
        }
        return false;
    }

    private OutputSheet(MainActivity m, NowPlaying np) {
        super(m);
        this.main = m;
        this.np = np;
        setClickable(true);
        setBackgroundColor(0x00000000);

        panel = new LinearLayout(m);
        panel.setOrientation(LinearLayout.VERTICAL);
        styleHeader(m);

        scroll = new ScrollView(m);
        scroll.setVerticalScrollBarEnabled(false);
        addLists(m);
        loadOthers();

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int maxW = Ui.dp(620);
        if (Ui.screenW > maxW + Ui.dp(40)) { lp.width = maxW; lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL; }
        addView(panel, lp);

        panel.setTranslationY(Ui.dpf(900));
        post(() -> {
            panel.setTranslationY(panel.getHeight());
            panel.animate().translationY(0).setDuration(420).setInterpolator(EASE).start();
            animate().setDuration(300).setUpdateListener(a -> setBackgroundColor(Ui.alpha(0xFF000000, 0.42f * a.getAnimatedFraction()))).start();
        });
        Player.listeners.add(playerListener);
    }

    private void styleHeader(MainActivity m) {
        int bg = Ui.dark ? 0xF5222326 : 0xF7F3F3F6;
        android.graphics.drawable.GradientDrawable pd = new android.graphics.drawable.GradientDrawable();
        pd.setColor(bg);
        float r = Ui.dpf(30);
        pd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(pd);
        panel.setClickable(true);
        panel.setPadding(Ui.dp(14), 0, Ui.dp(14), Ui.navInset + Ui.dp(14));

        View handle = new View(m) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                p.setColor(Ui.alpha(Ui.text(), 0.28f));
                float w = Ui.dpf(38), h = Ui.dpf(4.5f);
                c.drawRoundRect(getWidth() / 2f - w / 2f, getHeight() / 2f - h / 2f, getWidth() / 2f + w / 2f, getHeight() / 2f + h / 2f, h, h, p);
            }
        };
        panel.addView(handle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(26)));
        TextView title = Ui.text(m, m.getString(R.string.output_title), 24, Ui.bold, Ui.text());
        title.setPadding(Ui.dp(10), Ui.dp(4), 0, Ui.dp(14));
        panel.addView(title);
    }

    private void addLists(MainActivity m) {
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        body = new LinearLayout(m);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outputs = new LinearLayout(m);
        outputs.setOrientation(LinearLayout.VERTICAL);
        body.addView(outputs);
        others = new LinearLayout(m);
        others.setOrientation(LinearLayout.VERTICAL);
        body.addView(others);
        buildFixedRows();
        refreshRows();
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        int maxH = MeasureSpec.getSize(h) - Ui.statusInset - Ui.dp(40);
        if (panel.getMeasuredHeight() > maxH) {
            panel.measure(MeasureSpec.makeMeasureSpec(panel.getMeasuredWidth(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Player.listeners.remove(playerListener);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getY() < panel.getTop() + panel.getTranslationY()) dismiss();
        return true;
    }

    /** Pull the sheet down by its top edge to close it. */
    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        float top = panel.getTop();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragY0 = e.getY() < top + Ui.dpf(90) && e.getY() >= top ? e.getY() : -1f;
                dragT0 = panel.getTranslationY();
                return false;
            case MotionEvent.ACTION_MOVE:
                return dragY0 >= 0 && e.getY() - dragY0 > Ui.dpf(8);
        }
        return false;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (dragY0 >= 0 && e.getActionMasked() != MotionEvent.ACTION_DOWN && e.getY() - dragY0 > Ui.dpf(8)) {
            float dy = Math.max(0f, e.getY() - dragY0);
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE) { panel.setTranslationY(dragT0 + dy); return true; }
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                dragY0 = -1f;
                if (dy > panel.getHeight() * 0.22f) dismiss();
                else panel.animate().translationY(0).setDuration(260).setInterpolator(EASE).start();
                return true;
            }
        }
        return super.dispatchTouchEvent(e);
    }

    void dismiss() {
        if (closing) return;
        closing = true;
        Player.listeners.remove(playerListener);
        float from = Ui.alpha(0xFF000000, 0.42f) == 0 ? 0f : 0.42f;
        animate().setDuration(260).setUpdateListener(a -> setBackgroundColor(Ui.alpha(0xFF000000, from * (1f - a.getAnimatedFraction())))).start();
        panel.animate().translationY(panel.getHeight() + Ui.dpf(40)).setDuration(280).setInterpolator(EASE)
                .withEndAction(() -> { if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this); }).start();
    }

    // ---------------------------------------------------------------- rows
    private View pipelineRow;
    private TextView pipelineSub;

    private void buildFixedRows() {
        Context c = getContext();
        // cast
        body.addView(card(Icons.CAST, c.getString(R.string.output_cast), c.getString(R.string.output_cast_sub), false, true, v -> {
            dismiss();
            openCast(c);
        }));
        // volume
        LinearLayout vol = new LinearLayout(c);
        vol.setGravity(Gravity.CENTER_VERTICAL);
        vol.setPadding(Ui.dp(22), 0, Ui.dp(22), 0);
        vol.setBackground(Ui.round(Ui.alpha(Ui.text(), Ui.dark ? 0.07f : 0.05f), 24));
        vol.addView(new Icons.IconView(c, Icons.VOLUME, 24, Ui.text()), new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28)));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, Ui.dp(40), 1f);
        sl.leftMargin = Ui.dp(16);
        vol.addView(new VolumeSlider(c), sl);
        body.addView(vol, cardLp(Ui.dp(84)));
        // pipeline
        pipelineRow = card(Icons.WAVE, c.getString(R.string.output_pipeline), "", false, true, v -> {
            dismiss();
            if (np != null && np.isOpen()) np.close();
            main.push(new Settings.BitPerfectAssistPage(main));
        });
        pipelineSub = (TextView) pipelineRow.getTag();
        body.addView(pipelineRow);
    }

    /** "Play here" + every connected Bluetooth / wired / USB output; re-run when the route changes. */
    private void refreshRows() {
        if (closing) return;
        Context c = getContext();
        outputs.removeAllViews();
        AudioInfo.OutputSpec spec = AudioInfo.current(c);
        boolean remote = !Player.onThisPhone();
        AudioManager audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        List<AudioDeviceInfo> outs = new ArrayList<>();
        AudioDeviceInfo speaker = null;
        List<String> seen = new ArrayList<>();
        speaker = collectOutputs(audio, speaker, seen, outs);
        // what is playing now: the device picked here (own players) or Android's current route
        AudioDeviceInfo pick = routable() ? preferred : null;
        String phoneName = DeviceNames.localDeviceName(c);
        boolean phoneOn = !remote && (pick != null ? pick.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : !spec.external && !spec.isWired);
        final AudioDeviceInfo spk = speaker;
        outputs.addView(card(AudioInfo.connectDeviceIcon(phoneName, "smartphone", OverrideService.detectFormFactor(c)), phoneName,
                c.getString(R.string.output_here), phoneOn, false, v -> choose(spk)));
        addOutputCards(outs, c, remote, pick, spec, phoneOn);
        // pipeline line, e.g. "LDAC · 24-bit PCM · 96 kHz"
        if (pipelineSub != null) {
            StringBuilder b = new StringBuilder();
            if (spec.codec != null && !spec.codec.isEmpty()) b.append(spec.codec).append(" · ");
            b.append(spec.bits).append("-bit PCM · ").append(spec.khzText().replace("kHz", " kHz"));
            if (spec.isBitPerfect) b.append(" · Bit-Perfect");
            pipelineSub.setText(remote ? c.getString(R.string.output_remote_pipeline) : b.toString());
        }
    }

    private static AudioDeviceInfo collectOutputs(AudioManager audio, AudioDeviceInfo speaker, List<String> seen, List<AudioDeviceInfo> outs) {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { if (speaker == null) speaker = d; continue; }
            if (!isListenable(t)) continue;
            String key = group(t) + "|" + String.valueOf(d.getProductName());
            if (seen.contains(key)) continue;
            seen.add(key);
            outs.add(d);
        }
        return speaker;
    }

    private void addOutputCards(List<AudioDeviceInfo> outs, Context c, boolean remote, AudioDeviceInfo pick, AudioInfo.OutputSpec spec,
            boolean phoneOn) {
        for (AudioDeviceInfo device : outs) {
            String name = String.valueOf(device.getProductName());
            if (name.trim().isEmpty() || "null".equals(name)) name = c.getString(groupName(device.getType()));
            boolean on;
            if (remote) on = false;
            else if (pick != null) on = pick.getId() == device.getId();
            else on = (spec.isBt && isBt(device.getType()) && sameName(spec.deviceName, name))
                    || (spec.isUsbDac && isUsb(device.getType())) || (spec.isWired && isWired(device.getType()))
                    || (spec.external && outs.size() == 1 && !phoneOn);
            String sub = on && !spec.formatLine().isEmpty() ? spec.formatLine() : c.getString(R.string.output_connected);
            int ic = AudioInfo.deviceIconForName(name, isBt(device.getType()), isUsb(device.getType()), isWired(device.getType()));
            outputs.addView(card(ic, name, sub, on, false, v -> choose(device)));
        }
    }

    private void choose(AudioDeviceInfo device) {
        Context c = getContext();
        if (Player.overrideRemote != null) {
            // playing on another Prism: "here" means take it back
            Player.reclaimOverride(main);
            dismiss();
            return;
        }
        if (!Player.onThisPhone() && SpotifyWeb.ready()) {   // Spotify plays on another speaker: bring it back
            Player.transfer(SpotifyWeb.deviceId);
            dismiss();
            return;
        }
        if (routable()) {
            routeNow(device);
            Player.toast(R.string.output_switched);
            refreshRows();
            return;
        }
        // Spotify / YouTube Music web / TIDAL play inside a web player — Android's own switcher moves those
        dismiss();
        openSystemSwitcher(c);
    }

    private static boolean lanAskedThisRun;

    private void loadOthers() {
        Context c = getContext();
        boolean ovOn = OverrideService.enabled(c);
        if (ovOn) OverrideService.probe();
        // B1A7: without Android 17's local network access nothing below can be reached; ask once per app run here
        if (ovOn && main != null && !lanAskedThisRun && OverrideService.needsLocalNetworkPermission(c)) {
            lanAskedThisRun = true;
            main.maybeAskLocalNetworkForOverride(true);
        }
        if (Player.overrideRemote != null) {
            addOther(Icons.OVERRIDE, c.getString(R.string.override_reclaim), Player.overrideRemote.peerName, true, v -> { dismiss(); Player.reclaimOverride(main); });
        }
        Runnable peers = showPrismPeers(ovOn, c);
        // a moment for the probe to bring fresh peers in
        postDelayed(peers, ovOn ? 220 : 0);
        loadSpotifyDevices(c);
    }

    private Runnable showPrismPeers(boolean ovOn, Context c) {
        Runnable peers = () -> {
            if (!ovOn || closing) return;
            // one row per device: a reinstalled app shows up again under a new id, keep the freshest one
            java.util.LinkedHashMap<String, OverrideService.Peer> byName = new java.util.LinkedHashMap<>();
            for (OverrideService.Peer pr : OverrideService.getPeers()) {
                String key = (pr.name == null ? "" : pr.name.trim().toLowerCase(java.util.Locale.ROOT)) + "|" + pr.platform;
                OverrideService.Peer had = byName.get(key);
                if (had == null || (pr.online && !had.online) || (pr.online == had.online && pr.lastSeenMs > had.lastSeenMs)) byName.put(key, pr);
            }
            for (OverrideService.Peer pr : byName.values()) {
                boolean active = Player.overrideRemote != null && pr.id.equals(Player.overrideRemote.peerId);
                if (active) continue;
                final String dn = DeviceNames.resolve(c, pr.name, "");
                final String useName = dn.isEmpty() ? pr.name : dn;
                final int ic = AudioInfo.connectDeviceIcon(useName, pr.platform, pr.formFactor);
                String sub = (pr.online ? c.getString(R.string.override_title) : c.getString(R.string.override_offline_sub))
                        + (pr.trackTitle != null && !pr.trackTitle.isEmpty() ? " · " + pr.trackTitle : "");
                addOther(ic, useName, sub, false, v -> { dismiss(); if (np != null) np.overrideTo(pr, useName, ic); });
            }
        };
        return peers;
    }

    private void loadSpotifyDevices(Context c) {
        if (Spotify.loggedIn() && !Player.local() && !Player.ytm() && !Player.tidal()) {
            Player.devices(new Spotify.Cb() {
                @Override public void ok(JSONObject json) {
                    if (closing) return;
                    JSONArray ds = json == null ? null : json.optJSONArray("devices");
                    if (ds == null) return;
                    for (int i = 0; i < ds.length(); i++) {
                        JSONObject d = ds.optJSONObject(i);
                        if (d == null) continue;
                        final String devId = d.optString("id");
                        final String raw = d.optString("name");
                        if (DeviceNames.isPrismConnectName(raw) || devId.equals(SpotifyWeb.deviceId)) continue;
                        final String dn = DeviceNames.resolve(c, raw, "");
                        final String show = dn.isEmpty() ? raw : dn;
                        final int ic = AudioInfo.connectDeviceIcon(show, d.optString("type"), "");
                        boolean on = Player.overrideRemote == null && d.optBoolean("is_active");
                        addOther(ic, show, "Spotify Connect · " + d.optString("type"), on, v -> { dismiss(); if (np != null) np.spotifyTo(devId, show, ic); });
                    }
                }
                @Override public void err(int code, String m) {}
            });
        }
    }

    private boolean othersHeader;
    private void addOther(int icon, String title, String sub, boolean on, OnClickListener l) {
        if (!othersHeader) {
            othersHeader = true;
            TextView h = Ui.text(getContext(), getContext().getString(R.string.output_other_devices), 14, Ui.semibold, Ui.text2());
            h.setPadding(Ui.dp(10), Ui.dp(10), 0, Ui.dp(8));
            others.addView(h);
        }
        others.addView(card(icon, title, sub, on, false, l));
    }

    private LinearLayout.LayoutParams cardLp(int h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h);
        lp.bottomMargin = Ui.dp(10);
        return lp;
    }

    /** One rounded row: round icon, title + second line, and a check (selected) or chevron (opens more). */
    private View card(int icon, String title, String sub, boolean selected, boolean chevron, OnClickListener l) {
        Context c = getContext();
        int textColor = Ui.text();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(14), 0, Ui.dp(20), 0);
        android.graphics.drawable.GradientDrawable bg = Ui.round(Ui.alpha(textColor, selected ? (Ui.dark ? 0.13f : 0.09f) : (Ui.dark ? 0.07f : 0.05f)), 24);
        row.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, Widgets.ripple()}));
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(Ui.round(Ui.alpha(textColor, Ui.dark ? 0.11f : 0.08f), 26));
        ic.addView(new Icons.IconView(c, icon, 24, textColor), new FrameLayout.LayoutParams(Ui.dp(28), Ui.dp(28), Gravity.CENTER));
        row.addView(ic, new LinearLayout.LayoutParams(Ui.dp(52), Ui.dp(52)));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(16), 0, Ui.dp(8), 0);
        TextView label = Ui.text(c, title, 17, Ui.semibold, textColor);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(label);
        TextView st = Ui.text(c, sub == null ? "" : sub, 14, Ui.regular, Ui.text2());
        st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (sub == null || sub.isEmpty()) st.setVisibility(chevron ? VISIBLE : GONE);
        texts.addView(st);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (selected || chevron) {
            row.addView(new Icons.IconView(c, selected ? Icons.CHECK : Icons.CHEVRON, selected ? 22 : 18, selected ? textColor : Ui.text2()),
                    new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24)));
        }
        row.setOnClickListener(l);
        row.setTag(st);
        row.setLayoutParams(cardLp(Ui.dp(82)));
        return row;
    }

    // ---------------------------------------------------------------- volume
    private final class VolumeSlider extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float v;
        VolumeSlider(Context c) {
            super(c);
            float now = Player.volume01(c);
            v = now < 0 ? 0.5f : now;
        }
        @Override protected void onDraw(Canvas c) {
            float h = Ui.dpf(7), cy = getHeight() / 2f, w = getWidth();
            p.setColor(Ui.alpha(Ui.text(), 0.18f));
            c.drawRoundRect(0, cy - h / 2f, w, cy + h / 2f, h, h, p);
            p.setColor(Ui.text());
            c.drawRoundRect(0, cy - h / 2f, Math.max(h, w * v), cy + h / 2f, h, h, p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            v = Ui.clamp(e.getX() / Math.max(1f, getWidth()), 0f, 1f);
            boolean done = e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL;
            Player.setVolume01(getContext(), v, done);
            invalidate();
            return true;
        }
    }

    // ---------------------------------------------------------------- device helpers
    private static boolean isBt(int t) {
        return t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLE_HEADSET
                || t == AudioDeviceInfo.TYPE_BLE_SPEAKER || t == 30 /* TYPE_BLE_BROADCAST */;
    }
    private static boolean isUsb(int t) { return t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_DEVICE; }
    private static boolean isWired(int t) { return t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES; }
    private static boolean isListenable(int t) {
        return isBt(t) || isUsb(t) || isWired(t) || t == AudioDeviceInfo.TYPE_HDMI || t == AudioDeviceInfo.TYPE_LINE_ANALOG
                || t == AudioDeviceInfo.TYPE_LINE_DIGITAL || t == AudioDeviceInfo.TYPE_DOCK;
    }
    private static int group(int t) { return isBt(t) ? 1 : isUsb(t) ? 2 : isWired(t) ? 3 : t; }
    private static int groupName(int t) {
        return isBt(t) ? R.string.output_bluetooth : isUsb(t) ? R.string.output_usb : isWired(t) ? R.string.output_wired : R.string.output_other;
    }
    private static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.toLowerCase(Locale.ROOT).trim(), y = b.toLowerCase(Locale.ROOT).trim();
        return !x.isEmpty() && (x.equals(y) || x.contains(y) || y.contains(x));
    }
}
