package com.alexz.phoneserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/** Downloads and installs an ELF update in the foreground so MIUI keeps it alive. */
public class UpdateService extends Service {

    private static final String TAG = "PhoneServer";
    private static final String CHANNEL = "phoneserver";
    private static final int NOTIFICATION_ID = 2;

    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "OpenCode server", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String explicit = intent != null ? intent.getStringExtra("version") : null;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneServer::update");
        wakeLock.acquire();
        startForeground(NOTIFICATION_ID, notification());

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String version = explicit != null ? explicit : UpdateManager.latestVersion();
                    Log.i(TAG, "update to " + version);
                    boolean changed = UpdateManager.install(getApplicationContext(), version);
                    Log.i(TAG, "update changed=" + changed);
                } catch (Exception e) {
                    Log.e(TAG, "update failed: " + e);
                } finally {
                    release();
                    stopForeground(true);
                    stopSelf();
                }
            }
        }, "phone-server-update").start();
        return START_NOT_STICKY;
    }

    private void release() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
    }

    @Override
    public void onDestroy() {
        release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification notification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.drawable.ic_server)
                .setContentTitle("Обновление OpenCode")
                .setContentText("Скачивание сервера")
                .setOngoing(true)
                .setColor(Ui.ACCENT)
                .build();
    }

    static void start(Context c, String version) {
        Intent intent = new Intent(c, UpdateService.class);
        if (version != null) {
            intent.putExtra("version", version);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.startForegroundService(intent);
        } else {
            c.startService(intent);
        }
    }
}
