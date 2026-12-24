package dev.memforge.persist;

import java.util.Locale;

/** When the append-only file is forced to disk. A write alone only reaches the operating system. */
public enum FsyncPolicy {
    /** Force before every reply. No acknowledged write is lost on a crash. Slowest. */
    ALWAYS,
    /** Force once per second in the background. A crash can lose about a second of writes. */
    EVERYSEC,
    /** Never force while running. The operating system decides. A crash can lose more. */
    NO;

    /** Parses {@code always}, {@code everysec} or {@code no}, ignoring case. */
    public static FsyncPolicy parse(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "always" -> ALWAYS;
            case "everysec" -> EVERYSEC;
            case "no" -> NO;
            default -> throw new IllegalArgumentException(
                    "Unknown fsync policy '" + text + "'. Use always, everysec or no.");
        };
    }
}
