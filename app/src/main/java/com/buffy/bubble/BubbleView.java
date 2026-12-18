package com.buffy.bubble;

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
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

/** The small draggable chat head. Draws itself and moves its own overlay window. */
public class BubbleView extends View {
    public interface Listener {
        void onTap();

        void onMoved(int x, int y);
    }

    public static final int SIZE_DP = 58;

    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final Listener listener;
    private final float density;
    private final int sizePx;
    private final int touchSlop;

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final RectF glyphRect = new RectF();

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
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        circlePaint.setShader(new LinearGradient(0, 0, sizePx, sizePx,
                0xFF4F8EF7, 0xFF2563EB, Shader.TileMode.CLAMP));
        glyphPaint.setColor(Color.WHITE);
        dotPaint.setColor(0xFF2563EB);
        setElevation(dp(6));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w == 0 || h == 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float r = w / 2f - dp(2);

        circlePaint.setAlpha(pressed ? 205 : 255);
        canvas.drawCircle(cx, cy, r, circlePaint);

        // White chat bubble shape with a small tail.
        float bw = w * 0.46f;
        float bh = h * 0.34f;
        float left = cx - bw / 2f;
        float top = cy - bh / 2f - h * 0.03f;
        glyph.reset();
        glyphRect.set(left, top, left + bw, top + bh);
        float rad = bw * 0.28f;
        glyph.addRoundRect(glyphRect, rad, rad, Path.Direction.CW);
        glyph.moveTo(left + bw * 0.22f, top + bh - 1f);
        glyph.lineTo(left + bw * 0.16f, top + bh + bh * 0.42f);
        glyph.lineTo(left + bw * 0.44f, top + bh - 1f);
        glyph.close();
        canvas.drawPath(glyph, glyphPaint);

        // Three small dots inside the chat shape.
        float dotR = bw * 0.075f;
        float dy = top + bh / 2f;
        for (int i = -1; i <= 1; i++) {
            canvas.drawCircle(cx + i * bw * 0.24f, dy, dotR, dotPaint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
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
                        wm.updateViewLayout(this, lp);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                pressed = false;
                invalidate();
                if (dragging) {
                    snapToEdge();
                } else {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                dragging = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        listener.onTap();
        return true;
    }

    /** Keeps a restored position inside the screen. */
    public void clampPosition() {
        int[] xb = xBounds();
        int[] yb = yBounds();
        int nx = clamp(lp.x, xb[0], xb[1]);
        int ny = clamp(lp.y, yb[0], yb[1]);
        if (nx != lp.x || ny != lp.y) {
            lp.x = nx;
            lp.y = ny;
            wm.updateViewLayout(this, lp);
        }
    }

    private void snapToEdge() {
        int[] xb = xBounds();
        int screenW = screenWidth();
        int target = (lp.x + sizePx / 2 < screenW / 2) ? xb[0] : xb[1];
        if (target != lp.x) {
            lp.x = target;
            wm.updateViewLayout(this, lp);
        }
        listener.onMoved(lp.x, lp.y);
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
