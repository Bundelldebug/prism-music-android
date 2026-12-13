package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** TV: takes the Override passkey and the sign-ins from the phone. */
final class TvLink extends FrameLayout implements DeviceLink.TvEvents {
    private final TvActivity tv;
    private final DeviceLink.TvSide side;
    private final LinearLayout box;
    private final List<String> toSignIn = new ArrayList<>();
    private String qr, status = "";
    private boolean stopped;
    private JSONObject got;

    TvLink(TvActivity tv) {
        super(tv);
        this.tv = tv;
        setBackgroundColor(0xF2000000);
        setClipChildren(false);
        setFocusable(true);
        box = new LinearLayout(tv);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setClipChildren(false);
        addView(box, new LayoutParams(Ui.dp(760), -2, Gravity.CENTER));
        side = new DeviceLink.TvSide(tv, this);
        line(tv.getString(R.string.loading), 16f, TvUi.TEXT2);
    }

    void start() { side.start(); }

    void stop() {
        if (stopped) return;
        stopped = true;
        side.stop();
        if (got != null) tv.linked();
    }

    private TextView line(String text, float size, int color) {
        TextView t = TvUi.label(tv, text, size, color, color == TvUi.TEXT);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, 1.2f);
        box.addView(t, TvUi.gap(-1, -2, 0, 8));
        return t;
    }

    private TvUi.Pill button(LinearLayout row, int icon, String text, Runnable click) {
        TvUi.Pill p = new TvUi.Pill(tv, icon, text, click);
        row.addView(p, TvUi.gap(-2, -2, row.getChildCount() == 0 ? 0 : 12, 0));
        return p;
    }

    private LinearLayout buttons() {
        LinearLayout row = new LinearLayout(tv);
        row.setGravity(Gravity.CENTER);
        row.setClipChildren(false);
        box.addView(row, TvUi.gap(-1, -2, 0, 26));
        return row;
    }

    // ------------------------------------------------------------------ steps
    @Override public void waiting(String address) {
        qr = address;
        showCode();
    }

    private void showCode() {
        box.removeAllViews();
        line(tv.getString(R.string.link_from_phone), 28f, TvUi.TEXT);
        box.addView(new Code(tv, QrCode.encode(qr)), TvUi.gap(Ui.dp(232), Ui.dp(232), 0, 22));
        line(tv.getString(R.string.tv_link_scan), 16f, TvUi.TEXT).setPadding(0, Ui.dp(14), 0, 0);
        line(tv.getString(R.string.tv_link_or), 14f, TvUi.TEXT2);
        requestFocus();
    }

    @Override public void phone(String name, String digits, boolean trusted) {
        if (got != null) return;
        if (digits == null) { if (qr != null) showCode(); return; }
        box.removeAllViews();
        line(tv.getString(R.string.tv_link_phone, Widgets.nonEmpty(name, "Prism")), 22f, TvUi.TEXT);
        TextView n = line(digits.substring(0, 3) + " " + digits.substring(3), 64f, TvUi.TEXT);
        n.setPadding(0, Ui.dp(20), 0, Ui.dp(14));
        TextView hint = line(tv.getString(trusted ? R.string.tv_link_confirm_phone : R.string.link_compare), 16f, TvUi.TEXT2);
        if (trusted) { requestFocus(); return; }
        LinearLayout row = buttons();
        button(row, Icons.CHECK, tv.getString(R.string.tv_link_same), () -> {
            side.agree();
            requestFocus();
            box.removeView(row);
            hint.setText(R.string.tv_link_confirm_phone);
        });
        button(row, 0, tv.getString(R.string.cancel), side::refuse).requestFocus();
    }

    @Override public void received(JSONObject bundle) {
        got = bundle;
        toSignIn.clear();
        for (String s : DeviceLink.signInsNeeded(bundle)) {
            if (!("spotify".equals(s) ? Spotify.loggedIn() : Tidal.loggedIn())) toSignIn.add(s);
        }
        tv.syncOverride();
        showDone();
    }

    private void showDone() {
        box.removeAllViews();
        line(tv.getString(R.string.tv_link_done), 28f, TvUi.TEXT);
        List<String> what = DeviceLink.describe(tv, got);
        what.removeAll(namesOf(DeviceLink.signInsNeeded(got)));
        if (!what.isEmpty()) line(android.text.TextUtils.join(", ", what), 16f, TvUi.TEXT2);
        if (!toSignIn.isEmpty()) line(tv.getString(R.string.tv_link_signin_note), 15f, TvUi.TEXT2);
        if (!status.isEmpty()) line(status, 14f, TvUi.TEXT2);
        LinearLayout row = buttons();
        TvUi.Pill first = null;
        for (String s : toSignIn) {
            TvUi.Pill p = button(row, "spotify".equals(s) ? Icons.SPOTIFY : Icons.TIDAL,
                    tv.getString(R.string.tv_signin_phone, TvActivity.sourceName(tv, s)), () -> signIn(s));
            if (first == null) first = p;
        }
        TvUi.Pill done = button(row, 0, tv.getString(R.string.link_finish), tv::closeOverlay);
        (first == null ? done : first).requestFocus();
    }

    private List<String> namesOf(List<String> services) {
        List<String> l = new ArrayList<>();
        for (String s : services) l.add(TvActivity.sourceName(tv, s));
        return l;
    }

    private void signIn(String service) {
        status = tv.getString(R.string.tv_link_look_phone);
        showDone();
        side.signIn(service, err -> {
            if (stopped) return;
            if (err == null) toSignIn.remove(service);
            status = err == null ? "" : err;
            showDone();
        });
    }

    @Override public void failed() {
        box.removeAllViews();
        line(tv.getString(R.string.link_failed), 20f, TvUi.TEXT);
        button(buttons(), 0, tv.getString(R.string.link_finish), tv::closeOverlay).requestFocus();
    }

    /** The QR code with its quiet zone. */
    private static final class Code extends View {
        private final boolean[][] m;
        private final Paint p = new Paint();

        Code(Context c, boolean[][] m) { super(c); this.m = m; setBackground(Ui.round(0xFFFFFFFF, 18)); }

        @Override protected void onDraw(Canvas c) {
            int n = m.length + 8, s = getWidth() / n, off = (getWidth() - s * n) / 2 + 4 * s;
            p.setColor(0xFF000000);
            for (int y = 0; y < m.length; y++) for (int x = 0; x < m.length; x++)
                if (m[y][x]) c.drawRect(off + x * s, off + y * s, off + (x + 1) * s, off + (y + 1) * s, p);
        }
    }
}
