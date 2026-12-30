package dev.folio.reader;

import android.view.MotionEvent;

final class PageSwipe {
    private final float threshold;
    private float downX;
    private float downY;
    private boolean possible;

    PageSwipe(float density) {
        threshold = 58 * density;
    }

    int track(MotionEvent event, boolean fitted) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                possible = fitted;
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> possible = false;
            case MotionEvent.ACTION_UP -> {
                boolean eligible = possible && fitted;
                possible = false;
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (eligible && Math.abs(dx) >= threshold && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    return dx < 0 ? 1 : -1;
                }
            }
            default -> { }
        }
        return 0;
    }
}
