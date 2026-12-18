package com.buffy.bubble;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Checks that the chat panel lifts by the keyboard height, the navigation bar inset
 * (3-button or gesture) and the display cutout, and never by their sum.
 */
public class KeyboardLiftTest {

    @Test
    public void noKeyboardKeepsBaseBottomMargin() {
        assertEquals(30, KeyboardLift.bottomMargin(30, 0, 2400, 250, 600));
    }

    @Test
    public void keyboardInsetLiftsPanelByKeyboardHeight() {
        int lifted = KeyboardLift.bottomMargin(30, 900, 2400, 250, 600);
        assertEquals("panel bottom must lift by the 900px keyboard inset", 30 + 900, lifted);
    }

    @Test
    public void negativeInsetIsTreatedAsZero() {
        assertEquals(30, KeyboardLift.bottomMargin(30, -50, 2400, 250, 600));
    }

    @Test
    public void hugeKeyboardDoesNotCrushPanelBelowMinimumHeight() {
        // Screen 2400 - top 250 - base 30 - min card 600 = max lift 1520.
        assertEquals(30 + 1520, KeyboardLift.bottomMargin(30, 5000, 2400, 250, 600));
    }

    @Test
    public void smallScreenClampsAtZeroLift() {
        assertEquals(30, KeyboardLift.bottomMargin(30, 500, 300, 250, 600));
    }

    // ---- Navigation bar and cutout insets ----

    @Test
    public void threeButtonNavBarLiftsCardAboveTheNavBar() {
        // Keyboard closed: only the 3-button navigation bar (48dp at 3x = 144px) is reported.
        int inset = KeyboardLift.bottomInset(0, 144, 0);
        assertEquals(144, inset);
        assertEquals("card bottom must sit above the nav bar", 30 + 144,
                KeyboardLift.bottomMargin(30, inset, 2400, 250, 600));
    }

    @Test
    public void gestureBarInsetLiftsCardByTheGestureBarHeight() {
        // Gesture navigation reports a small bottom inset (for example 24dp at 3x = 72px).
        int inset = KeyboardLift.bottomInset(0, 72, 0);
        assertEquals(72, inset);
        assertEquals(30 + 72, KeyboardLift.bottomMargin(30, inset, 2400, 250, 600));
    }

    @Test
    public void keyboardOpenUsesKeyboardHeightNotKeyboardPlusNavBar() {
        // With the keyboard open the IME inset already covers the nav bar area.
        int inset = KeyboardLift.bottomInset(900, 144, 0);
        assertEquals("must be the max, not the sum", 900, inset);
        assertEquals(30 + 900, KeyboardLift.bottomMargin(30, inset, 2400, 250, 600));
    }

    @Test
    public void cutoutBottomIsIncludedWhenItIsTheLargest() {
        assertEquals(60, KeyboardLift.bottomInset(0, 0, 60));
        assertEquals(144, KeyboardLift.bottomInset(0, 144, 60));
        assertEquals(900, KeyboardLift.bottomInset(900, 144, 60));
    }

    @Test
    public void negativeBottomInsetsAreTreatedAsZero() {
        assertEquals(0, KeyboardLift.bottomInset(-5, -5, -5));
        assertEquals(72, KeyboardLift.bottomInset(-5, 72, -5));
    }

    @Test
    public void topInsetUsesCutoutWhenItIsTallerThanTheStatusBar() {
        assertEquals(190, KeyboardLift.topInset(90, 0, 100));
        assertEquals(230, KeyboardLift.topInset(90, 130, 100));
        assertEquals(190, KeyboardLift.topInset(90, 40, 100));
        assertEquals(100, KeyboardLift.topInset(-10, -10, 100));
    }
}
