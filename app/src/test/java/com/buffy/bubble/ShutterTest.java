package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Shutter rule: one picture per tap, and no picture without a tap (no timer). */
public class ShutterTest {
    @Test
    public void oneTapTakesExactlyOnePicture() {
        Shutter s = new Shutter();
        s.start();
        assertTrue(s.tap());
        assertTrue(s.take());
        assertFalse("a second take without a new tap must not take a picture", s.take());
        assertFalse(s.take());
        assertEquals(0, s.pending());
    }

    @Test
    public void noTapTakesNoPicture() {
        Shutter s = new Shutter();
        s.start();
        // No timer: frames can arrive, but nothing is taken until the user taps.
        for (int i = 0; i < 20; i++) {
            assertFalse(s.take());
        }
        assertEquals(0, s.pending());
    }

    @Test
    public void twoTapsTakeTwoPictures() {
        Shutter s = new Shutter();
        s.start();
        assertTrue(s.tap());
        assertTrue(s.tap());
        assertEquals(2, s.pending());
        assertTrue(s.take());
        assertTrue(s.take());
        assertFalse(s.take());
        assertEquals(0, s.pending());
    }

    @Test
    public void tapBeforeStartIsIgnored() {
        Shutter s = new Shutter();
        assertFalse(s.tap());
        assertEquals(0, s.pending());
        s.start();
        assertFalse("a tap before sharing must not carry over", s.take());
    }

    @Test
    public void tapAfterStopIsIgnored() {
        Shutter s = new Shutter();
        s.start();
        s.stop();
        assertFalse(s.tap());
        assertFalse(s.take());
        assertFalse(s.isSharing());
    }

    @Test
    public void stopDropsPendingTaps() {
        Shutter s = new Shutter();
        s.start();
        assertTrue(s.tap());
        s.stop();
        s.start();
        assertFalse("a new share session starts with no pending picture", s.take());
        assertEquals(0, s.pending());
    }

    @Test
    public void pendingTracksTapsUntilTaken() {
        Shutter s = new Shutter();
        s.start();
        assertFalse(s.hasPending());
        s.tap();
        assertTrue(s.hasPending());
        s.take();
        assertFalse(s.hasPending());
    }
}
