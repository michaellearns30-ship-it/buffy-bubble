package com.buffy.bubble;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Local marks on messages: stars, reactions and hidden messages. They stay on the phone
 * only (in app prefs), so the shared vault row format stays exactly the same for Buffy.
 * Pure Java, unit tested on the JVM.
 */
public final class MessageMarks {
    /** The reaction row: thumbs up, thumbs down, heart, laugh, surprise, sad. */
    public static final String[] REACTIONS = {
            "\uD83D\uDC4D", "\uD83D\uDC4E", "\u2764\uFE0F",
            "\uD83D\uDE02", "\uD83D\uDE2E", "\uD83D\uDE22"};

    private final Map<String, String> reactions = new LinkedHashMap<>();
    private final Set<String> starred = new LinkedHashSet<>();
    private final Set<String> hidden = new LinkedHashSet<>();

    /** Sets a reaction, or removes it when the same emoji is tapped again. */
    public void react(String key, String emoji) {
        if (key == null || key.isEmpty() || emoji == null || emoji.isEmpty()) return;
        if (emoji.equals(reactions.get(key))) {
            reactions.remove(key);
        } else {
            reactions.put(key, emoji);
        }
    }

    public String reaction(String key) {
        return key == null ? null : reactions.get(key);
    }

    /** Adds or removes a star. Returns true when the message is now starred. */
    public boolean toggleStar(String key) {
        if (key == null || key.isEmpty()) return false;
        if (starred.contains(key)) {
            starred.remove(key);
            return false;
        }
        starred.add(key);
        return true;
    }

    public boolean isStarred(String key) {
        return key != null && starred.contains(key);
    }

    /** Hides a message on this phone only. The vault row is not changed. */
    public void hide(String key) {
        if (key != null && !key.isEmpty()) hidden.add(key);
    }

    public boolean isHidden(String key) {
        return key != null && hidden.contains(key);
    }

    /** Messages shown in the panel: hidden ones are left out. Order is kept. */
    public List<Message> visible(List<Message> messages) {
        List<Message> out = new ArrayList<>();
        if (messages == null) return out;
        for (Message m : messages) {
            if (m != null && !hidden.contains(m.key())) out.add(m);
        }
        return out;
    }

    /** Starred messages in the same order as the chat. */
    public List<Message> starredMessages(List<Message> messages) {
        List<Message> out = new ArrayList<>();
        if (messages == null) return out;
        for (Message m : messages) {
            if (m != null && starred.contains(m.key())) out.add(m);
        }
        return out;
    }

    public int starredCount() {
        return starred.size();
    }

    public String toJson() {
        try {
            JSONObject root = new JSONObject();
            JSONObject r = new JSONObject();
            for (Map.Entry<String, String> e : reactions.entrySet()) {
                r.put(e.getKey(), e.getValue());
            }
            root.put("reactions", r);
            root.put("starred", new JSONArray(starred));
            root.put("hidden", new JSONArray(hidden));
            return root.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    public static MessageMarks fromJson(String json) {
        MessageMarks m = new MessageMarks();
        if (json == null || json.trim().isEmpty()) return m;
        try {
            JSONObject root = new JSONObject(json);
            JSONObject r = root.optJSONObject("reactions");
            if (r != null) {
                Iterator<String> it = r.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = r.optString(k, "");
                    if (!v.isEmpty()) m.reactions.put(k, v);
                }
            }
            JSONArray s = root.optJSONArray("starred");
            if (s != null) {
                for (int i = 0; i < s.length(); i++) {
                    String k = s.optString(i, "");
                    if (!k.isEmpty()) m.starred.add(k);
                }
            }
            JSONArray h = root.optJSONArray("hidden");
            if (h != null) {
                for (int i = 0; i < h.length(); i++) {
                    String k = h.optString(i, "");
                    if (!k.isEmpty()) m.hidden.add(k);
                }
            }
        } catch (Exception ignored) {
        }
        return m;
    }

    /** Short local time for the Info line, for example "18 Dec 2026, 10:00". */
    public static String formatTime(String iso) {
        if (iso == null || iso.isEmpty()) return "unknown time";
        try {
            Instant t = Instant.parse(iso);
            DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
                    .withZone(ZoneId.systemDefault());
            return f.format(t);
        } catch (Exception e) {
            return iso;
        }
    }

    /** Delivery line for the Info box, from the message data and the send state. */
    public static String deliveryText(Message m, Set<String> failedKeys, Set<String> pendingKeys) {
        if (m == null) return "";
        if (!m.isFromMike()) return "From Buffy \u00b7 in the vault row";
        String k = m.key();
        if (pendingKeys != null && pendingKeys.contains(k)) return "Sending \u00b7 not confirmed yet";
        if (failedKeys != null && failedKeys.contains(k)) return "Failed \u00b7 waiting to retry";
        return "Delivered \u00b7 in the vault row";
    }
}
