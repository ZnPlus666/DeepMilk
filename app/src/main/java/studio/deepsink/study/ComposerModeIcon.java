package studio.deepsink.study;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

final class ComposerModeIcon extends Drawable {
    // The 16×16 paths, keyframe times and easings are from the APK's think and globe animations.
    private static final PathInterpolator CONTRACT = new PathInterpolator(.58f, 1, 1, 1);
    private static final PathInterpolator EXPAND = new PathInterpolator(.58f, 1, .42f, 0);
    private static final int[] GLOBE_FRAMES = {0, 3, 5, 8, 10, 13, 15, 17, 19, 22, 24, 27, 29};
    private static final float[][] MERIDIANS = {
            {1.1504f, 1.1504f, 1.1519f, 1.1676f, 1.2469f, 1.5161f, 2.223f, 3.2583f,
                    4.1074f, 4.6725f, 4.9752f, 5.0887f, 5.105f},
            {5.105f, 5.1175f, 5.2057f, 5.4477f, 5.9294f, 6.7476f, 7.9996f, 9.2515f,
                    10.0697f, 10.5514f, 10.7934f, 10.8816f, 10.8941f},
            {10.8941f, 10.9104f, 11.0239f, 11.3266f, 11.8917f, 12.7408f, 13.7761f,
                    14.483f, 14.7522f, 14.8315f, 14.8472f, 14.8487f, 14.8487f}
    };

    private final boolean think;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private ValueAnimator animation;
    private float frame;
    private int alpha = 255;

    ComposerModeIcon(boolean think) {
        this.think = think;
        paint.setStrokeWidth(1.4f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void play(boolean selected) {
        if (animation != null) animation.cancel();
        int frames = think ? 26 : 30;
        boolean reverse = !think && !selected;
        animation = ValueAnimator.ofFloat(reverse ? frames : 0, reverse ? 0 : frames);
        animation.setDuration(Math.round(frames * 1000f / 60));
        animation.setInterpolator(new LinearInterpolator());
        animation.addUpdateListener(value -> {
            frame = (float) value.getAnimatedValue();
            invalidateSelf();
        });
        animation.start();
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 16f, bounds.height() / 16f);
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.STROKE);
        if (think) {
            ring(canvas, squeeze(0));
            canvas.rotate(90, 8, 8);
            ring(canvas, squeeze(6));
            float dot = frame <= 12 ? CONTRACT.getInterpolation(frame / 12)
                    : 1 - CONTRACT.getInterpolation(unit((frame - 14) / 12));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(8, 8, 1.23f * (1 - .5f * dot), paint);
        } else {
            canvas.drawCircle(8, 8, 6.849f, paint);
            canvas.drawLine(1.64f, 8, 14.36f, 8, paint);
            int step = 0;
            while (step < GLOBE_FRAMES.length - 2 && frame >= GLOBE_FRAMES[step + 1]) step++;
            float progress = unit((frame - GLOBE_FRAMES[step]) / (GLOBE_FRAMES[step + 1] - GLOBE_FRAMES[step]));
            for (int i = 0; i < MERIDIANS.length; i++) {
                float[] x = MERIDIANS[i];
                float opacity = i == 0 ? unit(frame / 3) : i == 2 ? unit(29 - frame) : 1;
                meridian(canvas, x[step] + (x[step + 1] - x[step]) * progress, opacity);
            }
        }
        canvas.restore();
    }

    private float squeeze(float start) {
        float t = frame - start;
        return t <= 10 ? CONTRACT.getInterpolation(unit(t / 10))
                : 1 - EXPAND.getInterpolation(unit((t - 10) / 10));
    }

    private void ring(Canvas canvas, float squeeze) {
        float offset = 1.3655f * squeeze;
        float corner = 1.508f - .754f * squeeze;
        float x = 10.731f - offset, y = 5.269f + offset;
        float lowerX = 5.27f + offset, lowerY = 10.731f - offset;
        path.rewind();
        path.moveTo(x, y);
        path.cubicTo(x + 3.205f, y + 3.205f, 13.802f + corner, 13.802f - corner, 13.802f, 13.802f);
        path.cubicTo(13.802f - corner, 13.802f + corner, lowerX + 3.205f, lowerY + 3.205f, lowerX, lowerY);
        path.cubicTo(lowerX - 3.205f, lowerY - 3.205f, 2.198f - corner, 2.198f + corner, 2.198f, 2.198f);
        path.cubicTo(2.198f + corner, 2.198f - corner, x - 3.205f, y - 3.205f, x, y);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void meridian(Canvas canvas, float x, float opacity) {
        if (opacity <= 0) return;
        float tangent = 8 + (x - 8) * .5523f;
        path.rewind();
        path.moveTo(8, 14.849f);
        path.cubicTo(tangent, 14.849f, x, 11.7828f, x, 8);
        path.cubicTo(x, 4.2172f, tangent, 1.151f, 8, 1.151f);
        paint.setAlpha(Math.round(alpha * opacity));
        canvas.drawPath(path, paint);
    }

    private static float unit(float value) { return Math.min(1, Math.max(0, value)); }

    @Override public void setTint(int color) { paint.setColor(color); invalidateSelf(); }
    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    @Override public void jumpToCurrentState() {
        if (animation != null) animation.end();
    }
}
