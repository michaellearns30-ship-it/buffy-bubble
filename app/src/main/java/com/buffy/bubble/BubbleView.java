package com.buffy.bubble;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.DecelerateInterpolator;

/**
 * The floating chat head. When the chat panel is closed the bubble rests as a small tab
 * on the side edge. Tap the tab and it slides out as the full bubble. Drag it anywhere:
 * it snaps to the nearest side edge and becomes a side tab again when released.
 * A small red dot shows unread messages.
 */
public class BubbleView extends View {
    public interface Listener {
        void onTap();

        /** The bubble was dragged and released: the new resting spot. */
        void onMoved(int side, int centerY);
    }

    public static final int SIZE_DP = 58;
    public static final int TAB_W_DP = 30;
    public static final int SIDE_LEFT = 0;
    public static final int SIDE_RIGHT = 1;
    private static final long ANIM_MS = 190L;

    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final Listener listener;
    private final float density;
    private final int sizePx;
    private final int tabW;
    private final int touchSlop;

    private final Paint shapePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final Path shapePath = new Path();
    private final RectF glyphRect = new RectF();
    private final RectF shapeRect = new RectF();

    private boolean docked = true;
    private int side = SIDE_RIGHT;
    private int centerY = 0;
    private int badgeCount = 0;
    private ValueAnimator animator;

    private float downRawX;
    private float downRawY;
    private int startX;
    private int startY;
    private boolean dragging;
    private boolean pressed;

