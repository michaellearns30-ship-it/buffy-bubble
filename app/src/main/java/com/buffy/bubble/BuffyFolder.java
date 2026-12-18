package com.buffy.bubble;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * One "Buffy" folder on the phone for pictures and small videos shared with Buffy, with a
 * 30 day clean-up. Pure Java (java.io.File), unit tested on the JVM.
 */
public final class BuffyFolder {
    public static final String FOLDER_NAME = "Buffy";
    /** Files older than 30 days are deleted. Newer files are kept. */
    public static final long MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L;

    private BuffyFolder() {
    }

    /**
     * Files in dir that are older than 30 days, oldest first. Files 30 days old or newer
     * are never in the list. Subfolders are ignored.
     */
    public static List<File> expiredFiles(File dir, long nowMs) {
        List<File> out = new ArrayList<>();
        if (dir == null) return out;
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (f == null || !f.isFile()) continue;
            if (nowMs - f.lastModified() > MAX_AGE_MS) out.add(f);
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int c = Long.compare(a.lastModified(), b.lastModified());
                if (c != 0) return c;
                return a.getName().compareTo(b.getName());
            }
        });
        return out;
    }

    /**
     * Deletes files older than 30 days, oldest first, until every file left is 30 days old
     * or newer. Returns the deleted file names in the order they were deleted.
     */
    public static List<String> cleanup(File dir, long nowMs) {
        List<String> deleted = new ArrayList<>();
        for (File f : expiredFiles(dir, nowMs)) {
            if (f.delete()) deleted.add(f.getName());
        }
        return deleted;
    }

    /**
     * Copies source into dir under a unique name, stamps it with nowMs, then runs the
     * 30 day clean-up. Returns the new file, or null when the copy failed.
     */
    public static File saveCopy(File dir, File source, String name, long nowMs) {
        if (dir == null || source == null || !source.isFile() || source.length() <= 0) return null;
        File dest = null;
        try {
            if (!dir.exists() && !dir.mkdirs()) return null;
            dest = uniqueFile(dir, name);
            try (InputStream in = new FileInputStream(source);
                 OutputStream os = new FileOutputStream(dest)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) os.write(buf, 0, n);
            }
            dest.setLastModified(nowMs);
            cleanup(dir, nowMs);
            return dest;
        } catch (Exception e) {
            if (dest != null) dest.delete();
            return null;
        }
    }

    /** A file in dir whose name is free: name, name-2, name-3 ... */
    public static File uniqueFile(File dir, String name) {
        String safe = safeName(name);
        File f = new File(dir, safe);
        if (!f.exists()) return f;
        int dot = safe.lastIndexOf('.');
        String base = dot > 0 ? safe.substring(0, dot) : safe;
        String ext = dot > 0 ? safe.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            f = new File(dir, base + "-" + i + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + "-" + System.nanoTime() + ext);
    }

    /** Keeps only letters, digits, dot, dash and underscore. No folders in the name. */
    public static String safeName(String name) {
        if (name == null || name.trim().isEmpty()) return "file";
        String n = name.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        String out = sb.toString();
        while (out.startsWith(".") || out.startsWith("_")) out = out.substring(1);
        if (out.isEmpty()) return "file";
        return out.length() > 80 ? out.substring(out.length() - 80) : out;
    }

    /** Name for a copy of a picture Buffy sent: buffy-<time>-<hash>.<ext>. */
    public static String buffyName(String url, long nowMs) {
        String path = url == null ? "" : url;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        String lower = path.toLowerCase(Locale.US);
        String ext = ".jpg";
        for (String e : new String[]{".jpg", ".jpeg", ".png", ".webp", ".gif"}) {
            if (lower.endsWith(e)) {
                ext = e;
                break;
            }
        }
        String hash = Integer.toHexString(url == null ? 0 : url.hashCode());
        return "buffy-" + nowMs + "-" + hash + ext;
    }

    /** Name for a copy of a file Mike sent: mike-<time>-<name>. */
    public static String mikeName(String original, long nowMs) {
        return "mike-" + nowMs + "-" + safeName(original);
    }
}
