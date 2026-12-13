package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * PC-like top toolbar for GoogleBook OS and desktop windowing (`Ui.desktopUi`):
 * mirrors Prism PC `#top-chrome` with sidebar-open button (when collapsed), Back & Refresh circular
 * glass buttons, page title, inline Liquid Glass search pill, and source/profile pill.
 */
final class DesktopToolbar extends FrameLayout {
    private final MainActivity m;
    private final LinearLayout row;
    private Icons.IconView btnOpenSidebar, btnBack, btnRefresh;
    private TextView titleView;
    private LinearLayout searchPill;
    EditText searchInput;
    private TextView btnClear;
    private LinearLayout actionsPill;
    private Icons.IconView sourceBtn, profileBtn;
    private int currentSourceIcon = Icons.PRISM;
    private boolean suppressQuery;

    DesktopToolbar(MainActivity m) {
        super(m);
        this.m = m;
        setClickable(false);

        row = new LinearLayout(m);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(6));
        addView(row, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(58), Gravity.BOTTOM));

        // Left cluster: [Sidebar] [Back] [Refresh] [Page Title]
        addNavigation(m);

        // Right cluster: [Inline Search Pill] [Source | Profile Actions Pill]
        addSearchPill(m);

        addSearchInput(m);

        addClearButton(m);

        addActionsPill(m);

        rebuildActionButtons();
        refreshStyle();
    }

    private void addNavigation(MainActivity m) {
        btnOpenSidebar = makeCircleBtn(Icons.SIDEBAR, v -> m.openSidebar(true));
        btnOpenSidebar.setVisibility(GONE);
        LinearLayout.LayoutParams lpSb = new LinearLayout.LayoutParams(Ui.dp(36), Ui.dp(36));
        lpSb.rightMargin = Ui.dp(8);
        row.addView(btnOpenSidebar, lpSb);

        btnBack = makeCircleBtn(Icons.BACK, v -> m.onBack());
        LinearLayout.LayoutParams lpBk = new LinearLayout.LayoutParams(Ui.dp(36), Ui.dp(36));
        lpBk.rightMargin = Ui.dp(8);
        row.addView(btnBack, lpBk);

        btnRefresh = makeCircleBtn(Icons.REPEAT, v -> m.refreshCurrentPage());
        LinearLayout.LayoutParams lpRf = new LinearLayout.LayoutParams(Ui.dp(36), Ui.dp(36));
        lpRf.rightMargin = Ui.dp(12);
        row.addView(btnRefresh, lpRf);

        titleView = Ui.text(m, "", 17f, Ui.heavy, Ui.text());
        titleView.setLetterSpacing(-0.02f);
        row.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void addSearchPill(MainActivity m) {
        searchPill = new LinearLayout(m);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(Ui.dp(10), 0, Ui.dp(8), 0);
        int pillW = Math.round(Ui.clamp(Ui.screenW * 0.20f, Ui.dpf(180), Ui.dpf(260)));
        LinearLayout.LayoutParams lpSearch = new LinearLayout.LayoutParams(pillW, Ui.dp(34));
        lpSearch.rightMargin = Ui.dp(8);
        row.addView(searchPill, lpSearch);

        Icons.IconView sIcon = new Icons.IconView(m, Icons.SEARCH, 15, Ui.text2());
        LinearLayout.LayoutParams lpSi = new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20));
        lpSi.rightMargin = Ui.dp(6);
        searchPill.addView(sIcon, lpSi);
    }

    private void addSearchInput(MainActivity m) {
        searchInput = new EditText(m);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchInput.setHint(R.string.search);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        searchInput.setTypeface(Ui.medium);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(0, 0, 0, 0);
        searchInput.setGravity(Gravity.CENTER_VERTICAL);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                String q = e == null ? "" : e.toString();
                btnClear.setVisibility(q.isEmpty() ? GONE : VISIBLE);
                if (!suppressQuery) m.onDesktopSearchQuery(q, false);
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                m.onDesktopSearchQuery(searchInput.getText().toString(), true);
                hideIme();
                return true;
            }
            return false;
        });
        searchPill.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
    }

    private void addClearButton(MainActivity m) {
        btnClear = new TextView(m);
        btnClear.setText("×");
        btnClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnClear.setGravity(Gravity.CENTER);
        btnClear.setVisibility(GONE);
        btnClear.setOnClickListener(v -> {
            clearSearch();
            m.onExitSearch();
        });
        searchPill.addView(btnClear, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
    }

    private void addActionsPill(MainActivity m) {
        actionsPill = new LinearLayout(m);
        actionsPill.setOrientation(LinearLayout.HORIZONTAL);
        actionsPill.setGravity(Gravity.CENTER_VERTICAL);
        actionsPill.setPadding(Ui.dp(5), 0, Ui.dp(5), 0);
        row.addView(actionsPill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(36)));
    }

    private Icons.IconView makeCircleBtn(int icon, OnClickListener click) {
        Icons.IconView v = new Icons.IconView(m, icon, 17, Ui.text());
        v.setOnClickListener(click);
        Ui.press(v, 0.90f);
        return v;
    }

    private void rebuildActionButtons() {
        actionsPill.removeAllViews();
        sourceBtn = new Icons.IconView(m, currentSourceIcon, 18, Ui.text());
        sourceBtn.setOnClickListener(v -> m.onHeaderButton(currentSourceIcon, anchorOf(actionsPill)));
        Ui.press(sourceBtn, 0.9f);
        actionsPill.addView(sourceBtn, new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(30)));

        profileBtn = new Icons.IconView(m, Icons.PROFILE, 19, Ui.text());
        profileBtn.setOnClickListener(v -> m.onHeaderButton(Icons.PROFILE, anchorOf(actionsPill)));
        Ui.press(profileBtn, 0.9f);
        actionsPill.addView(profileBtn, new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(30)));
    }

    private static RectF anchorOf(View v) {
        float[] o = Glass.abs(v);
        return new RectF(o[0], o[1], o[0] + v.getWidth(), o[1] + v.getHeight());
    }

    static int preferredHeight() {
        return Math.max(Ui.statusInset, Ui.captionInset) + Ui.dp(58);
    }

    void configure(String title, boolean canBack, int sourceIcon) {
        titleView.setText(title == null ? "" : title);
        btnBack.setEnabled(canBack);
        btnBack.setAlpha(canBack ? 1f : 0.34f);
        if (sourceIcon != 0 && sourceIcon != currentSourceIcon) {
            currentSourceIcon = sourceIcon;
            rebuildActionButtons();
        }
    }

    void setSidebarOpen(boolean open) {
        btnOpenSidebar.setVisibility(open ? GONE : VISIBLE);
    }

    void focusSearch() {
        searchInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) post(() -> imm.showSoftInput(searchInput, 0));
    }

    void setSearchText(String q) {
        suppressQuery = true;
        searchInput.setText(q == null ? "" : q);
        if (q != null) searchInput.setSelection(q.length());
        suppressQuery = false;
    }

    void clearSearch() {
        suppressQuery = true;
        searchInput.setText("");
        btnClear.setVisibility(GONE);
        suppressQuery = false;
        hideIme();
    }

    private void hideIme() {
        InputMethodManager imm = (InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        searchInput.clearFocus();
    }

    void refreshStyle() {
        int bg = Ui.bg();
        setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.alpha(bg, 0.94f), Ui.alpha(bg, 0.78f), Ui.alpha(bg, 0f)}));
        int fill = Ui.barTint();
        int stroke = Ui.dark ? 0x24FFFFFF : 0x18000000;
        styleSurface(btnOpenSidebar, fill, stroke, 100f);
        styleSurface(btnBack, fill, stroke, 100f);
        styleSurface(btnRefresh, fill, stroke, 100f);
        styleSurface(searchPill, fill, stroke, 100f);
        styleSurface(actionsPill, fill, stroke, 100f);
        titleView.setTextColor(Ui.text());
        searchInput.setTextColor(Ui.text());
        searchInput.setHintTextColor(Ui.text2());
        btnClear.setTextColor(Ui.text2());
        btnClear.setBackground(Ui.round(Ui.dark ? 0x1FFFFFFF : 0x12000000, 100f));
        int searchW = Math.round(Ui.clamp(Ui.screenW * 0.20f, Ui.dpf(180), Ui.dpf(260)));
        if (searchPill.getLayoutParams() != null) {
            searchPill.getLayoutParams().width = searchW;
            searchPill.requestLayout();
        }
    }

    private static void styleSurface(View v, int fill, int stroke, float radDp) {
        GradientDrawable gd = Ui.round(fill, radDp);
        gd.setStroke(Math.max(1, Ui.dp(0.8f)), stroke);
        v.setBackground(gd);
        v.setElevation(Ui.dpf(3));
        v.setOnHoverListener((view, ev) -> {
            if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) {
                gd.setColor(Ui.mix(fill, Ui.dark ? Color.WHITE : Color.BLACK, 0.08f));
            } else if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                gd.setColor(fill);
            }
            return false;
        });
    }
}
