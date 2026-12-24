package com.oneuibook.prism;

import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Phone: gives a TV or watch the Override passkey and the sign-ins. */
final class LinkPage extends Settings.Sub implements DeviceLink.PhoneEvents {
    private final Uri code;
    private boolean codeUsed;
    private DeviceLink.Finder finder;
    private DeviceLink.PhoneSide link;
    private List<DeviceLink.Tv> tvs = Collections.emptyList();
    private List<WatchBridge.Watch> watches = Collections.emptyList();

    private String tvName, digits;
    private boolean connecting, agreed;
    private JSONObject sent;

    LinkPage(MainActivity m, Uri code) {
        super(m, R.string.link_title);
        this.code = code;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        main.maybeAskLocalNetworkForLink();
        if (finder == null) {
            finder = new DeviceLink.Finder(main, found -> { tvs = found; if (link == null) refresh(); });
            finder.start();
        }
        WatchBridge.watches(main, found -> { watches = found; if (link == null) refresh(); });
        if (code != null && !codeUsed) {
            codeUsed = true;
            DeviceLink.Tv tv = DeviceLink.fromCode(code);
            if (tv != null) connect(tv, DeviceLink.tokenFrom(code));
            else Player.toast(R.string.link_bad_code);
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (finder != null) finder.stop();
        finder = null;
        drop();
    }

    private void refresh() { if (isAttachedToWindow()) rebuild(); }

    private void drop() {
        if (link != null) link.close();
        link = null;
        digits = tvName = null;
        sent = null;
        connecting = agreed = false;
    }

    private void connect(DeviceLink.Tv tv, byte[] token) {
        drop();
        connecting = true;
        tvName = tv.name;
        link = new DeviceLink.PhoneSide(main, this);
        link.connect(tv.hosts, tv.port, token);
        refresh();
    }

    @Override void build() {
        if (link != null) { buildLink(); return; }
        Widgets.Group tv = new Widgets.Group(main, main.getString(R.string.link_tv_group));
        for (DeviceLink.Tv t : tvs) {
            tv.row(Icons.DEVICE_TV, Ui.ACCENT, t.name, main.getString(R.string.link_connect), true, v -> connect(t, null));
        }
        if (tvs.isEmpty()) tv.row(Icons.DEVICE_TV, Ui.ACCENT, main.getString(R.string.link_tv_searching), null, false, null);
        tv.row(Icons.LINK, Ui.ACCENT, main.getString(R.string.link_enter_code), null, true, v -> askCode());
        content.addView(tv, Widgets.MW);
        content.addView(Widgets.caption(main, main.getString(R.string.link_tv_help)));

        Widgets.Group w = new Widgets.Group(main, main.getString(R.string.link_watch_group));
        for (WatchBridge.Watch x : watches) {
            w.row(Icons.DEVICE_WATCH, Ui.ACCENT, x.name, main.getString(x.hasApp ? R.string.link_send : R.string.link_watch_no_app), x.hasApp,
                    x.hasApp ? v -> sendToWatch(x) : null);
        }
        if (watches.isEmpty()) w.row(Icons.DEVICE_WATCH, Ui.ACCENT, main.getString(R.string.link_watch_none), null, false, null);
        content.addView(w, Widgets.MW);
        content.addView(Widgets.caption(main, main.getString(R.string.link_watch_help)));
        content.addView(Widgets.caption(main, main.getString(R.string.link_contents_note)));
    }

    private void askCode() {
        android.widget.EditText input = new android.widget.EditText(main);
        input.setHint(R.string.link_enter_code_hint);
        input.setSingleLine(true);
        int pad = Ui.dp(20);
        LinearLayout wrap = new LinearLayout(main);
        wrap.setPadding(pad, Ui.dp(8), pad, 0);
        wrap.addView(input, new LinearLayout.LayoutParams(-1, -2));
        new android.app.AlertDialog.Builder(main)
                .setTitle(R.string.link_enter_code)
                .setView(wrap)
                .setPositiveButton(R.string.link_connect, (d, i) -> {
                    String raw = input.getText() == null ? "" : input.getText().toString().trim();
                    if (raw.isEmpty()) return;
                    Uri u = Uri.parse(raw);
                    DeviceLink.Tv tv = DeviceLink.fromCode(u);
                    if (tv != null) connect(tv, DeviceLink.tokenFrom(u));
                    else Player.toast(R.string.link_bad_code);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void sendToWatch(WatchBridge.Watch x) {
        new android.app.AlertDialog.Builder(main)
                .setTitle(main.getString(R.string.link_send_to, x.name))
                .setMessage(contents())
                .setPositiveButton(R.string.link_send, (d, i) -> WatchBridge.sendBundle(main, x.id,
                        ok -> Player.toast(ok ? R.string.link_sent : R.string.link_failed)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String contents() {
        try {
            List<String> l = DeviceLink.describe(main, DeviceLink.bundle(main));
            return l.isEmpty() ? main.getString(R.string.link_nothing) : main.getString(R.string.link_will_send, TextUtils.join(", ", l));
        } catch (Exception e) {
            return main.getString(R.string.link_nothing);
        }
    }

    private void buildLink() {
        String name = Widgets.nonEmpty(tvName, "TV");
        if (connecting) {
            content.addView(Widgets.spinner(main, 160));
            content.addView(Widgets.caption(main, main.getString(R.string.link_connecting, name)));
            return;
        }
        LinearLayout card = new LinearLayout(main);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(22), Ui.dp(26), Ui.dp(22), Ui.dp(22));
        card.setBackground(Ui.round(Ui.card(), 26));
        if (sent != null) {
            line(card, main.getString(R.string.link_done, name), 18, Ui.text());
            line(card, TextUtils.join(", ", DeviceLink.describe(main, sent)), 14, Ui.text2());
            if (!DeviceLink.signInsNeeded(sent).isEmpty()) line(card, main.getString(R.string.link_keep_open), 13, Ui.text2());
        } else {
            line(card, name, 15, Ui.text2());
            TextView num = Ui.text(main, digits.substring(0, 3) + " " + digits.substring(3), 40f, Ui.bold, Ui.text());
            num.setGravity(Gravity.CENTER);
            num.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            card.addView(num);
            line(card, main.getString(R.string.link_compare), 14, Ui.text2());
            line(card, contents(), 13, Ui.text2());
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(Ui.dp(16), Ui.dp(18), Ui.dp(16), Ui.dp(6));
        content.addView(card, lp);

        Widgets.Group g = new Widgets.Group(main, null);
        if (sent == null) {
            if (agreed) g.row(Icons.CLOCK, Ui.ACCENT, main.getString(R.string.link_wait_tv), null, false, null);
            else g.row(Icons.CHECK, Ui.ACCENT, main.getString(R.string.link_same_send), null, true, v -> {
                agreed = true;
                link.agree();
                refresh();
            });
        }
        g.row(sent == null ? Icons.CLOSE : Icons.CHECK, Ui.ACCENT, main.getString(sent == null ? R.string.cancel : R.string.link_finish), null, false, v -> { drop(); refresh(); });
        content.addView(g, Widgets.MW);
    }

    private void line(LinearLayout card, String text, float size, int color) {
        TextView t = Ui.text(main, text, size, Ui.regular, color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        card.addView(t);
    }

    // ------------------------------------------------------------------ link events
    @Override public void digits(String name, String code6) {
        if (!name.isEmpty()) tvName = name;
        digits = code6;
        connecting = false;
        refresh();
    }

    @Override public void sent(JSONObject bundle) { sent = bundle; refresh(); }

    @Override public void signIn(String service, String url) {
        DeviceLink.PhoneSide to = link;
        DeviceLink.relaySignIn(main, service, url, back -> { if (to != null) to.signedIn(service, back); });
    }

    @Override public void failed() {
        boolean was = sent != null;
        drop();
        if (!was) Player.toast(R.string.link_failed);
        refresh();
    }
}
