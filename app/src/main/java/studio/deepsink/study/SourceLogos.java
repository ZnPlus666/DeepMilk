package studio.deepsink.study;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static studio.deepsink.study.Ui.*;

final class SourceLogos {
    private static final int MAX_BYTES = 128 * 1024;
    private static final ExecutorService downloads = Executors.newFixedThreadPool(3);
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> icons = new LruCache<>(64);
    private static final LruCache<String, Boolean> failed = new LruCache<>(32);
    private static final Map<String, List<WeakReference<ImageView>>> pending = new HashMap<>();

    static ImageView create(Context context, ReplySources.Source source) {
        Colors skin = colors(context);
        ImageView view = new ImageView(context);
        view.setBackground(round(context, skin.subtle, 12, 0));
        view.setClipToOutline(true);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageResource(R.drawable.ds_source_link);
        view.setImageTintList(ColorStateList.valueOf(skin.hint));
        int padding = dp(context, 4);
        view.setPadding(padding, padding, padding, padding);
        view.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
        URI url = iconAddress(source.iconUrl());
        if (url == null) return view;
        String key = url.toString();
        Bitmap cached = icons.get(key);
        if (cached != null) show(view, cached);
        else if (failed.get(key) == null) {
            List<WeakReference<ImageView>> listeners = pending.get(key);
            if (listeners != null) listeners.add(new WeakReference<>(view));
            else if (pending.size() < 32) {
                List<WeakReference<ImageView>> waiting = new ArrayList<>();
                waiting.add(new WeakReference<>(view));
                pending.put(key, waiting);
                downloads.execute(() -> {
                    Bitmap bitmap = read(url);
                    main.post(() -> {
                        if (pending.get(key) != waiting) return;
                        List<WeakReference<ImageView>> targets = pending.remove(key);
                        if (bitmap == null) {
                            failed.put(key, true);
                            return;
                        }
                        icons.put(key, bitmap);
                        for (WeakReference<ImageView> target : targets) {
                            ImageView image = target.get();
                            if (image != null) show(image, bitmap);
                        }
                    });
                });
            }
        }
        return view;
    }

    static void clearCache() {
        icons.evictAll();
        failed.evictAll();
        pending.clear();
    }

    static FrameLayout stack(Context c, List<ReplySources.Source> sources) {
        FrameLayout group = new FrameLayout(c);
        int count = Math.min(sources.size(), 4);
        Colors skin = colors(c);
        for (int i = count - 1; i >= 0; i--) {
            FrameLayout badge = new FrameLayout(c);
            badge.setBackground(round(c, skin.page, 12, skin.border));
            badge.addView(create(c, sources.get(i)), frame(c, 17, 17, android.view.Gravity.CENTER));
            FrameLayout.LayoutParams slot = frame(c, 19, 19, android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            slot.leftMargin = dp(c, i * 13);
            group.addView(badge, slot);
        }
        return group;
    }

    private static URI iconAddress(String value) {
        try {
            URI uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && "cdn.deepseek.com".equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)) return uri;
        } catch (IllegalArgumentException ignored) {}
        return null;
    }

    private static Bitmap read(URI url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setConnectTimeout(3500);
            connection.setReadTimeout(3500);
            connection.setInstanceFollowRedirects(false);
            if (connection.getResponseCode() != 200 || connection.getContentLength() > MAX_BYTES) return null;
            try (var input = connection.getInputStream(); var bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int size;
                while ((size = input.read(buffer)) != -1) {
                    if (bytes.size() + size > MAX_BYTES) return null;
                    bytes.write(buffer, 0, size);
                }
                byte[] data = bytes.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                int max = Math.max(bounds.outWidth, bounds.outHeight);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || max > 2048) return null;
                bounds.inJustDecodeBounds = false;
                bounds.inSampleSize = Math.max(1, Integer.highestOneBit(max / 72));
                return BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void show(ImageView view, Bitmap bitmap) {
        view.setPadding(0, 0, 0, 0);
        view.setImageTintList(null);
        view.setImageBitmap(bitmap);
    }
}
