package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Runs the real ChatEngine + SupabaseClient + NtfyClient against a local fake HTTP server.
 * This checks the save, failure, retry, ntfy and poll logic without touching the real row.
 */
public class ChatEngineTest {

    private FakeServer server;
    private SupabaseClient supabase;
    private NtfyClient ntfy;
    private ChatEngine engine;
    private final Executor direct = Runnable::run;
    private final ChatEngine.Ui directUi = Runnable::run;

    private volatile List<Message> row = new ArrayList<>();
    private final List<String> ntfyBodies = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean failWrites = false;
    private volatile boolean failNtfy = false;
    private volatile String lastPrefer = null;
    private volatile String lastQuery = null;

    private List<Message> lastMessages = new ArrayList<>();
    private Set<String> lastFailed = new LinkedHashSet<>();
    private int changeCount = 0;
    private boolean lastScrollFlag = false;
    private boolean anyScrollFlag = false;

    @Before
    public void setUp() throws Exception {
        server = new FakeServer((method, path, query, headers, body) -> {
            if (path.equals("/rest/v1/workshop_ledger")) {
                lastQuery = query;
                if ("GET".equals(method)) {
                    if (query == null || !query.contains("id=eq.buffy-bubble") || !query.contains("select=data")) {
                        return new FakeServer.Resp(400, "{\"message\":\"bad query\"}");
                    }
                    JSONObject data = new JSONObject();
                    data.put("messages", ChatStore.toJsonArray(row));
                    JSONObject rowObj = new JSONObject();
                    rowObj.put("data", data);
                    JSONArray rows = new JSONArray();
                    rows.put(rowObj);
                    return new FakeServer.Resp(200, rows.toString());
                }
                if ("POST".equals(method) || "PATCH".equals(method)) {
                    String prefer = headers.get("prefer");
                    lastPrefer = prefer;
                    if (failWrites) {
                        return new FakeServer.Resp(500, "{\"message\":\"simulated failure\"}");
                    }
                    if (query == null || !query.contains("on_conflict=id")) {
                        return new FakeServer.Resp(400, "{\"message\":\"missing on_conflict\"}");
                    }
                    if (prefer == null || !prefer.contains("resolution=merge-duplicates")) {
                        return new FakeServer.Resp(400, "{\"message\":\"missing prefer\"}");
                    }
                    JSONObject parsed = new JSONObject(body);
                    if (!"buffy-bubble".equals(parsed.getString("id"))) {
                        return new FakeServer.Resp(400, "{\"message\":\"bad id\"}");
                    }
                    row = ChatStore.fromJsonArray(parsed.getJSONObject("data").getJSONArray("messages"));
                    return new FakeServer.Resp(201, "");
                }
                return new FakeServer.Resp(405, "{\"message\":\"method not allowed\"}");
            }
            if (path.equals("/ntfy")) {
                ntfyBodies.add(body);
                return new FakeServer.Resp(failNtfy ? 500 : 200, "{}");
            }
            return new FakeServer.Resp(404, "{\"message\":\"not found\"}");
        });

        supabase = new SupabaseClient("http://127.0.0.1:" + server.port(), "test-key", "buffy-bubble");
        ntfy = new NtfyClient("http://127.0.0.1:" + server.port() + "/ntfy");

        engine = new ChatEngine(supabase, ntfy, direct, directUi);
        engine.setListener((messages, failedKeys, scrollToBottom) -> {
            lastMessages = new ArrayList<>(messages);
            lastFailed = new LinkedHashSet<>(failedKeys);
            lastScrollFlag = scrollToBottom;
            if (scrollToBottom) anyScrollFlag = true;
            changeCount++;
        });
    }

    @After
    public void tearDown() {
        if (server != null) server.close();
    }

    @Test
    public void sendShowsSentSavesRowAndPublishesNtfy() {
        engine.send("Hello Buffy");

        assertEquals(1, lastMessages.size());
        assertEquals("mike", lastMessages.get(0).from);
        assertEquals("Hello Buffy", lastMessages.get(0).text);
        assertTrue("message must show as Sent right away", lastFailed.isEmpty());
        assertTrue("send must ask for scroll to bottom", anyScrollFlag);

        assertEquals(1, row.size());
        assertEquals("Hello Buffy", row.get(0).text);
        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: Hello Buffy", ntfyBodies.get(0));
        assertTrue(lastPrefer.contains("resolution=merge-duplicates"));
        assertTrue(lastQuery.contains("on_conflict=id"));
    }

    @Test
    public void failedSaveMarksNotSentAndRetrySavesOnce() {
        failWrites = true;
        engine.send("Retry me");

        assertEquals(1, lastMessages.size());
        assertEquals(1, lastFailed.size());
        assertEquals(lastMessages.get(0).key(), lastFailed.iterator().next());
        assertEquals(0, row.size());
        assertEquals("ntfy must wait for a saved message", 0, ntfyBodies.size());

        failWrites = false;
        engine.retry(lastMessages.get(0));

        assertTrue("retry must show Sent at once", lastFailed.isEmpty());
        assertEquals(1, row.size());
        assertEquals("Retry me", row.get(0).text);
        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: Retry me", ntfyBodies.get(0));
        assertEquals(1, engine.messages().size());
    }

    @Test
    public void failedRetryStaysNotSent() {
        failWrites = true;
        engine.send("Still broken");
        engine.retry(engine.messages().get(0));

        assertEquals(1, lastFailed.size());
        assertEquals(0, row.size());
        assertEquals(0, ntfyBodies.size());
    }

