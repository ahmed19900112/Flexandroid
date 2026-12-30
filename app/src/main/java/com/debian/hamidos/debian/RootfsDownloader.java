package com.debian.hamidos.debian;

import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Resumable HTTPS downloader for official Debian ARM64 rootfs archives and checksum manifests.
 * Uses Range headers to recover cleanly from interrupted mobile downloads.
 */
public class RootfsDownloader {

    private static final String TAG = "RootfsDownloader";
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 45_000;
    private static final int MAX_REDIRECTS = 6;

    // Official Debian / Linux Containers rootfs indices for Debian 13 (Trixie) ARM64
    public static final String DEBIAN_TRIXIE_INDEX_URL =
            "https://images.linuxcontainers.org/images/debian/trixie/arm64/default/";
    public static final String DEBIAN_OFFICIAL_ROOTFS_FALLBACK_URL =
            "https://cloud.debian.org/images/cloud/trixie/latest/";
    public static final String DEBIAN_MIRROR_ARCHIVE_NOTE =
            "https://deb.debian.org/debian";

    public interface ProgressListener {
        void onProgress(int percent, String detail);
    }

    private final Logger logger = Logger.get();

    /**
     * Resolves the latest build timestamp URL for Debian 13 Trixie ARM64 rootfs.tar.xz
     * and returns both the rootfs URL and its SHA256SUMS URL.
     */
    public String[] resolveLatestTrixieUrls() throws IOException {
        logger.info(TAG, "Querying official Debian 13 (Trixie) ARM64 image index…");
        String html = fetchString(DEBIAN_TRIXIE_INDEX_URL);
        String latestDir = parseLatestDirectoryFromIndex(html);
        if (latestDir == null || latestDir.isEmpty()) {
            throw new IOException("Could not determine latest Trixie ARM64 build from index: " + DEBIAN_TRIXIE_INDEX_URL);
        }
        String base = DEBIAN_TRIXIE_INDEX_URL + latestDir;
        if (!base.endsWith("/")) base += "/";
        String rootfsUrl = base + "rootfs.tar.xz";
        String shaUrl = base + "SHA256SUMS";
        logger.info(TAG, "Resolved Debian Trixie ARM64 archive: " + rootfsUrl);
        return new String[]{rootfsUrl, shaUrl};
    }

    public File downloadWithResume(String urlString, File destination, ProgressListener listener) throws IOException {
        FileUtils.ensureDir(destination.getParentFile());
        File partFile = new File(destination.getParentFile(), destination.getName() + ".part");
        long existingBytes = partFile.exists() ? partFile.length() : 0L;

        HttpURLConnection conn = openWithRedirects(urlString, existingBytes);
        int code = conn.getResponseCode();

        boolean append;
        long totalBytes;
        if (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0) {
            append = true;
            long remaining = conn.getContentLengthLong();
            totalBytes = remaining > 0 ? existingBytes + remaining : -1L;
            logger.info(TAG, "Resuming download at " + FileUtils.formatBytes(existingBytes));
        } else if (code == HttpURLConnection.HTTP_OK) {
            append = false;
            existingBytes = 0L;
            totalBytes = conn.getContentLengthLong();
            logger.info(TAG, "Starting download: " + urlString
                    + (totalBytes > 0 ? " (" + FileUtils.formatBytes(totalBytes) + ")" : ""));
        } else if (code == 416 && existingBytes > 0) {
            // Range not satisfiable -> assume part file is already complete
            conn.disconnect();
            if (destination.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destination.delete();
            }
            if (!partFile.renameTo(destination)) {
                throw new IOException("Failed to finalize resumed file: " + destination.getAbsolutePath());
            }
            return destination;
        } else {
            conn.disconnect();
            throw new IOException("Unexpected HTTP status " + code + " downloading " + urlString);
        }

        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             FileOutputStream out = new FileOutputStream(partFile, append)) {
            byte[] buffer = new byte[32 * 1024];
            long downloaded = existingBytes;
            int lastPercent = -1;
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("Download interrupted; partial file saved for resume.");
                }
                out.write(buffer, 0, read);
                downloaded += read;
                if (totalBytes > 0 && listener != null) {
                    int pct = (int) Math.min(100L, (downloaded * 100L) / totalBytes);
                    if (pct != lastPercent) {
                        lastPercent = pct;
                        listener.onProgress(pct, FileUtils.formatBytes(downloaded) + " / " + FileUtils.formatBytes(totalBytes));
                    }
                } else if (listener != null && downloaded % (512L * 1024L) < 32L * 1024L) {
                    listener.onProgress(50, FileUtils.formatBytes(downloaded) + " downloaded");
                }
            }
            out.getFD().sync();
        } finally {
            conn.disconnect();
        }

        if (destination.exists() && !destination.delete()) {
            throw new IOException("Cannot replace existing archive: " + destination.getAbsolutePath());
        }
        if (!partFile.renameTo(destination)) {
            throw new IOException("Cannot move completed archive to " + destination.getAbsolutePath());
        }
        logger.success(TAG, "Downloaded " + destination.getName() + " (" + FileUtils.formatBytes(destination.length()) + ")");
        return destination;
    }

    public String fetchString(String urlString) throws IOException {
        HttpURLConnection conn = openWithRedirects(urlString, 0L);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " fetching " + urlString);
            }
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                int r;
                while ((r = in.read(buf)) != -1) {
                    baos.write(buf, 0, r);
                }
                return new String(baos.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private HttpURLConnection openWithRedirects(String urlString, long rangeStart) throws IOException {
        String current = urlString;
        for (int i = 0; i < MAX_REDIRECTS; i++) {
            URL url = new URL(current);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Blocked non-HTTPS download URL: " + current);
            }
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "HamidOS/1.0 (Android ARM64)");
            if (rangeStart > 0) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Redirect missing Location header from " + current);
                }
                current = new URL(url, loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects fetching " + urlString);
    }

    /**
     * Extracts the last timestamped build directory (e.g. "20261229_05:24/") from an HTML index page.
     */
    static String parseLatestDirectoryFromIndex(String html) {
        if (html == null || html.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("href=\"(\\d{8}_\\d{2}:\\d{2}/?)\"")
                .matcher(html);
        String latest = null;
        while (m.find()) {
            String candidate = m.group(1);
            if (latest == null || candidate.compareTo(latest) > 0) {
                latest = candidate;
            }
        }
        return latest;
    }
}
