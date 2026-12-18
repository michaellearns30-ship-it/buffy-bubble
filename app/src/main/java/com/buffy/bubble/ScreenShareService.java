package com.buffy.bubble;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Captures still screen pictures on a timer while the user shares the screen.
 * Buffy is not watching live: each still is uploaded and a message is posted to the vault.
 * The system consent prompt appears every time a new session starts.
 */
public class ScreenShareService extends Service {
    public static final String ACTION_START = "com.buffy.bubble.action.SCREEN_START";
    public static final String ACTION_STOP = "com.buffy.bubble.action.SCREEN_STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";

    private static final String CHANNEL_ID = "screen_share";
    private static final int NOTIF_ID = 2;
    private static final String PREFS = "bubble_prefs";
    private static final String KEY_INTERVAL = "screen_interval_s";
    private static final int DEFAULT_INTERVAL_S = 4;
    private static final int MAX_WIDTH = 960;

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Handler main;
    private ExecutorService io;
    private WindowManager wm;
    private LinearLayout preview;
    private TextView intervalLabel;
    private SharedPreferences prefs;
    private final Object imageLock = new Object();
    private Image latestImage;
    private long lastCaptureAt = 0L;
    private int intervalSeconds = DEFAULT_INTERVAL_S;
    private boolean started = false;
    private boolean firstStill = true;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            long now = System.currentTimeMillis();
            if (now - lastCaptureAt >= intervalSeconds * 1000L) {
                lastCaptureAt = now;
                grabLatest();
            }
            if (main != null) main.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        intervalSeconds = clampInterval(prefs.getInt(KEY_INTERVAL, DEFAULT_INTERVAL_S));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (started) return START_NOT_STICKY;
        int resultCode = intent == null ? 0 : intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = intent == null ? null : (Intent) intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (resultData == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(resultCode, resultData);
            if (projection == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            captureThread = new HandlerThread("buffy-screen");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    main.post(() -> stopSelf());
                }
            }, captureHandler);
            startCapture();
            showPreview();
            started = true;
            main.postDelayed(tick, 1000L);
        } catch (Exception e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startCapture() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int fullW = dm.widthPixels;
        int fullH = dm.heightPixels;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect b = wm.getCurrentWindowMetrics().getBounds();
            fullW = b.width();
            fullH = b.height();
        }
        int w = fullW;
        int h = fullH;
        if (w > MAX_WIDTH) {
            h = Math.max(2, Math.round(h * (MAX_WIDTH / (float) w)));
            w = MAX_WIDTH;
        }
        w = Math.max(2, w & ~1);
        h = Math.max(2, h & ~1);
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        imageReader.setOnImageAvailableListener(reader -> {
            try {
                Image img = reader.acquireLatestImage();
                if (img == null) return;
                synchronized (imageLock) {
                    if (latestImage != null) {
                        try {
                            latestImage.close();
                        } catch (Exception ignored) {
                        }
                    }
                    latestImage = img;
                }
            } catch (Exception ignored) {
            }
        }, captureHandler);
        virtualDisplay = projection.createVirtualDisplay("buffy-screen-share", w, h,
                getResources().getDisplayMetrics().densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, captureHandler);
    }

    private void grabLatest() {
        final Image img;
        synchronized (imageLock) {
            img = latestImage;
            latestImage = null;
        }
        if (img == null) return;
        final int w = img.getWidth();
        final int h = img.getHeight();
        final long stamp = System.currentTimeMillis();
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * w;
            Bitmap padded = Bitmap.createBitmap(
                    w + Math.max(0, rowPadding / pixelStride), h, Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(buffer);
            final Bitmap shot = rowPadding == 0 ? padded : Bitmap.createBitmap(padded, 0, 0, w, h);
            img.close();
            io.execute(() -> saveAndSend(shot, stamp));
        } catch (Exception e) {
            try {
                img.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void saveAndSend(Bitmap bitmap, long stamp) {
        File out = null;
        try {
            out = new File(OutboxProvider.dir(this), "screen-" + stamp + ".jpg");
            try (FileOutputStream os = new FileOutputStream(out)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 70, os);
            }
            bitmap.recycle();
            if (!BubbleService.isRunning()) {
                out.delete();
                return;
            }
            Intent send = new Intent(this, BubbleService.class)
                    .setAction(BubbleService.ACTION_SEND_SCREEN_STILL)
                    .putExtra(BubbleService.EXTRA_PATH, out.getAbsolutePath())
                    .putExtra(BubbleService.EXTRA_NAME, out.getName())
                    .putExtra(BubbleService.EXTRA_MIME, "image/jpeg")
                    .putExtra(BubbleService.EXTRA_KIND, "screen")
                    .putExtra(BubbleService.EXTRA_NOTIFY, firstStill);
            firstStill = false;
            try {
                startService(send);
            } catch (Exception e) {
                out.delete();
            }
        } catch (Exception e) {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            if (out != null) out.delete();
        }
    }

    private void showPreview() {
        if (!Settings.canDrawOverlays(this)) {
            preview = null;
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(rounded(0xFF151B22, dp(14), 0xFF2A3542));
        box.setPadding(dp(10), dp(5), dp(5), dp(5));

        TextView info = new TextView(this);
        info.setText("Sharing screen \u00b7 Buffy is not watching live");
        info.setTextColor(0xFFF1F5F9);
        info.setTextSize(11);
        box.addView(info);

        intervalLabel = new TextView(this);
        intervalLabel.setTextColor(0xFFBFDBFE);
        intervalLabel.setTextSize(11);
        intervalLabel.setPadding(dp(8), dp(4), dp(8), dp(4));
        intervalLabel.setClickable(true);
        updateIntervalLabel();
        intervalLabel.setOnClickListener(v -> {
            intervalSeconds = intervalSeconds >= 5 ? 3 : intervalSeconds + 1;
            prefs.edit().putInt(KEY_INTERVAL, intervalSeconds).apply();
            updateIntervalLabel();
        });
        box.addView(intervalLabel);

        TextView stop = new TextView(this);
        stop.setText("Stop");
        stop.setTextColor(0xFFFFFFFF);
        stop.setTextSize(11);
        stop.setTypeface(Typeface.DEFAULT_BOLD);
        stop.setPadding(dp(10), dp(4), dp(10), dp(4));
        stop.setBackground(rounded(0xFFDC2626, dp(12), 0));
        stop.setClickable(true);
        stop.setOnClickListener(v -> stopSelf());
        box.addView(stop);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(10);
        try {
            wm.addView(box, lp);
            preview = box;
        } catch (Exception e) {
            preview = null;
        }
    }

    private void updateIntervalLabel() {
        if (intervalLabel != null) {
            intervalLabel.setText("Every " + intervalSeconds + " s");
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Screen share", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Intent stop = new Intent(this, ScreenShareService.class).setAction(ACTION_STOP);
        PendingIntent pi = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_bubble)
                .setContentTitle("Sharing screen")
                .setContentText("Sending still pictures. Buffy is not watching live.")
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_bubble), "Stop", pi).build())
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        started = false;
        if (main != null) main.removeCallbacksAndMessages(null);
        if (preview != null) {
            try {
                wm.removeView(preview);
            } catch (Exception ignored) {
            }
            preview = null;
        }
        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (Exception ignored) {
            }
            imageReader = null;
        }
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        synchronized (imageLock) {
            if (latestImage != null) {
                try {
                    latestImage.close();
                } catch (Exception ignored) {
                }
                latestImage = null;
            }
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Exception ignored) {
            }
            projection = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
        }
        if (io != null) io.shutdownNow();
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static int clampInterval(int v) {
        if (v < 3) return 3;
        if (v > 5) return 5;
        return v;
    }

    private GradientDrawable rounded(int color, float radius, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
