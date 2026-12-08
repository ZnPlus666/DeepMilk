package studio.deepsink.study;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.ToggleButton;

import java.util.function.Consumer;

final class ComposerModeButton extends TextView {
    // Each row holds the fill, outline and foreground, in that order.
    private static final int[][] LIGHT = {
            {0xffffffff, 0xffeeeef0, 0xff141415},
            {0xfff2f2f2, 0xffe2e2e4, 0xff131314},
            {0xffedf2ff, 0xffd8e1f5, Ui.LIGHT_BLUE},
            {0xffe1e6f2, 0xffcdd6e8, 0xff4264d2}
    };
    private static final int[][] DARK = {
            {0xff242424, 0xff38383a, 0xfff5f5f5},
            {0xff303030, 0xff444446, 0xffffffff},
            {Ui.DARK_TINT, 0xff3b4867, Ui.DARK_BLUE_TEXT},
            {0xff313b50, 0xff485878, 0xff86a5ef}
    };
    private static final int[][] MILK_LIGHT = {
            LIGHT[0], LIGHT[1],
            {0xfffff7d8, 0xffefdb8f, Ui.MILK_LIGHT_TEXT},
            {0xfffbecc6, 0xffefdb8f, 0xff927f00}
    };
    private static final int[][] MILK_DARK = {
            DARK[0], DARK[1],
            {0xff38340d, 0xff6c6018, 0xffffda55},
            {0xff494310, 0xff6c6018, 0xffffda55}
    };

    private final int[][] palette;
    private final int strokeWidth;
    private final GradientDrawable pill;
    private final ComposerModeIcon glyph;
    private final ArgbEvaluator colors = new ArgbEvaluator();
    private ValueAnimator animation;
    private int[] target;
    private int fill, outline, foreground;

    ComposerModeButton(Context context, String label, boolean think, boolean selected,
                       Consumer<Boolean> onSelectionChanged) {
        super(context);
        Ui.Colors skin = Ui.colors(context);
        palette = skin.dark ? (skin.milk ? MILK_DARK : DARK) : (skin.milk ? MILK_LIGHT : LIGHT);
        strokeWidth = Ui.dp(context, 1);
        setText(label);
        int screenWidth = context.getResources().getConfiguration().screenWidthDp;
        boolean narrow = screenWidth <= 350;
        boolean compact = screenWidth <= 370;
        setTextSize(narrow ? 12 : compact ? 13 : 14);
        setIncludeFontPadding(false);
        setSingleLine(true);
        setEllipsize(TextUtils.TruncateAt.END);
        setGravity(Gravity.CENTER);
        pill = Ui.round(context, palette[0][0], 18, 0);
        setBackground(pill);
        int inset = Ui.dp(context, narrow ? 6 : compact ? 8 : 10);
        setPadding(inset, 0, inset, 0);
        setCompoundDrawablePadding(Ui.dp(context, narrow ? 3 : compact ? 4 : 5));
        glyph = new ComposerModeIcon(think);
        int iconSize = Ui.dp(context, narrow ? 13 : compact ? 14 : 15);
        glyph.setBounds(0, 0, iconSize, iconSize);
        setCompoundDrawablesRelative(glyph, null, null, null);
        setOnClickListener(view -> {
            setSelected(!isSelected());
            onSelectionChanged.accept(isSelected());
            glyph.play(isSelected());
            view.performHapticFeedback(Build.VERSION.SDK_INT >= 34
                    ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
        });
        setSelected(selected);
        drawableStateChanged();
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (glyph == null) return;
        int[] next = palette[(isSelected() ? 2 : 0) + (isPressed() ? 1 : 0)];
        if (target == next) return;
        target = next;
        if (animation != null) animation.cancel();
        if (!isLaidOut() || !isShown()) {
            applyColors(next[0], next[1], next[2]);
            return;
        }
        int startFill = fill;
        int startOutline = outline;
        int startForeground = foreground;
        animation = ValueAnimator.ofFloat(0, 1);
        animation.setDuration(isPressed() ? 65 : 110);
        animation.setInterpolator(Ui.EASE_OUT);
        animation.addUpdateListener(frame -> {
            float progress = frame.getAnimatedFraction();
            applyColors((int) colors.evaluate(progress, startFill, next[0]),
                    (int) colors.evaluate(progress, startOutline, next[1]),
                    (int) colors.evaluate(progress, startForeground, next[2]));
        });
        animation.start();
    }

    private void applyColors(int background, int stroke, int ink) {
        fill = background;
        outline = stroke;
        foreground = ink;
        pill.setColor(fill);
        pill.setStroke(strokeWidth, outline);
        setTextColor(foreground);
        glyph.setTint(foreground);
    }

    @Override public CharSequence getAccessibilityClassName() { return ToggleButton.class.getName(); }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCheckable(true);
        info.setChecked(isSelected());
    }

    @Override protected void onDetachedFromWindow() {
        if (animation != null) animation.end();
        glyph.jumpToCurrentState();
        super.onDetachedFromWindow();
    }
}
