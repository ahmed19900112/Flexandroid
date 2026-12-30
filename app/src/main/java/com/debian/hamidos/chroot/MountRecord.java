package com.debian.hamidos.chroot;

/**
 * Immutable ownership record of a single filesystem mount created by HamidOS.
 * Persisted to disk so safe reverse-order cleanup works across process restarts.
 */
public final class MountRecord {

    public final String targetPath;
    public final String source;
    public final String fsType;
    public final String options;
    public final String ownerToken;
    public final long mountedAtMs;

    public MountRecord(
            String targetPath,
            String source,
            String fsType,
            String options,
            String ownerToken,
            long mountedAtMs
    ) {
        this.targetPath = targetPath;
        this.source = source;
        this.fsType = fsType;
        this.options = options;
        this.ownerToken = ownerToken;
        this.mountedAtMs = mountedAtMs;
    }

    public String serialize() {
        return escape(targetPath) + "\t"
                + escape(source) + "\t"
                + escape(fsType) + "\t"
                + escape(options) + "\t"
                + escape(ownerToken) + "\t"
                + mountedAtMs;
    }

    public static MountRecord deserialize(String line) {
        if (line == null || line.trim().isEmpty()) return null;
        String[] parts = line.split("\t", -1);
        if (parts.length < 6) return null;
        try {
            return new MountRecord(
                    parts[0],
                    parts[1],
                    parts[2],
                    parts[3],
                    parts[4],
                    Long.parseLong(parts[5])
            );
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ');
    }
}
