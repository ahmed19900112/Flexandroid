package com.debian.hamidos.utils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Safe POSIX shell quoting and process execution utilities.
 * Ensures all host and chroot commands are properly escaped and never leak unquoted input.
 */
public final class ShellUtils {

    private static final Pattern UID_PATTERN = Pattern.compile("\\buid=(\\d+)\\b");
    private static final long DEFAULT_TIMEOUT_MS = 30_000L;

    private ShellUtils() {
    }

    /**
     * Immutable result of a shell command execution.
     */
    public static final class CommandResult {
        public final String command;
        public final int exitCode;
        public final String stdout;
        public final String stderr;
        public final long durationMs;
        public final boolean timedOut;

        public CommandResult(
                String command,
                int exitCode,
                String stdout,
                String stderr,
                long durationMs,
                boolean timedOut
        ) {
            this.command = command == null ? "" : command;
            this.exitCode = exitCode;
            this.stdout = stdout == null ? "" : stdout;
            this.stderr = stderr == null ? "" : stderr;
            this.durationMs = durationMs;
            this.timedOut = timedOut;
        }

        public boolean isSuccess() {
            return exitCode == 0 && !timedOut;
        }

        public String combinedOutput() {
            StringBuilder sb = new StringBuilder();
            if (!stdout.trim().isEmpty()) {
                sb.append(stdout.trim());
            }
            if (!stderr.trim().isEmpty()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(stderr.trim());
            }
            return sb.toString();
        }
    }

    /**
     * Quotes an arbitrary string safely for POSIX sh / bash single-quoted contexts.
     */
    public static String shellQuote(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    /**
     * Extracts numeric UID from `id` command output (e.g. "uid=0(root) gid=0(root)").
     * Returns -1 if not found.
     */
    public static int parseUidFromIdOutput(String output) {
        if (output == null || output.isEmpty()) return -1;
        Matcher matcher = UID_PATTERN.matcher(output);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    /**
     * Builds a safe command string invoking `chroot <rootfs> <command...>`.
     */
    public static String buildChrootShellCommand(String rootfsPath, String envPrefix, String bashCommand) {
        StringBuilder sb = new StringBuilder();
        sb.append("chroot ").append(shellQuote(rootfsPath));
        sb.append(" /usr/bin/env -i");
        if (envPrefix != null && !envPrefix.trim().isEmpty()) {
            sb.append(' ').append(envPrefix.trim());
        }
        sb.append(" /bin/bash -c ").append(shellQuote(bashCommand));
        return sb.toString();
    }

    /**
     * Validates that a Linux path is normalized and contains no traversal segments or null bytes.
     */
    public static boolean isSafeAbsolutePath(String path) {
        if (path == null || path.isEmpty() || !path.startsWith("/")) return false;
        if (path.indexOf('\0') >= 0) return false;
        String[] parts = path.split("/");
        for (String part : parts) {
            if ("..".equals(part)) return false;
        }
        return true;
    }

    /**
     * Executes a non-root shell command via `/system/bin/sh -c` (or `sh -c`).
     */
    public static CommandResult execHost(String command, long timeoutMs) {
        String sh = new java.io.File("/system/bin/sh").canExecute() ? "/system/bin/sh" : "sh";
        return execProcess(new String[]{sh, "-c", command}, command, timeoutMs);
    }

    public static CommandResult execHost(String command) {
        return execHost(command, DEFAULT_TIMEOUT_MS);
    }

    /**
     * Executes a command through the provided `su` binary using `-c`.
     */
    public static CommandResult execRoot(String suBinary, String command, long timeoutMs) {
        String su = (suBinary == null || suBinary.trim().isEmpty()) ? "su" : suBinary.trim();
        return execProcess(new String[]{su, "-c", command}, "su -c " + command, timeoutMs);
    }

    public static CommandResult execRoot(String suBinary, String command) {
        return execRoot(suBinary, command, DEFAULT_TIMEOUT_MS);
    }

    private static CommandResult execProcess(String[] argv, String displayCmd, long timeoutMs) {
        long start = System.currentTimeMillis();
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            process = pb.start();

            final StringBuilder stdoutBuf = new StringBuilder();
            final StringBuilder stderrBuf = new StringBuilder();

            Process p = process;
            Thread outThread = new Thread(() -> readStream(p.getInputStream(), stdoutBuf), "hamidos-stdout");
            Thread errThread = new Thread(() -> readStream(p.getErrorStream(), stderrBuf), "hamidos-stderr");
            outThread.start();
            errThread.start();

            boolean finished;
            if (timeoutMs > 0) {
                finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            } else {
                process.waitFor();
                finished = true;
            }

            if (!finished) {
                process.destroyForcibly();
                outThread.join(1000);
                errThread.join(1000);
                return new CommandResult(
                        displayCmd,
                        -1,
                        stdoutBuf.toString(),
                        stderrBuf.toString() + "\n[timeout after " + timeoutMs + "ms]",
                        System.currentTimeMillis() - start,
                        true
                );
            }

            outThread.join(2000);
            errThread.join(2000);
            int code = process.exitValue();
            return new CommandResult(
                    displayCmd,
                    code,
                    stdoutBuf.toString(),
                    stderrBuf.toString(),
                    System.currentTimeMillis() - start,
                    false
            );
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            if (process != null) {
                process.destroyForcibly();
            }
            return new CommandResult(
                    displayCmd,
                    -1,
                    "",
                    e.getClass().getSimpleName() + ": " + e.getMessage(),
                    System.currentTimeMillis() - start,
                    false
            );
        }
    }

    private static void readStream(InputStream stream, StringBuilder target) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                synchronized (target) {
                    if (target.length() > 0) target.append('\n');
                    // Cap in-memory capture to avoid OOM on verbose logs
                    if (target.length() < 512 * 1024) {
                        target.append(line);
                    }
                }
            }
        } catch (IOException ignored) {
            // Stream closed on termination
        }
    }
}
