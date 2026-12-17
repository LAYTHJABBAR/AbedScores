package com.layth.abedscores;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Fired by AlarmManager to poll for favourite-team match updates.
 * Works while the app is closed; re-arms the next alarm when done.
 */
public class AlertReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, Intent intent) {
        final PendingResult result = goAsync();
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Alerts.checkNow(appCtx);
                } catch (Exception ignored) {
                    // Never let a failed poll kill the alarm chain.
                } finally {
                    Alerts.schedule(appCtx);
                    result.finish();
                }
            }
        }).start();
    }
}
