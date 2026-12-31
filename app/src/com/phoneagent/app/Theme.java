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

/** Minimalist iOS & Miuix skin engine with Light / Dark support. */
public final class Theme {
    public static final String IOS = "iOS";
    public static final String MIUIX = "Miuix";

    public int bg, card, cardSoft, text1, text2, text3, accent, divider;
    public float radiusCard, radiusPill;
    public String style = IOS;
    public boolean dark;

    private Theme() {}

    public static Theme get(Context ctx) {
        SharedPreferences p = ctx.getApplicationContext().getSharedPreferences("pa_ui", Context.MODE_PRIVATE);
        String s = p.getString("style", IOS);
        boolean dark = p.getBoolean("dark", false);
        Theme t = new Theme();
        t.style = s;
        t.dark = dark;

        if (MIUIX.equals(s)) {
            t.dark = dark;
            t.bg = dark ? 0xFF111113 : 0xFFF5F5F7;
            t.card = dark ? 0xFF242427 : 0xFFFFFFFF;
            t.cardSoft = dark ? 0xFF2E2E33 : 0xFFF2F2F5;
            t.text1 = dark ? 0xFFF5F5F7 : 0xFF1C1C1E;
            t.text2 = dark ? 0xFFC7C7CC : 0xFF4B4B52;
            t.text3 = dark ? 0xFF8E8E93 : 0xFF8E8E93;
            t.accent = dark ? 0xFFFF784A : 0xFFFF6900; // Miuix / HyperOS signature orange
            t.divider = dark ? 0xFF35353B : 0xFFEBEBEF;
            t.radiusCard = 26f;      // Miuix big squircle radius
            t.radiusPill = 999f;
        } else {
            // iOS Human Interface Guidelines palette
            t.bg = dark ? 0xFF000000 : 0xFFF2F2F7;
            t.card = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
            t.cardSoft = dark ? 0xFF2C2C2E : 0xFFE5E5EA;
            t.text1 = dark ? 0xFFFFFFFF : 0xFF000000;
            t.text2 = dark ? 0xFFD1D1D6 : 0xFF3C3C43;
            t.text3 = dark ? 0xFF98989F : 0xFF8A8A8E;
            t.accent = dark ? 0xFF0A84FF : 0xFF007AFF; // iOS System Blue
            t.divider = dark ? 0xFF38383A : 0xFFE5E5EA;
            t.radiusCard = 16f;
            t.radiusPill = 999f;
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
        return round(c, card, radiusCard);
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
        t.setLineSpacing(dp(c, 2), 1.15f);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** iOS / Miuix style pill button */
    public TextView pillButton(Context c, String text, int bgColor, int textColor) {
        TextView b = label(c, text, 13, textColor, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), dp(c, 11), dp(c, 16), dp(c, 11));
        b.setBackground(pillBg(c, bgColor));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    public EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(text3);
        e.setTextColor(text1);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setBackground(round(c, cardSoft, style.equals(MIUIX) ? 16 : 12));
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        return e;
    }
}
