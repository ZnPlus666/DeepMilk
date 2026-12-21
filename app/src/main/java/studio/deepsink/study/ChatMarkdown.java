package studio.deepsink.study;

import android.content.Context;
import android.graphics.Rect;
import android.util.LruCache;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import io.noties.markwon.Markwon;
import io.noties.markwon.SoftBreakAddsNewLinePlugin;
import io.noties.markwon.ext.tables.TablePlugin;

/** Native chat documents and the Web fallback share one message lifecycle. */
final class ChatMarkdown {
    private static final int NEW_VIEWS_PER_FRAME = 2;
    private static final int ACTIVE_DOCUMENTS = 12;
    // Reserve capacity for visible replies during a fast reversal.
    private static final int PREFETCH_LIMIT = ACTIVE_DOCUMENTS - 4;
    private static final int CACHED_DOCUMENTS = 5;

    private record Content(String raw, boolean streaming, boolean reasoning, ChatRichText.HeightKey key) {}

    private final Consumer<String> openUrl;
    private final Consumer<String> notice;
    private final Runnable beforeResize;
    private final Context context;
    private final ReplyArtwork artwork;
    private Markwon plainText;
    private final NativeMarkdown nativeParser = new NativeMarkdown();
    private final WeakHashMap<ChatMessageText, Content> nativeViews = new WeakHashMap<>();
    private final WeakHashMap<ChatMessageText, NativeMarkdown.Stream> streams = new WeakHashMap<>();
    private final WeakHashMap<ChatMessageText, Content> richViews = new WeakHashMap<>();
    private final WeakHashMap<ChatMessageText, Content> pending = new WeakHashMap<>();
    private final ReplyLayoutCache heights;
    private final LruCache<ChatRichText.HeightKey, ChatRichText> documents = new LruCache<>(CACHED_DOCUMENTS) {
        @Override protected void entryRemoved(boolean evicted, ChatRichText.HeightKey key,
                                              ChatRichText previous, ChatRichText replacement) {
            if (evicted || (replacement != null && replacement != previous)) previous.dispose();
        }
    };
    private final Rect visibleBounds = new Rect();
    private final Rect viewportBounds = new Rect();
    private final int[] location = new int[2];
    private final ViewTreeObserver.OnPreDrawListener onPreDraw = this::renderVisible;
    private View viewport;
    private int viewportTop;
    private int previousScroll;
    private boolean paused;
    private boolean closed;

    ChatMarkdown(Context context, Consumer<String> openUrl, Consumer<String> notice, Runnable beforeResize) {
        this.context = context;
        this.openUrl = openUrl;
        this.notice = notice;
        this.beforeResize = beforeResize;
        artwork = new ReplyArtwork(Ui.colors(context).dark);
        heights = ReplyLayoutCache.get(context);
    }

    void answer(TextView view, String raw, boolean streaming) { render(view, raw, streaming, false); }
    void thought(TextView view, String raw, boolean streaming) { render(view, raw, streaming, true); }

