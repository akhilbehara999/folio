package dev.folio.reader;

import android.view.MotionEvent;

final class PageSwipe {
    private final float density;
    private float downX;
    private float downY;
    private boolean possible;
    private boolean horizontal;

    PageSwipe(float density) {
        this.density = density;
    }

    int track(MotionEvent event, boolean fitted) {
        float dx = event.getX() - downX;
        float dy = event.getY() - downY;
        float x = Math.abs(dx);
        float y = Math.abs(dy);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                possible = fitted;
                horizontal = false;
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> possible = false;
            case MotionEvent.ACTION_MOVE -> {
                if (!fitted) possible = false;
                if (possible && !horizontal) {
                    if (y > 15 * density && y >= x) possible = false;
                    else if (x > 15 * density && x > y * 1.35f) horizontal = true;
                }
            }
            case MotionEvent.ACTION_UP -> {
                boolean eligible = possible && fitted;
                possible = false;
                long duration = event.getEventTime() - event.getDownTime();
                float minimum = (duration <= 230 ? 30 : 53) * density;
                if (eligible && x >= minimum && x > y * 1.4f) return dx < 0 ? 1 : -1;
            }
            default -> { }
        }
        return 0;
    }
}
