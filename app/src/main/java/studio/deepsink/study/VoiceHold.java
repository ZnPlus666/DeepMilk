package studio.deepsink.study;

import android.view.MotionEvent;
import android.view.View;
import android.os.SystemClock;

import static studio.deepsink.study.Ui.*;

final class VoiceHold implements View.OnTouchListener {
    interface Listener {
        void onHoldStarted(float screenX, float screenY);
        void onFingerMoved(float screenX, float screenY);
        void onCancelChanged(boolean cancel);
        void onHoldEnded(boolean cancelled, long releasedAt);
    }

    private final View target;
    private final Listener listener;
    private final int delayMs;
    private final Runnable begin = this::beginHold;
    private float downY;
    private float fingerX;
    private float fingerY;
    private boolean held;
    private boolean cancel;
    private int pointerId = -1;
    private long downAt;

    VoiceHold(View target, Listener listener) {
        this(target, listener, 250);
    }

    VoiceHold(View target, Listener listener, int delayMs) {
        this.target = target;
        this.listener = listener;
        this.delayMs = delayMs;
        target.setOnTouchListener(this);
    }

    @Override public boolean onTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (pointerId >= 0) reset(true);
                pointerId = event.getPointerId(0);
                downAt = event.getEventTime();
                downY = fingerY = event.getRawY();
                fingerX = event.getRawX();
                cancel = false;
                view.setPressed(true);
                view.getParent().requestDisallowInterceptTouchEvent(true);
                if (delayMs == 0) beginHold();
                else view.postDelayed(begin, Math.max(0, delayMs - (SystemClock.uptimeMillis() - downAt)));
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pointerId < 0) return false;
                fingerX = event.getRawX();
                fingerY = event.getRawY();
                if (held) listener.onFingerMoved(fingerX, fingerY);
                updateCancel(fingerY);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                // End the recording gesture when a second finger enters.
                reset(true);
                return true;
            case MotionEvent.ACTION_UP:
                if (pointerId < 0) return false;
                boolean tapped = delayMs > 0 && event.getEventTime() - downAt <= delayMs && !cancel;
                updateCancel(event.getRawY());
                tapped &= !cancel;
                reset(tapped, event.getEventTime());
                if (tapped) view.performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                reset(true);
                return true;
            default:
                return pointerId >= 0;
        }
    }

    void reset(boolean interrupted) {
        reset(interrupted, SystemClock.uptimeMillis());
    }

    private void reset(boolean interrupted, long releasedAt) {
        target.removeCallbacks(begin);
        target.setPressed(false);
        if (target.getParent() != null) target.getParent().requestDisallowInterceptTouchEvent(false);
        pointerId = -1;
        if (held) {
            held = false;
            listener.onHoldEnded(interrupted || cancel, releasedAt);
        }
        cancel = false;
    }

    private void beginHold() {
        if (pointerId < 0 || cancel) return;
        held = true;
        listener.onHoldStarted(fingerX, fingerY);
    }

    private void updateCancel(float y) {
        // Separate enter and exit thresholds keep the state stable near the boundary.
        boolean next = downY - y >= dp(target.getContext(), cancel ? 54 : 72);
        if (next == cancel) return;
        cancel = next;
        if (held) listener.onCancelChanged(cancel);
    }

}
