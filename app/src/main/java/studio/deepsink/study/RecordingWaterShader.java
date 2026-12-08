package studio.deepsink.study;

import androidx.annotation.RequiresApi;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.os.Build;

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
final class RecordingWaterShader {
    private static final String PROGRAM = """
            uniform float4 region;
            uniform float2 touch;
            uniform float4 motion;
            uniform float cancelFade;
            layout(color) uniform half4 blueWater;
            layout(color) uniform half4 redWater;

            float arcDrop(float x, float aspect) {
                float offset = x - 0.5;
                float squared = offset * offset;
                return squared / ((1.35 + sqrt(1.35 * 1.35 - squared)) * aspect);
            }

            float rippleDetail(float2 point, float seconds) {
                float2 ripple = point;
                float total = 1.0;
                for (int pass = 1; pass <= 3; pass++) {
                    float time = seconds * 0.55 * (1.0 - 3.5 / float(pass));
                    ripple = point + float2(cos(time - ripple.x) + sin(time + ripple.y),
                                             sin(time - ripple.y) + cos(time + ripple.x));
                    float2 denominator = max(abs(float2(sin(ripple.x + time), cos(ripple.y + time))),
                                             float2(0.0001));
                    total += 1.0 / max(0.0001, length(point / denominator));
                }
                float folded = min(1.0, abs(1.17 - pow(total / 3.0, 1.4)));
                return min(1.2, 1.5 * pow(folded, 6.0));
            }

            // Preserve the r15 ripple coordinates inside the current recording bounds.
            half4 main(float2 pixel) {
                float depth = (pixel.y - region.y) / region.z;
                float x = pixel.x / region.x;
                float aspect = region.w;
                float time = motion.x;
                float cancel = motion.y;
                float voice = motion.z;
                float reveal = motion.w;
                float breath = 0.013 + 0.005 * sin(time * 2.1)
                        + voice * mix(0.018, 0.0045, cancel);
                float screenY = 0.64 + depth * 0.36;
                float arcY = screenY - arcDrop(x, aspect) + breath;
                float touchArc = touch.y - arcDrop(touch.x, aspect) + breath;
                float strength = smoothstep(0.59, 0.80, touchArc) * (1.0 - 0.80 * cancel);
                float glow = strength * (1.0 + 0.05 * sin(time * 2.1));
                float envelope = smoothstep(0.64, 0.85, arcY);
                float wash = smoothstep(0.605, 0.97, arcY);

                float2 point = float2(x, screenY * aspect);
                float2 delta = point - float2(touch.x, touch.y * aspect);
                float distanceSq = dot(delta, delta);
                float halo = exp(-distanceSq / 0.2048) * glow * envelope;
                float2 direction = float2(0.717, -0.697);
                float2 normal = float2(-direction.y, direction.x);
                float bend = 0.0484 / max(0.0484, distanceSq) * strength;
                float2 flow = float2(dot(point, direction), dot(point, normal));
                flow += bend * float2(dot(delta, direction), -dot(delta, normal));
                flow += time * 0.044 * float2(direction.y, direction.x);
                float2 warped = flow.x * direction + flow.y * normal;
                warped.x = 0.5 + 0.45 * (warped.x - 0.5);
                float2 samplePoint = float2(dot(warped, direction), dot(warped, normal)) / 0.28;
                float detail = rippleDetail(samplePoint, time);

                float awayFromFinger = smoothstep(0.075, 0.22, sqrt(distanceSq));
                float streak = 0.38 * detail * envelope * awayFromFinger * (1.0 + voice * 0.22);
                float base = wash * min(0.92, 0.55 + streak);
                float alpha = mix(base, 0.67 + 0.14 * cancel, min(1.0, halo));
                alpha *= (1.0 - cancelFade * cancel) * smoothstep(0.0, 0.12, depth);
                float leadingEdge = (1.0 - reveal) * 0.65;
                alpha *= reveal * smoothstep(leadingEdge, leadingEdge + 0.12, depth + 0.12);
                float3 color = mix(blueWater.rgb, redWater.rgb, cancel);
                return half4(color * alpha, alpha);
            }
            """;

    private final RuntimeShader shader = new RuntimeShader(PROGRAM);
    private final Paint paint = new Paint();

    RecordingWaterShader(boolean dark, int waterColor) {
        shader.setFloatUniform("cancelFade", dark ? .20f : .36f);
        shader.setColorUniform("blueWater", waterColor);
        shader.setColorUniform("redWater", VoiceGlow.RED);
        paint.setShader(shader);
    }

    void draw(Canvas canvas, int width, int top, int height, float touchX, float touchY,
              float seconds, float cancel, float voice, float reveal) {
        shader.setFloatUniform("region", width, top, height - top,
                VoiceGlow.aspectForBounds(width, height - top));
        shader.setFloatUniform("touch", touchX, touchY);
        shader.setFloatUniform("motion", seconds, cancel, voice, reveal);
        canvas.drawRect(0, top, width, height, paint);
    }
}
