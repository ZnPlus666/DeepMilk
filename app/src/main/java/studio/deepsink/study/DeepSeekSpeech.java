package studio.deepsink.study;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.FileInputStream;
import java.net.SocketTimeoutException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class DeepSeekSpeech {
    static final String NO_TEXT = "未识别到文字";
    private static final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "deepmilk-asr-deadline");
        thread.setDaemon(true);
        return thread;
    });

    static DeepSeekClient.Request transcribe(ProfileStore.Credentials credentials, VoiceDraftStore.Draft draft,
                                             Consumer<String> progress, BiConsumer<String, String> done) {
        DeepSeekClient.Request request = new DeepSeekClient.Request();
        new Thread(() -> {
            AtomicBoolean finished = new AtomicBoolean();
            java.util.concurrent.ScheduledFuture<?> deadline = null;
            VoiceAudioEncoding.Upload upload = null;
            String text = "", error = null;
            try {
                int timeout = AdvancedApi.recognitionTimeout();
                deadline = deadlines.schedule(() -> {
                    if (!request.isCancelled() && finished.compareAndSet(false, true)) {
                        request.cancel();
                        done.accept("", AppLanguage.text("语音识别超时"));
                    }
                }, timeout, TimeUnit.MILLISECONDS);
                progress.accept(AppLanguage.text("正在准备语音…"));
                upload = VoiceAudioEncoding.prepare(draft, request);
                request.checkCancelled();
                progress.accept(AppLanguage.text("正在上传语音…"));
                try (FileInputStream input = new FileInputStream(upload.file())) {
                    JSONObject result = DeepSeekHttp.upload(AdvancedApi.Kind.ASR,
                            DeepSeekHttp.serviceUrl(credentials.endpoint(), "/v1/tools/asr"), credentials.apiKey(),
                            null, upload.file().getName(), upload.type(), input, upload.file().length(), false,
                            timeout, request, () -> progress.accept(AppLanguage.text("正在识别语音…")));
                    text = result.optString("text", "").trim();
                    if (text.isEmpty()) error = NO_TEXT;
                }
            } catch (SocketTimeoutException failure) {
                error = AppLanguage.text("语音识别超时");
            } catch (DeepSeekHttp.Failure failure) {
                error = failure.getMessage();
            } catch (Exception failure) {
                error = AppLanguage.text("语音识别失败，请检查网络及语音接口");
            } finally {
                if (deadline != null) deadline.cancel(false);
                if (upload != null) upload.close();
            }
            if (!request.isCancelled() && finished.compareAndSet(false, true)) done.accept(text, error);
        }, "deepmilk-asr").start();
        return request;
    }

    static DeepSeekClient.Request play(ProfileStore.Credentials credentials, String text, String voice,
                                       Runnable started, Consumer<String> finished) {
        DeepSeekClient.Request request = new DeepSeekClient.Request();
        new Thread(() -> playStream(credentials, text, voice, request, started, finished), "deepmilk-tts").start();
        return request;
    }

    private static void playStream(ProfileStore.Credentials credentials, String text, String voice,
                                   DeepSeekClient.Request request, Runnable started, Consumer<String> finished) {
        String error = null;
        AudioTrack track = null;
        try {
            String key = credentials.apiKey();
            int sampleRate = AdvancedApi.speechRate();
            int size = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (size <= 0) throw new IOException("PCM playback unavailable");
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(size, sampleRate / 2)).build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) throw new IOException("PCM playback unavailable");
            boolean playing = false;
            long frames = 0;
            for (int start = 0; start < text.length();) {
                int end = chunkEnd(text, start);
                request.checkCancelled();
                JSONObject payload = new JSONObject().put("text", text.substring(start, end)).put("voice_id", voice)
                        .put("format", "pcm").put("filter_markdown", true);
                HttpURLConnection connection = DeepSeekHttp.jsonRequest(AdvancedApi.Kind.TTS,
                        DeepSeekHttp.serviceUrl(credentials.endpoint(), "/v1/tools/tts"), key, payload, 90_000, request);
                try {
                    DeepSeekHttp.checkStatus(connection);
                    String type = connection.getContentType();
                    if (type != null && (type.startsWith("application/json") || type.startsWith("text/"))) {
                        throw new IOException("PCM response expected");
                    }
                    try (var audio = connection.getInputStream()) {
                        byte[] buffer = new byte[4096];
                        int carry = 0, count;
                        while ((count = audio.read(buffer, carry, buffer.length - carry)) >= 0) {
                            request.checkCancelled();
                            int available = count + carry, aligned = available & ~1;
                            if (aligned > 0 && !playing) {
                                track.play();
                                playing = true;
                            }
                            for (int offset = 0; offset < aligned;) {
                                request.checkCancelled();
                                int written = track.write(buffer, offset, aligned - offset, AudioTrack.WRITE_BLOCKING);
                                if (written <= 0) throw new IOException("PCM write failed");
                                if (frames == 0) started.run();
                                frames += written / 2;
                                offset += written;
                            }
                            carry = available - aligned;
                            if (carry != 0) buffer[0] = buffer[aligned];
                        }
                        if (carry != 0) throw new IOException("Incomplete PCM frame");
                    }
                } finally { request.close(connection); }
                start = end;
            }
            if (!playing) throw new IOException("Empty PCM stream");
            long deadline = SystemClock.uptimeMillis() + 2000;
            while (!request.isCancelled() && Integer.toUnsignedLong(track.getPlaybackHeadPosition()) < frames
                    && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20);
        } catch (DeepSeekHttp.Failure failure) {
            error = failure.getMessage();
        } catch (Exception failure) {
            error = AppLanguage.text("暂时无法联网朗读，请检查语音接口后重试");
        } finally {
            if (track != null) {
                try { track.pause(); track.flush(); }
                catch (IllegalStateException ignored) { }
                track.release();
            }
        }
        if (!request.isCancelled()) finished.accept(error);
    }

    static int chunkEnd(String text, int start) {
        int end = Math.min(text.length(), start + 4000);
        if (end < text.length()) {
            int newline = text.lastIndexOf('\n', end - 1);
            if (newline > start + 2500) end = newline + 1;
            if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
        }
        return end;
    }

    private DeepSeekSpeech() {}
}
