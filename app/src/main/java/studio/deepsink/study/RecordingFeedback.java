package studio.deepsink.study;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;

final class RecordingFeedback extends View {
    private static final float HEIGHT_FRACTION = .31f;
    private static final int BACKGROUND_STOPS = 25;
    private static final float SOLID_STOP = .4f;
    private static final String SENDING = "松手发送，上滑取消";
    private static final String CANCELLING = "松手取消";
    private final Bitmap gradient = Bitmap.createBitmap(VoiceGlow.WIDTH, VoiceGlow.HEIGHT,
            Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[VoiceGlow.WIDTH * VoiceGlow.HEIGHT];
    private final Rect bounds = new Rect();
    private final Paint fill = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint backdrop = new Paint();
    private final int[] backdropColors = new int[BACKGROUND_STOPS];
    private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final View inputSlot;
    private final int[] location = new int[2];
    private final int[] inputLocation = new int[2];
    private final int pageColor;
    private final int recordingTint, waterColor, recordingText, recordingWave;
    private int backdropTop = -1;
    private float backdropSolidAt = -1;
    private int backdropTint;
    private float fingerX = .5f;
    private float fingerY = .92f;
    private float glowX = .5f;
    private float glowY = .92f;
    private final boolean dark;
    private long startedAt;
    private long endingAt = -1;
    private long lastFrame;
    private long lastGlowFrame;
    private VoiceCapture capture;
    private float waveLevel;
    private float cancelProgress;
    private boolean cancelling;
    private boolean withAttachments;
    private ValueAnimator cancelAnimation;
    private RecordingWaterShader waterShader;
    private boolean waterShaderUnavailable;

    RecordingFeedback(Context context, View inputSlot) {
        super(context);
        this.inputSlot = inputSlot;
        var skin = Ui.colors(context);
        dark = skin.dark;
        pageColor = skin.page;
        recordingTint = skin.milk ? (dark ? 0xff33270f : 0xfffff2cf) : (dark ? 0xff1b2942 : 0xffe3edff);
        waterColor = skin.milk ? 0xffe6a800 : VoiceGlow.BLUE;
        recordingText = skin.milk ? (dark ? 0xffffda55 : 0xff111008) : 0xffe9f3ff;
        recordingWave = skin.milk ? recordingText : 0xffe3f4ff;
        wave.setStrokeCap(Paint.Cap.ROUND);
        wave.setStrokeWidth(Ui.dp(context, 1.7f));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13,
                getResources().getDisplayMetrics()));
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    void begin(float x, float y, boolean withAttachments, VoiceCapture capture) {
        if (cancelAnimation != null) cancelAnimation.cancel();
        cancelling = false;
        cancelProgress = 0;
        this.withAttachments = withAttachments;
        this.capture = capture;
        waveLevel = 0;
        setContentDescription(AppLanguage.text(SENDING));
        glowX = fingerX = clamp(x);
        glowY = fingerY = clamp(y);
        startedAt = lastFrame = SystemClock.uptimeMillis();
        endingAt = -1;
        lastGlowFrame = 0;
        invalidate();
    }

    void end() {
        capture = null;
        if (!motionEnabled()) {
            setVisibility(GONE);
            return;
        }
        endingAt = SystemClock.uptimeMillis();
        invalidate();
    }

    void moveTo(float x, float y) {
        fingerX = clamp(x);
        fingerY = clamp(y);
        invalidate();
    }

    void setCancelling(boolean cancel) {
        if (cancelling == cancel) return;
        cancelling = cancel;
        setContentDescription(AppLanguage.text(cancel ? CANCELLING : SENDING));
        if (cancelAnimation != null) cancelAnimation.cancel();
        if (!motionEnabled()) {
            cancelProgress = cancel ? 1 : 0;
            invalidate();
            return;
        }
        cancelAnimation = ValueAnimator.ofFloat(cancelProgress, cancel ? 1 : 0);
        cancelAnimation.setDuration(175);
        cancelAnimation.setInterpolator(Ui.EASE_OUT);
        cancelAnimation.addUpdateListener(value -> {
            cancelProgress = (float) value.getAnimatedValue();
            invalidate();
        });
        cancelAnimation.start();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        lastGlowFrame = 0;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) return;
        long now = SystemClock.uptimeMillis();
        boolean animate = motionEnabled();
        long frameTime = now - lastFrame;
        float follow = animate ? 1 - (float) Math.exp(-frameTime / 38f) : 1;
        glowX += (fingerX - glowX) * follow;
        glowY += (fingerY - glowY) * follow;
        lastFrame = now;
        float elapsed = animate ? now - startedAt : 0;
        float progress = endingAt < 0 ? clamp(elapsed / 200f) : 1 - clamp((now - endingAt) / 180f);
        if (endingAt >= 0 && (!animate || progress <= 0)) {
            setVisibility(GONE);
            return;
        }
        float reveal = animate ? Ui.EASE_OUT.getInterpolation(progress) : 1;
        var context = getContext();
        getLocationInWindow(location);
        inputSlot.getLocationInWindow(inputLocation);
        float centerY = inputLocation[1] - location[1] + inputSlot.getHeight() / 2f;
        centerY = Math.max(0, Math.min(height, centerY));
        int top = Math.round(height * (1 - HEIGHT_FRACTION));
        float textCenter = centerY - Ui.dp(context, 44);
        if (withAttachments) {
            top = Math.max(0, Math.round(centerY) - Ui.dp(context, 118));
        } else {
            float previousTextCenter = top + (height - top) * .48f;
            textCenter = Math.min(textCenter, previousTextCenter - Ui.dp(context, 6));
        }
        textCenter = Math.max(Ui.dp(context, 12), textCenter);
        float labelTop = textCenter + (text.ascent() - text.descent()) / 2f;
        float solidAt = Math.max(1, labelTop - Ui.dp(context, 2));
        drawBackdrop(canvas, width, height, Math.max(0, Math.min(top, (int) solidAt - 1)), solidAt);
        float level = capture == null ? 0 : capture.level();
        float target = (float) Math.sqrt(clamp((level - .005f) * 10));
        float response = 1 - (float) Math.exp(-frameTime / (target > waveLevel ? 42f : 150f));
        waveLevel += (target - waveLevel) * response;

