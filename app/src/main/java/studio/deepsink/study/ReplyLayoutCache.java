package studio.deepsink.study;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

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
    private final Runnable write = this::flush;
    private final LinkedHashMap<String, Integer> heights = new LinkedHashMap<>(LIMIT, .75f, true);
    private boolean loaded;
    private boolean dirty;

    private ReplyLayoutCache(File cacheDirectory) {
        file = new AtomicFile(new File(cacheDirectory, "webview-reply-heights-v1"));
        CompletableFuture.supplyAsync(this::read, DISK).whenComplete((restored, error) ->
                main.post(() -> {
                    // New measurements win if layout completed before disk I/O.
                    if (restored != null) {
                        restored.putAll(heights);
                        heights.clear();
                        heights.putAll(restored);
                        trim();
                    }
                    loaded = true;
                    if (dirty) flush();
                }));
    }

    Integer get(ChatRichText.HeightKey key) {
        return heights.get(key.fingerprint());
    }

    private void trim() {
        while (heights.size() > LIMIT) heights.remove(heights.keySet().iterator().next());
    }

    void put(ChatRichText.HeightKey key, int height) {
        Integer persisted = heights.put(key.fingerprint(), height);
        if (persisted != null && persisted == height) return;
        trim();
        dirty = true;
        main.removeCallbacks(write);
        main.postDelayed(write, WRITE_DELAY_MS);
    }

    void flush() {
        if (!loaded || !dirty) return;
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

    static String fingerprint(String source, boolean reasoning, int windowWidth, int densityDpi, int fontZoom,
                              boolean dark, java.util.List<ReplySources.Source> sources, String language) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder metrics = new StringBuilder("type3/").append(windowWidth).append('/')
                    .append(densityDpi).append('/').append(fontZoom).append('/')
                    .append(reasoning).append('/').append(dark).append('/').append(language);
            for (ReplySources.Source item : sources) metrics.append('/').append(item.number());
            digest.update(metrics.toString().getBytes(StandardCharsets.US_ASCII));
            digest.update((byte) 0);
            byte[] bytes = digest.digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte value : bytes) hex.append(Character.forDigit((value & 255) >>> 4, 16))
                    .append(Character.forDigit(value & 15, 16));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
