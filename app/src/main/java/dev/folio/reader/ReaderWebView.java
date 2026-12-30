package dev.folio.reader;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.webkit.WebView;

import java.util.function.IntConsumer;

// Constructed in code. All non-page-turn touches go to WebView for links and selection.
@SuppressLint({"ViewConstructor", "ClickableViewAccessibility"})
final class ReaderWebView extends WebView {
    private final PageSwipe swipe;
    private final IntConsumer paginate;
    private final Runnable zoomChanged;
    private final float baseline;
    private float currentScale;
    Runnable onTap;
    private final android.view.GestureDetector taps;

    @SuppressLint("SetJavaScriptEnabled")
    ReaderWebView(Context context, boolean scripting, IntConsumer paginate, Runnable zoomChanged) {
        super(context);
        taps = new android.view.GestureDetector(context, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                if (onTap != null) onTap.run();
                return true;
            }
        });
        this.paginate = paginate;
        this.zoomChanged = zoomChanged;
        baseline = getResources().getDisplayMetrics().density;
        currentScale = baseline;
        swipe = new PageSwipe(baseline);
        setOverScrollMode(OVER_SCROLL_NEVER);
        getSettings().setBlockNetworkLoads(true);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);
        getSettings().setJavaScriptEnabled(scripting);
        getSettings().setUseWideViewPort(true);
        getSettings().setBuiltInZoomControls(true);
        getSettings().setDisplayZoomControls(false);
    }

    void updateScale(float scale) {
        currentScale = scale;
        zoomChanged.run();
    }

    float zoom() {
        return currentScale / baseline;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (onTap != null) taps.onTouchEvent(event);
        if(paginate==null)return super.onTouchEvent(event);
        boolean fitted = zoom() < 1.02f && !canScrollHorizontally(-1) && !canScrollHorizontally(1);
        int direction = swipe.track(event, fitted);
        if (direction == 0) return super.onTouchEvent(event);
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(cancel);
        cancel.recycle();
        paginate.accept(direction);
        return true;
    }
}
