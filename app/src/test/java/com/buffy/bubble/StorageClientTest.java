package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Checks the Storage upload request and public link with a local fake server. */
public class StorageClientTest {

    @Test
    public void publicUrlEncodesBucketAndPath() {
        StorageClient s = new StorageClient("https://example.test/", "key", "buffy-bubble");
        assertEquals("https://example.test/storage/v1/object/public/buffy-bubble/pictures/my%20photo.jpg",
                s.publicUrl("pictures/my photo.jpg"));
        assertEquals("buffy-bubble", s.bucket());
    }

    @Test
    public void uploadPostsBytesWithKeyAndReportsProgress() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        try (ChatEngineTest.FakeServer server = new ChatEngineTest.FakeServer((m, p, q, h, b) -> {
            method.set(m);
            path.set(p);
            apiKey.set(h.get("apikey"));
            contentType.set(h.get("content-type"));
            body.set(b);
            return new ChatEngineTest.FakeServer.Resp(200, "{\"Key\":\"ok\"}");
        })) {
            File f = File.createTempFile("buffy-storage", ".txt");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write("hello storage".getBytes(StandardCharsets.UTF_8));
            }
            List<Integer> seen = new ArrayList<>();
            StorageClient client = new StorageClient("http://127.0.0.1:" + server.port(), "pub-key", "buffy-bubble");
            client.upload("files/hello.txt", "text/plain", f, seen::add);

            assertEquals("POST", method.get());
            assertEquals("/storage/v1/object/buffy-bubble/files/hello.txt", path.get());
            assertEquals("pub-key", apiKey.get());
            assertEquals("text/plain", contentType.get());
            assertEquals("hello storage", body.get());
            assertEquals(Integer.valueOf(0), seen.get(0));
            assertEquals(Integer.valueOf(100), seen.get(seen.size() - 1));
            assertTrue(f.delete());
        }
    }

    @Test
    public void uploadThrowsHonestErrorWhenBucketIsMissing() throws Exception {
        try (ChatEngineTest.FakeServer server = new ChatEngineTest.FakeServer((m, p, q, h, b) ->
                new ChatEngineTest.FakeServer.Resp(400,
                        "{\"statusCode\":\"404\",\"error\":\"Bucket not found\"}"))) {
            File f = File.createTempFile("buffy-storage", ".txt");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write("data".getBytes(StandardCharsets.UTF_8));
            }
            StorageClient client = new StorageClient("http://127.0.0.1:" + server.port(), "pub-key", "buffy-bubble");
            try {
                client.upload("files/a.txt", "text/plain", f, pct -> {
                });
                fail("upload must throw on HTTP 400");
            } catch (IOException e) {
                assertTrue(e.getMessage().contains("HTTP 400"));
                assertTrue(e.getMessage().contains("Bucket not found"));
            } finally {
                f.delete();
            }
        }
    }

    @Test
    public void uploadThrowsWhenServerUnreachable() throws Exception {
        File f = File.createTempFile("buffy-storage", ".txt");
        try (FileOutputStream os = new FileOutputStream(f)) {
            os.write("data".getBytes(StandardCharsets.UTF_8));
        }
        StorageClient client = new StorageClient("http://127.0.0.1:1", "pub-key", "buffy-bubble");
        try {
            client.upload("files/a.txt", "text/plain", f, pct -> {
            });
            fail("upload must throw when the server is unreachable");
        } catch (IOException expected) {
            assertFalse(expected.getMessage() == null || expected.getMessage().isEmpty());
        } finally {
            f.delete();
        }
    }
}
