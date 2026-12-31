package com.phoneagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Receives IME Unicode input commits, and (for local debugging) root shell commands executed by this app's own Root permission. */
public class BridgeReceiver extends BroadcastReceiver {
    private static final String OUR_IME = "com.phoneagent.app/.PhoneImeService";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        final PendingResult pr = goAsync();

        if ("com.phoneagent.RUN_ROOT".equals(action)) {
            // Requires caller to be root/shell OR hold our signature permission, or root shell sending via app_process.
            // We additionally require a shared secret stored in App's private prefs so random apps can't use it.
            final String cmd = intent.getStringExtra("cmd");
            final String outPath = intent.getStringExtra("out");
            final String givenTok = intent.getStringExtra("token");
            String realTok = RootBridge.readChrootToken();
                    if (realTok == null) realTok = RootBridge.su("cat /data/adb/phone-agent/token 2>/dev/null", 6).out.trim();
            Thread t = new Thread(() -> {
                try {
                    if (realTok != null && realTok.equals(givenTok) && cmd != null) {
                        RootBridge.Result r = RootBridge.su(cmd, 120);
                        if (outPath != null) {
                            String quoted = RootBridge.shellQuote(r.out + "\n[rc=" + r.code + "]");
                            RootBridge.su("echo " + quoted + " > " + outPath + " && chmod 644 " + outPath, 10);
                        }
                    }
                } finally {
                    pr.finish();
                }
            });
            t.start();
            return;
        }

        if (!"com.phoneagent.IME_COMMIT".equals(action)) {
            pr.finish();
            return;
        }

        final String path = intent.getStringExtra("path");
        final String direct = intent.getStringExtra("text");
        Thread t = new Thread(() -> {
            try {
                String text = direct;
                if (text == null && path != null) {
                    RootBridge.Result r = RootBridge.su("base64 " + RootBridge.shellQuote(path), 10);
                    if (r.ok()) {
                        text = new String(android.util.Base64.decode(r.out.replaceAll("\\s", ""), android.util.Base64.DEFAULT), "UTF-8");
                    } else {
                        text = "";
                    }
                }
                if (text == null) text = "";

                String orig = RootBridge.su("settings get secure default_input_method", 8).out.trim();
                if (orig.isEmpty() || orig.equals("null")) orig = "";

                RootBridge.su("ime enable " + OUR_IME + "; ime set " + OUR_IME, 10);
                PhoneImeService.pendingText.set(text);
                PhoneImeService.lastCommitOk.set(null);

                boolean done = false;
                for (int i = 0; i < 35; i++) {
                    if (PhoneImeService.lastCommitOk.get() != null) {
                        done = Boolean.TRUE.equals(PhoneImeService.lastCommitOk.get());
                        break;
                    }
                    PhoneImeService svc = PhoneImeService.activeInstance;
                    if (svc != null) {
                        String p = PhoneImeService.pendingText.getAndSet(null);
                        if (p != null) {
                            boolean ok = svc.commitNow(p);
                            if (ok) { done = true; break; }
                            PhoneImeService.pendingText.set(p);
                        }
                    }
                    Thread.sleep(100);
                }
                Thread.sleep(done ? 300 : 100);
                if (!orig.isEmpty() && !orig.equals(OUR_IME)) {
                    RootBridge.su("ime set " + RootBridge.shellQuote(orig), 10);
                }
                RootBridge.su("touch /data/local/tmp/.pa_ime_done; chmod 644 /data/local/tmp/.pa_ime_done; rm -f /data/local/tmp/.pa_input_text.bin", 8);
            } catch (Exception e) {
                Log.e("PA-IME", "commit failed", e);
            } finally {
                pr.finish();
            }
        });
        t.start();
    }
}
