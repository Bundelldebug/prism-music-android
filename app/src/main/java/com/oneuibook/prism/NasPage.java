package com.oneuibook.prism;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Settings → Content → Prism NAS: connecting this phone with the user's own NAS. */
final class NasPage extends Settings.Sub {
    private String invitation;
    private boolean busy;
    private int problem;

    /** {@code invitation}: read from a QR code, or null. Nothing is sent until the user agrees to its address. */
    NasPage(MainActivity m, String invitation) {
        super(m, R.string.nas_title);
        this.invitation = invitation;
    }

    private void refresh() { if (isAttachedToWindow()) rebuild(); }

    @Override void build() {
        if (busy) {
            content.addView(Widgets.spinner(main, 160));
            LinearLayout wait = new LinearLayout(main);
            line(wait, main.getString(NasMusic.linked(main) ? R.string.nas_reading : R.string.nas_connecting), 14, Ui.regular, Ui.text2());
            wait.setGravity(Gravity.CENTER);
            content.addView(wait, Widgets.MW);
        } else if (invitation != null) buildInvitation();
        else if (NasMusic.linked(main)) buildLinked();
        else buildStart();
    }

    // ------------------------------------------------------------------ connected
    private void buildLinked() {
        int error = NasMusic.problem();
        LinearLayout card = card(Icons.STORAGE);
        line(card, error == 0 ? NasMusic.status(main) : main.getString(R.string.nas_title), 26, Ui.bold, Ui.text());
        line(card, error == 0 ? NasMusic.address(main) : main.getString(error), 14, Ui.regular, Ui.text2());
        buttons(card, Pages.DetailPage.pillButton(main, Icons.REPEAT, main.getString(R.string.nas_refresh), true, v -> reload()), null);

        Widgets.Group g = new Widgets.Group(main, null);
        if (error != 0) g.row(Icons.LINK, Ui.ACCENT, main.getString(R.string.nas_address), NasMusic.address(main), false, null);
        g.row(Icons.TRASH, Ui.ACCENT, main.getString(R.string.nas_forget), null, true, this::askForget);
        content.addView(g, Widgets.MW);
        content.addView(Widgets.caption(main, main.getString(R.string.nas_forget_help)));
    }

    private void askForget(View row) {
        GlassMenu.sheet(main, Widgets.rectOf(row), main.getString(R.string.nas_forget_ask), java.util.Arrays.asList(
                new GlassMenu.Entry(main.getString(R.string.nas_forget), Icons.TRASH, false, () -> { NasMusic.forget(main); reload(); }),
                new GlassMenu.Entry(main.getString(R.string.cancel), Icons.CLOSE, false, () -> {})), null);
    }

    private void reload() {
        if (!allowed()) return;
        busy = true;
        refresh();
        LocalMusic.reload(main, () -> {
            busy = false;
            if (main.isDestroyed()) return;
            main.reloadContent();
            refresh();
        });
    }

    // ------------------------------------------------------------------ connecting
    private void buildStart() {
        LinearLayout card = card(Icons.STORAGE);
        line(card, main.getString(R.string.nas_start), 20, Ui.bold, Ui.text());
        line(card, main.getString(problem != 0 ? problem : R.string.nas_start_help), 14, Ui.regular, Ui.text2());

        boolean hasCode = OverrideService.hasValidPasskey(main);
        Widgets.Group g = new Widgets.Group(main, main.getString(R.string.nas_steps));
        g.row(hasCode ? Icons.CHECK : Icons.KEY, Ui.ACCENT, main.getString(R.string.nas_step_code), main.getString(hasCode ? R.string.nas_step_code_done : R.string.nas_step_code_help), true, v -> {
            markDirty();
            Settings.PlaybackPage.askPasskey(main);
        });
        g.row(Icons.DEVICE_PC, Ui.ACCENT, main.getString(R.string.nas_step_open), main.getString(R.string.nas_step_open_help), false, null);
        g.row(Icons.VIDEO_CAM, Ui.ACCENT, main.getString(R.string.nas_step_scan), main.getString(R.string.nas_step_scan_help), false, null);
        content.addView(g, Widgets.MW);

        Widgets.Group other = new Widgets.Group(main, null);
        other.row(Icons.LINK, Ui.ACCENT, main.getString(R.string.nas_paste), main.getString(R.string.nas_paste_help), true, v -> paste());
        content.addView(other, Widgets.MW);
    }