    @Test
    public void ntfyFailureDoesNotMarkMessageNotSent() {
        failNtfy = true;
        engine.send("Saved without ntfy");

        assertTrue(lastFailed.isEmpty());
        assertEquals(1, row.size());
        assertEquals(1, ntfyBodies.size());
    }

    @Test
    public void pollAddsBuffyRepliesAndKeepsOrder() {
        row = new ArrayList<>(Arrays.asList(
                new Message("buffy", "second", "2099-01-01T00:00:02.000Z"),
                new Message("mike", "first", "2020-01-01T00:00:01.000Z")));

        engine.poll();

        List<Message> msgs = engine.messages();
        assertEquals(2, msgs.size());
        assertEquals("first", msgs.get(0).text);
        assertEquals("second", msgs.get(1).text);
        assertFalse("poll must not force a scroll", lastScrollFlag);
    }

    @Test
    public void pollWritesNothingToTheRow() {
        row = new ArrayList<>(Collections.singletonList(
                new Message("buffy", "hello Mike", "2026-12-18T10:00:00.000Z")));

        engine.poll();

        assertEquals(1, engine.messages().size());
        assertEquals(0, ntfyBodies.size());
        assertEquals("poll must only read", 1, row.size());
    }

    @Test
    public void pollKeepsFailedMessageAndBuffyReply() {
        failWrites = true;
        engine.send("local only");
        String failedKey = engine.messages().get(0).key();

        row = new ArrayList<>(Collections.singletonList(
                new Message("buffy", "remote reply", "2099-01-01T00:00:00.000Z")));
        engine.poll();

        List<Message> msgs = engine.messages();
        assertEquals(2, msgs.size());
        assertEquals("local only", msgs.get(0).text);
        assertEquals("remote reply", msgs.get(1).text);
        assertTrue(engine.failedKeys().contains(failedKey));
    }

    @Test
    public void pollTwiceDoesNotDuplicateMessages() {
        row = new ArrayList<>(Collections.singletonList(
                new Message("buffy", "once", "2026-12-18T10:00:00.000Z")));

        engine.poll();
        engine.poll();
        engine.send("reply from mike");
        engine.poll();

        assertEquals(2, engine.messages().size());
        assertEquals(2, row.size());
    }

    @Test
    public void cachedMessagesLoadWithoutNetwork() {
        ChatEngine offline = new ChatEngine(supabase, ntfy, direct, directUi);
        Message cached = new Message("buffy", "from cache", "2026-12-18T09:00:00.000Z");
        offline.loadCached(Collections.singletonList(cached), Collections.singleton(cached.key()));

        assertEquals(1, offline.messages().size());
        assertEquals("from cache", offline.messages().get(0).text);
        assertTrue(offline.failedKeys().contains(cached.key()));
        assertEquals(0, row.size());
    }

    @Test
    public void emptySendIsIgnored() {
        engine.send("   ");

        assertEquals(0, engine.messages().size());
        assertEquals(0, row.size());
        assertEquals(0, changeCount);
    }

    /** Tiny one-request-at-a-time HTTP/1.1 server for JVM unit tests. */
    static final class FakeServer implements AutoCloseable {
        interface Handler {
            Resp handle(String method, String path, String query, Map<String, String> headers, String body)
                    throws Exception;
        }

        static final class Resp {
            final int code;
            final String body;

            Resp(int code, String body) {
                this.code = code;
                this.body = body;
            }
        }

        private final ServerSocket socket;
        private final Handler handler;
        private final Thread thread;
        private volatile boolean running = true;

        FakeServer(Handler handler) throws IOException {
            this.handler = handler;
            this.socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            this.thread = new Thread(this::loop, "fake-http");
            this.thread.setDaemon(true);
            this.thread.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        private void loop() {
            while (running) {
                try (Socket s = socket.accept()) {
                    handleConnection(s);
                } catch (IOException e) {
                    if (!running) break;
                }
            }
        }

        private void handleConnection(Socket s) throws IOException {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            int newlineRun = 0;
            while ((b = in.read()) != -1) {
                head.write(b);
                if (b == '\r' || b == '\n') {
                    newlineRun++;
                    if (newlineRun == 4) break;
                } else {
                    newlineRun = 0;
                }
            }
            if (newlineRun < 4) return;

            String[] lines = head.toString("ISO-8859-1").split("\r\n");
            String[] first = lines[0].split(" ");
            String method = first[0];
            String target = first.length > 1 ? first[1] : "/";
            String path = target;
            String query = null;
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }

            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) {
                    headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(c + 1).trim());
                }
            }

            int len = 0;
            try {
                len = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            } catch (NumberFormatException ignored) {
            }
            byte[] bodyBytes = new byte[len];
            int off = 0;
            while (off < len) {
                int n = in.read(bodyBytes, off, len - off);
                if (n < 0) break;
                off += n;
            }
            String body = new String(bodyBytes, 0, off, StandardCharsets.UTF_8);

            Resp resp;
            try {
                resp = handler.handle(method, path, query, headers, body);
            } catch (Exception e) {
                resp = new Resp(500, "{\"message\":\"handler error\"}");
            }
            byte[] out = resp.body.getBytes(StandardCharsets.UTF_8);
            String reason = resp.code == 200 ? "OK" : resp.code == 201 ? "Created" : "Error";
            String headOut = "HTTP/1.1 " + resp.code + " " + reason + "\r\n"
                    + "Content-Type: application/json\r\n"
                    + "Content-Length: " + out.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream os = s.getOutputStream();
            os.write(headOut.getBytes(StandardCharsets.ISO_8859_1));
            os.write(out);
            os.flush();
        }

        @Override
        public void close() {
            running = false;
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
