package studio.deepsink.study;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;

import static studio.deepsink.study.Ui.*;

final class VoicePicker extends FrameLayout {
    static final String[] NAMES = {"海星", "暗潮"};
    private static final String[] SUBTITLES = {"俏皮甜美", "低沉浑厚"};

    static int fromPreference(int saved) { return saved == 3 ? 1 : 0; }
    static int toPreference(int selection) { return selection + 2; }
    static String cloudVoice(int saved) { return fromPreference(saved) == 1 ? "tide" : "stella"; }

    private final FluidBlobView preview;
    private final TextView name;
    private final TextView subtitle;
    private final FrameLayout[] dots = new FrameLayout[NAMES.length];
    private int index;
    private float downX;
    private float downY;

    static int heightFor(Context context, int availableHeight) {
        return Math.min(dp(context, 610), Math.round(availableHeight * .66f));
    }

    VoicePicker(Context c, String title, int selected, IntConsumer confirm, Runnable close) {
        super(c);
        Colors skin = colors(c);
        setClickable(true);
        setBackground(round(c, skin.card, 24, 0));

        TextView heading = text(c, title, 16, skin.ink, true);
        heading.setGravity(Gravity.CENTER);
        addView(heading, frame(c, MATCH, 58, Gravity.TOP));
        FrameLayout.LayoutParams closeParams = frame(c, 30, 30, Gravity.TOP | Gravity.END);
        closeParams.topMargin = dp(c, 11);
        closeParams.rightMargin = dp(c, 13);
        ImageButton closeButton = icon(c, R.drawable.study_close, AppLanguage.text("关闭"), close);
        closeButton.setBackground(ripple(c, skin.subtle, 18));
        closeButton.setPadding(dp(c, 7), dp(c, 7), dp(c, 7), dp(c, 7));
        addView(closeButton, closeParams);

        LinearLayout pager = new LinearLayout(c);
        pager.setOrientation(LinearLayout.VERTICAL);
        pager.setGravity(Gravity.CENTER);
        preview = new FluidBlobView(c);
        pager.addView(preview, linear(c, 206, 120));
        name = text(c, "", 17, skin.ink, false);
        name.setGravity(Gravity.CENTER);
        pager.addView(name, linear(c, MATCH, 29));
        subtitle = text(c, "", 13, skin.hint, false);
        subtitle.setGravity(Gravity.CENTER);
        pager.addView(subtitle, linear(c, MATCH, 22));
        pager.setOnTouchListener(this::swipe);
        addView(pager, frame(c, MATCH, WRAP, Gravity.CENTER));

        LinearLayout indicators = new LinearLayout(c);
        indicators.setGravity(Gravity.CENTER);
        for (int i = 0; i < dots.length; i++) {
            final int item = i;
            FrameLayout hit = new FrameLayout(c);
            hit.setOnClickListener(view -> select(item, false));
            hit.setContentDescription(AppLanguage.text(NAMES[i]));
            hit.addView(new View(c), frame(c, 6, 6, Gravity.CENTER));
            indicators.addView(hit, linear(c, 26, 38));
            dots[i] = hit;
        }
        FrameLayout.LayoutParams dotParams = frame(c, MATCH, 38, Gravity.BOTTOM);
        dotParams.bottomMargin = dp(c, 119);
        addView(indicators, dotParams);

        TextView button = action(c, AppLanguage.text("确认"), skin.accent, () -> confirm.accept(index));
        button.setTextColor(skin.onAccent());
        FrameLayout.LayoutParams confirmParams = frame(c, MATCH, 47, Gravity.BOTTOM);
        confirmParams.leftMargin = confirmParams.rightMargin = dp(c, 23);
        confirmParams.bottomMargin = dp(c, 15);
        addView(button, confirmParams);
        select(selected, true);
    }

    private boolean swipe(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                name.animate().cancel();
                subtitle.animate().cancel();
                return true;
            case MotionEvent.ACTION_MOVE:
                float movement = event.getX() - downX;
                boolean atEdge = movement > 0 && index == 0
                        || movement < 0 && index == dots.length - 1;
                moveLabels(movement * (atEdge ? .13f : .65f));
                return true;
            case MotionEvent.ACTION_UP:
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (Math.abs(dx) > dp(getContext(), 32) && Math.abs(dx) > Math.abs(dy)) {
                    select(Math.max(0, Math.min(dots.length - 1, index + (dx < 0 ? 1 : -1))), false);
                } else {
                    settleLabels();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                settleLabels();
                return true;
            default:
                return true;
        }
    }

    private void select(int item, boolean immediate) {
        if (!immediate && item != index) {
            moveLabels(dp(getContext(), item > index ? 78 : -78));
        }
        index = item;
        preview.setPalette(toPreference(item), immediate);
        name.setText(AppLanguage.text(NAMES[item]));
        subtitle.setText(AppLanguage.text(SUBTITLES[item]));
        Colors skin = colors(getContext());
        for (int i = 0; i < dots.length; i++) {
            dots[i].setSelected(i == item);
            dots[i].getChildAt(0).setBackground(round(getContext(),
                    i == item ? skin.accent : skin.dark ? 0xff626265 : 0xffd4d4d8, 6, 0));
        }
        if (!immediate) settleLabels();
    }

    private void moveLabels(float x) {
        name.setTranslationX(x);
        subtitle.setTranslationX(x);
    }

    private void settleLabels() {
        name.animate().translationX(0).setDuration(245).setInterpolator(EASE_OUT).start();
        subtitle.animate().translationX(0).setDuration(245).setInterpolator(EASE_OUT).start();
    }
}
