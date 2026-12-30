package com.debian.hamidos.browser;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Inspects actual Chrome package dependencies, ELF binary architecture (`file`),
 * and shared library resolution (`ldd`). Installs verified ARM64 Debian runtime libs.
 */
public class ChromeDependencyChecker {

    private static final String TAG = "ChromeDepChecker";

    public static final String[] CHROME_RUNTIME_PACKAGES = {
            "libgtk-3-0", "libglib2.0-0", "libnss3", "libnspr4",
            "libatk1.0-0", "libatk-bridge2.0-0", "libcairo2", "libpango-1.0-0",
            "libx11-6", "libx11-xcb1", "libxcb1", "libxcomposite1", "libxdamage1",
            "libxext6", "libxfixes3", "libxrandr2", "libxkbcommon0",
            "libgbm1", "libegl1", "libgles2", "libasound2",
            "libfontconfig1", "libfreetype6", "libdbus-1-3",
            "libpulse0", "libvulkan1", "xdg-utils", "fonts-liberation", "file"
    };

    private final ChrootExecutor executor;
    private final Logger logger = Logger.get();

    public ChromeDependencyChecker(ChrootExecutor executor) {
        this.executor = executor;
    }

    public String inspectDebMetadata(String rootfsDir, String debPathInsideChroot) {
        String cmd = "dpkg-deb -f " + ShellUtils.shellQuote(debPathInsideChroot)
                + " Package Version Architecture Depends 2>&1";
        ShellUtils.CommandResult res = executor.exec(rootfsDir, cmd, 20_000L);
        return res.combinedOutput().trim();
    }

    public String verifyDebArchitecture(String rootfsDir, String debPathInsideChroot) {
        ShellUtils.CommandResult res = executor.exec(
                rootfsDir,
                "dpkg-deb -f " + ShellUtils.shellQuote(debPathInsideChroot) + " Architecture 2>/dev/null",
                15_000L
        );
        return res.stdout.trim();
    }

    public boolean installRuntimeDependencies(String rootfsDir) {
        logger.info(TAG, "Checking & installing verified ARM64 graphics/browser runtime dependencies…");
        // Verify Debian dpkg architecture before touching packages
        ShellUtils.CommandResult archRes = executor.exec(rootfsDir, "dpkg --print-architecture", 10_000L);
        if (!"arm64".equals(archRes.stdout.trim())) {
            logger.error(TAG, "Aborted dependency install: Debian architecture is " + archRes.stdout.trim() + " (expected arm64).");
            return false;
        }

        // Resolve t64 package transitions on Debian 13 (Trixie) gracefully via apt-cache
        StringBuilder script = new StringBuilder();
        script.append("export DEBIAN_FRONTEND=noninteractive; ");
        script.append("TO_INSTALL=''; ");
        for (String pkg : CHROME_RUNTIME_PACKAGES) {
            script.append("if apt-cache show ").append(pkg).append(" >/dev/null 2>&1; then ")
                    .append("TO_INSTALL=\"$TO_INSTALL ").append(pkg).append("\"; ")
                    .append("elif apt-cache show ").append(pkg).append("t64 >/dev/null 2>&1; then ")
                    .append("TO_INSTALL=\"$TO_INSTALL ").append(pkg).append("t64\"; fi; ");
        }
        script.append("echo \"INSTALLING:$TO_INSTALL\"; ");
        script.append("if [ -n \"$TO_INSTALL\" ]; then apt-get install -y --no-install-recommends $TO_INSTALL; fi");

        ShellUtils.CommandResult res = executor.exec(rootfsDir, script.toString(), 480_000L);
        if (res.isSuccess()) {
            logger.success(TAG, "Chrome runtime libraries installed.");
            return true;
        }
        logger.warn(TAG, "Runtime dependency install exited " + res.exitCode + ": " + res.combinedOutput());
        return false;
    }

    public String inspectBinaryArchitecture(String rootfsDir, String chromeBinary) {
        ShellUtils.CommandResult res = executor.exec(
                rootfsDir,
                "if command -v file >/dev/null 2>&1; then file " + ShellUtils.shellQuote(chromeBinary)
                        + "; else readelf -h " + ShellUtils.shellQuote(chromeBinary) + " 2>/dev/null | grep -E 'Class|Machine' || echo 'file tool not installed'; fi",
                15_000L
        );
        return res.combinedOutput().trim();
    }

    public List<String> findMissingSharedLibraries(String rootfsDir, String chromeBinary) {
        List<String> missing = new ArrayList<>();
        ShellUtils.CommandResult res = executor.exec(
                rootfsDir,
                "ldd " + ShellUtils.shellQuote(chromeBinary) + " 2>&1",
                20_000L
        );
        for (String line : res.stdout.split("\\r?\\n")) {
            if (line.contains("=> not found") || line.contains("not found")) {
                missing.add(line.trim());
            }
        }
        if (missing.isEmpty()) {
            logger.success(TAG, "ldd check passed: zero missing shared libraries for " + chromeBinary);
        } else {
            logger.warn(TAG, "ldd found " + missing.size() + " missing shared libraries.");
        }
        return missing;
    }
}
