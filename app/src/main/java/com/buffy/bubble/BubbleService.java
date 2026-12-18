package com.buffy.bubble;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONArray;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps the floating bubble alive as a foreground service, owns the overlay views,
 * and runs the shared ChatEngine. All UI work happens on the main thread.
 */
public class BubbleService extends Service implements ChatEngine.Listener {
    public static final String ACTION_START = "com.buffy.bubble.action.START";
    public static final String ACTION_OPEN_PANEL = "com.buffy.bubble.action.OPEN";
    public static final String ACTION_STOP = "com.buffy.bubble.action.STOP";

    private static final String CHANNEL_ID = "bubble";
    private static final int NOTIF_ID = 1;
    private static final long POLL_OPEN_MS = 7000L;
    private static final long POLL_CLOSED_MS = 45000L;
    private static final String PREFS = "bubble_prefs";
    private static final String KEY_MESSAGES = "messages_json";
    private static final String KEY_FAILED = "failed_keys";
    private static final String KEY_PENDING = "pending_keys";
    private static final String KEY_X = "bubble_x";
    private static final String KEY_Y = "bubble_y";

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    private Handler main;
    private ExecutorService io;
    private WindowManager wm;
    private SharedPreferences prefs;
    private ChatEngine engine;
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private ChatPanel panel;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (engine != null) engine.poll();
            if (main != null) {
                main.removeCallbacks(this);
                main.postDelayed(this, panel != null ? POLL_OPEN_MS : POLL_CLOSED_MS);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        main = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        startAsForeground();

        engine = new ChatEngine(new SupabaseClient(), new NtfyClient(), io, main::post);
        Set<String> cachedFailed = loadKeys(KEY_FAILED);
        Set<String> cachedPending = loadKeys(KEY_PENDING);
        engine.loadCached(ChatStore.parseMessagesJson(prefs.getString(KEY_MESSAGES, "[]")),
                cachedFailed, cachedPending);
        engine.setListener(this);
        // Pending messages from a stopped process are now loaded as failed. Clear the old list.
        if (!cachedPending.isEmpty()) {
            prefs.edit().putString(KEY_PENDING, "[]").apply();
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        addBubble();
        schedulePoll(POLL_CLOSED_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (bubbleView == null) {
            addBubble();
        }
        if (intent != null && ACTION_OPEN_PANEL.equals(intent.getAction())) {
            openPanel();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (main != null) main.removeCallbacksAndMessages(null);
        closePanel();
        if (bubbleView != null) {
            try {
                wm.removeView(bubbleView);
            } catch (Exception ignored) {
            }
            bubbleView = null;
        }
        if (io != null) io.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startAsForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.channel_desc));
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        Intent open = new Intent(this, BubbleService.class).setAction(ACTION_OPEN_PANEL);
        PendingIntent pi = PendingIntent.getService(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_bubble)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void addBubble() {
        if (!Settings.canDrawOverlays(this)) return;
        int size = dp(BubbleView.SIZE_DP);
        bubbleParams = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        bubbleParams.x = prefs.getInt(KEY_X, dm.widthPixels - size - dp(8));
        bubbleParams.y = prefs.getInt(KEY_Y, dm.heightPixels / 2);

        bubbleView = new BubbleView(this, wm, bubbleParams, new BubbleView.Listener() {
            @Override
            public void onTap() {
                openPanel();
            }

            @Override
            public void onMoved(int x, int y) {
                prefs.edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply();
            }
        });
        try {
            wm.addView(bubbleView, bubbleParams);
            bubbleView.clampPosition();
        } catch (Exception e) {
            bubbleView = null;
            stopSelf();
        }
    }

    private void openPanel() {
        if (panel != null) {
            panel.requestFocus();
            return;
        }
        if (!Settings.canDrawOverlays(this)) return;

        ChatPanel.Listener l = new ChatPanel.Listener() {
            @Override
            public void onSend(String text) {
                engine.send(text);
            }

            @Override
            public void onRetry(Message message) {
                engine.retry(message);
            }

            @Override
            public void onClose() {
                closePanel();
            }
        };

        ChatPanel p = new ChatPanel(this, l, statusBarHeight());
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        if (Build.VERSION.SDK_INT >= 30) {
            // Keep the overlay full screen. The panel lifts its card itself from the IME inset.
            lp.setFitInsetsTypes(0);
        }
        try {
            wm.addView(p, lp);
        } catch (Exception e) {
            return;
        }
        panel = p;
        // Show the local cache at once, then refresh from the row in the background.
        panel.render(engine.messages(), engine.failedKeys(), engine.pendingKeys(), true);
        panel.requestFocus();
        engine.poll();
        schedulePoll(POLL_OPEN_MS);
    }

    private void closePanel() {
        if (panel == null) return;
        ChatPanel old = panel;
        panel = null;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            try {
                imm.hideSoftInputFromWindow(old.getWindowToken(), 0);
            } catch (Exception ignored) {
            }
        }
        try {
            wm.removeView(old);
        } catch (Exception ignored) {
        }
        schedulePoll(POLL_CLOSED_MS);
    }

    private void schedulePoll(long delayMs) {
        if (!running || main == null || engine == null) return;
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, delayMs);
    }

    @Override
    public void onChanged(List<Message> messages, Set<String> failedKeys, Set<String> pendingKeys,
                          boolean scrollToBottom) {
        prefs.edit()
                .putString(KEY_MESSAGES, ChatStore.messagesJson(messages))
                .putString(KEY_FAILED, new JSONArray(failedKeys).toString())
                .putString(KEY_PENDING, new JSONArray(pendingKeys).toString())
                .apply();
        if (panel != null) {
            panel.render(messages, failedKeys, pendingKeys, scrollToBottom);
        }
    }

    private Set<String> loadKeys(String prefsKey) {
        Set<String> out = new LinkedHashSet<>();
        String raw = prefs.getString(prefsKey, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String k = arr.optString(i, null);
                if (k != null && !k.isEmpty()) out.add(k);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
