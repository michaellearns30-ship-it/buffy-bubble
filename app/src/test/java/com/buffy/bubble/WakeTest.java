package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WakeTest {
    @Test
    public void exactCheckBubbleIsWake() {
        assertTrue(Wake.isWakeText("check bubble"));
    }

    @Test
    public void wakeTextIgnoresCaseAndOuterSpaces() {
        assertTrue(Wake.isWakeText("  Check Bubble  "));
        assertTrue(Wake.isWakeText("CHECK BUBBLE"));
    }

    @Test
    public void wakeTextCollapsesInnerSpaces() {
        assertTrue(Wake.isWakeText("check   bubble"));
        assertTrue(Wake.isWakeText("check\nbubble"));
    }

    @Test
    public void otherTextIsNotWake() {
        assertFalse(Wake.isWakeText("please check bubble"));
        assertFalse(Wake.isWakeText("check bubble now"));
        assertFalse(Wake.isWakeText("checkbubble"));
        assertFalse(Wake.isWakeText(""));
        assertFalse(Wake.isWakeText("   "));
        assertFalse(Wake.isWakeText(null));
    }

    @Test
    public void wakeTextConstantIsTheWordsMikeTypes() {
        assertEquals("check bubble", Wake.TEXT);
        assertTrue(Wake.isWakeText(Wake.TEXT));
        assertEquals("high", Wake.PING_PRIORITY);
        assertEquals("Wake Buffy", Wake.PING_TITLE);
    }
}
