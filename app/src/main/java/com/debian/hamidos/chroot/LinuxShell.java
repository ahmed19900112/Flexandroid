package com.debian.hamidos.chroot;

import com.debian.hamidos.utils.ShellUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Stateful shell history and working-directory wrapper for interactive commands run inside CHROOT.
 */
public class LinuxShell {

    private final ChrootExecutor executor;
    private final String rootfsDir;
    private String currentDirectory = "/root";
    private final List<String> transcript = new ArrayList<>();

    public LinuxShell(ChrootExecutor executor, String rootfsDir) {
        this.executor = executor;
        this.rootfsDir = rootfsDir;
        transcript.add("HamidOS Debian CHROOT Shell — " + rootfsDir);
        transcript.add("Every command executes strictly inside chroot via /bin/bash.");
    }

    public synchronized ShellUtils.CommandResult run(String rawCommand) {
        String cmd = rawCommand == null ? "" : rawCommand.trim();
        if (cmd.isEmpty()) {
            return new ShellUtils.CommandResult("", 0, "", "", 0, false);
        }
        transcript.add("root@hamidos:" + currentDirectory + "# " + cmd);

        String wrapped = "cd " + ShellUtils.shellQuote(currentDirectory) + " 2>/dev/null || cd /; "
                + cmd + "; "
                + "__RC=$?; printf '\\n__HAMIDOS_PWD__:%s\\n' \"$(pwd)\"; exit $__RC";

        ShellUtils.CommandResult raw = executor.exec(rootfsDir, wrapped, 90_000L);
        String out = raw.stdout;
        int marker = out.lastIndexOf("__HAMIDOS_PWD__:");
        if (marker >= 0) {
            String pwd = out.substring(marker + "__HAMIDOS_PWD__:".length()).trim();
            if (ShellUtils.isSafeAbsolutePath(pwd)) {
                currentDirectory = pwd;
            }
            out = out.substring(0, marker).trim();
        }

        if (!out.isEmpty()) {
            transcript.add(out);
        }
        if (!raw.stderr.trim().isEmpty()) {
            transcript.add("[stderr] " + raw.stderr.trim());
        }
        if (!raw.isSuccess()) {
            transcript.add("[exit " + raw.exitCode + "]");
        }

        return new ShellUtils.CommandResult(cmd, raw.exitCode, out, raw.stderr, raw.durationMs, raw.timedOut);
    }

    public synchronized String getCurrentDirectory() {
        return currentDirectory;
    }

    public synchronized String getTranscriptText() {
        StringBuilder sb = new StringBuilder();
        for (String line : transcript) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    public synchronized void clear() {
        transcript.clear();
        transcript.add("HamidOS Debian CHROOT Shell — " + rootfsDir);
    }
}
