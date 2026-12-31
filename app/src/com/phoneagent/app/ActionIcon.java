package com.phoneagent.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Self-drawn header action icons (sun/moon, float window, plus) with consistent optical size. */
public class ActionIcon extends View {
    public static final int SUN = 0, MOON = 1, FLOAT = 2, PLUS = 3, REFRESH = 4;
    private final int kind;
    private int color = 0xFF1C1C1E;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ActionIcon(Context c, int kind) {
        super(c);
        this.kind = kind;
    }

    public void setIconColor(int c) { color = c; invalidate(); }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float s = Math.min(w, h), cx = w / 2f, cy = h / 2f;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.095f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
            case SUN: {
                canvas.drawCircle(cx, cy, s * 0.19f, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    canvas.drawLine(
                        (float) (cx + Math.cos(a) * s * 0.28f), (float) (cy + Math.sin(a) * s * 0.28f),
                        (float) (cx + Math.cos(a) * s * 0.38f), (float) (cy + Math.sin(a) * s * 0.38f), p);
                }
                break;
            }
            case MOON: {
                Path moon = new Path();
                moon.addArc(new RectF(cx - s * 0.33f, cy - s * 0.33f, cx + s * 0.33f, cy + s * 0.33f), 40, 280);
                canvas.drawPath(moon, p);
                // inner cut arc to form crescent
                canvas.drawArc(new RectF(cx - s * 0.16f, cy - s * 0.44f, cx + s * 0.46f, cy + s * 0.18f), 130, 190, false, p);
                break;
            }
            case FLOAT: {
                RectF back = new RectF(cx - s * 0.34f, cy - s * 0.26f, cx + s * 0.20f, cy + s * 0.30f);
                canvas.drawRoundRect(back, s * 0.10f, s * 0.10f, p);
                RectF front = new RectF(cx - s * 0.06f, cy - s * 0.02f, cx + s * 0.36f, cy + s * 0.32f);
                p.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(front, s * 0.08f, s * 0.08f, p);
                break;
            }
            case PLUS: {
                canvas.drawLine(cx - s * 0.24f, cy, cx + s * 0.24f, cy, p);
                canvas.drawLine(cx, cy - s * 0.24f, cx, cy + s * 0.24f, p);
                break;
            }
            case REFRESH: {
                canvas.drawArc(new RectF(cx - s * 0.28f, cy - s * 0.28f, cx + s * 0.28f, cy + s * 0.28f), -60, 280, false, p);
                Path arrow = new Path();
                arrow.moveTo(cx + s * 0.14f, cy - s * 0.34f);
                arrow.lineTo(cx + s * 0.36f, cy - s * 0.22f);
                arrow.lineTo(cx + s * 0.14f, cy - s * 0.10f);
                canvas.drawPath(arrow, p);
                break;
            }
        }
    }
}
