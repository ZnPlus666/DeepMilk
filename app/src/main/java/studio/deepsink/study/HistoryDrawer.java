package studio.deepsink.study;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

/** The animation and the gesture both write the same normalized position. */
final class HistoryDrawer extends FrameLayout {
    private static final float OPEN_PANEL_FRACTION = .86f - (1f - .86f) / 3f;
    private static final float OPEN_CARD_SCALE = .93f;
    static final int HORIZONTAL_CONTENT = 1, SELECTION_HANDLE = 2;
    private final View content;
    private final FrameLayout chatCard;
    private final View shade;
    private final float openShadeOpacity;
    private final View panel;
    private final Rect panelPadding;
    private final SoftOutlineShadow cardShadow;
    private final Runnable onOpen;
    private final Runnable onClose;
    private final Consumer<Boolean> onMotionChanged;
    private final int slop;
    private float position;
    private float downX;
    private float downY;
    private float startPosition;
    private boolean tracking;
    private boolean dragging;
    private boolean drawerMoving;
    private boolean contentCovered;
    private VelocityTracker velocity;
    private ValueAnimator settling;

    HistoryDrawer(Context context, View content, View panel, Runnable onOpen, Runnable onClose,
                  Consumer<Boolean> onMotionChanged) {
        super(context);
        this.content = content;
        this.panel = panel;
        panelPadding = new Rect(panel.getPaddingLeft(), panel.getPaddingTop(),
                panel.getPaddingRight(), panel.getPaddingBottom());
        this.onOpen = onOpen;
        this.onClose = onClose;
        this.onMotionChanged = onMotionChanged;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        Colors skin = colors(context);
        setBackgroundColor(historySurface(skin));
        openShadeOpacity = skin.dark ? .54f : .72f;
        cardShadow = new SoftOutlineShadow(context);
        ViewOutlineProvider cardOutline = new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(getContext(), 26) * position);
            }
        };
        chatCard = new FrameLayout(context);
        chatCard.setOutlineProvider(cardOutline);
        chatCard.setClipToOutline(true);
        chatCard.setPivotX(0);
        chatCard.addView(content, frame(context, MATCH, MATCH, Gravity.TOP));
        shade = new View(context);
        shade.setBackgroundColor(skin.dark ? 0xff292929 : skin.page);
        shade.setOnClickListener(v -> setOpen(false));
        shade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        chatCard.addView(shade, frame(context, MATCH, MATCH, Gravity.TOP));
        addView(panel, frame(context, 320, MATCH, Gravity.START));
        addView(chatCard, frame(context, MATCH, MATCH, Gravity.TOP));
        render();
    }

    boolean isOpen() {
        return position > 0 || settling != null && settling.isRunning();
    }

    void setSafeArea(Rect insets) {
        content.setPadding(insets.left, insets.top, insets.right, insets.bottom);
        panel.setPadding(panelPadding.left + insets.left, panelPadding.top + insets.top,
                panelPadding.right + insets.right, panelPadding.bottom + insets.bottom);
    }

    void setOpen(boolean open) {
        setOpen(open, null);
    }

    void setOpen(boolean open, Runnable onSettled) {
        if (settling != null) settling.cancel();
        setDrawerMoving(true);
        if (open) onOpen.run();
        else onClose.run();
        float target = open ? 1 : 0;
        settling = ValueAnimator.ofFloat(position, target);
        settling.setDuration((long) (145 + 145 * Math.abs(target - position)));
        settling.setInterpolator(EASE_OUT);
        settling.addUpdateListener(animation -> {
            position = (float) animation.getAnimatedValue();
            render();
        });
        settling.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override public void onAnimationCancel(Animator animation) { canceled = true; }

            @Override public void onAnimationEnd(Animator animation) {
                if (settling != animation) return;
                settling = null;
                setDrawerMoving(false);
                if (!canceled && onSettled != null) onSettled.run();
            }
        });
        settling.start();
    }

    @Override protected void onMeasure(int width, int height) {
        int panelWidth = Math.min(dp(getContext(), 410),
                Math.round(MeasureSpec.getSize(width) * OPEN_PANEL_FRACTION));
        panel.getLayoutParams().width = panelWidth;
        super.onMeasure(width, height);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        chatCard.setPivotY(h / 2f);
        render();
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (child == chatCard && position > 0) {
            float scale = chatCard.getScaleX();
            float x = chatCard.getX();
            float gap = (1 - scale) * chatCard.getHeight() / 2;
            cardShadow.draw(canvas, x, chatCard.getTop() + gap, x + chatCard.getWidth() * scale,
                    chatCard.getBottom() - gap, dp(getContext(), 26) * position * scale, 20, 3, position);
        }
        return super.drawChild(canvas, child, drawingTime);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                releaseVelocity();
                downX = event.getX();
                downY = event.getY();
                startPosition = position;
                tracking = startPosition > 0 || gestureAt(content,
                        downX - chatCard.getX() - content.getX(),
                        downY - chatCard.getY() - content.getY()) == 0;
                dragging = false;
                if (tracking) {
                    velocity = VelocityTracker.obtain();
                    velocity.addMovement(event);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) return false;
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                velocity.addMovement(event);
                if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)) tracking = false;
                boolean correctDirection = startPosition < .5f ? dx > 0 : dx < 0;
                if (tracking && correctDirection && Math.abs(dx) > slop
                        && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    if (settling != null) settling.cancel();
                    setDrawerMoving(true);
                    dragging = true;
                    moveDrawer(event.getX());
                    return true;
                }
                return false;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                releaseVelocity();
                tracking = false;
                return false;
            default:
                return false;
        }
    }

    static int gestureAt(View view, float x, float y) {
        if (view.getVisibility() != VISIBLE || view.getAlpha() == 0
                || x < 0 || y < 0 || x >= view.getWidth() || y >= view.getHeight()) return 0;
        // Reserve the whole horizontal strip, including drags at either scroll boundary.
        if (view instanceof HorizontalScrollView) return HORIZONTAL_CONTENT;
        if (view instanceof ChatMessageText text && text.inNativeHandle(x,y)) return SELECTION_HANDLE;
        if (view instanceof ChatMessageText text && text.nativeHorizontal(y)) return HORIZONTAL_CONTENT;
        if (view instanceof ChatRichText rich) {
            if (rich.isInSelectionHandle(x, y)) return SELECTION_HANDLE;
            return rich.isInHorizontalRegion(x, y) ? HORIZONTAL_CONTENT : 0;
        }
        if (!(view instanceof ViewGroup group)) return 0;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            int gesture = gestureAt(child, x + group.getScrollX() - child.getX(),
                    y + group.getScrollY() - child.getY());
            if (gesture != 0) return gesture;
        }
        return 0;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return tracking || super.onTouchEvent(event);
        velocity.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                moveDrawer(event.getX());
                break;
            case MotionEvent.ACTION_UP:
                moveDrawer(event.getX());
                velocity.computeCurrentVelocity(1000);
                float xVelocity = velocity.getXVelocity();
                setOpen(Math.abs(xVelocity) > dp(getContext(), 420) ? xVelocity > 0 : position >= .5f);
                finishDrag();
                break;
            case MotionEvent.ACTION_CANCEL:
                setOpen(startPosition >= .5f);
                finishDrag();
                break;
            default:
                break;
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (settling != null) settling.cancel();
        setDrawerMoving(false);
        finishDrag();
        super.onDetachedFromWindow();
    }

    private void moveDrawer(float x) {
        int width = Math.max(1, panel.getLayoutParams().width);
        position = Math.max(0, Math.min(1, startPosition + (x - downX) / width));
        render();
    }

    private void finishDrag() {
        dragging = false;
        tracking = false;
        releaseVelocity();
    }

    private void releaseVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    private void setDrawerMoving(boolean moving) {
        if (drawerMoving == moving) return;
        drawerMoving = moving;
        onMotionChanged.accept(moving);
    }

    private void render() {
        int width = panel.getLayoutParams().width;
        panel.setTranslationX((position - 1) * width);
        float x = position * width;
        float scale = 1 - (1 - OPEN_CARD_SCALE) * position;
        chatCard.setTranslationX(x);
        chatCard.setScaleX(scale);
        chatCard.setScaleY(scale);
        chatCard.invalidateOutline();
        shade.setAlpha(openShadeOpacity * position);
        shade.setVisibility(position > 0 ? VISIBLE : INVISIBLE);
        panel.setVisibility(position > 0 ? VISIBLE : INVISIBLE);
        boolean covered = position > 0;
        if (contentCovered != covered) {
            contentCovered = covered;
            content.setImportantForAccessibility(covered
                    ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        invalidate();
    }
}
