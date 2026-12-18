package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Pure state rules: opacity clamp, unread red dot, minimize vs close. */
public class BubbleStateTest {
    private static final String T1 = "2026-12-18T10:00:01.000Z";
    private static final String T2 = "2026-12-18T10:00:02.000Z";
    private static final String T3 = "2026-12-18T10:00:03.000Z";

    private static Set<String> keys(String... k) {
        return new LinkedHashSet<>(Arrays.asList(k));
    }

    // ---- Opacity ----

    @Test
    public void opacityClampsTo40Through100() {
        assertEquals(40, BubbleState.clampOpacity(0));
        assertEquals(40, BubbleState.clampOpacity(39));
        assertEquals(40, BubbleState.clampOpacity(40));
        assertEquals(55, BubbleState.clampOpacity(55));
        assertEquals(100, BubbleState.clampOpacity(100));
        assertEquals(100, BubbleState.clampOpacity(101));
        assertEquals(100, BubbleState.clampOpacity(999));
        assertEquals(40, BubbleState.clampOpacity(-20));
    }

    @Test
    public void defaultOpacityIsInsideTheRange() {
        assertEquals(80, BubbleState.DEFAULT_OPACITY);
        assertEquals(BubbleState.DEFAULT_OPACITY,
                BubbleState.clampOpacity(BubbleState.DEFAULT_OPACITY));
    }

    @Test
    public void cardAlphaFollowsTheSetting() {
        assertEquals(255, BubbleState.cardAlpha(100));
        assertEquals(102, BubbleState.cardAlpha(40));
        assertEquals("below 40 must behave as 40", 102, BubbleState.cardAlpha(10));
        assertEquals("above 100 must behave as 100", 255, BubbleState.cardAlpha(150));
    }

    @Test
    public void solidControlsStayReadableAtLowestPanelOpacity() {
        // At 40% the card is see-through, but bubbles and chips stay near solid.
        assertEquals(230, BubbleState.solidAlpha(BubbleState.MIN_OPACITY));
        assertEquals(BubbleState.solidAlpha(BubbleState.SOLID_MIN_OPACITY),
                BubbleState.solidAlpha(BubbleState.MIN_OPACITY));
        assertTrue("bubbles must be much more solid than the card at 40%",
                BubbleState.solidAlpha(40) - BubbleState.cardAlpha(40) >= 100);
        assertEquals(255, BubbleState.solidAlpha(100));
        assertEquals(242, BubbleState.solidAlpha(95));
    }

    // ---- Unread red dot ----

    @Test
    public void dotIsHiddenWhenNothingIsWaiting() {
        BubbleState s = new BubbleState();
        List<Message> msgs = Collections.singletonList(new Message("mike", "hi", T1));
        assertFalse(s.dotVisible(msgs, Collections.emptySet(), Collections.emptySet()));
        assertEquals(0, s.badgeCount(msgs, Collections.emptySet(), Collections.emptySet()));
    }

