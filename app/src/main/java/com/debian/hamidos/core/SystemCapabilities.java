package com.debian.hamidos.core;

/**
 * Immutable snapshot of detected root privileges, kernel capabilities, SELinux mode,
 * storage metrics, and architecture validation.
 */
public final class SystemCapabilities {

    public enum SelinuxMode {
        ENFORCING,
        PERMISSIVE,
        DISABLED,
        UNKNOWN
    }

    public final boolean suBinaryFound;
    public final String suBinaryPath;
    public final boolean rootGranted;
    public final int effectiveUid;
    public final String hostIdOutput;
    public final String rootIdOutput;
    public final String rootManagerName;
    public final SelinuxMode selinuxMode;
    public final String selinuxRaw;
    public final String kernelArch;
    public final boolean isArm64;
    public final boolean mountPermitted;
    public final boolean chrootPermitted;
    public final String chrootBinaryPath;
    public final String dfSummary;
    public final long availableStorageBytes;
    public final long totalStorageBytes;
    public final String mountOutputSample;
    public final String diagnosticMessage;
    public final long checkedAtMs;

    public SystemCapabilities(
            boolean suBinaryFound,
            String suBinaryPath,
            boolean rootGranted,
            int effectiveUid,
            String hostIdOutput,
            String rootIdOutput,
            String rootManagerName,
            SelinuxMode selinuxMode,
            String selinuxRaw,
            String kernelArch,
            boolean isArm64,
            boolean mountPermitted,
            boolean chrootPermitted,
            String chrootBinaryPath,
            String dfSummary,
            long availableStorageBytes,
            long totalStorageBytes,
            String mountOutputSample,
            String diagnosticMessage,
            long checkedAtMs
    ) {
        this.suBinaryFound = suBinaryFound;
        this.suBinaryPath = suBinaryPath;
        this.rootGranted = rootGranted;
        this.effectiveUid = effectiveUid;
        this.hostIdOutput = hostIdOutput;
        this.rootIdOutput = rootIdOutput;
        this.rootManagerName = rootManagerName;
        this.selinuxMode = selinuxMode;
        this.selinuxRaw = selinuxRaw;
        this.kernelArch = kernelArch;
        this.isArm64 = isArm64;
        this.mountPermitted = mountPermitted;
        this.chrootPermitted = chrootPermitted;
        this.chrootBinaryPath = chrootBinaryPath;
        this.dfSummary = dfSummary;
        this.availableStorageBytes = availableStorageBytes;
        this.totalStorageBytes = totalStorageBytes;
        this.mountOutputSample = mountOutputSample;
        this.diagnosticMessage = diagnosticMessage;
        this.checkedAtMs = checkedAtMs;
    }

    public boolean isReadyForChroot() {
        return suBinaryFound && rootGranted && effectiveUid == 0 && mountPermitted && chrootPermitted;
    }

    public boolean isReadyForDebianArm64() {
        return isReadyForChroot() && isArm64;
    }
}
