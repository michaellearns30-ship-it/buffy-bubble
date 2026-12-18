package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/** Local message marks: reactions, stars, hidden messages, time and delivery text. */
public class MessageMarksTest {
    private static final String T1 = "2026-12-18T10:00:01.000Z";
    private static final String T2 = "2026-12-18T10:00:02.000Z";
    private static final String T3 = "2026-12-18T10:00:03.000Z";

    private static Message mike(String text, String at) {
        return new Message("mike", text, at);
    }

    private static Message buffy(String text, String at) {
        return new Message("buffy", text, at);
    }

    @Test
    public void reactionRowHasSixEmoji() {
        assertEquals(6, MessageMarks.REACTIONS.length);
        assertEquals("\uD83D\uDC4D", MessageMarks.REACTIONS[0]);
        assertEquals("\uD83D\uDC4E", MessageMarks.REACTIONS[1]);
    }

    @Test
    public void reactSetsAndTappingTheSameEmojiAgainRemovesIt() {
        MessageMarks m = new MessageMarks();
        Message msg = mike("hi", T1);
        m.react(msg.key(), "\uD83D\uDC4D");
        assertEquals("\uD83D\uDC4D", m.reaction(msg.key()));

        m.react(msg.key(), "\uD83D\uDE02");
        assertEquals("a new emoji replaces the old one", "\uD83D\uDE02", m.reaction(msg.key()));

        m.react(msg.key(), "\uD83D\uDE02");
        assertNull("tapping the same emoji removes the reaction", m.reaction(msg.key()));
    }

    @Test
    public void reactionsArePerMessage() {
        MessageMarks m = new MessageMarks();
        Message a = mike("one", T1);
        Message b = buffy("two", T2);
        m.react(a.key(), "\uD83D\uDC4D");
        assertNull(m.reaction(b.key()));
        m.react(b.key(), "\u2764\uFE0F");
        assertEquals("\uD83D\uDC4D", m.reaction(a.key()));
        assertEquals("\u2764\uFE0F", m.reaction(b.key()));
    }

    @Test
    public void starTogglesAndStarredListKeepsChatOrder() {
        MessageMarks m = new MessageMarks();
        Message a = mike("first", T1);
        Message b = buffy("second", T2);
        Message c = mike("third", T3);

        assertTrue(m.toggleStar(c.key()));
        assertTrue(m.toggleStar(a.key()));
        assertTrue(m.isStarred(a.key()));
        assertFalse(m.isStarred(b.key()));
        assertEquals(2, m.starredCount());

        List<Message> starred = m.starredMessages(Arrays.asList(a, b, c));
        assertEquals(2, starred.size());
        assertEquals("first", starred.get(0).text);
        assertEquals("third", starred.get(1).text);

        assertFalse("tapping Star again unstars", m.toggleStar(a.key()));
        assertEquals(1, m.starredCount());
        assertEquals("third", m.starredMessages(Arrays.asList(a, b, c)).get(0).text);
    }

    @Test
    public void hideRemovesTheMessageFromTheVisibleListOnly() {
        MessageMarks m = new MessageMarks();
        Message a = mike("keep", T1);
        Message b = buffy("hide me", T2);
        Message c = mike("keep too", T3);

        m.hide(b.key());
        assertTrue(m.isHidden(b.key()));
        assertFalse(m.isHidden(a.key()));

        List<Message> shown = m.visible(Arrays.asList(a, b, c));
        assertEquals(2, shown.size());
        assertEquals("keep", shown.get(0).text);
        assertEquals("keep too", shown.get(1).text);
        assertEquals("the original list is not changed", 3, Arrays.asList(a, b, c).size());
    }

    @Test
    public void hiddenMessageCanStillBeStarredAndListed() {
        MessageMarks m = new MessageMarks();
        Message b = buffy("hidden but starred", T2);
        m.hide(b.key());
        m.toggleStar(b.key());
        assertEquals(0, m.visible(Collections.singletonList(b)).size());
        assertEquals(1, m.starredMessages(Collections.singletonList(b)).size());
    }

    @Test
    public void jsonRoundTripKeepsStarsReactionsAndHidden() {
        MessageMarks m = new MessageMarks();
        Message a = mike("one", T1);
        Message b = buffy("two", T2);
        Message c = mike("three", T3);
        m.toggleStar(a.key());
        m.react(b.key(), "\uD83D\uDE22");
        m.hide(c.key());

        MessageMarks back = MessageMarks.fromJson(m.toJson());

        assertTrue(back.isStarred(a.key()));
        assertEquals("\uD83D\uDE22", back.reaction(b.key()));
        assertTrue(back.isHidden(c.key()));
        assertEquals(1, back.starredCount());
        assertEquals(2, back.visible(Arrays.asList(a, b, c)).size());
    }

    @Test
    public void fromJsonHandlesEmptyOrBrokenText() {
        assertEquals(0, MessageMarks.fromJson(null).starredCount());
        assertEquals(0, MessageMarks.fromJson("").starredCount());
        assertEquals(0, MessageMarks.fromJson("not json").starredCount());
        assertEquals(0, MessageMarks.fromJson("{}").starredCount());
    }

    @Test
    public void emptyKeysAreIgnored() {
        MessageMarks m = new MessageMarks();
        m.react("", "\uD83D\uDC4D");
        m.hide(null);
        assertFalse(m.toggleStar(""));
        assertNull(m.reaction(""));
        assertEquals(0, m.starredCount());
    }

    @Test
    public void formatTimeIsReadableAndSafe() {
        String t = MessageMarks.formatTime(T1);
        assertTrue("must contain the year", t.contains("2026"));
        assertTrue("must contain the day", t.contains("18"));
        assertEquals("unknown time", MessageMarks.formatTime(""));
        assertEquals("unknown time", MessageMarks.formatTime(null));
        assertEquals("bad time", MessageMarks.formatTime("bad time"));
    }

    @Test
    public void deliveryTextForMikesMessagesUsesSendState() {
        Message m = mike("hello", T1);
        String k = m.key();
        assertEquals("Delivered \u00b7 in the vault row",
                MessageMarks.deliveryText(m, Collections.emptySet(), Collections.emptySet()));
        assertEquals("Sending \u00b7 not confirmed yet",
                MessageMarks.deliveryText(m, Collections.emptySet(), Collections.singleton(k)));
        assertEquals("Failed \u00b7 waiting to retry",
                MessageMarks.deliveryText(m, Collections.singleton(k), Collections.emptySet()));
        assertEquals("Sending \u00b7 not confirmed yet",
                MessageMarks.deliveryText(m, new LinkedHashSet<>(Collections.singletonList(k)),
                        new LinkedHashSet<>(Collections.singletonList(k))));
    }

    @Test
    public void deliveryTextForBuffySaysItIsFromTheVaultRow() {
        Message b = buffy("hi Mike", T2);
        assertEquals("From Buffy \u00b7 in the vault row",
                MessageMarks.deliveryText(b, Collections.emptySet(), Collections.emptySet()));
    }
}
