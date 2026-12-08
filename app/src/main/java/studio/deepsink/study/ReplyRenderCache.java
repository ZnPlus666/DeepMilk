package studio.deepsink.study;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Stores finished renderer data in the app cache, separate from chat history. */
final class ReplyRenderCache {
    private static final int MAX_ENTRY = 512 * 1024;
    private static final int MAX_TOTAL = 48 * 1024 * 1024;
    private static final int MAX_FILES = 1024;
    private static ReplyRenderCache instance;

    record Entry(File file, int generation) {}
    record Result(Entry entry, String serialized) {}

    static synchronized ReplyRenderCache get(Context context) {
        if (instance == null) instance = new ReplyRenderCache(context.getApplicationContext());
        return instance;
    }

    private final AssetManager assets;
    private final File root;
    private final File directory;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private String version;

    private ReplyRenderCache(Context context) {
        assets = context.getAssets();
        root = context.getCacheDir();
        directory = new File(root, "webview-render");
    }

    void read(ChatRichText.HeightKey key, Consumer<Result> callback) {
        int requestedGeneration = generation;
        disk.execute(() -> {
            Entry entry = null;
            String serialized = null;
            try {
                if (requestedGeneration == generation && !version().isEmpty()) {
                    String name = version + "-" + ReplyLayoutCache.fingerprint(key) + ".json";
                    File file = new File(directory, name);
                    entry = new Entry(file, requestedGeneration);
                    if (file.length() <= MAX_ENTRY) {
                        try (var input = new AtomicFile(file).openRead()) {
                            serialized = readText(input, MAX_ENTRY);
                            file.setLastModified(System.currentTimeMillis());
                        }
                    }
                }
            } catch (IOException | SecurityException unavailable) {
                // A missing or unreadable cache uses live rendering.
            }
            Result result = new Result(entry, serialized);
            main.post(() -> callback.accept(requestedGeneration == generation ? result : new Result(null, null)));
        });
    }

    void write(Entry entry, String serialized) {
        if (entry == null || entry.generation != generation || serialized.length() > MAX_ENTRY) return;
        disk.execute(() -> {
            if (entry.generation != generation) return;
            byte[] contents = serialized.getBytes(StandardCharsets.UTF_8);
            if (contents.length > MAX_ENTRY) return;
            AtomicFile file = new AtomicFile(entry.file);
            FileOutputStream stream = null;
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) return;
                stream = file.startWrite();
                stream.write(contents);
                file.finishWrite(stream);
                prune();
            } catch (IOException | SecurityException unavailable) {
                if (stream != null) file.failWrite(stream);
            }
        });
    }

    CompletableFuture<Boolean> clearAppCache() {
        generation++;
        return CompletableFuture.supplyAsync(() -> {
            try {
                return CacheDirectory.clear(root);
            } catch (IOException | SecurityException unavailable) {
                return false;
            }
        }, disk);
    }

    private String version() throws IOException {
        if (version == null) {
            try (var input = assets.open("chat-renderer/render-cache-version")) {
                String value = readText(input, 64);
                version = value.matches("[a-f0-9]{64}") ? value.substring(0, 24) : "";
            }
        }
        return version;
    }

    private static String readText(InputStream input, int limit) throws IOException {
        var buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int count; (count = input.read(chunk)) != -1;) {
            if (buffer.size() + count > limit) throw new IOException("Cached response exceeds size limit");
            buffer.write(chunk, 0, count);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private void prune() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return;
        long bytes = 0;
        for (File file : files) bytes += file.length();
        if (files.length <= MAX_FILES && bytes <= MAX_TOTAL) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int count = files.length;
        for (File file : files) {
            if (count <= MAX_FILES && bytes <= MAX_TOTAL) break;
            long size = file.length();
            if (file.delete()) {
                count--;
                bytes -= size;
            }
        }
    }
}
