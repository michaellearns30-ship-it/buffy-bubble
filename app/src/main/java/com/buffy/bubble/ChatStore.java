package com.buffy.bubble;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure Java helpers for the shared row format and message ordering. No Android imports. */
public final class ChatStore {
    /** Supabase Storage free tier limits, shown in the app. */
    public static final long MAX_FILE_BYTES = 50L * 1024L * 1024L;
    public static final long FREE_STORAGE_BYTES = 1024L * 1024L * 1024L;

    private ChatStore() {
    }

    /** Short file size for labels, for example "120 KB" or "1.5 MB". */
    public static String prettySize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return Math.round(kb) + " KB";
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb);
        return String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0);
    }

    /** Current time as an ISO-8601 UTC string, for example 2026-12-18T04:05:12.345Z. */
    public static String nowIso() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
    }

    /**
     * Joins two message lists: removes duplicates by key, then sorts oldest first.
     * Messages with the same time keep their input order (a before b).
     */
    public static List<Message> merge(List<Message> a, List<Message> b) {
        Map<String, Message> unique = new LinkedHashMap<>();
        if (a != null) {
            for (Message m : a) {
                if (m != null) unique.put(m.key(), m);
            }
        }
        if (b != null) {
            for (Message m : b) {
                if (m != null) unique.putIfAbsent(m.key(), m);
            }
        }
        List<Message> out = new ArrayList<>(unique.values());
        Collections.sort(out, (x, y) -> {
            int c = Long.compare(timeOf(x), timeOf(y));
            if (c != 0) return c;
            return x.at.compareTo(y.at);
        });
        return out;
    }

    private static long timeOf(Message m) {
        try {
            return Instant.parse(m.at).toEpochMilli();
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
    }

    /** Parses the JSON array stored in the row: [{"from":..,"text":..,"at":..}, ...]. */
    public static List<Message> fromJsonArray(JSONArray array) throws JSONException {
        List<Message> out = new ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o != null) out.add(Message.fromJson(o));
        }
        return out;
    }

    public static JSONArray toJsonArray(List<Message> messages) throws JSONException {
        JSONArray arr = new JSONArray();
        if (messages != null) {
            for (Message m : messages) {
                arr.put(m.toJson());
            }
        }
        return arr;
    }

    /** Local cache format: just the messages array. */
    public static String messagesJson(List<Message> messages) {
        try {
            return toJsonArray(messages).toString();
        } catch (JSONException e) {
            return "[]";
        }
    }

    public static List<Message> parseMessagesJson(String json) {
        if (json == null || json.isEmpty()) return new ArrayList<>();
        try {
            return fromJsonArray(new JSONArray(json));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** Parses a Supabase GET response: [{"data":{"messages":[...]}}]. An empty row list gives no messages. */
    public static List<Message> extractMessages(String responseBody) throws JSONException {
        List<Message> out = new ArrayList<>();
        if (responseBody == null || responseBody.trim().isEmpty()) return out;
        JSONArray rows = new JSONArray(responseBody);
        if (rows.length() == 0) return out;
        JSONObject row = rows.optJSONObject(0);
        if (row == null) return out;
        JSONObject data = row.optJSONObject("data");
        if (data == null) return out;
        return fromJsonArray(data.optJSONArray("messages"));
    }

    /** Builds the upsert body: {"id":"buffy-bubble","data":{"messages":[...]}}. */
    public static String wrapRow(String rowId, List<Message> messages) {
        try {
            JSONObject data = new JSONObject();
            data.put("messages", toJsonArray(messages));
            JSONObject row = new JSONObject();
            row.put("id", rowId);
            row.put("data", data);
            return row.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
