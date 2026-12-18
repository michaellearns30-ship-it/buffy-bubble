package com.buffy.bubble;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

/**
 * One chat message. Stored in the shared row as {"from","text","at"}.
 * A file message also has optional fields: {"url","name","size","type","kind"}.
 */
public final class Message {
    public static final String FROM_MIKE = "mike";
    public static final String FROM_BUFFY = "buffy";

    public final String from;
    public final String text;
    public final String at;
    /** Public storage link for a file message. Empty for plain text. */
    public final String url;
    /** Original file name. Empty for plain text. */
    public final String name;
    /** File size in bytes. 0 for plain text. */
    public final long size;
    /** MIME type, for example image/jpeg. Empty for plain text. */
    public final String type;
    /** picture, video, file or screen. Empty for plain text. */
    public final String kind;

    public Message(String from, String text, String at) {
        this(from, text, at, "", "", 0L, "", "");
    }

    public Message(String from, String text, String at, String url, String name, long size,
                   String type, String kind) {
        this.from = from == null ? FROM_BUFFY : from;
        this.text = text == null ? "" : text;
        this.at = at == null ? "" : at;
        this.url = url == null ? "" : url;
        this.name = name == null ? "" : name;
        this.size = Math.max(0L, size);
        this.type = type == null ? "" : type;
        this.kind = kind == null ? "" : kind;
    }

    public boolean isFromMike() {
        return FROM_MIKE.equals(from);
    }

    public boolean hasAttachment() {
        return !url.isEmpty();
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
        if (!url.isEmpty()) o.put("url", url);
        if (!name.isEmpty()) o.put("name", name);
        if (size > 0) o.put("size", size);
        if (!type.isEmpty()) o.put("type", type);
        if (!kind.isEmpty()) o.put("kind", kind);
        return o;
    }

    static Message fromJson(JSONObject o) {
        return new Message(
                o.optString("from", FROM_BUFFY),
                o.optString("text", ""),
                o.optString("at", ""),
                o.optString("url", ""),
                o.optString("name", ""),
                o.optLong("size", 0L),
                o.optString("type", ""),
                o.optString("kind", ""));
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof Message)) return false;
        Message m = (Message) other;
        return from.equals(m.from) && text.equals(m.text) && at.equals(m.at)
                && url.equals(m.url) && name.equals(m.name) && size == m.size
                && type.equals(m.type) && kind.equals(m.kind);
    }

    @Override
    public int hashCode() {
        return Objects.hash(from, text, at, url, name, size, type, kind);
    }
}
