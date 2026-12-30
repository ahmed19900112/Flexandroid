package com.debian.hamidos.chroot;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Inspects kernel namespace support and mount propagation behavior on the host Android kernel.
 * Does NOT alter kernel security settings or SELinux state.
 */
public class LinuxNamespaceManager {

    private static final String TAG = "LinuxNamespaceManager";
    private final RootManager rootManager;
    private final Logger logger = Logger.get();

    public LinuxNamespaceManager(RootManager rootManager) {
        this.rootManager = rootManager;
    }

    public boolean supportsPrivatePropagation(String mountPoint) {
        ShellUtils.CommandResult res = rootManager.execRoot(
                "mount --make-rprivate " + ShellUtils.shellQuote(mountPoint) + " 2>&1 || mount --make-private " + ShellUtils.shellQuote(mountPoint) + " 2>&1",
                5_000L
        );
        if (res.isSuccess()) {
            logger.info(TAG, "Set private mount propagation on " + mountPoint);
            return true;
        }
        logger.warn(TAG, "Mount propagation change skipped/unsupported on " + mountPoint + ": " + res.combinedOutput());
        return false;
    }

    public String inspectUserNamespaces() {
        ShellUtils.CommandResult res = rootManager.execRoot(
                "echo 'unprivileged_userns_clone='$(cat /proc/sys/kernel/unprivileged_userns_clone 2>/dev/null || echo n/a); "
                        + "echo 'max_user_namespaces='$(cat /proc/sys/user/max_user_namespaces 2>/dev/null || echo n/a); "
                        + "ls -1 /proc/self/ns 2>/dev/null | tr '\\n' ' '",
                5_000L
        );
        return res.combinedOutput().trim();
    }
}
