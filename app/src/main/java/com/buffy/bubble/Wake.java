package com.buffy.bubble;

/**
 * Rules for the "Wake Buffy" button and the "check bubble" text. Pure Java, so the
 * wake text match can be tested directly.
 */
public final class Wake {
    /** The exact text that counts as a wake, ignoring case and extra spaces. */
    public static final String TEXT = "check bubble";
    /** ntfy title on the wake ping, so a Tasker profile can tell a wake from chat. */
    public static final String PING_TITLE = "Wake Buffy";
    /** ntfy priority on the wake ping. */
    public static final String PING_PRIORITY = "high";

    private Wake() {
    }

    /** True when the text is exactly "check bubble", ignoring case and extra spaces. */
    public static boolean isWakeText(String raw) {
        if (raw == null) return false;
        return raw.trim().replaceAll("\\s+", " ").equalsIgnoreCase(TEXT);
    }
}
