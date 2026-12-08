package studio.deepsink.study;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

final class SoftOutlineShadow {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final float density;

    SoftOutlineShadow(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Ui.colors(context).milk ? 0xff211e12 : 0xff171c32);
        paint.setStrokeWidth(density);
    }

    void draw(Canvas canvas, float left, float top, float right, float bottom, float radius,
              int spreadDp, float offsetDp, float progress) {
        if (right <= left || bottom <= top || progress <= 0) return;
        float offset = offsetDp * density;
        for (int band = spreadDp; band > 0; band--) {
            float fraction = (band - .5f) / spreadDp;
            int alpha = Math.round(13 * progress * (1 - fraction) * (1 - fraction));
            if (alpha == 0) continue;
            float spread = (band - .5f) * density;
            paint.setAlpha(alpha);
            bounds.set(left - spread, top + offset - spread, right + spread, bottom + offset + spread);
            canvas.drawRoundRect(bounds, radius + spread, radius + spread, paint);
        }
    }
}
