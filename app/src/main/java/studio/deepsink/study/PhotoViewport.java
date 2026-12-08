package studio.deepsink.study;

import android.content.Context;
import android.widget.FrameLayout;

/** Preview and photo editing share these exact bounds, anchored below the camera header. */
final class PhotoViewport extends FrameLayout {
    PhotoViewport(Context context) { super(context); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int limit = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(heightSpec);
        int height = Math.min(limit, Math.round(width * 4f / 3f));
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}