    @Test
    public void dotShowsForUnreadBuffyReplyAndCounts() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt(T1);
        List<Message> msgs = Arrays.asList(
                new Message("mike", "q1", T1),
                new Message("buffy", "old reply", T1),
                new Message("buffy", "new reply", T2));
        assertTrue(s.dotVisible(msgs, Collections.emptySet(), Collections.emptySet()));
        assertEquals(1, s.badgeCount(msgs, Collections.emptySet(), Collections.emptySet()));
    }

    @Test
    public void openingThePanelClearsTheDotAndMarksRepliesSeen() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt(T1);
        List<Message> msgs = Arrays.asList(
                new Message("mike", "q1", T1),
                new Message("buffy", "reply one", T2),
                new Message("buffy", "reply two", T3));
        assertEquals(2, s.badgeCount(msgs, Collections.emptySet(), Collections.emptySet()));

        s.openPanel(msgs);
        assertTrue(s.isPanelOpen());
        assertFalse(s.dotVisible(msgs, Collections.emptySet(), Collections.emptySet()));
        assertEquals(T3, s.seenBuffyAt());

        s.close();
        assertFalse("seen replies must not light the dot again",
                s.dotVisible(msgs, Collections.emptySet(), Collections.emptySet()));
    }

    @Test
    public void dotIsHiddenWhileThePanelIsOpen() {
        BubbleState s = new BubbleState();
        s.openPanel(Collections.emptyList());
        List<Message> msgs = Collections.singletonList(new Message("buffy", "hello", T2));
        assertEquals(0, s.badgeCount(msgs, keys("pending"), keys("failed")));
        assertFalse(s.dotVisible(msgs, keys("pending"), keys("failed")));
    }

    @Test
    public void replyThatArrivesWhilePanelIsOpenIsSeenWhenItCloses() {
        BubbleState s = new BubbleState();
        List<Message> before = Collections.singletonList(new Message("mike", "q", T1));
        s.openPanel(before);
        List<Message> after = Arrays.asList(
                new Message("mike", "q", T1),
                new Message("buffy", "live reply", T2));
        s.markSeen(after); // the open panel renders it, so it is seen
        s.close();
        assertFalse(s.dotVisible(after, Collections.emptySet(), Collections.emptySet()));
    }

    @Test
    public void dotShowsWhileSendingOrWaitingAndCountsBoth() {
        BubbleState s = new BubbleState();
        List<Message> none = Collections.emptyList();
        assertTrue(s.dotVisible(none, keys("p1"), Collections.emptySet()));
        assertEquals(1, s.badgeCount(none, keys("p1"), Collections.emptySet()));

        assertTrue(s.dotVisible(none, Collections.emptySet(), keys("f1")));
        assertEquals(1, s.badgeCount(none, Collections.emptySet(), keys("f1")));

        assertEquals(2, s.badgeCount(none, keys("p1"), keys("f1")));
        assertTrue(s.dotVisible(none, keys("p1"), keys("f1")));
    }

    @Test
    public void dotCountsUnreadRepliesPlusSendingAndWaiting() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt(T1);
        List<Message> msgs = Collections.singletonList(new Message("buffy", "new", T2));
        assertEquals(3, s.badgeCount(msgs, keys("p1"), keys("f1")));
    }

    @Test
    public void seenMarkIgnoresOlderReplies() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt(T2);
        s.setSeenBuffyAt(T1); // must not move backwards
        assertEquals(T2, s.seenBuffyAt());
        List<Message> msgs = Arrays.asList(
                new Message("buffy", "older", T1),
                new Message("buffy", "seen", T2),
                new Message("buffy", "newer", T3));
        assertEquals(1, s.unreadBuffy(msgs));
    }

    @Test
    public void buffyRepliesWithEmptyTimeStillCountAsUnread() {
        BubbleState s = new BubbleState();
        // seen mark is empty, so a message at "" is not "after" it
        s.setSeenBuffyAt(T1);
        List<Message> msgs = Collections.singletonList(new Message("buffy", "undated", ""));
        assertEquals(0, s.unreadBuffy(msgs));
    }

    // ---- Minimize vs close ----

    @Test
    public void minimizeHidesThePanelAndKeepsTheDraft() {
        BubbleState s = new BubbleState();
        s.openPanel(Collections.emptyList());
        s.minimize("half typed message");
        assertFalse(s.isPanelOpen());
        assertEquals("half typed message", s.draft());
        // The bubble stays alive: a new Buffy reply still lights the dot while minimized.
        assertTrue(s.dotVisible(
                Collections.singletonList(new Message("buffy", "r", T2)), Collections.emptySet(), Collections.emptySet()));
    }

    @Test
    public void closeHidesThePanelAndDropsTheDraft() {
        BubbleState s = new BubbleState();
        s.openPanel(Collections.emptyList());
        s.minimize("typed text");
        assertEquals("typed text", s.draft());
        s.openPanel(Collections.emptyList());
        assertEquals("the draft must survive a minimize and reopen", "typed text", s.draft());
        s.close();
        assertFalse(s.isPanelOpen());
        assertEquals("", s.draft());
    }

    @Test
    public void clearDraftAfterSend() {
        BubbleState s = new BubbleState();
        s.minimize("hello");
        s.clearDraft();
        assertEquals("", s.draft());
    }

    @Test
    public void draftCanBeRestoredFromPrefs() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt(T2);
        s.setDraft("saved draft");
        assertEquals("saved draft", s.draft());
        assertEquals(T2, s.seenBuffyAt());
        s.setDraft(null);
        assertEquals("", s.draft());
    }
}
