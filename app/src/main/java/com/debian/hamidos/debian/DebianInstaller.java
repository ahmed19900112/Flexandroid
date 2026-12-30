package com.debian.hamidos.debian;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.chroot.ChrootManager;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.core.SystemCapabilities;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;
import java.io.IOException;

/**
 * Orchestrates full Debian 13 (Trixie) ARM64 rootfs installation, recovery, base configuration,
 * APT bootstrapping (without assuming systemd PID 1), and normal user setup.
 */
public class DebianInstaller {

    private static final String TAG = "DebianInstaller";

    public static final String[] BASE_APT_PACKAGES = {
            "bash", "coreutils", "curl", "wget", "git",
            "ca-certificates", "gnupg", "apt-transport-https",
            "nano", "procps", "iproute2", "iputils-ping",
            "locales", "tzdata", "sudo", "dbus", "dbus-x11",
            "libc6", "libstdc++6", "xz-utils"
    };

    public interface InstallCallback {
        void onProgress(int percent, String stage);
    }

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final ChrootManager chrootManager;
    private final RootfsDownloader downloader;
    private final RootfsVerifier verifier;
    private final RootfsExtractor extractor;
    private final DebianConfiguration configuration;
    private final ChrootExecutor executor;
    private final LinuxUserManager userManager;
    private final Logger logger = Logger.get();

