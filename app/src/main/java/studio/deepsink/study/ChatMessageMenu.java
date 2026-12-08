package studio.deepsink.study;

import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import static studio.deepsink.study.Ui.*;

final class ChatMessageMenu {
    record Item(int icon, String label, Runnable action, Integer color) {
        Item(int icon, String label, Runnable action) { this(icon, label, action, null); }
    }

    record Position(int top, int height) {}

    static PopupWindow create(Context context, List<Item> items) {
        Colors skin = colors(context);
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4));
        ScrollView content = new ScrollView(context);
        content.addView(rows, frame(context, MATCH, WRAP, Gravity.TOP));
        PopupWindow menu = new PopupWindow(content, dp(context, 178), WRAP, true);
        menu.setBackgroundDrawable(round(context, skin.card, 12, skin.border));
        menu.setElevation(dp(context, 6));
        menu.setOutsideTouchable(true);
        menu.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        for (Item option : items) {
            if (rows.getChildCount() > 0) {
                View divider = new View(context);
                divider.setBackgroundColor(historyDivider(skin));
                rows.addView(divider, new LinearLayout.LayoutParams(MATCH, 1));
            }
            int color = option.color() == null ? skin.ink : option.color();
            var drawable = context.getDrawable(option.icon()).mutate();
            drawable.setTint(color);
            drawable.setBounds(0, 0, dp(context, 18), dp(context, 18));
            TextView item = text(context, option.label(), 14, color, false);
            item.setCompoundDrawablesRelative(drawable, null, null, null);
            item.setCompoundDrawablePadding(dp(context, 10));
            item.setPadding(dp(context, 11), 0, dp(context, 11), 0);
            item.setBackground(ripple(context, 0, 8));
            item.setOnClickListener(v -> {
                menu.dismiss();
                option.action().run();
            });
            item.setFocusable(true);
            rows.addView(item, linear(context, MATCH, 42));
        }
        return menu;
    }

    static int measureHeight(PopupWindow menu) {
        View content = menu.getContentView();
        content.measure(View.MeasureSpec.makeMeasureSpec(menu.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return content.getMeasuredHeight();
    }

    static void show(View anchor, View viewport, boolean user, int nearTop, int nearBottom, List<Item> items) {
        Context context = anchor.getContext();
        PopupWindow popup = create(context, items);
        Rect visible = new Rect();
        anchor.getWindowVisibleDisplayFrame(visible);
        int[] screen = new int[2];
        viewport.getLocationOnScreen(screen);
        int top = Math.max(visible.top, screen[1]);
        int bottom = Math.min(visible.bottom, screen[1] + viewport.getHeight());
        if (bottom <= top) return;
        anchor.getLocationOnScreen(screen);
        int anchorTop = Math.max(top, Math.min(bottom, screen[1] + nearTop));
        int anchorBottom = Math.max(anchorTop, Math.min(bottom, screen[1] + nearBottom));
        Position position = place(top, bottom, anchorTop, anchorBottom,
                measureHeight(popup), dp(context, 5));
        if (position.height() <= 0) return;
        int width = popup.getWidth();
        int x = user ? screen[0] + anchor.getWidth() - width : screen[0] + dp(context, 9);
        int padding = dp(context, 8);
        x = Math.max(visible.left + padding, Math.min(x, visible.right - width - padding));
        int[] window = new int[2];
        anchor.getLocationInWindow(window);
        popup.setHeight(position.height());
        popup.setAnimationStyle(0);
        popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, x - screen[0] + window[0],
                position.top() - screen[1] + window[1]);
        View content = popup.getContentView();
        content.setAlpha(0);
        content.setScaleX(.96f);
        content.setScaleY(.96f);
        content.animate().alpha(1).scaleX(1).scaleY(1).setDuration(155).setInterpolator(EASE_OUT).start();
    }

    static Position place(int top, int bottom, int anchorTop, int anchorBottom, int height, int gap) {
        int upperEdge = Math.min(bottom, anchorTop - gap);
        int lowerEdge = Math.max(top, anchorBottom + gap);
        int above = Math.max(0, upperEdge - top);
        int below = Math.max(0, bottom - lowerEdge);
        if (below >= height || (above < height && below >= above)) {
            return new Position(lowerEdge, Math.min(height, below));
        }
        int aboveHeight = Math.min(height, above);
        return new Position(upperEdge - aboveHeight, aboveHeight);
    }

    private ChatMessageMenu() {}
}