    // Called only for a private snapshot on the existing history reader. No views,
    // theme state or Android Layouts cross threads. Do not delay navigation for a full page.
    void prepareHistory(ChatStore.Session loaded, int page) {
        int end = loaded.messages.size();
        long deadline = System.nanoTime() + 8_000_000L;
        for (int i = end - 1; i >= Math.max(0, end - page); i--) {
            if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline) break;
            ChatStore.Message item;
            try { item = loaded.messages.get(i); }
            catch (IllegalStateException unavailable) { break; }
            if (!item.fromUser && item.formatted && item.citations.isEmpty())
                nativeParser.saved(item.text);
        }
    }

    void refreshFontSize() {
        Map<ChatMessageText, Content> current = new HashMap<>(richViews);
        current.putAll(pending);
        nativeViews.forEach((view, content) -> {
            if (view.showingNative()) current.put(view, content);
        });
        current.forEach((view, content) -> {
            if (view.isAttachedToWindow()) render(view, content.raw, content.streaming, content.reasoning);
        });
    }

    private void render(TextView view, String raw, boolean streaming, boolean reasoning) {
        if (!(view instanceof ChatMessageText message)) {
            view.setText(raw);
            return;
        }
        if (message.nativeSelecting()) {
            // Match the Web renderer: keep the range fixed and resume with only the latest chunk.
            message.afterSelection(() -> render(view, raw, streaming, reasoning));
            return;
        }
        if (raw.isEmpty()) {
            nativeViews.remove(message);
            streams.remove(message);
            pending.remove(message);
            message.setText(raw);
            return;
        }
        NativeMarkdown.Document document;
        if (streaming) {
            document = streams.computeIfAbsent(message, ignored -> new NativeMarkdown.Stream()).update(nativeParser, raw);
        } else {
            streams.remove(message);
            document = nativeParser.saved(raw);
        }
        if (document != null && raw.contains(NativeMarkdown.SOURCE)
                && !NativeMarkdown.sourcesValid(document, message.richSources())) document = null;
        if (document != null) {
            pending.remove(message);
            richViews.remove(message);
            nativeViews.put(message, new Content(raw, streaming, reasoning, null));
            message.displayNative(document, reasoning, openUrl, artwork, beforeResize, streaming);
            return;
        }
        Content old = nativeViews.remove(message);
        if (old != null && !(old.streaming && raw.startsWith(old.raw))) message.endNativeDisplay();
        ChatRichText.HeightKey key = streaming ? null : ChatRichText.heightKey(
                view.getContext(), raw, reasoning, message.richSources());
        var content = new Content(raw, streaming, reasoning, key);
        if (message.updateRich(raw, streaming, reasoning, key)) {
            richViews.put(message, content);
            pending.remove(message);
            return;
        }
        message.prepareRich(raw, key == null ? null : heights.get(key));
        pending.put(message, content);
        view.postInvalidateOnAnimation();
    }

    void observe(View scroll) {
        viewport = scroll;
        scroll.getViewTreeObserver().addOnPreDrawListener(onPreDraw);
    }

    private boolean renderVisible() {
        if (paused || !viewport.getGlobalVisibleRect(viewportBounds)) return true;
        viewport.getLocationInWindow(location);
        viewportTop = location[1];
        boolean fastScroll = Math.abs(viewport.getScrollY() - previousScroll) > viewport.getHeight() / 5;
        previousScroll = viewport.getScrollY();
        recycleOffscreen();
        if (pending.isEmpty()) return true;
        int mounted = 0;
        int nearest = viewport.getHeight() / 3;
        ChatMessageText warm = null;
        Iterator<Map.Entry<ChatMessageText, Content>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ChatMessageText, Content> entry = iterator.next();
            ChatMessageText view = entry.getKey();
            if (view == null || !view.isAttachedToWindow() || !view.hasRichPlaceholder()) {
                iterator.remove();
                continue;
            }
            if (!view.isShown() || view.getHeight() == 0) continue;
            if (!view.getGlobalVisibleRect(visibleBounds) || !Rect.intersects(viewportBounds, visibleBounds)) {
                if (!fastScroll && mounted == 0 && richViews.size() < PREFETCH_LIMIT) {
                    int gap = distanceFromViewport(view);
                    if (gap >= 0 && gap < nearest) {
                        nearest = gap;
                        warm = view;
                    }
                }
                continue;
            }
            view.awaitRichFrame();
            if (richViews.size() >= ACTIVE_DOCUMENTS) continue;
            if (mounted == NEW_VIEWS_PER_FRAME) {
                viewport.postInvalidateOnAnimation();
                break;
            }
            Content content = entry.getValue();
            iterator.remove();
            mount(view, content);
            mounted++;
        }
        if (mounted == 0 && warm != null) mount(warm, pending.remove(warm));
        return true;
    }

    private void mount(ChatMessageText view, Content content) {
        if (restoreDocument(view, content.key)) {
            richViews.put(view, content);
        } else if (view.mountRich(openUrl, notice, beforeResize, heights, this::releaseDocument)) {
            richViews.put(view, content);
            view.updateRich(content.raw, content.streaming, content.reasoning, content.key);
        }
    }

    // getGlobalVisibleRect clips to the scroll container even one pixel offscreen.
    private int distanceFromViewport(View view) {
        view.getLocationInWindow(location);
        int top = location[1] - viewportTop;
        return Math.max(top - viewport.getHeight(), -top - view.getHeight());
    }

    private void recycleOffscreen() {
        Iterator<Map.Entry<ChatMessageText, Content>> iterator = richViews.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ChatMessageText, Content> entry = iterator.next();
            ChatMessageText view = entry.getKey();
            if (view == null || !view.isAttachedToWindow() || !view.hasRichDocument()) {
                iterator.remove();
                continue;
            }
            Content content = entry.getValue();
            if (view.isShown()) {
                if (view.richVisibleIn(viewportBounds, visibleBounds)) {
                    view.awaitRichFrame();
                    continue;
                }
                // Keep a wider band than we prefetch to avoid repeated mounts at the edge.
                if (richViews.size() < ACTIVE_DOCUMENTS) {
                    int gap = distanceFromViewport(view.renderAnchor());
                    if (gap >= 0 && gap < viewport.getHeight() * 2 / 3) continue;
                }
            }
            if (view.parkRich(content.raw)) {
                pending.put(view, content);
                iterator.remove();
            }
        }
    }

    private boolean restoreDocument(ChatMessageText view, ChatRichText.HeightKey key) {
        if (key == null) return false;
        ChatRichText document = documents.remove(key);
        if (document == null || document.isDisposed()) return false;
        if (!view.restoreRich(document, this::releaseDocument)) {
            documents.put(key, document);
            return false;
        }
        document.setLayoutPaused(paused);
        return true;
    }

    private void releaseDocument(ChatRichText document) {
        ChatRichText.HeightKey key = document.reusableKey();
        if (closed || key == null) document.dispose();
        else {
            document.park();
            documents.put(key, document);
        }
    }

    void setLayoutPaused(boolean paused) {
        if (this.paused == paused) return;
        this.paused = paused;
        if (paused) dismissNativeSelection();
        for (ChatMessageText view : richViews.keySet()) {
            if (paused) view.clearRichSelection();
            view.setRichLayoutPaused(paused);
        }
        if (!paused && viewport != null) viewport.postInvalidateOnAnimation();
    }

    void dismissSelectionOutside(float screenX, float screenY, boolean overMessages) {
        ChatMessageText selected = selectedNative();
        if (selected != null) {
            selected.getLocationOnScreen(location);
            float x = screenX - location[0], y = screenY - location[1];
            if (!overMessages || x < 0 || y < 0 || x >= selected.getWidth() || y >= selected.getHeight())
                selected.closeNativeSelection(true);
        }
        for (ChatMessageText view : richViews.keySet()) {
            if (!(view.renderAnchor() instanceof ChatRichText rich) || !rich.isSelectingText()) continue;
            rich.getLocationOnScreen(location);
            float x = screenX - location[0], y = screenY - location[1];
            if (!overMessages || x < 0 || y < 0 || x >= rich.getWidth() || y >= rich.getHeight())
                rich.clearTextSelection();
        }
    }

    private ChatMessageText selectedNative() {
        for (ChatMessageText view : nativeViews.keySet()) if (view.nativeSelecting()) return view;
        return null;
    }

    private boolean dismissNativeSelection() {
        ChatMessageText selected = selectedNative();
        if (selected == null) return false;
        selected.closeNativeSelection(true);
        return true;
    }

    void setSelectionViewportTouch(boolean active) {
        ChatMessageText selected = selectedNative();
        if (selected != null) selected.selectionViewportTouch(active);
        for (ChatMessageText view : richViews.keySet()) {
            if (view.renderAnchor() instanceof ChatRichText rich && rich.isSelectingText())
                rich.setSelectionViewportTouch(active);
        }
    }

    boolean dismissSelection() {
        boolean dismissed = dismissNativeSelection();
        for (ChatMessageText view : richViews.keySet()) {
            if (view.renderAnchor() instanceof ChatRichText rich && rich.isSelectingText()) {
                rich.clearTextSelection();
                dismissed = true;
            }
        }
        return dismissed;
    }

    String plainAnswer(String raw) {
        if (plainText == null) {
            plainText = Markwon.builder(context).usePlugin(SoftBreakAddsNewLinePlugin.create())
                    .usePlugin(TablePlugin.create(context)).build();
        }
        return plainText.toMarkdown(raw).toString();
    }

    void close() {
        artwork.close();
        closed = true;
        if (viewport != null && viewport.getViewTreeObserver().isAlive())
            viewport.getViewTreeObserver().removeOnPreDrawListener(onPreDraw);
        viewport = null;
        for (ChatMessageText view : nativeViews.keySet()) view.closeNativeSelection(false);
        nativeViews.clear();
        streams.clear();
        pending.clear();
        documents.evictAll();
        for (ChatMessageText view : richViews.keySet()) view.disposeRichText();
        richViews.clear();
        heights.flush();
    }
}
