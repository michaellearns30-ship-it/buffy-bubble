package com.buffy.bubble;

import android.content.Context;
import android.os.Environment;

import java.io.File;

/**
 * Finds the Buffy folder on the phone and runs the 30 day clean-up.
 *
 * The folder is /storage/emulated/0/Pictures/Buffy. On Android 11+ (API 30+) an app can
 * create, read and delete its own files in the public Pictures folder with the File API
 * and no storage permission. Android 14 and 15 use the same rule. If the public folder
 * cannot be created (for example an older Android without the storage permission), the
 * app falls back to its own external Pictures folder, which is still visible in Files.
 */
public final class BuffyStore {
    private BuffyStore() {
    }

    public static File dir(Context c) {
        try {
            File pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            File d = new File(pictures, BuffyFolder.FOLDER_NAME);
            if (d.exists() || d.mkdirs()) {
                if (d.isDirectory() && d.canWrite()) return d;
            }
        } catch (Exception ignored) {
        }
        File ext = c.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        File fallback = new File(ext != null ? ext : c.getFilesDir(), BuffyFolder.FOLDER_NAME);
        if (!fallback.exists()) fallback.mkdirs();
        return fallback;
    }

    /** Full path shown in the app, for example /storage/emulated/0/Pictures/Buffy. */
    public static String path(Context c) {
        return dir(c).getAbsolutePath();
    }

    /** Runs the 30 day clean-up. Safe to call from a background thread. */
    public static void cleanup(Context c) {
        try {
            BuffyFolder.cleanup(dir(c), System.currentTimeMillis());
        } catch (Exception ignored) {
        }
    }

    /** Saves a lasting copy in the Buffy folder and runs the clean-up. */
    public static File save(Context c, File source, String name) {
        try {
            return BuffyFolder.saveCopy(dir(c), source, name, System.currentTimeMillis());
        } catch (Exception e) {
            return null;
        }
    }
}
