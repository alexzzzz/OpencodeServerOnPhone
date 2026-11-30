package com.alexz.phoneserver;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;

/** Starts and stops the OpenCode ELF with the loader bundled in the APK. */
public final class ServerController {

    private static final String TAG = "PhoneServer";
    private static final String PREFS = "phoneserver";
    private static final String DEFAULT_VERSION = "2.4.3";
    private static final String PASSWORD = "opencode";

    private static Process process;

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

    /** Directory where the updater places versioned ELF bundles. */
    public static File bundleDir(Context c) {
        return new File(c.getFilesDir(), "server/" + activeVersion(c));
    }

    public static File elfFile(Context c) {
        return new File(bundleDir(c), "opencode");
    }

    public static synchronized boolean isRunning() {
        return process != null && process.isAlive();
    }

    public static synchronized Result start(Context c) {
        if (isRunning()) {
            return new Result(true, "already running");
        }

        File elf = elfFile(c);
        Log.i(TAG, "start requested, elf=" + elf.getAbsolutePath());
        if (!elf.exists()) {
            Log.e(TAG, "ELF missing");
            return new Result(false, "ELF not installed at " + elf.getAbsolutePath());
        }

        File home = new File(c.getFilesDir(), "home");
        File tmp = new File(c.getFilesDir(), "tmp");
        home.mkdirs();
        tmp.mkdirs();

        String libDir = c.getApplicationInfo().nativeLibraryDir;
        // The installer only extracts files whose names end in .so. The dynamic
        // linker needs the exact SONAMEs, so stage them under filesDir.
        copyIfMissing(new File(libDir, "libstdc.so"), new File(bundleDir(c), "libstdc++.so.6"));
        copyIfMissing(new File(libDir, "libgcc.so"), new File(bundleDir(c), "libgcc_s.so.1"));

        ProcessBuilder pb;
        if (new File("/system/bin/su").exists()) {
            File pid = new File(c.getFilesDir(), "server.pid");
            String command = "echo $$ > " + quote(pid.getAbsolutePath()) + "; exec "
                    + "HOME=" + quote(home.getAbsolutePath()) + " "
                    + "TMPDIR=" + quote(tmp.getAbsolutePath()) + " "
                    + "OPENCODE_PASSWORD=" + quote(PASSWORD) + " "
                    + quote(libDir + "/libloader.so") + " --library-path "
                    + quote(libDir + ":" + bundleDir(c).getAbsolutePath()) + " "
                    + quote(elf.getAbsolutePath())
                    + " serve --hostname 0.0.0.0 --port 4096";
            pb = new ProcessBuilder("su", "-c", command);
            Log.i(TAG, "using root shell");
        } else {
            pb = new ProcessBuilder(
                    libDir + "/libloader.so",
                    "--library-path", libDir + ":" + bundleDir(c).getAbsolutePath(),
                    elf.getAbsolutePath(),
                    "serve", "--hostname", "0.0.0.0", "--port", "4096");
            pb.environment().put("HOME", home.getAbsolutePath());
            pb.environment().put("TMPDIR", tmp.getAbsolutePath());
            pb.environment().put("OPENCODE_PASSWORD", PASSWORD);
        }
        pb.redirectErrorStream(true);

        final StringBuilder output = new StringBuilder();
        try {
            process = pb.start();
            Log.i(TAG, "process started, pid approx; libDir=" + libDir);
        } catch (IOException e) {
            Log.e(TAG, "start failed", e);
            return new Result(false, "start failed: " + e.getMessage());
        }

        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line;
                try {
                    while ((line = in.readLine()) != null) {
                        Log.i(TAG, "srv: " + line);
                        synchronized (output) {
                            output.append(line).append('\n');
                            if (output.length() > 8192) {
                                output.delete(0, output.length() - 8192);
                            }
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        });
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            String text;
            synchronized (output) {
                text = output.toString();
            }
            if (text.contains("server listening on")) {
                Log.i(TAG, "server listening");
                return new Result(true, "server listening on 0.0.0.0:4096");
            }
            if (!process.isAlive()) {
                Log.e(TAG, "exited early: " + text.trim());
                return new Result(false, "exited: " + text.trim());
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return new Result(false, "no startup line: " + output.toString().trim());
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    public static synchronized void waitForExit() throws InterruptedException {
        if (process != null) {
            process.waitFor();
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

    public static synchronized void stop() {
        if (process == null) {
            return;
        }
        if (new File("/system/bin/su").exists()) {
            try {
                Process killer = new ProcessBuilder("su", "-c", "pkill -f 'opencode serve --hostname 0.0.0.0 --port 4096'").start();
                killer.waitFor(2000, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                Log.e(TAG, "root stop failed: " + e);
            }
        }
        Process doomed = process;
        doomed.destroy();
        try {
            if (!doomed.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                doomed.destroyForcibly();
                doomed.waitFor();
            }
        } catch (InterruptedException e) {
            doomed.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        process = null;
    }
}
