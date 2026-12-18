package com.buffy.bubble;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The compact dark chat panel drawn as a focusable overlay window.
 * Shows cached messages immediately; the service refreshes the data.
 */
public class ChatPanel extends FrameLayout {
    public interface Listener {
        void onSend(String text);

        void onRetry(Message message);

        /** Close: hide the panel to the side tab and drop the unsent text. */
        void onClose();

        /** Minimize: hide the panel to the side tab and keep the unsent text. */
        void onMinimize(String draft);

        /** Home or Recents took window focus: hide the panel to the side tab, keep the draft. */
        void onFocusLost();

        /** action is "pick", "camera", "video", "screen", "drive" or "shot". caption is the text box text. */
        void onAction(String action, String caption);

        void onOpacity(int percent);

        /** Set or remove a reaction on a message (kept on this phone). */
        void onReact(Message message, String emoji);

        /** Add or remove a star on a message (kept on this phone). */
        void onStar(Message message);

        /** Hide a message on this phone only. The vault row is not changed. */
        void onHide(Message message);
    }

    private static final int C_MIKE = 0xFF2563EB;
    private static final int C_WAKE = 0xFFB45309;
    private static final int C_BUFFY = 0xFF232C36;
    private static final int C_TEXT = 0xFFF1F5F9;
    private static final int C_MUTED = 0xFF93A3B5;
    private static final int C_FAILED = 0xFFFCA5A5;
    private static final int C_DELIVERED = 0xFF86EFAC;
    private static final int C_PANEL = 0xFF151B22;
    private static final int C_INPUT = 0xFF1E2731;
    private static final int C_STROKE = 0xFF2A3542;
    private static final int C_ONLINE = 0xFF4ADE80;
    private static final int C_LINK = 0xFFBFDBFE;

    private final Listener listener;
    private final float density;
    private final ScrollView scroll;
    private final LinearLayout list;
    private final EditText input;
    private final LinearLayout card;
    private final FrameLayout.LayoutParams cardLp;
    private final int baseBottomMargin;
    private final int statusBarPx;
    private int topInsetPx;
    private final List<TextView> chips = new ArrayList<>();
    private LinearLayout opacityRow;
    private TextView opacityLabel;
    private SeekBar opacitySeek;
    private int opacity;
    private boolean everFocused;
    private MessageMarks marks = new MessageMarks();
    private List<Message> lastMessages = Collections.emptyList();
    private Set<String> lastFailed = Collections.emptySet();
    private Set<String> lastPending = Collections.emptySet();
    private View menuLayer;
    private View viewerLayer;

    public ChatPanel(Context context, Listener listener, int statusBarHeightPx, int opacityPercent,
                     String draft) {
        super(context);
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        this.statusBarPx = statusBarHeightPx;
        this.topInsetPx = statusBarHeightPx + dp(34);
        this.baseBottomMargin = dp(10);
        this.opacity = BubbleState.clampOpacity(opacityPercent);

        setBackgroundColor(0x88000000);
        setFocusableInTouchMode(true);
        setOnClickListener(v -> listener.onClose());

        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        // Consume taps on the card so they do not reach the dim backdrop.
        card.setOnClickListener(v -> {
        });
        card.setBackground(cardBackground());
        card.setClipToOutline(true);

        // Header: title, then Starred list, Screenshot, Minimize and Close.
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(10), dp(6), dp(6));

        LinearLayout titleBox = new LinearLayout(context);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText("Buffy");
        title.setTextColor(C_TEXT);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        shadow(title);
        titleBox.addView(title);
        TextView sub = new TextView(context);
        sub.setText("Delivered = in the vault");
        sub.setTextColor(C_MUTED);
        sub.setTextSize(10);
        sub.setMaxLines(1);
        shadow(sub);
        titleBox.addView(sub);
        header.addView(titleBox);

