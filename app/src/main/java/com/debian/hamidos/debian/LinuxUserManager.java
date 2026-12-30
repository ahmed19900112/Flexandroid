package com.debian.hamidos.debian;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Manages normal Linux user provisioning inside the Debian CHROOT (default user: hamid).
 */
public class LinuxUserManager {

    public static final String DEFAULT_USER = "hamid";
    private static final String TAG = "LinuxUserManager";

    private final ChrootExecutor executor;
    private final Logger logger = Logger.get();

    public LinuxUserManager(ChrootExecutor executor) {
        this.executor = executor;
    }

    public boolean ensureHamidUser(String rootfsDir) {
        logger.info(TAG, "Ensuring normal Linux user '" + DEFAULT_USER + "' exists inside CHROOT…");
        String script = ""
                + "set -e; "
                + "getent group aid_inet >/dev/null 2>&1 || groupadd -g 3003 aid_inet; "
                + "getent group aid_net_raw >/dev/null 2>&1 || groupadd -g 3004 aid_net_raw; "
                + "if ! id -u " + DEFAULT_USER + " >/dev/null 2>&1; then "
                + "  useradd -m -s /bin/bash -G sudo,aid_inet,aid_net_raw " + DEFAULT_USER + "; "
                + "else "
                + "  usermod -aG sudo,aid_inet,aid_net_raw " + DEFAULT_USER + "; "
                + "fi; "
                + "if [ -d /etc/sudoers.d ]; then "
                + "  echo '" + DEFAULT_USER + " ALL=(ALL:ALL) NOPASSWD:ALL' > /etc/sudoers.d/hamid; "
                + "  chmod 440 /etc/sudoers.d/hamid; "
                + "fi; "
                + "id " + DEFAULT_USER;

        ShellUtils.CommandResult res = executor.exec(rootfsDir, script, 30_000L);
        if (res.isSuccess()) {
            logger.success(TAG, "User ready: " + res.stdout.trim());
            return true;
        }
        logger.error(TAG, "Failed creating user '" + DEFAULT_USER + "': " + res.combinedOutput());
        return false;
    }
}
