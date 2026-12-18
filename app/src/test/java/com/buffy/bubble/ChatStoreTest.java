package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ChatStoreTest {

    @Test
    public void mergeOrdersOldestFirstNewestLast() {
        Message m3 = new Message("buffy", "third", "2026-12-18T10:00:03.000Z");
        Message m1 = new Message("mike", "first", "2026-12-18T10:00:01.000Z");
        Message m2 = new Message("buffy", "second", "2026-12-18T10:00:02.000Z");

        List<Message> merged = ChatStore.merge(Arrays.asList(m3, m1), Collections.singletonList(m2));

        assertEquals(3, merged.size());
        assertEquals("first", merged.get(0).text);
        assertEquals("second", merged.get(1).text);
        assertEquals("third", merged.get(2).text);
    }

    @Test
    public void mergeRemovesDuplicates() {
        Message mike = new Message("mike", "hello", "2026-12-18T10:00:01.000Z");
        Message buffy = new Message("buffy", "hi Mike", "2026-12-18T10:00:02.000Z");

        List<Message> merged = ChatStore.merge(
                Arrays.asList(mike, buffy),
                Arrays.asList(new Message("mike", "hello", "2026-12-18T10:00:01.000Z"), buffy));

        assertEquals(2, merged.size());
    }

    @Test
    public void mergeKeepsSameTextAtDifferentTimes() {
        Message a = new Message("mike", "ok", "2026-12-18T10:00:01.000Z");
        Message b = new Message("mike", "ok", "2026-12-18T10:00:09.000Z");

        List<Message> merged = ChatStore.merge(Collections.singletonList(a), Collections.singletonList(b));

        assertEquals(2, merged.size());
        assertFalse(merged.get(0).key().equals(merged.get(1).key()));
    }

    @Test
    public void messagesFromBothSidesStayInOrder() {
        List<Message> merged = ChatStore.merge(
                Collections.singletonList(new Message("buffy", "reply", "2026-12-18T10:00:05.000Z")),
                Collections.singletonList(new Message("mike", "question", "2026-12-18T10:00:01.000Z")));

        assertTrue(merged.get(0).isFromMike());
        assertFalse(merged.get(1).isFromMike());
    }

    @Test
    public void extractMessagesHandlesMissingRow() throws Exception {
        assertEquals(0, ChatStore.extractMessages("[]").size());
        assertEquals(0, ChatStore.extractMessages("").size());
    }

    @Test
    public void extractMessagesReadsSupabaseRow() throws Exception {
        String body = "[{\"data\":{\"messages\":["
                + "{\"from\":\"mike\",\"text\":\"yo\",\"at\":\"2026-12-18T10:00:01.000Z\"},"
                + "{\"from\":\"buffy\",\"text\":\"hey\",\"at\":\"2026-12-18T10:00:02.000Z\"}]}}]";

        List<Message> msgs = ChatStore.extractMessages(body);

        assertEquals(2, msgs.size());
        assertEquals("mike", msgs.get(0).from);
        assertEquals("yo", msgs.get(0).text);
        assertEquals("buffy", msgs.get(1).from);
        assertEquals("2026-12-18T10:00:02.000Z", msgs.get(1).at);
    }

    @Test
    public void wrapRowBuildsUpsertBody() throws Exception {
        List<Message> msgs = Collections.singletonList(
                new Message("mike", "hi \"Buffy\"\nline 2", "2026-12-18T10:00:01.000Z"));

        JSONObject row = new JSONObject(ChatStore.wrapRow("buffy-bubble", msgs));

        assertEquals("buffy-bubble", row.getString("id"));
        JSONArray arr = row.getJSONObject("data").getJSONArray("messages");
        assertEquals(1, arr.length());
        assertEquals("mike", arr.getJSONObject(0).getString("from"));
        assertEquals("hi \"Buffy\"\nline 2", arr.getJSONObject(0).getString("text"));
        assertEquals("2026-12-18T10:00:01.000Z", arr.getJSONObject(0).getString("at"));
    }

    @Test
    public void cacheRoundTripKeepsUnicodeAndSymbols() {
        List<Message> msgs = new ArrayList<>();
        msgs.add(new Message("mike", "caf\u00e9 \ud83d\ude00 \"quoted\" \\ slash\nnew line", "2026-12-18T10:00:01.000Z"));
        msgs.add(new Message("buffy", "ok", "2026-12-18T10:00:02.000Z"));

        List<Message> back = ChatStore.parseMessagesJson(ChatStore.messagesJson(msgs));

        assertEquals(msgs, back);
    }

    @Test
    public void nowIsoIsUtcAndSortable() {
        String a = ChatStore.nowIso();
        String b = ChatStore.nowIso();
        assertTrue(a.endsWith("Z"));
        assertTrue(a.compareTo(b) <= 0);
    }
}
