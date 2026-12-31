package com.phoneagent.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared modern dark-glass design tokens & view helpers for PhoneAgent. */
public final class Ui {
    // Palette — deep slate/indigo dark glass
    public static final int BG = 0xFF0B0D13;          // main background
    public static final int CARD = 0xFF151822;        // elevated card
    public static final int CARD_SOFT = 0xFF1C202E;   // inner surface
    public static final int STROKE = 0xFF2A3042;      // subtle border
    public static final int ACCENT = 0xFF7C6BFF;      // electric violet
    public static final int ACCENT_SOFT = 0x337C6BFF; // translucent accent
    public static final int GREEN = 0xFF34D399;
    public static final int AMBER = 0xFFFBBF24;
    public static final int RED = 0xFFF87171;
    public static final int TEXT_1 = 0xFFF8FAFC;
    public static final int TEXT_2 = 0xFFCBD5E1;
    public static final int TEXT_3 = 0xFF94A3B8;
    public static final int USER_BUBBLE = 0xFF4F46E5;

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static GradientDrawable bgPx(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public static GradientDrawable bg(Context c, int color, float radiusDp) {
        return bgPx(color, dp(c, radiusDp));
    }

    public static GradientDrawable card(Context c, int color, float radiusDp, int strokeColor) {
        GradientDrawable g = bg(c, color, radiusDp);
        if (strokeColor != 0) g.setStroke(dp(c, 1), strokeColor);
        return g;
    }

    public static GradientDrawable pill(Context c, int color, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(9999f);
        if (strokeColor != 0) g.setStroke(dp(c, 1), strokeColor);
        return g;
    }

    public static TextView text(Context c, String s, float sizeSp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setLineSpacing(dp(c, 2), 1.15f);
        return t;
    }

    public static TextView title(Context c, String s, float sizeSp) {
        TextView t = text(c, s, sizeSp, TEXT_1);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    public static Button btn(Context c, String label, int bgColor, int textColor) {
        Button b = new Button(c);
        b.setText(label);
        b.setTextSize(13);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setBackground(bg(c, bgColor, 12));
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        b.setStateListAnimator(null);
        return b;
    }

    public static EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(TEXT_3);
        e.setTextColor(TEXT_1);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setBackground(pill(c, CARD_SOFT, STROKE));
        e.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        return e;
    }

    public static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static void addMargins(LinearLayout parent, View child, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        parent.addView(child, lp);
    }

    public static void addWeight(LinearLayout row, View child, float weight, int leftMarginDp) {
        Context c = row.getContext();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (leftMarginDp > 0) lp.setMargins(dp(c, leftMarginDp), 0, 0, 0);
        row.addView(child, lp);
    }
}
