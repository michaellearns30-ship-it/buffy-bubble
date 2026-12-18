package com.buffy.bubble;

/**
 * Pure Java math for lifting the chat panel above the on-screen keyboard.
 * No Android imports, so it can be unit tested on the JVM.
 */
public final class KeyboardLift {
    private KeyboardLift() {
    }

    /**
     * Returns the new bottom margin for the chat card.
     *
     * @param baseBottomPx    normal gap under the card when no keyboard is shown
     * @param imeHeightPx     height of the keyboard measured from the bottom of the screen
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
