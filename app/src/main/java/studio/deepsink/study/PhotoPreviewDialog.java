package studio.deepsink.study;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

final class PhotoPreviewDialog extends Dialog {
    private final CropCanvas canvas;
    private final LinearLayout top, bottom;
    private final Consumer<Bitmap> onCrop;
    private final String name;
    private TextView reset;
    private boolean cropping;

    PhotoPreviewDialog(Context context, Bitmap photo, String name, Consumer<Bitmap> onCrop) {
        super(context, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        this.name = name;
        this.onCrop = onCrop;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout screen = new FrameLayout(context);
        screen.setBackgroundColor(Color.BLACK);
        canvas = new CropCanvas(context, photo);
        screen.addView(canvas, frame(context, MATCH, MATCH, Gravity.FILL));
        top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(context, 12), 0, dp(context, 12), 0);
        screen.addView(top, frame(context, MATCH, 53, Gravity.TOP));
        bottom = new LinearLayout(context);
        bottom.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        bottom.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        screen.addView(bottom, frame(context, MATCH, 62, Gravity.BOTTOM));
        if (Build.VERSION.SDK_INT >= 28) screen.setOnApplyWindowInsetsListener((view, insets) -> {
            var cutout = insets.getDisplayCutout();
            positionControls(cutout == null ? 0 : cutout.getSafeInsetTop(),
                    cutout == null ? 0 : cutout.getSafeInsetBottom(),
                    cutout == null ? 0 : cutout.getSafeInsetLeft(),
                    cutout == null ? 0 : cutout.getSafeInsetRight());
            return insets;
        });
        setContentView(screen);
        updateControls();
    }

    @Override protected void onStart() {
        super.onStart();
        useFullScreen(getWindow());
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars(getWindow());
    }

