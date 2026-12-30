package com.debian.hamidos.utils;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe structured logger keeping a ring buffer for the UI and optional persistent log file.
 */
public final class Logger {

    public enum Level {
        INFO, WARN, ERROR, SUCCESS, CMD
    }

    public static final class LogEntry {
        public final long timestampMs;
        public final Level level;
        public final String tag;
        public final String message;

        public LogEntry(long timestampMs, Level level, String tag, String message) {
            this.timestampMs = timestampMs;
            this.level = level;
            this.tag = tag;
            this.message = message;
        }

        public String format() {
            SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
            return "[" + fmt.format(new Date(timestampMs)) + "] [" + level.name() + "] [" + tag + "] " + message;
        }
    }

    public interface Listener {
        void onLogAppended(LogEntry entry);
    }

    private static final int MAX_ENTRIES = 600;
    private static final Logger INSTANCE = new Logger();

    private final Deque<LogEntry> buffer = new ArrayDeque<>(MAX_ENTRIES);
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private File logFile;

    private Logger() {
    }

    public static Logger get() {
        return INSTANCE;
    }

    public synchronized void init(Context context) {
        if (context == null) return;
        File dir = new File(context.getFilesDir(), "logs");
        if (FileUtils.ensureDir(dir)) {
            logFile = new File(dir, "hamidos.log");
        }
    }

    public void addListener(Listener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void info(String tag, String message) {
        log(Level.INFO, tag, message);
    }

    public void warn(String tag, String message) {
        log(Level.WARN, tag, message);
    }

    public void error(String tag, String message) {
        log(Level.ERROR, tag, message);
    }

    public void success(String tag, String message) {
        log(Level.SUCCESS, tag, message);
    }

    public void cmd(String tag, String message) {
        log(Level.CMD, tag, message);
    }

    public void log(Level level, String tag, String message) {
        if (message == null) return;
        LogEntry entry = new LogEntry(System.currentTimeMillis(), level, tag, message);
        synchronized (this) {
            if (buffer.size() >= MAX_ENTRIES) {
                buffer.removeFirst();
            }
            buffer.addLast(entry);
            persistLine(entry.format());
        }
        try {
            switch (level) {
                case ERROR:
                    Log.e("HamidOS/" + tag, message);
                    break;
                case WARN:
                    Log.w("HamidOS/" + tag, message);
                    break;
                default:
                    Log.i("HamidOS/" + tag, message);
                    break;
            }
        } catch (RuntimeException ignored) {
            // Safe when running under plain JVM unit tests
        }
        for (Listener listener : listeners) {
            listener.onLogAppended(entry);
        }
    }

    public synchronized List<LogEntry> snapshot() {
        return new ArrayList<>(buffer);
    }

    public synchronized String exportText() {
        StringBuilder sb = new StringBuilder();
        for (LogEntry entry : buffer) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(entry.format());
        }
        return sb.toString();
    }

    public synchronized void clear() {
        buffer.clear();
        if (logFile != null && logFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            logFile.delete();
        }
    }

    private void persistLine(String line) {
        if (logFile == null) return;
        try (FileWriter writer = new FileWriter(logFile, true)) {
            writer.write(line);
            writer.write('\n');
        } catch (IOException ignored) {
            // Never crash application flow on log I/O failure
        }
    }
}
