package com.debian.hamidos.chroot;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Executes commands strictly inside the real Debian CHROOT using `chroot <rootfs> /usr/bin/env -i ...`.
 * Never executes Debian-targeted commands on the Android host.
 */
public class ChrootExecutor {

    private static final String TAG = "ChrootExecutor";
    private final RootManager rootManager;
    private final Logger logger = Logger.get();

    public ChrootExecutor(RootManager rootManager) {
        this.rootManager = rootManager;
    }

    public ShellUtils.CommandResult exec(String rootfsDir, String bashCommand, long timeoutMs) {
        String cmd = ShellUtils.buildChrootShellCommand(rootfsDir, LinuxEnvironment.rootEnvPrefix(), bashCommand);
        logger.cmd(TAG, "[chroot] " + bashCommand);
        return rootManager.execRoot(cmd, timeoutMs);
    }

    public ShellUtils.CommandResult execAsUser(String rootfsDir, String username, String bashCommand, long timeoutMs) {
        String wrapped = "su -s /bin/bash " + ShellUtils.shellQuote(username) + " -c " + ShellUtils.shellQuote(bashCommand);
        String cmd = ShellUtils.buildChrootShellCommand(rootfsDir, LinuxEnvironment.rootEnvPrefix(), wrapped);
        logger.cmd(TAG, "[chroot:" + username + "] " + bashCommand);
        return rootManager.execRoot(cmd, timeoutMs);
    }

    public ShellUtils.CommandResult execDirectBinary(String rootfsDir, String binaryPath, String[] args, long timeoutMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("chroot ").append(ShellUtils.shellQuote(rootfsDir));
        sb.append(" /usr/bin/env -i ").append(LinuxEnvironment.rootEnvPrefix());
        sb.append(' ').append(ShellUtils.shellQuote(binaryPath));
        if (args != null) {
            for (String a : args) {
                sb.append(' ').append(ShellUtils.shellQuote(a));
            }
        }
        return rootManager.execRoot(sb.toString(), timeoutMs);
    }
}
