package com.buffy.bubble;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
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
    }

    private static final int C_MIKE = 0xFF2563EB;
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
    private final int topInsetPx;
    private final List<TextView> chips = new ArrayList<>();
    private LinearLayout opacityRow;
    private TextView opacityLabel;
    private SeekBar opacitySeek;
    private int opacity;
    private boolean everFocused;

    public ChatPanel(Context context, Listener listener, int statusBarHeightPx, int opacityPercent,
                     String draft) {
        super(context);
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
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

        // Header: title, then Screenshot, Minimize and Close.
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

        // Plain note about limits and screen share.
        TextView note = new TextView(context);
        note.setText("Files up to 50 MB. Storage 1 GB total. Screen sends still pictures; Buffy is not watching live.");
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

        TextView send = new TextView(context);
        send.setText("Send");
        send.setTextColor(0xFFFFFFFF);
        send.setTextSize(15);
        send.setTypeface(Typeface.DEFAULT_BOLD);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rounded(solidColor(C_MIKE), dp(20), 0, 0));
        send.setPadding(dp(18), dp(10), dp(18), dp(10));
        send.setClickable(true);
        send.setOnClickListener(v -> submit());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sendLp.leftMargin = dp(8);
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
     * Keyboard inset arrives here when the IME opens or closes. The card bottom margin grows
     * by the keyboard height, so the panel and the text box sit above the keyboard.
     */
    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        int imeBottom;
        if (Build.VERSION.SDK_INT >= 30) {
            imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
        } else {
            imeBottom = Math.max(0, insets.getSystemWindowInsetBottom() - insets.getStableInsetBottom());
        }
        applyImeInset(imeBottom);
        return insets;
    }

    /** Lifts the card above the keyboard. Runs on the UI thread. */
    void applyImeInset(int imeBottomPx) {
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int newBottom = KeyboardLift.bottomMargin(
                baseBottomMargin, imeBottomPx, screenHeight, topInsetPx, dp(220));
        if (newBottom == cardLp.bottomMargin) return;
        cardLp.bottomMargin = newBottom;
        card.setLayoutParams(cardLp);
        if (imeBottomPx > 0) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void submit() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        input.setText("");
        listener.onSend(text);
    }

    /** Rebuilds the bubbles. Runs on the UI thread. */
    public void render(List<Message> messages, Set<String> failedKeys, Set<String> pendingKeys,
                       Map<String, Integer> progress, boolean scrollToBottom) {
        boolean stick = scrollToBottom || isNearBottom();
        list.removeAllViews();

        if (messages == null || messages.isEmpty()) {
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
            for (Message m : messages) {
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
        // Let the panel handle Back even before the text box is tapped, and ask for IME insets.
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
                listener.onClose();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
