package studio.deepsink.study;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Hosts the bundled chat-demo renderer in an offline Android document. */
final class ChatRichText extends WebView {
    static final String TAG = "chat-demo-body";
    private static final int STREAM_INTERVAL_MS = 32;
    private static final int INITIAL_LAYOUT_QUIET_MS = 90;
    private static final int INITIAL_LAYOUT_MAX_MS = 650;

    record HeightKey(String source, boolean reasoning, int windowWidth, int densityDpi, int fontZoom, boolean dark,
                     List<ReplySources.Source> sources, String language) {
        HeightKey(String source, boolean reasoning, int windowWidth, int densityDpi, int fontZoom, boolean dark,
                  List<ReplySources.Source> sources) {
            this(source, reasoning, windowWidth, densityDpi, fontZoom, dark, sources, AppLanguage.code());
        }
    }
    private record PendingRender(String text, boolean streaming, boolean reasoning,
                                 List<ReplySources.Source> sources, HeightKey key) {}

    static HeightKey heightKey(Context context, String source, boolean reasoning, List<ReplySources.Source> sources) {
        return new HeightKey(source, reasoning, context.getResources().getConfiguration().screenWidthDp,
                context.getResources().getDisplayMetrics().densityDpi,
                textZoom(context), Ui.colors(context).dark, new ArrayList<>(sources));
    }

    private static int textZoom(Context context) {
        return ChatFontSize.read(context).webZoom(context);
    }

    private volatile ChatMessageText owner;
    private final Consumer<String> openUrl;
    private final Consumer<String> notice;
    private final Runnable beforeResize;
    private final ReplyLayoutCache heights;
    private final ReplyRenderCache renderCache;
    private boolean ready;
    private boolean disposed;
    private boolean selecting;
    private int touchSequence;
    private PendingRender pending;
    private long revision;
    private long submittedRevision;
    private long minimumHeightRevision = 1;
    private long measuredRevision;
    private long requestedVisualRevision;
    private long readyVisualRevision;
    private HeightKey submittedKey;
    private long cacheLookupRevision = -1;
    private ReplyRenderCache.Result cacheLookup;
    private ReplyRenderCache.Entry submittedCacheEntry;
    private boolean submittedFromCache;
    private HeightKey measuredKey;
    private int measuredHeight;
    private boolean submitScheduled;
    private boolean resizeScheduled;
    private boolean layoutPaused;
    private boolean measuredLayoutPending;
    private long firstFinishedMeasurement;
    private String horizontalRegionJson = "[]";
    private List<RectF> horizontalRegions = Collections.emptyList();
    private List<RichSelectionMenu.Endpoint> selectionHandles = Collections.emptyList();
    private RichSelectionMenu selectionMenu;
    private RichSelectionMagnifier selectionMagnifier;
    private boolean draggingSelection;
    private int selectionPointer = -1;
    private float fingerX, fingerOffsetX, selectionLineTop, selectionLineBottom;
    private final Runnable moveSelectionLens = this::updateSelectionMagnifier;
    private boolean lensFramePending;
    private float lastX, lastY;
    private float selectionX, selectionY;
    private final Runnable submit = this::submit;
    private final Runnable resize = this::applyHeight;
    private final Runnable restoreDocumentTop = this::restoreDocumentTop;
    private long anchorUntil;
    private Runnable preserveAnchor;
    private int branch;

