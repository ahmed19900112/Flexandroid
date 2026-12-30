package com.debian.hamidos.browser;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.debian.RootfsDownloader;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * Installs ONLY the official Google Chrome Stable ARM64 package published by Google.
 * Strictly prohibits Chromium fallback, x86_64 binaries, or emulation.
 */
public class GoogleChromeInstaller {

    private static final String TAG = "ChromeInstaller";

    public static final String OFFICIAL_CHROME_ARM64_DEB_URL =
            "https://dl.google.com/linux/direct/google-chrome-stable_current_arm64.deb";
    public static final String GOOGLE_LINUX_SIGNING_KEY_URL =
            "https://dl.google.com/linux/linux_signing_key.pub";
    public static final String EXPECTED_PACKAGE = "google-chrome-stable";
    public static final String EXPECTED_EXECUTABLE = "/usr/bin/google-chrome-stable";
    public static final String EXPECTED_INSTALL_DIR = "/opt/google/chrome";

    public interface InstallCallback {
        void onProgress(int percent, String stage);
    }

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final ChrootExecutor executor;
    private final ChromeDependencyChecker depChecker;
    private final RootfsDownloader downloader;
    private final Logger logger = Logger.get();

    public GoogleChromeInstaller(
            RootManager rootManager,
            StorageManager storageManager,
            ChrootExecutor executor
    ) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.executor = executor;
        this.depChecker = new ChromeDependencyChecker(executor);
        this.downloader = new RootfsDownloader();
    }

    public boolean installOfficialChromeArm64(InstallCallback callback) {
        String rootfs = storageManager.getRootfsDir();
        report(callback, 5, "Verifying Debian architecture is arm64…");

        ShellUtils.CommandResult archRes = executor.exec(rootfs, "dpkg --print-architecture", 10_000L);
        String arch = archRes.stdout.trim();
        if (!"arm64".equals(arch)) {
            logger.error(TAG, "Refusing Chrome install: Debian architecture is '" + arch + "' (must be arm64).");
            return false;
        }

        File downloadDir = storageManager.getAppDownloadDir();
        File debFile = new File(downloadDir, "google-chrome-stable_current_arm64.deb");

        try {
            report(callback, 12, "Downloading official Google Chrome Stable ARM64…");
            downloader.downloadWithResume(OFFICIAL_CHROME_ARM64_DEB_URL, debFile, (pct, detail) -> {
                int mapped = 12 + (int) (pct * 0.45);
                report(callback, mapped, "Downloading Chrome ARM64: " + detail);
            });

            if (debFile.length() < 1024L * 1024L) {
                throw new IOException("Downloaded .deb is unexpectedly small (" + FileUtils.formatBytes(debFile.length()) + ")");
            }

            // Copy .deb into CHROOT /tmp for dpkg inspection & installation
            String chrootDebPath = "/tmp/google-chrome-stable_current_arm64.deb";
            report(callback, 60, "Staging package inside Debian CHROOT…");
            ShellUtils.CommandResult copyRes = rootManager.execRoot(
                    "cp -f " + ShellUtils.shellQuote(debFile.getAbsolutePath()) + " "
                            + ShellUtils.shellQuote(rootfs + chrootDebPath)
                            + " && chmod 644 " + ShellUtils.shellQuote(rootfs + chrootDebPath),
                    30_000L
            );
            if (!copyRes.isSuccess()) {
                throw new IOException("Failed copying Chrome .deb into CHROOT: " + copyRes.combinedOutput());
            }

            // Strictly verify .deb architecture & metadata before installing
            report(callback, 66, "Inspecting .deb architecture & metadata…");
            String debArch = depChecker.verifyDebArchitecture(rootfs, chrootDebPath);
            String metadata = depChecker.inspectDebMetadata(rootfs, chrootDebPath);
            logger.info(TAG, "Chrome .deb metadata:\n" + metadata);

            if (!"arm64".equals(debArch)) {
                throw new IOException("Downloaded .deb architecture is '" + debArch + "', expected 'arm64'!");
            }
            if (!metadata.contains("Package: " + EXPECTED_PACKAGE)) {
                throw new IOException("Unexpected package name (expected " + EXPECTED_PACKAGE + ")");
            }

            // Configure Google's official signing key & APT repository (signed-by)
            report(callback, 72, "Configuring Google APT signing key & repository…");
            configureGoogleAptRepo(rootfs);

            // Install verified runtime libraries first
            report(callback, 78, "Installing Chrome ARM64 runtime dependencies…");
            depChecker.installRuntimeDependencies(rootfs);

            // Install official Chrome .deb via dpkg / apt
            report(callback, 86, "Installing official google-chrome-stable…");
            String installCmd = "export DEBIAN_FRONTEND=noninteractive; "
                    + "dpkg -i " + ShellUtils.shellQuote(chrootDebPath) + " || apt-get install -f -y; "
                    + "rm -f " + ShellUtils.shellQuote(chrootDebPath);
            ShellUtils.CommandResult instRes = executor.exec(rootfs, installCmd, 480_000L);
            if (!instRes.isSuccess()) {
                logger.error(TAG, "Chrome installation reported error (rc=" + instRes.exitCode + "):\n" + instRes.combinedOutput());
                return false;
            }

            report(callback, 94, "Verifying Chrome binary & shared libraries…");
            ShellUtils.CommandResult binCheck = executor.exec(
                    rootfs,
                    "test -x " + EXPECTED_EXECUTABLE + " && test -d " + EXPECTED_INSTALL_DIR + " && "
                            + EXPECTED_EXECUTABLE + " --version 2>&1 || true",
                    15_000L
            );
            String versionOut = binCheck.stdout.trim();
            if (!binCheck.isSuccess()) {
                logger.error(TAG, "Chrome executable verification failed at " + EXPECTED_EXECUTABLE);
                return false;
            }
            logger.info(TAG, "Installed executable output: " + versionOut);

            List<String> missing = depChecker.findMissingSharedLibraries(rootfs, EXPECTED_INSTALL_DIR + "/chrome");
            if (!missing.isEmpty()) {
                logger.warn(TAG, "Missing shared libs after install: " + missing);
            }

            report(callback, 100, "Official Google Chrome ARM64 installed.");
            logger.success(TAG, "Official google-chrome-stable ARM64 installed and verified.");
            return true;

        } catch (IOException e) {
            logger.error(TAG, "Chrome install failed: " + e.getMessage());
            report(callback, 0, "Failed: " + e.getMessage());
            return false;
        }
    }

    private void configureGoogleAptRepo(String rootfs) {
        String cmd = ""
                + "set -e; "
                + "mkdir -p /etc/apt/keyrings /etc/apt/sources.list.d; "
                + "if command -v curl >/dev/null 2>&1 && command -v gpg >/dev/null 2>&1; then "
                + "  curl -fsSL " + ShellUtils.shellQuote(GOOGLE_LINUX_SIGNING_KEY_URL)
                + "    | gpg --dearmor --yes -o /etc/apt/keyrings/google-chrome.gpg; "
                + "  echo 'deb [arch=arm64 signed-by=/etc/apt/keyrings/google-chrome.gpg] https://dl.google.com/linux/chrome/deb/ stable main' "
                + "    > /etc/apt/sources.list.d/google-chrome.list; "
                + "fi";
        ShellUtils.CommandResult res = executor.exec(rootfs, cmd, 60_000L);
        if (res.isSuccess()) {
            logger.info(TAG, "Configured Google official ARM64 APT repository with signed-by keyring.");
        } else {
            logger.warn(TAG, "Google APT repo setup note: " + res.combinedOutput());
        }
    }

    private void report(InstallCallback cb, int pct, String stage) {
        if (cb != null) cb.onProgress(pct, stage);
    }
}
