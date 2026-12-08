package studio.deepsink.study;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

/** Shows recognition and the single retained recording without occupying chat layout space. */
final class VoiceRecognitionPanel extends FrameLayout {
    private static final ExecutorService files = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "deepmilk-voice-drafts");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ProfileStore profile;
    private final Consumer<String> paste;
    private final Consumer<String> notice;
    private final LinearLayout capsule, loading, actions;
    private final Colors skin;
    private final SoftOutlineShadow shadow;
    private VoiceDraftStore.Draft draft;
    private DeepSeekClient.Request request;
    private long generation;
    private boolean busy, recovering, recoverAgain;

    VoiceRecognitionPanel(Context context, ProfileStore profile, Consumer<String> paste, Consumer<String> notice) {
        super(context);
        this.profile = profile;
        this.paste = paste;
        this.notice = notice;
        skin = colors(context);
        shadow = new SoftOutlineShadow(context);
        setClipChildren(false);
        setClipToPadding(false);
        setPadding(0, dp(context, 4), 0, dp(context, 8));
        capsule = new LinearLayout(context);
        capsule.setGravity(Gravity.CENTER);
        capsule.setMinimumWidth(dp(context, 108));
        capsule.setMinimumHeight(dp(context, 44));
        capsule.setPadding(dp(context, 8), 0, dp(context, 8), 0);
        var background = round(context, skin.card, 28, 0);
        background.setStroke(1, skin.dark ? 0xff323232 : 0xfff5f5f5);
        capsule.setBackground(background);
        addView(capsule, frame(context, WRAP, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        loading = new LinearLayout(context);
        loading.setGravity(Gravity.CENTER);
        ProgressBar spinner = new ProgressBar(context);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(skin.accent));
        spinner.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        loading.addView(spinner, linear(context, 16, 16));
        TextView status = text(context, AppLanguage.text("识别中"), 13, skin.ink, false);
        status.setSingleLine();
        status.setPadding(dp(context, 7), dp(context, 4), 0, dp(context, 4));
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        loading.addView(status, linear(context, WRAP, WRAP));
        capsule.addView(loading, linear(context, WRAP, WRAP));
        actions = new LinearLayout(context);
        actions.setGravity(Gravity.CENTER);
        ImageButton retry = glyphButton(context, R.drawable.reply_regenerate, AppLanguage.text("重试识别"), () -> {
            if (draft != null && !busy) start(draft, paste);
        });
        ImageButton discard = glyphButton(context, R.drawable.history_trash, AppLanguage.text("丢弃录音"), () -> {
            if (busy || draft == null) return;
            VoiceDraftStore.Draft removed = draft;
            long token = ++generation;
            draft = null;
            setVisibility(GONE);
            files.execute(() -> {
                boolean deleted = removed.discard();
                main.post(() -> {
                    if (token != generation) { recover(); return; }
                    if (!deleted) failed(removed, AppLanguage.text("无法丢弃录音，请重试"));
                    else recover();
                });
            });
        });
        int red = skin.dark ? 0xffff7676 : 0xffd74646;
        discard.setImageTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[0]},
                new int[]{skin.dark ? 0xffcc5555 : 0xffad3030, red}));
        actions.addView(retry, linear(context, 44, 44));
        actions.addView(discard, linear(context, 44, 44));
        capsule.addView(actions, linear(context, WRAP, WRAP));
        setVisibility(GONE);
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (child == capsule && !skin.dark) {
            shadow.draw(canvas, child.getLeft(), child.getTop(), child.getRight(), child.getBottom(),
                    dp(getContext(), 28), 9, 1, 1);
        }
        return super.drawChild(canvas, child, drawingTime);
    }

    void start(VoiceDraftStore.Draft audio, Consumer<String> accepted) {
        cancel();
        draft = audio;
        if (!profile.hasKey()) { failed(audio, AppLanguage.text("请先在调用管理中填写 API Key")); return; }
        long token = ++generation;
        busy = true;
        display(AppLanguage.text("识别中"));
        files.execute(() -> {
            VoiceDraftStore.claim(audio);
            main.post(() -> {
                if (generation == token && busy) recognize(audio, token, accepted);
            });
        });
    }

    private void recognize(VoiceDraftStore.Draft audio, long token, Consumer<String> accepted) {
        request = DeepSeekSpeech.transcribe(profile.credentials(), audio,
                message -> main.post(() -> {
                    if (generation == token && busy) capsule.setContentDescription(AppLanguage.text("识别中，") + message);
                }),
                (text, error) -> main.post(() -> {
                    if (generation != token || !busy) return;
                    request = null;
                    busy = false;
                    if (error != null) { failed(audio, error); return; }
                    draft = null;
                    setVisibility(GONE);
                    Context context = getContext().getApplicationContext();
                    files.execute(() -> {
                        try { VoiceDraftStore.complete(context, audio); }
                        catch (java.io.IOException ignored) { audio.discard(); }
                        main.post(this::recover);
                    });
                    accepted.accept(text);
                }));
    }

    void failed(VoiceDraftStore.Draft audio, String error) {
        if (request != null) request.cancel();
        request = null;
        long token = ++generation;
        draft = audio;
        busy = false;
        if (DeepSeekSpeech.NO_TEXT.equals(error)) {
            draft = null;
            setVisibility(GONE);
            files.execute(() -> { audio.discard(); main.post(this::recover); });
            notice.accept(DeepSeekSpeech.NO_TEXT);
            return;
        }
        String message = error + AppLanguage.text("，可重试或丢弃");
        display(message);
        retain(audio, token);
        notice.accept(message);
    }

    void cancel() {
        boolean interrupted = busy;
        ++generation;
        if (request != null) request.cancel();
        request = null;
        busy = false;
        if (draft != null) {
            display(AppLanguage.text("可重试或丢弃"));
            if (interrupted) retain(draft, generation);
        }
    }

    private void retain(VoiceDraftStore.Draft audio, long token) {
        Context context = getContext().getApplicationContext();
        files.execute(() -> {
            try {
                VoiceDraftStore.Draft retained = VoiceDraftStore.retain(context, audio);
                main.post(() -> {
                    if (token != generation || busy) { recover(); return; }
                    draft = retained;
                    if (draft == null) setVisibility(GONE);
                    else display(AppLanguage.text("可重试或丢弃"));
                });
            } catch (java.io.IOException failure) {
                main.post(() -> {
                    if (token == generation) notice.accept(AppLanguage.text("无法更新语音暂存，可重试或丢弃"));
                });
            }
        });
    }

    void keep(VoiceDraftStore.Draft audio) {
        if (audio != null) retain(audio, generation);
    }

    void recover() {
        if (busy || !isAttachedToWindow()) return;
        if (recovering) { recoverAgain = true; return; }
        recovering = true;
        long token = generation;
        Context context = getContext().getApplicationContext();
        files.execute(() -> {
            try {
                var pending = VoiceDraftStore.pending(context);
                main.post(() -> {
                    try {
                        if (!isAttachedToWindow() || busy) return;
                        if (token != generation) { recoverAgain = true; return; }
                        if (draft != null && pending.stream().anyMatch(item -> item.file().equals(draft.file()))) return;
                        if (pending.isEmpty()) { draft = null; setVisibility(GONE); return; }
                        draft = pending.get(0);
                        display(AppLanguage.text("可重试或丢弃"));
                    } finally { finishRecovery(); }
                });
            } catch (java.io.IOException failure) {
                main.post(this::finishRecovery);
            }
        });
    }

    private void finishRecovery() {
        recovering = false;
        if (recoverAgain) {
            recoverAgain = false;
            recover();
        }
    }

    private void display(String message) {
        capsule.setContentDescription(message);
        loading.setVisibility(busy ? VISIBLE : GONE);
        actions.setVisibility(busy ? GONE : VISIBLE);
        setVisibility(VISIBLE);
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); recover(); }
    @Override protected void onDetachedFromWindow() { cancel(); super.onDetachedFromWindow(); }
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (capsule == null) return;
        if (visibility == VISIBLE) recover(); else cancel();
    }
}
