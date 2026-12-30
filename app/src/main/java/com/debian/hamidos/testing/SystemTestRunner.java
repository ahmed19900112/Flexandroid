package com.debian.hamidos.testing;

import com.debian.hamidos.browser.GoogleChromeManager;
import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.chroot.ChrootManager;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.core.SystemCapabilities;
import com.debian.hamidos.debian.DebianInstaller;
import com.debian.hamidos.graphics.GraphicsReadinessChecker;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Executes the real Phase 1 validation test suite (Tests A–E) and emits a structured report.
 * Never fakes passing results when prerequisites are unavailable.
 */
public class SystemTestRunner {

    private static final String TAG = "SystemTestRunner";

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final DebianInstaller debianInstaller;
    private final ChrootManager chrootManager;
    private final ChrootExecutor chrootExecutor;
    private final GoogleChromeManager chromeManager;
    private final GraphicsReadinessChecker graphicsChecker;
    private final Logger logger = Logger.get();

    public SystemTestRunner(
            RootManager rootManager,
            StorageManager storageManager,
            DebianInstaller debianInstaller,
            ChrootManager chrootManager,
            ChrootExecutor chrootExecutor,
            GoogleChromeManager chromeManager,
            GraphicsReadinessChecker graphicsChecker
    ) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.debianInstaller = debianInstaller;
        this.chrootManager = chrootManager;
        this.chrootExecutor = chrootExecutor;
        this.chromeManager = chromeManager;
        this.graphicsChecker = graphicsChecker;
    }

    public String runAllTests() {
        logger.info(TAG, "Running Phase 1 Validation Test Suite (Tests A–E)…");
        StringBuilder r = new StringBuilder();
        r.append("HAMIDOS PHASE 1 — VALIDATION TEST REPORT\n");
        r.append("========================================\n\n");

        // TEST A — ROOT
        SystemCapabilities caps = rootManager.checkRoot();
        boolean testA = caps.isReadyForChroot();
        r.append("TEST A — ROOT PRIVILEGES: ").append(testA ? "PASS" : "FAIL").append('\n');
        r.append("  su binary      : ").append(caps.suBinaryFound ? caps.suBinaryPath : "MISSING").append('\n');
        r.append("  UID == 0       : ").append(caps.effectiveUid == 0 ? "PASS (uid=0)" : "FAIL (uid=" + caps.effectiveUid + ")").append('\n');
        r.append("  Root manager   : ").append(caps.rootManagerName).append('\n');
        r.append("  SELinux        : ").append(caps.selinuxMode.name()).append('\n');
        r.append("  Mount allowed  : ").append(caps.mountPermitted ? "YES" : "NO").append('\n');
        r.append("  Chroot allowed : ").append(caps.chrootPermitted ? "YES" : "NO").append('\n');
        r.append("  Host arch      : ").append(caps.kernelArch).append(caps.isArm64 ? " (ARM64 OK)" : " (NOT ARM64)").append('\n');
        r.append("  Free storage   : ").append(FileUtils.formatBytes(caps.availableStorageBytes)).append("\n\n");

        // TEST B — DEBIAN
        boolean debInstalled = caps.rootGranted && debianInstaller.isDebianInstalled();
        String dpkgArch = "n/a";
        if (debInstalled) {
            ShellUtils.CommandResult a = chrootExecutor.exec(storageManager.getRootfsDir(), "dpkg --print-architecture", 10_000L);
            dpkgArch = a.stdout.trim();
        }
        boolean testB = debInstalled && "arm64".equals(dpkgArch);
        r.append("TEST B — DEBIAN ARM64 ROOTFS: ").append(testB ? "PASS" : "FAIL").append('\n');
        r.append("  RootFS path    : ").append(storageManager.getRootfsDir()).append('\n');
        r.append("  Installed      : ").append(debInstalled ? "YES" : "NO").append('\n');
        r.append("  dpkg arch      : ").append(dpkgArch).append("\n\n");

        // TEST C — CHROOT
        boolean mounted = caps.rootGranted && chrootManager.areCoreMountsActive();
        boolean echoOk = false;
        String chrootUname = "n/a";
        if (mounted && debInstalled) {
            ShellUtils.CommandResult e = chrootExecutor.exec(storageManager.getRootfsDir(), "echo HAMIDOS_CHROOT_OK", 10_000L);
            echoOk = e.stdout.contains("HAMIDOS_CHROOT_OK");
            ShellUtils.CommandResult u = chrootExecutor.execDirectBinary(storageManager.getRootfsDir(), "/bin/uname", new String[]{"-m"}, 8_000L);
            chrootUname = u.stdout.trim();
        }
        boolean testC = mounted && echoOk;
        r.append("TEST C — REAL CHROOT: ").append(testC ? "PASS" : "FAIL").append('\n');
        r.append("  Core mounts    : ").append(mounted ? "ACTIVE" : "INACTIVE").append('\n');
        r.append("  Sanity echo    : ").append(echoOk ? "HAMIDOS_CHROOT_OK" : "FAILED / SKIPPED").append('\n');
        r.append("  CHROOT uname   : ").append(chrootUname).append("\n\n");

        // TEST D — GOOGLE CHROME
        GoogleChromeManager.ChromeStatus chrome = (mounted && debInstalled)
                ? chromeManager.verifyChrome()
                : null;
        boolean testD = chrome != null && chrome.installed && chrome.missingLibraries.isEmpty();
        r.append("TEST D — OFFICIAL GOOGLE CHROME ARM64: ").append(testD ? "PASS" : "FAIL / PENDING").append('\n');
        if (chrome == null) {
            r.append("  Skipped (start Debian CHROOT first).\n\n");
        } else {
            r.append("  Installed      : ").append(chrome.installed ? "YES (" + chrome.version + ")" : "NO").append('\n');
            r.append("  Missing libs   : ").append(chrome.missingLibraries.size()).append("\n\n");
        }

        // TEST E — GRAPHICAL READINESS
        GraphicsReadinessChecker.GraphicsReport gfx = (caps.rootGranted)
                ? graphicsChecker.inspect()
                : null;
        r.append("TEST E — GRAPHICAL READINESS: ").append(gfx != null ? "INSPECTED" : "SKIPPED (needs root)").append('\n');
        if (gfx != null) {
            r.append(gfx.summary).append('\n');
        }

        String result = r.toString();
        logger.info(TAG, "Test Suite finished.");
        return result;
    }
}
