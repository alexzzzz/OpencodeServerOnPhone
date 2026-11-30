package com.alexz.phoneserver;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Controls the root-owned server through the APatch daemon's command files. */
public final class ServerController {

    private static final String TAG = "PhoneServer";
    private static final String PREFS = "phoneserver";
    private static final String DEFAULT_VERSION = "2.4.3";
    private static final String PASSWORD = "opencode";

    private ServerController() {
    }

    public static final class Result {
        public final boolean ok;
        public final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    public static String activeVersion(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("active_version", DEFAULT_VERSION);
    }

    public static File bundleDir(Context c) {
        return new File(c.getFilesDir(), "server/" + activeVersion(c));
    }

    public static File elfFile(Context c) {
        return new File(bundleDir(c), "opencode");
    }

    private static File control(Context c) {
        return new File(c.getFilesDir(), "control");
    }

    private static File status(Context c) {
        return new File(c.getFilesDir(), "status");
    }

    private static boolean daemonReady(Context c) {
        return new File(c.getFilesDir(), "daemon.ready").exists();
    }

    public static synchronized boolean isRunning(Context c) {
        String s = read(status(c));
        return "running".equals(s) || "starting".equals(s);
    }

    public static synchronized Result start(Context c) {
        File elf = elfFile(c);
        if (!elf.exists()) {
            return new Result(false, "ELF not installed at " + elf.getAbsolutePath());
        }
        if (!daemonReady(c)) {
            return new Result(false, "root daemon is not available");
        }

        File home = new File(c.getFilesDir(), "home");
        File tmp = new File(c.getFilesDir(), "tmp");
        home.mkdirs();
        tmp.mkdirs();

        String libDir = c.getApplicationInfo().nativeLibraryDir;
        copyIfMissing(new File(libDir, "libstdc.so"), new File(bundleDir(c), "libstdc++.so.6"));
        copyIfMissing(new File(libDir, "libgcc.so"), new File(bundleDir(c), "libgcc_s.so.1"));

        String script = "#!/system/bin/sh\n"
                + "export HOME=" + quote(home.getAbsolutePath()) + "\n"
                + "export TMPDIR=" + quote(tmp.getAbsolutePath()) + "\n"
                + "export OPENCODE_PASSWORD=" + quote(PASSWORD) + "\n"
                + "exec " + quote(libDir + "/libloader.so")
                + " --library-path " + quote(libDir + ":" + bundleDir(c).getAbsolutePath())
                + " " + quote(elf.getAbsolutePath())
                + " serve --hostname 0.0.0.0 --port 4096\n";
        write(new File(c.getFilesDir(), "launch.sh"), script);
        write(control(c), "start");
        Log.i(TAG, "requested root daemon start");

        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline) {
            String s = read(status(c));
            if ("running".equals(s)) {
                return new Result(true, "server listening on 0.0.0.0:4096");
            }
            sleep(150);
        }
        String log = read(new File(c.getFilesDir(), "server.log"));
        return new Result(false, "daemon status=" + read(status(c)) + " log=" + log);
    }

    public static synchronized void stop(Context c) {
        write(control(c), "stop");
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            if ("stopped".equals(read(status(c)))) {
                return;
            }
            sleep(150);
        }
    }

    public static void waitForExit(Context c) throws InterruptedException {
        while (isRunning(c)) {
            Thread.sleep(500);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String read(File file) {
        if (!file.exists()) {
            return "";
        }
        try {
            byte[] data = new byte[(int) file.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            try {
                int n = in.read(data);
                if (n < 0) {
                    n = 0;
                }
                return new String(data, 0, n, "UTF-8").trim();
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return "";
        }
    }

    private static void write(File file, String value) {
        try {
            FileWriter out = new FileWriter(file, false);
            try {
                out.write(value);
            } finally {
                out.close();
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot write " + file.getName(), e);
        }
    }

    private static void copyIfMissing(File from, File to) {
        if (to.exists() || !from.exists()) {
            return;
        }
        to.getParentFile().mkdirs();
        try {
            java.io.InputStream in = new java.io.FileInputStream(from);
            try {
                java.io.OutputStream out = new java.io.FileOutputStream(to);
                try {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                    }
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot stage " + to.getName(), e);
            throw new RuntimeException("cannot stage " + to.getName(), e);
        }
    }
}
