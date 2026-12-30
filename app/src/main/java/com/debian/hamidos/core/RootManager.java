package com.debian.hamidos.core;

import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Facade managing root verification state and safe privileged command execution.
 */
public class RootManager {

    private final RootChecker rootChecker;
    private volatile SystemCapabilities cachedCapabilities;

    public RootManager(StorageManager storageManager) {
        this.rootChecker = new RootChecker(storageManager);
    }

    public SystemCapabilities checkRoot() {
        SystemCapabilities caps = rootChecker.runFullCheck();
        cachedCapabilities = caps;
        return caps;
    }

    public SystemCapabilities getCachedCapabilities() {
        return cachedCapabilities;
    }

    public boolean isRootGranted() {
        SystemCapabilities caps = cachedCapabilities;
        return caps != null && caps.rootGranted && caps.effectiveUid == 0;
    }

    public String getSuBinaryPath() {
        SystemCapabilities caps = cachedCapabilities;
        if (caps != null && caps.suBinaryPath != null && !caps.suBinaryPath.isEmpty()) {
            return caps.suBinaryPath;
        }
        return rootChecker.locateSuBinary();
    }

    public ShellUtils.CommandResult execRoot(String command) {
        return execRoot(command, 30_000L);
    }

    public ShellUtils.CommandResult execRoot(String command, long timeoutMs) {
        String su = getSuBinaryPath();
        if (su == null || su.isEmpty()) {
            return new ShellUtils.CommandResult(command, -1, "", "su binary not available", 0, false);
        }
        return ShellUtils.execRoot(su, command, timeoutMs);
    }

    public boolean requireRootOrLog() {
        if (isRootGranted()) return true;
        SystemCapabilities caps = checkRoot();
        return caps.rootGranted && caps.effectiveUid == 0;
    }
}
