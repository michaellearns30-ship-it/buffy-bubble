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
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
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
 * Runs the real ChatEngine + SupabaseClient + StorageClient + NtfyClient against a local
 * fake HTTP server. This checks save, row read-back, uploads, progress, failure, retry,
 * ntfy and poll logic without touching the real row or the real bucket.
 */
public class ChatEngineTest {

    private FakeServer server;
    private SupabaseClient supabase;
    private NtfyClient ntfy;
    private StorageClient storage;
    private ChatEngine engine;
    private final Executor direct = Runnable::run;
    private final ChatEngine.Ui directUi = Runnable::run;

    private volatile List<Message> row = new ArrayList<>();
    private final List<String> ntfyBodies = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ntfyTitles = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ntfyPriorities = Collections.synchronizedList(new ArrayList<>());
    private final List<Boolean> wakeResults = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean failWrites = false;
    private volatile boolean dropWrites = false;
    private volatile boolean failNtfy = false;
    private volatile boolean failReadAfterWrite = false;
    private volatile boolean failUploads = false;
    private volatile boolean wroteOnce = false;
    private volatile int getCount = 0;
    private volatile int uploadCount = 0;
    private volatile String lastPrefer = null;
    private volatile String lastQuery = null;
    private volatile String lastWriteQuery = null;
    private volatile String lastUploadPath = null;
    private volatile String lastUploadType = null;
    private volatile String lastUploadKey = null;
    private volatile String lastUploadBody = null;

    private List<Message> lastMessages = new ArrayList<>();
    private Set<String> lastFailed = new LinkedHashSet<>();
    private Set<String> lastPending = new LinkedHashSet<>();
    private Map<String, Integer> lastProgress = new HashMap<>();
    private int changeCount = 0;
    private boolean lastScrollFlag = false;
    private boolean anyScrollFlag = false;
    private boolean sawPending = false;
    private boolean sawUploadProgress = false;

    @Before
    public void setUp() throws Exception {
        server = new FakeServer((method, path, query, headers, body) -> {
            if (path.startsWith("/storage/v1/object/buffy-bubble/")) {
                if (!"POST".equals(method)) {
                    return new FakeServer.Resp(405, "{\"message\":\"method not allowed\"}");
                }
                lastUploadPath = path;
                lastUploadType = headers.get("content-type");
                lastUploadKey = headers.get("apikey");
                lastUploadBody = body;
                uploadCount++;
                if (failUploads) {
                    return new FakeServer.Resp(400,
                            "{\"statusCode\":\"404\",\"error\":\"Bucket not found\"}");
                }
                return new FakeServer.Resp(200, "{\"Key\":\"ok\"}");
            }
            if (path.equals("/rest/v1/workshop_ledger")) {
                lastQuery = query;
                if ("GET".equals(method)) {
                    getCount++;
                    if (failReadAfterWrite && wroteOnce) {
                        return new FakeServer.Resp(500, "{\"message\":\"read-back failed\"}");
                    }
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
                    lastWriteQuery = query;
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
                    wroteOnce = true;
                    if (dropWrites) {
                        // Accepted by the server, but the row never changes.
                        return new FakeServer.Resp(201, "");
                    }
                    row = ChatStore.fromJsonArray(parsed.getJSONObject("data").getJSONArray("messages"));
                    return new FakeServer.Resp(201, "");
                }
                return new FakeServer.Resp(405, "{\"message\":\"method not allowed\"}");
            }
            if (path.equals("/ntfy")) {
                ntfyBodies.add(body);
                ntfyTitles.add(headers.get("x-title"));
                ntfyPriorities.add(headers.get("x-priority"));
                return new FakeServer.Resp(failNtfy ? 500 : 200, "{}");
            }
            return new FakeServer.Resp(404, "{\"message\":\"not found\"}");
        });

        supabase = new SupabaseClient("http://127.0.0.1:" + server.port(), "test-key", "buffy-bubble");
        ntfy = new NtfyClient("http://127.0.0.1:" + server.port() + "/ntfy");
        storage = new StorageClient("http://127.0.0.1:" + server.port(), "test-key", "buffy-bubble");

        engine = new ChatEngine(supabase, ntfy, storage, direct, directUi);
        engine.setListener(new ChatEngine.Listener() {
            @Override
            public void onChanged(List<Message> messages, Set<String> failedKeys,
                                  Set<String> pendingKeys, Map<String, Integer> progress,
                                  boolean scrollToBottom) {
                lastMessages = new ArrayList<>(messages);
                lastFailed = new LinkedHashSet<>(failedKeys);
                lastPending = new LinkedHashSet<>(pendingKeys);
                lastProgress = new HashMap<>(progress);
                if (!pendingKeys.isEmpty()) sawPending = true;
                for (Integer pct : progress.values()) {
                    if (pct != null && pct > 0) sawUploadProgress = true;
                }
                lastScrollFlag = scrollToBottom;
                if (scrollToBottom) anyScrollFlag = true;
                changeCount++;
            }

            @Override
            public void onWakeResult(boolean pingOk) {
                wakeResults.add(pingOk);
            }
        });
    }

