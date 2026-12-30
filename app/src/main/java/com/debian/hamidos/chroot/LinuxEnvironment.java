package com.debian.hamidos.chroot;

import com.debian.hamidos.debian.DebianConfiguration;

/**
 * Defines sanitized Linux environment variables passed via `env -i` into every CHROOT execution
 * so Android host variables (ANDROID_ROOT, BOOTCLASSPATH, etc.) never pollute Debian.
 */
public final class LinuxEnvironment {

    public static final String DEFAULT_PATH =
            "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin";

    private LinuxEnvironment() {
    }

    public static String rootEnvPrefix() {
        return "HOME=/root"
                + " USER=root"
                + " LOGNAME=root"
                + " PATH=" + DEFAULT_PATH
                + " TMPDIR=/tmp"
                + " TERM=xterm-256color"
                + " LANG=" + DebianConfiguration.LOCALE
                + " LC_ALL=" + DebianConfiguration.LOCALE
                + " TZ=" + DebianConfiguration.TIMEZONE
                + " HOSTNAME=" + DebianConfiguration.HOSTNAME
                + " DEBIAN_FRONTEND=noninteractive";
    }

    public static String userEnvPrefix(String username) {
        String safeUser = (username == null || username.trim().isEmpty()) ? "hamid" : username.trim();
        return "HOME=/home/" + safeUser
                + " USER=" + safeUser
                + " LOGNAME=" + safeUser
                + " PATH=" + DEFAULT_PATH
                + " TMPDIR=/tmp"
                + " TERM=xterm-256color"
                + " LANG=" + DebianConfiguration.LOCALE
                + " LC_ALL=" + DebianConfiguration.LOCALE
                + " TZ=" + DebianConfiguration.TIMEZONE
                + " HOSTNAME=" + DebianConfiguration.HOSTNAME;
    }
}
