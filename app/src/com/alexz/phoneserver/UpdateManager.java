package com.alexz.phoneserver;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.zip.GZIPInputStream;

/** Manual ELF update: check, download, verify, install, keep exactly one rollback. */
public final class UpdateManager {

    private static final String PREFS = "phoneserver";
    private static final String API = "https://opencode.ai/update/api/latest/cli/npm";
    private static final String RELEASE = "https://github.com/anomalyco/opencode/releases/download/v%s/";
    private static final String ASSET = "opencode-linux-arm64-musl.tar.gz";

    private UpdateManager() {
    }

    public static String latestVersion() throws Exception {
        String json = null;
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                json = get(API);
                last = null;
                break;
            } catch (IOException e) {
                last = e;
                pause();
            }
        }
        if (last != null) {
            throw last;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        if (!m.find()) {
            throw new IOException("no version in update API response");
        }
        return m.group(1);
    }

    private static void pause() {
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Downloads and installs a version. Returns true when the active version changed. */
    public static boolean install(Context c, String version) throws Exception {
        String active = ServerController.activeVersion(c);
        if (active.equals(version) && elfExists(c, version)) {
            return false;
        }

        Log.i("PhoneServer", "downloading " + version);
        String base = String.format(RELEASE, version);
        File archive = new File(c.getCacheDir(), ASSET);
        IOException last = null;
        if (archive.exists() && archive.length() > 100000000L) {
            Log.i("PhoneServer", "using cached archive " + archive.length() + " bytes");
        } else {
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    download(base + ASSET, archive);
                    last = null;
                    break;
                } catch (IOException e) {
                    last = e;
                    pause();
                }
            }
            if (last != null) {
                throw last;
            }
            Log.i("PhoneServer", "downloaded " + archive.length() + " bytes");
        }

        String sums = null;
        last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                sums = get(base + "SHA256SUMS");
                last = null;
                break;
            } catch (IOException e) {
                last = e;
                pause();
            }
        }
        if (last != null) {
            throw last;
        }
        String expected = expectedHash(sums, ASSET);
        String actual = sha256(archive);
        if (expected == null || !expected.equalsIgnoreCase(actual)) {
            Log.e("PhoneServer", "sha mismatch expected=" + expected + " actual=" + actual);
            throw new IOException("SHA256 mismatch: expected " + expected + ", got " + actual);
        }
        Log.i("PhoneServer", "sha256 ok");

        File nextDir = new File(c.getFilesDir(), "server/" + version);
        deleteRecursively(nextDir);
        if (!nextDir.mkdirs()) {
            throw new IOException("cannot create " + nextDir);
        }
        extractElf(archive, new File(nextDir, "opencode"));

        SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String backup = prefs.getString("backup_version", "");
        if (!backup.isEmpty() && !backup.equals(active) && !backup.equals(version)) {
            deleteRecursively(new File(c.getFilesDir(), "server/" + backup));
        }
        prefs.edit()
                .putString("backup_version", active)
                .putString("active_version", version)
                .apply();
        return true;
    }

    public static boolean hasRollback(Context c) {
        return !c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("backup_version", "").isEmpty();
    }

    /** Swaps active and backup versions. Returns the new active version. */
    public static String rollback(Context c) {
        SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String active = ServerController.activeVersion(c);
        String backup = prefs.getString("backup_version", "");
        if (backup.isEmpty()) {
            return active;
        }
        prefs.edit()
                .putString("active_version", backup)
                .putString("backup_version", active)
                .apply();
        return backup;
    }

    private static boolean elfExists(Context c, String version) {
        return new File(c.getFilesDir(), "server/" + version + "/opencode").exists();
    }

    private static String get(String urlString) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        try {
            if (conn.getResponseCode() != 200) {
                throw new IOException("HTTP " + conn.getResponseCode() + " for " + urlString);
            }
            StringBuilder result = new StringBuilder();
            BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            String line;
            while ((line = in.readLine()) != null) {
                result.append(line).append('\n');
            }
            in.close();
            return result.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static void download(String urlString, File target) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        try {
            if (conn.getResponseCode() != 200) {
                throw new IOException("HTTP " + conn.getResponseCode() + " for " + urlString);
            }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(target);
            try {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                }
            } finally {
                out.close();
                in.close();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String expectedHash(String sums, String filename) {
        String[] lines = sums.split("\\r?\\n");
        for (String line : lines) {
            if (line.endsWith(filename) || line.contains(" " + filename)) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length > 0) {
                    return parts[0];
                }
            }
        }
        return null;
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) {
                digest.update(buffer, 0, n);
            }
        } finally {
            in.close();
        }
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static void extractElf(File archive, File target) throws IOException {
        GZIPInputStream in = new GZIPInputStream(new FileInputStream(archive));
        FileOutputStream out = null;
        try {
            byte[] header = new byte[512];
            while (readFully(in, header)) {
                String name = nameOf(header);
                long size = octal(header, 124, 12);
                int type = header[156];
                if ("opencode".equals(name) && type != '5') {
                    out = new FileOutputStream(target);
                    copyExactly(in, out, size);
                    out.close();
                    out = null;
                    return;
                }
                long skipped = 0;
                while (skipped < size) {
                    long n = in.skip(size - skipped);
                    if (n <= 0) {
                        break;
                    }
                    skipped += n;
                }
                long padding = (512 - (size % 512)) % 512;
                skipFully(in, padding);
            }
            throw new IOException("opencode not found in archive");
        } finally {
            if (out != null) {
                out.close();
            }
            in.close();
        }
    }

    private static String nameOf(byte[] header) {
        int end = 0;
        while (end < 100 && header[end] != 0) {
            end++;
        }
        String name = new String(header, 0, end, java.nio.charset.Charset.forName("UTF-8"));
        if (name.startsWith("./")) {
            name = name.substring(2);
        }
        return name;
    }

    private static long octal(byte[] header, int offset, int length) {
        String s = new String(header, offset, length, java.nio.charset.Charset.forName("US-ASCII")).trim();
        if (s.isEmpty()) {
            return 0;
        }
        return Long.parseLong(s, 8);
    }

    private static boolean readFully(InputStream in, byte[] buffer) throws IOException {
        int off = 0;
        while (off < buffer.length) {
            int n = in.read(buffer, off, buffer.length - off);
            if (n < 0) {
                return false;
            }
            off += n;
        }
        return true;
    }

    private static void copyExactly(InputStream in, FileOutputStream out, long size) throws IOException {
        byte[] buffer = new byte[65536];
        long remaining = size;
        while (remaining > 0) {
            int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (n < 0) {
                throw new IOException("unexpected end of archive");
            }
            out.write(buffer, 0, n);
            remaining -= n;
        }
    }

    private static void skipFully(InputStream in, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long n = in.skip(remaining);
            if (n <= 0) {
                if (in.read() < 0) {
                    throw new IOException("unexpected end of archive");
                }
                remaining--;
            } else {
                remaining -= n;
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (!file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
