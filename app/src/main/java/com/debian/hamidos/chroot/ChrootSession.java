package com.debian.hamidos.chroot;

/**
 * Represents a live CHROOT session state with metadata for monitoring and safe shutdown.
 */
public final class ChrootSession {

    public final String sessionId;
    public final String rootfsPath;
    public final long startedAtMs;
    public volatile boolean active;
    public volatile String lastCommandSummary;

    public ChrootSession(String sessionId, String rootfsPath, long startedAtMs) {
        this.sessionId = sessionId;
        this.rootfsPath = rootfsPath;
        this.startedAtMs = startedAtMs;
        this.active = true;
        this.lastCommandSummary = "Session started";
    }
}