    ChatRichText(ChatMessageText owner, Consumer<String> openUrl, Consumer<String> notice,
                 Runnable beforeResize, ReplyLayoutCache heights) {
        super(owner.getContext());
        this.owner = owner;
        this.openUrl = openUrl;
        this.notice = notice;
        this.beforeResize = beforeResize;
        this.heights = heights;
        renderCache = ReplyRenderCache.get(getContext());
        setTag(TAG);
        setBackgroundColor(Color.TRANSPARENT);
        setVerticalScrollBarEnabled(false);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setTextZoom(textZoom(getContext()));
        addJavascriptInterface(new Host(), "Android");
        setWebViewClient(new WebViewClient() {
            @androidx.annotation.RequiresApi(26)
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                android.util.Log.w("DeepMilkRenderer", "Web renderer exited. didCrash=" + detail.didCrash());
                ChatMessageText message = owner;
                if (message != null) message.richRendererGone(ChatRichText.this);
                dispose();
                return true;
            }
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return RendererAssets.open(getContext().getAssets(), request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (ReplySources.isWebUrl(request.getUrl().toString())) openUrl.accept(request.getUrl().toString());
                return true;
            }
        });
        setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                touchSequence++;
                lastX = event.getX();
                lastY = event.getY();
            }
            if (selecting) trackSelectionPointer(event);
            return false;
        });
        setOnLongClickListener(view -> {
            if (owner == null) return false;
            if (!selecting) showMenuAtTouch();
            return true;
        });
        loadUrl(RendererAssets.ORIGIN + "/index.html");
    }

    private void showMenuAtTouch() {
        ChatMessageText target = owner;
        int sequence = touchSequence;
        selectionX = lastX;
        selectionY = lastY;
        float density = getResources().getDisplayMetrics().density;
        if (!ready) {
            openTouchMenu(target, lastY - 9 * density, lastY + 9 * density);
            return;
        }
        evaluateJavascript("window.DeepMilk.touchTarget(" + lastX / density + "," + lastY / density + ")", result -> {
            if (disposed || owner != target || sequence != touchSequence) return;
            float top = lastY - 9 * density;
            float bottom = lastY + 9 * density;
            try {
                JSONArray rect = new JSONArray(result);
                top = (float) rect.getDouble(0) * density;
                bottom = (float) rect.getDouble(1) * density;
                selectionX = (float) rect.getDouble(2) * density;
                selectionY = (float) rect.getDouble(3) * density;
            } catch (JSONException | NullPointerException noTextAtTouch) {
                // A press on padding or a document that has just changed uses the touch point.
            }
            openTouchMenu(target, top, bottom);
        });
    }

    private void openTouchMenu(ChatMessageText target, float top, float bottom) {
        int start = Math.max(0, Math.min(getHeight(), Math.round(top)));
        int end = Math.max(start, Math.min(getHeight(), Math.round(bottom)));
        target.openRichMenu(start, end);
    }

    void render(String text, boolean streaming, boolean reasoning, List<ReplySources.Source> sources, HeightKey key) {
        int zoom = key == null ? textZoom(getContext()) : key.fontZoom();
        boolean zoomChanged = zoom != getSettings().getTextZoom();
        if (!zoomChanged && key != null && key.equals(submittedKey) && revision == submittedRevision
                && minimumHeightRevision <= revision && getVisibility() == VISIBLE) return;
        if (!zoomChanged && pending != null && key != null && key.equals(pending.key)) return;
        pending = new PendingRender(text, streaming, reasoning, sources, key);
        revision++;
        if (zoomChanged) {
            minimumHeightRevision = revision;
            getSettings().setTextZoom(zoom);
        }
        if (!streaming) {
            removeCallbacks(submit);
            submitScheduled = false;
        }
        if (!layoutPaused && !isSelectingText() && !submitScheduled) {
            submitScheduled = true;
            postDelayed(submit, streaming ? STREAM_INTERVAL_MS : 0);
        }
    }

    private void submit() {
        submitScheduled = false;
        if (disposed || owner == null || layoutPaused || isSelectingText() || pending == null) return;
        PendingRender render = pending;
        if (render.key != null) {
            if (cacheLookupRevision != revision) {
                long requested = cacheLookupRevision = revision;
                cacheLookup = null;
                renderCache.read(render.key, result -> {
                    if (disposed || revision != requested || pending != render) return;
                    cacheLookup = result;
                    submit();
                });
                return;
            }
            if (cacheLookup == null) return;
        }
        if (!ready) return;
        String cached = render.key == null ? null : cacheLookup.serialized();
        submittedCacheEntry = render.key == null ? null : cacheLookup.entry();
        submittedFromCache = cached != null;
        cacheLookup = null;
        pending = null;
        try {
            JSONArray rows = ReplyRenderPayload.sources(render.sources);
            submittedRevision = revision;
            submittedKey = render.key;
            JSONObject data = new JSONObject().put("text", ReplyRenderPayload.citationMarkup(render.text)).put("sources", rows)
                    .put("streaming", render.streaming).put("dark", Ui.colors(getContext()).dark)
                    .put("milk", Ui.colors(getContext()).milk).put("language", AppLanguage.code())
                    .put("reasoning", render.reasoning)
                    .put("key", "reply-" + branch).put("revision", submittedRevision);
            if (cached != null) data.put("cachedRender", cached);
            String reportHeight = submittedKey != null || owner.hasRichPlaceholder() || submittedRevision == minimumHeightRevision
                    ? ";requestAnimationFrame(window.DeepMilk.reportHeight)" : "";
            evaluateJavascript("window.DeepMilk.render(" + data + ")" + reportHeight, null);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    void showPlainText() {
        clearTextSelection();
        minimumHeightRevision = revision + 1;
        firstFinishedMeasurement = 0;
        pending = null;
        removeCallbacks(submit);
        submitScheduled = false;
        setVisibility(GONE);
    }

    boolean isInHorizontalRegion(float x, float y) {
        float density = getResources().getDisplayMetrics().density;
        for (RectF region : horizontalRegions) {
            if (region.contains(x / density, y / density)) return true;
        }
        return false;
    }

    private void updateHorizontalRegions(String json) {
        if (horizontalRegionJson.equals(json)) return;
        horizontalRegionJson = json;
        horizontalRegions = readRects(json);
    }

    private static List<RectF> readRects(String json) {
        List<RectF> regions = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(json);
            for (int i = 0; i < data.length(); i++) {
                JSONArray rect = data.getJSONArray(i);
                regions.add(new RectF((float) rect.getDouble(0), (float) rect.getDouble(1),
                        (float) rect.getDouble(2), (float) rect.getDouble(3)));
            }
        } catch (JSONException invalid) {
            regions.clear();
        }
        return regions;
    }

    boolean isInSelectionHandle(float x, float y) {
        if (!selecting) return false;
        for (var handle : selectionHandles) if (handle.touchBounds().contains(x, y)) return true;
        return false;
    }

    private List<RichSelectionMenu.Endpoint> readSelectionHandles(String json) {
        List<RichSelectionMenu.Endpoint> endpoints = new ArrayList<>(2);
        float density = getResources().getDisplayMetrics().density;
        try {
            JSONArray data = new JSONArray(json);
            for (int i = 0; i < Math.min(2, data.length()); i++) {
                JSONArray handle = data.getJSONArray(i);
                endpoints.add(new RichSelectionMenu.Endpoint(scaledRect(handle, 0, density),
                        scaledRect(handle, 4, density), (float) handle.getDouble(8) * density,
                        (float) handle.getDouble(9) * density, (float) handle.getDouble(10) * density));
            }
        } catch (JSONException invalid) {
            endpoints.clear();
        }
        return endpoints;
    }

    private static RectF scaledRect(JSONArray row, int start, float scale) throws JSONException {
        return new RectF((float) row.getDouble(start) * scale, (float) row.getDouble(start + 1) * scale,
                (float) row.getDouble(start + 2) * scale, (float) row.getDouble(start + 3) * scale);
    }

    private void applyHeight() {
        resizeScheduled = false;
        if (disposed || owner == null || layoutPaused || measuredRevision < minimumHeightRevision
                || getLayoutParams() == null) return;
        if (measuredKey != null && !measuredLayoutPending) heights.put(measuredKey, measuredHeight);
        boolean reveal = owner.hasRichPlaceholder();
        if (reveal && (measuredLayoutPending || !initialFrameReady())) return;
        if (!reveal && getLayoutParams().height == measuredHeight) return;
        if (preserveAnchor != null && android.os.SystemClock.uptimeMillis() < anchorUntil)
            preserveAnchor.run();
        else beforeResize.run();
        getLayoutParams().height = measuredHeight;
        if (reveal) owner.revealRich();
        requestLayout();
    }

    private boolean initialFrameReady() {
        if (readyVisualRevision >= minimumHeightRevision) return true;
        if (requestedVisualRevision < minimumHeightRevision) {
            requestedVisualRevision = measuredRevision;
            postVisualStateCallback(requestedVisualRevision, new VisualStateCallback() {
                @Override public void onComplete(long revision) {
                    if (disposed || owner == null || revision < minimumHeightRevision) return;
                    readyVisualRevision = Math.max(readyVisualRevision, revision);
                    scheduleResize();
                }
            });
        }
        return false;
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // The trace can move the reply while leaving its size unchanged. Chromium needs
        // to draw again with the new visible bounds instead of reusing the previous clip.
        if (changed && owner != null && !disposed) invalidate();
    }

    @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
        super.onScrollChanged(x, y, oldX, oldY);
        if (y != 0 && owner != null && !disposed) {
            removeCallbacks(restoreDocumentTop);
            postOnAnimation(restoreDocumentTop);
        }
    }

    private void restoreDocumentTop() {
        // The enclosing message list owns vertical scrolling, even during WebView height changes.
        if (owner != null && !disposed && getScrollY() != 0) scrollTo(getScrollX(), 0);
    }

    HeightKey reusableKey() {
        if (disposed || !ready || isSelectingText() || owner == null || owner.hasRichPlaceholder()
                || pending != null || resizeScheduled || measuredLayoutPending || getVisibility() != VISIBLE
                || revision != submittedRevision || measuredRevision != revision) return null;
        return measuredKey;
    }

    void park() {
        clearFocus();
        removeCallbacks(restoreDocumentTop);
        owner = null;
        preserveAnchor = null;
        anchorUntil = 0;
        layoutPaused = false;
    }

    void attachTo(ChatMessageText message) {
        owner = message;
        lastX = lastY = 0;
        restoreDocumentTop();
        invalidate();
        evaluateJavascript("window.DeepMilk.reportHeight()", null);
    }

    int documentHeight() { return Math.max(1, measuredHeight); }

    void setLayoutPaused(boolean paused) {
        if (disposed || layoutPaused == paused) return;
        layoutPaused = paused;
        if (!paused) {
            if (pending != null && !submitScheduled) {
                submitScheduled = true;
                post(submit);
            }
            scheduleResize();
        }
    }

    private void scheduleResize() {
        if (layoutPaused || measuredRevision < minimumHeightRevision) return;
        boolean firstFrame = owner != null && owner.hasRichPlaceholder();
        if (firstFrame && measuredLayoutPending) return;
        if (firstFrame && measuredKey != null && readyVisualRevision < minimumHeightRevision) {
            if (submittedFromCache && measuredRevision == submittedRevision) {
                removeCallbacks(resize);
                resizeScheduled = true;
                postOnAnimation(resize);
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (firstFinishedMeasurement == 0) firstFinishedMeasurement = now;
            long remaining = Math.max(0, firstFinishedMeasurement + INITIAL_LAYOUT_MAX_MS - now);
            removeCallbacks(resize);
            resizeScheduled = true;
            postDelayed(resize, Math.min(remaining, INITIAL_LAYOUT_QUIET_MS));
            return;
        }
        if (resizeScheduled) return;
        resizeScheduled = true;
        postOnAnimation(resize);
    }

    boolean isSelectingText() { return selecting; }

    void selectText() {
        if (!ready || disposed || owner == null || !isAttachedToWindow()) return;
        selecting = true;
        float density = getResources().getDisplayMetrics().density;
        evaluateJavascript("window.DeepMilk.selectAt(" + selectionX / density + "," + selectionY / density + ")",
                result -> { if (!"true".equals(result)) finishTextSelection(); });
    }

    void clearTextSelection() {
        if (!selecting || disposed) return;
        evaluateJavascript("window.DeepMilk.clearSelection()", null);
        finishTextSelection();
    }

    private void finishTextSelection() {
        selecting = false;
        draggingSelection = false;
        selectionPointer = -1;
        dismissSelectionMagnifier();
        selectionMagnifier = null;
        selectionHandles = Collections.emptyList();
        if (selectionMenu != null) {
            selectionMenu.close();
            selectionMenu = null;
        }
        if (!disposed && pending != null && !layoutPaused && !submitScheduled) {
            submitScheduled = true;
            post(submit);
        }
    }

    private void dismissSelectionMagnifier() {
        removeCallbacks(moveSelectionLens);
        lensFramePending = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && selectionMagnifier != null)
            selectionMagnifier.dismiss();
    }

    private void trackSelectionPointer(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                selectionPointer = event.getPointerId(0);
                fingerX = event.getX();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (selectionPointer == -1) return;
                int index = event.findPointerIndex(selectionPointer);
                if (index == -1) return;
                fingerX = event.getX(index);
                scheduleSelectionMagnifier();
            }
            case MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.getActionIndex()) != selectionPointer) return;
                selectionPointer = -1;
                dismissSelectionMagnifier();
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                selectionPointer = -1;
                dismissSelectionMagnifier();
            }
            default -> { }
        }
    }

    private void scheduleSelectionMagnifier() {
        if (!draggingSelection || lensFramePending || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        lensFramePending = true;
        postOnAnimation(moveSelectionLens);
    }

    private void updateSelectionMagnifier() {
        lensFramePending = false;
        if (!draggingSelection || selectionPointer == -1 || !isAttachedToWindow() || disposed
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        if (selectionMagnifier == null) selectionMagnifier = new RichSelectionMagnifier(this);
        if (selectionMagnifier.show(fingerX, fingerOffsetX, selectionLineTop, selectionLineBottom))
            scheduleSelectionMagnifier();
    }

    private void setSelectionLensLine(float top, float bottom) {
        float density = getResources().getDisplayMetrics().density;
        selectionLineTop = top * density;
        selectionLineBottom = bottom * density;
        scheduleSelectionMagnifier();
    }

    void setSelectionViewportTouch(boolean active) {
        if (selectionMenu != null) selectionMenu.setViewportTouch(active);
    }

    void preserveAnchor(Runnable action) {
        branch++;
        minimumHeightRevision = revision + 1;
        firstFinishedMeasurement = 0;
        restoreAnchor(action);
    }

    void restoreAnchor(Runnable action) {
        anchorUntil = android.os.SystemClock.uptimeMillis() + 3000;
        preserveAnchor = action;
    }

    @Override public android.view.ActionMode startActionMode(android.view.ActionMode.Callback callback, int type) {
        return null;
    }

    boolean isDisposed() { return disposed; }

    void dispose() {
        if (disposed) return;
        clearTextSelection();
        disposed = true;
        removeCallbacks(submit);
        removeCallbacks(resize);
        removeCallbacks(restoreDocumentTop);
        stopLoading();
        removeJavascriptInterface("Android");
        destroy();
    }

    private final class Host {
        @JavascriptInterface public void ready() {
            post(() -> {
                ready = true;
                removeCallbacks(submit);
                submit();
            });
        }
        @JavascriptInterface public void height(int cssHeight, long receivedRevision, String regions, boolean layoutPending) {
            post(() -> {
                // A queued text update does not invalidate the visible revision's measurements.
                if (disposed || owner == null || receivedRevision < minimumHeightRevision || receivedRevision < measuredRevision
                        || receivedRevision > submittedRevision || getVisibility() == GONE) return;
                measuredRevision = receivedRevision;
                updateHorizontalRegions(regions);
                measuredHeight = Ui.dp(getContext(), Math.max(1, Math.min(1000000, cssHeight)));
                measuredKey = receivedRevision == submittedRevision ? submittedKey : null;
                measuredLayoutPending = layoutPending;
                scheduleResize();
            });
        }
        @JavascriptInterface public boolean copy(String value) {
            return writeClipboard(value, false);
        }
        @JavascriptInterface public void saveRenderCache(long receivedRevision, String serialized) {
            post(() -> {
                if (disposed || owner == null || receivedRevision != revision
                        || receivedRevision != submittedRevision) return;
                renderCache.write(submittedCacheEntry, serialized);
                submittedCacheEntry = null;
            });
        }
        @JavascriptInterface public void copySelection(String value) {
            writeClipboard(value, true);
        }
        private boolean writeClipboard(String value, boolean fromSelection) {
            ChatMessageText target = owner;
            post(() -> {
                if (disposed || (fromSelection && (target != owner || !selecting))) return;
                getContext().getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("DeepMilk", value));
                if (fromSelection) notice.accept(AppLanguage.text("已复制"));
            });
            return true;
        }
        @JavascriptInterface public void selectionClosed() { post(ChatRichText.this::finishTextSelection); }
        @JavascriptInterface public void selectionGeometry(String bounds, boolean allSelected) {
            post(() -> {
                if (!selecting || disposed || !isAttachedToWindow()) return;
                selectionHandles = readSelectionHandles(bounds);
                if (selectionMenu == null) selectionMenu = new RichSelectionMenu(ChatRichText.this,
                        () -> evaluateJavascript("window.DeepMilk.copySelection()", null),
                        () -> evaluateJavascript("window.DeepMilk.selectAll()", null));
                selectionMenu.update(selectionHandles, allSelected);
            });
        }
        @JavascriptInterface public void selectionDragging(boolean dragging, float offsetX, float lineTop,
                                                            float lineBottom) {
            post(() -> {
                if (!selecting || disposed) return;
                if (dragging && selectionPointer == -1) return;
                draggingSelection = dragging;
                if (dragging) {
                    float density = getResources().getDisplayMetrics().density;
                    fingerOffsetX = offsetX * density;
                    setSelectionLensLine(lineTop, lineBottom);
                } else dismissSelectionMagnifier();
                if (selectionMenu != null) selectionMenu.setDragging(dragging);
            });
        }
        @JavascriptInterface public void selectionLensLine(float top, float bottom) {
            post(() -> {
                if (draggingSelection) setSelectionLensLine(top, bottom);
            });
        }
        @JavascriptInterface public void notice(String value) { post(() -> notice.accept(value)); }
        @JavascriptInterface public void open(String url) {
            if (ReplySources.isWebUrl(url)) post(() -> openUrl.accept(url));
        }
        @JavascriptInterface public void citations(String numbers) {
            ChatMessageText target = owner;
            post(() -> {
                if (target != null && owner == target && !disposed) target.showCitations(numbers);
            });
        }
    }
}
