package studio.deepsink.study;

import android.content.Context;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

/** Fits a photo to a viewport and keeps zooming and dragging inside its useful bounds. */
final class PhotoZoom {
    private static final float MAX_ZOOM = 5f;
    private final RectF area = new RectF();
    private final RectF image = new RectF();
    private final RectF coverage = new RectF();
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;
    private final Runnable redraw;
    private final boolean fill;
    private float baseWidth, baseHeight;
    private float zoom = 1f;
    private float panX, panY;

    PhotoZoom(Context context, boolean fill, Runnable redraw) {
        this.fill = fill;
        this.redraw = redraw;
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onScroll(MotionEvent start, MotionEvent event, float dx, float dy) {
                if (!pinch.isInProgress() && event.getPointerCount() == 1) {
                    panX -= dx;
                    panY -= dy;
                    update();
                    redraw.run();
                }
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent event) {
                zoomBy((zoom > 1.01f ? 1f : 2.4f) / zoom, event.getX(), event.getY());
                return true;
            }
        });
    }

    void layout(RectF viewport, int width, int height) {
        area.set(viewport);
        float horizontal = area.width() / width;
        float vertical = area.height() / height;
        float base = fill ? Math.max(horizontal, vertical) : Math.min(horizontal, vertical);
        baseWidth = base * width;
        baseHeight = base * height;
        update();
    }

    RectF image() { return image; }

    float scale() { return zoom; }

    void reset() {
        zoom = 1;
        panX = panY = 0;
        update();
    }

    void cover(RectF bounds) {
        if (bounds == null) coverage.setEmpty();
        else coverage.set(bounds);
        update();
    }

    void moveBy(float dx, float dy) {
        panX += dx;
        panY += dy;
        update();
        redraw.run();
    }

    boolean touch(MotionEvent event) {
        pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    void zoomBy(float multiplier, float focusX, float focusY) {
        float minimum = coverage.isEmpty() ? 1f : Math.max(1f,
                Math.max(coverage.width() / baseWidth, coverage.height() / baseHeight));
        float next = Math.max(minimum, Math.min(MAX_ZOOM, zoom * multiplier));
        float ratio = next / zoom;
        panX = (area.centerX() + panX - focusX) * ratio + focusX - area.centerX();
        panY = (area.centerY() + panY - focusY) * ratio + focusY - area.centerY();
        zoom = next;
        update();
        redraw.run();
    }

    private void update() {
        float width = baseWidth * zoom;
        float height = baseHeight * zoom;
        if (!coverage.isEmpty()) {
            float centerX = limit(area.centerX() + panX, coverage.right - width / 2, coverage.left + width / 2);
            float centerY = limit(area.centerY() + panY, coverage.bottom - height / 2, coverage.top + height / 2);
            panX = centerX - area.centerX();
            panY = centerY - area.centerY();
            image.set(centerX - width / 2, centerY - height / 2, centerX + width / 2, centerY + height / 2);
            return;
        }
        float xLimit = Math.max(0, (width - area.width()) / 2);
        float yLimit = Math.max(0, (height - area.height()) / 2);
        panX = Math.max(-xLimit, Math.min(xLimit, panX));
        panY = Math.max(-yLimit, Math.min(yLimit, panY));
        float left = area.centerX() + panX - width / 2;
        float top = area.centerY() + panY - height / 2;
        image.set(left, top, left + width, top + height);
    }

    private static float limit(float value, float minimum, float maximum) {
        if (minimum > maximum) return (minimum + maximum) / 2;
        return Math.max(minimum, Math.min(maximum, value));
    }
}
