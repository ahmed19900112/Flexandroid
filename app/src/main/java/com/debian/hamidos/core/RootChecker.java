package com.debian.hamidos.core;

import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;
import java.util.Locale;

/**
 * Performs comprehensive, genuine root and kernel capability verification:
 * - id, which su, su -c id (strict UID == 0 verification)
 * - Root manager detection (Magisk / KernelSU / APatch / SuperSU)
 * - SELinux mode (getenforce)
 * - CPU architecture (uname -m)
 * - mount & chroot capability checks
 * - df -h storage overview
 * Never attempts to root the device automatically.
 */
public class RootChecker {

    private static final String TAG = "RootChecker";

    private static final String[] KNOWN_SU_PATHS = {
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/magisk/.core/bin/su",
            "/debug_ramdisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su"
    };

    private final StorageManager storageManager;
    private final Logger logger = Logger.get();

    public RootChecker(StorageManager storageManager) {
        this.storageManager = storageManager;
    }

    public SystemCapabilities runFullCheck() {
        logger.info(TAG, "Starting full root & system capability verification…");

        ShellUtils.CommandResult hostId = ShellUtils.execHost("id");
        logger.cmd(TAG, "id -> rc=" + hostId.exitCode + " out=" + hostId.stdout.trim());

        ShellUtils.CommandResult unameRes = ShellUtils.execHost("uname -m");
        String kernelArch = unameRes.isSuccess() ? unameRes.stdout.trim() : "unknown";
        boolean isArm64 = isArm64Arch(kernelArch);
        logger.cmd(TAG, "uname -m -> " + kernelArch + " (arm64=" + isArm64 + ")");

        ShellUtils.CommandResult getenforceRes = ShellUtils.execHost("getenforce");
        String selinuxRaw = getenforceRes.combinedOutput().trim();
        SystemCapabilities.SelinuxMode selinuxMode = parseSelinux(selinuxRaw);
        logger.cmd(TAG, "getenforce -> " + (selinuxRaw.isEmpty() ? "UNKNOWN" : selinuxRaw));

        String suPath = locateSuBinary();
        boolean suFound = suPath != null;
        logger.info(TAG, suFound ? "su binary located at: " + suPath : "su binary NOT found on device.");

        boolean rootGranted = false;
        int effectiveUid = -1;
        String rootIdOut = "";
        String rootManagerName = "None detected";
        boolean mountPermitted = false;
        boolean chrootPermitted = false;
        String chrootBinary = "";
        String dfSummary = "";
        String mountSample = "";

        if (suFound) {
            ShellUtils.CommandResult rootId = ShellUtils.execRoot(suPath, "id", 15_000L);
            rootIdOut = rootId.combinedOutput().trim();
            effectiveUid = ShellUtils.parseUidFromIdOutput(rootId.stdout);
            rootGranted = rootId.isSuccess() && effectiveUid == 0;
            logger.cmd(TAG, "su -c id -> rc=" + rootId.exitCode + " uid=" + effectiveUid + " out=" + rootIdOut);

            if (rootGranted) {
                rootManagerName = detectRootManager(suPath);
                logger.info(TAG, "Root manager detected: " + rootManagerName);

                // Re-read SELinux as root if host getenforce was restricted
                if (selinuxMode == SystemCapabilities.SelinuxMode.UNKNOWN) {
                    ShellUtils.CommandResult rootEnf = ShellUtils.execRoot(suPath, "getenforce", 5_000L);
                    if (!rootEnf.combinedOutput().trim().isEmpty()) {
                        selinuxRaw = rootEnf.combinedOutput().trim();
                        selinuxMode = parseSelinux(selinuxRaw);
                    }
                }

                // Check mount command execution
                ShellUtils.CommandResult mountRes = ShellUtils.execRoot(suPath, "mount", 10_000L);
                mountPermitted = mountRes.isSuccess() && !mountRes.stdout.trim().isEmpty();
                if (mountPermitted) {
                    String[] lines = mountRes.stdout.split("\n");
                    StringBuilder sample = new StringBuilder();
                    for (int i = 0; i < Math.min(lines.length, 6); i++) {
                        if (sample.length() > 0) sample.append('\n');
                        sample.append(lines[i]);
                    }
                    mountSample = sample.toString();
                }
                logger.cmd(TAG, "mount -> permitted=" + mountPermitted + " (rc=" + mountRes.exitCode + ")");

                // Check chroot binary existence & executability as root
                ShellUtils.CommandResult chrootCheck = ShellUtils.execRoot(
                        suPath,
                        "which chroot || ls -1 /system/bin/chroot /system/xbin/chroot /bin/chroot /usr/bin/chroot 2>/dev/null | head -n 1",
                        5_000L
                );
                chrootBinary = chrootCheck.stdout.trim();
                if (chrootCheck.isSuccess() && !chrootBinary.isEmpty()) {
                    ShellUtils.CommandResult chrootTest = ShellUtils.execRoot(
                            suPath,
                            "chroot --help >/dev/null 2>&1; echo EXIT:$?",
                            5_000L
                    );
                    // Even busybox/toybox chroot exits 0 or 1 on --help when permitted
                    chrootPermitted = chrootTest.stdout.contains("EXIT:") && !chrootTest.stderr.toLowerCase(Locale.US).contains("permission denied");
                }
                logger.cmd(TAG, "chroot -> binary=" + chrootBinary + " permitted=" + chrootPermitted);

                // Check df -h
                ShellUtils.CommandResult dfRes = ShellUtils.execRoot(suPath, "df -h /data 2>/dev/null || df -h", 10_000L);
                dfSummary = dfRes.combinedOutput().trim();
                logger.cmd(TAG, "df -h -> " + dfSummary.replace('\n', ' '));
            }
        }

        if (dfSummary.isEmpty()) {
            ShellUtils.CommandResult hostDf = ShellUtils.execHost("df -h /data 2>/dev/null || df -h");
            dfSummary = hostDf.combinedOutput().trim();
        }

        long availBytes = storageManager.getAvailableDataBytes();
        long totalBytes = storageManager.getTotalDataBytes();

        String diagnostic = buildDiagnostic(suFound, rootGranted, effectiveUid, isArm64, kernelArch,
                mountPermitted, chrootPermitted, selinuxMode, availBytes);

        if (rootGranted) {
            logger.success(TAG, diagnostic);
        } else {
            logger.error(TAG, diagnostic);
        }

        return new SystemCapabilities(
                suFound,
                suPath == null ? "" : suPath,
                rootGranted,
                effectiveUid,
                hostId.combinedOutput().trim(),
                rootIdOut,
                rootManagerName,
                selinuxMode,
                selinuxRaw,
                kernelArch,
                isArm64,
                mountPermitted,
                chrootPermitted,
                chrootBinary,
                dfSummary,
                availBytes,
                totalBytes,
                mountSample,
                diagnostic,
                System.currentTimeMillis()
        );
    }

