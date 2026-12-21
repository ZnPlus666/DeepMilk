package studio.deepsink.study;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

// A transfer owns its network call and worker. A late callback cannot cancel a newer transfer.
final class HistoryTransferDialog {
    private final Activity activity;
    private final Dialog dialog;
    private final TextView cancelButton;
    private Future<?> job;
    private final String operation;
    private final TextView heading;
    private final TextView status;
    private final ProgressBar bar;
    private final TextView confirm;
    private long lastUpdate;
    private boolean completed;

    final HistoryFetch fetch = new HistoryFetch();

    void submit(ExecutorService executor, Runnable work) {
        if (!fetch.cancelled()) job = executor.submit(work);
    }

    private void cancel() {
        fetch.cancel();
        if (job != null) job.cancel(true);
    }

    void dispose() {
        cancel();
        dialog.dismiss();
    }

    void saving() {
        dialog.setCancelable(false);
        cancelButton.setVisibility(View.GONE);
        render(0, -1, AppLanguage.text("正在保存导入结果…"));
    }

    void allowCancel() {
        cancelButton.setVisibility(View.VISIBLE);
        dialog.setCancelable(true);
        dialog.setOnCancelListener(d -> {
            if (!completed) cancel();
        });
    }

    HistoryTransferDialog(Activity activity, View root, String operation, String initialStatus,
                          Consumer<HistoryTransferDialog> onDismiss) {
        this.activity = activity;
        Colors skin = colors(activity);
        dialog = new Dialog(activity);
        cancelButton = action(activity, AppLanguage.text("取消"), 0, dialog::cancel);
        this.operation = operation;
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        heading = text(activity, operation + AppLanguage.text("中，请勿关闭应用"), 16, skin.ink, true);
        LinearLayout panel = SettingsPage.dialogCard(activity, heading);
        bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setIndeterminateTintList(ColorStateList.valueOf(skin.accent));
        bar.setProgressTintList(ColorStateList.valueOf(skin.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(skin.border));
        var barLayout = linear(activity, MATCH, 9);
        barLayout.leftMargin = barLayout.rightMargin = dp(activity, 18);
        panel.addView(bar, barLayout);

        status = text(activity, "", 14, skin.hint, false);
        status.setGravity(Gravity.CENTER);
        var statusLayout = linear(activity, MATCH, WRAP);
        statusLayout.leftMargin = statusLayout.rightMargin = dp(activity, 18);
        statusLayout.bottomMargin = dp(activity, 16);
        panel.addView(status, statusLayout);

        confirm = action(activity, AppLanguage.text("确定"), 0, dialog::dismiss);
        confirm.setTextColor(skin.accentText);
        panel.addView(confirm, linear(activity, MATCH, 54));
        confirm.setVisibility(View.GONE);
        cancelButton.setVisibility(View.GONE);
        cancelButton.setTextColor(skin.hint);
        panel.addView(cancelButton, linear(activity, MATCH, 54));

        dialog.setOnDismissListener(ignored -> onDismiss.accept(this));
        render(0, -1, initialStatus);
        SettingsPage.showCardDialog(root, dialog, panel, false);
    }

    void progress(long current, long total, String message) {
        long now = android.os.SystemClock.uptimeMillis();
        if (current != 0 && current != total && now - lastUpdate < 80) return;
        lastUpdate = now;
        activity.runOnUiThread(() -> render(current, total, message));
    }

    private void render(long current, long total, String message) {
        if (activity.isDestroyed() || fetch.cancelled() || completed) return;
        bar.setIndeterminate(total <= 0);
        if (total > 0) bar.setProgress((int) Math.min(1000, current * 1000 / total));
        status.setText(message);
    }

    void complete(int success, int failed, int skipped, String details) {
        String summary = AppLanguage.text("成功 ") + success + AppLanguage.text(" 个，失败 ") + failed + AppLanguage.text(" 个");
        if (skipped > 0) summary += AppLanguage.text("\n跳过 ") + skipped + AppLanguage.text(" 个重复会话");
        finish(failed >= 0, failed < 0 ? details : details == null ? summary : summary + "\n" + details);
    }

    void finish(boolean success, String message) {
        if (activity.isDestroyed() || activity.isFinishing() || fetch.cancelled() || completed) return;
        completed = true;
        cancelButton.setVisibility(View.GONE);
        heading.setText(operation + (success ? AppLanguage.text("完成") : AppLanguage.text("失败")));
        bar.setVisibility(View.GONE);
        var layout = (LinearLayout.LayoutParams) status.getLayoutParams();
        layout.topMargin = 0;
        layout.bottomMargin = dp(activity, 9);
        status.setLayoutParams(layout);
        status.setText(message);
        confirm.setVisibility(View.VISIBLE);
        confirm.requestFocus();
    }
}
