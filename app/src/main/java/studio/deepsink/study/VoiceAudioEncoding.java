package studio.deepsink.study;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

final class VoiceAudioEncoding {
    record Upload(File file, String type, boolean temporary) {
        void close() { if (temporary) file.delete(); }
    }

    static Upload prepare(VoiceDraftStore.Draft draft, DeepSeekClient.Request request) throws IOException {
        Upload wav = new Upload(draft.file(), "audio/wav", false);
        if (Build.VERSION.SDK_INT < 29 || AdvancedApi.custom(AdvancedApi.Kind.ASR)) return wav;
        File output = new File(draft.file().getParentFile(), draft.file().getName() + "-" + java.util.UUID.randomUUID() + ".ogg");
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean started = false, complete = false;
        long deadline = SystemClock.elapsedRealtime() + 8000;
        try (RandomAccessFile input = new RandomAccessFile(draft.file(), "r")) {
            codec = MediaCodec.createEncoderByType("audio/opus");
            MediaFormat format = MediaFormat.createAudioFormat("audio/opus", VoiceDraftStore.RATE, 1);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 24_000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            input.seek(VoiceDraftStore.HEADER_SIZE);
            byte[] samples = new byte[640];
            long frames = 0;
            boolean eos = false;
            int track = -1;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!complete) {
                request.checkCancelled();
                if (SystemClock.elapsedRealtime() > deadline) break;
                if (!eos) {
                    int index = codec.dequeueInputBuffer(10_000);
                    if (index >= 0) {
                        ByteBuffer buffer = codec.getInputBuffer(index);
                        if (buffer == null) throw new IOException(AppLanguage.text("编码器不可用"));
                        buffer.clear();
                        int count = input.read(samples, 0, Math.min(samples.length, buffer.remaining()));
                        if (count < 0) {
                            codec.queueInputBuffer(index, 0, 0, frames * 1_000_000 / VoiceDraftStore.RATE,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            eos = true;
                        } else {
                            buffer.put(samples, 0, count);
                            codec.queueInputBuffer(index, 0, count, frames * 1_000_000 / VoiceDraftStore.RATE, 0);
                            frames += count / 2;
                        }
                    }
                }
                int index;
                while ((index = codec.dequeueOutputBuffer(info, 10_000)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    request.checkCancelled();
                    if (SystemClock.elapsedRealtime() > deadline) break;
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG);
                        track = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        started = true;
                    } else if (index >= 0) {
                        ByteBuffer buffer = codec.getOutputBuffer(index);
                        if (started && buffer != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            buffer.position(info.offset);
                            buffer.limit(info.offset + info.size);
                            muxer.writeSampleData(track, buffer, info);
                        }
                        complete = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        codec.releaseOutputBuffer(index, false);
                        if (complete) break;
                    }
                }
            }
            if (started) { muxer.stop(); started = false; }
        } catch (Exception unavailable) {
            complete = false;
        } finally {
            if (muxer != null) {
                if (started) try { muxer.stop(); } catch (RuntimeException ignored) {}
                try { muxer.release(); } catch (RuntimeException ignored) { complete = false; }
            }
            if (codec != null) {
                try { codec.stop(); } catch (RuntimeException ignored) {}
                try { codec.release(); } catch (RuntimeException ignored) {}
            }
        }
        if (request.isCancelled()) { output.delete(); request.checkCancelled(); }
        if (complete && output.length() > 0 && output.length() < draft.length()) return new Upload(output, "audio/ogg", true);
        output.delete();
        return wav;
    }

    private VoiceAudioEncoding() {}
}
