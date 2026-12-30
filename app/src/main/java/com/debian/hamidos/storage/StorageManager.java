package com.debian.hamidos.storage;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.StatFs;

import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.ShellUtils;

import java.io.File;

/**
 * Manages configurable installation directories, staging storage, mount state ledger path,
 * and free/used disk space inspection.
 */
public class StorageManager {

    public static final String DEFAULT_BASE_DIR = "/data/local/hamidos";
    public static final String DEFAULT_ROOTFS_DIR = "/data/local/hamidos/debian";
    public static final String PREF_NAME = "hamidos_storage";
    public static final String KEY_ROOTFS_DIR = "rootfs_dir";
    public static final long MIN_RECOMMENDED_FREE_BYTES = 3L * 1024L * 1024L * 1024L; // 3 GB

    private final Context context;
    private final SharedPreferences prefs;

    public StorageManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public String getBaseDir() {
        String rootfs = getRootfsDir();
        int idx = rootfs.lastIndexOf('/');
        return idx > 0 ? rootfs.substring(0, idx) : DEFAULT_BASE_DIR;
    }

    public String getRootfsDir() {
        String saved = prefs.getString(KEY_ROOTFS_DIR, DEFAULT_ROOTFS_DIR);
        if (!ShellUtils.isSafeAbsolutePath(saved) || saved.equals("/")) {
            return DEFAULT_ROOTFS_DIR;
        }
        return saved.endsWith("/") ? saved.substring(0, saved.length() - 1) : saved;
    }

    public boolean setRootfsDir(String path) {
        if (!ShellUtils.isSafeAbsolutePath(path) || path.equals("/") || path.startsWith("/system")
                || path.startsWith("/vendor") || path.startsWith("/proc") || path.startsWith("/sys")) {
            return false;
        }
        String clean = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        prefs.edit().putString(KEY_ROOTFS_DIR, clean).apply();
        return true;
    }

    public File getAppDownloadDir() {
        File dir = new File(context.getFilesDir(), "downloads");
        FileUtils.ensureDir(dir);
        return dir;
    }

    public File getMountLedgerFile() {
        File dir = new File(context.getFilesDir(), "state");
        FileUtils.ensureDir(dir);
        return new File(dir, "mounts.ledger");
    }

    public File getConfigStateFile() {
        File dir = new File(context.getFilesDir(), "state");
        FileUtils.ensureDir(dir);
        return new File(dir, "install_state.properties");
    }

    public File getRootfsStagingDir() {
        return new File(getBaseDir(), "staging");
    }

    public long getAvailableDataBytes() {
        try {
            File dataDir = Environment.getDataDirectory();
            StatFs statFs = new StatFs(dataDir.getAbsolutePath());
            return statFs.getAvailableBytes();
        } catch (IllegalArgumentException e) {
            return -1L;
        }
    }

    public long getTotalDataBytes() {
        try {
            File dataDir = Environment.getDataDirectory();
            StatFs statFs = new StatFs(dataDir.getAbsolutePath());
            return statFs.getTotalBytes();
        } catch (IllegalArgumentException e) {
            return -1L;
        }
    }

    public boolean hasSufficientSpace() {
        long avail = getAvailableDataBytes();
        return avail >= MIN_RECOMMENDED_FREE_BYTES;
    }

    public String queryDebianUsageFormatted(String suBinary) {
        if (suBinary == null || suBinary.isEmpty()) {
            return "Root needed";
        }
        String rootfs = getRootfsDir();
        ShellUtils.CommandResult res = ShellUtils.execRoot(
                suBinary,
                "if [ -d " + ShellUtils.shellQuote(rootfs) + " ]; then du -sh "
                        + ShellUtils.shellQuote(rootfs) + " 2>/dev/null | awk '{print $1}'; else echo '0B'; fi",
                15_000L
        );
        if (res.isSuccess() && !res.stdout.trim().isEmpty()) {
            return res.stdout.trim();
        }
        return "Unavailable";
    }
}
