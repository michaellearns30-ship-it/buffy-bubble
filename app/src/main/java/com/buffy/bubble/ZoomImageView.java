package com.buffy.bubble;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/**
 * Full screen picture view with pinch zoom, double-tap zoom and drag when zoomed.
 * The picture starts fitted inside the view.
 */
public class ZoomImageView extends ImageView {
    private static final float MAX_ZOOM = 6f;

    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private float baseScale = 1f;
    private float baseTx = 0f;
    private float baseTy = 0f;
    private float totalScale = 1f;
    private float totalTx = 0f;
    private float totalTy = 0f;
    private float lastX;
    private float lastY;
    private boolean dragging;

    public ZoomImageView(Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                        return true;
                    }
                });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (totalScale > baseScale * 1.2f) {
                    resetZoom();
                } else {
                    zoomTo(baseScale * 2.5f, e.getX(), e.getY());
                }
                return true;
            }
        });
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        computeBase();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeBase();
    }

    /** Fits the picture inside the view and clears any zoom. */
    public void resetZoom() {
        totalScale = baseScale;
        totalTx = baseTx;
        totalTy = baseTy;
        apply();
    }

    private void computeBase() {
        Drawable d = getDrawable();
        int vw = getWidth();
        int vh = getHeight();
        if (d == null || vw == 0 || vh == 0) return;
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;
        baseScale = Math.min(vw / (float) dw, vh / (float) dh);
        baseTx = (vw - dw * baseScale) / 2f;
        baseTy = (vh - dh * baseScale) / 2f;
        resetZoom();
    }

    private void zoomBy(float factor, float fx, float fy) {
        zoomTo(totalScale * factor, fx, fy);
    }

    private void zoomTo(float wanted, float fx, float fy) {
        if (baseScale <= 0f) return;
        float next = Math.max(baseScale, Math.min(baseScale * MAX_ZOOM, wanted));
        float f = next / totalScale;
        if (f == 1f) return;
        totalTx = fx - (fx - totalTx) * f;
        totalTy = fy - (fy - totalTy) * f;
        totalScale = next;
        clampTranslation();
        apply();
    }

    private void clampTranslation() {
        Drawable d = getDrawable();
        if (d == null) return;
        int vw = getWidth();
        int vh = getHeight();
        float w = d.getIntrinsicWidth() * totalScale;
        float h = d.getIntrinsicHeight() * totalScale;
        if (w <= vw) {
            totalTx = (vw - w) / 2f;
        } else {
            totalTx = Math.max(vw - w, Math.min(0f, totalTx));
        }
        if (h <= vh) {
            totalTy = (vh - h) / 2f;
        } else {
            totalTy = Math.max(vh - h, Math.min(0f, totalTy));
        }
    }

    private void apply() {
        matrix.reset();
        matrix.postScale(totalScale, totalScale);
        matrix.postTranslate(totalTx, totalTy);
        setImageMatrix(matrix);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                dragging = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging && !scaleDetector.isInProgress() && event.getPointerCount() == 1
                        && totalScale > baseScale * 1.01f) {
                    float x = event.getX();
                    float y = event.getY();
                    totalTx += x - lastX;
                    totalTy += y - lastY;
                    lastX = x;
                    lastY = y;
                    clampTranslation();
                    apply();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return true;
        }
    }
}
