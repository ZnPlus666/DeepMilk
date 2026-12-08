package studio.deepsink.study;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/** Animates the voice preview and interpolates between the selected color palettes. */
final class FluidBlobView extends View {
    private static final float SPEED = .62f;
    private static final float ENERGY = .10f;
    private static final float ASPECT = 1.78f;

    private static final int[][] PALETTES = {
        {0xffc1ddf4, 0xff83a9d6, 0xfff2fbff},
        {0xffaebef0, 0xff778ace, 0xffe7efff},
        {0xffffe1aa, 0xffe4b778, 0xfffff9dd},
        {0xff92b0bd, 0xff517485, 0xffd3e9ed}
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final float[] base = new float[3];
    private final float[] shade = new float[3];
    private final float[] light = new float[3];
    private final ShaderRenderer shader;
    private int[] palette = PALETTES[0];
    private float phase;
    private long lastFrame;

    FluidBlobView(Context context) {
        super(context);
        approachColor(base, palette[0], 1);
        approachColor(shade, palette[1], 1);
        approachColor(light, palette[2], 1);
        ShaderRenderer renderer = null;
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                renderer = new ShaderRenderer();
            } catch (IllegalArgumentException ignored) {
                // Devices without a working RuntimeShader use a Canvas gradient.
            }
        }
        shader = renderer;
    }

    void setPalette(int index, boolean immediate) {
        palette = PALETTES[index];
        if (immediate) {
            approachColor(base, palette[0], 1);
            approachColor(shade, palette[1], 1);
            approachColor(light, palette[2], 1);
        }
        invalidate();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        lastFrame = 0;
        if (visibility == VISIBLE) invalidate();
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        lastFrame = 0;
        if (isVisible) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.nanoTime();
        float seconds = lastFrame == 0 ? 0 : Math.min((now - lastFrame) / 1_000_000_000f, .05f);
        lastFrame = now;

        // Exponential smoothing keeps the same response at different refresh rates.
        float blend = 1f - (float) Math.exp(-seconds * 8f);
        phase += seconds * SPEED;
        approachColor(base, palette[0], blend);
        approachColor(shade, palette[1], blend);
        approachColor(light, palette[2], blend);

        float size = Math.min(getWidth() / ASPECT, getHeight()) * .87f;
        float pulse = 1 + .056f * ENERGY * (float) Math.sin(phase * 5.2);
        float width = size * ASPECT * pulse;
        float height = size * (2 - pulse);
        bounds.set((getWidth() - width) / 2, (getHeight() - height) / 2,
                (getWidth() + width) / 2, (getHeight() + height) / 2);
        if (size > 0) {
            if (Build.VERSION.SDK_INT >= 33 && shader != null && canvas.isHardwareAccelerated()) {
                shader.draw(canvas, paint, bounds, phase, ENERGY, base, shade, light);
            } else {
                drawCanvasGradient(canvas);
            }
        }
        if (isShown() && getWindowVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private void drawCanvasGradient(Canvas canvas) {
        float radius = bounds.height() / 2;
        int baseColor = toColor(base);
        int shadeColor = toColor(shade);
        int lightColor = toColor(light);
        float x = bounds.centerX() + .32f * bounds.width() * (float) Math.cos(phase * 1.6);
        float y = bounds.centerY() + .23f * bounds.height() * (float) Math.sin(phase * 2.1);
        paint.setShader(new RadialGradient(x, y, radius * 2.4f, lightColor, baseColor, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, paint);
        float drift = .06f * bounds.width() * (float) Math.sin(phase * .8);
        paint.setShader(new LinearGradient(bounds.left + drift, bounds.top, bounds.right + drift,
                bounds.bottom, new int[]{0x00ffffff, (shadeColor & 0x00ffffff) | 0x9a000000,
                (lightColor & 0x00ffffff) | 0xc9000000, 0x00ffffff},
                new float[]{.20f, .40f, .56f, .74f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, paint);
        paint.setShader(new RadialGradient(2 * bounds.centerX() - x, 2 * bounds.centerY() - y,
                radius * 1.4f, (shadeColor & 0x00ffffff) | 0xb5000000,
                shadeColor & 0x00ffffff, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, paint);
        paint.setShader(null);
    }

    private static void approachColor(float[] color, int target, float fraction) {
        color[0] += (Color.red(target) / 255f - color[0]) * fraction;
        color[1] += (Color.green(target) / 255f - color[1]) * fraction;
        color[2] += (Color.blue(target) / 255f - color[2]) * fraction;
    }

    private static int toColor(float[] color) {
        return Color.rgb(Math.round(color[0] * 255), Math.round(color[1] * 255),
                Math.round(color[2] * 255));
    }

    // This program synthesizes a moving color field from waves in local coordinates.
    @androidx.annotation.RequiresApi(33)
    private static final class ShaderRenderer {
        private static final String SOURCE = """
                uniform float4 area;
                uniform float phase;
                uniform float energy;
                uniform float3 baseColor;
                uniform float3 shadeColor;
                uniform float3 lightColor;

                half4 main(float2 frag) {
                    float2 p = (frag - area.xy) / area.w;
                    float t = phase;
                    p.x += 0.18 * sin(5.1 * p.y + t * 0.92);
                    p.y += (0.12 + 0.10 * energy) * cos(4.7 * p.x - t * 1.2);
                    float wave = sin(7.7 * p.x + 4.0 * p.y + t * 1.15);
                    float detail = sin(7.2 * p.y - 3.5 * p.x - t * 1.1);
                    float shadow = smoothstep(0.08, 1.35, wave + detail * 0.65);
                    float gloss = smoothstep(0.04, 1.32, -wave + detail * 0.42);
                    float3 color = mix(baseColor, shadeColor, 0.58 * shadow);
                    color = mix(color, lightColor, 0.87 * gloss);
                    float edge = smoothstep(0.25, 0.51, abs(p.y));
                    return half4(mix(color, lightColor, 0.13 * edge), 1.0);
                }
                """;

        private final RuntimeShader program = new RuntimeShader(SOURCE);

        void draw(Canvas canvas, Paint paint, RectF bounds, float phase, float energy,
                  float[] base, float[] shade, float[] light) {
            program.setFloatUniform("area", bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height());
            program.setFloatUniform("phase", phase);
            program.setFloatUniform("energy", energy);
            program.setFloatUniform("baseColor", base);
            program.setFloatUniform("shadeColor", shade);
            program.setFloatUniform("lightColor", light);
            paint.setShader(program);
            float radius = bounds.height() / 2;
            canvas.drawRoundRect(bounds, radius, radius, paint);
            paint.setShader(null);
        }
    }
}
