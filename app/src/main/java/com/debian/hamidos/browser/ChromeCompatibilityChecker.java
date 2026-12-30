package com.debian.hamidos.browser;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.chroot.LinuxNamespaceManager;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Investigates Google Chrome security sandbox compatibility inside Android CHROOT.
 * Deliberately does NOT enable --no-sandbox by default; reports exact kernel limitations.
 */
public class ChromeCompatibilityChecker {

    private static final String TAG = "ChromeCompat";
    private final RootManager rootManager;
    private final ChrootExecutor executor;
    private final LinuxNamespaceManager namespaceManager;
    private final Logger logger = Logger.get();

    public ChromeCompatibilityChecker(RootManager rootManager, ChrootExecutor executor) {
        this.rootManager = rootManager;
        this.executor = executor;
        this.namespaceManager = new LinuxNamespaceManager(rootManager);
    }

    public static final class SandboxReport {
        public final boolean setuidSandboxPresent;
        public final boolean setuidSandboxMode4755;
        public final boolean userNamespacesSupported;
        public final boolean shmAvailable;
        public final boolean seccompDetected;
        public final String summary;

        public SandboxReport(
                boolean setuidSandboxPresent,
                boolean setuidSandboxMode4755,
                boolean userNamespacesSupported,
                boolean shmAvailable,
                boolean seccompDetected,
                String summary
        ) {
            this.setuidSandboxPresent = setuidSandboxPresent;
            this.setuidSandboxMode4755 = setuidSandboxMode4755;
            this.userNamespacesSupported = userNamespacesSupported;
            this.shmAvailable = shmAvailable;
            this.seccompDetected = seccompDetected;
            this.summary = summary;
        }
    }

    public SandboxReport checkSandboxCompatibility(String rootfsDir) {
        String sandboxPath = "/opt/google/chrome/chrome-sandbox";
        ShellUtils.CommandResult sbRes = executor.exec(
                rootfsDir,
                "if [ -e " + sandboxPath + " ]; then stat -c '%a %U:%G' " + sandboxPath + "; else echo MISSING; fi",
                10_000L
        );
        String sbOut = sbRes.stdout.trim();
        boolean sbPresent = !sbOut.isEmpty() && !sbOut.equals("MISSING");
        boolean sbSetuid = sbOut.startsWith("4755") && sbOut.contains("root:root");

        String nsInfo = namespaceManager.inspectUserNamespaces();
        boolean userNsOk = nsInfo.contains("user")
                && !nsInfo.contains("unprivileged_userns_clone=0")
                && !nsInfo.contains("max_user_namespaces=0");

        ShellUtils.CommandResult shmRes = executor.exec(
                rootfsDir,
                "df -h /dev/shm 2>/dev/null | tail -n 1",
                8_000L
        );
        boolean shmOk = shmRes.isSuccess() && !shmRes.stdout.trim().isEmpty();

        ShellUtils.CommandResult seccompRes = rootManager.execRoot(
                "grep -i '^Seccomp:' /proc/self/status 2>/dev/null || echo 'Seccomp: n/a'",
                5_000L
        );
        boolean seccomp = seccompRes.stdout.contains("1") || seccompRes.stdout.contains("2");

        StringBuilder summary = new StringBuilder();
        summary.append("chrome-sandbox: ").append(sbPresent ? sbOut : "missing")
                .append(sbSetuid ? " (setuid OK)" : " (needs 4755 root:root for SUID sandbox)").append('\n');
        summary.append("User namespaces: ").append(userNsOk ? "available" : "restricted by kernel")
                .append(" [").append(nsInfo.replace('\n', ' ')).append("]\n");
        summary.append("/dev/shm: ").append(shmOk ? shmRes.stdout.trim() : "unavailable").append('\n');
        summary.append("Seccomp host status: ").append(seccompRes.stdout.trim()).append('\n');
        if (!userNsOk && !sbSetuid) {
            summary.append("Note: Chrome's sandbox cannot initialize with current kernel/SUID state. "
                    + "HamidOS does NOT pass --no-sandbox automatically.");
        } else {
            summary.append("Note: Sandbox prerequisites appear viable for tested launch inside CHROOT.");
        }

        logger.info(TAG, "Sandbox report:\n" + summary);
        return new SandboxReport(sbPresent, sbSetuid, userNsOk, shmOk, seccomp, summary.toString());
    }
}
