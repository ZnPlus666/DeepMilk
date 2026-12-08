package studio.deepsink.study;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;

/** A small blurred copy covers camera startup until a fresh preview frame is available. */
final class CameraPreviewTransition extends View {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF destination = new RectF();
    private Bitmap blurred;
    private int generation;

    CameraPreviewTransition(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    void cover(Bitmap previousPhoto) {
        ++generation;
        animate().cancel();
        if (previousPhoto != null && !previousPhoto.isRecycled()) {
            int height = Math.max(1, Math.min(256, Math.round(64f * previousPhoto.getHeight() / previousPhoto.getWidth())));
            Bitmap frame = Bitmap.createBitmap(64, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(frame);
            canvas.drawBitmap(previousPhoto, null, new Rect(0, 0, 64, height), paint);
            setBlurred(frame);
        }
        setAlpha(1);
        setVisibility(VISIBLE);
        invalidate();
    }

    void reveal(SurfaceView source) { copyFrame(source, generation, 0); }

    private void copyFrame(SurfaceView source, int token, int attempt) {
        if (token != generation || getVisibility() != VISIBLE) return;
        int height = Math.max(1, Math.round(64f * source.getHeight() / Math.max(1, source.getWidth())));
        Bitmap frame = Bitmap.createBitmap(64, height, Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(source, frame, result -> {
                if (token != generation) { frame.recycle(); return; }
                if (result == PixelCopy.SUCCESS) {
                    if (blurred == null) setBlurred(frame);
                    else frame.recycle();
                    fade(token);
                } else {
                    frame.recycle();
                    retryOrFade(source, token, attempt);
                }
            }, main);
        } catch (IllegalArgumentException failure) {
            frame.recycle();
            retryOrFade(source, token, attempt);
        }
    }

    private void retryOrFade(SurfaceView source, int token, int attempt) {
        if (token != generation) return;
        if (attempt < 7) main.postDelayed(() -> copyFrame(source, token, attempt + 1), 32);
        else fade(token);
    }

    private void fade(int token) {
        if (token != generation) return;
        invalidate();
        animate().alpha(0).setStartDelay(60).setDuration(280).setInterpolator(Ui.EASE_OUT)
                .withEndAction(() -> { if (token == generation) setVisibility(GONE); }).start();
    }

    private void setBlurred(Bitmap frame) {
        int width = frame.getWidth(), height = frame.getHeight();
        int[] pixels = new int[width * height];
        frame.getPixels(pixels, 0, width, 0, 0, width, height);
        blur(pixels, width, height);
        Bitmap result = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        if (frame != blurred) frame.recycle();
        blurred = result;
    }

    /** Three separable box passes give a soft blur while keeping work off full-size photos. */
    static void blur(int[] pixels, int width, int height) {
        int[] scratch = new int[pixels.length];
        for (int pass = 0; pass < 3; pass++) {
            blurAxis(pixels, scratch, width, height, true);
            blurAxis(scratch, pixels, width, height, false);
        }
    }

    private static void blurAxis(int[] source, int[] target, int width, int height, boolean horizontal) {
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int red = 0, green = 0, blue = 0;
            for (int offset = -3; offset <= 3; offset++) {
                int sx = horizontal ? Math.max(0, Math.min(width - 1, x + offset)) : x;
                int sy = horizontal ? y : Math.max(0, Math.min(height - 1, y + offset));
                int color = source[sy * width + sx];
                red += (color >>> 16) & 255;
                green += (color >>> 8) & 255;
                blue += color & 255;
            }
            target[y * width + x] = 0xff000000 | ((red / 7) << 16) | ((green / 7) << 8) | (blue / 7);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xff0c0d0e);
        if (blurred == null) return;
        float scale = Math.min((float) getWidth() / blurred.getWidth(), (float) getHeight() / blurred.getHeight());
        float width = blurred.getWidth() * scale, height = blurred.getHeight() * scale;
        float left = (getWidth() - width) / 2, top = (getHeight() - height) / 2;
        destination.set(left, top, left + width, top + height);
        canvas.drawBitmap(blurred, (Rect) null, destination, paint);
    }

    void clear() {
        ++generation;
        animate().cancel();
        setVisibility(GONE);
        blurred = null;
    }
}