    @After
    public void tearDown() {
        if (server != null) server.close();
    }

    // ---- Text messages ----

    @Test
    public void sendShowsSendingThenDeliveredAfterRowReadBack() {
        engine.send("Hello Buffy");

        assertEquals(1, lastMessages.size());
        assertEquals("mike", lastMessages.get(0).from);
        assertEquals("Hello Buffy", lastMessages.get(0).text);
        assertTrue("message must show Sending first", sawPending);
        assertTrue("message must end as Delivered, not failed", lastFailed.isEmpty());
        assertTrue("message must not stay pending after confirmation", lastPending.isEmpty());
        assertTrue("send must ask for scroll to bottom", anyScrollFlag);

        assertEquals(1, row.size());
        assertEquals("Hello Buffy", row.get(0).text);
        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: Hello Buffy", ntfyBodies.get(0));
        assertEquals("one read before save plus one read-back", 2, getCount);
        assertTrue(lastPrefer.contains("resolution=merge-duplicates"));
        assertTrue(lastWriteQuery.contains("on_conflict=id"));
        assertEquals(0, uploadCount);
    }

    @Test
    public void wakeTextSendsRowAndWakePingWithTitleAndHighPriority() {
        engine.send("check bubble");

        assertEquals(1, row.size());
        assertEquals("check bubble", row.get(0).text);
        assertTrue("wake message must show Sending first", sawPending);
        assertTrue("wake message must end as Delivered", lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: check bubble", ntfyBodies.get(0));
        assertEquals("wake ping needs a title for Tasker", Wake.PING_TITLE, ntfyTitles.get(0));
        assertEquals("wake ping needs high priority", Wake.PING_PRIORITY, ntfyPriorities.get(0));
        assertEquals(1, wakeResults.size());
        assertTrue("ntfy accepted the wake ping", wakeResults.get(0));
    }

    @Test
    public void wakePingFailureDoesNotChangeDeliveredState() {
        failNtfy = true;
        engine.send("check bubble");

        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(1, row.size());
        assertEquals(1, wakeResults.size());
        assertFalse("wake result must report the failed ntfy ping", wakeResults.get(0));
    }

    @Test
    public void failedWakeSendsNoPingAndRetryFiresTheWakePing() {
        failWrites = true;
        engine.send("check bubble");

        assertEquals(1, lastFailed.size());
        assertEquals(0, ntfyBodies.size());
        assertTrue("no wake ping until the row is confirmed", wakeResults.isEmpty());

        failWrites = false;
        engine.retry(lastMessages.get(0));

        assertTrue(lastFailed.isEmpty());
        assertEquals(1, row.size());
        assertEquals(1, ntfyBodies.size());
        assertEquals(Wake.PING_TITLE, ntfyTitles.get(0));
        assertEquals(1, wakeResults.size());
        assertTrue(wakeResults.get(0));
    }

    @Test
    public void normalMessageHasNoWakeTitleOrWakeResult() {
        engine.send("check the mail");

        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: check the mail", ntfyBodies.get(0));
        assertTrue("normal chat must not carry the wake title", ntfyTitles.get(0) == null);
        assertTrue("normal chat must not report a wake result", wakeResults.isEmpty());
    }

    @Test
    public void saveAcceptedButMissingFromRowReadBackShowsFailed() {
        dropWrites = true;
        engine.send("Never stored");

        assertEquals(1, lastMessages.size());
        assertEquals(1, lastFailed.size());
        assertEquals(lastMessages.get(0).key(), lastFailed.iterator().next());
        assertTrue("must not stay pending after failed read-back", lastPending.isEmpty());
        assertEquals("row never changed, so ntfy must not fire", 0, ntfyBodies.size());
        assertEquals(2, getCount);
    }

    @Test
    public void readBackFailureShowsFailedNotDelivered() {
        failReadAfterWrite = true;
        engine.send("No confirmation");

        assertEquals(1, lastFailed.size());
        assertEquals(lastMessages.get(0).key(), lastFailed.iterator().next());
        assertTrue(lastPending.isEmpty());
        assertEquals("ntfy must wait for confirmed delivery", 0, ntfyBodies.size());
    }

    @Test
    public void failedSaveShowsFailedAndRetryDelivers() {
        failWrites = true;
        engine.send("Retry me");

        assertEquals(1, lastMessages.size());
        assertEquals(1, lastFailed.size());
        assertEquals(lastMessages.get(0).key(), lastFailed.iterator().next());
        assertTrue(lastPending.isEmpty());
        assertEquals(0, row.size());
        assertEquals("ntfy must wait for a saved message", 0, ntfyBodies.size());

        failWrites = false;
        sawPending = false;
        engine.retry(lastMessages.get(0));

        assertTrue("retry must show Sending first", sawPending);
        assertTrue("retry must end as Delivered", lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(1, row.size());
        assertEquals("Retry me", row.get(0).text);
        assertEquals(1, ntfyBodies.size());
        assertEquals("Bubble: Retry me", ntfyBodies.get(0));
        assertEquals(1, engine.messages().size());
    }

    @Test
    public void failedRetryStaysFailed() {
        failWrites = true;
        engine.send("Still broken");
        engine.retry(engine.messages().get(0));

        assertEquals(1, lastFailed.size());
        assertTrue(lastPending.isEmpty());
        assertEquals(0, row.size());
        assertEquals(0, ntfyBodies.size());
    }

    @Test
    public void ntfyFailureDoesNotChangeDeliveredState() {
        failNtfy = true;
        engine.send("Saved without ntfy");

        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(1, row.size());
        assertEquals(1, ntfyBodies.size());
    }

    @Test
    public void pendingIsVisibleUntilTheSaveAndReadBackFinish() {
        QueueExecutor queue = new QueueExecutor();
        ChatEngine gated = new ChatEngine(supabase, ntfy, storage, queue, directUi);
        List<Set<String>> pendingSeen = new ArrayList<>();
        List<Set<String>> failedSeen = new ArrayList<>();
        gated.setListener((messages, failedKeys, pendingKeys, progress, scrollToBottom) -> {
            pendingSeen.add(new LinkedHashSet<>(pendingKeys));
            failedSeen.add(new LinkedHashSet<>(failedKeys));
        });

        gated.send("Hold on");

        assertEquals(1, gated.messages().size());
        assertEquals("message must be pending while the save is in flight",
                1, gated.pendingKeys().size());
        assertTrue(gated.failedKeys().isEmpty());
        assertEquals(0, row.size());
        assertEquals(1, pendingSeen.size());
        assertEquals(1, pendingSeen.get(0).size());

        queue.runAll();

        assertTrue(gated.pendingKeys().isEmpty());
        assertTrue(gated.failedKeys().isEmpty());
        assertEquals(1, row.size());
        assertEquals(2, pendingSeen.size());
        assertTrue(pendingSeen.get(1).isEmpty());
        assertTrue(failedSeen.get(1).isEmpty());
    }

    // ---- File messages ----

    @Test
    public void attachmentUploadsThenSavesRowWithLinkAndFacts() throws Exception {
        File tmp = tempFile(".jpg", "jpegdata");
        assertTrue(engine.sendAttachment(tmp, "picture", "image/jpeg", "my photo.jpg", "Look at this"));

        assertEquals(1, lastMessages.size());
        Message m = lastMessages.get(0);
        assertTrue(m.hasAttachment());
        assertTrue(m.url.startsWith("http://127.0.0.1:" + server.port()
                + "/storage/v1/object/public/buffy-bubble/pictures/"));
        assertTrue(m.url.endsWith(".jpg"));
        assertEquals("my photo.jpg", m.name);
        assertEquals(8L, m.size);
        assertEquals("image/jpeg", m.type);
        assertEquals("picture", m.kind);
        assertEquals("Look at this", firstLine(m.text));
        assertTrue(m.text.contains("my photo.jpg"));
        assertTrue(m.text.contains("image/jpeg"));
        assertTrue(m.text.contains("8 B"));
        assertTrue("message text must say where the file is", m.text.contains(m.url));

        assertEquals("upload must go to Storage POST", 1, uploadCount);
        assertTrue(lastUploadPath.startsWith("/storage/v1/object/buffy-bubble/pictures/"));
        assertEquals("image/jpeg", lastUploadType);
        assertEquals("test-key", lastUploadKey);
        assertEquals("jpegdata", lastUploadBody);

        assertEquals(1, row.size());
        assertEquals("row must keep url, name, size, type and kind", m, row.get(0));
        assertEquals(m.url, row.get(0).url);
        assertEquals(8L, row.get(0).size);
        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertTrue(lastProgress.isEmpty());
        assertTrue("upload progress must be reported", sawUploadProgress);

        assertEquals(1, ntfyBodies.size());
        assertTrue(ntfyBodies.get(0).contains("Look at this"));
        assertTrue(ntfyBodies.get(0).contains(m.url));
        assertFalse("temp copy must be deleted after delivery", tmp.exists());
    }

    @Test
    public void attachmentUploadFailureShowsFailedAndRetryUploads() throws Exception {
        failUploads = true;
        File tmp = tempFile(".mp4", "videodata");
        assertTrue(engine.sendAttachment(tmp, "video", "video/mp4", "clip.mp4", ""));

        assertEquals(1, lastFailed.size());
        assertTrue(lastPending.isEmpty());
        assertEquals(0, row.size());
        assertEquals(0, ntfyBodies.size());
        assertEquals(1, uploadCount);
        assertTrue("file must be kept for retry", tmp.exists());
        assertEquals("Video sent", firstLine(lastMessages.get(0).text));

        failUploads = false;
        sawUploadProgress = false;
        engine.retry(lastMessages.get(0));

        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(2, uploadCount);
        assertEquals(1, row.size());
        assertEquals("clip.mp4", row.get(0).name);
        assertEquals("video", row.get(0).kind);
        assertEquals(1, ntfyBodies.size());
        assertTrue("progress must show on retry too", sawUploadProgress);
        assertFalse(tmp.exists());
    }

    @Test
    public void rowSaveFailureAfterUploadRetriesWithoutUploadingAgain() throws Exception {
        failWrites = true;
        File tmp = tempFile(".jpg", "jpegdata");
        assertTrue(engine.sendAttachment(tmp, "picture", "image/jpeg", "pic.jpg", ""));

        assertEquals(1, uploadCount);
        assertEquals(1, lastFailed.size());
        assertTrue(tmp.exists());
        assertEquals(0, row.size());

        failWrites = false;
        engine.retry(lastMessages.get(0));

        assertEquals("retry must not upload the same file twice", 1, uploadCount);
        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
        assertEquals(1, row.size());
        assertEquals("pic.jpg", row.get(0).name);
        assertFalse(tmp.exists());
    }

    @Test
    public void tooBigAttachmentIsRejectedBeforeAnyNetworkCall() throws Exception {
        File big = File.createTempFile("buffy-big", ".bin");
        try (RandomAccessFile raf = new RandomAccessFile(big, "rw")) {
            raf.setLength(ChatStore.MAX_FILE_BYTES + 1L);
        }
        assertFalse(engine.sendAttachment(big, "file", "application/octet-stream", "big.bin", ""));

        assertEquals(0, engine.messages().size());
        assertEquals(0, uploadCount);
        assertEquals(0, getCount);
        assertEquals(0, changeCount);
        assertTrue(big.exists());
        big.delete();
    }

    @Test
    public void screenStillMessageSaysScreenPictureSentAndWhereItIs() throws Exception {
        File tmp = tempFile(".jpg", "jpegdata");
        assertTrue(engine.sendAttachment(tmp, "screen", "image/jpeg", "screen-123.jpg", "ignored caption"));

        Message m = lastMessages.get(0);
        assertEquals("Screen picture sent", firstLine(m.text));
        assertTrue(m.text.contains("screen-123.jpg"));
        assertTrue(m.text.contains("image/jpeg"));
        assertTrue(m.text.contains(m.url));
        assertEquals("screen", m.kind);
        assertTrue(lastUploadPath.contains("/buffy-bubble/screen/screen-"));
        assertEquals(1, row.size());
        assertEquals("screen", row.get(0).kind);
        assertTrue(lastFailed.isEmpty());
    }

    @Test
    public void laterScreenStillsSkipTheNtfyPingSoBuffyIsNotFlooded() throws Exception {
        File first = tempFile(".jpg", "one");
        File second = tempFile(".jpg", "two");
        assertTrue(engine.sendAttachment(first, "screen", "image/jpeg", "screen-1.jpg", "", true));
        assertTrue(engine.sendAttachment(second, "screen", "image/jpeg", "screen-2.jpg", "", false));

        assertEquals(2, row.size());
        assertEquals("both stills must reach the row", 2, engine.messages().size());
        assertEquals("only the first still pings ntfy", 1, ntfyBodies.size());
        assertTrue(lastFailed.isEmpty());
        assertTrue(lastPending.isEmpty());
    }

    @Test
    public void missingOrEmptyFileIsRejected() throws Exception {
        File missing = new File(System.getProperty("java.io.tmpdir"), "buffy-no-such-file-" + System.nanoTime());
        assertFalse(engine.sendAttachment(missing, "file", "text/plain", "x.txt", ""));
        File empty = tempFile(".txt", "");
        assertFalse(engine.sendAttachment(empty, "file", "text/plain", "empty.txt", ""));
        assertEquals(0, engine.messages().size());
        assertEquals(0, uploadCount);
        empty.delete();
    }

    // ---- Poll and cache ----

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
    public void pollReadsAttachmentMessagesFromBuffyOrRow() {
        String url = "https://example.test/storage/v1/object/public/buffy-bubble/pictures/p.jpg";
        row = new ArrayList<>(Collections.singletonList(
                new Message("mike", "old picture\np.jpg (image/jpeg, 10 B)\n" + url,
                        "2026-12-18T10:00:00.000Z", url, "p.jpg", 10L, "image/jpeg", "picture")));

        engine.poll();

        assertEquals(1, engine.messages().size());
        Message m = engine.messages().get(0);
        assertTrue(m.hasAttachment());
        assertEquals(url, m.url);
        assertEquals("p.jpg", m.name);
        assertEquals(10L, m.size);
        assertEquals("image/jpeg", m.type);
        assertEquals("picture", m.kind);
    }

    @Test
    public void cachedMessagesLoadWithoutNetwork() {
        ChatEngine offline = new ChatEngine(supabase, ntfy, storage, direct, directUi);
        Message cached = new Message("buffy", "from cache", "2026-12-18T09:00:00.000Z");
        offline.loadCached(Collections.singletonList(cached), Collections.singleton(cached.key()),
                Collections.<String>emptySet());

        assertEquals(1, offline.messages().size());
        assertEquals("from cache", offline.messages().get(0).text);
        assertTrue(offline.failedKeys().contains(cached.key()));
        assertTrue(offline.pendingKeys().isEmpty());
        assertEquals(0, row.size());
    }

    @Test
    public void cachedPendingMessageLoadsAsFailedSoRetryIsPossible() {
        ChatEngine offline = new ChatEngine(supabase, ntfy, storage, direct, directUi);
        Message pending = new Message("mike", "was sending", "2026-12-18T09:00:00.000Z");
        offline.loadCached(Collections.singletonList(pending), Collections.<String>emptySet(),
                Collections.singleton(pending.key()));

        assertTrue("unconfirmed message must not look delivered",
                offline.failedKeys().contains(pending.key()));
        assertTrue(offline.pendingKeys().isEmpty());
    }

    @Test
    public void emptySendIsIgnored() {
        engine.send("   ");

        assertEquals(0, engine.messages().size());
        assertEquals(0, row.size());
        assertEquals(0, changeCount);
    }

    @Test
    public void fileTypeHelpers() {
        assertEquals("jpg", ChatEngine.extensionOf("Holiday Photo.JPG"));
        assertEquals("", ChatEngine.extensionOf("noext"));
        assertEquals("image/jpeg", ChatEngine.guessMime("a.jpg"));
        assertEquals("video/mp4", ChatEngine.guessMime("clip.mp4"));
        assertEquals("application/pdf", ChatEngine.guessMime("doc.pdf"));
        assertEquals("application/octet-stream", ChatEngine.guessMime("data.xyz"));
    }

    private static String firstLine(String text) {
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl);
    }

    private static File tempFile(String suffix, String content) throws IOException {
        File f = File.createTempFile("buffy-test", suffix);
        try (FileOutputStream os = new FileOutputStream(f)) {
            if (!content.isEmpty()) os.write(content.getBytes(StandardCharsets.UTF_8));
        }
        f.deleteOnExit();
        return f;
    }

    /** Executor that holds runnables until the test runs them. */
    static final class QueueExecutor implements Executor {
        private final ArrayDeque<Runnable> queue = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            queue.add(command);
        }

        void runAll() {
            while (!queue.isEmpty()) {
                queue.poll().run();
            }
        }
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
