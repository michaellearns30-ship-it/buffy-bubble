package com.buffy.bubble;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Small Supabase Storage client. Uploads one file and builds its public link.
 * Pure Java so it can be tested on a desktop JVM.
 *
 * Files go to the public bucket "buffy-bubble". A public bucket lets Buffy fetch a file
 * with only the publishable key (or the public link) and needs no signed link or service key.
 */
public class StorageClient {
    public static final String DEFAULT_BUCKET = "buffy-bubble";
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 60000;

    public interface Progress {
        void onProgress(int percent);
    }

    private final String baseUrl;
    private final String apiKey;
    private final String bucket;

    public StorageClient() {
        this(SupabaseClient.DEFAULT_URL, SupabaseClient.DEFAULT_KEY, DEFAULT_BUCKET);
    }

    public StorageClient(String baseUrl, String apiKey, String bucket) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        this.baseUrl = b;
        this.apiKey = apiKey;
        this.bucket = bucket;
    }

    public String bucket() {
        return bucket;
    }

    /** Public link for an object. Anyone with the link can read it. */
    public String publicUrl(String path) {
        return baseUrl + "/storage/v1/object/public/" + encode(bucket) + "/" + encodePath(path);
    }

    /**
     * Uploads the file with POST to /storage/v1/object/{bucket}/{path}.
     * Calls progress with 0..100. Throws IOException on any HTTP or network error.
     */
    public void upload(String path, String contentType, File file, Progress progress) throws IOException {
        long length = file.length();
        String url = baseUrl + "/storage/v1/object/" + encode(bucket) + "/" + encodePath(path);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setDoOutput(true);
        c.setUseCaches(false);
        c.setRequestProperty("apikey", apiKey);
        c.setRequestProperty("Authorization", "Bearer " + apiKey);
        c.setRequestProperty("Content-Type",
                contentType == null || contentType.isEmpty() ? "application/octet-stream" : contentType);
        c.setRequestProperty("x-upsert", "true");
        c.setFixedLengthStreamingMode(length);
        long sent = 0;
        int lastPercent = -1;
        try {
            if (progress != null) progress.onProgress(0);
            try (InputStream in = new FileInputStream(file); OutputStream os = c.getOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    os.write(buf, 0, n);
                    sent += n;
                    if (progress != null && length > 0) {
                        int pct = (int) Math.min(100L, (sent * 100L) / length);
                        if (pct != lastPercent) {
                            lastPercent = pct;
                            progress.onProgress(pct);
                        }
                    }
                }
            }
            int code = c.getResponseCode();
            String body = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IOException("Upload failed: HTTP " + code + shortBody(body));
            }
        } finally {
            c.disconnect();
        }
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }

    private static String encodePath(String path) {
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(encode(parts[i]));
        }
        return sb.toString();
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
