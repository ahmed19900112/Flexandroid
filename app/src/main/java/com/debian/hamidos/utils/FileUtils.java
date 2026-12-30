package com.debian.hamidos.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Safe filesystem utilities including path-traversal guards, atomic text IO,
 * checksum verification, and human-readable byte formatting.
 */
public final class FileUtils {

    private FileUtils() {
    }

    /**
     * Prevents zip/tar slip attacks by verifying that the resolved child remains strictly
     * inside {@code baseDir}.
     */
    public static File resolveSafeChild(File baseDir, String entryName) throws IOException {
        if (entryName == null || entryName.isEmpty() || entryName.indexOf('\0') >= 0) {
            throw new IOException("Invalid archive entry name");
        }
        String normalized = entryName.replace('\\', '/');
        if (normalized.startsWith("/")) {
            normalized = normalized.replaceFirst("^/+", "");
        }
        if (normalized.isEmpty() || ".".equals(normalized)) {
            return baseDir.getCanonicalFile();
        }
        String baseCanonical = baseDir.getCanonicalPath();
        File target = new File(baseDir, normalized).getCanonicalFile();
        String targetCanonical = target.getPath();
        String prefix = baseCanonical.endsWith(File.separator) ? baseCanonical : baseCanonical + File.separator;
        if (!targetCanonical.equals(baseCanonical) && !targetCanonical.startsWith(prefix)) {
            throw new IOException("Blocked archive path traversal attempt: " + entryName);
        }
        return target;
    }

    /**
     * Validates a relative tar entry path for safety before invoking tar extraction.
     */
    public static boolean isSafeArchiveEntry(String entryName) {
        if (entryName == null || entryName.isEmpty() || entryName.indexOf('\0') >= 0) {
            return false;
        }
        String normalized = entryName.replace('\\', '/');
        if (normalized.startsWith("/")) return false;
        String[] segments = normalized.split("/");
        int depth = 0;
        for (String seg : segments) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                depth--;
                if (depth < 0) return false;
            } else {
                depth++;
            }
        }
        return true;
    }

    public static String computeDigestHex(File file, String algorithm) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        byte[] buffer = new byte[16 * 1024];
        try (FileInputStream fis = new FileInputStream(file)) {
            int read;
            while ((read = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    public static void writeTextAtomic(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create parent directory: " + parent.getAbsolutePath());
        }
        File temp = new File(parent, file.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(temp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        }
        if (file.exists() && !file.delete()) {
            throw new IOException("Failed to replace existing file: " + file.getAbsolutePath());
        }
        if (!temp.renameTo(file)) {
            throw new IOException("Failed to commit atomic write: " + file.getAbsolutePath());
        }
    }

    public static String readTextOrEmpty(File file) {
        if (file == null || !file.exists() || !file.isFile()) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        } catch (IOException ignored) {
            return "";
        }
        return sb.toString();
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "Unknown";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    public static boolean ensureDir(File dir) {
        return dir != null && (dir.isDirectory() || dir.mkdirs());
    }
}
