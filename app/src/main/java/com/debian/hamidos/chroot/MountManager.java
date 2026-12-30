package com.debian.hamidos.chroot;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Manages safe, selective CHROOT filesystem mounts with persistent ownership tracking
 * and strict reverse-order unmounting.
 *
 * Security invariants:
 * - Never blindly bind-mounts entire Android /dev (no raw block devices exposed).
 * - Never modifies or remounts Android system partitions.
 * - Never unmounts paths outside the configured HamidOS rootfs directory.
 */
public class MountManager {

    private static final String TAG = "MountManager";
    private static final String OWNER_TOKEN = "hamidos-phase1";

    private static final String[] SAFE_DEV_NODES = {
            "/dev/null",
            "/dev/zero",
            "/dev/full",
            "/dev/random",
            "/dev/urandom",
            "/dev/tty",
            "/dev/console"
    };

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final LinuxNamespaceManager namespaceManager;
    private final Logger logger = Logger.get();

    public MountManager(RootManager rootManager, StorageManager storageManager) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.namespaceManager = new LinuxNamespaceManager(rootManager);
    }

    public synchronized boolean mountAll() {
        String rootfs = storageManager.getRootfsDir();
        if (!ShellUtils.isSafeAbsolutePath(rootfs) || rootfs.equals("/")) {
            logger.error(TAG, "Refusing to mount unsafe rootfs path: " + rootfs);
            return false;
        }
        if (!rootManager.requireRootOrLog()) {
            logger.error(TAG, "Cannot mount filesystems without verified root (UID 0).");
            return false;
        }

        logger.info(TAG, "Preparing selective CHROOT mounts inside " + rootfs);
        List<MountRecord> active = loadLedger();

        // Ensure base mount directories exist inside Debian rootfs
        String prepCmd = "mkdir -p "
                + q(rootfs + "/dev") + " "
                + q(rootfs + "/dev/pts") + " "
                + q(rootfs + "/dev/shm") + " "
                + q(rootfs + "/proc") + " "
                + q(rootfs + "/sys") + " "
                + q(rootfs + "/run");
        ShellUtils.CommandResult prepRes = rootManager.execRoot(prepCmd, 10_000L);
        if (!prepRes.isSuccess()) {
            logger.error(TAG, "Failed preparing mountpoint directories: " + prepRes.combinedOutput());
            return false;
        }

        // 1. /dev as clean isolated tmpfs (avoids exposing Android block devices)
        if (!ensureMounted(active, rootfs + "/dev", "tmpfs", "tmpfs",
                "mode=755,nosuid,size=64m", "mount -t tmpfs -o mode=755,nosuid,size=64m tmpfs " + q(rootfs + "/dev"))) {
            return false;
        }
        namespaceManager.supportsPrivatePropagation(rootfs + "/dev");

        // Ensure /dev subdirectories after tmpfs mount
        rootManager.execRoot("mkdir -p " + q(rootfs + "/dev/pts") + " " + q(rootfs + "/dev/shm"), 5_000L);

        // Selectively bind safe character device nodes only
        for (String devNode : SAFE_DEV_NODES) {
            String target = rootfs + devNode;
            ShellUtils.CommandResult exists = rootManager.execRoot("test -c " + q(devNode), 3_000L);
            if (!exists.isSuccess()) continue;
            rootManager.execRoot("touch " + q(target), 3_000L);
            ensureMounted(active, target, devNode, "bind", "bind",
                    "mount --bind " + q(devNode) + " " + q(target));
        }

        // Standard /dev symlinks required by POSIX & glibc
        String linkCmd = ""
                + "ln -sfn /proc/self/fd " + q(rootfs + "/dev/fd") + "; "
                + "ln -sfn /proc/self/fd/0 " + q(rootfs + "/dev/stdin") + "; "
                + "ln -sfn /proc/self/fd/1 " + q(rootfs + "/dev/stdout") + "; "
                + "ln -sfn /proc/self/fd/2 " + q(rootfs + "/dev/stderr");
        rootManager.execRoot(linkCmd, 5_000L);

        // Optional /dev/ptmx symlink or bind
        ShellUtils.CommandResult ptmxCheck = rootManager.execRoot("test -c /dev/ptmx", 3_000L);
        if (ptmxCheck.isSuccess()) {
            rootManager.execRoot("touch " + q(rootfs + "/dev/ptmx"), 3_000L);
            ensureMounted(active, rootfs + "/dev/ptmx", "/dev/ptmx", "bind", "bind",
                    "mount --bind /dev/ptmx " + q(rootfs + "/dev/ptmx"));
        }

        // 2. /dev/pts (required for pseudo-terminals / interactive shells)
        String devptsTarget = rootfs + "/dev/pts";
        if (!ensureMounted(active, devptsTarget, "devpts", "devpts",
                "gid=5,mode=620,ptmxmode=0666",
                "mount -t devpts -o gid=5,mode=620,ptmxmode=0666 devpts " + q(devptsTarget)
                        + " || mount --bind /dev/pts " + q(devptsTarget))) {
            logger.warn(TAG, "devpts mount failed; interactive PTY may be limited.");
        }

        // 3. /dev/shm (shared memory for Chrome, PulseAudio, DBus)
        String shmTarget = rootfs + "/dev/shm";
        if (!ensureMounted(active, shmTarget, "tmpfs", "tmpfs",
                "mode=1777,nosuid,nodev,size=256m",
                "mount -t tmpfs -o mode=1777,nosuid,nodev,size=256m tmpfs " + q(shmTarget))) {
            return false;
        }

        // 4. /proc
        String procTarget = rootfs + "/proc";
        if (!ensureMounted(active, procTarget, "proc", "proc",
                "nosuid,nodev,noexec",
                "mount -t proc -o nosuid,nodev,noexec proc " + q(procTarget)
                        + " || mount -t proc proc " + q(procTarget))) {
            return false;
        }

        // 5. /sys (read-only preferred for safety)
        String sysTarget = rootfs + "/sys";
        if (!ensureMounted(active, sysTarget, "sysfs", "sysfs",
                "ro,nosuid,nodev,noexec",
                "mount -t sysfs -o ro,nosuid,nodev,noexec sysfs " + q(sysTarget)
                        + " || mount -o bind,ro /sys " + q(sysTarget)
                        + " || mount -t sysfs sysfs " + q(sysTarget))) {
            logger.warn(TAG, "sysfs mount failed (check SELinux policy).");
        }

        // 6. /run (runtime tmpfs for dbus, sockets, locks)
        String runTarget = rootfs + "/run";
        if (!ensureMounted(active, runTarget, "tmpfs", "tmpfs",
                "mode=755,nosuid,nodev,size=64m",
                "mount -t tmpfs -o mode=755,nosuid,nodev,size=64m tmpfs " + q(runTarget))) {
            return false;
        }

        saveLedger(active);
        logger.success(TAG, "All core CHROOT mounts verified (" + active.size() + " tracked mounts).");
        return verifyCoreMountsMounted();
    }

    /**
     * Unmounts strictly HamidOS-owned mounts inside the rootfs in reverse order.
     */
    public synchronized boolean unmountAllReverse() {
        String rootfs = storageManager.getRootfsDir();
        if (!ShellUtils.isSafeAbsolutePath(rootfs) || rootfs.equals("/")) {
            return false;
        }
        List<MountRecord> tracked = loadLedger();
        Collections.reverse(tracked);

        boolean allOk = true;
        String safePrefix = rootfs + "/";
        for (MountRecord record : tracked) {
            if (!OWNER_TOKEN.equals(record.ownerToken)) continue;
            if (!record.targetPath.startsWith(safePrefix)) {
                logger.warn(TAG, "Skipping unmount outside rootfs boundary: " + record.targetPath);
                continue;
            }
            if (!isMounted(record.targetPath)) {
                continue;
            }
            logger.info(TAG, "Unmounting " + record.targetPath);
            ShellUtils.CommandResult res = rootManager.execRoot("umount " + q(record.targetPath), 10_000L);
            if (!res.isSuccess() && isMounted(record.targetPath)) {
                logger.warn(TAG, "Standard umount busy on " + record.targetPath + ", retrying lazy umount (-l)…");
                res = rootManager.execRoot("umount -l " + q(record.targetPath), 10_000L);
            }
            if (isMounted(record.targetPath)) {
                logger.error(TAG, "FAILED to unmount " + record.targetPath + ": " + res.combinedOutput());
                allOk = false;
            }
        }

        // Also check any known core mount left behind inside rootfs (never touching Android host)
        String[] fallbackOrder = {"/run", "/sys", "/proc", "/dev/shm", "/dev/pts", "/dev/ptmx", "/dev"};
        for (String rel : fallbackOrder) {
            String target = rootfs + rel;
            if (target.startsWith(safePrefix) && isMounted(target)) {
                rootManager.execRoot("umount " + q(target) + " || umount -l " + q(target), 8_000L);
                if (isMounted(target)) {
                    logger.error(TAG, "Remaining active mount could not be unmounted: " + target);
                    allOk = false;
                }
            }
        }

        if (allOk) {
            saveLedger(new ArrayList<>());
            logger.success(TAG, "All HamidOS CHROOT mounts cleanly unmounted.");
        }
        return allOk;
    }

    public boolean verifyCoreMountsMounted() {
        String rootfs = storageManager.getRootfsDir();
        String[] required = {"/dev", "/dev/pts", "/dev/shm", "/proc", "/sys", "/run"};
        boolean allMounted = true;
        for (String rel : required) {
            boolean mounted = isMounted(rootfs + rel);
            if (!mounted) {
                logger.warn(TAG, "Mount verification failed for " + rootfs + rel);
                allMounted = false;
            }
        }
        return allMounted;
    }

    public boolean isMounted(String targetPath) {
        if (!ShellUtils.isSafeAbsolutePath(targetPath)) return false;
        ShellUtils.CommandResult res = rootManager.execRoot(
                "grep -qs " + q(" " + targetPath + " ") + " /proc/mounts && echo YES || echo NO",
                4_000L
        );
        return res.stdout.trim().equals("YES");
    }

    public List<MountRecord> getTrackedMounts() {
        return loadLedger();
    }

    private boolean ensureMounted(
            List<MountRecord> active,
            String target,
            String source,
            String fsType,
            String options,
            String mountCmd
    ) {
        if (isMounted(target)) {
            logger.info(TAG, "Already mounted: " + target);
            addRecordIfMissing(active, new MountRecord(target, source, fsType, options, OWNER_TOKEN, System.currentTimeMillis()));
            return true;
        }
        ShellUtils.CommandResult res = rootManager.execRoot(mountCmd, 10_000L);
        if (!isMounted(target)) {
            logger.error(TAG, "Failed mounting " + target + " (" + fsType + "): " + res.combinedOutput());
            return false;
        }
        logger.success(TAG, "Mounted " + target + " [" + fsType + "]");
        addRecordIfMissing(active, new MountRecord(target, source, fsType, options, OWNER_TOKEN, System.currentTimeMillis()));
        saveLedger(active);
        return true;
    }

    private void addRecordIfMissing(List<MountRecord> list, MountRecord record) {
        for (MountRecord existing : list) {
            if (existing.targetPath.equals(record.targetPath)) return;
        }
        list.add(record);
    }

    private List<MountRecord> loadLedger() {
        File ledger = storageManager.getMountLedgerFile();
        String text = FileUtils.readTextOrEmpty(ledger);
        List<MountRecord> list = new ArrayList<>();
        if (text.isEmpty()) return list;
        for (String line : text.split("\\r?\\n")) {
            MountRecord r = MountRecord.deserialize(line);
            if (r != null) list.add(r);
        }
        return list;
    }

    private void saveLedger(List<MountRecord> records) {
        StringBuilder sb = new StringBuilder();
        for (MountRecord r : records) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(r.serialize());
        }
        try {
            FileUtils.writeTextAtomic(storageManager.getMountLedgerFile(), sb.toString());
        } catch (IOException e) {
            logger.warn(TAG, "Could not persist mount ledger: " + e.getMessage());
        }
    }

    private static String q(String s) {
        return ShellUtils.shellQuote(s);
    }
}
