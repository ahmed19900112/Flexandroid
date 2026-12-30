package com.debian.hamidos.debian;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;
import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Verifies official SHA-256 checksums, archive integrity, absence of path traversal entries,
 * and post-extraction Debian ARM64 filesystem structure.
 */
public class RootfsVerifier {

    private static final String TAG = "RootfsVerifier";
    private final Logger logger = Logger.get();

    public static String parseExpectedSha256(String shaSumsContent, String targetFileName) {
        if (shaSumsContent == null || targetFileName == null) return null;
        String[] lines = shaSumsContent.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            String[] parts = trimmed.split("\\s+", 2);
            if (parts.length == 2) {
                String hash = parts[0].trim();
                String name = parts[1].trim().replaceFirst("^\\*", "").replaceFirst("^\\./", "");
                if (name.equals(targetFileName) && hash.length() == 64) {
                    return hash.toLowerCase(Locale.US);
                }
            }
        }
        return null;
    }

    public boolean verifySha256(File archiveFile, String expectedHex) throws IOException {
        if (archiveFile == null || !archiveFile.exists()) {
            throw new IOException("Archive does not exist: " + archiveFile);
        }
        if (expectedHex == null || expectedHex.trim().length() != 64) {
            throw new IOException("Invalid expected SHA-256 checksum");
        }
        try {
            String actual = FileUtils.computeDigestHex(archiveFile, "SHA-256");
            boolean ok = actual.equalsIgnoreCase(expectedHex.trim());
            if (ok) {
                logger.success(TAG, "SHA-256 verified for " + archiveFile.getName() + ": " + actual);
            } else {
                logger.error(TAG, "SHA-256 MISMATCH! expected=" + expectedHex + " actual=" + actual);
            }
            return ok;
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 algorithm unavailable", e);
        }
    }

    /**
     * Lists entries inside the tar archive as root and verifies zero path traversal attempts.
     */
    public boolean verifyArchiveSafety(RootManager rootManager, File archiveFile) {
        String quoted = ShellUtils.shellQuote(archiveFile.getAbsolutePath());
        String cmd = "if echo " + quoted + " | grep -qE '\\.xz$'; then "
                + "(tar -tJf " + quoted + " 2>/dev/null || xz -dc " + quoted + " | tar -tf -); "
                + "else tar -tzf " + quoted + " 2>/dev/null || gzip -dc " + quoted + " | tar -tf -; fi";
        ShellUtils.CommandResult res = rootManager.execRoot(cmd, 60_000L);
        if (!res.isSuccess() || res.stdout.trim().isEmpty()) {
            logger.error(TAG, "Archive integrity listing failed: " + res.combinedOutput());
            return false;
        }
        String[] entries = res.stdout.split("\\r?\\n");
        for (String entry : entries) {
            String e = entry.trim();
            if (e.isEmpty()) continue;
            if (!FileUtils.isSafeArchiveEntry(e)) {
                logger.error(TAG, "Blocked unsafe archive entry (path traversal / absolute): " + e);
                return false;
            }
        }
        logger.success(TAG, "Archive safety verified (" + entries.length + " entries checked, zero traversal).");
        return true;
    }

    /**
     * Verifies extracted Debian rootfs contains essential binaries and metadata.
     */
    public boolean verifyInstalledRootfs(RootManager rootManager, String rootfsPath) {
        String q = ShellUtils.shellQuote(rootfsPath);
        String checkCmd = "test -f " + q + "/etc/os-release && "
                + "test -x " + q + "/bin/bash && "
                + "test -x " + q + "/usr/bin/dpkg && "
                + "test -x " + q + "/usr/bin/apt-get && "
                + "cat " + q + "/etc/os-release";
        ShellUtils.CommandResult res = rootManager.execRoot(checkCmd, 15_000L);
        if (res.isSuccess() && res.stdout.toLowerCase(Locale.US).contains("debian")) {
            logger.success(TAG, "Debian rootfs verified at " + rootfsPath);
            return true;
        }
        logger.warn(TAG, "Debian rootfs verification incomplete at " + rootfsPath + ": " + res.combinedOutput());
        return false;
    }

    public String readOsRelease(RootManager rootManager, String rootfsPath) {
        ShellUtils.CommandResult res = rootManager.execRoot(
                "cat " + ShellUtils.shellQuote(rootfsPath + "/etc/os-release") + " 2>/dev/null",
                5_000L
        );
        return res.isSuccess() ? res.stdout.trim() : "";
    }
}
