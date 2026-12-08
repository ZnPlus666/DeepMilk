package studio.deepsink.study;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONException;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static studio.deepsink.study.Ui.*;

/** GitHub edition checks when Settings opens; only a manual check can open an update dialog. */
final class GitHubUpdates implements AutoCloseable {
    private final Activity activity;
    private final Consumer<String> notice;
    private final Consumer<Boolean> availability;
    private final BooleanSupplier canPrompt;
    private final GitHubUpdateState state = new GitHubUpdateState();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private GitHubUpdateRequest request;
    private Future<?> job;
    private Dialog dialog;
    private boolean closed;
    private int generation;

    GitHubUpdates(Activity activity, Consumer<String> notice, Consumer<Boolean> availability, BooleanSupplier canPrompt) {
        this.activity = activity;
        this.notice = notice;
        this.availability = availability;
        this.canPrompt = canPrompt;
    }

    boolean updateAvailable() { return state.available(); }

    void check(boolean manual) {
        if (!active()) return;
        if (manual && !state.promptRequested()) notice.accept(AppLanguage.text("正在检查更新…"));
        if (!state.begin(manual, SystemClock.elapsedRealtime())) return;
        if (manual) dismissDialog();
        int token = ++generation;
        GitHubUpdateRequest pending = new GitHubUpdateRequest();
        request = pending;
        main.postDelayed(() -> finish(token, null, new SocketTimeoutException()), 15000);
        job = worker.submit(() -> {
            GitHubReleaseFeed.Release release = null;
            Exception failure = null;
            try { release = GitHubReleaseFeed.find(pending.fetch(), BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME); }
            catch (Exception unavailable) { failure = unavailable; }
            GitHubReleaseFeed.Release result = release;
            Exception error = failure;
            main.post(() -> finish(token, result, error));
        });
    }

    private void finish(int token, GitHubReleaseFeed.Release release, Exception error) {
        if (!active() || token != generation || request == null) return;
        boolean prompt = state.finish(error == null ? release != null : null);
        cancel();
        if (error == null) availability.accept(state.available());
        if (!prompt || !canPrompt.getAsBoolean()) return;
        if (error != null) notice.accept(message(error));
        else if (release == null) notice.accept(AppLanguage.text("已是最新版本"));
        else showRelease(release);
    }

    private void showRelease(GitHubReleaseFeed.Release release) {
        Colors skin = colors(activity);
        LinearLayout body = card(AppLanguage.text("发现新版本"));
        TextView version = text(activity, release.name(), 16, skin.accentText, true);
        version.setGravity(Gravity.CENTER);
        version.setPadding(dp(activity, 18), 0, dp(activity, 18), dp(activity, 14));
        body.addView(version, linear(activity, MATCH, WRAP));
        TextView notes = text(activity, release.notes().isEmpty() ? AppLanguage.text("此版本未填写更新说明") : release.notes(), 14, skin.ink, false);
        notes.setPadding(dp(activity, 20), 0, dp(activity, 20), dp(activity, 16));
        notes.setLineSpacing(dp(activity, 4), 1);
        notes.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(notes, linear(activity, MATCH, WRAP));
        int maximum = Math.min(dp(activity, 260), Math.round(activity.getResources().getDisplayMetrics().heightPixels * .35f));
        notes.measure(android.view.View.MeasureSpec.makeMeasureSpec(dialogWidth(), android.view.View.MeasureSpec.AT_MOST),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
        body.addView(scroll, new LinearLayout.LayoutParams(MATCH, Math.min(maximum, notes.getMeasuredHeight())));
        LinearLayout buttons = new LinearLayout(activity);
        body.addView(buttons, linear(activity, MATCH, 54));
        buttons.addView(action(activity, AppLanguage.text("暂不更新"), 0, this::dismissDialog), new LinearLayout.LayoutParams(0, MATCH, 1));
        TextView download = action(activity, AppLanguage.text("下载更新"), 0, () -> {
            dismissDialog();
            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.download().toString()))); }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                notice.accept(AppLanguage.text("当前设备没有可用的浏览器"));
            }
        });
        download.setTextColor(skin.accentText);
        buttons.addView(download, new LinearLayout.LayoutParams(0, MATCH, 1));
        show(body);
    }

    private LinearLayout card(String title) {
        Colors skin = colors(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackground(round(activity, skin.card, 20, 0));
        body.setClipToOutline(true);
        TextView heading = text(activity, title, 16, skin.ink, true);
        heading.setGravity(Gravity.CENTER);
        body.addView(heading, linear(activity, MATCH, 61));
        return body;
    }

    private Dialog show(LinearLayout body) {
        Dialog next = new Dialog(activity);
        next.requestWindowFeature(Window.FEATURE_NO_TITLE);
        next.setContentView(body);
        next.show();
        Window window = next.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.58f);
            window.setLayout(dialogWidth(), WRAP);
        }
        dialog = next;
        return next;
    }

    private int dialogWidth() {
        return Math.min(dp(activity, 340), Math.round(activity.getResources().getDisplayMetrics().widthPixels * .88f));
    }

    private void dismissDialog() {
        if (dialog != null) { dialog.dismiss(); dialog = null; }
    }

    private static String message(Exception error) {
        if (error instanceof SocketTimeoutException) return AppLanguage.text("检查更新超时，请稍后重试");
        if (error instanceof GitHubUpdateRequest.HttpFailure http) {
            if (http.status == 403 || http.status == 429) return AppLanguage.text("GitHub 请求受限，请稍后重试");
            if (http.status == 404) return AppLanguage.text("暂未找到发布版本");
            return AppLanguage.text("GitHub 暂时不可用，请稍后重试");
        }
        if (error instanceof JSONException || error instanceof IllegalArgumentException)
            return AppLanguage.text("更新信息格式异常，请稍后重试");
        return AppLanguage.text("无法连接 GitHub，请检查网络后重试");
    }

    private boolean active() { return !closed && !activity.isDestroyed() && !activity.isFinishing(); }

    private void cancel() {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (job != null) { job.cancel(true); job = null; }
        if (request != null) { request.cancel(); request = null; }
    }

    @Override public void close() {
        closed = true;
        cancel();
        if (dialog != null) { dialog.dismiss(); dialog = null; }
        worker.shutdownNow();
    }
}
