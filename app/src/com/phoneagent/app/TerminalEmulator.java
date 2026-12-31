package com.phoneagent.app;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Lightweight VT100/xterm screen emulator tailored for Claude Code TUI rendering. */
public class TerminalEmulator {
    public static class Cell {
        public char ch;
        public int fg;
        public int bg;
        public boolean bold;
        public boolean wideCont; // continuation half of wide char

        public void clear(int bgColor) {
            ch = ' ';
            fg = -1;
            bg = -1;
            bold = false;
            wideCont = false;
        }
    }

    public int rows;
    public int cols;
    public Cell[][] grid;
    public final List<Cell[]> scrollback = new ArrayList<>();
    private static final int MAX_SCROLLBACK = 4000;

    public int cx = 0, cy = 0;
    public int scrollTop = 0, scrollBottom;
    public int fg = -1, bg = -1;
    public boolean bold = false;

    // Parser state
    private final StringBuilder seq = new StringBuilder();
    private boolean inEsc = false;
    private boolean inCsi = false;
    private boolean inOsc = false;

    public TerminalEmulator(int rows, int cols) {
        init(rows, cols);
    }

    private void init(int rows, int cols) {
        this.rows = rows;
        this.cols = cols;
        this.scrollBottom = rows - 1;
        this.scrollTop = 0;
        this.cx = 0; this.cy = 0;
        this.grid = new Cell[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                grid[r][c] = new Cell();
                grid[r][c].clear(-1);
            }
        }
    }

    /** Resize screen grid, keeping scrollback intact (Claude TUI reflows on SIGWINCH). */
    public synchronized void resize(int newRows, int newCols) {
        if (newRows == rows && newCols == cols) return;
        if (newRows < 4) newRows = 4;
        if (newCols < 20) newCols = 20;
        Cell[][] ng = new Cell[newRows][newCols];
        for (int r = 0; r < newRows; r++) {
            for (int c = 0; c < newCols; c++) { ng[r][c] = new Cell(); ng[r][c].clear(-1); }
        }
        int keepRows = Math.min(rows, newRows);
        int keepCols = Math.min(cols, newCols);
        for (int r = 0; r < keepRows; r++) {
            for (int c = 0; c < keepCols; c++) {
                ng[r][c].ch = grid[r][c].ch; ng[r][c].fg = grid[r][c].fg;
                ng[r][c].bg = grid[r][c].bg; ng[r][c].bold = grid[r][c].bold;
                ng[r][c].wideCont = grid[r][c].wideCont;
            }
        }
        this.rows = newRows;
        this.cols = newCols;
        this.grid = ng;
        this.scrollBottom = newRows - 1;
        this.scrollTop = 0;
        if (cy >= newRows) cy = newRows - 1;
        if (cx >= newCols) cx = newCols - 1;
    }

    public synchronized void feed(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            processChar(ch);
        }
    }

    public synchronized void resetScreen() {
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < cols; c++) grid[r][c].clear(-1);
        cx = cy = 0;
        fg = bg = -1;
        bold = false;
        scrollTop = 0;
        scrollBottom = rows - 1;
    }

    private void processChar(char ch) {
        if (inOsc) {
            if (ch == '\u0007' || ch == '\u001b') inOsc = false;
            return;
        }
        if (inCsi) {
            seq.append(ch);
            if ((ch >= '@' && ch <= '~')) {
                handleCsi(seq.substring(0, seq.length() - 1), ch);
                inCsi = false;
                seq.setLength(0);
            }
            return;
        }
        if (inEsc) {
            inEsc = false;
            if (ch == '[') { inCsi = true; seq.setLength(0); return; }
            if (ch == ']') { inOsc = true; return; }
            if (ch == '7' || ch == '8') return; // save/restore cursor (ignore simplified)
            if (ch == 'c') { resetScreen(); return; }
            return;
        }
        if (ch == '\u001b') { inEsc = true; return; }
        if (ch == '\r') { cx = 0; return; }
        if (ch == '\n') { newline(); return; }
        if (ch == '\b') { if (cx > 0) cx--; return; }
        if (ch == '\t') { cx = Math.min(cols - 1, ((cx / 8) + 1) * 8); return; }
        if (ch == '\u0007') return; // bell
        if (ch < 32) return;

        putChar(ch);
    }

    private void newline() {
        if (cy == scrollBottom) {
            scrollUpRegion();
        } else if (cy < rows - 1) {
            cy++;
        }
    }

    private void scrollUpRegion() {
        // push top line of scroll region to scrollback if top of screen
        if (scrollTop == 0) {
            Cell[] top = new Cell[cols];
            for (int c = 0; c < cols; c++) {
                top[c] = new Cell();
                top[c].ch = grid[0][c].ch;
                top[c].fg = grid[0][c].fg;
                top[c].bg = grid[0][c].bg;
                top[c].bold = grid[0][c].bold;
                top[c].wideCont = grid[0][c].wideCont;
            }
            scrollback.add(top);
            if (scrollback.size() > MAX_SCROLLBACK) scrollback.remove(0);
        }
        for (int r = scrollTop; r < scrollBottom; r++) {
            for (int c = 0; c < cols; c++) {
                grid[r][c].ch = grid[r + 1][c].ch;
                grid[r][c].fg = grid[r + 1][c].fg;
                grid[r][c].bg = grid[r + 1][c].bg;
                grid[r][c].bold = grid[r + 1][c].bold;
                grid[r][c].wideCont = grid[r + 1][c].wideCont;
            }
        }
        for (int c = 0; c < cols; c++) grid[scrollBottom][c].clear(-1);
    }

    private static boolean isWide(char ch) {
        int c = ch;
        return (c >= 0x1100 && c <= 0x115F) || (c >= 0x2E80 && c <= 0xA4CF) ||
               (c >= 0xAC00 && c <= 0xD7A3) || (c >= 0xF900 && c <= 0xFAFF) ||
               (c >= 0xFE30 && c <= 0xFE4F) || (c >= 0xFF00 && c <= 0xFF60) ||
               (c >= 0xFFE0 && c <= 0xFFE6) || (c >= 0x4E00 && c <= 0x9FFF) ||
               (c >= 0x3000 && c <= 0x303E) || c == 0x26 || (c >= 0x2728 && c <= 0x27BF) ||
               (c >= 0x1F300 && c <= 0x1FAFF);
    }

    private void putChar(char ch) {
        // Handle supplementary Unicode via surrogate pairs? For simplicity convert codePoint
        boolean wide = isWide(ch);
        if (wide && cx + 1 >= cols) {
            newline();
            cx = 0;
        }
        if (cx < 0) cx = 0;
        if (cy < 0) cy = 0;
        if (cy >= rows) cy = rows - 1;

        grid[cy][cx].ch = ch;
        grid[cy][cx].fg = fg;
        grid[cy][cx].bg = bg;
        grid[cy][cx].bold = bold;
        grid[cy][cx].wideCont = false;

        if (wide) {
            grid[cy][cx + 1].ch = 0;
            grid[cy][cx + 1].wideCont = true;
            grid[cy][cx + 1].bg = bg;
            cx += 2;
        } else {
            cx += 1;
        }
        if (cx >= cols) {
            cx = 0;
            newline();
        }
    }

    private void handleCsi(String params, char cmd) {
        switch (cmd) {
            case 'A': { int n = num(params, 1); cy = Math.max(scrollTop, cy - n); return; }
            case 'B': { int n = num(params, 1); cy = Math.min(scrollBottom, cy + n); return; }
            case 'C': { int n = num(params, 1); cx = Math.min(cols - 1, cx + n); return; }
            case 'D': { int n = num(params, 1); cx = Math.max(0, cx - n); return; }
            case 'E': { int n = num(params, 1); cx = 0; cy = Math.min(rows - 1, cy + n); return; }
            case 'F': { int n = num(params, 1); cx = 0; cy = Math.max(0, cy - n); return; }
            case 'G':
            case '`': { cx = Math.max(0, Math.min(cols - 1, num(params, 1) - 1)); return; }
            case 'd': { cy = Math.max(0, Math.min(rows - 1, num(params, 1) - 1)); return; }
            case 'H':
            case 'f': {
                String[] parts = params.split(";");
                int r = 1, c = 1;
                try { if (parts.length > 0 && !parts[0].isEmpty()) r = Integer.parseInt(parts[0].trim()); } catch (Exception ignored) {}
                try { if (parts.length > 1 && !parts[1].isEmpty()) c = Integer.parseInt(parts[1].trim()); } catch (Exception ignored) {}
                cy = Math.max(0, Math.min(rows - 1, r - 1));
                cx = Math.max(0, Math.min(cols - 1, c - 1));
                return;
            }
            case 'J': {
                int m = num(params, 0);
                if (m == 2 || m == 3) {
                    for (int r = 0; r < rows; r++)
                        for (int c = 0; c < cols; c++) grid[r][c].clear(-1);
                    if (m == 2) { /* some TUIs expect cursor unchanged or home */ }
                } else if (m == 0) {
                    for (int c = cx; c < cols; c++) grid[cy][c].clear(-1);
                    for (int r = cy + 1; r < rows; r++)
                        for (int c = 0; c < cols; c++) grid[r][c].clear(-1);
                }
                return;
            }
            case 'K': {
                int m = num(params, 0);
                if (m == 0) {
                    for (int c = cx; c < cols; c++) grid[cy][c].clear(-1);
                } else if (m == 1) {
                    for (int c = 0; c <= Math.min(cols - 1, cx); c++) grid[cy][c].clear(-1);
                } else if (m == 2) {
                    for (int c = 0; c < cols; c++) grid[cy][c].clear(-1);
                }
                return;
            }
            case 'X': { // erase characters
                int n = num(params, 1);
                for (int c = cx; c < Math.min(cols, cx + n); c++) grid[cy][c].clear(-1);
                return;
            }
            case 'S': { // scroll up N
                int n = num(params, 1);
                for (int i = 0; i < n; i++) scrollUpRegion();
                return;
            }
            case 'r': { // set scroll region
                String[] parts = params.split(";");
                int t = 1, b = rows;
                try { if (parts.length > 0 && !parts[0].isEmpty()) t = Integer.parseInt(parts[0]); } catch (Exception ignored) {}
                try { if (parts.length > 1 && !parts[1].isEmpty()) b = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
                scrollTop = Math.max(0, Math.min(rows - 1, t - 1));
                scrollBottom = Math.max(scrollTop, Math.min(rows - 1, b - 1));
                cx = 0; cy = scrollTop;
                return;
            }
            case 'h':
            case 'l': {
                // Support alternate screen buffer '1049'/'47'/'1047' minimally (clear screen on switch)
                if (params.equals("?1049") || params.equals("?1047") || params.equals("?47")) {
                    for (int r = 0; r < rows; r++)
                        for (int c = 0; c < cols; c++) grid[r][c].clear(-1);
                    if (cmd == 'h') { cx = 0; cy = 0; }
                }
                return;
            }
            case 'm': handleSgr(params); return;
            default: return;
        }
    }

    private int num(String s, int def) {
        String clean = s.replace("?", "").trim();
        if (clean.isEmpty()) return def;
        try { return Integer.parseInt(clean.split(";")[0]); } catch (Exception e) { return def; }
    }

    private void handleSgr(String params) {
        if (params.isEmpty()) { fg = -1; bg = -1; bold = false; return; }
        String[] parts = params.split(";");
        for (int i = 0; i < parts.length; i++) {
            int v;
            try { v = Integer.parseInt(parts[i].trim()); } catch (Exception e) { v = 0; }
            switch (v) {
                case 0: fg = -1; bg = -1; bold = false; break;
                case 1: bold = true; break;
                case 22: bold = false; break;
                case 39: fg = -1; break;
                case 49: bg = -1; break;
                default:
                    if (v >= 30 && v <= 37) fg = palette(v - 30, false);
                    else if (v >= 90 && v <= 97) fg = palette(v - 90, true);
                    else if (v >= 40 && v <= 47) bg = palette(v - 40, false);
                    else if (v >= 100 && v <= 107) bg = palette(v - 100, true);
                    else if ((v == 38 || v == 48) && i + 1 < parts.length) {
                        int mode;
                        try { mode = Integer.parseInt(parts[i + 1].trim()); } catch (Exception e) { mode = 0; }
                        if (mode == 5 && i + 2 < parts.length) {
                            try {
                                int idx = Integer.parseInt(parts[i + 2].trim());
                                if (v == 38) fg = ansi256(idx); else bg = ansi256(idx);
                            } catch (Exception ignored) {}
                            i += 2;
                        } else if (mode == 2 && i + 4 < parts.length) {
                            try {
                                int r = Integer.parseInt(parts[i + 2].trim());
                                int g = Integer.parseInt(parts[i + 3].trim());
                                int b = Integer.parseInt(parts[i + 4].trim());
                                int col = 0xFF000000 | (r << 16) | (g << 8) | b;
                                if (v == 38) fg = col; else bg = col;
                            } catch (Exception ignored) {}
                            i += 4;
                        }
                    }
                    break;
            }
        }
    }

    private int palette(int idx, boolean bright) {
        int[] normal = {0xFF1E1E1E, 0xFFCD3131, 0xFF0DBC79, 0xFFE5E510, 0xFF2472C8, 0xFFBC3FBC, 0xFF11A8CD, 0xFFE5E5E5};
        int[] high = {0xFF666666, 0xFFF14C4C, 0xFF23D18B, 0xFFF5F543, 0xFF3B8EEA, 0xFFD670D6, 0xFF29B8DB, 0xFFFFFFFF};
        return bright ? high[idx & 7] : normal[idx & 7];
    }

    public static int ansi256(int idx) {
        if (idx < 16) {
            int[] base = {0xFF1E1E1E, 0xFFCD3131, 0xFF0DBC79, 0xFFE5E510, 0xFF2472C8, 0xFFBC3FBC, 0xFF11A8CD, 0xFFE5E5E5,
                          0xFF666666, 0xFFF14C4C, 0xFF23D18B, 0xFFF5F543, 0xFF3B8EEA, 0xFFD670D6, 0xFF29B8DB, 0xFFFFFFFF};
            return base[idx];
        }
        if (idx < 232) {
            int c = idx - 16;
            int r = c / 36, g = (c % 36) / 6, b = c % 6;
            int rv = r == 0 ? 0 : 55 + r * 40;
            int gv = g == 0 ? 0 : 55 + g * 40;
            int bv = b == 0 ? 0 : 55 + b * 40;
            return 0xFF000000 | (rv << 16) | (gv << 8) | bv;
        }
        int g = 8 + (idx - 232) * 10;
        return 0xFF000000 | (g << 16) | (g << 8) | g;
    }

    public String plainTail(int maxLines) {
        StringBuilder sb = new StringBuilder();
        int nonEmptySeen = 0;
        for (int r = rows - 1; r >= 0; r--) {
            StringBuilder line = new StringBuilder();
            for (int c = 0; c < cols; c++) {
                if (!grid[r][c].wideCont) line.append(grid[r][c].ch == 0 ? ' ' : grid[r][c].ch);
            }
            String l = line.toString().replaceAll("\\s+$", "");
            if (l.trim().isEmpty()) continue;
            sb.insert(0, l.trim() + "\n");
            if (++nonEmptySeen >= maxLines) break;
        }
        return sb.toString().trim();
    }
}
