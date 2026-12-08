package studio.deepsink.study;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import static studio.deepsink.study.Ui.*;

final class FontSizePage extends LinearLayout {
    private final TextView samplePrompt, sampleReply;
    private final SeekBar slider;
    private ChatFontSize choice;

    FontSizePage(Context context) {
        super(context);
        choice = ChatFontSize.read(context);
        Colors skin = colors(context);
        setOrientation(VERTICAL);
        setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 16));

        ScrollView preview = new ScrollView(context);
        preview.setVerticalScrollBarEnabled(false);
        LinearLayout messages = new LinearLayout(context);
        messages.setOrientation(VERTICAL);
        messages.setPadding(dp(context, 13), dp(context, 14), dp(context, 13), dp(context, 14));
        samplePrompt = text(context, AppLanguage.text("预览文字大小"), 16, skin.ink, false);
        samplePrompt.setPadding(dp(context, 13), dp(context, 9), dp(context, 13), dp(context, 9));
        samplePrompt.setBackground(round(context, skin.messageBubble(), 16, 0));
        LayoutParams promptPosition = linear(context, WRAP, WRAP);
        promptPosition.gravity = Gravity.END;
        messages.addView(samplePrompt, promptPosition);
        sampleReply = text(context, AppLanguage.text("可以拖动滑块来调整字体大小。\n\n如果在使用过程中存在问题或建议，欢迎反馈。"),
                16, skin.ink, false);
        sampleReply.setLineSpacing(dp(context, 4), 1f);
        LayoutParams replyPosition = linear(context, MATCH, WRAP);
        replyPosition.topMargin = dp(context, 16);
        messages.addView(sampleReply, replyPosition);
        preview.addView(messages, frame(context, MATCH, WRAP, Gravity.TOP));
        addView(preview, new LayoutParams(MATCH, 0, 1));

        LinearLayout options = new LinearLayout(context);
        options.setOrientation(VERTICAL);
        options.setPadding(dp(context, 13), dp(context, 8), dp(context, 13), dp(context, 8));
        options.setBackground(round(context, skin.card, 16, skin.border));
        Switch follow = new Switch(context);
        follow.setText(AppLanguage.text("跟随系统"));
        follow.setTextSize(15);
        follow.setTextColor(skin.ink);
        tintSwitch(follow, skin);
        follow.setChecked(choice.followSystem());
        options.addView(follow, linear(context, MATCH, 50));

        int trackInset = dp(context, 12);
        FrameLayout scaleLabels = new FrameLayout(context);
        scaleLabels.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        scaleLabels.setMinimumHeight(dp(context, 32));
        var smallPosition = frame(context, 16, 26, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        smallPosition.leftMargin = trackInset - dp(context, 8);
        scaleLabels.addView(sizeIcon(R.drawable.font_size_small, skin.ink), smallPosition);
        TextView standard = text(context, AppLanguage.text("标准"), 14, skin.ink, false);
        standard.setSingleLine();
        scaleLabels.addView(standard, frame(context, WRAP, WRAP, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        var largePosition = frame(context, 16, 26, Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        largePosition.rightMargin = trackInset - dp(context, 8);
        scaleLabels.addView(sizeIcon(R.drawable.font_size_large, skin.ink), largePosition);
        scaleLabels.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            float railWidth = right - left - 2f * trackInset;
            float position = trackInset + railWidth * ChatFontSize.STANDARD / ChatFontSize.maximumLevel();
            standard.setTranslationX(position - standard.getWidth() / 2f);
        });
        options.addView(scaleLabels, linear(context, MATCH, WRAP));

        slider = new FontRuler(context, skin, trackInset);
        slider.setContentDescription(AppLanguage.text("字体大小"));
        slider.setMax(ChatFontSize.maximumLevel());
        slider.setProgress(choice.level());
        options.addView(slider, linear(context, MATCH, 44));
        LayoutParams optionsPosition = linear(context, MATCH, WRAP);
        optionsPosition.topMargin = dp(context, 12);
        addView(options, optionsPosition);

        follow.setOnCheckedChangeListener((button, checked) -> select(new ChatFontSize(checked, choice.level())));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int level, boolean fromUser) {
                if (!fromUser || level == choice.level()) return;
                bar.performHapticFeedback(Build.VERSION.SDK_INT >= 34
                        ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
                select(new ChatFontSize(false, level));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        updatePreview();
    }

    private ImageView sizeIcon(int resource, int tint) {
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(resource);
        icon.setColorFilter(tint);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private void select(ChatFontSize next) {
        if (next.equals(choice)) return;
        choice = next;
        choice.save(getContext());
        updatePreview();
    }

    private void updatePreview() {
        choice.apply(samplePrompt, 16);
        choice.apply(sampleReply, 16);
        slider.setEnabled(!choice.followSystem());
        slider.setAlpha(choice.followSystem() ? .45f : 1f);
        if (Build.VERSION.SDK_INT >= 30) {
            slider.setStateDescription(choice.summary());
        }
    }

    private static final class FontRuler extends SeekBar {
        private final Paint rail = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float halfTick;

        FontRuler(Context context, Colors skin, int inset) {
            super(context);
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            setPadding(inset, 0, inset, 0);
            setProgressDrawable(new ColorDrawable(Color.TRANSPARENT));
            setTickMark(null);
            GradientDrawable knob = new GradientDrawable();
            knob.setShape(GradientDrawable.OVAL);
            knob.setColor(skin.accent);
            knob.setStroke(dp(context, 1), skin.border);
            knob.setSize(dp(context, 24), dp(context, 24));
            setThumb(knob);
            setThumbTintList(null);
            setThumbOffset(dp(context, 12));
            rail.setColor(skin.dark ? skin.hint : 0xffb7b7b7);
            rail.setStrokeWidth(dp(context, 1.5f));
            rail.setStrokeCap(Paint.Cap.ROUND);
            halfTick = dp(context, 4);
        }

        @Override protected synchronized void onDraw(Canvas canvas) {
            float left = getPaddingLeft();
            float right = getWidth() - getPaddingRight();
            float center = getHeight() / 2f;
            canvas.drawLine(left, center, right, center, rail);
            for (int level = 0; level <= getMax(); level++) {
                float x = left + (right - left) * level / getMax();
                canvas.drawLine(x, center - halfTick, x, center + halfTick, rail);
            }
            super.onDraw(canvas);
        }
    }
}
