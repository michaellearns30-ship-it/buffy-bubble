package com.buffy.bubble;

import java.util.Arrays;
import java.util.List;

/**
 * Manual live check against the real Supabase project. Not a JUnit test, so the normal
 * unit test run does not touch the network or the real rows.
 *
 * Run:  java -cp <classes>:<org.json.jar> com.buffy.bubble.LiveSupabaseCheck
 *
 * It only READS the real "buffy-bubble" row. Write checks use a separate row id
 * "buffy-bubble-selftest" so Mike's real thread is never touched. The key cannot delete,
 * so that small self-test row stays in the table.
 */
public final class LiveSupabaseCheck {
    private LiveSupabaseCheck() {
    }

    public static void main(String[] args) throws Exception {
        SupabaseClient real = new SupabaseClient();
        List<Message> realMessages = real.fetchMessages();
        System.out.println("PASS read real row " + real.rowId() + " (messages=" + realMessages.size() + ")");

        SupabaseClient test = new SupabaseClient(
                SupabaseClient.DEFAULT_URL, SupabaseClient.DEFAULT_KEY, "buffy-bubble-selftest");
        List<Message> before = test.fetchMessages();
        System.out.println("PASS read self-test row (messages=" + before.size() + ")");

        String stamp = String.valueOf(System.currentTimeMillis());
        Message mike = new Message("mike", "selftest mike " + stamp, "2026-01-01T00:00:02.000Z");
        Message buffy = new Message("buffy", "selftest buffy " + stamp, "2026-01-01T00:00:01.000Z");
        List<Message> toSave = ChatStore.merge(before, Arrays.asList(mike, buffy));
        test.saveMessages(toSave);

        List<Message> after = test.fetchMessages();
        check(after.contains(mike), "saved mike message is in the row");
        check(after.contains(buffy), "saved buffy message is in the row");

        List<Message> expected = ChatStore.merge(before, Arrays.asList(mike, buffy));
        check(expected.equals(after), "row comes back in oldest-first order with no duplicates");

        // Second upsert must update the same row, not add a new one.
        Message mike2 = new Message("mike", "selftest mike 2 " + stamp, "2026-01-01T00:00:03.000Z");
        test.saveMessages(ChatStore.merge(after, Arrays.asList(mike2)));
        List<Message> after2 = test.fetchMessages();
        check(after2.contains(mike2), "second upsert kept the first messages");
        check(after2.size() == expected.size() + 1, "second upsert added exactly one message");

        System.out.println("LIVE SUPABASE CHECK PASSED (self-test row messages=" + after2.size() + ")");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAILED: " + what);
        }
        System.out.println("PASS " + what);
    }
}
