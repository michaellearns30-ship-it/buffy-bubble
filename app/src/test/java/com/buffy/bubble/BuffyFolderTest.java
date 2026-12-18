package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.List;

/** Buffy folder: 30 day clean-up deletes old files oldest first and keeps newer ones. */
public class BuffyFolderTest {
    private static final long DAY = 24L * 60L * 60L * 1000L;
    private static final long NOW = 1_800_000_000_000L;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File file(String name, long ageMs) throws Exception {
        File f = new File(tmp.getRoot(), name);
        try (FileOutputStream os = new FileOutputStream(f)) {
            os.write(("data-" + name).getBytes("UTF-8"));
        }
        f.setLastModified(NOW - ageMs);
        return f;
    }

    @Test
    public void maxAgeIs30Days() {
        assertEquals(30L * DAY, BuffyFolder.MAX_AGE_MS);
        assertEquals("Buffy", BuffyFolder.FOLDER_NAME);
    }

    @Test
    public void deletesFilesOlderThan30DaysOldestFirst() throws Exception {
        file("oldest.jpg", 40 * DAY);
        file("middle.jpg", 35 * DAY);
        file("newest-old.jpg", 31 * DAY);
        file("keep-29d.jpg", 29 * DAY);
        file("keep-1d.jpg", 1 * DAY);

        List<String> deleted = BuffyFolder.cleanup(tmp.getRoot(), NOW);

        assertEquals(Arrays.asList("oldest.jpg", "middle.jpg", "newest-old.jpg"), deleted);
        assertFalse(new File(tmp.getRoot(), "oldest.jpg").exists());
        assertFalse(new File(tmp.getRoot(), "middle.jpg").exists());
        assertFalse(new File(tmp.getRoot(), "newest-old.jpg").exists());
        assertTrue(new File(tmp.getRoot(), "keep-29d.jpg").exists());
        assertTrue(new File(tmp.getRoot(), "keep-1d.jpg").exists());
    }

    @Test
    public void keepsNewestFilesUnder30Days() throws Exception {
        file("new-1.jpg", 2 * DAY);
        file("new-2.jpg", 10 * DAY);
        file("new-3.jpg", 29 * DAY + 23 * 60L * 60L * 1000L);

        List<String> deleted = BuffyFolder.cleanup(tmp.getRoot(), NOW);

        assertTrue(deleted.isEmpty());
        assertEquals(3, tmp.getRoot().listFiles().length);
    }

    @Test
    public void exactly30DaysOldIsKeptAndOneMillisecondOlderIsDeleted() throws Exception {
        file("exactly-30d.jpg", 30 * DAY);
        file("just-over.jpg", 30 * DAY + 1);

        List<String> deleted = BuffyFolder.cleanup(tmp.getRoot(), NOW);

        assertEquals(Arrays.asList("just-over.jpg"), deleted);
        assertTrue(new File(tmp.getRoot(), "exactly-30d.jpg").exists());
        assertFalse(new File(tmp.getRoot(), "just-over.jpg").exists());
    }

    @Test
    public void emptyAndMissingFolderAreSafe() throws Exception {
        assertTrue(BuffyFolder.cleanup(tmp.getRoot(), NOW).isEmpty());
        assertTrue(BuffyFolder.cleanup(new File(tmp.getRoot(), "missing"), NOW).isEmpty());
        assertTrue(BuffyFolder.expiredFiles(null, NOW).isEmpty());
    }

    @Test
    public void subfoldersAreIgnored() throws Exception {
        File sub = new File(tmp.getRoot(), "sub");
        assertTrue(sub.mkdirs());
        File inner = new File(sub, "old.jpg");
        try (FileOutputStream os = new FileOutputStream(inner)) {
            os.write(1);
        }
        inner.setLastModified(NOW - 60 * DAY);
        sub.setLastModified(NOW - 60 * DAY);

        List<String> deleted = BuffyFolder.cleanup(tmp.getRoot(), NOW);

        assertTrue(deleted.isEmpty());
        assertTrue(sub.exists());
        assertTrue(inner.exists());
    }

    @Test
    public void saveCopyCopiesContentStampsTimeAndCleansUp() throws Exception {
        File src = tmp.newFile("source.jpg");
        try (FileOutputStream os = new FileOutputStream(src)) {
            os.write("picture-bytes".getBytes("UTF-8"));
        }
        File dir = new File(tmp.getRoot(), "Buffy");
        assertTrue(dir.mkdirs());
        File old = new File(dir, "old.jpg");
        try (FileOutputStream os = new FileOutputStream(old)) {
            os.write(1);
        }
        old.setLastModified(NOW - 45 * DAY);

        File saved = BuffyFolder.saveCopy(dir, src, "mike-1-photo.jpg", NOW);

        assertNotNull(saved);
        assertEquals("mike-1-photo.jpg", saved.getName());
        assertEquals(NOW, saved.lastModified());
        assertEquals(src.length(), saved.length());
        assertFalse("old file must be removed by the clean-up after a save", old.exists());
    }

    @Test
    public void saveCopyUsesUniqueNames() throws Exception {
        File src = tmp.newFile("source.png");
        try (FileOutputStream os = new FileOutputStream(src)) {
            os.write("png".getBytes("UTF-8"));
        }
        File dir = new File(tmp.getRoot(), "Buffy");

        File first = BuffyFolder.saveCopy(dir, src, "photo.png", NOW);
        File second = BuffyFolder.saveCopy(dir, src, "photo.png", NOW);

        assertNotNull(first);
        assertNotNull(second);
        assertEquals("photo.png", first.getName());
        assertEquals("photo-2.png", second.getName());
        assertTrue(first.exists());
        assertTrue(second.exists());
    }

    @Test
    public void saveCopyRejectsMissingOrEmptySource() throws Exception {
        File dir = new File(tmp.getRoot(), "Buffy");
        assertNull(BuffyFolder.saveCopy(dir, new File(tmp.getRoot(), "nope.jpg"), "a.jpg", NOW));
        File empty = tmp.newFile("empty.jpg");
        assertNull(BuffyFolder.saveCopy(dir, empty, "a.jpg", NOW));
    }

    @Test
    public void namesForMikeAndBuffyFiles() {
        assertEquals("mike-123-photo.jpg", BuffyFolder.mikeName("photo.jpg", 123));
        assertEquals("mike-123-my_photo.png", BuffyFolder.mikeName("../my photo.png", 123));
        assertEquals("buffy-123-" + Integer.toHexString("https://x/a.png".hashCode()) + ".png",
                BuffyFolder.buffyName("https://x/a.png", 123));
        assertEquals("buffy-123-" + Integer.toHexString("https://x/a.webp?w=1".hashCode()) + ".webp",
                BuffyFolder.buffyName("https://x/a.webp?w=1", 123));
        assertEquals("buffy-123-" + Integer.toHexString("https://x/a".hashCode()) + ".jpg",
                BuffyFolder.buffyName("https://x/a", 123));
    }

    @Test
    public void safeNameStripsFoldersAndOddCharacters() {
        assertEquals("photo.jpg", BuffyFolder.safeName("photo.jpg"));
        assertEquals("a_b.jpg", BuffyFolder.safeName("a/b.jpg"));
        assertEquals("file", BuffyFolder.safeName(""));
        assertEquals("file", BuffyFolder.safeName(null));
        assertEquals("file", BuffyFolder.safeName("..."));
    }
}
