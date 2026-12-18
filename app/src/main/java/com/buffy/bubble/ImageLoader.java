package com.buffy.bubble;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Downloads pictures from public links and keeps a small memory cache and a disk cache in
 * the app cache folder. Callbacks run on the main thread.
 */
public final class ImageLoader {
    public interface Callback {
        void onLoaded(Bitmap bitmap);

        void onFailed();
    }

    private static final int MAX_DOWNLOAD_BYTES = 25 * 1024 * 1024;
    private static ImageLoader instance;

    private final ExecutorServiceHolder holder = new ExecutorServiceHolder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context app;
    private final LruCache<String, Bitmap> memory;
    private final File dir;

    public static synchronized ImageLoader get(Context context) {
        if (instance == null) instance = new ImageLoader(context.getApplicationContext());
        return instance;
    }

    private ImageLoader(Context app) {
        this.app = app;
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L / 8L);
        memory = new LruCache<String, Bitmap>(Math.max(4096, maxKb)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        dir = new File(app.getCacheDir(), "imgcache");
        if (!dir.exists()) dir.mkdirs();
    }

    /**
     * Loads a picture. maxPx is the largest side in pixels of the decoded bitmap.
     * The callback runs on the main thread.
     */
    public void load(final String url, final int maxPx, final Callback cb) {
        if (url == null || url.isEmpty()) {
            if (cb != null) cb.onFailed();
            return;
        }
        final String key = url + "@" + maxPx;
        Bitmap cached = memory.get(key);
        if (cached != null && !cached.isRecycled()) {
            if (cb != null) cb.onLoaded(cached);
            return;
        }
        holder.io.execute(() -> {
            Bitmap bmp = null;
            try {
                File f = new File(dir, nameFor(url));
                if (!f.exists() || f.length() == 0) {
                    download(url, f);
                    // Lasting copy in the Buffy folder for pictures Buffy sent. The cache
                    // copy stays for fast display; the Buffy folder copy is the lasting one.
                    try {
                        BuffyStore.save(app, f, BuffyFolder.buffyName(url, System.currentTimeMillis()));
                    } catch (Exception ignored) {
                    }
                }
                bmp = decode(f, maxPx);
            } catch (Exception e) {
                bmp = null;
            }
            final Bitmap out = bmp;
            if (out != null) memory.put(key, out);
            main.post(() -> {
                if (cb == null) return;
                if (out != null) cb.onLoaded(out);
                else cb.onFailed();
            });
        });
    }

    private void download(String url, File out) throws Exception {
        HttpURLConnection conn = null;
        File tmp = new File(out.getParentFile(), out.getName() + ".part");
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "image/*,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + code);
            }
            long total = 0L;
            try (InputStream in = conn.getInputStream(); FileOutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_DOWNLOAD_BYTES) {
                        throw new IllegalStateException("picture is too big");
                    }
                    os.write(buf, 0, n);
                }
            }
            if (tmp.length() == 0) throw new IllegalStateException("empty picture");
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) throw new IllegalStateException("could not save picture");
        } finally {
            if (conn != null) conn.disconnect();
            if (tmp.exists()) tmp.delete();
        }
    }

    private Bitmap decode(File f, int maxPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
        int big = Math.max(bounds.outWidth, bounds.outHeight);
        if (big <= 0) return null;
        int sample = 1;
        int limit = Math.max(64, maxPx);
        while (big / sample > limit) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
    }

    private static String nameFor(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode()) + ".img";
        }
    }

    /** Holds the small download pool. */
    private static final class ExecutorServiceHolder {
        final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newFixedThreadPool(2);
    }
}
