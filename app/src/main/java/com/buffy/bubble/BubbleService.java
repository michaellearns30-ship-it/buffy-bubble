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
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    public static final String ACTION_SEND_ATTACHMENT = "com.buffy.bubble.action.SEND_ATTACHMENT";
    public static final String ACTION_SEND_SCREEN_STILL = "com.buffy.bubble.action.SEND_SCREEN_STILL";
    public static final String ACTION_SHOT_READY = "com.buffy.bubble.action.SHOT_READY";
    public static final String ACTION_SHOT_CANCEL = "com.buffy.bubble.action.SHOT_CANCEL";
    public static final String EXTRA_PATH = "path";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_MIME = "mime";
    public static final String EXTRA_KIND = "kind";
    public static final String EXTRA_CAPTION = "caption";
    public static final String EXTRA_NOTIFY = "notify";

    private static final String CHANNEL_ID = "bubble";
    private static final int NOTIF_ID = 1;
    private static final long POLL_OPEN_MS = 7000L;
    private static final long POLL_CLOSED_MS = 45000L;
    private static final String PREFS = "bubble_prefs";
    private static final String KEY_MESSAGES = "messages_json";
    private static final String KEY_FAILED = "failed_keys";
    private static final String KEY_PENDING = "pending_keys";
    private static final String KEY_SIDE = "dock_side";
    private static final String KEY_CENTER_Y = "dock_center_y";
    private static final String KEY_OPACITY = "panel_opacity";
    private static final String KEY_SEEN_AT = "seen_buffy_at";
    private static final String KEY_DRAFT = "draft_text";
    private static final String KEY_MARKS = "message_marks";

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    private Handler main;
    private ExecutorService io;
    private WindowManager wm;
    private SharedPreferences prefs;
    private ChatEngine engine;
    private final BubbleState uiState = new BubbleState();
    private MessageMarks marks = new MessageMarks();
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private ChatPanel panel;
    private LinearLayout shotPreview;
    private String shotPreviewPath;
    private boolean shotFlow = false;
    private String shotCaption = "";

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
        // App start: delete files older than 30 days from the Buffy folder, oldest first.
        io.execute(() -> BuffyStore.cleanup(this));
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        startAsForeground();

        engine = new ChatEngine(new SupabaseClient(), new NtfyClient(), new StorageClient(), io, main::post);
        Set<String> cachedFailed = loadKeys(KEY_FAILED);
        Set<String> cachedPending = loadKeys(KEY_PENDING);
        engine.loadCached(ChatStore.parseMessagesJson(prefs.getString(KEY_MESSAGES, "[]")),
                cachedFailed, cachedPending);
        engine.setListener(this);
        uiState.setSeenBuffyAt(prefs.getString(KEY_SEEN_AT, ""));
        uiState.setDraft(prefs.getString(KEY_DRAFT, ""));
        marks = MessageMarks.fromJson(prefs.getString(KEY_MARKS, ""));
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
        String action = intent == null ? null : intent.getAction();
        if (bubbleView == null && !shotFlow && !ACTION_SHOT_READY.equals(action)
                && !ACTION_SHOT_CANCEL.equals(action)) {
            addBubble();
        }
        if (intent != null) {
            if (ACTION_SHOT_CANCEL.equals(action)) {
                cancelShot("Screenshot cancelled.");
            } else if (ACTION_SHOT_READY.equals(action)) {
                onShotReady(intent.getStringExtra(EXTRA_PATH));
            } else {
                if (ACTION_SEND_ATTACHMENT.equals(action) || ACTION_SEND_SCREEN_STILL.equals(action)) {
                    handleAttachment(action, intent);
                }
                if (ACTION_OPEN_PANEL.equals(action)) {
                    openPanel();
                }
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (main != null) main.removeCallbacksAndMessages(null);
        hidePanelWindow();
        removeShotPreview(true);
        if (bubbleView != null) {
            bubbleView.cancelAnimator();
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

    /** Adds the bubble as a side tab: the resting state after a panel closes. */
    private void addBubble() {
        if (bubbleView != null || !Settings.canDrawOverlays(this)) return;
        int size = dp(BubbleView.SIZE_DP);
        int tabW = dp(BubbleView.TAB_W_DP);
        bubbleParams = new WindowManager.LayoutParams(
                tabW, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;

        BubbleView v = new BubbleView(this, wm, bubbleParams, new BubbleView.Listener() {
            @Override
            public void onTap() {
                openPanel();
            }

            @Override
            public void onMoved(int side, int centerY) {
                prefs.edit().putInt(KEY_SIDE, side).putInt(KEY_CENTER_Y, centerY).apply();
            }
        });
        try {
            wm.addView(v, bubbleParams);
            bubbleView = v;
            v.restore(prefs.getInt(KEY_SIDE, BubbleView.SIDE_RIGHT), prefs.getInt(KEY_CENTER_Y, -1));
        } catch (Exception e) {
            bubbleView = null;
            stopSelf();
            return;
        }
        updateBadge();
    }

    private void updateBadge() {
        if (bubbleView == null || engine == null) return;
        bubbleView.setBadgeCount(uiState.badgeCount(engine.messages(), engine.pendingKeys(), engine.failedKeys()));
    }

    private void persistSeen() {
        prefs.edit().putString(KEY_SEEN_AT, uiState.seenBuffyAt()).apply();
    }

    private void persistDraft() {
        prefs.edit().putString(KEY_DRAFT, uiState.draft()).apply();
    }

    private void persistMarks() {
        prefs.edit().putString(KEY_MARKS, marks.toJson()).apply();
    }

    private void renderPanel(boolean scrollToBottom) {
        if (panel == null || engine == null) return;
        panel.render(engine.messages(), engine.failedKeys(), engine.pendingKeys(),
                engine.progress(), scrollToBottom, marks);
    }

    /** Opens the panel. When the bubble is docked as a tab, it slides out first. */
    private void openPanel() {
        if (panel != null) {
            panel.requestFocus();
            return;
        }
        if (shotFlow) return;
        if (!Settings.canDrawOverlays(this)) return;
        if (bubbleView != null && bubbleView.isDocked()) {
            bubbleView.expand(this::showPanel);
        } else {
            showPanel();
        }
    }

    private void showPanel() {
        if (panel != null || shotFlow) return;
        if (!Settings.canDrawOverlays(this)) return;

        final int opacity = BubbleState.clampOpacity(prefs.getInt(KEY_OPACITY, BubbleState.DEFAULT_OPACITY));
        uiState.openPanel(engine.messages());
        persistSeen();
        updateBadge();

        ChatPanel.Listener l = new ChatPanel.Listener() {
            @Override
            public void onSend(String text) {
                uiState.clearDraft();
                persistDraft();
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

            @Override
            public void onMinimize(String draft) {
                minimizePanel(draft);
            }

            @Override
            public void onFocusLost() {
                if (panel != null) minimizePanel(panel.inputText());
            }

            @Override
            public void onAction(String action, String caption) {
                if ("shot".equals(action)) {
                    startScreenshot(caption);
                } else {
                    openAction(action, caption);
                }
            }

            @Override
            public void onOpacity(int percent) {
                prefs.edit().putInt(KEY_OPACITY, BubbleState.clampOpacity(percent)).apply();
            }

            @Override
            public void onReact(Message message, String emoji) {
                marks.react(message.key(), emoji);
                persistMarks();
                renderPanel(false);
            }

            @Override
            public void onStar(Message message) {
                marks.toggleStar(message.key());
                persistMarks();
                renderPanel(false);
            }

            @Override
            public void onHide(Message message) {
                marks.hide(message.key());
                persistMarks();
                renderPanel(false);
            }
        };

        ChatPanel p = new ChatPanel(this, l, statusBarHeight(), opacity, uiState.draft());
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
            // Keep the overlay full screen. The panel lifts its card itself from the insets.
            lp.setFitInsetsTypes(0);
        }
        try {
            wm.addView(p, lp);
        } catch (Exception e) {
            return;
        }
        panel = p;
        // Show the local cache at once, then refresh from the row in the background.
        panel.render(engine.messages(), engine.failedKeys(), engine.pendingKeys(),
                engine.progress(), true, marks);
        panel.requestFocus();
        engine.poll();
        schedulePoll(POLL_OPEN_MS);
    }

    /** Removes the panel window only. The bubble and the service stay alive. */
    private void hidePanelWindow() {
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

    /** Close: hides the panel to the side tab and drops the unsent text. */
    private void closePanel() {
        if (panel == null) return;
        uiState.close();
        persistDraft();
        hidePanelWindow();
        dockBubble();
        updateBadge();
    }

    /** Minimize (or Home/Recents): hides the panel to the side tab and keeps the draft. */
    private void minimizePanel(String draft) {
        if (panel == null) return;
        uiState.minimize(draft);
        persistDraft();
        hidePanelWindow();
        dockBubble();
        updateBadge();
    }

    private void dockBubble() {
        if (bubbleView != null) bubbleView.dock();
    }

    private void schedulePoll(long delayMs) {
        if (!running || main == null || engine == null) return;
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, delayMs);
    }

    @Override
    public void onChanged(List<Message> messages, Set<String> failedKeys, Set<String> pendingKeys,
                          Map<String, Integer> progress, boolean scrollToBottom) {
        prefs.edit()
                .putString(KEY_MESSAGES, ChatStore.messagesJson(messages))
                .putString(KEY_FAILED, new JSONArray(failedKeys).toString())
                .putString(KEY_PENDING, new JSONArray(pendingKeys).toString())
                .apply();
        if (panel != null) {
            uiState.markSeen(messages);
            persistSeen();
            panel.render(messages, failedKeys, pendingKeys, progress, scrollToBottom, marks);
        }
        updateBadge();
    }

    @Override
    public void onWakeResult(boolean pingOk) {
        Toast.makeText(this, pingOk ? "Wake ping sent" : "Wake ping failed", Toast.LENGTH_SHORT).show();
    }

    private void handleAttachment(String action, Intent intent) {
        String path = intent.getStringExtra(EXTRA_PATH);
        if (path == null) return;
        File file = new File(path);
        String name = intent.getStringExtra(EXTRA_NAME);
        if (name == null || name.isEmpty()) name = file.getName();
        String mime = intent.getStringExtra(EXTRA_MIME);
        if (mime == null || mime.isEmpty()) mime = ChatEngine.guessMime(name);
        String kind = intent.getStringExtra(EXTRA_KIND);
        if (kind == null || kind.isEmpty()) {
            kind = ACTION_SEND_SCREEN_STILL.equals(action) ? "screen" : "file";
        }
        if (ACTION_SEND_SCREEN_STILL.equals(action)) mime = "image/jpeg";
        String caption = intent.getStringExtra(EXTRA_CAPTION);
        boolean notify = intent.getBooleanExtra(EXTRA_NOTIFY, true);
        final String saveName = name;
        boolean ok = engine.sendAttachment(file, kind, mime, name, caption, notify);
        if (!ok) {
            file.delete();
            Toast.makeText(this, "File is too big. Limit is 50 MB per file.", Toast.LENGTH_LONG).show();
        } else {
            // Lasting copy in the Buffy folder (Attach, Camera, Video, Screen shutter).
            // The cache copy stays for upload and retry.
            io.execute(() -> BuffyStore.save(this, file,
                    BuffyFolder.mikeName(saveName, System.currentTimeMillis())));
            if (panel != null) panel.clearInput();
            if (caption != null && !caption.isEmpty() && caption.equals(uiState.draft().trim())) {
                uiState.clearDraft();
                persistDraft();
            }
        }
        updateBadge();
    }

    private void openAction(String action, String caption) {
        Intent i = new Intent(this, PickerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(PickerActivity.EXTRA_MODE, action)
                .putExtra(PickerActivity.EXTRA_CAPTION, caption);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open that action.", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Screenshot: hide everything, ask Android, take one picture, show Send / Retake / Cancel ----

    private void startScreenshot(String caption) {
        if (shotFlow) return;
        if (ScreenShareService.isSharing()) {
            Toast.makeText(this, "Stop screen share first, then take a screenshot.", Toast.LENGTH_SHORT).show();
            return;
        }
        String draftText = panel != null ? panel.inputText() : caption;
        uiState.minimize(draftText == null ? "" : draftText);
        persistDraft();
        hidePanelWindow();
        beginShot(caption == null ? "" : caption.trim());
    }

    private void beginShot(String caption) {
        shotFlow = true;
        shotCaption = caption == null ? "" : caption;
        removeBubbleForShot();
        updateBadge();
        if (main != null) main.postDelayed(this::launchShotPicker, 180L);
    }

    /** Removes the bubble window from the screen completely (not just transparent). */
    private void removeBubbleForShot() {
        if (bubbleView == null) return;
        bubbleView.cancelAnimator();
        try {
            wm.removeView(bubbleView);
        } catch (Exception ignored) {
        }
        bubbleView = null;
    }

    private void launchShotPicker() {
        if (!shotFlow) return;
        Intent i = new Intent(this, PickerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(PickerActivity.EXTRA_MODE, "shot");
        try {
            startActivity(i);
        } catch (Exception e) {
            cancelShot("Could not start the screenshot.");
        }
    }

    private void onShotReady(String path) {
        if (path == null || path.isEmpty()) {
            cancelShot("Screenshot failed. Try again.");
            return;
        }
        File f = new File(path);
        if (!f.exists() || f.length() <= 0) {
            f.delete();
            cancelShot("Screenshot failed. Try again.");
            return;
        }
        shotFlow = false;
        if (bubbleView == null) addBubble();
        showShotPreview(path);
    }

    private void cancelShot(String message) {
        shotFlow = false;
        removeShotPreview(true);
        shotCaption = "";
        if (bubbleView == null) addBubble();
        if (message != null && !message.isEmpty()) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
        updateBadge();
    }

    private void removeShotPreview(boolean deleteFile) {
        if (shotPreview != null) {
            try {
                wm.removeView(shotPreview);
            } catch (Exception ignored) {
            }
            shotPreview = null;
        }
        if (shotPreviewPath != null) {
            if (deleteFile) new File(shotPreviewPath).delete();
            shotPreviewPath = null;
        }
    }

    private void showShotPreview(String path) {
        removeShotPreview(true);
        if (!Settings.canDrawOverlays(this)) {
            new File(path).delete();
            return;
        }
        Bitmap thumb = decodeThumb(path, dp(300));
        if (thumb == null) {
            new File(path).delete();
            Toast.makeText(this, "Screenshot failed. Try again.", Toast.LENGTH_SHORT).show();
            return;
        }
        shotPreviewPath = path;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2151B22);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), 0xFF2A3542);
        card.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("Screenshot");
        title.setTextColor(0xFFF1F5F9);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        ImageView image = new ImageView(this);
        image.setImageBitmap(thumb);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0xFF0B0F14);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(dp(220), dp(230));
        imgLp.topMargin = dp(6);
        card.addView(image, imgLp);

        String cap = shotCaption == null ? "" : shotCaption.trim();
        if (!cap.isEmpty()) {
            TextView c = new TextView(this);
            c.setText("Caption: " + cap);
            c.setTextColor(0xFF93A3B5);
            c.setTextSize(11);
            c.setMaxLines(2);
            c.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(4);
            card.addView(c, clp);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView send = shotButton("Send", 0xFF2563EB, 0xFFFFFFFF, true);
        send.setOnClickListener(v -> sendShot());
        TextView retake = shotButton("Retake", 0xFF1E2731, 0xFFF1F5F9, false);
        retake.setOnClickListener(v -> retakeShot());
        TextView cancel = shotButton("Cancel", 0x00000000, 0xFFFCA5A5, false);
        cancel.setOnClickListener(v -> cancelShot("Screenshot cancelled."));
        row.addView(send);
        row.addView(retake);
        row.addView(cancel);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        card.addView(row, rowLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(44);
        int top = statusBarHeight() + dp(8);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int center = bubbleView != null ? bubbleView.centerY() : top + dp(120);
        int y = center - dp(150);
        int maxY = Math.max(top, screenH - dp(380));
        lp.y = Math.max(top, Math.min(y, maxY));
        try {
            wm.addView(card, lp);
            shotPreview = card;
        } catch (Exception e) {
            new File(path).delete();
            shotPreview = null;
            shotPreviewPath = null;
        }
    }

    private TextView shotButton(String label, int bgColor, int textColor, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(13);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(16), dp(9), dp(16), dp(9));
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor);
        g.setCornerRadius(dp(16));
        if (!bold && bgColor != 0) g.setStroke(dp(1), 0xFF2A3542);
        tv.setBackground(g);
        tv.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void sendShot() {
        final String path = shotPreviewPath;
        final String caption = shotCaption == null ? "" : shotCaption.trim();
        removeShotPreview(false);
        shotCaption = "";
        uiState.clearDraft();
        persistDraft();
        if (path == null) return;
        File f = new File(path);
        boolean ok = engine.sendAttachment(f, "picture", "image/jpeg", f.getName(), caption);
        if (!ok) {
            f.delete();
            Toast.makeText(this, "Could not send the screenshot.", Toast.LENGTH_SHORT).show();
        } else {
            // Lasting copy in the Buffy folder; the cache copy stays for upload and retry.
            io.execute(() -> BuffyStore.save(this, f,
                    BuffyFolder.mikeName(f.getName(), System.currentTimeMillis())));
        }
        updateBadge();
        schedulePoll(POLL_CLOSED_MS);
    }

    private void retakeShot() {
        String caption = shotCaption;
        removeShotPreview(true);
        beginShot(caption);
    }

    private Bitmap decodeThumb(String path, int maxPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int big = Math.max(bounds.outWidth, bounds.outHeight);
            if (big <= 0) return null;
            int sample = 1;
            while (big / sample > maxPx) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception e) {
            return null;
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