    public BubbleView(Context context, WindowManager wm, WindowManager.LayoutParams lp, Listener listener) {
        super(context);
        this.wm = wm;
        this.lp = lp;
        this.listener = listener;
        this.density = getResources().getDisplayMetrics().density;
        this.sizePx = dp(SIZE_DP);
        this.tabW = dp(TAB_W_DP);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        shapePaint.setShader(new LinearGradient(0, 0, sizePx, sizePx,
                0xFF4F8EF7, 0xFF2563EB, Shader.TileMode.CLAMP));
        glyphPaint.setColor(Color.WHITE);
        dotPaint.setColor(0xFF2563EB);
        badgePaint.setColor(0xFFEF4444);
        badgeTextPaint.setColor(Color.WHITE);
        badgeTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        setElevation(dp(6));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w == 0 || h == 0) return;
        shapePaint.setAlpha(pressed ? 205 : 255);
        if (docked) {
            // Small tab on the side edge, rounded on the side that faces into the screen.
            float r = Math.min(dp(15), w);
            float[] radii = side == SIDE_RIGHT
                    ? new float[]{r, r, 0, 0, 0, 0, r, r}
                    : new float[]{0, 0, r, r, r, r, 0, 0};
            shapePath.reset();
            shapeRect.set(0, 0, w, h);
            shapePath.addRoundRect(shapeRect, radii, Path.Direction.CW);
            canvas.drawPath(shapePath, shapePaint);
            drawGlyph(canvas, w / 2f, h / 2f + dp(1), dp(15), dp(11));
            drawBadge(canvas, side == SIDE_RIGHT ? dp(10) : w - dp(10), dp(11));
        } else {
            float cx = w / 2f;
            float cy = h / 2f;
            float r = w / 2f - dp(2);
            canvas.drawCircle(cx, cy, r, shapePaint);
            drawGlyph(canvas, cx, cy, w * 0.46f, h * 0.34f);
            drawBadge(canvas, w - dp(13), dp(13));
        }
    }

    private void drawGlyph(Canvas canvas, float cx, float cy, float bw, float bh) {
        float left = cx - bw / 2f;
        float top = cy - bh / 2f - bh * 0.06f;
        glyph.reset();
        glyphRect.set(left, top, left + bw, top + bh);
        float rad = bw * 0.28f;
        glyph.addRoundRect(glyphRect, rad, rad, Path.Direction.CW);
        glyph.moveTo(left + bw * 0.22f, top + bh - 1f);
        glyph.lineTo(left + bw * 0.16f, top + bh + bh * 0.42f);
        glyph.lineTo(left + bw * 0.44f, top + bh - 1f);
        glyph.close();
        canvas.drawPath(glyph, glyphPaint);
        float dotR = Math.max(dp(1.2f), bw * 0.075f);
        float dy = top + bh / 2f;
        for (int i = -1; i <= 1; i++) {
            canvas.drawCircle(cx + i * bw * 0.24f, dy, dotR, dotPaint);
        }
    }

    private void drawBadge(Canvas canvas, float cx, float cy) {
        if (badgeCount <= 0) return;
        String text = badgeCount > 99 ? "99+" : String.valueOf(badgeCount);
        float r = dp(9);
        badgeTextPaint.setTextSize(text.length() > 2 ? dp(7.5f) : dp(10));
        float tw = badgeTextPaint.measureText(text);
        float rx = Math.max(r, tw / 2f + dp(2.5f));
        shapeRect.set(cx - rx, cy - r, cx + rx, cy + r);
        canvas.drawRoundRect(shapeRect, r, r, badgePaint);
        Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(text, cx, baseline, badgeTextPaint);
    }

    public void setBadgeCount(int count) {
        int c = Math.max(0, count);
        if (c == badgeCount) return;
        badgeCount = c;
        invalidate();
    }

    public boolean isDocked() {
        return docked;
    }

    public int side() {
        return side;
    }

    public int centerY() {
        return centerY;
    }

    /**
     * Places the bubble as a side tab: the resting state. centerY is the vertical center
     * of the bubble in pixels; a value below 0 uses the default spot (upper part of screen).
     */
    public void restore(int side, int centerY) {
        cancelAnimator();
        this.side = side == SIDE_LEFT ? SIDE_LEFT : SIDE_RIGHT;
        int[] yb = yBounds();
        int minC = yb[0] + sizePx / 2;
        int maxC = yb[1] + sizePx / 2;
        int cy = centerY;
        if (cy < 0) {
            cy = Math.round(yb[0] + (yb[1] - yb[0]) * 0.24f) + sizePx / 2;
        }
        this.centerY = clamp(cy, minC, maxC);
        docked = true;
        applyDockedGeometry();
        invalidate();
    }

    /** Slides the bubble out from the side tab into the full bubble, then runs after. */
    public void expand(final Runnable after) {
        if (!docked) {
            if (after != null) after.run();
            return;
        }
        cancelAnimator();
        int sw = screenWidth();
        final int fromX = lp.x;
        final int fromW = lp.width;
        final int toX = side == SIDE_RIGHT ? sw - sizePx - dp(6) : dp(6);
        final int toW = sizePx;
        docked = false;
        if (!isAttachedToWindow()) {
            applyExpandedGeometry();
            invalidate();
            if (after != null) after.run();
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(ANIM_MS);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(anim -> {
            float t = anim.getAnimatedFraction();
            lp.x = Math.round(fromX + (toX - fromX) * t);
            lp.width = Math.max(1, Math.round(fromW + (toW - fromW) * t));
            lp.height = sizePx;
            lp.y = centerY - sizePx / 2;
            updateLayout();
            invalidate();
        });
        final ValueAnimator va = a;
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != va) return;
                animator = null;
                applyExpandedGeometry();
                invalidate();
                if (after != null) after.run();
            }
        });
        animator = a;
        a.start();
    }

    /** Slides the bubble back into its side tab (the resting state). */
    public void dock() {
        if (docked) {
            applyDockedGeometry();
            return;
        }
        cancelAnimator();
        if (!isAttachedToWindow()) {
            docked = true;
            applyDockedGeometry();
            invalidate();
            return;
        }
        final int fromX = lp.x;
        final int fromW = lp.width;
        final int toX = side == SIDE_RIGHT ? screenWidth() - tabW : 0;
        final int toW = tabW;
        docked = true;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(ANIM_MS);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(anim -> {
            float t = anim.getAnimatedFraction();
            lp.x = Math.round(fromX + (toX - fromX) * t);
            lp.width = Math.max(1, Math.round(fromW + (toW - fromW) * t));
            lp.height = sizePx;
            lp.y = centerY - sizePx / 2;
            updateLayout();
            invalidate();
        });
        final ValueAnimator va = a;
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != va) return;
                animator = null;
                applyDockedGeometry();
                invalidate();
            }
        });
        animator = a;
        a.start();
    }

    public void cancelAnimator() {
        if (animator != null) {
            ValueAnimator a = animator;
            animator = null;
            a.cancel();
        }
    }

    private void applyDockedGeometry() {
        lp.width = tabW;
        lp.height = sizePx;
        lp.x = side == SIDE_RIGHT ? screenWidth() - tabW : 0;
        lp.y = centerY - sizePx / 2;
        updateLayout();
    }

    private void applyExpandedGeometry() {
        int sw = screenWidth();
        lp.width = sizePx;
        lp.height = sizePx;
        lp.x = side == SIDE_RIGHT ? sw - sizePx - dp(6) : dp(6);
        lp.y = centerY - sizePx / 2;
        updateLayout();
    }

    private void updateLayout() {
        if (!isAttachedToWindow()) return;
        try {
            wm.updateViewLayout(this, lp);
        } catch (Exception ignored) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (animator != null && animator.isRunning()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startX = lp.x;
                startY = lp.y;
                dragging = false;
                pressed = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    float dx0 = event.getRawX() - downRawX;
                    float dy0 = event.getRawY() - downRawY;
                    if (Math.hypot(dx0, dy0) > touchSlop) {
                        dragging = true;
                        if (docked) {
                            // Pull the tab out into the full bubble under the finger.
                            docked = false;
                            lp.width = sizePx;
                            int[] xb = xBounds();
                            int[] ybFull = yBounds();
                            startX = clamp(Math.round(event.getRawX() - sizePx / 2f), xb[0], xb[1]);
                            startY = clamp(Math.round(event.getRawY() - sizePx / 2f), ybFull[0], ybFull[1]);
                            downRawX = event.getRawX();
                            downRawY = event.getRawY();
                            lp.x = startX;
                            lp.y = startY;
                            updateLayout();
                        }
                        pressed = false;
                        invalidate();
                    }
                }
                if (dragging) {
                    int[] xb = xBounds();
                    int[] yb = yBounds();
                    int nx = clamp(Math.round(startX + (event.getRawX() - downRawX)), xb[0], xb[1]);
                    int ny = clamp(Math.round(startY + (event.getRawY() - downRawY)), yb[0], yb[1]);
                    if (nx != lp.x || ny != lp.y) {
                        lp.x = nx;
                        lp.y = ny;
                        updateLayout();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                pressed = false;
                if (dragging) {
                    dragging = false;
                    finishDrag();
                } else {
                    invalidate();
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                if (dragging) {
                    dragging = false;
                    finishDrag();
                } else {
                    invalidate();
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    /** Snaps to the nearest side edge, tells the service, then docks to a side tab. */
    private void finishDrag() {
        int sw = screenWidth();
        side = (lp.x + sizePx / 2 < sw / 2) ? SIDE_LEFT : SIDE_RIGHT;
        int[] yb = yBounds();
        int minC = yb[0] + sizePx / 2;
        int maxC = yb[1] + sizePx / 2;
        centerY = clamp(lp.y + sizePx / 2, minC, maxC);
        listener.onMoved(side, centerY);
        dock();
    }

    @Override
    public boolean performClick() {
        super.performClick();
        listener.onTap();
        return true;
    }

    private int[] xBounds() {
        int edge = dp(6);
        return new int[]{edge, Math.max(edge, screenWidth() - sizePx - edge)};
    }

    private int[] yBounds() {
        int edge = dp(6);
        int top = edge;
        int bottom = screenHeight() - edge;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics m = wm.getCurrentWindowMetrics();
            WindowInsets in = m.getWindowInsets();
            android.graphics.Insets bars = in.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            top = bars.top + edge;
            bottom = m.getBounds().height() - bars.bottom - edge;
        } else {
            top = statusBarHeight() + edge;
            bottom = screenHeight() - dp(30);
        }
        int maxY = Math.max(top, bottom - sizePx);
        return new int[]{top, maxY};
    }

    private int screenWidth() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect b = wm.getCurrentWindowMetrics().getBounds();
            return b.width();
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int screenHeight() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect b = wm.getCurrentWindowMetrics().getBounds();
            return b.height();
        }
        return getResources().getDisplayMetrics().heightPixels;
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
