package com.phoneagent.app;

import android.inputmethodservice.InputMethodService;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Invisible IME used only to commit exact Unicode text (Chinese, Emoji, newlines)
 * into the currently focused field without showing any keyboard UI.
 */
public class PhoneImeService extends InputMethodService {
    public static volatile PhoneImeService activeInstance;
    public static final AtomicReference<String> pendingText = new AtomicReference<>(null);
    public static final AtomicReference<Boolean> lastCommitOk = new AtomicReference<>(null);

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        super.onDestroy();
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        return false; // never show keyboard view
    }

    @Override
    public View onCreateInputView() {
        View v = new View(this);
        v.setMinimumHeight(1);
        return v;
    }

    @Override
    public void onStartInputView(android.view.inputmethod.EditorInfo attribute, boolean restarting) {
        super.onStartInputView(attribute, restarting);
        requestHideSelf(0);
        tryFlush();
    }

    @Override
    public void onStartInput(android.view.inputmethod.EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        requestHideSelf(0);
        tryFlush();
    }

    public boolean commitNow(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return false;
        try {
            ic.finishComposingText();
            boolean ok = ic.commitText(text, 1);
            lastCommitOk.set(ok);
            return ok;
        } catch (Exception e) {
            lastCommitOk.set(false);
            return false;
        }
    }

    private void tryFlush() {
        String s = pendingText.getAndSet(null);
        if (s != null) {
            boolean ok = commitNow(s);
            if (!ok) pendingText.set(s);
        }
    }
}
