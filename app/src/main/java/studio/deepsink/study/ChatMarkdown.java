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

/** The chat-demo Web renderer owns visual formatting, including streamed reasoning. */
final class ChatMarkdown {
    private static final int NEW_VIEWS_PER_FRAME = 2;
    private static final int ACTIVE_DOCUMENTS = 12;
    private static final int CACHED_DOCUMENTS = 5;

    private record Content(String raw, boolean streaming, boolean reasoning, ChatRichText.HeightKey key) {}

    private final Consumer<String> openUrl;
    private final Consumer<String> notice;
    private final Runnable beforeResize;
    private final Context context;
    private Markwon plainText;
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
    private boolean paused;
    private boolean closed;

    ChatMarkdown(Context context, Consumer<String> openUrl, Consumer<String> notice, Runnable beforeResize) {
        this.context = context;
        this.openUrl = openUrl;
        this.notice = notice;
        this.beforeResize = beforeResize;
        heights = ReplyLayoutCache.get(context);
    }

    void answer(TextView view, String raw, boolean streaming) { render(view, raw, streaming, false); }
    void thought(TextView view, String raw, boolean streaming) { render(view, raw, streaming, true); }

    void refreshFontSize() {
        Map<ChatMessageText, Content> current = new HashMap<>(richViews);
        current.putAll(pending);
        current.forEach((view, content) -> {
            if (view.isAttachedToWindow()) render(view, content.raw, content.streaming, content.reasoning);
        });
    }

    private void render(TextView view, String raw, boolean streaming, boolean reasoning) {
        if (!(view instanceof ChatMessageText message)) {
            view.setText(raw);
            return;
        }
        if (raw.isEmpty()) {
            pending.remove(message);
            message.setText(raw);
            return;
        }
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
        recycleOffscreen();
        int mounted = 0;
        Iterator<Map.Entry<ChatMessageText, Content>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ChatMessageText, Content> entry = iterator.next();
            ChatMessageText view = entry.getKey();
            if (view == null || !view.isAttachedToWindow() || !view.hasRichPlaceholder()) {
                iterator.remove();
                continue;
            }
            if (!view.isShown() || !view.getGlobalVisibleRect(visibleBounds)
                    || !Rect.intersects(viewportBounds, visibleBounds)) continue;
            if (richViews.size() >= ACTIVE_DOCUMENTS) break;
            if (mounted == NEW_VIEWS_PER_FRAME) {
                viewport.postInvalidateOnAnimation();
                break;
            }
            Content content = entry.getValue();
            iterator.remove();
            if (restoreDocument(view, content.key)) {
                richViews.put(view, content);
                mounted++;
            } else if (view.mountRich(openUrl, notice, beforeResize, heights, this::releaseDocument)) {
                richViews.put(view, content);
                view.updateRich(content.raw, content.streaming, content.reasoning, content.key);
                mounted++;
            }
        }
        return true;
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
            if (view.isShown() && view.richVisibleIn(viewportBounds, visibleBounds)) continue;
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
        for (ChatMessageText view : richViews.keySet()) {
            if (paused) view.clearRichSelection();
            view.setRichLayoutPaused(paused);
        }
        if (!paused && viewport != null) viewport.postInvalidateOnAnimation();
    }

    void dismissSelectionOutside(float screenX, float screenY, boolean overMessages) {
        for (ChatMessageText view : richViews.keySet()) {
            if (!(view.renderAnchor() instanceof ChatRichText rich) || !rich.isSelectingText()) continue;
            rich.getLocationOnScreen(location);
            float x = screenX - location[0], y = screenY - location[1];
            if (!overMessages || x < 0 || y < 0 || x >= rich.getWidth() || y >= rich.getHeight())
                rich.clearTextSelection();
        }
    }

    void setSelectionViewportTouch(boolean active) {
        for (ChatMessageText view : richViews.keySet()) {
            if (view.renderAnchor() instanceof ChatRichText rich && rich.isSelectingText())
                rich.setSelectionViewportTouch(active);
        }
    }

    boolean dismissSelection() {
        boolean dismissed = false;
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
        closed = true;
        if (viewport != null && viewport.getViewTreeObserver().isAlive())
            viewport.getViewTreeObserver().removeOnPreDrawListener(onPreDraw);
        viewport = null;
        pending.clear();
        documents.evictAll();
        for (ChatMessageText view : richViews.keySet()) view.disposeRichText();
        richViews.clear();
        heights.flush();
    }
}
