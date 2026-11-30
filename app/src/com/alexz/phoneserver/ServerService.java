package com.alexz.phoneserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/** Keeps the Phone server alive with a foreground notification and a wake lock. */
public class ServerService extends Service {

    private static final String TAG = "PhoneServer";
    private static final String CHANNEL = "phoneserver";
    private static final int NOTIFICATION_ID = 1;

    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ControlReceiver.ACTION_STOP.equals(intent.getAction())) {
            stopServer();
            return START_NOT_STICKY;
        }

        acquireWakeLock();
        // startForeground must be called immediately after startForegroundService;
        // the actual process launch runs off the main thread.
        startForeground(NOTIFICATION_ID, notification("Запуск OpenCode", "Подготовка сервера"));

        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!ServerController.isRunning(getApplicationContext())) {
                    ServerController.Result result = ServerController.start(getApplicationContext());
                    if (!result.ok) {
                        Log.e(TAG, "service start failed: " + result.message);
                        stopServer();
                        return;
                    }
                }
                startForeground(NOTIFICATION_ID, notification("OpenCode работает", "0.0.0.0:4096"));
                watchProcess();
            }
        }, "phone-server-start").start();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void watchProcess() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ServerController.waitForExit(getApplicationContext());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                Log.i(TAG, "server process exited");
                stopForeground(true);
                stopSelf();
                releaseWakeLock();
            }
        }, "phone-server-watch").start();
    }

    private void stopServer() {
        ServerController.stop(getApplicationContext());
        releaseWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            return;
        }
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneServer::server");
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "OpenCode server", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private Notification notification(String title, String text) {
        Intent stop = new Intent(this, ControlReceiver.class).setAction(ControlReceiver.ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getBroadcast(
                this, 0, stop, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(R.drawable.ic_server)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setColor(Ui.ACCENT)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Остановить", stopIntent)
                .setContentIntent(stopIntent)
                .build();
    }

    static void start(Context c) {
        Intent intent = new Intent(c, ServerService.class).setAction(ControlReceiver.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.startForegroundService(intent);
        } else {
            c.startService(intent);
        }
    }

    static void stop(Context c) {
        Intent intent = new Intent(c, ServerService.class).setAction(ControlReceiver.ACTION_STOP);
        c.stopService(intent);
    }
}