    static void useFullScreen(Window window) {
        if (window == null) return;
        window.setLayout(MATCH, MATCH);
        window.setBackgroundDrawableResource(android.R.color.black);
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 28) {
            var params = window.getAttributes();
            params.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(params);
        }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        hideSystemBars(window);
    }

    private static void hideSystemBars(Window window) {
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null) {
            window.getInsetsController().hide(WindowInsets.Type.systemBars());
            window.getInsetsController().setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void positionControls(int topInset, int bottomInset, int left, int right) {
        Rect previous = canvas.cropInsets;
        if (previous.left == left && previous.top == topInset && previous.right == right
                && previous.bottom == bottomInset) return;
        var topLayout = (FrameLayout.LayoutParams) top.getLayoutParams();
        var bottomLayout = (FrameLayout.LayoutParams) bottom.getLayoutParams();
        topLayout.setMargins(left, topInset, right, 0);
        bottomLayout.setMargins(left, 0, right, bottomInset);
        top.setLayoutParams(topLayout);
        bottom.setLayoutParams(bottomLayout);
        previous.set(left, topInset, right, bottomInset);
        canvas.updateGeometry();
        canvas.invalidate();
    }

    void upgradePhoto(Bitmap photo) {
        if (isShowing() && photo != null && !canvas.changed()) canvas.setOriginal(photo);
    }

    @Override public void onBackPressed() {
        if (cropping && !directCrop) setCropping(false);
        else super.onBackPressed();
    }

    private boolean directCrop;

    void openCrop(RectF sourceOnScreen) {
        directCrop = true;
        getWindow().setWindowAnimations(0);
        setCropping(true);
        show();
        if (sourceOnScreen.isEmpty()) return;
        canvas.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                canvas.getViewTreeObserver().removeOnPreDrawListener(this);
                int[] location = new int[2];
                canvas.getLocationOnScreen(location);
                RectF source = new RectF(sourceOnScreen);
                source.offset(-location[0], -location[1]);
                canvas.animateCropEntry(source);
                return true;
            }
        });
    }

    private void setCropping(boolean enabled) {
        cropping = enabled;
        canvas.setEditing(enabled);
        updateControls();
    }

    private void addSpace(LinearLayout row) {
        row.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1));
    }

    private void updateControls() {
        Context c = getContext();
        top.removeAllViews();
        bottom.removeAllViews();
        reset = null;
        canvas.setContentDescription(cropping ? AppLanguage.text("双指缩放图片，拖动裁剪框边缘调整范围") : name + AppLanguage.text("，双指缩放或双击放大"));
        if (cropping) {
            reset = control(AppLanguage.text("还原"), 0, 0, canvas::reset);
            top.addView(reset, linear(c, WRAP, 40));
            reset.setVisibility(canvas.changed() ? View.VISIBLE : View.INVISIBLE);
            addSpace(top);
            top.addView(control(AppLanguage.text("旋转"), R.drawable.photo_rotate, 0, canvas::rotate), linear(c, WRAP, 40));
            ImageButton cancel = closeButton(() -> {
                if (directCrop) dismiss();
                else setCropping(false);
            });
            bottom.addView(cancel, linear(c, 42, 42));
            TextView confirm = control(directCrop ? AppLanguage.text("应用裁剪") : AppLanguage.text("去提问"), 0, colors(c).accent, () -> {
                if (!isShowing()) return;
                Bitmap result = canvas.result();
                dismiss();
                onCrop.accept(result);
            });
            var confirmLayout = new LinearLayout.LayoutParams(0, dp(c, 42), 1);
            confirmLayout.leftMargin = dp(c, 12);
            bottom.addView(confirm, confirmLayout);
        } else {
            top.addView(closeButton(this::dismiss), linear(c, 42, 42));
            bottom.addView(control(AppLanguage.text("裁剪"), R.drawable.photo_crop, 0xff2d2d30, () -> setCropping(true)),
                    linear(c, WRAP, 41));
        }
    }

    private ImageButton closeButton(Runnable action) {
        Context c = getContext();
        ImageButton button = glyphButton(c, R.drawable.study_close, AppLanguage.text("关闭图片") , action);
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        button.setBackground(ripple(c, 0xff29292b, 25));
        return button;
    }

    private TextView control(String label, int icon, int fill, Runnable action) {
        Context c = getContext();
        TextView button = action(c, label, fill, action);
        button.setTextSize(14);
        int foreground = fill == colors(c).accent ? colors(c).onAccent() : Color.WHITE;
        button.setTextColor(foreground);
        button.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        if (icon != 0) {
            var symbol = c.getDrawable(icon).mutate();
            symbol.setTint(foreground);
            symbol.setBounds(0, 0, dp(c, 19), dp(c, 19));
            button.setCompoundDrawablesRelative(symbol, null, null, null);
            button.setCompoundDrawablePadding(dp(c, 5));
        }
        return button;
    }

    private final class CropCanvas extends View {
        private static final int LEFT = 1, RIGHT = 2, TOP = 4, BOTTOM = 8, MOVE = 16, PAN = 32;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF imageBounds = new RectF();
        private final RectF entryFrom = new RectF();
        private final RectF entryFrame = new RectF();
        private ValueAnimator cropEntry;
        private float entryProgress;
        private final RectF crop = new RectF(0, 0, 1, 1);
        private final RectF screenCrop = new RectF();
        private final RectF initial = new RectF();
        private final RectF viewport = new RectF();
        private final Rect cropInsets = new Rect();
        private final PhotoZoom zoom;
        private final PhotoZoom cropZoom;
        private final ScaleGestureDetector cropPinch;
        private final RectF cropLimits = new RectF();
        private Bitmap original, bitmap;
        private boolean editing;
        private boolean pinched;
        private boolean cropMoved;
        private int handle;
        private float downX, downY;
        private float pinchX, pinchY;

        CropCanvas(Context c, Bitmap photo) {
            super(c);
            original = bitmap = photo;
            zoom = new PhotoZoom(c, false, this::invalidate);
            cropZoom = new PhotoZoom(c, false, this::syncCropFromImage);
            cropPinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                    pinchX = detector.getFocusX();
                    pinchY = detector.getFocusY();
                    return true;
                }

                @Override public boolean onScale(ScaleGestureDetector detector) {
                    float x = detector.getFocusX(), y = detector.getFocusY();
                    cropZoom.zoomBy(detector.getScaleFactor(), pinchX, pinchY);
                    cropZoom.moveBy(x - pinchX, y - pinchY);
                    pinchX = x;
                    pinchY = y;
                    return true;
                }
            });
            cropPinch.setQuickScaleEnabled(false);
        }

        void setOriginal(Bitmap photo) {
            original = photo;
            reset();
        }

        boolean changed() {
            return bitmap != original || crop.left != 0 || crop.top != 0 || crop.right != 1 || crop.bottom != 1;
        }

        void setEditing(boolean enabled) {
            RectF source = enabled && !editing && isLaidOut() ? new RectF(zoom.image()) : null;
            editing = enabled;
            handle = 0;
            if (!enabled) reset();
            else {
                updateGeometry();
                if (source != null) animateCropEntry(source);
            }
            invalidate();
        }

        private void animateCropEntry(RectF source) {
            if (!editing || source.isEmpty() || imageBounds.isEmpty()) return;
            stopCropEntry();
            entryFrom.set(source);
            entryProgress = 0f;
            cropEntry = ValueAnimator.ofFloat(0f, 1f);
            cropEntry.setDuration(240);
            cropEntry.setInterpolator(EASE_OUT);
            cropEntry.addUpdateListener(animation -> {
                entryProgress = (float) animation.getAnimatedValue();
                invalidate();
            });
            cropEntry.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    cropEntry = null;
                    invalidate();
                }
            });
            cropEntry.start();
        }

        private void stopCropEntry() {
            if (cropEntry != null) cropEntry.cancel();
        }

        @Override protected void onDetachedFromWindow() {
            stopCropEntry();
            super.onDetachedFromWindow();
        }

        void reset() {
            stopCropEntry();
            bitmap = original;
            crop.set(0, 0, 1, 1);
            updateGeometry();
            updateReset();
            invalidate();
        }

        void rotate() {
            stopCropEntry();
            Matrix matrix = new Matrix();
            matrix.setRotate(-90);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            crop.set(0, 0, 1, 1);
            updateGeometry();
            updateReset();
            invalidate();
        }

        Bitmap result() {
            int width = bitmap.getWidth(), height = bitmap.getHeight();
            int left = Math.min(width - 1, Math.round(crop.left * width));
            int top = Math.min(height - 1, Math.round(crop.top * height));
            int right = Math.min(width, Math.max(left + 1, Math.round(crop.right * width)));
            int bottom = Math.min(height, Math.max(top + 1, Math.round(crop.bottom * height)));
            return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top);
        }

        private void updateReset() {
            if (reset != null) reset.setVisibility(changed() ? View.VISIBLE : View.INVISIBLE);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            updateGeometry();
        }

        private void updateGeometry() {
            if (!editing) {
                viewport.set(0, 0, Math.max(1, getWidth()), Math.max(1, getHeight()));
                zoom.layout(viewport, bitmap.getWidth(), bitmap.getHeight());
                return;
            }
            float left = cropInsets.left + dp(getContext(), 20);
            float right = Math.max(left + 1, getWidth() - cropInsets.right - dp(getContext(), 20));
            float top = cropInsets.top + dp(getContext(), 53);
            float bottom = Math.max(top + 1, getHeight() - cropInsets.bottom - dp(getContext(), 62));
            viewport.set(left, top, right, bottom);
            cropZoom.cover(null);
            cropZoom.layout(viewport, bitmap.getWidth(), bitmap.getHeight());
            cropZoom.reset();
            imageBounds.set(cropZoom.image());
            projectCrop();
        }

        private void projectCrop() {
            screenCrop.set(imageBounds.left + crop.left * imageBounds.width(),
                    imageBounds.top + crop.top * imageBounds.height(),
                    imageBounds.left + crop.right * imageBounds.width(),
                    imageBounds.top + crop.bottom * imageBounds.height());
            cropZoom.cover(screenCrop);
        }

        private void syncCropFromImage() {
            imageBounds.set(cropZoom.image());
            crop.set(limit((screenCrop.left - imageBounds.left) / imageBounds.width(), 0, 1),
                    limit((screenCrop.top - imageBounds.top) / imageBounds.height(), 0, 1),
                    limit((screenCrop.right - imageBounds.left) / imageBounds.width(), 0, 1),
                    limit((screenCrop.bottom - imageBounds.top) / imageBounds.height(), 0, 1));
            updateReset();
            invalidate();
        }

        @Override protected void onDraw(Canvas draw) {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            if (cropEntry != null) {
                entryFrame.set(interpolate(entryFrom.left, imageBounds.left),
                        interpolate(entryFrom.top, imageBounds.top),
                        interpolate(entryFrom.right, imageBounds.right),
                        interpolate(entryFrom.bottom, imageBounds.bottom));
                draw.drawBitmap(bitmap, null, entryFrame, paint);
                return;
            }
            draw.drawBitmap(bitmap, null, editing ? imageBounds : zoom.image(), paint);
            if (!editing) return;
            paint.setColor(0x9e000000);
            draw.drawRect(imageBounds.left, imageBounds.top, imageBounds.right, screenCrop.top, paint);
            draw.drawRect(imageBounds.left, screenCrop.bottom, imageBounds.right, imageBounds.bottom, paint);
            draw.drawRect(imageBounds.left, screenCrop.top, screenCrop.left, screenCrop.bottom, paint);
            draw.drawRect(screenCrop.right, screenCrop.top, imageBounds.right, screenCrop.bottom, paint);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 1));
            draw.drawRect(screenCrop, paint);
            if (handle != 0) {
                paint.setColor(0x60ffffff);
                for (int i = 1; i < 3; i++) {
                    float x = screenCrop.left + i * screenCrop.width() / 3;
                    float y = screenCrop.top + i * screenCrop.height() / 3;
                    draw.drawLine(x, screenCrop.top, x, screenCrop.bottom, paint);
                    draw.drawLine(screenCrop.left, y, screenCrop.right, y, paint);
                }
            }
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(dp(getContext(), 3));
            corner(draw, screenCrop.left, screenCrop.top, 1, 1);
            corner(draw, screenCrop.right, screenCrop.top, -1, 1);
            corner(draw, screenCrop.left, screenCrop.bottom, 1, -1);
            corner(draw, screenCrop.right, screenCrop.bottom, -1, -1);
        }

        private float interpolate(float start, float end) {
            return start + (end - start) * entryProgress;
        }

        private void corner(Canvas draw, float x, float y, int sx, int sy) {
            float length = Math.min(dp(getContext(), 18), Math.min(screenCrop.width(), screenCrop.height()) / 3);
            draw.drawLine(x, y, x + length * sx, y, paint);
            draw.drawLine(x, y, x, y + length * sy, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!editing) return zoom.touch(event);
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) stopCropEntry();
            float x = event.getX(), y = event.getY();
            cropPinch.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    pinched = false;
                    cropMoved = false;
                    handle = hit(x, y);
                    downX = x;
                    downY = y;
                    initial.set(crop);
                }
                case MotionEvent.ACTION_POINTER_DOWN -> {
                    pinched = true;
                    handle = PAN;
                }
                case MotionEvent.ACTION_MOVE -> {
                    cropMoved = true;
                    if (!pinched && handle == PAN) {
                        cropZoom.moveBy(x - downX, y - downY);
                        downX = x;
                        downY = y;
                    } else if (!pinched) {
                        drag((x - downX) / imageBounds.width(), (y - downY) / imageBounds.height(), false);
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    if (handle == PAN && (cropMoved || pinched)) snapImage();
                    else if (handle != PAN && cropMoved) {
                        drag((x - downX) / imageBounds.width(), (y - downY) / imageBounds.height(), true);
                    }
                    handle = 0;
                }
                case MotionEvent.ACTION_CANCEL -> handle = 0;
                default -> { }
            }
            invalidate();
            return true;
        }

        private int hit(float x, float y) {
            float slop = dp(getContext(), 22);
            if (x < screenCrop.left - slop || x > screenCrop.right + slop
                    || y < screenCrop.top - slop || y > screenCrop.bottom + slop) {
                return imageBounds.contains(x, y) ? MOVE : PAN;
            }
            int edges = closest(x, screenCrop.left, screenCrop.right, slop, LEFT, RIGHT)
                    | closest(y, screenCrop.top, screenCrop.bottom, slop, TOP, BOTTOM);
            return edges != 0 ? edges : cropZoom.scale() > 1.01f ? PAN : MOVE;
        }

        private int closest(float pos, float start, float end, float slop, int first, int last) {
            float a = Math.abs(pos - start), b = Math.abs(pos - end);
            if (Math.min(a, b) > slop) return 0;
            return a < b ? first : last;
        }

        private void drag(float dx, float dy, boolean snap) {
            crop.set(initial);
            cropLimits.set(imageBounds);
            cropLimits.intersect(viewport);
            float left = limit((cropLimits.left - imageBounds.left) / imageBounds.width(), 0, 1);
            float right = limit((cropLimits.right - imageBounds.left) / imageBounds.width(), 0, 1);
            float top = limit((cropLimits.top - imageBounds.top) / imageBounds.height(), 0, 1);
            float bottom = limit((cropLimits.bottom - imageBounds.top) / imageBounds.height(), 0, 1);
            float snapX = snap ? dp(getContext(), 10) / imageBounds.width() : 0;
            float snapY = snap ? dp(getContext(), 10) / imageBounds.height() : 0;
            if (handle == MOVE) {
                crop.offset(snapWithin(dx, left - initial.left, right - initial.right, snapX),
                        snapWithin(dy, top - initial.top, bottom - initial.bottom, snapY));
            } else {
                float minWidth = Math.min(initial.width(), dp(getContext(), 32) / imageBounds.width());
                float minHeight = Math.min(initial.height(), dp(getContext(), 32) / imageBounds.height());
                if ((handle & LEFT) != 0) crop.left = limit(snapWithin(initial.left + dx, left, right, snapX), left, crop.right - minWidth);
                if ((handle & RIGHT) != 0) crop.right = limit(snapWithin(initial.right + dx, left, right, snapX), crop.left + minWidth, right);
                if ((handle & TOP) != 0) crop.top = limit(snapWithin(initial.top + dy, top, bottom, snapY), top, crop.bottom - minHeight);
                if ((handle & BOTTOM) != 0) crop.bottom = limit(snapWithin(initial.bottom + dy, top, bottom, snapY), crop.top + minHeight, bottom);
            }
            projectCrop();
            updateReset();
        }

        private void snapImage() {
            float slop = dp(getContext(), 10);
            cropZoom.moveBy(snapWithin(0, screenCrop.right - imageBounds.right, screenCrop.left - imageBounds.left, slop),
                    snapWithin(0, screenCrop.bottom - imageBounds.bottom, screenCrop.top - imageBounds.top, slop));
        }

        private float snapWithin(float value, float minimum, float maximum, float slop) {
            float bounded = limit(value, minimum, maximum);
            float toStart = bounded - minimum, toEnd = maximum - bounded;
            return Math.min(toStart, toEnd) > slop ? bounded : toStart <= toEnd ? minimum : maximum;
        }

        private float limit(float value, float minimum, float maximum) {
            return Math.max(minimum, Math.min(maximum, value));
        }
    }
}
