package studio.deepsink.study;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

final class SearchSourcesSheet extends Dialog {
    private final LinearLayout panel;
    private boolean closing;

    SearchSourcesSheet(Context context, List<ReplySources.Source> sources, Consumer<String> open) {
        super(context);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Colors skin = colors(context);
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        var background = round(context, skin.card, 21, 0);
        float corner = dp(context, 21);
        background.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        panel.setBackground(background);
        panel.setClipToOutline(true);

        FrameLayout header = new FrameLayout(context);
        TextView heading = text(context, AppLanguage.text("搜索结果"), 18, skin.ink, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        header.addView(heading, frame(context, WRAP, WRAP, Gravity.CENTER));
        ImageButton close = glyphButton(context, R.drawable.study_close, AppLanguage.text("关闭搜索结果"), this::dismiss);
        close.setBackground(new InsetDrawable(ripple(context, skin.subtle, 13), dp(context, 7)));
        close.setPadding(dp(context, 13), dp(context, 13), dp(context, 13), dp(context, 13));
        FrameLayout.LayoutParams closeParams = frame(context, 40, 40, Gravity.END | Gravity.CENTER_VERTICAL);
        closeParams.rightMargin = dp(context, 16);
        header.addView(close, closeParams);
        panel.addView(header, linear(context, MATCH, 62));

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(context, 8), dp(context, 9), dp(context, 8), dp(context, 24));
        for (ReplySources.Source source : sources) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(context, 10), dp(context, 13), dp(context, 10), dp(context, 14));
            row.setBackground(ripple(context, 0, 12));
            row.setOnClickListener(v -> open.accept(source.url()));
            LinearLayout metadata = new LinearLayout(context);
            metadata.setGravity(Gravity.CENTER_VERTICAL);
            metadata.addView(SourceLogos.create(context, source), linear(context, 22, 22));
            TextView site = text(context, source.site(), 14, skin.ink, true);
            site.setSingleLine();
            site.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams siteParams = linear(context, WRAP, WRAP);
            siteParams.leftMargin = dp(context, 8);
            site.setMaxWidth(dp(context, 136));
            metadata.addView(site, siteParams);
            if (!source.date().isEmpty()) {
                String label = source.date().matches("\\d{4}-\\d{2}-\\d{2}") ? source.date().replace('-', '/') : source.date();
                TextView date = text(context, label, 13, skin.hint, false);
                date.setSingleLine();
                date.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(0, WRAP, 1);
                dateParams.leftMargin = dp(context, 8);
                metadata.addView(date, dateParams);
            } else metadata.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
            TextView badge = text(context, Integer.toString(source.number()), 11, skin.hint, false);
            badge.setGravity(Gravity.CENTER);
            var badgeBackground = round(context, skin.subtle, 10, 0);
            badgeBackground.setStroke(1, skin.dark ? 0xff48484b : 0xffe4e4e6);
            badge.setBackground(badgeBackground);
            metadata.addView(badge, linear(context, 20, 20));
            row.addView(metadata, linear(context, MATCH, 26));
            TextView title = text(context, source.title(), 16, skin.ink, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleParams = linear(context, MATCH, WRAP);
            titleParams.topMargin = dp(context, 9);
            row.addView(title, titleParams);
            if (!source.snippet().isEmpty()) {
                TextView detail = text(context, source.snippet(), 14, skin.hint, false);
                detail.setMaxLines(2);
                detail.setLineSpacing(dp(context, 2), 1);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams detailParams = linear(context, MATCH, WRAP);
                detailParams.topMargin = dp(context, 7);
                row.addView(detail, detailParams);
            }
            LinearLayout.LayoutParams rowParams = linear(context, MATCH, WRAP);
            rowParams.bottomMargin = dp(context, 4);
            list.addView(row, rowParams);
        }
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        setContentView(panel);
        setCanceledOnTouchOutside(true);
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window == null) return;
        window.setWindowAnimations(0);
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setGravity(Gravity.BOTTOM);
        int screen = getContext().getResources().getDisplayMetrics().heightPixels;
        window.setLayout(MATCH, Math.round(screen * .92f));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.30f);
        panel.setTranslationY(screen * .40f);
        panel.setAlpha(.65f);
        panel.animate().translationY(0).alpha(1).setDuration(245).setInterpolator(EASE_OUT).start();
    }

    @Override public void dismiss() {
        if (closing) return;
        if (!isShowing() || !panel.isAttachedToWindow()) {
            super.dismiss();
            return;
        }
        closing = true;
        panel.animate().cancel();
        panel.animate().translationY(panel.getHeight() * .45f).alpha(0).setDuration(175)
                .withEndAction(() -> super.dismiss()).start();
    }
}
