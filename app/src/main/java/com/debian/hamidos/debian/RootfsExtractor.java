package com.debian.hamidos.debian;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;

/**
 * Safely extracts a verified Debian ARM64 rootfs preserving Linux permissions, symlinks,
 * numeric ownership, and executable bits, and ensures all required FHS directories exist.
 */
public class RootfsExtractor {

    private static final String TAG = "RootfsExtractor";

    public static final String[] REQUIRED_LINUX_DIRS = {
            "/bin", "/boot", "/dev", "/etc", "/home",
            "/lib", "/lib64", "/media", "/mnt", "/opt",
            "/proc", "/root", "/run", "/sbin", "/srv",
            "/sys", "/tmp", "/usr", "/var"
    };

    private final RootManager rootManager;
    private final Logger logger = Logger.get();

    public RootfsExtractor(RootManager rootManager) {
        this.rootManager = rootManager;
    }

    public boolean extractSafely(File archiveFile, String targetRootfsDir) {
        if (!ShellUtils.isSafeAbsolutePath(targetRootfsDir) || targetRootfsDir.equals("/")) {
            logger.error(TAG, "Unsafe extraction target path: " + targetRootfsDir);
            return false;
        }
        String qTarget = ShellUtils.shellQuote(targetRootfsDir);
        String qArchive = ShellUtils.shellQuote(archiveFile.getAbsolutePath());

        // Prepare target directory with safe permissions (755)
        ShellUtils.CommandResult prep = rootManager.execRoot(
                "mkdir -p " + qTarget + " && chmod 755 " + qTarget,
                15_000L
        );
        if (!prep.isSuccess()) {
            logger.error(TAG, "Failed creating rootfs directory: " + prep.combinedOutput());
            return false;
        }

        // Preserve permissions, symlinks, numeric ownership, and handle xz/gz archives
        String extractCmd = "if echo " + qArchive + " | grep -qE '\\.xz$'; then "
                + "(tar --numeric-owner -xJf " + qArchive + " -C " + qTarget
                + " || (command -v xz >/dev/null 2>&1 && xz -dc " + qArchive + " | tar --numeric-owner -xpf - -C " + qTarget + ")); "
                + "else "
                + "tar --numeric-owner -xzf " + qArchive + " -C " + qTarget
                + " || (gzip -dc " + qArchive + " | tar --numeric-owner -xpf - -C " + qTarget + "); fi";

        logger.info(TAG, "Extracting " + archiveFile.getName() + " into " + targetRootfsDir + " (preserving symlinks & permissions)…");
        ShellUtils.CommandResult res = rootManager.execRoot(extractCmd, 300_000L);
        if (!res.isSuccess()) {
            logger.error(TAG, "Extraction failed (rc=" + res.exitCode + "): " + res.combinedOutput());
            return false;
        }

        return ensureFhsDirectories(targetRootfsDir);
    }

    public boolean ensureFhsDirectories(String rootfsDir) {
        StringBuilder mkdirCmd = new StringBuilder();
        mkdirCmd.append("mkdir -p");
        for (String d : REQUIRED_LINUX_DIRS) {
            mkdirCmd.append(' ').append(ShellUtils.shellQuote(rootfsDir + d));
        }
        mkdirCmd.append(' ').append(ShellUtils.shellQuote(rootfsDir + "/dev/pts"));
        mkdirCmd.append(' ').append(ShellUtils.shellQuote(rootfsDir + "/dev/shm"));
        mkdirCmd.append(" && chmod 1777 ").append(ShellUtils.shellQuote(rootfsDir + "/tmp"));
        mkdirCmd.append(" && chmod 1777 ").append(ShellUtils.shellQuote(rootfsDir + "/dev/shm"));
        mkdirCmd.append(" && chmod 700 ").append(ShellUtils.shellQuote(rootfsDir + "/root"));

        ShellUtils.CommandResult res = rootManager.execRoot(mkdirCmd.toString(), 20_000L);
        if (!res.isSuccess()) {
            logger.error(TAG, "Failed preparing FHS directories: " + res.combinedOutput());
            return false;
        }
        logger.success(TAG, "Prepared all required Linux FHS directories inside " + rootfsDir);
        return true;
    }
}
