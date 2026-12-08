package studio.deepsink.study;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Stores strokes in photo coordinates so they stay in place as the viewport resizes. */
final class PhotoMarkupView extends View {
    record Stroke(Path path, float width) {}
    record Draft(Bitmap photo, List<Stroke> strokes, List<Stroke> undone) {}
    record Snapshot(Bitmap photo, List<Stroke> strokes, int ink) {
        Bitmap flatten() {
            if (strokes.isEmpty()) return photo;
            Bitmap result = photo.copy(Bitmap.Config.ARGB_8888, true);
            if (result == null) throw new IllegalStateException("Cannot copy photo");
            drawStrokes(new Canvas(result), strokes, strokePaint(ink));
            return result;
        }
    }

    private final RectF imageBounds = new RectF();
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint inkPaint;
    private final Runnable onHistoryChanged;
    private final List<Stroke> strokes = new ArrayList<>(), undone = new ArrayList<>();
    private Bitmap photo;
    private Stroke active;
    private int pointerId = -1;
    private float imageScale, lastX, lastY;

    PhotoMarkupView(Context context, int ink, Runnable onHistoryChanged) {
        super(context);
        inkPaint = strokePaint(ink);
        this.onHistoryChanged = onHistoryChanged;
        setContentDescription(AppLanguage.text("照片，可以拖动手指圈画"));
    }

    private static Paint strokePaint(int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        return paint;
    }

    void setPhoto(Bitmap bitmap) { restore(new Draft(bitmap, Collections.emptyList(), Collections.emptyList())); }

    Draft draft() { return new Draft(photo, new ArrayList<>(strokes), new ArrayList<>(undone)); }

    void restore(Draft draft) {
        photo = draft.photo();
        active = null;
        pointerId = -1;
        strokes.clear();
        strokes.addAll(draft.strokes());
        undone.clear();
        undone.addAll(draft.undone());
        fitPhoto(getWidth(), getHeight());
        historyChanged();
    }

    Snapshot snapshot() { return new Snapshot(photo, new ArrayList<>(strokes), inkPaint.getColor()); }

    RectF imageBoundsOnScreen() {
        RectF bounds = new RectF(imageBounds);
        if (!bounds.isEmpty()) {
            int[] location = new int[2];
            getLocationOnScreen(location);
            bounds.offset(location[0], location[1]);
        }
        return bounds;
    }

    boolean canUndo() { return !strokes.isEmpty(); }
    boolean canRedo() { return !undone.isEmpty(); }

    void undo() {
        if (!canUndo()) return;
        undone.add(strokes.remove(strokes.size() - 1));
        historyChanged();
    }

    void redo() {
        if (!canRedo()) return;
        strokes.add(undone.remove(undone.size() - 1));
        historyChanged();
    }

    private void historyChanged() {
        invalidate();
        onHistoryChanged.run();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        fitPhoto(width, height);
    }

    private void fitPhoto(int width, int height) {
        imageBounds.setEmpty();
        if (photo == null || width == 0 || height == 0) return;
        imageScale = Math.min((float) width / photo.getWidth(), (float) height / photo.getHeight());
        float insetX = (width - photo.getWidth() * imageScale) / 2;
        float insetY = (height - photo.getHeight() * imageScale) / 2;
        imageBounds.set(insetX, insetY, width - insetX, height - insetY);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (imageBounds.isEmpty()) return;
        canvas.drawBitmap(photo, null, imageBounds, imagePaint);
        canvas.save();
        canvas.clipRect(imageBounds);
        canvas.translate(imageBounds.left, imageBounds.top);
        canvas.scale(imageScale, imageScale);
        drawStrokes(canvas, strokes, inkPaint);
        if (active != null) drawStroke(canvas, active, inkPaint);
        canvas.restore();
    }

    private static void drawStrokes(Canvas canvas, List<Stroke> strokes, Paint paint) {
        for (Stroke stroke : strokes) drawStroke(canvas, stroke, paint);
    }

    private static void drawStroke(Canvas canvas, Stroke stroke, Paint paint) {
        paint.setStrokeWidth(stroke.width());
        canvas.drawPath(stroke.path(), paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (imageBounds.isEmpty()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!imageBounds.contains(event.getX(), event.getY())) return false;
            lastX = photoX(event.getX());
            lastY = photoY(event.getY());
            Path path = new Path();
            path.moveTo(lastX, lastY);
            active = new Stroke(path, Ui.dp(getContext(), 3.5f) / imageScale);
            pointerId = event.getPointerId(0);
            return true;
        }
        if (active == null) return true;
        int index = event.findPointerIndex(pointerId);
        if (action == MotionEvent.ACTION_CANCEL || index < 0) {
            active = null;
            pointerId = -1;
        } else if (action == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < event.getHistorySize(); i++) {
                extend(event.getHistoricalX(index, i), event.getHistoricalY(index, i));
            }
            extend(event.getX(index), event.getY(index));
        } else if (action == MotionEvent.ACTION_UP
                || (action == MotionEvent.ACTION_POINTER_UP && index == event.getActionIndex())) {
            extend(event.getX(index), event.getY(index));
            active.path().lineTo(lastX, lastY);
            strokes.add(active);
            undone.clear();
            active = null;
            pointerId = -1;
            historyChanged();
        }
        invalidate();
        return true;
    }

    private void extend(float x, float y) {
        float nextX = photoX(x);
        float nextY = photoY(y);
        active.path().quadTo(lastX, lastY, (lastX + nextX) / 2, (lastY + nextY) / 2);
        lastX = nextX;
        lastY = nextY;
    }

    private float photoX(float x) {
        return (Math.max(imageBounds.left, Math.min(x, imageBounds.right)) - imageBounds.left) / imageScale;
    }

    private float photoY(float y) {
        return (Math.max(imageBounds.top, Math.min(y, imageBounds.bottom)) - imageBounds.top) / imageScale;
    }
}
