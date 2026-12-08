package studio.deepsink.study;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Size;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Preloads recent thumbnails without queuing them ahead of user-selected attachment uploads. */
final class RecentPhotoLoader {
    private record PhotoKey(Uri uri, long modified, long bytes) {}
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CancellationSignal cancellation = new CancellationSignal();
    // Only the worker accesses this cache; selected attachments can retain their own bitmap references.
    private final Map<PhotoKey, Bitmap> cached = new HashMap<>();

    void load(ContentResolver resolver, Consumer<List<AttachmentPanel.Item>> update, Runnable finished) {
        worker.execute(() -> {
            List<AttachmentPanel.Item> photos = new ArrayList<>();
            Map<PhotoKey, Bitmap> refreshed = new HashMap<>();
            boolean firstLoad = cached.isEmpty();
            Uri images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            try (Cursor rows = resolver.query(images, new String[]{"_id", OpenableColumns.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE}, null, null,
                    MediaStore.Images.Media.DATE_ADDED + " DESC, " + MediaStore.Images.Media._ID + " DESC", cancellation)) {
                if (rows != null) while (photos.size() < AttachmentPanel.RECENT_PREVIEW_LIMIT
                        && !Thread.currentThread().isInterrupted() && rows.moveToNext()) {
                    Uri uri = ContentUris.withAppendedId(images, rows.getLong(0));
                    PhotoKey key = new PhotoKey(uri, rows.getLong(2), rows.getLong(3));
                    try {
                        Bitmap thumbnail = cached.get(key);
                        if (thumbnail == null || thumbnail.isRecycled()) thumbnail = Build.VERSION.SDK_INT >= 29
                                ? resolver.loadThumbnail(uri, new Size(320, 320), cancellation)
                                : MainActivity.readPhoto(resolver, uri, 320);
                        if (thumbnail == null) continue;
                        refreshed.put(key, thumbnail);
                        photos.add(new AttachmentPanel.Item(uri, rows.isNull(1) ? AppLanguage.text("照片") : rows.getString(1), true, thumbnail));
                        if (firstLoad && photos.size() == 4) publish(photos, update);
                    } catch (IOException | IllegalArgumentException | IllegalStateException ignored) {
                        // Deleted or unreadable photos do not block later thumbnails.
                    }
                }
                if (!Thread.currentThread().isInterrupted()) {
                    cached.clear();
                    cached.putAll(refreshed);
                    publish(photos, update);
                }
            } catch (SecurityException | IllegalArgumentException | IllegalStateException | OperationCanceledException ignored) {
                // Keep the displayed thumbnails if media access changes during a refresh.
            } finally {
                main.post(finished);
            }
        });
    }

    private void publish(List<AttachmentPanel.Item> photos, Consumer<List<AttachmentPanel.Item>> update) {
        List<AttachmentPanel.Item> snapshot = new ArrayList<>(photos);
        main.post(() -> update.accept(snapshot));
    }

    void close() { cancellation.cancel(); worker.shutdownNow(); }
}
