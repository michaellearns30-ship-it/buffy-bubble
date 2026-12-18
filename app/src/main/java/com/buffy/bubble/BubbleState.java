package com.buffy.bubble;

import java.util.List;
import java.util.Set;

/**
 * Pure state rules for the bubble: panel open/closed, draft text, panel opacity and the
 * unread red dot. No Android imports, so it is unit tested on the JVM.
 */
public final class BubbleState {
    public static final int MIN_OPACITY = 40;
    public static final int MAX_OPACITY = 100;
    public static final int DEFAULT_OPACITY = 80;
    /** Bubbles, chips and the text box never go below this, so text stays readable at 40%. */
    public static final int SOLID_MIN_OPACITY = 90;

    private boolean panelOpen = false;
    private String seenBuffyAt = "";
    private String draft = "";

    /** Keeps the opacity setting between 40 and 100. */
    public static int clampOpacity(int percent) {
        if (percent < MIN_OPACITY) return MIN_OPACITY;
        if (percent > MAX_OPACITY) return MAX_OPACITY;
        return percent;
    }

    /** Alpha (0..255) for the panel card background. */
    public static int cardAlpha(int percent) {
        return Math.round(clampOpacity(percent) * 255f / 100f);
    }

    /** Alpha (0..255) for message bubbles and controls: never below SOLID_MIN_OPACITY. */
    public static int solidAlpha(int percent) {
        return Math.round(Math.max(clampOpacity(percent), SOLID_MIN_OPACITY) * 255f / 100f);
    }

    public boolean isPanelOpen() {
        return panelOpen;
    }

    /** Opens the panel and marks all replies from Buffy up to now as seen. */
    public void openPanel(List<Message> messages) {
        panelOpen = true;
        markSeen(messages);
    }

    /** Minimize: hide the panel to the side tab and keep the unsent text. */
    public void minimize(String draftText) {
        panelOpen = false;
        draft = draftText == null ? "" : draftText;
    }

    /** Close: hide the panel to the side tab and drop the unsent text. */
    public void close() {
        panelOpen = false;
        draft = "";
    }

    public String draft() {
        return draft;
    }

    public void setDraft(String text) {
        draft = text == null ? "" : text;
    }

    public void clearDraft() {
        draft = "";
    }

    /** Remembers that every reply from Buffy up to now was seen in the open panel. */
    public void markSeen(List<Message> messages) {
        if (messages == null) return;
        for (Message m : messages) {
            if (m != null && !m.isFromMike() && m.at.compareTo(seenBuffyAt) > 0) {
                seenBuffyAt = m.at;
            }
        }
    }

    public String seenBuffyAt() {
        return seenBuffyAt;
    }

    public void setSeenBuffyAt(String at) {
        if (at != null && at.compareTo(seenBuffyAt) > 0) seenBuffyAt = at;
    }

    /** Replies from Buffy that arrived after the last time the panel was open. */
    public int unreadBuffy(List<Message> messages) {
        if (messages == null) return 0;
        int n = 0;
        for (Message m : messages) {
            if (m != null && !m.isFromMike() && m.at.compareTo(seenBuffyAt) > 0) n++;
        }
        return n;
    }

    /**
     * Number shown in the red dot. Zero hides the dot.
     * The dot shows only while the panel is closed, and counts:
     *  - replies from Buffy in the vault row that Mike has not opened yet,
     *  - messages that are sending (pending),
     *  - messages that failed and wait for a retry.
     */
    public int badgeCount(List<Message> messages, Set<String> pendingKeys, Set<String> failedKeys) {
        if (panelOpen) return 0;
        int n = unreadBuffy(messages);
        if (pendingKeys != null) n += pendingKeys.size();
        if (failedKeys != null) n += failedKeys.size();
        return n;
    }

    public boolean dotVisible(List<Message> messages, Set<String> pendingKeys, Set<String> failedKeys) {
        return badgeCount(messages, pendingKeys, failedKeys) > 0;
    }
}
