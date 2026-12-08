package studio.deepsink.study;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.function.Consumer;

final class ReplySpeech {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech engine;
    private boolean ready;
    private boolean closed;
    private int request;
    private String lastUtterance;
    private String pending;
    private Runnable started;
    private Consumer<Boolean> finished;

    ReplySpeech(Context context) {
        this.context = context.getApplicationContext();
    }

    void play(String text, Runnable onStarted, Consumer<Boolean> onFinished) {
        stop();
        if (closed) return;
        pending = text;
        started = onStarted;
        finished = onFinished;
        if (engine == null) engine = new TextToSpeech(context, status -> main.post(() -> initialize(status)));
        else if (ready) startPending();
    }

    void stop() {
        request++;
        pending = lastUtterance = null;
        started = null;
        finished = null;
        if (engine != null && ready) engine.stop();
    }

    void close() {
        stop();
        closed = true;
        if (engine != null) engine.shutdown();
        engine = null;
    }

    private void initialize(int status) {
        if (closed || engine == null) return;
        if (status != TextToSpeech.SUCCESS) {
            engine.shutdown();
            engine = null;
            complete(true);
            return;
        }
        ready = true;
        if (engine.setLanguage(Locale.SIMPLIFIED_CHINESE) < 0) engine.setLanguage(Locale.getDefault());
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {
                main.post(() -> {
                    if (started == null || id == null || !id.startsWith(request + "-")) return;
                    Runnable callback = started;
                    started = null;
                    callback.run();
                });
            }
            @Override public void onDone(String id) {
                main.post(() -> {
                    if (lastUtterance != null && lastUtterance.equals(id)) complete(false);
                });
            }
            @Override public void onError(String id) {
                main.post(() -> {
                    if (engine != null && id != null && id.startsWith(request + "-")) {
                        engine.stop();
                        complete(true);
                    }
                });
            }
        });
        startPending();
    }

    private void startPending() {
        if (pending == null) return;
        String text = pending;
        pending = null;
        int maxLength = TextToSpeech.getMaxSpeechInputLength();
        for (int start = 0; start < text.length();) {
            int end = Math.min(text.length(), start + maxLength);
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            String id = request + "-" + end;
            if (end == text.length()) lastUtterance = id;
            if (engine.speak(text.substring(start, end), TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
                engine.stop();
                complete(true);
                return;
            }
            start = end;
        }
    }

    private void complete(boolean failed) {
        Consumer<Boolean> callback = finished;
        started = null;
        finished = null;
        pending = lastUtterance = null;
        if (callback != null) callback.accept(failed);
    }
}
