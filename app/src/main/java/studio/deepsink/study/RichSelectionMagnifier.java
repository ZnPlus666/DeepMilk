package studio.deepsink.study;

import android.animation.ValueAnimator;
import androidx.annotation.RequiresApi;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.Magnifier;

import static studio.deepsink.study.Ui.*;

/** Magnifies the composited reply, including the selection tint and formatted text. */
@RequiresApi(Build.VERSION_CODES.P)
final class RichSelectionMagnifier {
    private static final float LINE_TRANSITION_MS = 125f;
    private final View anchor;
    private final Magnifier lens;
    private final Rect visible = new Rect();
    private final Rect window = new Rect();
    private final int[] location = new int[2];
    private final int width, height, lineGap;
    private float displayedY = Float.NaN;
    private float fromY, targetY;
    private long transitionStart;

    RichSelectionMagnifier(View anchor) {
        this.anchor = anchor;
        var context = anchor.getContext();
        width = dp(context, 114);
        height = dp(context, 38);
        lineGap = dp(context, 5);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            lens = new Magnifier.Builder(anchor)
                    .setSize(width, height)
                    .setInitialZoom(1.4f)
                    .setCornerRadius(height / 2f)
                    .setElevation(dp(context, 5))
                    .setOverlay(round(context, Color.TRANSPARENT, 19, colors(context).border))
                    .build();
        } else {
            lens = new Magnifier(anchor);
        }
    }

    boolean show(float x, float sourceOffsetX, float lineTop, float lineBottom) {
        if (!anchor.getLocalVisibleRect(visible)) {
            dismiss();
            return false;
        }
        float sourceX = clamp(x - sourceOffsetX, visible.left, visible.right - 1);
        float sourceY = clamp((lineTop + lineBottom) / 2f, visible.top, visible.bottom - 1);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            boolean animating = snapTo(sourceY);
            lens.show(sourceX, displayedY);
            return animating;
        }
        anchor.getWindowVisibleDisplayFrame(window);
        if (window.width() < width || window.height() < height) {
            dismiss();
            return false;
        }
        anchor.getLocationOnScreen(location);
        float halfWidth = width / 2f, halfHeight = height / 2f;
        float centerX = clamp(x, window.left + halfWidth - location[0],
                window.right - halfWidth - location[0]);
        float centerY = clamp(lineTop - halfHeight - lineGap, window.top + halfHeight - location[1],
                window.bottom - halfHeight - location[1]);
        boolean animating = snapTo(centerY);
        lens.show(sourceX, sourceY, centerX, displayedY);
        return animating;
    }

    private boolean snapTo(float y) {
        int nextY = Math.round(y);
        if (Float.isNaN(displayedY) || !ValueAnimator.areAnimatorsEnabled()) {
            displayedY = targetY = fromY = nextY;
            return false;
        }
        long now = SystemClock.uptimeMillis();
        if (nextY != targetY) {
            fromY = displayedY;
            targetY = nextY;
            transitionStart = now;
        }
        float fraction = Math.min(1, (now - transitionStart) / LINE_TRANSITION_MS);
        displayedY = fromY + (targetY - fromY) * EASE_OUT.getInterpolation(fraction);
        return fraction < 1;
    }

    void dismiss() {
        displayedY = Float.NaN;
        lens.dismiss();
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(value, maximum));
    }
}
