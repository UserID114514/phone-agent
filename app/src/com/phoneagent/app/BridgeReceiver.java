package com.phoneagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Receives Unicode text input requests from the MCP `phone_type_text` tool and commits via hidden IME. */
public class BridgeReceiver extends BroadcastReceiver {
    private static final String OUR_IME = "com.phoneagent.app/.PhoneImeService";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!"com.phoneagent.IME_COMMIT".equals(intent.getAction())) return;
        final String path = intent.getStringExtra("path");
        final String direct = intent.getStringExtra("text");
        final PendingResult pr = goAsync();

        Thread t = new Thread(() -> {
            try {
                String text = direct;
                if (text == null && path != null) {
                    // Read via root `su cat` to bypass SELinux /data/local/tmp access restrictions
                    RootBridge.Result r = RootBridge.su("cat " + RootBridge.shellQuote(path), 8);
                    text = r.ok() ? r.out : "";
                }
                if (text == null) text = "";

                String orig = RootBridge.su("settings get secure default_input_method", 8).out.trim();
                if (orig.isEmpty() || orig.equals("null")) orig = "";

                RootBridge.su("ime enable " + OUR_IME + "; ime set " + OUR_IME, 10);
                PhoneImeService.pendingText.set(text);
                PhoneImeService.lastCommitOk.set(null);

                boolean done = false;
                for (int i = 0; i < 30; i++) {
                    if (PhoneImeService.lastCommitOk.get() != null) {
                        done = Boolean.TRUE.equals(PhoneImeService.lastCommitOk.get());
                        break;
                    }
                    PhoneImeService svc = PhoneImeService.activeInstance;
                    if (svc != null) {
                        String p = PhoneImeService.pendingText.getAndSet(null);
                        if (p != null) {
                            if (svc.commitNow(p)) { done = true; break; }
                            PhoneImeService.pendingText.set(p);
                        }
                    }
                    Thread.sleep(100);
                }
                Thread.sleep(done ? 250 : 100);
                if (!orig.isEmpty() && !orig.equals(OUR_IME)) {
                    RootBridge.su("ime set " + RootBridge.shellQuote(orig), 10);
                }
                RootBridge.su("rm -f " + (path != null ? RootBridge.shellQuote(path) : "/dev/null"), 5);
            } catch (Exception e) {
                Log.e("PA-IME", "IME commit error", e);
            } finally {
                pr.finish();
            }
        });
        t.start();
    }
}
