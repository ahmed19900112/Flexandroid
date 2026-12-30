package com.debian.hamidos.process;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Monitors and safely terminates Linux processes whose rootfs matches HamidOS's Debian CHROOT.
 * Never kills Android host processes outside the chroot boundary.
 */
public class LinuxProcessManager {

    private static final String TAG = "LinuxProcessManager";
    private final RootManager rootManager;
    private final Logger logger = Logger.get();

    public LinuxProcessManager(RootManager rootManager) {
        this.rootManager = rootManager;
    }

    /**
     * Lists PIDs of running processes whose /proc/<pid>/root symlink points to the Debian rootfs.
     */
    public String listChrootPids(String rootfsDir) {
        String cmd = "for p in /proc/[0-9]*; do "
                + "r=$(readlink \"$p/root\" 2>/dev/null); "
                + "if [ \"$r\" = " + ShellUtils.shellQuote(rootfsDir) + " ]; then "
                + "basename \"$p\"; fi; done";
        ShellUtils.CommandResult res = rootManager.execRoot(cmd, 10_000L);
        return res.stdout.trim();
    }

    public int countChrootProcesses(String rootfsDir) {
        String pids = listChrootPids(rootfsDir);
        if (pids.isEmpty()) return 0;
        return pids.split("\\s+").length;
    }

    /**
     * Gracefully sends SIGTERM then SIGKILL to processes strictly inside the Debian rootfs.
     */
    public boolean stopChrootProcesses(String rootfsDir) {
        String pids = listChrootPids(rootfsDir);
        if (pids.isEmpty()) {
            logger.info(TAG, "No active CHROOT processes to stop.");
            return true;
        }
        logger.info(TAG, "Stopping CHROOT PIDs (SIGTERM): " + pids.replace('\n', ' '));
        String termCmd = "for p in /proc/[0-9]*; do "
                + "r=$(readlink \"$p/root\" 2>/dev/null); "
                + "if [ \"$r\" = " + ShellUtils.shellQuote(rootfsDir) + " ]; then "
                + "kill -TERM \"$(basename \"$p\")\" 2>/dev/null; fi; done";
        rootManager.execRoot(termCmd, 8_000L);

        try {
            Thread.sleep(600);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }

        String remaining = listChrootPids(rootfsDir);
        if (!remaining.isEmpty()) {
            logger.warn(TAG, "Force-stopping stubborn CHROOT PIDs (SIGKILL): " + remaining.replace('\n', ' '));
            String killCmd = "for p in /proc/[0-9]*; do "
                    + "r=$(readlink \"$p/root\" 2>/dev/null); "
                    + "if [ \"$r\" = " + ShellUtils.shellQuote(rootfsDir) + " ]; then "
                    + "kill -KILL \"$(basename \"$p\")\" 2>/dev/null; fi; done";
            rootManager.execRoot(killCmd, 8_000L);
        }

        return listChrootPids(rootfsDir).isEmpty();
    }
}
