package studio.deepsink.study;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.animation.PathInterpolator;

final class ReadAloudIcon extends Drawable {
    private static final PathInterpolator TIMING = new PathInterpolator(.5f, 0, 0, 1);
    private final Drawable speaker;
    private final Paint slash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint erase = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ColorStateList tint;
    private int ink;
    private float trimEnd = 1;
    private boolean muted = true;
    private ValueAnimator animation;

    ReadAloudIcon(Context context) {
        speaker = context.getDrawable(R.drawable.ds_read_aloud).mutate();
        speaker.setBounds(0, 0, 25, 24);
        ink = Ui.colors(context).ink;
        speaker.setTint(ink);
        slash.setColor(ink);
        slash.setStrokeWidth(1.8f);
        erase.setStrokeWidth(3.2f);
        erase.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    boolean toggleMuted() {
        muted = !muted;
        if (animation != null) animation.cancel();
        animation = ValueAnimator.ofFloat(trimEnd, muted ? 1 : 0);
        animation.setDuration(400);
        animation.setInterpolator(TIMING);
        animation.addUpdateListener(value -> {
            trimEnd = (float) value.getAnimatedValue();
            invalidateSelf();
        });
        animation.start();
        return muted;
    }

    boolean isMuted() { return muted; }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 25f, bounds.height() / 24f);
        if (trimEnd > 0) {
            // The visible line and its offset matte share the moving endpoint.
            int layer = canvas.saveLayer(0, 0, 25, 24, null);
            speaker.draw(canvas);
            canvas.drawLine(3.3f, 2.92f,
                    3.3f + 17.15f * trimEnd, 2.92f + 17.15f * trimEnd, erase);
            canvas.drawLine(2.23f, 4.01f,
                    2.23f + 17.15f * trimEnd, 4.01f + 17.11f * trimEnd, slash);
            canvas.restoreToCount(layer);
        } else {
            speaker.draw(canvas);
        }
        canvas.restore();
    }

    @Override public int getIntrinsicWidth() { return speaker.getIntrinsicWidth(); }
    @Override public int getIntrinsicHeight() { return speaker.getIntrinsicHeight(); }
    @Override public boolean isStateful() { return tint != null && tint.isStateful(); }

    @Override public void setTintList(ColorStateList tint) {
        this.tint = tint;
        onStateChange(getState());
    }

    @Override protected boolean onStateChange(int[] state) {
        if (tint == null) return false;
        int next = tint.getColorForState(state, tint.getDefaultColor());
        if (next == ink) return false;
        ink = next;
        speaker.setTint(next);
        slash.setColor(next);
        invalidateSelf();
        return true;
    }

    @Override public void setAlpha(int alpha) {
        speaker.setAlpha(alpha);
        slash.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        speaker.setColorFilter(filter);
        slash.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    @Override public void jumpToCurrentState() {
        if (animation != null) animation.end();
    }
}
