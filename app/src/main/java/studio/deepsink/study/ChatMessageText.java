package studio.deepsink.study;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.textclassifier.TextClassifier;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

final class ChatMessageText extends TextView {
    private static final long RICH_REVEAL_TIMEOUT_MS = 1000;
    private boolean selecting;
    private boolean selectionRequested;
    private Runnable onSelectionCopied;
    private float touchX, touchY;
    private ClickableSpan touchedLink;
    private long started;
    private boolean waiting;
    private final Paint waitingDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<ReplySources.Source> sources = Collections.emptyList();
    private Consumer<List<ReplySources.Source>> showSources;
    private ChatRichText richText;
    private Consumer<ChatRichText> releaseDocument;
    private Runnable pendingVersionAnchor;
    private Runnable richMenu;
    private boolean updatingRich;
    private boolean richPlaceholder;
    private boolean plainFallback;
    private final Runnable revealPendingText = this::revealPlainFallback;
    private Integer placeholderHeight;
    private int richTouchTop, richTouchBottom;
    private float chatFontSp = 16;

    ChatMessageText(Context context) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 26) setTextClassifier(TextClassifier.NO_OP);
        setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) { return true; }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                boolean changed = false;
                for (int i = menu.size() - 1; i >= 0; i--) {
                    int action = menu.getItem(i).getItemId();
                    if (action == android.R.id.copy || action == android.R.id.selectAll) continue;
                    menu.removeItem(action);
                    changed = true;
                }
                return changed;
            }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return false; }
            @Override public void onDestroyActionMode(ActionMode mode) {}
        });
    }

    void setChatFontSize(float sp) {
        chatFontSp = sp;
        ChatFontSize.applySaved(this, sp);
    }

    void refreshChatFontSize(ChatFontSize choice) {
        choice.apply(this, chatFontSp);
    }

    void onSelectionCopied(Runnable callback) {
        onSelectionCopied = callback;
    }

    @Override public boolean onTextContextMenuItem(int id) {
        boolean handled = super.onTextContextMenuItem(id);
        if (handled && id == android.R.id.copy && onSelectionCopied != null) onSelectionCopied.run();
        return handled;
    }

    void onMenu(Runnable open, boolean userMessage) {
        richMenu = open;
        boolean explicitFeedback = userMessage && Build.VERSION.SDK_INT >= 35;
        setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View view) {
                if (selecting || hasSelection() || waiting || length() == 0) return false;
                touchedLink = null;
                if (explicitFeedback) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    open.run();
                } else if (userMessage) {
                    // Let the framework vibrate before the popup takes focus.
                    view.post(() -> {
                        if (view.isAttachedToWindow()) open.run();
                    });
                } else {
                    open.run();
                }
                return true;
            }

            @Override public boolean onLongClickUseDefaultHapticFeedback(View view) {
                return !explicitFeedback;
            }
        });
    }

    void waiting(boolean show) {
        if (waiting == show) return;
        waiting = show;
        if (show && richText != null) richText.showPlainText();
        setContentDescription(show ? AppLanguage.text("正在等待回复") : null);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (!waiting) {
            if (!richPlaceholder || plainFallback) super.onDraw(canvas);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        waitingDot.setColor(getCurrentTextColor());
        long time = SystemClock.uptimeMillis();
        for (int i = 0; i < 3; i++) {
            float phase = ((time + 900 - 100L * i) % 900) / 900f;
            float alpha = .30f + .70f * Math.min(1, 3 * Math.min(phase, 1 - phase));
            waitingDot.setAlpha(Math.round(255 * alpha));
            canvas.drawCircle((4 + 11 * i) * density, getHeight() / 2f, 2.6f * density, waitingDot);
        }
        postInvalidateOnAnimation();
    }

    void sources(List<ReplySources.Source> items, Consumer<List<ReplySources.Source>> open) {
        sources = items;
        showSources = open;
    }

    List<ReplySources.Source> richSources() { return sources; }

    void showCitations(String numbers) {
        if (showSources == null) return;
        Set<String> requested = new HashSet<>(Arrays.asList(numbers.split(",")));
        List<ReplySources.Source> selection = new ArrayList<>();
        for (ReplySources.Source source : sources) {
            if (requested.contains(Integer.toString(source.number()))) selection.add(source);
        }
        if (!selection.isEmpty()) showSources.accept(selection);
    }

    void selectText() {
        if (renderAnchor() instanceof ChatRichText) {
            richText.selectText();
            return;
        }
        revealPlainFallback();
        selectionRequested = true;
        post(this::startSelection);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && selectionRequested) post(this::startSelection);
    }

    private void startSelection() {
        if (!selectionRequested || !isAttachedToWindow() || !hasWindowFocus()) return;
        selectionRequested = false;
        Layout layout = getLayout();
        if (layout == null || length() == 0 || !requestFocus()) return;

        int line = touchedLine(layout);
        if (layout.getLineLeft(line) == layout.getLineRight(line)) {
            int nearby = line;
            while (nearby > 0 && layout.getLineLeft(nearby) == layout.getLineRight(nearby)) nearby--;
            if (layout.getLineLeft(nearby) == layout.getLineRight(nearby)) {
                while (nearby + 1 < layout.getLineCount()
                        && layout.getLineLeft(nearby) == layout.getLineRight(nearby)) nearby++;
            }
            line = nearby;
        }
        float lineOffset = getTotalPaddingLeft() - getScrollX();
        float left = layout.getLineLeft(line) + lineOffset;
        float right = layout.getLineRight(line) + lineOffset;
        float x = Math.max(left, Math.min(touchX, right));
        float y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f + getTotalPaddingTop() - getScrollY();
        long now = SystemClock.uptimeMillis();
        selecting = true;
        try {
            // The native editor shows its handles when the long-press gesture ends.
            selectionTouch(now, MotionEvent.ACTION_DOWN, x, y);
            performLongClick(x, y);
            selectionTouch(now, MotionEvent.ACTION_UP, x, y);
        } finally {
            selecting = false;
        }
    }

    private void selectionTouch(long downTime, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { super.onTouchEvent(event); }
        finally { event.recycle(); }
    }

    private int touchedLine(Layout layout) {
        return layout.getLineForVertical((int) touchY - getTotalPaddingTop() + getScrollY());
    }

    int touchedLineEdge(boolean bottom) {
        if (renderAnchor() instanceof ChatRichText) {
            return bottom ? richTouchBottom : richTouchTop;
        }
        Layout layout = getLayout();
        if (layout == null) return bottom ? getHeight() : 0;
        int line = touchedLine(layout);
        return (bottom ? layout.getLineBottom(line) : layout.getLineTop(line)) + getTotalPaddingTop() - getScrollY();
    }

    void prepareRich(String raw, Integer cachedHeight) {
        boolean starting = !richPlaceholder;
        boolean geometryChanged = starting || !java.util.Objects.equals(placeholderHeight, cachedHeight);
        if (starting) {
            richPlaceholder = true;
            setGravity(Gravity.TOP | Gravity.START);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            // Streaming updates must share the initial deadline so the placeholder cannot stay blank.
            postDelayed(revealPendingText, RICH_REVEAL_TIMEOUT_MS);
        }
        placeholderHeight = cachedHeight;
        if (!raw.contentEquals(getText())) setRichSource(raw);
        if (geometryChanged) requestLayout();
    }

    private void revealPlainFallback() {
        if (!richPlaceholder || plainFallback) return;
        removeCallbacks(revealPendingText);
        plainFallback = true;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (placeholderHeight != null) requestLayout();
        invalidate();
    }

    private void clearRichPlaceholder() {
        removeCallbacks(revealPendingText);
        richPlaceholder = false;
        plainFallback = false;
        placeholderHeight = null;
    }

    boolean hasRichPlaceholder() { return richPlaceholder; }

    boolean hasRichDocument() { return richText != null; }

    boolean richVisibleIn(Rect viewport, Rect bounds) {
        return (richText.isSelectingText()
                || richText.getGlobalVisibleRect(bounds) && Rect.intersects(viewport, bounds)
                || richPlaceholder && getGlobalVisibleRect(bounds) && Rect.intersects(viewport, bounds));
    }

    boolean parkRich(String raw) {
        if (richText == null || richText.isSelectingText()) return false;
        Integer height = richPlaceholder ? placeholderHeight : Integer.valueOf(richText.documentHeight());
        releaseRich(false);
        prepareRich(raw, height);
        return true;
    }

    void richRendererGone(ChatRichText document) {
        if (richText != document) return;
        clearRichPlaceholder();
        richText = null;
        releaseDocument = null;
        if (document.getParent() instanceof android.view.ViewGroup parent) parent.removeView(document);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        requestLayout();
    }

    boolean mountRich(Consumer<String> openUrl, Consumer<String> notice, Runnable beforeResize,
                      ReplyLayoutCache heights,
                      Consumer<ChatRichText> releaseDocument) {
        if (!(getParent() instanceof android.widget.LinearLayout answer)) return false;
        this.releaseDocument = releaseDocument;
        richText = new ChatRichText(this, openUrl, notice, beforeResize, heights);
        // Keep the document visible to Chromium so animation-frame callbacks can run.
        richText.setAlpha(0);
        richText.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        answer.addView(richText, Math.min(2, answer.getChildCount()), Ui.linear(getContext(), Ui.MATCH, 1));
        if (pendingVersionAnchor != null) richText.preserveAnchor(pendingVersionAnchor);
        pendingVersionAnchor = null;
        return true;
    }

    boolean restoreRich(ChatRichText document, Consumer<ChatRichText> releaseDocument) {
        if (richText != null || !(getParent() instanceof android.widget.LinearLayout answer)) return false;
        this.releaseDocument = releaseDocument;
        richText = document;
        answer.addView(document, Math.min(2, answer.getChildCount()),
                new android.widget.LinearLayout.LayoutParams(Ui.MATCH, document.documentHeight()));
        if (pendingVersionAnchor != null) {
            document.restoreAnchor(pendingVersionAnchor);
            pendingVersionAnchor = null;
        }
        document.attachTo(this);
        revealRich();
        return true;
    }

    void setRichLayoutPaused(boolean paused) {
        if (richText != null) richText.setLayoutPaused(paused);
    }

    void clearRichSelection() {
        if (richText != null) richText.clearTextSelection();
    }

    boolean updateRich(String raw, boolean streaming, boolean reasoning, ChatRichText.HeightKey key) {
        if (richText == null) return false;
        if (richText.getVisibility() == GONE) {
            prepareRich(raw, null);
            richText.getLayoutParams().height = Ui.dp(getContext(), 1);
            richText.setAlpha(0);
            richText.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            richText.setVisibility(VISIBLE);
        }
        if ((!streaming || richPlaceholder) && !raw.contentEquals(getText())) setRichSource(raw);
        richText.render(raw, streaming, reasoning, sources, key);
        return true;
    }

    private void setRichSource(String raw) {
        updatingRich = true;
        try { setText(raw); } finally { updatingRich = false; }
    }

    void revealRich() {
        if (!richPlaceholder) return;
        clearRichPlaceholder();
        richText.setAlpha(1);
        richText.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        requestLayout();
    }

    View renderAnchor() {
        return richText != null && richText.getVisibility() == VISIBLE && !richPlaceholder ? richText : this;
    }

    void preserveRichAnchor(Runnable action) {
        if (richText != null && richText.reusableKey() != null) releaseRich(false);
        if (richText == null) pendingVersionAnchor = action;
        else richText.preserveAnchor(action);
    }

    void openRichMenu(int top, int bottom) {
        richTouchTop = top;
        richTouchBottom = bottom;
        if (richMenu != null && !waiting) richMenu.run();
    }

    @Override public void setText(CharSequence value, BufferType type) {
        if (!updatingRich) pendingVersionAnchor = null;
        if (!updatingRich && (richPlaceholder || richText != null)) {
            clearRichPlaceholder();
            if (richText != null) richText.showPlainText();
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        super.setText(value, type);
    }

    @Override protected void onMeasure(int width, int height) {
        if (!richPlaceholder && richText != null && richText.getVisibility() == VISIBLE) {
            setMeasuredDimension(MeasureSpec.getSize(width), 0);
            return;
        }
        if (richPlaceholder && placeholderHeight != null && !plainFallback) {
            super.onMeasure(width, MeasureSpec.makeMeasureSpec(placeholderHeight, MeasureSpec.EXACTLY));
            return;
        }
        super.onMeasure(width, height);
        if (richPlaceholder && placeholderHeight != null && getMeasuredHeight() < placeholderHeight) {
            setMeasuredDimension(getMeasuredWidthAndState(), resolveSizeAndState(placeholderHeight, height,
                    getMeasuredHeightAndState() & MEASURED_STATE_MASK));
        }
    }

    void disposeRichText() {
        releaseRich(false);
    }

    private void releaseRich(boolean defer) {
        ChatRichText detached = richText;
        Consumer<ChatRichText> release = releaseDocument;
        richText = null;
        releaseDocument = null;
        if (detached == null) return;
        Runnable remove = () -> {
            if (detached.getParent() instanceof android.view.ViewGroup parent) parent.removeView(detached);
            if (release == null) detached.dispose();
            else release.accept(detached);
        };
        if (defer) new android.os.Handler(android.os.Looper.getMainLooper()).post(remove);
        else remove.run();
    }

    @Override protected void onDetachedFromWindow() {
        clearRichPlaceholder();
        pendingVersionAnchor = null;
        releaseRich(true);
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchX = event.getX();
            touchY = event.getY();
            touchedLink = linkAt(touchX, touchY);
            started = SystemClock.uptimeMillis();
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) touchedLink = null;
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && touchedLink != null) {
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (Math.abs(event.getX() - touchX) > slop || Math.abs(event.getY() - touchY) > slop) touchedLink = null;
        }
        boolean handled = super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP && touchedLink != null) {
            ClickableSpan link = touchedLink;
            touchedLink = null;
            if (!hasSelection() && SystemClock.uptimeMillis() - started < ViewConfiguration.getLongPressTimeout()
                    && linkAt(event.getX(), event.getY()) == link) {
                link.onClick(this);
                return true;
            }
        }
        return handled;
    }

    private ClickableSpan linkAt(float x, float y) {
        if (!(getText() instanceof Spanned spans) || getLayout() == null) return null;
        float top = y - getTotalPaddingTop() + getScrollY();
        float left = x - getTotalPaddingLeft() + getScrollX();
        if (top < 0 || top > getLayout().getHeight()) return null;
        int line = getLayout().getLineForVertical((int) top);
        if (left < getLayout().getLineLeft(line) || left > getLayout().getLineRight(line)) return null;
        int offset = getLayout().getOffsetForHorizontal(line, left);
        for (ClickableSpan span : spans.getSpans(offset, offset, ClickableSpan.class)) {
            int end = spans.getSpanEnd(span);
            if (offset < end) return span;
            if (offset == end && end > getLayout().getLineStart(line)) {
                float trailing = getLayout().getPrimaryHorizontal(end);
                float leading = getLayout().getPrimaryHorizontal(getLayout().getOffsetToLeftOf(end));
                if (left >= Math.min(leading, trailing) && left < Math.max(leading, trailing)) return span;
            }
        }
        return null;
    }
}
