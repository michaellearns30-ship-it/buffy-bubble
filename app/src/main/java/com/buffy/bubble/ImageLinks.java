package com.buffy.bubble;

import java.util.Locale;

/**
 * Finds picture links in message text. A picture link is an http(s) URL whose path ends in
 * .jpg, .jpeg, .png, .webp or .gif. Other links are ignored. Pure Java, unit tested on the JVM.
 */
public final class ImageLinks {
    private static final String[] EXTS = {".jpg", ".jpeg", ".png", ".webp", ".gif"};

    private ImageLinks() {
    }

    /** True when the link is an http(s) URL whose path ends in a picture extension. */
    public static boolean isImageUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        String lower = u.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        // Drop query and fragment, then check the extension.
        int cut = u.length();
        int q = u.indexOf('?');
        if (q >= 0 && q < cut) cut = q;
        int h = u.indexOf('#');
        if (h >= 0 && h < cut) cut = h;
        String path = lower.substring(0, cut);
        for (String ext : EXTS) {
            if (path.endsWith(ext)) return true;
        }
        return false;
    }

    /**
     * First picture link found in the text, or null. Links that are not pictures are
     * ignored. Surrounding punctuation (brackets, quotes, a trailing period) is trimmed.
     */
    public static String findImageUrl(String text) {
        if (text == null || text.isEmpty()) return null;
        for (String token : text.split("\\s+")) {
            String candidate = clean(token);
            if (isImageUrl(candidate)) return candidate;
        }
        return null;
    }

    /**
     * Picture link for a message: its own file link when that is a picture, otherwise the
     * first picture link in its text. Null when the message has no picture.
     */
    public static String imageUrlFor(Message m) {
        if (m == null) return null;
        if (m.url != null && !m.url.isEmpty() && isImageUrl(m.url)) return m.url;
        return findImageUrl(m.text);
    }

    private static String clean(String token) {
        int start = 0;
        int end = token.length();
        while (start < end && isTrimChar(token.charAt(start))) start++;
        while (end > start && isTrimChar(token.charAt(end - 1))) end--;
        return token.substring(start, end);
    }

    private static boolean isTrimChar(char c) {
        return c == '(' || c == ')' || c == '[' || c == ']' || c == '{' || c == '}'
                || c == '<' || c == '>' || c == '"' || c == '\'' || c == ',' || c == '.'
                || c == ';' || c == ':' || c == '!' || c == '?';
    }
}
