package studio.deepsink.study;

/** All coordinates are measured in the stationary parent, never the moving card. */
final class UsageSheetDrag {
    private final float slop, fling;
    private float x, y, origin;
    private boolean handle, horizontal;
    boolean dragging;

    UsageSheetDrag(float slop, float fling) {
        this.slop = slop;
        this.fling = fling;
    }

    void begin(float x, float y, float offset, boolean handle) {
        this.x = x;
        this.y = y;
        origin = offset;
        this.handle = handle;
        dragging = horizontal = false;
    }

    // Re-anchor on finger changes so the sheet does not jump.
    void rebase(float x, float y, float offset) {
        this.x = x;
        this.y = y;
        origin = offset;
    }

    float move(float x, float y, int scrollY) {
        if (!dragging && !horizontal) {
            float dx = Math.abs(x - this.x), dy = y - this.y;
            if (dx > slop && dx > Math.abs(dy)) {
                horizontal = true;
            } else if (!handle && scrollY > 0) {
                // The scroll view gets the motion first. Never count its travel as a pull.
                rebase(x, y + scrollY, origin);
            } else if (dy > slop || (origin > 0 && dy < -slop)) {
                dragging = true;
                this.y += Math.copySign(slop, dy);
            } else if (dy < 0 && origin == 0) {
                rebase(x, y, origin);
            }
        }
        if (!dragging) return origin;
        float offset = origin + y - this.y;
        if (offset < 0) rebase(x, y, 0);
        return Math.max(0, offset);
    }

    boolean shouldClose(float offset, float height, float velocity) {
        if (!dragging || offset <= 0 || height <= 0 || velocity <= -fling) return false;
        return offset >= height * .30f || (offset >= slop && velocity >= fling);
    }
}
