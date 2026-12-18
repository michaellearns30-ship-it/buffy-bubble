package com.buffy.bubble;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Checks that the chat panel lifts by the keyboard height when an IME inset is reported. */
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
}
