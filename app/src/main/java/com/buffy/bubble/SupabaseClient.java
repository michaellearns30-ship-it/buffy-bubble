package com.buffy.bubble;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Small Supabase REST client for the shared workshop_ledger row.
 * Pure Java so it can be tested on a desktop JVM.
 */
public class SupabaseClient {
    public static final String DEFAULT_URL = "https://tlkvwteyhlplrnszjhqv.supabase.co";
    public static final String DEFAULT_KEY = "sb_publishable_rqTZkbcMU_wDP2Gx3bAlGA_93DZvSr8";
    public static final String DEFAULT_ROW_ID = "buffy-bubble";
    public static final String TABLE = "workshop_ledger";

    private static final int TIMEOUT_MS = 12000;

    private final String baseUrl;
    private final String apiKey;
    private final String rowId;

    public SupabaseClient() {
        this(DEFAULT_URL, DEFAULT_KEY, DEFAULT_ROW_ID);
    }

    public SupabaseClient(String baseUrl, String apiKey, String rowId) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        this.baseUrl = b;
        this.apiKey = apiKey;
        this.rowId = rowId;
    }

    public String rowId() {
        return rowId;
    }

    /** Reads only the data column of the one row. Returns an empty list if the row does not exist yet. */
    public List<Message> fetchMessages() throws IOException {
        String url = baseUrl + "/rest/v1/" + TABLE
                + "?id=eq." + URLEncoder.encode(rowId, "UTF-8")
                + "&select=data";
        HttpURLConnection c = open(url, "GET");
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            String body = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IOException("Read failed: HTTP " + code + shortBody(body));
            }
            try {
                return ChatStore.extractMessages(body);
            } catch (JSONException e) {
                throw new IOException("Read failed: unexpected reply", e);
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * Saves the full message list into the row.
     * Uses POST upsert with resolution=merge-duplicates, which inserts the row or updates it.
     */
    public void saveMessages(List<Message> messages) throws IOException {
        String url = baseUrl + "/rest/v1/" + TABLE + "?on_conflict=id";
        HttpURLConnection c = open(url, "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal");
        byte[] out = ChatStore.wrapRow(rowId, messages).getBytes(StandardCharsets.UTF_8);
        try {
            try (OutputStream os = c.getOutputStream()) {
                os.write(out);
            }
            int code = c.getResponseCode();
            String body = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IOException("Save failed: HTTP " + code + shortBody(body));
            }
        } finally {
            c.disconnect();
        }
    }

    private HttpURLConnection open(String url, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setUseCaches(false);
        c.setRequestProperty("apikey", apiKey);
        c.setRequestProperty("Authorization", "Bearer " + apiKey);
        return c;
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream stream = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = stream.read(chunk)) != -1) {
                buf.write(chunk, 0, n);
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String shortBody(String body) {
        if (body == null || body.isEmpty()) return "";
        String oneLine = body.replace('\n', ' ').trim();
        return " - " + (oneLine.length() > 160 ? oneLine.substring(0, 160) : oneLine);
    }
}
