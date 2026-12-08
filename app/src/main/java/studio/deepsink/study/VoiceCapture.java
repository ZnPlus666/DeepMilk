package studio.deepsink.study;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

final class VoiceCapture {
    record Result(VoiceDraftStore.Draft draft, String error) {}
    private final Thread worker;
    private volatile boolean stop, discard;
    private volatile long stoppedAt = -1;
    private volatile float level;
    private volatile String error;
    private VoiceDraftStore.Draft audio;

    static VoiceCapture start(Context context, Consumer<VoiceCapture> failed) {
        return new VoiceCapture(context.getApplicationContext(), failed);
    }

    private VoiceCapture(Context context, Consumer<VoiceCapture> failed) {
        worker = new Thread(() -> capture(context, failed), "deepmilk-mic");
        worker.start();
    }

    @SuppressLint("MissingPermission")
    private void capture(Context context, Consumer<VoiceCapture> failed) {
        AudioRecord recorder = null;
        File file = null;
        long began = -1, count = 0;
        try {
            if (stop) return;
            int minimum = AudioRecord.getMinBufferSize(VoiceDraftStore.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minimum <= 0) throw new IllegalStateException();
            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, VoiceDraftStore.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum, 4096));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException();
            if (stop) return;
            file = VoiceDraftStore.begin(context);
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.write(new byte[VoiceDraftStore.HEADER_SIZE]);
                if (stop) return;
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
                began = SystemClock.uptimeMillis();
                short[] samples = new short[512];
                ByteBuffer bytes = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
                while (!stop && count < VoiceDraftStore.MAX_PCM_BYTES) {
                    int n = recorder.read(samples, 0, samples.length, AudioRecord.READ_BLOCKING);
                    if (n <= 0) throw new IllegalStateException();
                    n = Math.min(n, (int) ((VoiceDraftStore.MAX_PCM_BYTES - count) / 2));
                    bytes.clear();
                    double power = 0;
                    for (int i = 0; i < n; i++) { int sample = samples[i]; power += sample * sample; bytes.putShort(samples[i]); }
                    level = (float) (Math.sqrt(power / n) / 32768);
                    output.write(bytes.array(), 0, n * 2);
                    count += n * 2L;
                }
            }
        } catch (Exception failure) {
            error = failure instanceof java.io.IOException ? failure.getMessage() : AppLanguage.text("无法录音，请检查麦克风权限及占用情况");
        } finally {
            level = 0;
            if (recorder != null) {
                try { recorder.stop(); } catch (RuntimeException ignored) {}
                recorder.release();
            }
            long end = stoppedAt >= 0 ? stoppedAt : SystemClock.uptimeMillis();
            if (file != null) try {
                VoiceDraftStore.Draft ready = VoiceDraftStore.finish(file, !discard && began >= 0 && end - began > 400 && count > 0);
                synchronized (this) {
                    if (discard && ready != null) ready.discard();
                    else audio = ready;
                }
            } catch (java.io.IOException failure) { error = failure.getMessage(); }
            if (!stop) failed.accept(this);
        }
    }

    float level() { return level; }
    String error() { return error; }

    synchronized void end(long releasedAt, Consumer<Result> result) {
        if (stoppedAt < 0) stoppedAt = releasedAt;
        if (result == null) {
            discard = true;
            if (audio != null) { audio.discard(); audio = null; }
        }
        stop = true;
        if (result == null) return;
        new Thread(() -> {
            try { worker.join(); result.accept(new Result(audio, error)); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }, "deepmilk-mic-finish").start();
    }
}
