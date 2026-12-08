package studio.deepsink.study;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.view.inputmethod.BaseInputConnection;

import com.amrdeveloper.codeview.CodeView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static studio.deepsink.study.Ui.*;

public final class ApiJsonInput extends CodeView {
    private static final Pattern TOKENS = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|\\b(?:true|false|null|-?\\d+(?:\\.\\d+)?)\\b|[{}\\[\\]:,]");
    private static final Pattern VARIABLES = Pattern.compile("<[A-Za-z][A-Za-z ]*>");
    private static final class Ink extends ForegroundColorSpan { Ink(int color) { super(color); } }
    private final Runnable highlightTask = () -> highlight(getText());
    private final JsonEditHistory history = new JsonEditHistory();
    private boolean restoring;
    private Runnable changed = () -> {};

    public ApiJsonInput(Context context, AttributeSet attributes) {
        super(context, attributes);
        setTypeface(Typeface.MONOSPACE);
        setTextSize(13);
        setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        setHorizontallyScrolling(false);
        android.text.InputFilter[] filters = getFilters();
        android.text.InputFilter[] limited = java.util.Arrays.copyOf(filters, filters.length + 1);
        limited[filters.length] = new android.text.InputFilter.LengthFilter(100_000);
        setFilters(limited);
        Colors skin = colors(context);
        setTextColor(skin.ink);
        setHighlightColor(skin.dark ? 0x505a91ff : 0x40b0c5ff);
        if (skin.milk) setHighlightColor(skin.dark ? 0x60fbc616 : 0x60fbec96);
        setEnableLineNumber(true);
        setLineNumberTextColor(skin.hint);
        setLineNumberTextSize(getTextSize() * 0.8f);
        setLineNumberTypeface(Typeface.MONOSPACE);
        setEnableAutoIndentation(true);
        setTabLength(2);
        setIndentationStarts(new java.util.HashSet<>(java.util.Arrays.asList('{', '[')));
        setIndentationEnds(new java.util.HashSet<>(java.util.Arrays.asList('}', ']')));
        setShowSoftInputOnFocus(true);
        setTextDirection(TEXT_DIRECTION_LTR);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        addTextChangedListener(new TextWatcher() {
            private String removed;
            private int selectionStart, selectionEnd;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                removed = s.subSequence(start, start + count).toString();
                selectionStart = Math.max(0, getSelectionStart());
                selectionEnd = Math.max(0, getSelectionEnd());
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!restoring) history.record(new JsonEditHistory.Edit(start, removed,
                        s.subSequence(start, start + count).toString(), selectionStart, selectionEnd));
                removeCallbacks(highlightTask);
                postDelayed(highlightTask, 120);
            }
            @Override public void afterTextChanged(Editable text) {
                changed.run();
            }
        });
    }

    void onChanged(Runnable callback) { changed = callback; }
    boolean canUndoEdit() { return history.canUndo(); }
    boolean canRedoEdit() { return history.canRedo(); }

    void loadDocument(String value) {
        restoring = true;
        try { setText(value); setSelection(0); history.clear(); }
        finally { restoring = false; }
        changed.run();
    }

    void undoEdit() { replay(history.undo(), false); }
    void redoEdit() { replay(history.redo(), true); }

    private void replay(JsonEditHistory.Edit edit, boolean forward) {
        if (edit == null) return;
        restoring = true;
        setEnableAutoIndentation(false);
        try {
            getText().replace(edit.start(), edit.start() + (forward ? edit.before().length() : edit.after().length()),
                    forward ? edit.after() : edit.before());
            int start = forward ? edit.start() + edit.after().length() : edit.selectionStart();
            int end = forward ? start : edit.selectionEnd();
            setSelection(Math.min(start, length()), Math.min(end, length()));
        } finally { restoring = false; setEnableAutoIndentation(true); }
        changed.run();
    }

    @Override protected void onSelectionChanged(int start, int end) {
        super.onSelectionChanged(start, end);
        if (changed != null) changed.run();
    }

    @Override protected Editable highlight(Editable text) {
        if (text == null || text.length() > 100_000) return text;
        if (BaseInputConnection.getComposingSpanStart(text) >= 0) {
            removeCallbacks(highlightTask);
            postDelayed(highlightTask, 120);
            return text;
        }
            for (Ink span : text.getSpans(0, text.length(), Ink.class)) text.removeSpan(span);
            for (RoundedPlaceholderSpan span : text.getSpans(0, text.length(), RoundedPlaceholderSpan.class)) text.removeSpan(span);
            Colors skin = colors(getContext());
            Matcher tokens = TOKENS.matcher(text);
            while (tokens.find()) {
                int end = tokens.end();
                while (end < text.length() && Character.isWhitespace(text.charAt(end))) end++;
                boolean property = end < text.length() && text.charAt(end) == ':';
                String value = tokens.group();
                int color = value.startsWith("\"") ? property ? skin.accentText
                        : skin.dark ? 0xffa7d7ad : 0xff276740 : skin.dark ? 0xffb8b1dc : 0xff69519a;
                text.setSpan(new Ink(color), tokens.start(), tokens.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            Matcher variables = VARIABLES.matcher(text);
            while (variables.find()) {
                text.setSpan(new Ink(skin.accentText), variables.start(), variables.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new RoundedPlaceholderSpan(this, skin.dark ? 0x35ffffff : 0x18000000),
                        variables.start(), variables.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        return text;
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(highlightTask);
        cancelHighlighterRender();
        super.onDetachedFromWindow();
    }
}
