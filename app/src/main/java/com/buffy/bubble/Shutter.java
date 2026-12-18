package com.buffy.bubble;

/**
 * Shutter rule for screen sharing: one picture per tap, no timer. A tap adds one pending
 * picture; take() consumes one pending picture when a frame is saved. Pure Java, unit
 * tested on the JVM.
 */
public final class Shutter {
    private boolean sharing;
    private int pending;

    /** Screen sharing starts. No picture is taken until the user taps Shutter. */
    public synchronized void start() {
        sharing = true;
        pending = 0;
    }

    /** Screen sharing stops. Pending taps are dropped. */
    public synchronized void stop() {
        sharing = false;
        pending = 0;
    }

    public synchronized boolean isSharing() {
        return sharing;
    }

    /** One tap on the Shutter button. Returns false when screen sharing is off. */
    public synchronized boolean tap() {
        if (!sharing) return false;
        pending++;
        return true;
    }

    public synchronized boolean hasPending() {
        return sharing && pending > 0;
    }

    /** Consumes one tap when a picture is saved. True once per tap, never on a timer. */
    public synchronized boolean take() {
        if (!sharing || pending <= 0) return false;
        pending--;
        return true;
    }

    public synchronized int pending() {
        return pending;
    }
}
