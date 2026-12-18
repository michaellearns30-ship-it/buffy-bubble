package com.buffy.bubble;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Publishes a short wake-up note to Mike's ntfy topic. Best effort only. */
public class NtfyClient {
    public static final String DEFAULT_TOPIC_URL = "https://ntfy.sh/bloodxcode-vault-9482";
    private static final int TIMEOUT_MS = 8000;

    private final String topicUrl;

    public NtfyClient() {
        this(DEFAULT_TOPIC_URL);
    }

    public NtfyClient(String topicUrl) {
        this.topicUrl = topicUrl;
    }

    /** Posts body "Bubble: <text>". Returns true when ntfy accepted it. */
    public boolean publish(String text) {
        return post("Bubble: " + text, null, null);
    }

    /**
     * Wake ping for the "Wake Buffy" button or a sent "check bubble" message.
     * Same topic and same body shape as a normal ping, with a clear title and high priority
     * so a Tasker profile can pick it out. Returns true when ntfy accepted it.
     */
    public boolean publishWake(String text) {
        return post("Bubble: " + text, Wake.PING_TITLE, Wake.PING_PRIORITY);
    }

    private boolean post(String body, String title, String priority) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(topicUrl).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            if (title != null) c.setRequestProperty("X-Title", title);
            if (priority != null) c.setRequestProperty("X-Priority", priority);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) {
                os.write(bytes);
            }
            int code = c.getResponseCode();
            return code >= 200 && code < 300;
        } catch (IOException e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