    public String locateSuBinary() {
        ShellUtils.CommandResult whichRes = ShellUtils.execHost("which su");
        if (whichRes.isSuccess()) {
            String path = whichRes.stdout.trim().split("\\s+")[0];
            if (!path.isEmpty()) return path;
        }
        for (String candidate : KNOWN_SU_PATHS) {
            File f = new File(candidate);
            if (f.exists()) {
                return candidate;
            }
        }
        return null;
    }

    private String detectRootManager(String suPath) {
        ShellUtils.CommandResult magisk = ShellUtils.execRoot(suPath, "magisk -V 2>/dev/null || magisk -v 2>/dev/null", 5_000L);
        if (magisk.isSuccess() && !magisk.stdout.trim().isEmpty()) {
            return "Magisk (" + magisk.stdout.trim() + ")";
        }
        ShellUtils.CommandResult ksu = ShellUtils.execRoot(suPath, "if [ -d /data/adb/ksu ]; then echo KSU; fi", 5_000L);
        if (ksu.stdout.contains("KSU")) {
            return "KernelSU";
        }
        ShellUtils.CommandResult apatch = ShellUtils.execRoot(suPath, "if [ -d /data/adb/ap ]; then echo APATCH; fi", 5_000L);
        if (apatch.stdout.contains("APATCH")) {
            return "APatch";
        }
        ShellUtils.CommandResult suVer = ShellUtils.execRoot(suPath, "su -v 2>/dev/null", 5_000L);
        String ver = suVer.stdout.trim();
        if (!ver.isEmpty()) {
            if (ver.toUpperCase(Locale.US).contains("MAGISK")) return "Magisk (" + ver + ")";
            if (ver.toUpperCase(Locale.US).contains("SUPERSU")) return "SuperSU (" + ver + ")";
            return "su (" + ver + ")";
        }
        return "Generic su";
    }

    public static SystemCapabilities.SelinuxMode parseSelinux(String raw) {
        if (raw == null) return SystemCapabilities.SelinuxMode.UNKNOWN;
        String lower = raw.trim().toLowerCase(Locale.US);
        if (lower.contains("enforcing")) return SystemCapabilities.SelinuxMode.ENFORCING;
        if (lower.contains("permissive")) return SystemCapabilities.SelinuxMode.PERMISSIVE;
        if (lower.contains("disabled")) return SystemCapabilities.SelinuxMode.DISABLED;
        return SystemCapabilities.SelinuxMode.UNKNOWN;
    }

    public static boolean isArm64Arch(String arch) {
        if (arch == null) return false;
        String norm = arch.trim().toLowerCase(Locale.US);
        return norm.equals("aarch64") || norm.equals("arm64") || norm.equals("arm64-v8a");
    }

    private String buildDiagnostic(
            boolean suFound,
            boolean rootGranted,
            int uid,
            boolean isArm64,
            String arch,
            boolean mountOk,
            boolean chrootOk,
            SystemCapabilities.SelinuxMode selinux,
            long availBytes
    ) {
        if (!suFound) {
            return "Root unavailable: no su binary found. HamidOS never attempts to root your device.";
        }
        if (!rootGranted || uid != 0) {
            return "Root denied or invalid UID (" + uid + "). Grant superuser permission to HamidOS and retry.";
        }
        StringBuilder sb = new StringBuilder("Root verified (UID 0).");
        if (!isArm64) {
            sb.append(" Warning: host kernel arch is ").append(arch).append(" (arm64/aarch64 required for Debian ARM64).");
        }
        if (!mountOk) {
            sb.append(" Warning: mount command returned restricted/empty output.");
        }
        if (!chrootOk) {
            sb.append(" Warning: chroot binary missing or restricted.");
        }
        if (selinux == SystemCapabilities.SelinuxMode.ENFORCING) {
            sb.append(" SELinux is Enforcing (mount/chroot policies may restrict device nodes).");
        }
        if (availBytes >= 0 && availBytes < StorageManager.MIN_RECOMMENDED_FREE_BYTES) {
            sb.append(" Low storage: ").append(FileUtils.formatBytes(availBytes)).append(" free (3 GB+ recommended).");
        }
        return sb.toString();
    }
}
