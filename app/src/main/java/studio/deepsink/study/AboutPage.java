package studio.deepsink.study;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import static studio.deepsink.study.Ui.*;

/** GitHub edition application information and bundled third-party acknowledgements. */
final class AboutPage {
    private static final String EMAIL = "HarryZinc666@outlook.com";
    private final Context context;
    private final Colors skin;
    private final Consumer<String> notice;

    private AboutPage(Context context, Consumer<String> notice) {
        this.context = context;
        this.skin = colors(context);
        this.notice = notice;
    }

    static void addTo(LinearLayout parent, Consumer<String> notice) {
        new AboutPage(parent.getContext(), notice).populate(parent);
    }

    private void populate(LinearLayout parent) {
        LinearLayout identity = column();
        identity.setGravity(Gravity.CENTER_HORIZONTAL);
        identity.setPadding(dp(context, 24), dp(context, 24), dp(context, 24), dp(context, 24));
        ImageView logo = new ImageView(context);
        logo.setImageDrawable(context.getApplicationInfo().loadIcon(context.getPackageManager()));
        logo.setBackground(round(context, android.graphics.Color.WHITE, 18, 0));
        logo.setClipToOutline(true);
        logo.setContentDescription(context.getString(R.string.app_name));
        identity.addView(logo, linear(context, 72, 72));
        TextView name = centered(context.getString(R.string.app_name), 21, skin.ink, true);
        name.setPadding(0, dp(context, 12), 0, 0);
        identity.addView(name, linear(context, MATCH, WRAP));
        TextView version = centered(AppLanguage.text("版本 ") + BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）", 13, skin.hint, false);
        version.setPadding(0, dp(context, 5), 0, 0);
        identity.addView(version, linear(context, MATCH, WRAP));
        TextView description = centered(context.getString(R.string.about_description), 14, skin.hint, false);
        description.setPadding(0, dp(context, 18), 0, 0);
        description.setLineSpacing(dp(context, 3), 1);
        identity.addView(description, linear(context, MATCH, WRAP));
        parent.addView(identity, linear(context, MATCH, WRAP));

        String repository = context.getString(R.string.about_repository_url).trim().replaceFirst("/+$", "");
        LinearLayout links = card(parent);
        row(links, AppLanguage.text("项目地址"), repository.isEmpty() ? AppLanguage.text("待配置") : "GitHub", false, () -> openRepository(repository, false));
        row(links, AppLanguage.text("问题反馈"), repository.isEmpty() ? AppLanguage.text("待配置") : "Issues", false, () -> openRepository(repository, true));
        row(links, AppLanguage.text("联系邮箱"), EMAIL, false, this::copyEmail);
        LinearLayout information = card(parent);
        String license = context.getString(R.string.about_project_license_name).trim();
        row(information, AppLanguage.text("开源协议"), license.isEmpty() ? AppLanguage.text("待确定") : license, this::showProjectLicense);
        row(information, AppLanguage.text("第三方组件与致谢"), "", this::showAcknowledgements);
    }

    private void openRepository(String repository, boolean issues) {
        if (repository.isEmpty()) { notice.accept(AppLanguage.text("项目仓库地址尚未配置")); return; }
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(repository + (issues ? "/issues" : ""))));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            notice.accept(AppLanguage.text("无法打开链接，请检查浏览器设置"));
        }
    }

    private void copyEmail() {
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (clipboard == null) { notice.accept(AppLanguage.text("暂时无法复制邮箱")); return; }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText(AppLanguage.text("联系邮箱"), EMAIL));
            notice.accept(AppLanguage.text("邮箱已复制"));
        } catch (SecurityException unavailable) { notice.accept(AppLanguage.text("暂时无法复制邮箱")); }
    }

    private void showProjectLicense() {
        String asset = context.getString(R.string.about_project_license_asset).trim();
        if (!asset.isEmpty()) showAsset(AppLanguage.text("开源协议"), asset);
        else {
            String name = context.getString(R.string.about_project_license_name).trim();
            showText(AppLanguage.text("开源协议"), (name.isEmpty() ? AppLanguage.text("项目开源协议尚未确定。") : AppLanguage.text("项目开源协议：") + name + AppLanguage.text("。完整许可文本尚未配置。"))
                    + AppLanguage.text("\n\n第三方组件的许可证可在“第三方组件与致谢”中查看。"), 150);
        }
    }

    private void showAcknowledgements() {
        LinearLayout list = column();
        row(list, "chat-demo", "MIT", () -> showAsset("chat-demo", "licenses/Chat-Demo-MIT.txt"));
        row(list, "Markwon", "Apache-2.0", () -> showAsset("Markwon", "licenses/Markwon-Apache-2.0.txt"));
        row(list, "CommonMark", "BSD-2-Clause", () -> showAsset("CommonMark", "licenses/CommonMark-BSD-2-Clause.txt"));
        row(list, "CodeView", "MIT", () -> showAsset("CodeView", "licenses/CodeView-MIT.txt"));
        showDialog(AppLanguage.text("第三方组件与致谢"), list, 200);
    }

    private void showAsset(String title, String asset) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(context.getAssets().open(asset), StandardCharsets.UTF_8))) {
            StringBuilder content = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) content.append(buffer, 0, count);
            showText(title, content.toString(), 420);
        } catch (IOException unavailable) { notice.accept(AppLanguage.text("无法读取许可文本")); }
    }

    private void showText(String title, String value, int height) {
        TextView text = text(context, value, 14, skin.ink, false);
        text.setPadding(dp(context, 18), dp(context, 5), dp(context, 18), dp(context, 14));
        text.setLineSpacing(dp(context, 3), 1);
        text.setTextIsSelectable(true);
        showDialog(title, text, height);
    }

    private void showDialog(String title, View content, int height) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body = column();
        body.setBackground(round(context, skin.card, 20, 0));
        body.setClipToOutline(true);
        TextView heading = centered(title, 16, skin.ink, true);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setPadding(dp(context, 15), 0, dp(context, 15), 0);
        body.addView(heading, linear(context, MATCH, 61));
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(content, linear(context, MATCH, WRAP));
        int available = Math.round(context.getResources().getDisplayMetrics().heightPixels * .55f);
        body.addView(scroll, new LinearLayout.LayoutParams(MATCH, Math.min(dp(context, height), available)));
        TextView close = action(context, AppLanguage.text("关闭"), 0, dialog::dismiss);
        close.setTextColor(skin.accentText);
        body.addView(close, linear(context, MATCH, 54));
        dialog.setContentView(body);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.58f);
            window.setLayout(Math.min(dp(context, 340), Math.round(context.getResources().getDisplayMetrics().widthPixels * .88f)), WRAP);
        }
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setBackground(round(context, skin.card, 16, 0));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams position = linear(context, MATCH, WRAP);
        position.topMargin = dp(context, 14);
        parent.addView(card, position);
        return card;
    }

    private void row(LinearLayout parent, String label, String summary, Runnable tap) {
        row(parent, label, summary, true, tap);
    }

    private void row(LinearLayout parent, String label, String summary, boolean chevron, Runnable tap) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 15), 0, dp(context, 10), 0);
        TextView title = text(context, label, 15, skin.ink, false);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        boolean email = EMAIL.equals(summary);
        row.addView(title, email ? linear(context, WRAP, MATCH)
                : new LinearLayout.LayoutParams(0, MATCH, 1));
        if (!summary.isEmpty()) {
            TextView value = text(context, summary, 13, skin.hint, false);
            value.setSingleLine(true);
            if (email) {
                value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                value.setPadding(dp(context, 8), 0, 0, 0);
                // Fit the complete address, including on narrow screens and at larger UI sizes.
                float preferredSize = value.getTextSize();
                value.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    int available = right - left - value.getPaddingLeft() - value.getPaddingRight();
                    float naturalWidth = value.getPaint().measureText(EMAIL) * preferredSize / value.getTextSize();
                    if (available <= 0 || naturalWidth <= 0) return;
                    float fittedSize = preferredSize * Math.min(1f, available / naturalWidth);
                    if (Math.abs(value.getTextSize() - fittedSize) > .1f)
                        value.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, fittedSize);
                });
                row.addView(value, new LinearLayout.LayoutParams(0, MATCH, 1));
            } else {
                value.setEllipsize(android.text.TextUtils.TruncateAt.END);
                value.setMaxWidth(dp(context, 164));
                row.addView(value, linear(context, WRAP, MATCH));
            }
        }
        if (chevron) {
            ImageView arrow = new ImageView(context);
            arrow.setImageResource(R.drawable.study_next);
            arrow.setColorFilter(skin.hint);
            row.addView(arrow, linear(context, 16, 16));
        }
        row.setBackground(ripple(context, 0, 12));
        row.setOnClickListener(view -> tap.run());
        parent.addView(row, linear(context, MATCH, 50));
    }

    private TextView centered(String value, int size, int color, boolean bold) {
        TextView label = text(context, value, size, color, bold);
        label.setGravity(Gravity.CENTER);
        return label;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }
}