    private void paste() {
        ClipboardManager board = (ClipboardManager) main.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = board == null ? null : board.getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(main);
        String found = NasMusic.invitation(text == null ? "" : text.toString());
        if (found == null) { Player.toast(R.string.nas_no_invitation); return; }
        invitation = found;
        refresh();
    }

    private void buildInvitation() {
        LinearLayout card = card(Icons.LINK);
        line(card, main.getString(R.string.nas_ask), 20, Ui.bold, Ui.text());
        line(card, NasMusic.addressOf(invitation), 17, Ui.semibold, Ui.ACCENT);
        boolean hasCode = OverrideService.hasValidPasskey(main);
        line(card, main.getString(hasCode ? R.string.nas_ask_help : R.string.nas_key), 14, Ui.regular, Ui.text2());
        View go = hasCode ? Pages.DetailPage.pillButton(main, Icons.LINK, main.getString(R.string.nas_connect), true, v -> connect())
                : Pages.DetailPage.pillButton(main, Icons.KEY, main.getString(R.string.nas_step_code), true, v -> { markDirty(); Settings.PlaybackPage.askPasskey(main); });
        buttons(card, go, Pages.DetailPage.pillButton(main, Icons.CLOSE, main.getString(R.string.cancel), false, v -> { invitation = null; refresh(); }));
        if (NasMusic.linked(main)) content.addView(Widgets.caption(main, main.getString(R.string.nas_replaces)));
    }

    private void connect() {
        if (!allowed()) return;
        String used = invitation;
        invitation = null;
        problem = 0;
        busy = true;
        refresh();
        NasMusic.connect(main, used, error -> {
            busy = false;
            if (main.isDestroyed()) return;
            problem = error;
            if (error == 0) reload();
            else refresh();
        });
    }

    /** Android asks once whether Prism may use the local network; the user then taps again. */
    private boolean allowed() {
        if (!OverrideService.needsLocalNetworkPermission(main)) return true;
        main.maybeAskLocalNetworkForLink();
        return false;
    }

    // ------------------------------------------------------------------ parts
    private LinearLayout card(int icon) {
        LinearLayout card = new LinearLayout(main);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(22), Ui.dp(26), Ui.dp(22), Ui.dp(22));
        card.setBackground(Ui.round(Ui.card(), 26));
        FrameLayout badge = new FrameLayout(main);
        badge.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, Ui.dark ? 0.22f : 0.12f), 100));
        badge.addView(new Icons.IconView(main, icon, 26, Ui.ACCENT), new FrameLayout.LayoutParams(Ui.dp(30), Ui.dp(30), Gravity.CENTER));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(60), Ui.dp(60));
        bl.bottomMargin = Ui.dp(10);
        card.addView(badge, bl);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(Ui.dp(16), Ui.dp(18), Ui.dp(16), Ui.dp(6));
        content.addView(card, lp);
        return card;
    }

    private void line(LinearLayout card, String text, float size, android.graphics.Typeface face, int color) {
        TextView t = Ui.text(main, text, size, face, color);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        card.addView(t);
    }

    private void buttons(LinearLayout card, View first, View second) {
        LinearLayout row = new LinearLayout(main);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Ui.dp(48));
        rl.topMargin = Ui.dp(14);
        if (second != null) {
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, -1, 1f);
            sl.rightMargin = Ui.dp(10);
            row.addView(second, sl);
        }
        row.addView(first, new LinearLayout.LayoutParams(0, -1, 1f));
        card.addView(row, rl);
    }
}
