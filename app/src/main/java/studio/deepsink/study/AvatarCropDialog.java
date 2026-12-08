package studio.deepsink.study;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

final class AvatarCropDialog extends Dialog {
    AvatarCropDialog(Context context, Bitmap photo, Consumer<Bitmap> onConfirm) {
        super(context, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout screen = new LinearLayout(context);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= 28) screen.setOnApplyWindowInsetsListener((view, insets) -> {
            var cutout = insets.getDisplayCutout();
            screen.setPadding(cutout == null ? 0 : cutout.getSafeInsetLeft(),
                    cutout == null ? 0 : cutout.getSafeInsetTop(),
                    cutout == null ? 0 : cutout.getSafeInsetRight(),
                    cutout == null ? 0 : cutout.getSafeInsetBottom());
            return insets;
        });
        TextView title = text(context, AppLanguage.text("调整头像"), 17, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        screen.addView(title, linear(context, MATCH, 55));
        CircleView preview = new CircleView(context, photo);
        screen.addView(preview, new LinearLayout.LayoutParams(MATCH, 0, 1));

        TextView hint = text(context, AppLanguage.text("拖动或双指缩放图片"), 13, 0xffb9b9bf, false);
        hint.setGravity(Gravity.CENTER);
        screen.addView(hint, linear(context, MATCH, 36));
        LinearLayout controls = new LinearLayout(context);
        controls.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 12));
        TextView cancel = action(context, AppLanguage.text("取消"), 0xff29292b, this::dismiss);
        cancel.setTextColor(Color.WHITE);
        controls.addView(cancel, linear(context, 80, 43));
        TextView confirm = action(context, AppLanguage.text("确定"), colors(context).accent, () -> {
            if (preview.area.isEmpty()) return;
            Bitmap avatar = preview.result();
            dismiss();
            onConfirm.accept(avatar);
        });
        confirm.setTextColor(colors(context).onAccent());
        var confirmLayout = new LinearLayout.LayoutParams(0, dp(context, 43), 1);
        confirmLayout.leftMargin = dp(context, 12);
        controls.addView(confirm, confirmLayout);
        screen.addView(controls, linear(context, MATCH, WRAP));
        setContentView(screen);
    }

    @Override protected void onStart() {
        super.onStart();
        PhotoPreviewDialog.useFullScreen(getWindow());
    }

    private static final class CircleView extends View {
        private final Bitmap photo;
        private final PhotoZoom zoom;
        private final RectF area = new RectF();
        private final Path circle = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        CircleView(Context context, Bitmap photo) {
            super(context);
            this.photo = photo;
            zoom = new PhotoZoom(context, true, this::invalidate);
            setContentDescription(AppLanguage.text("圆形头像预览，拖动或双指缩放"));
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            float radius = Math.max(1, (Math.min(width, height) - dp(getContext(), 52)) / 2f);
            area.set(width / 2f - radius, height / 2f - radius, width / 2f + radius, height / 2f + radius);
            circle.reset();
            circle.addCircle(area.centerX(), area.centerY(), radius, Path.Direction.CW);
            zoom.layout(area, photo.getWidth(), photo.getHeight());
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(88);
            canvas.drawBitmap(photo, null, zoom.image(), paint);
            int restore = canvas.save();
            canvas.clipPath(circle);
            paint.setAlpha(255);
            canvas.drawBitmap(photo, null, zoom.image(), paint);
            canvas.restoreToCount(restore);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 2));
            canvas.drawPath(circle, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            return zoom.touch(event);
        }

        Bitmap result() {
            int side = 256;
            Bitmap result = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(result);
            canvas.scale(side / area.width(), side / area.height());
            canvas.translate(-area.left, -area.top);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            canvas.drawBitmap(photo, null, zoom.image(), paint);
            return result;
        }
    }
}
