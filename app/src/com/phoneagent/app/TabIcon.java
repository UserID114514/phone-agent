package com.phoneagent.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Crisp self-drawn vector icons for bottom navigation: terminal, history, settings. */
public class TabIcon extends View {
    public static final int TERMINAL = 0;
    public static final int HISTORY = 1;
    public static final int SETTINGS = 2;
    private final int kind;
    private int color = 0xFF94A3B8;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TabIcon(Context c, int kind) {
        super(c);
        this.kind = kind;
    }

    public void setIconColor(int c) {
        this.color = c;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float s = Math.min(w, h);
        float cx = w / 2f, cy = h / 2f;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.085f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);

        if (kind == TERMINAL) {
            // Rounded square terminal window + prompt >
            RectF r = new RectF(cx - s * 0.36f, cy - s * 0.30f, cx + s * 0.36f, cy + s * 0.30f);
            canvas.drawRoundRect(r, s * 0.12f, s * 0.12f, p);
            Path chev = new Path();
            chev.moveTo(cx - s * 0.15f, cy - s * 0.08f);
            chev.lineTo(cx - s * 0.02f, cy + s * 0.04f);
            chev.lineTo(cx - s * 0.15f, cy + s * 0.16f);
            canvas.drawPath(chev, p);
            canvas.drawLine(cx + s * 0.05f, cy + s * 0.16f, cx + s * 0.18f, cy + s * 0.16f, p);
        } else if (kind == HISTORY) {
            // Clock circle + hands
            canvas.drawCircle(cx, cy, s * 0.33f, p);
            canvas.drawLine(cx, cy, cx, cy - s * 0.20f, p);
            canvas.drawLine(cx, cy, cx + s * 0.15f, cy + s * 0.06f, p);
        } else {
            // Gear: outer ring + teeth + center hole
            canvas.drawCircle(cx, cy, s * 0.30f, p);
            canvas.drawCircle(cx, cy, s * 0.10f, p);
            p.setStrokeWidth(s * 0.10f);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 4 * i;
                float x1 = (float) (cx + Math.cos(a) * s * 0.31f);
                float y1 = (float) (cy + Math.sin(a) * s * 0.31f);
                float x2 = (float) (cx + Math.cos(a) * s * 0.40f);
                float y2 = (float) (cy + Math.sin(a) * s * 0.40f);
                canvas.drawLine(x1, y1, x2, y2, p);
            }
        }
    }
}
