package studio.deepsink.study;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SweepGradient;
import android.os.Build;
import android.os.SystemClock;
import android.widget.ImageButton;

import static studio.deepsink.study.Ui.*;

final class ReplyJumpButton extends ImageButton {
    private static final float ROTATION_MILLIS = 1180f;
    private final Colors skin;
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chevron = new Path();
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final boolean animateRing;
    private boolean generating;
    private long changedAt;
    private long rotationStarted;
    private float restingAngle;

    ReplyJumpButton(Context context) {
        super(context);
        skin = colors(context);
        density = context.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setPadding(0, 0, 0, 0);
        setBackground(round(context, skin.card, 18, skin.border));
        setElevation(dp(context, 2));
        setContentDescription(AppLanguage.text("回到底部"));
        arrow.setStyle(Paint.Style.STROKE);
        arrow.setStrokeWidth(density * 1.8f);
        arrow.setStrokeCap(Paint.Cap.ROUND);
        arrow.setStrokeJoin(Paint.Join.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(density * 1.4f);
        animateRing = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }

    void setGenerating(boolean value) {
        if (generating == value) return;
        long now = SystemClock.uptimeMillis();
        if (value) rotationStarted = now;
        else restingAngle = angleAt(now);
        generating = value;
        changedAt = now;
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        float x = width / 2f, y = height / 2f;
        chevron.reset();
        chevron.moveTo(x - 5.25f * density, y - 2.625f * density);
        chevron.lineTo(x, y + 2.625f * density);
        chevron.lineTo(x + 5.25f * density, y - 2.625f * density);
        int blue = skin.accent;
        ring.setShader(new SweepGradient(x, y,
                new int[]{0, 0, blue & 0x2bffffff, blue & 0x99ffffff, blue, 0},
                new float[]{0f, .097f, .264f, .68f, .93f, 1f}));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        arrow.setColor(isPressed() ? skin.hint : skin.ink);
        canvas.drawPath(chevron, arrow);
        if (changedAt == 0) return;
        long now = SystemClock.uptimeMillis();
        float progress = animateRing ? Math.min(1f, (now - changedAt) / 180f) : 1f;
        float opacity = generating ? progress : 1f - progress;
        if (opacity > 0) {
            float angle = generating ? angleAt(now) : restingAngle;
            float x = getWidth() / 2f, y = getHeight() / 2f;
            ring.setAlpha(Math.round(255 * opacity));
            canvas.save();
            canvas.rotate(angle, x, y);
            canvas.drawCircle(x, y, Math.min(x, y) - ring.getStrokeWidth() / 2f, ring);
            canvas.restore();
        }
        if (animateRing && (generating || progress < 1f)) postInvalidateOnAnimation();
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    private float angleAt(long now) {
        return animateRing ? (now - rotationStarted) % ROTATION_MILLIS * 360f / ROTATION_MILLIS : -20f;
    }
}
