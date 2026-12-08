package studio.deepsink.study;

import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

import static studio.deepsink.study.Ui.*;

/** A non-focusable toolbar does not ask the outer ScrollView to reveal the WebView. */
final class RichSelectionMenu {
    record Endpoint(RectF touchBounds, RectF glyphBounds, float x, float lineTop, float lineBottom) {}

    private static final int ACTION_HEIGHT_DP = 50;
    private static final long SCROLL_IDLE_MS = 135;
    private static final float COLLAPSED_SCALE = .75f;
    private final View anchor;
    private final ScrollView viewport;
    private final View windowAnchor;
    private final FrameLayout container;
    private final LinearLayout toolbar;
    private final TextView selectAllAction;
    private final PopupWindow popup;
    private int width;
    private final int height;
    private final int shadow;
    private final Rect visible = new Rect();
    private final Rect windowFrame = new Rect();
    private final int[] anchorScreen = new int[2];
    private final int[] hostScreen = new int[2], hostWindow = new int[2];
    private final ViewTreeObserver.OnScrollChangedListener onScroll = this::onViewportScroll;
    private final Runnable showAfterScroll = this::onScrollSettled;
    private List<Endpoint> endpoints = Collections.emptyList();
    private int popupX, popupY, popupWidth;
    private int lastScrollY;
    private boolean dragging;
    private boolean allSelected;
    private boolean scrolling;
    private boolean viewportTouch;
    private boolean suspended;
    private boolean relocating;

    RichSelectionMenu(View anchor, Runnable copy, Runnable selectAll) {
        this.anchor = anchor;
        viewport = findViewport(anchor);
        windowAnchor = viewport == null ? anchor.getRootView() : viewport;
        lastScrollY = viewport == null ? 0 : viewport.getScrollY();
        Colors skin = colors(anchor.getContext());
        var context = anchor.getContext();
        toolbar = new LinearLayout(context);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        int inset = dp(context, 4);
        toolbar.setPadding(inset, inset, inset, inset);
        toolbar.setBackground(round(context, skin.card, 14, skin.border));
        toolbar.setElevation(inset);
        addAction(toolbar, AppLanguage.text("复制"), R.drawable.reply_copy, copy, skin);
        selectAllAction = addAction(toolbar, AppLanguage.text("全选"), R.drawable.reply_select_all, selectAll, skin);
        container = new FrameLayout(context);
        shadow = dp(context, 6);
        container.setPadding(shadow, shadow, shadow, shadow);
        container.setClipToPadding(false);
        container.addView(toolbar, frame(context, WRAP, WRAP, Gravity.CENTER));
        container.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        width = container.getMeasuredWidth();
        height = container.getMeasuredHeight();
        popup = new PopupWindow(container, width, height, false);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        popup.setAnimationStyle(0);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        anchor.getViewTreeObserver().addOnScrollChangedListener(onScroll);
    }

