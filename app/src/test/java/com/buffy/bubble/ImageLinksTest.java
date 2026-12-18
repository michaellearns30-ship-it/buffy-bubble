package com.buffy.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Picture link detection: .jpg, .jpeg, .png, .webp, .gif; other links are ignored. */
public class ImageLinksTest {
    private static final String BASE = "https://tlkvwteyhlplrnszjhqv.supabase.co/storage/v1/object/public/buffy-bubble/";

    @Test
    public void detectsJpgLink() {
        String url = BASE + "pictures/photo.jpg";
        assertTrue(ImageLinks.isImageUrl(url));
        assertEquals(url, ImageLinks.findImageUrl(url));
    }

    @Test
    public void detectsJpegLink() {
        String url = BASE + "pictures/photo.jpeg";
        assertTrue(ImageLinks.isImageUrl(url));
        assertEquals(url, ImageLinks.findImageUrl(url));
    }

    @Test
    public void detectsPngLink() {
        String url = BASE + "screen/shot.png";
        assertTrue(ImageLinks.isImageUrl(url));
        assertEquals(url, ImageLinks.findImageUrl(url));
    }

    @Test
    public void detectsWebpLink() {
        String url = BASE + "pictures/pic.webp";
        assertTrue(ImageLinks.isImageUrl(url));
        assertEquals(url, ImageLinks.findImageUrl(url));
    }

    @Test
    public void detectsGifLink() {
        String url = BASE + "pictures/fun.gif";
        assertTrue(ImageLinks.isImageUrl(url));
        assertEquals(url, ImageLinks.findImageUrl(url));
    }

    @Test
    public void extensionIsCaseInsensitive() {
        assertTrue(ImageLinks.isImageUrl(BASE + "pictures/PHOTO.JPG"));
        assertTrue(ImageLinks.isImageUrl(BASE + "pictures/Pic.PnG"));
        assertEquals(BASE + "pictures/PHOTO.JPG", ImageLinks.findImageUrl(BASE + "pictures/PHOTO.JPG"));
    }

    @Test
    public void queryStringAndFragmentDoNotHideTheExtension() {
        assertTrue(ImageLinks.isImageUrl(BASE + "pictures/photo.jpg?width=400"));
        assertTrue(ImageLinks.isImageUrl(BASE + "pictures/photo.png#top"));
        assertEquals(BASE + "pictures/photo.jpg?width=400",
                ImageLinks.findImageUrl("Look " + BASE + "pictures/photo.jpg?width=400"));
    }

    @Test
    public void findsPictureLinkInsideMessageText() {
        String url = BASE + "pictures/photo.jpg";
        String text = "Here is the picture\n" + url + "\nIt shows the board.";
        assertEquals(url, ImageLinks.findImageUrl(text));
    }

    @Test
    public void trimsSurroundingPunctuation() {
        String url = BASE + "pictures/photo.png";
        assertEquals(url, ImageLinks.findImageUrl("See (" + url + ")."));
        assertEquals(url, ImageLinks.findImageUrl("\"" + url + "\","));
        assertEquals(url, ImageLinks.findImageUrl(url + "!"));
    }

    @Test
    public void nonImageLinksAreIgnored() {
        assertFalse(ImageLinks.isImageUrl(BASE + "files/report.pdf"));
        assertFalse(ImageLinks.isImageUrl(BASE + "videos/clip.mp4"));
        assertFalse(ImageLinks.isImageUrl(BASE + "files/notes.txt"));
        assertFalse(ImageLinks.isImageUrl("https://example.com/page"));
        assertFalse(ImageLinks.isImageUrl("https://example.com/page.html"));
        assertFalse(ImageLinks.isImageUrl("https://example.com/image.jpg.html"));
        assertNull(ImageLinks.findImageUrl("Read this: " + BASE + "files/report.pdf"));
        assertNull(ImageLinks.findImageUrl("Watch " + BASE + "videos/clip.mp4"));
    }

    @Test
    public void nonHttpLinksAreIgnored() {
        assertFalse(ImageLinks.isImageUrl("ftp://example.com/a.jpg"));
        assertFalse(ImageLinks.isImageUrl("file:///sdcard/a.jpg"));
        assertFalse(ImageLinks.isImageUrl("just some text"));
        assertFalse(ImageLinks.isImageUrl(""));
        assertFalse(ImageLinks.isImageUrl(null));
    }

    @Test
    public void nullAndEmptyTextGiveNoPicture() {
        assertNull(ImageLinks.findImageUrl(null));
        assertNull(ImageLinks.findImageUrl(""));
        assertNull(ImageLinks.findImageUrl("Hello Buffy, no links here."));
    }

    @Test
    public void firstPictureLinkWinsWhenThereAreSeveral() {
        String first = BASE + "pictures/one.png";
        String second = BASE + "pictures/two.jpg";
        assertEquals(first, ImageLinks.findImageUrl("First " + first + " then " + second));
    }

    @Test
    public void imageUrlForUsesTheAttachmentLinkOrTheText() {
        String url = BASE + "pictures/photo.jpg";
        Message mikeFile = new Message("mike", "Picture sent\nphoto.jpg\n" + url,
                "2026-12-18T10:00:01.000Z", url, "photo.jpg", 10L, "image/jpeg", "picture");
        assertEquals(url, ImageLinks.imageUrlFor(mikeFile));

        Message buffyReply = new Message("buffy", "Here you go:\n" + url, "2026-12-18T10:00:02.000Z");
        assertEquals(url, ImageLinks.imageUrlFor(buffyReply));

        Message buffyPdf = new Message("buffy", "The file is " + BASE + "files/report.pdf",
                "2026-12-18T10:00:03.000Z");
        assertNull(ImageLinks.imageUrlFor(buffyPdf));

        Message plain = new Message("buffy", "Just text", "2026-12-18T10:00:04.000Z");
        assertNull(ImageLinks.imageUrlFor(plain));
        assertNull(ImageLinks.imageUrlFor(null));
    }

    @Test
    public void buffyReplyWithAPictureLinkLightsTheRedDot() {
        BubbleState s = new BubbleState();
        s.setSeenBuffyAt("2026-12-18T10:00:01.000Z");
        String pic = BASE + "pictures/photo.jpg";
        java.util.List<Message> msgs = java.util.Arrays.asList(
                new Message("mike", "show me the board", "2026-12-18T10:00:01.000Z"),
                new Message("buffy", "Here it is:\n" + pic, "2026-12-18T10:00:02.000Z"));
        assertTrue(s.dotVisible(msgs, java.util.Collections.emptySet(), java.util.Collections.emptySet()));
        assertEquals(1, s.badgeCount(msgs, java.util.Collections.emptySet(), java.util.Collections.emptySet()));
    }

    @Test
    public void attachmentWithNonImageLinkFallsBackToTextPicture() {
        String pdf = BASE + "files/report.pdf";
        String pic = BASE + "pictures/photo.webp";
        Message m = new Message("mike", "Look " + pic, "2026-12-18T10:00:01.000Z",
                pdf, "report.pdf", 10L, "application/pdf", "file");
        assertEquals(pic, ImageLinks.imageUrlFor(m));
    }
}
