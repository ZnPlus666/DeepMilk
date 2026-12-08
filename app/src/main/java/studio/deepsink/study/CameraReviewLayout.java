package studio.deepsink.study;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/** The IME resizes the controls' viewport, while the photo keeps its original viewport. */
final class CameraReviewLayout extends FrameLayout {
    private View scene;
    private int sceneWidth, sceneHeight;

    CameraReviewLayout(Context context) { super(context); }

    void setScene(View scene) {
        this.scene = scene;
        addView(scene, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    int sceneHeight() { return sceneHeight; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        if (scene != null && width > 0 && height > 0) {
            sceneHeight = width == sceneWidth ? Math.max(sceneHeight, height) : height;
            sceneWidth = width;
            scene.getLayoutParams().height = sceneHeight;
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
