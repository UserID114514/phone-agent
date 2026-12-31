package com.phoneagent.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** True design-system skins for iOS HIG and Miuix (HyperOS), each with persistent light/dark mode. */
public final class Theme {
    public static final String IOS = "iOS";
    public static final String MIUIX = "Miuix";

    public String style = IOS;
    public boolean dark = false;

    // Colors resolved per skin+mode
    public int bg, card, cardSoft, text1, text2, text3, accent, accentSoft, divider, navBg;
    public int termBg, termFg;

    // Geometry & typography
    public float cardRadius, innerRadius, buttonRadius, pageTitleSp, cardGapDp;

    private Theme() {}

    public static Theme get(Context ctx) {
        SharedPreferences p = ctx.getApplicationContext().getSharedPreferences("pa_ui", Context.MODE_PRIVATE);
        String style = p.getString("style", IOS);
        boolean dark = p.getBoolean("dark", false);
        Theme t = new Theme();
        t.style = style;
        t.dark = dark;

        if (MIUIX.equals(style)) {
            // Miuix / HyperOS design language:
            // - True HyperOS accent blue (#3482FF light / #4D8DFF dark)
            // - Extra-large squircle cards (24dp), generous 16dp spacing
            // - Floating pill Dock navigation bar
            t.bg = dark ? 0xFF000000 : 0xFFF6F6F8;
            t.card = dark ? 0xFF1E1E1E : 0xFFFFFFFF;
            t.cardSoft = dark ? 0xFF2C2C2E : 0xFFF2F2F4;
            t.text1 = dark ? 0xFFF2F2F7 : 0xFF000000;
            t.text2 = dark ? 0xFFBBBBCC : 0xFF333338;
            t.text3 = dark ? 0xFF8E8E93 : 0xFF8C8C94;
            t.accent = dark ? 0xFF4D8DFF : 0xFF3482FF;
            t.accentSoft = dark ? 0x334D8DFF : 0x1A3482FF;
            t.divider = dark ? 0xFF2E2E32 : 0xFFECECEF;
            t.navBg = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
            t.termBg = dark ? 0xFF0C0D10 : 0xFFFAFAFC;
            t.termFg = dark ? 0xFFE8E8ED : 0xFF1A1A1C;
            t.cardRadius = 24f;
            t.innerRadius = 16f;
            t.buttonRadius = 999f;
            t.pageTitleSp = 32f;
            t.cardGapDp = 14f;
        } else {
            // iOS Human Interface Guidelines:
            // - System Blue #007AFF, grouped background #F2F2F7, white inset cards with hairline dividers
            // - Standard 14dp continuous corners, flush bottom tab bar
            t.bg = dark ? 0xFF000000 : 0xFFF2F2F7;
            t.card = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
            t.cardSoft = dark ? 0xFF2C2C2E : 0xFFE9E9EE;
            t.text1 = dark ? 0xFFFFFFFF : 0xFF000000;
            t.text2 = dark ? 0xFFD1D1D6 : 0xFF3C3C43;
            t.text3 = dark ? 0xFF98989F : 0xFF8A8A8E;
            t.accent = dark ? 0xFF0A84FF : 0xFF007AFF;
            t.accentSoft = dark ? 0x332CB3FF : 0x1A007AFF;
            t.divider = dark ? 0xFF38383A : 0xFFE5E5EA;
            t.navBg = dark ? 0xF2121214 : 0xF2F9F9FB;
            t.termBg = 0xFF0E1016;
            t.termFg = 0xFFE6E8EE;
            t.cardRadius = 14f;
            t.innerRadius = 12f;
            t.buttonRadius = 12f;
            t.pageTitleSp = 34f;
            t.cardGapDp = 18f;
        }
        return t;
    }

    public static void setStyle(Context ctx, String style, boolean dark) {
        ctx.getApplicationContext().getSharedPreferences("pa_ui", Context.MODE_PRIVATE)
                .edit().putString("style", style).putBoolean("dark", dark).apply();
    }

    public int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public GradientDrawable cardBg(Context c) {
        GradientDrawable g = round(c, card, cardRadius);
        if (!dark) g.setStroke(dp(c, 0.6f), 0x0A000000);
        return g;
    }

    public GradientDrawable pillBg(Context c, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, 999));
        return g;
    }

    public TextView label(Context c, String text, float sp, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(dp(c, 2), 1.18f);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** Tactile button styled per skin */
    public TextView button(Context c, String text, boolean primary) {
        TextView b = label(c, text, 14, primary ? Color.WHITE : t_text(), true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), dp(c, 11), dp(c, 16), dp(c, 11));
        b.setBackground(round(c, primary ? accent : cardSoft, buttonRadius));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private int t_text() { return text1; }

    /** Standard switch-style row used across settings/panels (iOS green toggle vs Miuix blue pill toggle) */
    public LinearLayout switchRow(Context c, String title, String subtitle, final boolean checked, final Runnable onToggle) {
        LinearLayout row = Ui.hbox(c);
        row.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));

        LinearLayout col = Ui.vbox(c);
        col.addView(label(c, title, 15, text1, false));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = label(c, subtitle, 12, text3, false);
            sub.setPadding(0, dp(c, 2), 0, 0);
            col.addView(sub);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Draw toggle track + thumb
        android.widget.FrameLayout track = new android.widget.FrameLayout(c);
        int trackColor = checked ? (style.equals(MIUIX) ? accent : 0xFF34C759) : cardSoft;
        track.setBackground(pillBg(c, trackColor));
        int tw = dp(c, style.equals(MIUIX) ? 48 : 51);
        int th = dp(c, style.equals(MIUIX) ? 26 : 31);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(tw, th);
        row.addView(track, tlp);

        android.view.View thumb = new android.view.View(c);
        thumb.setBackground(pillBg(c, Color.WHITE));
        int pad = dp(c, 2);
        int ts = th - pad * 2;
        android.widget.FrameLayout.LayoutParams thLp = new android.widget.FrameLayout.LayoutParams(ts, ts);
        thLp.leftMargin = checked ? (tw - ts - pad) : pad;
        thLp.topMargin = pad;
        track.addView(thumb, thLp);

        row.setOnClickListener(v -> onToggle.run());
        return row;
    }

    public EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(text3);
        e.setTextColor(text1);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setBackground(round(c, cardSoft, style.equals(MIUIX) ? 16 : 12));
        e.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
        return e;
    }
}
