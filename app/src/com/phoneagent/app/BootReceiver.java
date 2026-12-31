package com.phoneagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restores root bridge environment on boot if user enabled environment before. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String act = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(act)) {
            new Thread(() -> {
                try { Thread.sleep(8000); } catch (Exception ignored) {}
                if (RootBridge.hasRoot() && RootBridge.isInitialized()) {
                    RootBridge.ensurePatermCore(context);
                }
            }).start();
        }
    }
}
