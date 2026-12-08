package studio.deepsink.study;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.LruCache;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Retains layout measurements across process restarts. The file contains only hashes and heights. */
final class ReplyLayoutCache {
    private static final int LIMIT = 160;
    private static final int WRITE_DELAY_MS = 240;
    private static final ExecutorService DISK = Executors.newSingleThreadExecutor();
    private static ReplyLayoutCache instance;

    static synchronized ReplyLayoutCache get(Context context) {
        if (instance == null) instance = new ReplyLayoutCache(context.getCacheDir());
        return instance;
    }

    private final AtomicFile file;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<ChatRichText.HeightKey, Integer> recent = new LruCache<>(LIMIT);
    private final Runnable write = this::flush;
    private final CompletableFuture<Map<String, Integer>> initial;
    private LinkedHashMap<String, Integer> heights;
    private boolean dirty;

    private ReplyLayoutCache(File cacheDirectory) {
        file = new AtomicFile(new File(cacheDirectory, "webview-reply-heights-v1"));
        initial = CompletableFuture.supplyAsync(this::read, DISK);
    }

    Integer get(ChatRichText.HeightKey key) {
        Integer height = recent.get(key);
        if (height != null) return height;
        height = saved().get(fingerprint(key));
        if (height != null) recent.put(key, height);
        return height;
    }

    void put(ChatRichText.HeightKey key, int height) {
        Integer previous = recent.put(key, height);
        if (previous != null && previous == height) return;
        var entries = saved();
        Integer persisted = entries.put(fingerprint(key), height);
        if (persisted != null && persisted == height) return;
        if (entries.size() > LIMIT) entries.remove(entries.keySet().iterator().next());
        dirty = true;
        main.removeCallbacks(write);
        main.postDelayed(write, WRITE_DELAY_MS);
    }

    void flush() {
        if (!dirty) return;
        main.removeCallbacks(write);
        dirty = false;
        StringBuilder snapshot = new StringBuilder();
        heights.forEach((key, height) -> snapshot.append(key).append(' ').append(height).append('\n'));
        byte[] bytes = snapshot.toString().getBytes(StandardCharsets.US_ASCII);
        DISK.execute(() -> {
            FileOutputStream stream = null;
            try {
                stream = file.startWrite();
                stream.write(bytes);
                file.finishWrite(stream);
            } catch (IOException ignored) {
                file.failWrite(stream);
            }
        });
    }

    private LinkedHashMap<String, Integer> saved() {
        if (heights == null) {
            heights = new LinkedHashMap<>(LIMIT, .75f, true);
            heights.putAll(initial.join());
        }
        return heights;
    }

    private Map<String, Integer> read() {
        Map<String, Integer> restored = new LinkedHashMap<>();
        try (var input = new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.US_ASCII))) {
            for (int count = 0; count < LIMIT; count++) {
                String line = input.readLine();
                if (line == null) break;
                if (line.length() < 66 || line.length() > 74 || line.charAt(64) != ' ') continue;
                try {
                    int height = Integer.parseInt(line.substring(65));
                    if (height > 0 && height <= 8_000_000) restored.put(line.substring(0, 64), height);
                } catch (NumberFormatException ignored) { }
            }
        } catch (IOException ignored) { }
        return restored;
    }

    static String fingerprint(ChatRichText.HeightKey key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder metrics = new StringBuilder().append(key.windowWidth()).append('/')
                    .append(key.densityDpi()).append('/').append(key.fontZoom()).append('/')
                    .append(key.reasoning()).append('/').append(key.dark()).append('/').append(key.language());
            for (ReplySources.Source source : key.sources()) metrics.append('/').append(source.number());
            digest.update(metrics.toString().getBytes(StandardCharsets.US_ASCII));
            digest.update((byte) 0);
            byte[] bytes = digest.digest(key.source().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte value : bytes) hex.append(Character.forDigit((value & 255) >>> 4, 16))
                    .append(Character.forDigit(value & 15, 16));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
