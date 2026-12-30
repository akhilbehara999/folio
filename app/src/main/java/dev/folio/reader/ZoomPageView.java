package dev.folio.reader;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.function.IntConsumer;

// Constructed in code. The reader toolbar exposes zoom and page turns to accessibility services.
@SuppressLint({"ViewConstructor", "ClickableViewAccessibility"})
final class ZoomPageView extends View {
    private final Drawable page;
    private final float padding;
    private final ScaleGestureDetector pinch;
    private final GestureDetector gesture;
    private final PageSwipe swipe;
    private final IntConsumer paginate;
    private final Runnable zoomChanged;
    Runnable tap;
    private float zoom = 1f;
    private boolean fitWidth;
    private float offsetX;
    private float offsetY;
    private float lastFocusX;
    private float lastFocusY;

    ZoomPageView(Context context, Drawable page, String description, IntConsumer paginate, Runnable zoomChanged) {
        super(context);
        this.page = page;
        this.paginate = paginate;
        this.zoomChanged = zoomChanged;
        float density = getResources().getDisplayMetrics().density;
        padding = density * 14;
        swipe = new PageSwipe(density);
        setContentDescription(description);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        page.setBounds(0, 0, pageWidth(), pageHeight());
        page.setCallback(this);

        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                lastFocusX = detector.getFocusX();
                lastFocusY = detector.getFocusY();
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                if (!Float.isFinite(factor) || factor <= 0) return false;
                float focusX = detector.getFocusX();
                float focusY = detector.getFocusY();
                offsetX += focusX - lastFocusX;
                offsetY += focusY - lastFocusY;
                applyZoom(zoom * factor, focusX, focusY);
                lastFocusX = focusX;
                lastFocusY = focusY;
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gesture = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent event) { if(tap!=null) tap.run(); return true; }
            @Override public boolean onDoubleTap(MotionEvent event) {
                applyZoom(zoom > 1.01f ? 1f : 2f, event.getX(), event.getY());
                return true;
            }

            @Override public boolean onScroll(MotionEvent first, MotionEvent current, float dx, float dy) {
                if ((zoom > 1f || fitWidth) && !pinch.isInProgress() && current.getPointerCount() == 1) {
                    offsetX -= dx;
                    offsetY -= dy;
                    constrain();
                    invalidate();
                }
                return true;
            }
        });
        gesture.setIsLongpressEnabled(false);
    }

    float zoom() {
        return zoom;
    }

    void setFitWidth(boolean fitWidth) {
        this.fitWidth = fitWidth;
        zoom = 1f;
        offsetX = 0f;
        offsetY = fitWidth ? Math.max(0f, (pageHeight() * fit() - getHeight()) / 2f) : 0f;
        invalidate();
        zoomChanged.run();
    }

    void zoomBy(float factor) {
        applyZoom(zoom * factor, getWidth() / 2f, getHeight() / 2f);
    }

    private void applyZoom(float requested, float focusX, float focusY) {
        float next = Math.max(1f, Math.min(4f, requested));
        float ratio = next / zoom;
        float anchorX = focusX - getWidth() / 2f;
        float anchorY = focusY - getHeight() / 2f;
        offsetX = anchorX - (anchorX - offsetX) * ratio;
        offsetY = anchorY - (anchorY - offsetY) * ratio;
        zoom = next;
        constrain();
        invalidate();
        zoomChanged.run();
    }

    private void constrain() {
        float scale = fit() * zoom;
        float boundX = Math.max(0, (pageWidth() * scale - getWidth()) / 2f);
        float boundY = Math.max(0, (pageHeight() * scale - getHeight()) / 2f);
        offsetX = Math.max(-boundX, Math.min(boundX, offsetX));
        offsetY = Math.max(-boundY, Math.min(boundY, offsetY));
    }

    private float fit() {
        float widthScale = Math.max(1f, getWidth() - padding * 2) / pageWidth();
        return fitWidth ? widthScale : Math.min(widthScale,
                Math.max(1f, getHeight() - padding * 2) / pageHeight());
    }

    private int pageWidth() {
        return Math.max(1, page.getIntrinsicWidth());
    }

    private int pageHeight() {
        return Math.max(1, page.getIntrinsicHeight());
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = fit() * zoom;
        float left = (getWidth() - pageWidth() * scale) / 2f + offsetX;
        float top = (getHeight() - pageHeight() * scale) / 2f + offsetY;
        int save = canvas.save();
        canvas.translate(left, top);
        canvas.scale(scale, scale);
        page.draw(canvas);
        canvas.restoreToCount(save);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int direction = swipe.track(event, zoom < 1.01f);
        pinch.onTouchEvent(event);
        gesture.onTouchEvent(event);
        if (direction != 0) paginate.accept(direction);
        return true;
    }

    @Override protected boolean verifyDrawable(Drawable candidate) {
        return candidate == page || super.verifyDrawable(candidate);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        page.setCallback(this);
        if (page instanceof Animatable animation) animation.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (page instanceof Animatable animation) animation.stop();
        page.setCallback(null);
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (fitWidth && oldw == 0) {
            offsetY = Math.max(0f, (pageHeight() * fit() - h) / 2f);
        }
        constrain();
    }
}