        View spacer = new View(context);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView stars = headerButton("\u2605", 16);
        stars.setContentDescription("Starred messages");
        stars.setTextColor(C_LINK);
        stars.setOnClickListener(v -> showStarredList());
        header.addView(stars);

        TextView shot = headerButton("Shot", 12);
        shot.setContentDescription("Screenshot");
        shot.setTextColor(C_LINK);
        shot.setOnClickListener(v -> listener.onAction("shot", captionText()));
        header.addView(shot);

        TextView minimize = headerButton("\u2013", 20);
        minimize.setContentDescription("Minimize");
        minimize.setOnClickListener(v -> listener.onMinimize(inputText()));
        header.addView(minimize);

        TextView close = headerButton("\u2715", 18);
        close.setContentDescription("Close");
        close.setTextColor(C_MUTED);
        close.setOnClickListener(v -> listener.onClose());
        header.addView(close);

        card.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Message list
        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(10), dp(4), dp(10), dp(8));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Plain note about limits, screen share and the message menu.
        TextView note = new TextView(context);
        note.setText("Files up to 50 MB. Storage 1 GB total. Screen sends one picture per Shutter tap; Buffy is not watching live. Tap Wake or send check bubble to wake Buffy. Long-press a message for Copy, Share, Star, Info and reactions.");
        note.setTextColor(C_MUTED);
        note.setTextSize(10);
        note.setPadding(dp(14), dp(2), dp(14), dp(2));
        shadow(note);
        card.addView(note, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Opacity slider row (shown by the Opacity chip).
        opacityRow = new LinearLayout(context);
        opacityRow.setOrientation(LinearLayout.HORIZONTAL);
        opacityRow.setGravity(Gravity.CENTER_VERTICAL);
        opacityRow.setPadding(dp(14), 0, dp(10), dp(2));
        opacityLabel = new TextView(context);
        opacityLabel.setTextColor(C_TEXT);
        opacityLabel.setTextSize(11);
        shadow(opacityLabel);
        opacityLabel.setMinWidth(dp(92));
        opacityRow.addView(opacityLabel);
        opacitySeek = new SeekBar(context);
        opacitySeek.setMax(BubbleState.MAX_OPACITY - BubbleState.MIN_OPACITY);
        opacitySeek.setProgress(BubbleState.clampOpacity(opacity) - BubbleState.MIN_OPACITY);
        opacitySeek.setProgressTintList(ColorStateList.valueOf(0xFF4F8EF7));
        opacitySeek.setThumbTintList(ColorStateList.valueOf(0xFF4F8EF7));
        opacitySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = BubbleState.clampOpacity(BubbleState.MIN_OPACITY + progress);
                if (pct == opacity) {
                    opacityLabel.setText("Opacity: " + pct + "%");
                    return;
                }
                applyOpacity(pct);
                if (fromUser) listener.onOpacity(pct);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        opacityRow.addView(opacitySeek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        opacityRow.setVisibility(View.GONE);
        card.addView(opacityRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        opacityLabel.setText("Opacity: " + opacity + "%");

        // Toolbar row
        HorizontalScrollView bar = new HorizontalScrollView(context);
        bar.setHorizontalScrollBarEnabled(false);
        LinearLayout tools = new LinearLayout(context);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(dp(10), dp(4), dp(10), dp(2));
        tools.addView(chip("Attach", "pick"));
        tools.addView(chip("Camera", "camera"));
        tools.addView(chip("Video", "video"));
        tools.addView(chip("Screen", "screen"));
        tools.addView(chip("Drive", "drive"));
        TextView opacityChip = chip("Opacity", null);
        opacityChip.setOnClickListener(v -> opacityRow.setVisibility(
                opacityRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        tools.addView(opacityChip);
        bar.addView(tools, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        card.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Input row
        LinearLayout inputRow = new LinearLayout(context);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(10), dp(6), dp(10), dp(10));

        input = new EditText(context);
        input.setHint("Message Buffy");
        input.setHintTextColor(C_MUTED);
        input.setTextColor(C_TEXT);
        input.setTextSize(15);
        input.setBackground(rounded(solidColor(C_INPUT), dp(20), 0, 0));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setMaxLines(4);
        input.setMinHeight(dp(44));
        input.setHorizontallyScrolling(false);
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN
                    && !event.isShiftPressed();
            if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                submit();
                return true;
            }
            return false;
        });
        if (draft != null && !draft.isEmpty()) {
            input.setText(draft);
            input.setSelection(draft.length());
        }
        inputRow.addView(input, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView wake = new TextView(context);
        wake.setText("Wake");
        wake.setContentDescription("Wake Buffy");
        wake.setTextColor(0xFFFFFFFF);
        wake.setTextSize(14);
        wake.setTypeface(Typeface.DEFAULT_BOLD);
        wake.setGravity(Gravity.CENTER);
        wake.setBackground(rounded(solidColor(C_WAKE), dp(20), 0, 0));
        wake.setPadding(dp(12), dp(10), dp(12), dp(10));
        wake.setClickable(true);
        wake.setOnClickListener(v -> wakeBuffy());
        LinearLayout.LayoutParams wakeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wakeLp.leftMargin = dp(6);
        inputRow.addView(wake, wakeLp);

        TextView send = new TextView(context);
        send.setText("Send");
        send.setTextColor(0xFFFFFFFF);
        send.setTextSize(15);
        send.setTypeface(Typeface.DEFAULT_BOLD);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rounded(solidColor(C_MIKE), dp(20), 0, 0));
        send.setPadding(dp(14), dp(10), dp(14), dp(10));
        send.setClickable(true);
        send.setOnClickListener(v -> submit());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sendLp.leftMargin = dp(6);
        inputRow.addView(send, sendLp);

        card.addView(inputRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        cardLp.setMargins(dp(8), topInsetPx, dp(8), baseBottomMargin);
        addView(card, cardLp);
    }

    private GradientDrawable cardBackground() {
        return rounded(cardColor(), dp(22), solidColor(C_STROKE), 1);
    }

    private GradientDrawable rounded(int argb, float radius, int strokeArgb, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(argb);
        g.setCornerRadius(radius);
        if (strokeDp > 0) {
            g.setStroke(dp(strokeDp), strokeArgb);
        }
        return g;
    }

    private GradientDrawable roundedRadii(int argb, float[] radii) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(argb);
        g.setCornerRadii(radii);
        return g;
    }

    private int cardColor() {
        return withAlpha(C_PANEL, BubbleState.cardAlpha(opacity));
    }

    private int solidColor(int rgb) {
        return withAlpha(rgb, BubbleState.solidAlpha(opacity));
    }

    private static int withAlpha(int rgb, int alpha) {
        return (rgb & 0x00FFFFFF) | (alpha << 24);
    }

    private void shadow(TextView tv) {
        tv.setShadowLayer(Math.max(1f, dp(3)), 0, dp(1), 0xCC000000);
    }

    private TextView headerButton(String label, int sizeSp) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextColor(C_TEXT);
        tv.setTextSize(sizeSp);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        tv.setClickable(true);
        shadow(tv);
        return tv;
    }

    private TextView chip(String label, String action) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextColor(C_TEXT);
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        tv.setBackground(rounded(solidColor(C_INPUT), dp(14), solidColor(C_STROKE), 1));
        tv.setClickable(true);
        if (action != null) {
            tv.setOnClickListener(v -> listener.onAction(action, captionText()));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        chips.add(tv);
        return tv;
    }

    /** Applies the panel opacity live. percent is clamped to 40..100. */
    public void applyOpacity(int percent) {
        opacity = BubbleState.clampOpacity(percent);
        card.setBackground(cardBackground());
        for (TextView tv : chips) {
            tv.setBackground(rounded(solidColor(C_INPUT), dp(14), solidColor(C_STROKE), 1));
        }
        if (input != null) {
            input.setBackground(rounded(solidColor(C_INPUT), dp(20), 0, 0));
        }
        if (opacityLabel != null) {
            opacityLabel.setText("Opacity: " + opacity + "%");
        }
        if (opacitySeek != null) {
            int want = opacity - BubbleState.MIN_OPACITY;
            if (opacitySeek.getProgress() != want) opacitySeek.setProgress(want);
        }
        invalidate();
    }

    public int opacity() {
        return opacity;
    }

    private String captionText() {
        return input == null ? "" : input.getText().toString().trim();
    }

    /** Raw text in the text box, kept as a draft when the panel is minimized. */
    public String inputText() {
        return input == null ? "" : input.getText().toString();
    }

    public void clearInput() {
        if (input != null) input.setText("");
    }

    /**
     * Window insets arrive here when the keyboard opens or closes, and when the navigation
     * bar (3-button or gesture) or the display cutout changes. The card is lifted above the
     * largest bottom inset, so the text box never sits over the Home, Back and Recents buttons.
     */
    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        int top;
        int bottom;
        if (Build.VERSION.SDK_INT >= 30) {
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            int bars = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
            int cut = insets.getInsets(WindowInsets.Type.displayCutout()).bottom;
            bottom = KeyboardLift.bottomInset(ime, bars, cut);
            top = Math.max(insets.getInsets(WindowInsets.Type.systemBars()).top,
                    insets.getInsets(WindowInsets.Type.displayCutout()).top);
        } else {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            int cutBottom = cutout == null ? 0 : cutout.getSafeInsetBottom();
            int cutTop = cutout == null ? 0 : cutout.getSafeInsetTop();
            bottom = Math.max(Math.max(insets.getSystemWindowInsetBottom(), insets.getStableInsetBottom()), cutBottom);
            top = Math.max(insets.getSystemWindowInsetTop(), cutTop);
        }
        applyInsets(top, bottom);
        return insets;
    }

    /** Lifts the card above the keyboard, navigation bar and cutout. Runs on the UI thread. */
    void applyInsets(int insetTopPx, int bottomInsetPx) {
        int newTop = KeyboardLift.topInset(statusBarPx, insetTopPx, dp(34));
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int newBottom = KeyboardLift.bottomMargin(
                baseBottomMargin, bottomInsetPx, screenHeight, newTop, dp(220));
        if (newTop == topInsetPx && newBottom == cardLp.bottomMargin) return;
        topInsetPx = newTop;
        cardLp.topMargin = newTop;
        cardLp.bottomMargin = newBottom;
        card.setLayoutParams(cardLp);
        if (bottomInsetPx > 0) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void submit() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        input.setText("");
        listener.onSend(text);
    }

    /**
     * Wake Buffy: sends "check bubble" through the normal send path, so it shows Sending,
     * Delivered or Failed and fires the wake ping only after the row read-back confirms it.
     * A draft that is not the wake text stays in the text box.
     */
    private void wakeBuffy() {
        if (Wake.isWakeText(input.getText().toString())) input.setText("");
        listener.onSend(Wake.TEXT);
    }

    /** Rebuilds the bubbles. Runs on the UI thread. */
    public void render(List<Message> messages, Set<String> failedKeys, Set<String> pendingKeys,
                       Map<String, Integer> progress, boolean scrollToBottom, MessageMarks marks) {
        this.marks = marks == null ? new MessageMarks() : marks;
        this.lastMessages = messages == null ? Collections.<Message>emptyList() : messages;
        this.lastFailed = failedKeys == null ? Collections.<String>emptySet() : failedKeys;
        this.lastPending = pendingKeys == null ? Collections.<String>emptySet() : pendingKeys;

        boolean stick = scrollToBottom || isNearBottom();
        list.removeAllViews();
        List<Message> shown = this.marks.visible(messages);

        if (shown.isEmpty()) {
            TextView hint = new TextView(getContext());
            hint.setText("No messages yet. Say hi to Buffy.");
            hint.setTextColor(C_MUTED);
            hint.setTextSize(14);
            hint.setGravity(Gravity.CENTER);
            shadow(hint);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(28);
            list.addView(hint, lp);
        } else {
            int maxBubble = (int) (getResources().getDisplayMetrics().widthPixels * 0.74f);
            for (Message m : shown) {
                boolean mine = m.isFromMike();

                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(mine ? Gravity.END : Gravity.START);

                LinearLayout wrap = new LinearLayout(getContext());
                wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.setGravity(mine ? Gravity.END : Gravity.START);

                TextView bubble = new TextView(getContext());
                bubble.setText(m.hasAttachment() ? firstLine(m.text) : m.text);
                bubble.setTextColor(C_TEXT);
                bubble.setTextSize(15);
                bubble.setLineSpacing(0, 1.15f);
                bubble.setPadding(dp(13), dp(9), dp(13), dp(9));
                bubble.setMaxWidth(maxBubble);
                float big = dp(18);
                float small = dp(5);
                float[] radii = mine
                        ? new float[]{big, big, big, big, small, small, big, big}
                        : new float[]{big, big, big, big, big, big, small, small};
                bubble.setBackground(roundedRadii(mine ? solidColor(C_MIKE) : solidColor(C_BUFFY), radii));
                bubble.setOnLongClickListener(v -> {
                    showMessageMenu(m);
                    return true;
                });
                wrap.addView(bubble, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                if (m.hasAttachment()) {
                    TextView file = new TextView(getContext());
                    file.setText(attachmentLabel(m));
                    file.setTextColor(C_LINK);
                    file.setTextSize(11);
                    file.setPadding(dp(4), dp(3), dp(4), 0);
                    file.setClickable(true);
                    shadow(file);
                    file.setOnClickListener(v -> openUrl(m.url));
                    wrap.addView(file, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                }

                final String imgUrl = ImageLinks.imageUrlFor(m);
                if (imgUrl != null) {
                    View imgBox = buildImageBlock(imgUrl);
                    LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(dp(200), dp(150));
                    imgLp.topMargin = dp(4);
                    wrap.addView(imgBox, imgLp);
                }

                String reaction = this.marks.reaction(m.key());
                boolean starred = this.marks.isStarred(m.key());
                if (reaction != null || starred) {
                    StringBuilder sb = new StringBuilder();
                    if (reaction != null) sb.append(reaction);
                    if (starred) {
                        if (sb.length() > 0) sb.append("  ");
                        sb.append("\u2605 Starred");
                    }
                    TextView markRow = new TextView(getContext());
                    markRow.setText(sb.toString());
                    markRow.setTextColor(C_LINK);
                    markRow.setTextSize(11);
                    markRow.setPadding(dp(4), dp(3), dp(4), 0);
                    shadow(markRow);
                    wrap.addView(markRow, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                }

                if (mine) {
                    boolean failed = failedKeys != null && failedKeys.contains(m.key());
                    boolean pending = pendingKeys != null && pendingKeys.contains(m.key());
                    TextView status = new TextView(getContext());
                    status.setTextSize(11);
                    status.setPadding(dp(4), dp(3), dp(4), 0);
                    shadow(status);
                    if (failed) {
                        status.setText("Failed \u00b7 Tap to retry");
                        status.setTextColor(C_FAILED);
                        status.setClickable(true);
                        status.setOnClickListener(v -> listener.onRetry(m));
                    } else if (pending) {
                        Integer pct = progress != null ? progress.get(m.key()) : null;
                        if (m.hasAttachment()) {
                            status.setText("Uploading\u2026 " + (pct == null ? 0 : pct) + "%");
                        } else {
                            status.setText("Sending\u2026");
                        }
                        status.setTextColor(C_TEXT);
                    } else {
                        status.setText("Delivered");
                        status.setTextColor(C_DELIVERED);
                    }
                    wrap.addView(status, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                }

                row.addView(wrap, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dp(9);
                list.addView(row, rowLp);
            }
        }

        if (stick) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ---- Message menu: Copy, Share, Star, Info, reactions, Hide on this phone ----

    private void closeLayer() {
        if (menuLayer != null) {
            removeView(menuLayer);
            menuLayer = null;
        }
    }

    private FrameLayout newLayer() {
        closeLayer();
        FrameLayout layer = new FrameLayout(getContext());
        layer.setBackgroundColor(0x99000000);
        layer.setClickable(true);
        layer.setOnClickListener(v -> closeLayer());
        return layer;
    }

    private void addLayer(FrameLayout layer, LinearLayout sheet, int gravity, int marginSide, int marginBottom) {
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        sheetLp.gravity = gravity;
        sheetLp.setMargins(dp(marginSide), 0, dp(marginSide), marginBottom);
        layer.addView(sheet, sheetLp);
        addView(layer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        menuLayer = layer;
    }

    private LinearLayout sheetBox() {
        LinearLayout sheet = new LinearLayout(getContext());
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setBackground(rounded(solidColor(C_PANEL), dp(20), solidColor(C_STROKE), 1));
        sheet.setPadding(dp(14), dp(12), dp(14), dp(10));
        return sheet;
    }

    private TextView menuRow(String label, View.OnClickListener click) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextColor(C_TEXT);
        tv.setTextSize(15);
        tv.setPadding(dp(4), dp(11), dp(4), dp(11));
        tv.setClickable(true);
        tv.setOnClickListener(click);
        return tv;
    }

    private void showMessageMenu(final Message m) {
        FrameLayout layer = newLayer();
        LinearLayout sheet = sheetBox();

        TextView preview = new TextView(getContext());
        preview.setText(firstLine(m.text));
        preview.setTextColor(C_MUTED);
        preview.setTextSize(12);
        preview.setMaxLines(1);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        sheet.addView(preview);

        // Reaction row
        LinearLayout reactions = new LinearLayout(getContext());
        reactions.setOrientation(LinearLayout.HORIZONTAL);
        reactions.setPadding(0, dp(8), 0, dp(4));
        String current = marks.reaction(m.key());
        for (final String emoji : MessageMarks.REACTIONS) {
            TextView e = new TextView(getContext());
            e.setText(emoji);
            e.setTextSize(20);
            e.setGravity(Gravity.CENTER);
            e.setPadding(dp(4), dp(4), dp(4), dp(4));
            boolean selected = emoji.equals(current);
            e.setBackground(rounded(selected ? solidColor(C_MIKE) : solidColor(C_INPUT), dp(12), solidColor(C_STROKE), 1));
            e.setClickable(true);
            e.setOnClickListener(v -> {
                closeLayer();
                listener.onReact(m, emoji);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(4);
            reactions.addView(e, lp);
        }
        sheet.addView(reactions);

        sheet.addView(menuRow("Copy", v -> {
            copyMessage(m);
            closeLayer();
        }));
        sheet.addView(menuRow("Share", v -> {
            shareMessage(m);
            closeLayer();
        }));
        sheet.addView(menuRow(marks.isStarred(m.key()) ? "Unstar" : "Star", v -> {
            closeLayer();
            listener.onStar(m);
        }));

        final TextView info = new TextView(getContext());
        info.setText("Time: " + MessageMarks.formatTime(m.at)
                + "\nStatus: " + MessageMarks.deliveryText(m, lastFailed, lastPending));
        info.setTextColor(C_TEXT);
        info.setTextSize(12);
        info.setPadding(dp(4), dp(2), dp(4), dp(8));
        info.setVisibility(View.GONE);
        sheet.addView(info);
        sheet.addView(menuRow("Info", v -> info.setVisibility(
                info.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)));

        sheet.addView(menuRow("Hide on this phone", v -> {
            closeLayer();
            listener.onHide(m);
        }));
        TextView hideNote = new TextView(getContext());
        hideNote.setText("Hides it here only. The vault row keeps it.");
        hideNote.setTextColor(C_MUTED);
        hideNote.setTextSize(10);
        hideNote.setPadding(dp(4), 0, dp(4), dp(2));
        sheet.addView(hideNote);

        addLayer(layer, sheet, Gravity.BOTTOM, 10, cardLp.bottomMargin + dp(6));
    }

    private void showStarredList() {
        FrameLayout layer = newLayer();
        LinearLayout sheet = sheetBox();

        TextView title = new TextView(getContext());
        title.setText("Starred messages");
        title.setTextColor(C_TEXT);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(title);

        List<Message> starred = marks.starredMessages(lastMessages);
        ScrollView listScroll = new ScrollView(getContext());
        LinearLayout listBox = new LinearLayout(getContext());
        listBox.setOrientation(LinearLayout.VERTICAL);
        if (starred.isEmpty()) {
            TextView none = new TextView(getContext());
            none.setText("No starred messages yet. Long-press a message and tap Star.");
            none.setTextColor(C_MUTED);
            none.setTextSize(13);
            none.setPadding(0, dp(10), 0, dp(6));
            listBox.addView(none);
        } else {
            for (final Message m : starred) {
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));
                TextView txt = new TextView(getContext());
                txt.setText(m.text);
                txt.setTextColor(C_TEXT);
                txt.setTextSize(14);
                txt.setMaxLines(4);
                txt.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(txt);
                LinearLayout metaRow = new LinearLayout(getContext());
                metaRow.setOrientation(LinearLayout.HORIZONTAL);
                metaRow.setGravity(Gravity.CENTER_VERTICAL);
                TextView meta = new TextView(getContext());
                meta.setText((m.isFromMike() ? "From Mike" : "From Buffy")
                        + " \u00b7 " + MessageMarks.formatTime(m.at));
                meta.setTextColor(C_MUTED);
                meta.setTextSize(11);
                metaRow.addView(meta, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView unstar = new TextView(getContext());
                unstar.setText("Unstar");
                unstar.setTextColor(C_LINK);
                unstar.setTextSize(12);
                unstar.setPadding(dp(10), dp(4), dp(4), dp(4));
                unstar.setClickable(true);
                unstar.setOnClickListener(v -> {
                    closeLayer();
                    listener.onStar(m);
                });
                metaRow.addView(unstar);
                row.addView(metaRow);
                listBox.addView(row);
            }
        }
        listScroll.addView(listBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        sheet.addView(listScroll, slp);

        TextView close = new TextView(getContext());
        close.setText("Close");
        close.setTextColor(C_TEXT);
        close.setTextSize(14);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(10), dp(10), dp(10), dp(10));
        close.setClickable(true);
        close.setOnClickListener(v -> closeLayer());
        sheet.addView(close);

        addLayer(layer, sheet, Gravity.CENTER, 14, 0);
    }

    private void copyMessage(Message m) {
        try {
            ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Buffy message", m.text));
            Toast.makeText(getContext(), "Copied", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    private void shareMessage(Message m) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, m.text);
            Intent chooser = Intent.createChooser(i, "Share message");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(chooser);
        } catch (Exception ignored) {
        }
    }

    // ---- Pictures inside messages and the full screen viewer ----

    private View buildImageBlock(final String url) {
        final FrameLayout box = new FrameLayout(getContext());
        box.setBackground(rounded(solidColor(C_INPUT), dp(12), solidColor(C_STROKE), 1));
        box.setClickable(true);

        final ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        final TextView ph = new TextView(getContext());
        ph.setText("Loading picture\u2026");
        ph.setTextColor(C_MUTED);
        ph.setTextSize(11);
        ph.setGravity(Gravity.CENTER);
        ph.setPadding(dp(8), dp(8), dp(8), dp(8));
        box.addView(ph, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        box.setOnClickListener(v -> openViewer(url));

        ImageLoader.get(getContext()).load(url, dp(200), new ImageLoader.Callback() {
            @Override
            public void onLoaded(Bitmap bitmap) {
                if (bitmap == null || bitmap.isRecycled()) return;
                iv.setImageBitmap(bitmap);
                ph.setVisibility(View.GONE);
            }

            @Override
            public void onFailed() {
                ph.setText("Picture failed to load\n" + url);
                ph.setTextColor(C_FAILED);
                ph.setTextSize(10);
            }
        });
        return box;
    }

    private void openViewer(final String url) {
        closeViewer();
        final FrameLayout layer = new FrameLayout(getContext());
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);

        final ZoomImageView iv = new ZoomImageView(getContext());
        FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        ivLp.topMargin = dp(48);
        ivLp.bottomMargin = dp(48);
        layer.addView(iv, ivLp);

        final TextView status = new TextView(getContext());
        status.setText("Loading picture\u2026");
        status.setTextColor(C_TEXT);
        status.setTextSize(13);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(16), dp(16), dp(16), dp(16));
        layer.addView(status, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView close = new TextView(getContext());
        close.setText("Close");
        close.setTextColor(C_TEXT);
        close.setTextSize(14);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setPadding(dp(14), dp(8), dp(14), dp(8));
        close.setBackground(rounded(0xCC1E2731, dp(16), 0, 0));
        close.setClickable(true);
        close.setOnClickListener(v -> closeViewer());
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        closeLp.gravity = Gravity.TOP | Gravity.END;
        closeLp.setMargins(0, dp(14), dp(14), 0);
        layer.addView(close, closeLp);

        addView(layer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        viewerLayer = layer;

        int maxPx = Math.max(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        ImageLoader.get(getContext()).load(url, maxPx, new ImageLoader.Callback() {
            @Override
            public void onLoaded(Bitmap bitmap) {
                if (viewerLayer != layer) return;
                if (bitmap == null || bitmap.isRecycled()) {
                    onFailed();
                    return;
                }
                status.setVisibility(View.GONE);
                iv.setImageBitmap(bitmap);
            }

            @Override
            public void onFailed() {
                if (viewerLayer != layer) return;
                status.setText("Picture failed to load\n" + url);
                status.setTextColor(C_FAILED);
            }
        });
    }

    private void closeViewer() {
        if (viewerLayer != null) {
            removeView(viewerLayer);
            viewerLayer = null;
        }
    }

    private String attachmentLabel(Message m) {
        String what;
        if ("screen".equals(m.kind)) what = "Screen picture";
        else if ("video".equals(m.kind)) what = "Video";
        else if ("picture".equals(m.kind)) what = "Picture";
        else what = "File";
        return what + ": " + m.name + " \u00b7 " + ChatStore.prettySize(m.size)
                + " \u00b7 " + m.type + " \u00b7 Tap to open";
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private static String firstLine(String text) {
        if (text == null) return "";
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl);
    }

    private boolean isNearBottom() {
        View child = scroll.getChildAt(0);
        if (child == null || scroll.getHeight() == 0) return true;
        return (child.getBottom() - scroll.getHeight() - scroll.getScrollY()) <= dp(120);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Let the panel handle Back even before the text box is tapped, and ask for insets.
        post(this::requestFocus);
        requestApplyInsets();
    }

    /**
     * Home or Recents takes window focus away from the fully visible panel. The first focus
     * loss after the panel had focus hides it to the side tab (same as Minimize).
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            everFocused = true;
        } else if (everFocused) {
            listener.onFocusLost();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (viewerLayer != null) {
                    closeViewer();
                } else if (menuLayer != null) {
                    closeLayer();
                } else {
                    listener.onClose();
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
