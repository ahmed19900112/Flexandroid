package com.debian.hamidos.browser;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.util.List;

/**
 * High-level manager checking Google Chrome ARM64 installation, version, ELF architecture,
 * missing shared libraries, and security sandbox compatibility.
 */
public class GoogleChromeManager {

    private static final String TAG = "ChromeManager";

    private final StorageManager storageManager;
    private final ChrootExecutor executor;
    private final ChromeDependencyChecker depChecker;
    private final ChromeCompatibilityChecker compatChecker;
    private final Logger logger = Logger.get();

    public GoogleChromeManager(
            RootManager rootManager,
            StorageManager storageManager,
            ChrootExecutor executor
    ) {
        this.storageManager = storageManager;
        this.executor = executor;
        this.depChecker = new ChromeDependencyChecker(executor);
        this.compatChecker = new ChromeCompatibilityChecker(rootManager, executor);
    }

    public static final class ChromeStatus {
        public final boolean installed;
        public final String version;
        public final String binaryArchInfo;
        public final List<String> missingLibraries;
        public final ChromeCompatibilityChecker.SandboxReport sandboxReport;
        public final String fullReport;

        public ChromeStatus(
                boolean installed,
                String version,
                String binaryArchInfo,
                List<String> missingLibraries,
                ChromeCompatibilityChecker.SandboxReport sandboxReport,
                String fullReport
        ) {
            this.installed = installed;
            this.version = version;
            this.binaryArchInfo = binaryArchInfo;
            this.missingLibraries = missingLibraries;
            this.sandboxReport = sandboxReport;
            this.fullReport = fullReport;
        }
    }

    public ChromeStatus verifyChrome() {
        String rootfs = storageManager.getRootfsDir();
        ShellUtils.CommandResult existsRes = executor.exec(
                rootfs,
                "test -x " + GoogleChromeInstaller.EXPECTED_EXECUTABLE
                        + " && dpkg -s " + GoogleChromeInstaller.EXPECTED_PACKAGE + " 2>/dev/null | grep -E '^Package:|^Version:|^Architecture:|^Status:'",
                15_000L
        );
        boolean installed = existsRes.isSuccess()
                && existsRes.stdout.contains("install ok installed")
                && existsRes.stdout.contains("arm64");

        if (!installed) {
            String msg = "Google Chrome Stable ARM64 is not installed at " + GoogleChromeInstaller.EXPECTED_EXECUTABLE;
            logger.info(TAG, msg);
            return new ChromeStatus(false, "", "", java.util.Collections.emptyList(), null, msg);
        }

        String version = "";
        for (String line : existsRes.stdout.split("\\r?\\n")) {
            if (line.startsWith("Version:")) {
                version = line.substring("Version:".length()).trim();
            }
        }

        String archInfo = depChecker.inspectBinaryArchitecture(rootfs, GoogleChromeInstaller.EXPECTED_INSTALL_DIR + "/chrome");
        List<String> missingLibs = depChecker.findMissingSharedLibraries(rootfs, GoogleChromeInstaller.EXPECTED_INSTALL_DIR + "/chrome");
        ChromeCompatibilityChecker.SandboxReport sandbox = compatChecker.checkSandboxCompatibility(rootfs);

        StringBuilder report = new StringBuilder();
        report.append("Package: ").append(GoogleChromeInstaller.EXPECTED_PACKAGE).append(" (").append(version).append(")\n");
        report.append("Executable: ").append(GoogleChromeInstaller.EXPECTED_EXECUTABLE).append('\n');
        report.append("Binary arch: ").append(archInfo).append('\n');
        report.append("Missing shared libs: ").append(missingLibs.size()).append('\n');
        for (String m : missingLibs) {
            report.append("  - ").append(m).append('\n');
        }
        report.append('\n').append(sandbox.summary);

        logger.success(TAG, "Chrome verification complete (version=" + version + ", missingLibs=" + missingLibs.size() + ")");
        return new ChromeStatus(true, version, archInfo, missingLibs, sandbox, report.toString());
    }
}
