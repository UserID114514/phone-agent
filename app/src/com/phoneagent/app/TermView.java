package com.phoneagent.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** Draws TerminalEmulator grid cleanly with CJK support, bold colors, cursor, and touch scrolling. */
public class TermView extends View {
    public TerminalEmulator term;
    private final Paint bgPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float charWidth = 8f;
    private float lineHeight = 20f;
    private float baselineOffset = 16f;
    private float fontSp = 11f;
    public int bgColor = 0xFF0D0F14;
    public int defaultFg = 0xFFE6E8EE;
    private int scrollLinesOffset = 0; // 0 = pinned to bottom (live cursor)
    private float lastTouchY;
    private boolean dragging = false;
    private OnInteractionListener listener;

    public interface OnInteractionListener {
        void onTouchBackToTerminal();
        void onUserScroll();
        void onResized(int rows, int cols);
    }

    public TermView(Context c, TerminalEmulator term) {
        super(c);
        this.term = term;
        setBackgroundColor(bgColor);
        textPaint.setTypeface(Typeface.MONOSPACE);
        updateFontMetrics(fontSp * getResources().getDisplayMetrics().scaledDensity);
    }

    public void setFontSizeSp(float sp) {
        fontSp = sp;
        if (getWidth() > 0 && term != null) {
            fitToView();
        } else {
            updateFontMetrics(sp * getResources().getDisplayMetrics().scaledDensity);
        }
        invalidate();
    }

    public float getFontSizeSp() { return fontSp; }

    private void updateFontMetrics(float pxSize) {
        textPaint.setTextSize(pxSize);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        lineHeight = (float) Math.ceil(fm.descent - fm.ascent + 2);
        baselineOffset = -fm.ascent;
        charWidth = textPaint.measureText("M");
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && term != null) {
            fitToView();
            if (listener != null) listener.onResized(term.rows, term.cols);
        }
    }

    /** Fit grid columns/rows into view size using current fontSp (scaled) as base. */
    private void fitToView() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || term == null) return;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        float px = Math.max(8f, fontSp) * scaled;
        updateFontMetrics(px);
        // Keep natural monospace metrics: cols/rows are determined by how many glyphs actually fit.
        // Measure a representative ASCII glyph but also account for CJK glyph advance (2 columns).
        float mw = textPaint.measureText("M");
        float cjkW = textPaint.measureText("中") / 2f;
        float cellW = Math.max(mw, cjkW);
        charWidth = Math.max(1f, cellW);
        int cols = Math.max(20, (int) Math.floor(w / charWidth));
        int rows = Math.max(8, (int) Math.floor(h / lineHeight));
        if (cols != term.cols || rows != term.rows) {
            term.resize(rows, cols);
        }
        // Never stretch cells: keep natural glyph width; only center the grid horizontally with side padding.
        // (Leave lineHeight as computed by font metrics.)
        invalidate();
    }

    public float getCharWidthPx() { return charWidth; }
    public float getLineHeightPx() { return lineHeight; }

    public void setOnInteractionListener(OnInteractionListener l) { this.listener = l; }

    public void setColors(int bg, int fg) {
        this.bgColor = bg;
        this.defaultFg = fg;
        setBackgroundColor(bg);
        invalidate();
    }

    public void snapToBottom() {
        scrollLinesOffset = 0;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (term == null) return;
        bgPaint.setColor(bgColor);
        canvas.drawRect(0, 0, getWidth(), getHeight(), bgPaint);

        int totalRows = term.scrollback.size() + term.rows;
        int maxOffset = Math.max(0, term.scrollback.size());
        if (scrollLinesOffset > maxOffset) scrollLinesOffset = maxOffset;
        if (scrollLinesOffset < 0) scrollLinesOffset = 0;

        // Compute visible start row in virtual coordinate [0..totalRows)
        // When offset=0, visible window is the terminal screen [scrollback.size(), totalRows)
        int visibleFirstRow = term.scrollback.size() - scrollLinesOffset;

        for (int vr = 0; vr < term.rows; vr++) {
            int absRow = visibleFirstRow + vr;
            float top = vr * lineHeight;
            float baseline = top + baselineOffset;
            CellIter it = new CellIter(absRow);
            float x = 0f;
            while (x < getWidth()) {
                CellSnap cell = it.next();
                if (cell == null) break;
                if (cell.ch == ' ' && cell.bg == -1) { x += charWidth; continue; }
                if (cell.bg != -1) {
                    bgPaint.setColor(cell.bg);
                    canvas.drawRect(x, top, x + (cell.wide ? charWidth * 2 : charWidth), top + lineHeight, bgPaint);
                }
                if (cell.ch != 0 && cell.ch != ' ') {
                    textPaint.setColor(cell.fg != -1 ? cell.fg : defaultFg);
                    textPaint.setTypeface(cell.bold ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
                    canvas.drawText(String.valueOf(cell.ch), x, baseline, textPaint);
                }
                x += cell.wide ? charWidth * 2 : charWidth;
            }
        }

        // Draw cursor block (only when pinned to bottom)
        if (scrollLinesOffset == 0 && term.cy >= 0 && term.cy < term.rows) {
            float cxp = term.cx * charWidth;
            float cyp = term.cy * lineHeight;
            bgPaint.setColor(0x66FFFFFF);
            canvas.drawRect(cxp, cyp, cxp + charWidth, cyp + lineHeight, bgPaint);
        }
    }

    private static class CellSnap {
        char ch; int fg; int bg; boolean bold; boolean wide;
    }

    private class CellIter {
        final int absRow;
        int col = 0;
        CellIter(int absRow) { this.absRow = absRow; }

        CellSnap next() {
            while (col < term.cols) {
                int c = col++;
                TerminalEmulator.Cell cell;
                if (absRow < 0) return null;
                if (absRow < term.scrollback.size()) {
                    TerminalEmulator.Cell[] line = term.scrollback.get(absRow);
                    if (c >= line.length) return null;
                    cell = line[c];
                } else {
                    int r = absRow - term.scrollback.size();
                    if (r >= term.rows || c >= term.cols) return null;
                    cell = term.grid[r][c];
                }
                if (cell.wideCont) continue;
                CellSnap s = new CellSnap();
                s.ch = cell.ch;
                s.fg = cell.fg;
                s.bg = cell.bg;
                s.bold = cell.bold;
                s.wide = cell.ch != 0 && isWideChar(cell.ch);
                return s;
            }
            return null;
        }
    }

    private static boolean isWideChar(char ch) {
        int c = ch;
        return (c >= 0x2E80 && c <= 0xA4CF) || (c >= 0xAC00 && c <= 0xD7A3) ||
               (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0xFF00 && c <= 0xFF60) || (c >= 0x3000 && c <= 0x303E);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouchY = event.getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = event.getY() - lastTouchY;
                if (Math.abs(dy) > 8) dragging = true;
                int lines = (int) (-dy / lineHeight);
                if (lines != 0) {
                    scrollLinesOffset = Math.max(0, Math.min(term.scrollback.size(), scrollLinesOffset + lines));
                    lastTouchY = event.getY();
                    invalidate();
                    if (listener != null) listener.onUserScroll();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging && listener != null) listener.onTouchBackToTerminal();
                return true;
        }
        return super.onTouchEvent(event);
    }
}
