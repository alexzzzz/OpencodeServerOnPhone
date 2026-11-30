package com.alexz.phoneserver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Handles start/stop actions from the UI, the notification and shell tests. */
public class ControlReceiver extends BroadcastReceiver {

    public static final String ACTION_START = "com.alexz.phoneserver.START";
    public static final String ACTION_STOP = "com.alexz.phoneserver.STOP";
    public static final String ACTION_UPDATE = "com.alexz.phoneserver.UPDATE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        if (ACTION_START.equals(intent.getAction())) {
            ServerService.start(context.getApplicationContext());
        } else if (ACTION_STOP.equals(intent.getAction())) {
            ServerService.stop(context.getApplicationContext());
        } else if (ACTION_UPDATE.equals(intent.getAction())) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String explicit = intent.getStringExtra("version");
                        String latest = explicit != null ? explicit : UpdateManager.latestVersion();
                        Log.i("PhoneServer", "update to " + latest);
                        boolean changed = UpdateManager.install(context.getApplicationContext(), latest);
                        Log.i("PhoneServer", "update changed=" + changed);
                    } catch (Exception e) {
                        Log.e("PhoneServer", "update failed: " + e);
                    }
                }
            }).start();
        }
    }
}
