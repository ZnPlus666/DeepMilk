package studio.deepsink.study;

/** Software renderer for the r15 recording water colors and ripples. */
final class VoiceGlow {
    static final int WIDTH = 88;
    static final int HEIGHT = 56;
    static final int BLUE = 0xff0066ff;
    static final int RED = 0xffff4b4b;
    private static final float FLOW_X = .717f;
    private static final float FLOW_Y = -.697f;
    private static final float RADIUS_SQUARED = .22f * .22f;
    private static final float DEPTH_FRACTION = .36f;

    static float screenY(float depth) { return .64f + depth * DEPTH_FRACTION; }

    static float aspectForBounds(int width, int height) {
        return height / (width * DEPTH_FRACTION);
    }

    static void render(int[] pixels, float aspect, float touchX, float touchY,
                       float seconds, float cancel, boolean dark, float voice, float reveal, int waterColor) {
        float breath = .013f + .005f * (float) Math.sin(seconds * 2.1)
                + voice * (.018f - .0135f * cancel);
        float touchArc = touchY - arcDrop(touchX, aspect) + breath;
        float touchStrength = smooth(.59f, .80f, touchArc) * (1 - .80f * cancel);
        float glow = touchStrength * (1 + .05f * (float) Math.sin(seconds * 2.1));
        float flow = .044f * seconds;
        float absorption = 1 - (dark ? .20f : .36f) * cancel;
        float glowAlpha = .67f + .14f * cancel;
        float touchDepth = touchY * aspect;
        float red = blendChannel(waterColor, RED, 16, cancel);
        float green = blendChannel(waterColor, RED, 8, cancel);
        float blue = blendChannel(waterColor, RED, 0, cancel);
        int rgb = rgb(red, green, blue);
        float leadingEdge = (1 - reveal) * .65f;
        float detailWeight = .38f * (1 + voice * .22f);

        for (int column = 0; column < WIDTH; column++) {
            float x = column / (WIDTH - 1f);
            float arc = arcDrop(x, aspect) - breath;
            float dx = x - touchX;
            for (int row = 0; row < HEIGHT; row++) {
                float position = row / (HEIGHT - 1f);
                // Sample r15's lower 36% within the current layout's drawing bounds.
                float screenY = screenY(position);
                float arcY = screenY - arc;
                float envelope = smooth(.64f, .85f, arcY);
                float wash = smooth(.605f, .97f, arcY);
                float y = screenY * aspect;
                float dy = y - touchDepth;
                float distanceSq = dx * dx + dy * dy;
                float halo = (float) Math.exp(-distanceSq / .2048f) * glow * envelope;

                // Deflect traveling ripples around the touch point, as around a cylinder in a stream.
                float bend = RADIUS_SQUARED / Math.max(RADIUS_SQUARED, distanceSq) * touchStrength;
                float u = x * FLOW_X + y * FLOW_Y + bend * (dx * FLOW_X + dy * FLOW_Y) + FLOW_Y * flow;
                float v = -x * FLOW_Y + y * FLOW_X - bend * (-dx * FLOW_Y + dy * FLOW_X) + FLOW_X * flow;
                float textureX = .5f + .45f * (FLOW_X * u - FLOW_Y * v - .5f);
                float textureY = FLOW_Y * u + FLOW_X * v;
                float detail = caustic((textureX * FLOW_X + textureY * FLOW_Y) / .28f,
                        (-textureX * FLOW_Y + textureY * FLOW_X) / .28f, seconds);
                float rockMask = smooth(.075f, .22f, (float) Math.sqrt(distanceSq));
                float streak = detail * detailWeight * envelope * rockMask;
                float base = wash * Math.min(.92f, .55f + streak);
                float alpha = (base + (glowAlpha - base) * Math.min(1, halo)) * absorption;
                alpha *= smooth(0, .12f, position)
                        * reveal * smooth(leadingEdge, leadingEdge + .12f, position + .12f);
                pixels[row * WIDTH + column] = (Math.round(255 * alpha) << 24) | rgb;
            }
        }
    }

    private static float blendChannel(int from, int to, int shift, float amount) {
        int first = (from >>> shift) & 0xff;
        int last = (to >>> shift) & 0xff;
        return first + (last - first) * amount;
    }

    private static int rgb(float red, float green, float blue) {
        return (channel(red) << 16) | (channel(green) << 8) | channel(blue);
    }

    private static int channel(float value) { return Math.max(0, Math.min(255, Math.round(value))); }

    private static float arcDrop(float x, float aspect) {
        float dx = x - .5f, radius = 1.35f;
        return dx * dx / ((radius + (float) Math.sqrt(radius * radius - dx * dx)) * aspect);
    }

    private static float smooth(float start, float end, float value) {
        float t = Math.min(1, Math.max(0, (value - start) / (end - start)));
        return t * t * (3 - 2 * t);
    }

    private static float caustic(float x, float y, float seconds) {
        double u = x, v = y, sum = 1;
        for (int i = 1; i <= 3; i++) {
            double time = seconds * .55 * (1 - 3.5 / i);
            double nextU = x + Math.cos(time - u) + Math.sin(time + v);
            v = y + Math.sin(time - v) + Math.cos(time + u);
            u = nextU;
            double a = x / Math.max(.0001, Math.abs(Math.sin(u + time)));
            double b = y / Math.max(.0001, Math.abs(Math.cos(v + time)));
            sum += 1 / Math.max(.0001, Math.sqrt(a * a + b * b));
        }
        double folded = Math.min(1, Math.abs(1.17 - Math.pow(sum / 3, 1.4)));
        double squared = folded * folded;
        return (float) Math.min(1.2, 1.5 * squared * squared * squared);
    }

    private VoiceGlow() {}
}
