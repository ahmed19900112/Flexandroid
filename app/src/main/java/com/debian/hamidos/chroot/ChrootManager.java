package com.debian.hamidos.chroot;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.process.LinuxProcessManager;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.util.UUID;

/**
 * Coordinates the full lifecycle of the real Debian CHROOT environment:
 * mount -> enter/verify -> session management -> stop processes -> reverse unmount.
 */
public class ChrootManager {

    private static final String TAG = "ChrootManager";

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final MountManager mountManager;
    private final ChrootExecutor executor;
    private final LinuxProcessManager processManager;
    private final Logger logger = Logger.get();

    private volatile ChrootSession activeSession;

    public ChrootManager(
            RootManager rootManager,
            StorageManager storageManager,
            MountManager mountManager,
            ChrootExecutor executor,
            LinuxProcessManager processManager
    ) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.mountManager = mountManager;
        this.executor = executor;
        this.processManager = processManager;
    }

    public boolean mountAll() {
        return mountManager.mountAll();
    }

    public boolean areCoreMountsActive() {
        return mountManager.verifyCoreMountsMounted();
    }

    public synchronized boolean startChroot() {
        String rootfs = storageManager.getRootfsDir();
        if (!rootManager.requireRootOrLog()) {
            logger.error(TAG, "Cannot start CHROOT: root access (UID 0) required.");
            return false;
        }
        if (!mountManager.mountAll()) {
            logger.error(TAG, "Cannot start CHROOT: filesystem mounts failed.");
            return false;
        }

        // Run mandatory real chroot sanity checks
        ShellUtils.CommandResult echoRes = executor.exec(rootfs, "echo HAMIDOS_CHROOT_OK", 10_000L);
        if (!echoRes.isSuccess() || !echoRes.stdout.contains("HAMIDOS_CHROOT_OK")) {
            logger.error(TAG, "CHROOT entry failed: " + echoRes.combinedOutput());
            return false;
        }
        ShellUtils.CommandResult unameRes = executor.execDirectBinary(rootfs, "/bin/uname", new String[]{"-m"}, 8_000L);
        ShellUtils.CommandResult idRes = executor.execDirectBinary(rootfs, "/usr/bin/id", null, 8_000L);
        logger.info(TAG, "Verified CHROOT uname -m: " + unameRes.stdout.trim() + " | id: " + idRes.stdout.trim());

        activeSession = new ChrootSession(UUID.randomUUID().toString().substring(0, 8), rootfs, System.currentTimeMillis());
        logger.success(TAG, "CHROOT session " + activeSession.sessionId + " is now RUNNING.");
        return true;
    }

    public synchronized boolean stopChroot() {
        String rootfs = storageManager.getRootfsDir();
        logger.info(TAG, "Shutting down CHROOT cleanly (preserving Debian rootfs & user data)…");

        boolean procsStopped = processManager.stopChrootProcesses(rootfs);
        boolean unmounted = mountManager.unmountAllReverse();

        if (activeSession != null) {
            activeSession.active = false;
            activeSession = null;
        }

        if (procsStopped && unmounted) {
            logger.success(TAG, "CHROOT stopped and all HamidOS mounts unmounted cleanly.");
            return true;
        }
        logger.warn(TAG, "CHROOT stop finished with warnings (procsStopped=" + procsStopped + ", unmounted=" + unmounted + ").");
        return false;
    }

    public boolean isRunning() {
        ChrootSession session = activeSession;
        return session != null && session.active && mountManager.verifyCoreMountsMounted();
    }

    public ChrootSession getActiveSession() {
        return activeSession;
    }

    public LinuxShell createInteractiveShell() {
        return new LinuxShell(executor, storageManager.getRootfsDir());
    }
}
