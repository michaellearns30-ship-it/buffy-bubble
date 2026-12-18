package com.buffy.bubble;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

/** One chat message. Stored in the shared row as {"from","text","at"}. */
public final class Message {
    public static final String FROM_MIKE = "mike";
    public static final String FROM_BUFFY = "buffy";

    public final String from;
    public final String text;
    public final String at;

    public Message(String from, String text, String at) {
        this.from = from == null ? FROM_BUFFY : from;
        this.text = text == null ? "" : text;
        this.at = at == null ? "" : at;
    }

    public boolean isFromMike() {
        return FROM_MIKE.equals(from);
    }

    /** Stable identity used to remove duplicates when local and remote copies merge. */
    public String key() {
        return from + "\u001f" + at + "\u001f" + text;
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("from", from);
        o.put("text", text);
        o.put("at", at);
        return o;
    }

    static Message fromJson(JSONObject o) {
        return new Message(o.optString("from", FROM_BUFFY), o.optString("text", ""), o.optString("at", ""));
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof Message)) return false;
        Message m = (Message) other;
        return from.equals(m.from) && text.equals(m.text) && at.equals(m.at);
    }

    @Override
    public int hashCode() {
        return Objects.hash(from, text, at);
    }
}
