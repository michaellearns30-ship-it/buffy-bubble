package com.buffy.bubble;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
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
 * Uses the system screen capture permission for two jobs:
 *  - shutter-only screen pictures while the user shares the screen: one picture per tap
 *    on the Shutter button, no timer (Buffy is not watching live), and
 *  - one screenshot for the Screenshot button, taken after the bubble and panel are gone.
 * The system consent prompt appears every time a new session starts.
 */
public class ScreenShareService extends Service {
    public static final String ACTION_START = "com.buffy.bubble.action.SCREEN_START";
    public static final String ACTION_STOP = "com.buffy.bubble.action.SCREEN_STOP";
    public static final String ACTION_SHOT = "com.buffy.bubble.action.SCREEN_SHOT";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";

    private static final String CHANNEL_ID = "screen_share";
    private static final int NOTIF_ID = 2;
    private static final int MAX_WIDTH = 960;
    private static final int SHOT_MAX_WIDTH = 1440;
    private static final long SHOT_FIRST_DELAY_MS = 450L;
    private static final long SHOT_RETRY_MS = 120L;
    private static final int SHOT_MAX_TRIES = 15;

    /** True while screen sharing is on. A new screenshot is refused meanwhile. */
    private static volatile boolean sharing = false;

    public static boolean isSharing() {
        return sharing;
    }

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Handler main;
    private ExecutorService io;
    private WindowManager wm;
    private LinearLayout preview;
    private final Object imageLock = new Object();
    private final Shutter shutter = new Shutter();
    private Image latestImage;
    private boolean started = false;
    private boolean firstStill = true;
    private boolean shotMode = false;
    private boolean shotDone = false;
    private int shotTries = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_SHOT.equals(intent.getAction())) {
            startShot(intent);
            return START_NOT_STICKY;
        }
        if (started || shotMode) return START_NOT_STICKY;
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
            startCapture(MAX_WIDTH);
            showPreview();
            started = true;
            sharing = true;
            // No timer: a picture is taken only when the user taps Shutter.
            shutter.start();
        } catch (Exception e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** One screenshot for the Screenshot button. No preview bar. */
    private void startShot(Intent intent) {
        if (started || shotMode) return;
        shotMode = true;
        shotTries = 0;
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = (Intent) intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (resultData == null) {
            failShot();
            return;
        }
        Notification n = buildShotNotification();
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
                failShot();
                return;
            }
            captureThread = new HandlerThread("buffy-shot");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    main.post(() -> {
                        if (shotMode && !shotDone) {
                            shotDone = true;
                            notifyShotCancel();
                        }
                        stopSelf();
                    });
                }
            }, captureHandler);
            startCapture(SHOT_MAX_WIDTH);
            // Wait for the system Allow prompt to finish closing before the first frame is taken.
            main.postDelayed(this::grabShot, SHOT_FIRST_DELAY_MS);
        } catch (Exception e) {
            failShot();
        }
    }

    private void grabShot() {
        if (!shotMode || shotDone) return;
        if (grabLatest()) return;
        shotTries++;
        if (shotTries < SHOT_MAX_TRIES && main != null) {
            main.postDelayed(this::grabShot, SHOT_RETRY_MS);
        } else {
            failShot();
        }
    }

    private void failShot() {
        if (shotDone) {
            stopSelf();
            return;
        }
        shotDone = true;
        notifyShotCancel();
        stopSelf();
    }

    private void notifyShotCancel() {
        try {
            startService(new Intent(this, BubbleService.class)
                    .setAction(BubbleService.ACTION_SHOT_CANCEL));
        } catch (Exception ignored) {
        }
    }

    private void startCapture(int maxWidth) {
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
        if (w > maxWidth) {
            h = Math.max(2, Math.round(h * (maxWidth / (float) w)));
            w = maxWidth;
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
                if (!shotMode) tryShutter();
            } catch (Exception ignored) {
            }
        }, captureHandler);
        virtualDisplay = projection.createVirtualDisplay("buffy-screen-share", w, h,
                getResources().getDisplayMetrics().densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, captureHandler);
    }

    /** One tap on the Shutter button: take exactly one picture from the shared screen. */
    private void onShutterTap() {
        if (shutter.tap()) tryShutter();
    }

    /** Takes one picture when a tap is waiting and a frame is ready. Never runs on a timer. */
    private void tryShutter() {
        if (shotMode || !shutter.hasPending()) return;
        if (grabLatest()) shutter.take();
    }

    /** Takes the newest frame and handles it (one screenshot or one shutter picture). */
    private boolean grabLatest() {
        final Image img;
        synchronized (imageLock) {
            img = latestImage;
            latestImage = null;
        }
        if (img == null) return false;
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
            io.execute(() -> {
                if (shotMode) {
                    saveShot(shot);
                } else {
                    saveAndSend(shot, stamp);
                }
            });
            return true;
        } catch (Exception e) {
            try {
                img.close();
            } catch (Exception ignored) {
            }
            return false;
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
            // Lasting copy in the Buffy folder; the cache copy stays for upload and retry.
            BuffyStore.save(this, out, BuffyFolder.mikeName(out.getName(), stamp));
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

    /** Saves one screenshot in the app cache only and tells BubbleService it is ready. */
    private void saveShot(Bitmap bitmap) {
        File out = null;
        boolean ok = false;
        try {
            out = new File(OutboxProvider.dir(this), "screenshot-" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream os = new FileOutputStream(out)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, os);
            }
            ok = out.length() > 0;
        } catch (Exception e) {
            ok = false;
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
        if (ok) {
            try {
                startService(new Intent(this, BubbleService.class)
                        .setAction(BubbleService.ACTION_SHOT_READY)
                        .putExtra(BubbleService.EXTRA_PATH, out.getAbsolutePath()));
                shotDone = true;
                main.post(this::stopSelf);
            } catch (Exception e) {
                out.delete();
                failShot();
            }
        } else {
            if (out != null) out.delete();
            failShot();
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

        TextView shutterBtn = new TextView(this);
        shutterBtn.setText("Shutter");
        shutterBtn.setTextColor(0xFFFFFFFF);
        shutterBtn.setTextSize(11);
        shutterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        shutterBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
        shutterBtn.setBackground(rounded(0xFF2563EB, dp(12), 0));
        shutterBtn.setClickable(true);
        shutterBtn.setContentDescription("Shutter: take one picture");
        shutterBtn.setOnClickListener(v -> onShutterTap());
        LinearLayout.LayoutParams shutterLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        shutterLp.leftMargin = dp(8);
        box.addView(shutterBtn, shutterLp);

        TextView stop = new TextView(this);
        stop.setText("Stop");
        stop.setTextColor(0xFFFFFFFF);
        stop.setTextSize(11);
        stop.setTypeface(Typeface.DEFAULT_BOLD);
        stop.setPadding(dp(10), dp(4), dp(10), dp(4));
        stop.setBackground(rounded(0xFFDC2626, dp(12), 0));
        stop.setClickable(true);
        stop.setOnClickListener(v -> stopSelf());
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stopLp.leftMargin = dp(6);
        box.addView(stop, stopLp);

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
                .setContentText("Tap Shutter for one picture. Buffy is not watching live.")
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_bubble), "Stop", pi).build())
                .setOngoing(true)
                .build();
    }

    private Notification buildShotNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Screen share", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_bubble)
                .setContentTitle("Taking a screenshot")
                .setContentText("Buffy is hidden while the picture is taken.")
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        started = false;
        sharing = false;
        shutter.stop();
        shotMode = false;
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
