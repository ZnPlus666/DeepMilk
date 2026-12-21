package studio.deepsink.study;

/** Direction arbitration for wide reply content inside the vertical conversation. */
final class ReplyScrollGesture {
    private enum State { NORMAL, PENDING, HORIZONTAL, VERTICAL, HANDLE }
    private State state = State.NORMAL;
    private final int slop;
    private float startX, startY;

    ReplyScrollGesture(int slop) { this.slop = slop; }

    boolean down(float x, float y, boolean wide, boolean handle, boolean listIntercepted) {
        startX = x;
        startY = y;
        // A tap during a fling belongs to the scrolling list, including over a table.
        state = handle ? State.HANDLE : listIntercepted ? State.VERTICAL
                : wide ? State.PENDING : State.NORMAL;
        return !handle && listIntercepted;
    }

    static boolean horizontalIntent(float dx, float dy, int slop) {
        return Math.abs(dx) > slop && Math.abs(dx) > 1.5f * Math.abs(dy);
    }

    boolean deferToChild(float x, float y) {
        float dx = Math.abs(x - startX), dy = Math.abs(y - startY);
        if (state == State.PENDING) {
            if (horizontalIntent(dx,dy,slop)) state = State.HORIZONTAL;
            else if (dy > slop) state = State.VERTICAL;
        } else if (state == State.HORIZONTAL && dy > 2f * slop && dy > 1.25f * dx) {
            // An initial sideways wobble must not trap the rest of a vertical swipe.
            state = State.VERTICAL;
        }
        return state == State.HANDLE || state == State.PENDING || state == State.HORIZONTAL;
    }

    boolean decidingTableDrag() {
        return state == State.PENDING || state == State.HORIZONTAL;
    }

    void clear() { state = State.NORMAL; }
}