        int glowHeight = Math.max(1, height - top);
        float touchDepth = (glowY * height - top) / glowHeight;
        float waterTouchY = VoiceGlow.screenY(touchDepth);
        float seconds = elapsed / 1000;
        if (!drawWaterShader(canvas, width, top, height, seconds, waterTouchY, reveal)) {
            if (!animate || now - lastGlowFrame >= 30 || bounds.top != top) {
                bounds.set(0, top, width, height);
                VoiceGlow.render(pixels, VoiceGlow.aspectForBounds(width, glowHeight),
                        glowX, waterTouchY, seconds, cancelProgress, dark, waveLevel, reveal, waterColor);
                gradient.setPixels(pixels, 0, VoiceGlow.WIDTH, 0, 0, VoiceGlow.WIDTH, VoiceGlow.HEIGHT);
                lastGlowFrame = now;
            }
            canvas.drawBitmap(gradient, null, bounds, fill);
        }

        text.setColor(color(recordingText, 0xffed7577));
        text.setAlpha(Math.round(255 * reveal));
        String hint = AppLanguage.text(cancelling ? CANCELLING : SENDING);
        canvas.drawText(hint, width / 2f, textCenter - (text.ascent() + text.descent()) / 2, text);

        wave.setColor(color(recordingWave, 0xfff04d54));
        float spacing = width * .64f / 43;
        float start = width * .18f;
        float phase = elapsed / 72f;
        for (int i = 0; i < 44; i++) {
            float edge = Math.min(1, Math.min(i, 43 - i) / 8f);
            wave.setAlpha(Math.round(242 * edge * reveal));
            float pulse = .5f + .5f * (float) Math.sin(phase - i * .41f);
            float halfBar = Ui.dp(context, 1.5f + edge * (pulse + waveLevel * (4 + 12 * pulse)));
            float px = start + spacing * i;
            canvas.drawLine(px, centerY - halfBar, px, centerY + halfBar, wave);
        }
        if (animate && isShown() && getWindowVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    private void drawBackdrop(Canvas canvas, int width, int height, int top, float solidAt) {
        int tint = color(recordingTint, dark ? 0xff3a2129 : 0xffffe9eb);
        if (backdropTop != top || backdropSolidAt != solidAt || backdropTint != tint) {
            backdropTop = top;
            backdropSolidAt = solidAt;
            backdropTint = tint;
            for (int i = 0; i < BACKGROUND_STOPS; i++) {
                float p = i / (BACKGROUND_STOPS - 1f);
                float t = clamp(p / SOLID_STOP);
                int alpha = Math.round(255 * t * t * (3 - 2 * t));
                int rgb = (int) argb.evaluate(clamp((p - .25f) / .75f), pageColor, tint);
                backdropColors[i] = (alpha << 24) | (rgb & 0xffffff);
            }
            // Stop ten is the first opaque sample. Place it above the actual glyphs.
            float gradientEnd = top + (solidAt - top) * (BACKGROUND_STOPS - 1f) / 10f;
            backdrop.setShader(new LinearGradient(0, top, 0, gradientEnd,
                    backdropColors, null, Shader.TileMode.CLAMP));
        }
        canvas.drawRect(0, top, width, height, backdrop);
    }

    private boolean drawWaterShader(Canvas canvas, int width, int top, int height,
                                    float seconds, float waterTouchY, float reveal) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || !canvas.isHardwareAccelerated() || waterShaderUnavailable || top >= height) return false;
        try {
            if (waterShader == null) waterShader = new RecordingWaterShader(dark, waterColor);
            waterShader.draw(canvas, width, top, height, glowX, waterTouchY,
                    seconds, cancelProgress, waveLevel, reveal);
            return true;
        } catch (IllegalArgumentException | IllegalStateException unsupported) {
            waterShader = null;
            waterShaderUnavailable = true;
            return false;
        }
    }

    private boolean motionEnabled() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }

    private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }

    private int color(int from, int to) {
        return (int) argb.evaluate(cancelProgress, from, to);
    }

    @Override protected void onDetachedFromWindow() {
        if (cancelAnimation != null) cancelAnimation.cancel();
        capture = null;
        super.onDetachedFromWindow();
    }
}