    public DebianInstaller(
            RootManager rootManager,
            StorageManager storageManager,
            ChrootManager chrootManager,
            ChrootExecutor executor
    ) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.chrootManager = chrootManager;
        this.executor = executor;
        this.downloader = new RootfsDownloader();
        this.verifier = new RootfsVerifier();
        this.extractor = new RootfsExtractor(rootManager);
        this.configuration = new DebianConfiguration(rootManager);
        this.userManager = new LinuxUserManager(executor);
    }

    public boolean isDebianInstalled() {
        return verifier.verifyInstalledRootfs(rootManager, storageManager.getRootfsDir());
    }

    public String getInstalledOsSummary() {
        String osRelease = verifier.readOsRelease(rootManager, storageManager.getRootfsDir());
        if (osRelease.isEmpty()) return "";
        for (String line : osRelease.split("\\r?\\n")) {
            if (line.startsWith("PRETTY_NAME=")) {
                return line.substring("PRETTY_NAME=".length()).replace("\"", "");
            }
        }
        return "Debian";
    }

    public boolean install(InstallCallback callback) {
        report(callback, 2, "Validating root & architecture…");
        SystemCapabilities caps = rootManager.checkRoot();
        if (!caps.rootGranted || caps.effectiveUid != 0) {
            logger.error(TAG, "Installation aborted: root access (UID 0) is required.");
            return false;
        }
        if (!caps.isArm64) {
            logger.error(TAG, "Installation aborted: host architecture is " + caps.kernelArch
                    + " (Debian ARM64 requires arm64/aarch64 hardware).");
            return false;
        }
        if (!storageManager.hasSufficientSpace()) {
            logger.warn(TAG, "Low storage detected (" + FileUtils.formatBytes(storageManager.getAvailableDataBytes())
                    + " free). Continuing cautiously.");
        }

        String rootfsDir = storageManager.getRootfsDir();
        File downloadDir = storageManager.getAppDownloadDir();
        File archiveFile = new File(downloadDir, "debian-trixie-arm64-rootfs.tar.xz");

        try {
            report(callback, 8, "Resolving Debian 13 (Trixie) ARM64 rootfs…");
            String[] urls = downloader.resolveLatestTrixieUrls();
            String rootfsUrl = urls[0];
            String shaSumsUrl = urls[1];

            report(callback, 12, "Downloading official SHA256SUMS…");
            String shaContent = downloader.fetchString(shaSumsUrl);
            String expectedSha = RootfsVerifier.parseExpectedSha256(shaContent, "rootfs.tar.xz");
            if (expectedSha == null) {
                throw new IOException("SHA-256 entry for rootfs.tar.xz not found in SHA256SUMS");
            }

            boolean needDownload = true;
            if (archiveFile.exists()) {
                report(callback, 18, "Verifying cached archive checksum…");
                if (verifier.verifySha256(archiveFile, expectedSha)) {
                    logger.info(TAG, "Reusing already verified rootfs archive.");
                    needDownload = false;
                } else {
                    logger.warn(TAG, "Cached archive checksum mismatch; deleting and re-downloading.");
                    //noinspection ResultOfMethodCallIgnored
                    archiveFile.delete();
                }
            }

            if (needDownload) {
                downloader.downloadWithResume(rootfsUrl, archiveFile, (pct, detail) -> {
                    int mapped = 20 + (int) (pct * 0.40);
                    report(callback, mapped, "Downloading Debian ARM64: " + detail);
                });

                report(callback, 62, "Verifying archive SHA-256 checksum…");
                if (!verifier.verifySha256(archiveFile, expectedSha)) {
                    throw new IOException("SHA-256 verification failed after download");
                }
            }

            report(callback, 66, "Inspecting archive for safety & integrity…");
            if (!verifier.verifyArchiveSafety(rootManager, archiveFile)) {
                throw new IOException("Archive safety/integrity check failed");
            }

            report(callback, 72, "Extracting Debian ARM64 rootfs…");
            if (!extractor.extractSafely(archiveFile, rootfsDir)) {
                throw new IOException("Safe extraction failed");
            }

            report(callback, 80, "Configuring hostname, DNS, APT, locale & timezone…");
            if (!configuration.applyBaseConfiguration(rootfsDir)) {
                throw new IOException("Base Debian configuration failed");
            }

            report(callback, 84, "Mounting CHROOT filesystems…");
            if (!chrootManager.mountAll()) {
                throw new IOException("Failed mounting CHROOT filesystems");
            }

            report(callback, 88, "Verifying dpkg architecture & updating APT…");
            ShellUtils.CommandResult archRes = executor.exec(rootfsDir, "dpkg --print-architecture", 15_000L);
            String dpkgArch = archRes.stdout.trim();
            if (!"arm64".equals(dpkgArch)) {
                throw new IOException("Unexpected Debian architecture: " + dpkgArch + " (expected arm64)");
            }

            String pkgList = String.join(" ", BASE_APT_PACKAGES);
            String aptBootstrap = ""
                    + "export DEBIAN_FRONTEND=noninteractive; "
                    + "apt-get update && "
                    + "apt-get install -y --no-install-recommends " + pkgList + " && "
                    + "sed -i 's/^# *\\(en_US.UTF-8 UTF-8\\)/\\1/' /etc/locale.gen && "
                    + "locale-gen en_US.UTF-8 || true; "
                    + "ln -sf /usr/share/zoneinfo/" + DebianConfiguration.TIMEZONE + " /etc/localtime && "
                    + "dpkg-reconfigure -f noninteractive tzdata || true";

            report(callback, 92, "Installing base Debian packages via APT…");
            ShellUtils.CommandResult aptRes = executor.exec(rootfsDir, aptBootstrap, 600_000L);
            if (!aptRes.isSuccess()) {
                logger.warn(TAG, "APT bootstrap reported warnings/errors (rc=" + aptRes.exitCode + "): " + aptRes.combinedOutput());
            } else {
                logger.success(TAG, "Base APT packages installed successfully.");
            }

            report(callback, 97, "Creating Linux user '" + LinuxUserManager.DEFAULT_USER + "'…");
            userManager.ensureHamidUser(rootfsDir);

            // Run initial CHROOT verification command
            ShellUtils.CommandResult verifyChroot = executor.exec(rootfsDir, "echo HAMIDOS_CHROOT_OK", 10_000L);
            if (!verifyChroot.stdout.contains("HAMIDOS_CHROOT_OK")) {
                throw new IOException("Post-install CHROOT sanity echo failed");
            }

            report(callback, 100, "Debian 13 (Trixie) ARM64 ready!");
            logger.success(TAG, "Debian ARM64 installation completed and verified.");
            return true;

        } catch (IOException e) {
            logger.error(TAG, "Debian installation failed: " + e.getMessage());
            report(callback, 0, "Failed: " + e.getMessage());
            return false;
        }
    }

    private void report(InstallCallback callback, int pct, String stage) {
        if (callback != null) callback.onProgress(pct, stage);
    }
}
