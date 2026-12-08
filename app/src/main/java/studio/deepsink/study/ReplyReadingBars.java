package studio.deepsink.study;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;

final class ReplyReadingBars extends Drawable {
    private static final int BAR_COUNT = 4;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;
    private final int waitingColor;
    private final int playingColor;
    private final ValueAnimator animator = ValueAnimator.ofFloat(0, (float) (2 * Math.PI));
    private boolean playing;
    private float phase;
    private int alpha = 255;

    ReplyReadingBars(int size, int waitingColor, int playingColor) {
        this.size = size;
        this.waitingColor = waitingColor;
        this.playingColor = playingColor;
        animator.setDuration(740);
        animator.setInterpolator(input -> input);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.addUpdateListener(animation -> {
            phase = (float) animation.getAnimatedValue();
            invalidateSelf();
        });
    }

    void start() {
        playing = true;
        if (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()) animator.start();
        invalidateSelf();
    }

    void stop() {
        animator.cancel();
    }

    @Override public void draw(Canvas canvas) {
        float unit = Math.min(getBounds().width(), getBounds().height()) / 20f;
        float centerY = getBounds().exactCenterY();
        float width = 2.3f * unit;
        int color = playing ? playingColor : waitingColor;
        paint.setColor(color);
        paint.setAlpha(Color.alpha(color) * alpha / 255);
        for (int index = 0; index < BAR_COUNT; index++) {
            float centerX = getBounds().exactCenterX() + (index - 1.5f) * 4.5f * unit;
            float height = playing ? 9f + 5f * (float) Math.sin(phase - index * 1.2f) : 4f;
            float halfHeight = height * unit / 2f;
            canvas.drawRoundRect(centerX - width / 2f, centerY - halfHeight,
                    centerX + width / 2f, centerY + halfHeight, width / 2f, width / 2f, paint);
        }
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
