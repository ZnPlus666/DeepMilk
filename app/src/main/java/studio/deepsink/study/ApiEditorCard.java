package studio.deepsink.study;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.LinearLayout;

import static studio.deepsink.study.Ui.*;

/** Joined tab/content outline, painted above children so their backgrounds cannot hide it. */
final class ApiEditorCard extends LinearLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path joined = new Path(), inactive = new Path(), childClip = new Path();
    private final Colors skin;
    private final float radius, stroke, tabHeight;
    private boolean responseSelected;

    ApiEditorCard(Context context) {
        super(context);
        skin = colors(context);
        radius = dp(context, 14);
        stroke = dp(context, 1);
        tabHeight = dp(context, 40);
        setOrientation(VERTICAL);
        setBackground(round(context, skin.subtle, 14, 0));
        setWillNotDraw(false);
    }

    void setResponseSelected(boolean selected) {
        responseSelected = selected;
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        float left = stroke / 2, top = stroke / 2, right = width - stroke / 2;
        float bottom = height - stroke / 2, middle = width / 2f;
        float r = Math.min(radius, Math.min((right - left) / 4, tabHeight / 2));
        childClip.reset();
        childClip.addRoundRect(0, 0, width, height, r, r, Path.Direction.CW);
        joined.reset();
        joined.moveTo(left + r, top);
        joined.lineTo(middle - r, top);
        joined.quadTo(middle, top, middle, top + r);
        joined.lineTo(middle, tabHeight - r);
        joined.quadTo(middle, tabHeight, middle + r, tabHeight);
        joined.lineTo(right, tabHeight);
        joined.lineTo(right, bottom - r);
        joined.quadTo(right, bottom, right - r, bottom);
        joined.lineTo(left + r, bottom);
        joined.quadTo(left, bottom, left, bottom - r);
        joined.lineTo(left, top + r);
        joined.quadTo(left, top, left + r, top);
        joined.close();

        inactive.reset();
        inactive.moveTo(middle + r, top);
        inactive.lineTo(right - r, top);
        inactive.quadTo(right, top, right, top + r);
        inactive.lineTo(right, tabHeight);
        inactive.lineTo(middle + r, tabHeight);
        inactive.quadTo(middle, tabHeight, middle, tabHeight - r);
        inactive.lineTo(middle, top + r);
        inactive.quadTo(middle, top, middle + r, top);
        inactive.close();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int saved = canvas.save();
        if (responseSelected) canvas.scale(-1, 1, getWidth() / 2f, 0);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(skin.subtle);
        canvas.drawPath(inactive, paint);
        paint.setColor(skin.card);
        canvas.drawPath(joined, paint);
        canvas.restoreToCount(saved);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int childSave = canvas.save();
        canvas.clipPath(childClip);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(childSave);
        int saved = canvas.save();
        if (responseSelected) canvas.scale(-1, 1, getWidth() / 2f, 0);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(skin.border);
        canvas.drawPath(inactive, paint);
        canvas.drawPath(joined, paint);
        canvas.restoreToCount(saved);
    }
}
