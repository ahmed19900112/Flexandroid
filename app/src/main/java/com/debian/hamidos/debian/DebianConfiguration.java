package com.debian.hamidos.debian;

import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Configures Debian ARM64 base identity, DNS, APT repositories, locale, timezone,
 * and shell environment defaults tailored for HamidOS CHROOT operation.
 */
public class DebianConfiguration {

    public static final String HOSTNAME = "hamidos";
    public static final String LOCALE = "en_US.UTF-8";
    public static final String TIMEZONE = "Africa/Algiers";
    public static final String DEFAULT_SUITE = "trixie";

    private static final String TAG = "DebianConfiguration";
    private final RootManager rootManager;
    private final Logger logger = Logger.get();

    public DebianConfiguration(RootManager rootManager) {
        this.rootManager = rootManager;
    }

    public boolean applyBaseConfiguration(String rootfsDir) {
        logger.info(TAG, "Applying base Debian configuration (hostname=" + HOSTNAME
                + ", locale=" + LOCALE + ", tz=" + TIMEZONE + ")…");

        String sourcesList = ""
                + "deb https://deb.debian.org/debian " + DEFAULT_SUITE + " main contrib non-free non-free-firmware\n"
                + "deb https://deb.debian.org/debian " + DEFAULT_SUITE + "-updates main contrib non-free non-free-firmware\n"
                + "deb https://security.debian.org/debian-security " + DEFAULT_SUITE + "-security main contrib non-free non-free-firmware\n";

        String hostsFile = ""
                + "127.0.0.1 localhost " + HOSTNAME + "\n"
                + "::1 localhost ip6-localhost ip6-loopback\n"
                + "ff02::1 ip6-allnodes\n"
                + "ff02::2 ip6-allrouters\n";

        String resolvConf = ""
                + "nameserver 1.1.1.1\n"
                + "nameserver 8.8.8.8\n"
                + "nameserver 9.9.9.9\n";

        String profileScript = ""
                + "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\n"
                + "export LANG=" + LOCALE + "\n"
                + "export LC_ALL=" + LOCALE + "\n"
                + "export TZ=" + TIMEZONE + "\n"
                + "export TMPDIR=/tmp\n"
                + "export TERM=xterm-256color\n"
                + "export HOSTNAME=" + HOSTNAME + "\n"
                + "export DEBIAN_FRONTEND=noninteractive\n";

        String policyRc = "#!/bin/sh\nexit 101\n";

        String script = ""
                + writeRootFileCmd(rootfsDir + "/etc/hostname", HOSTNAME + "\n") + " && "
                + writeRootFileCmd(rootfsDir + "/etc/hosts", hostsFile) + " && "
                + writeRootFileCmd(rootfsDir + "/etc/resolv.conf", resolvConf) + " && "
                + writeRootFileCmd(rootfsDir + "/etc/apt/sources.list", sourcesList) + " && "
                + writeRootFileCmd(rootfsDir + "/etc/timezone", TIMEZONE + "\n") + " && "
                + "mkdir -p " + ShellUtils.shellQuote(rootfsDir + "/etc/profile.d") + " && "
                + writeRootFileCmd(rootfsDir + "/etc/profile.d/hamidos.sh", profileScript) + " && "
                + "chmod 644 " + ShellUtils.shellQuote(rootfsDir + "/etc/profile.d/hamidos.sh") + " && "
                // Prevent apt from attempting to start systemd services inside Android CHROOT
                + "mkdir -p " + ShellUtils.shellQuote(rootfsDir + "/usr/sbin") + " && "
                + writeRootFileCmd(rootfsDir + "/usr/sbin/policy-rc.d", policyRc) + " && "
                + "chmod 755 " + ShellUtils.shellQuote(rootfsDir + "/usr/sbin/policy-rc.d") + " && "
                // Android paranoid network group for outbound TCP/UDP sockets inside CHROOT
                + "if ! grep -q '^aid_inet:' " + ShellUtils.shellQuote(rootfsDir + "/etc/group") + " 2>/dev/null; then "
                + "echo 'aid_inet:x:3003:root,hamid' >> " + ShellUtils.shellQuote(rootfsDir + "/etc/group") + "; fi && "
                + "if ! grep -q '^aid_net_raw:' " + ShellUtils.shellQuote(rootfsDir + "/etc/group") + " 2>/dev/null; then "
                + "echo 'aid_net_raw:x:3004:root,hamid' >> " + ShellUtils.shellQuote(rootfsDir + "/etc/group") + "; fi && "
                // Configure dpkg APT sandbox user compatibility if needed on Android kernels
                + "mkdir -p " + ShellUtils.shellQuote(rootfsDir + "/etc/apt/apt.conf.d") + " && "
                + writeRootFileCmd(rootfsDir + "/etc/apt/apt.conf.d/99hamidos",
                "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n");

        ShellUtils.CommandResult res = rootManager.execRoot(script, 30_000L);
        if (res.isSuccess()) {
            logger.success(TAG, "Debian base configuration applied.");
            return true;
        }
        logger.error(TAG, "Failed configuring Debian: " + res.combinedOutput());
        return false;
    }

    private String writeRootFileCmd(String path, String content) {
        return "printf '%s' " + ShellUtils.shellQuote(content) + " > " + ShellUtils.shellQuote(path);
    }
}
