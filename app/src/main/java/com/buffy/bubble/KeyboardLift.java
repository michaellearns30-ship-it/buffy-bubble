package com.buffy.bubble;

/**
 * Pure Java math for lifting the chat panel above the keyboard, the navigation bar
 * (3-button or gesture) and the display cutout. No Android imports, so it can be unit
 * tested on the JVM.
 */
public final class KeyboardLift {
    private KeyboardLift() {
    }

    /**
     * Bottom inset to lift the card by: the largest of the keyboard, the system bars
     * (navigation bar or gesture bar) and the display cutout. These areas overlap, so the
     * largest one is used, not their sum.
     */
    public static int bottomInset(int imeBottomPx, int systemBarsBottomPx, int cutoutBottomPx) {
        return Math.max(Math.max(0, imeBottomPx),
                Math.max(Math.max(0, systemBarsBottomPx), Math.max(0, cutoutBottomPx)));
    }

    /** Top space for the card: the taller of the status bar and the cutout, plus the normal gap. */
    public static int topInset(int statusBarPx, int cutoutTopPx, int gapPx) {
        return Math.max(Math.max(0, statusBarPx), Math.max(0, cutoutTopPx)) + Math.max(0, gapPx);
    }

    /**
     * Returns the new bottom margin for the chat card.
     *
     * @param baseBottomPx    normal gap under the card when nothing covers the bottom
     * @param imeHeightPx     bottom inset (keyboard, navigation bar or cutout), from the bottom of the screen
     * @param screenHeightPx  height of the display
     * @param topInsetPx      space already used above the card (status bar + top gap)
     * @param minCardHeightPx smallest height the card may keep on screen
     */
    public static int bottomMargin(int baseBottomPx, int imeHeightPx,
                                   int screenHeightPx, int topInsetPx, int minCardHeightPx) {
        int ime = Math.max(0, imeHeightPx);
        int maxLift = Math.max(0, screenHeightPx - topInsetPx - baseBottomPx - minCardHeightPx);
        int lift = Math.min(ime, maxLift);
        return baseBottomPx + lift;
    }
}
