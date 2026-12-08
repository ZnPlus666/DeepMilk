package studio.deepsink.study;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.LineBackgroundSpan;
import android.widget.TextView;

/** Paint behind the token without changing wrapping, caret positions or selection. */
final class RoundedPlaceholderSpan implements LineBackgroundSpan {
    private final TextView owner;
    private final int color;
    private final float radius, inset;

    RoundedPlaceholderSpan(TextView owner, int color) {
        this.owner = owner;
        this.color = color;
        float density = owner.getResources().getDisplayMetrics().density;
        radius = 4 * density;
        inset = density;
    }

    @Override public void drawBackground(Canvas canvas, Paint paint, int left, int right,
                                         int top, int baseline, int bottom, CharSequence text,
                                         int lineStart, int lineEnd, int lineNumber) {
        if (!(text instanceof Spanned spans)) return;
        int start = Math.max(lineStart, spans.getSpanStart(this));
        int end = Math.min(lineEnd, spans.getSpanEnd(this));
        Layout layout = owner.getLayout();
        if (start >= end || layout == null) return;
        float x1 = layout.getPrimaryHorizontal(start);
        float x2 = end == layout.getLineEnd(lineNumber)
                ? layout.getLineRight(lineNumber) : layout.getPrimaryHorizontal(end);
        int oldColor = paint.getColor();
        Paint.Style oldStyle = paint.getStyle();
        boolean oldAntialias = paint.isAntiAlias();
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        paint.setAntiAlias(true);
        canvas.drawRoundRect(Math.min(x1, x2), top + inset, Math.max(x1, x2),
                bottom - inset, radius, radius, paint);
        paint.setColor(oldColor);
        paint.setStyle(oldStyle);
        paint.setAntiAlias(oldAntialias);
    }
}
