package com.debian.hamidos.process;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.ShellUtils;

/**
 * High-level command runner dispatching commands into the active Debian CHROOT environment.
 */
public class LinuxCommandExecutor {

    private final ChrootExecutor chrootExecutor;
    private final StorageManager storageManager;

    public LinuxCommandExecutor(ChrootExecutor chrootExecutor, StorageManager storageManager) {
        this.chrootExecutor = chrootExecutor;
        this.storageManager = storageManager;
    }

    public ShellUtils.CommandResult executeInDebian(String command) {
        return executeInDebian(command, 60_000L);
    }

    public ShellUtils.CommandResult executeInDebian(String command, long timeoutMs) {
        return chrootExecutor.exec(storageManager.getRootfsDir(), command, timeoutMs);
    }

    public ShellUtils.CommandResult executeAsHamid(String command, long timeoutMs) {
        return chrootExecutor.execAsUser(storageManager.getRootfsDir(), "hamid", command, timeoutMs);
    }
}
