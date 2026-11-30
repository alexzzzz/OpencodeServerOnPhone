package com.alexz.phoneserver;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;

/** Starts and stops the OpenCode ELF with the loader bundled in the APK. */
public final class ServerController {

    private static final String VERSION = "2.4.3";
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

    /** Directory where the updater places versioned ELF bundles. */
    public static File bundleDir(Context c) {
        return new File(c.getFilesDir(), "server/" + VERSION);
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
        if (!elf.exists()) {
            return new Result(false, "ELF not installed at " + elf.getAbsolutePath());
        }

        File home = new File(c.getFilesDir(), "home");
        File tmp = new File(c.getFilesDir(), "tmp");
        home.mkdirs();
        tmp.mkdirs();

        String libDir = c.getApplicationInfo().nativeLibraryDir;
        ProcessBuilder pb = new ProcessBuilder(
                libDir + "/libloader.so",
                "--library-path", libDir + ":" + bundleDir(c).getAbsolutePath(),
                elf.getAbsolutePath(),
                "serve", "--hostname", "0.0.0.0", "--port", "4096");
        pb.environment().put("HOME", home.getAbsolutePath());
        pb.environment().put("TMPDIR", tmp.getAbsolutePath());
        pb.environment().put("OPENCODE_PASSWORD", PASSWORD);
        pb.redirectErrorStream(true);

        final StringBuilder output = new StringBuilder();
        try {
            process = pb.start();
        } catch (IOException e) {
            return new Result(false, "start failed: " + e.getMessage());
        }

        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line;
                try {
                    while ((line = in.readLine()) != null) {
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
                return new Result(true, "server listening on 0.0.0.0:4096");
            }
            if (!process.isAlive()) {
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

    public static synchronized void stop() {
        if (process == null) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        process = null;
    }
}
