package studio.deepsink.study;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One retained recording plus any capture/recognition currently in flight. */
final class VoiceDraftStore {
    static final int RATE = 16_000, HEADER_SIZE = 44;
    static final long MAX_PCM_BYTES = RATE * 2L * 120;
    private static final Set<String> active = new HashSet<>();
    private static long lastStamp;
    record Draft(File file) {
        long length() { return file.length(); }
        boolean exists() { return file.isFile() && file.length() > HEADER_SIZE; }
        boolean discard() {
            synchronized (VoiceDraftStore.class) {
                active.remove(file.getName());
                return !file.exists() || file.delete();
            }
        }
    }

    private static File directory(Context context) throws IOException {
        File folder = new File(context.getNoBackupFilesDir(), "voice-drafts");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException(AppLanguage.text("无法保存录音，请检查存储空间"));
        return folder;
    }

    static synchronized File begin(Context context) throws IOException {
        File folder = directory(context);
        lastStamp = Math.max(System.currentTimeMillis(), lastStamp + 1);
        File file = new File(folder, lastStamp + "-" + UUID.randomUUID() + ".recording");
        if (!file.createNewFile()) throw new IOException(AppLanguage.text("无法创建录音文件"));
        active.add(file.getName());
        return file;
    }

    static synchronized Draft finish(File file, boolean keep) throws IOException {
        try {
            if (!keep || file.length() <= HEADER_SIZE) { file.delete(); return null; }
            long size = Math.min(MAX_PCM_BYTES, file.length() - HEADER_SIZE) & ~1L;
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.setLength(HEADER_SIZE + size);
                output.seek(0);
                output.write(header((int) size));
                output.getFD().sync();
            }
            File ready = new File(file.getParentFile(), file.getName().replace(".recording", ".wav"));
            if (!file.renameTo(ready)) throw new IOException(AppLanguage.text("无法完成录音保存"));
            active.add(ready.getName());
            return new Draft(ready);
        } finally { active.remove(file.getName()); }
    }

    static synchronized void claim(Draft draft) { active.add(draft.file().getName()); }

    static synchronized Draft retain(Context context, Draft draft) throws IOException {
        active.remove(draft.file().getName());
        List<Draft> pending = pending(context);
        return pending.isEmpty() ? null : pending.get(0);
    }

    static synchronized void complete(Context context, Draft draft) throws IOException {
        draft.discard();
        for (Draft retained : pending(context)) retained.discard();
    }

    static synchronized List<Draft> pending(Context context) throws IOException {
        List<Draft> result = new ArrayList<>();
        File[] files = directory(context).listFiles();
        if (files == null) return result;
        for (File file : files) {
            if (active.contains(file.getName())) continue;
            if (file.getName().endsWith(".recording")) {
                Draft recovered = finish(file, file.length() - HEADER_SIZE > RATE * 2L * 400 / 1000);
                if (recovered != null) {
                    active.remove(recovered.file().getName());
                    result.add(recovered);
                }
            } else if (file.getName().endsWith(".wav") && file.length() > HEADER_SIZE) {
                result.add(new Draft(file));
            }
        }
        result.sort(Comparator.comparing((Draft draft) -> draft.file().getName()).reversed());
        if (result.isEmpty()) return result;
        for (int i = 1; i < result.size(); i++) {
            if (!result.get(i).discard()) throw new IOException(AppLanguage.text("无法更新语音暂存"));
        }
        return List.of(result.get(0));
    }

    static byte[] header(int pcmBytes) {
        ByteBuffer wav = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcmBytes)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcmBytes);
        return wav.array();
    }
}