    private static ScrollView findViewport(View anchor) {
        for (ViewParent parent = anchor.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof ScrollView scroll) return scroll;
        }
        return null;
    }

    private static TextView addAction(LinearLayout row, String label, int icon, Runnable action, Colors skin) {
        var context = row.getContext();
        TextView item = text(context, label, 13, skin.ink, true);
        Drawable glyph = context.getDrawable(icon).mutate();
        int size = dp(context, 18);
        glyph.setBounds(0, 0, size, size);
        glyph.setTint(skin.accent);
        item.setCompoundDrawables(null, glyph, null, null);
        item.setCompoundDrawablePadding(dp(context, 3));
        item.setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 3));
        item.setMinWidth(dp(context, 60));
        item.setGravity(Gravity.CENTER);
        item.setBackground(ripple(context, 0, 10));
        item.setOnClickListener(view -> action.run());
        row.addView(item, linear(context, WRAP, ACTION_HEIGHT_DP));
        return item;
    }

    void update(List<Endpoint> endpoints, boolean allSelected) {
        boolean animateSelectAll = allSelected && !this.allSelected && !suspended && popup.isShowing();
        this.endpoints = endpoints;
        this.allSelected = allSelected;
        if (animateSelectAll) {
            relocating = true;
            syncVisibility();
        } else position();
    }

    void setDragging(boolean dragging) {
        this.dragging = dragging;
        syncVisibility();
    }

    void setViewportTouch(boolean active) {
        viewportTouch = active;
        if (!active && scrolling) waitForScrollIdle();
    }

    private void onViewportScroll() {
        if (viewport == null || viewport.getScrollY() == lastScrollY) return;
        lastScrollY = viewport.getScrollY();
        scrolling = true;
        syncVisibility();
        waitForScrollIdle();
    }

    private void waitForScrollIdle() {
        anchor.removeCallbacks(showAfterScroll);
        anchor.postDelayed(showAfterScroll, SCROLL_IDLE_MS);
    }

    private void onScrollSettled() {
        if (viewportTouch) return;
        scrolling = false;
        syncVisibility();
    }

    private void syncVisibility() {
        boolean hide = scrolling || dragging || relocating;
        if (suspended == hide) return;
        suspended = hide;
        toolbar.animate().cancel();
        if (hide) {
            if (popup.isShowing()) {
                popup.setTouchable(false);
                popup.update();
                toolbar.animate().scaleX(COLLAPSED_SCALE).scaleY(COLLAPSED_SCALE).alpha(0)
                        .setDuration(100).setInterpolator(EASE_OUT)
                        .withEndAction(this::finishCollapse).start();
            }
            return;
        }
        if (!popup.isShowing()) {
            toolbar.setAlpha(0);
            toolbar.setScaleX(COLLAPSED_SCALE);
            toolbar.setScaleY(COLLAPSED_SCALE);
        }
        popup.setTouchable(true);
        if (popup.isShowing()) popup.update();
        position();
        if (popup.isShowing()) {
            toolbar.animate().scaleX(1).scaleY(1).alpha(1)
                    .setDuration(150).setInterpolator(EASE_OUT).start();
        } else {
            toolbar.setAlpha(1);
            toolbar.setScaleX(1);
            toolbar.setScaleY(1);
        }
    }

    private void finishCollapse() {
        if (suspended) popup.dismiss();
        if (relocating) {
            relocating = false;
            syncVisibility();
        }
    }

    private void position() {
        if (suspended || !anchor.isAttachedToWindow()) return;
        int actionVisibility = allSelected ? View.GONE : View.VISIBLE;
        if (selectAllAction.getVisibility() != actionVisibility) {
            selectAllAction.setVisibility(actionVisibility);
            container.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            width = container.getMeasuredWidth();
        }
        anchor.getLocationOnScreen(anchorScreen);
        windowAnchor.getLocationOnScreen(hostScreen);
        windowAnchor.getLocationInWindow(hostWindow);
        windowAnchor.getWindowVisibleDisplayFrame(windowFrame);
        int viewportTop = windowFrame.top;
        int viewportBottom = windowFrame.bottom;
        int viewportCenter = windowFrame.centerX();
        if (viewport != null) {
            viewportTop = Math.max(viewportTop, hostScreen[1]);
            viewportBottom = Math.min(viewportBottom, hostScreen[1] + viewport.getHeight());
            viewportCenter = hostScreen[0] + viewport.getWidth() / 2;
        }
        int upperLimit = viewportTop - anchorScreen[1];
        int lowerLimit = viewportBottom - anchorScreen[1] - height;
        if (lowerLimit < upperLimit) {
            popup.dismiss();
            return;
        }
        var context = anchor.getContext();
        int gap = dp(context, 6) - shadow;
        int toWindowX = hostWindow[0] - hostScreen[0];
        int toWindowY = hostWindow[1] - hostScreen[1];
        Endpoint endpoint = visibleEndpoint(upperLimit, viewportBottom - anchorScreen[1]);
        if (endpoint == null) {
            showAt(toWindowX + viewportCenter - width / 2, toWindowY + viewportTop + gap);
            return;
        }
        int above = Math.round(Math.min(endpoint.lineTop(), endpoint.glyphBounds().top)) - height - gap;
        int below = Math.round(Math.max(endpoint.lineBottom(), endpoint.glyphBounds().bottom)) + gap;
        int y = above >= upperLimit ? Math.min(above, lowerLimit)
                : Math.max(upperLimit, Math.min(below, lowerLimit));
        int left = Math.max(visible.left, Math.min(Math.round(endpoint.x()) - width / 2, visible.right - width));
        // Convert view-local geometry to the coordinate space used by PopupWindow.
        showAt(toWindowX + anchorScreen[0] + left, toWindowY + anchorScreen[1] + y);
    }

    private Endpoint visibleEndpoint(int top, int bottom) {
        if (!anchor.getLocalVisibleRect(visible)) return null;
        int visibleTop = Math.max(visible.top, top), visibleBottom = Math.min(visible.bottom, bottom);
        if (visibleTop >= visibleBottom) return null;
        for (Endpoint endpoint : endpoints) {
            RectF glyph = endpoint.glyphBounds();
            if (glyph.intersects(visible.left, visibleTop, visible.right, visibleBottom)) return endpoint;
        }
        return null;
    }

    private void showAt(int nextX, int nextY) {
        if (popup.isShowing()) {
            if (popupX != nextX || popupY != nextY || popupWidth != width) {
                popup.update(nextX, nextY, width, height);
            }
        } else {
            popup.setWidth(width);
            popup.showAtLocation(windowAnchor, Gravity.TOP | Gravity.LEFT, nextX, nextY);
        }
        popupX = nextX;
        popupY = nextY;
        popupWidth = width;
    }

    void close() {
        anchor.removeCallbacks(showAfterScroll);
        toolbar.animate().cancel();
        popup.dismiss();
        ViewTreeObserver tree = anchor.getViewTreeObserver();
        if (tree.isAlive()) tree.removeOnScrollChangedListener(onScroll);
    }
}
