package com.termux.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Receives the {@code com.termux.app.reload_style} broadcast that
 * {@code termux-setup-storage} sends. TermuxActivity only listens while the
 * terminal is visible; the agent can run the same command from Kilux, so this
 * receiver launches the permission/symlink activity instead.
 */
public class KiluxStorageReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !"storage".equals(intent.getStringExtra("com.termux.app.reload_style"))) {
            return;
        }
        Intent setup = new Intent(context, KiluxStorageSetupActivity.class);
        setup.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(setup);
        } catch (Exception ignored) {
            // Background activity starts can be blocked; the command still exits 0.
        }
    }
}
