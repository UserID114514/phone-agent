package com.phoneagent.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Ensures rootd starts at boot (works alongside /data/adb/service.d/pa_rootd.sh). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String act = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(act) || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(act)) {
            new Thread(() -> {
                try { Thread.sleep(3000); } catch (Exception ignored) {}
                RootBridge.ensureRootd(context);
            }).start();
        }
    }
}
