package studio.deepsink.study;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ClickableSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.view.View;

import java.util.function.Consumer;

/** Native typography for one independently measured text block. */
final class NativeReplyText {
    private static final int SPAN = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
    private final ReplyArtwork artwork;
    final float scale;
    private final boolean thought;
    private final Ui.Colors skin;
    private final Consumer<String> open;

    NativeReplyText(ChatMessageText owner, boolean thought, Consumer<String> open, ReplyArtwork artwork) {
        this.artwork = artwork;
        this.thought = thought;
        this.open = open;
        skin = Ui.colors(owner.getContext());
        scale = owner.getResources().getDisplayMetrics().density * ChatFontSize.read(owner.getContext()).webZoom(owner.getContext()) / 100f;
    }

    static int fontSize(boolean thought, int level) {
        if (thought) return 14;
        return switch (level) {
            case 1 -> 24;
            case 2 -> 22;
            case 3 -> 20;
            case 4 -> 18;
            default -> 16;
        };
    }

    static int lineHeight(boolean thought, int level) {
        if (thought) return 24;
        return level == 0 ? 26 : Math.max(28, fontSize(false,level) + 10);
    }

    int bodySize() { return px(fontSize(thought,0)); }
    int color() { return thought ? secondary() : skin.dark ? 0xfff9fafb : 0xff0f1115; }
    private int secondary() { return skin.dark ? 0xffcfd3d6 : 0xff61666b; }
    private int linkColor() {
        if (skin.milk) return skin.dark ? 0xffffda55 : 0xffa38f00;
        return skin.dark ? 0xff679efe : 0xff3964fe;
    }
    int px(int size) { return Math.round(scale * size); }

    int[] insets(NativeMarkdown.Document doc) {
        // Reserve enough room for the widest label, including lists starting at 10/100.
        // Keep continuation lines and nested markers aligned with their parent.
        int[] insets = null;
        Paint labels = null;
        for (NativeMarkdown.Row row : doc.rows()) {
            int level = row.depth();
            if (level > 0) {
                if (insets == null) {
                    insets = new int[NativeMarkdown.MAX_NESTING + 1];
                    labels = new Paint(Paint.ANTI_ALIAS_FLAG);
                    labels.setTextSize(bodySize());
                }
                int labelWidth = (int) Math.ceil(labels.measureText(row.marker())) + px(5);
                insets[level] = Math.max(insets[level], Math.max(px(18), labelWidth));
            }
        }
        if (insets != null) {
            for (int i = 1; i < insets.length; i++) insets[i] += insets[i-1];
        }
        return insets;
    }

    CharSequence layout(NativeMarkdown.Row row, int indent, int width, ReplyArtwork.Layer layer, Runnable refresh) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        int start = 0;
        int level = row.heading();
        int size = fontSize(thought,level);
        int line = lineHeight(thought,level);
        if (row.rule()) {
            text.append('\u200b');
            line = 1;
        }
        for (NativeMarkdown.Run run : row.runs()) {
            int from = text.length();
            text.append(run.math() ? run.text().replace('\n',' ') : run.text());
            int to = text.length();
            if (from == to) continue;
            if (run.bold() || run.italic() || level > 0) {
                int style = (run.bold() || level > 0 ? Typeface.BOLD : 0) | (run.italic() ? Typeface.ITALIC : 0);
                text.setSpan(new StyleSpan(style), from, to, SPAN);
            }
            if (run.link() != null && run.link().startsWith(NativeMarkdown.SOURCE)) {
                String numbers = run.link().substring(NativeMarkdown.SOURCE.length());
                for (int at = from; at < to;) {
                    int next = at;
                    while (next < to && text.charAt(next) != '\u2009') next++;
                    if (next > at) text.setSpan(new Badge(scale,skin.dark),at,next,SPAN);
                    at = next + 1;
                }
                text.setSpan(new SourceLink(numbers), from, to, SPAN);
                continue;
            }
            if (run.strike()) text.setSpan(new android.text.style.StrikethroughSpan(),from,to,SPAN);
            if (run.math()) {
                var key = new ReplyArtwork.Key(run.text(),null,px(size),color());
                Object value = layer.lookup(artwork,key,refresh);
                if (value instanceof android.graphics.drawable.Drawable math)
                    text.setSpan(new ReplyArtwork.Formula(math,run.text(),Math.max(1,width-indent),px(size)),from,to,SPAN);
            }
            if (run.code()) {
                var code = new InlineCode(scale,skin.dark);
                TextPaint paint = new TextPaint();
                paint.setTextSize(px(size));
                if (code.getSize(paint,text,from,to,null) <= width-indent)
                    text.setSpan(code,from,to,SPAN);
                else {
                    text.setSpan(new android.text.style.TypefaceSpan("monospace"),from,to,SPAN);
                    text.setSpan(new android.text.style.BackgroundColorSpan(code.background),from,to,SPAN);
                }
            }
            if (!thought && run.link() != null && ReplySources.isWebUrl(run.link()))
                text.setSpan(new WebLink(run.link(), linkColor(), open), from, to, SPAN);
        }
        if (text.length() == start) text.append('\u200b');
        if (level > 0) text.setSpan(new AbsoluteSizeSpan(px(size)), start, text.length(), SPAN);
        text.setSpan(new Paragraph(row, indent, px(line), scale, secondary(), skin.dark), start, text.length(), SPAN);
        return text;
    }

    int spacing(NativeMarkdown.Row prev, NativeMarkdown.Row row) {
        if (prev == null) return 0;
        if (prev.rule() || row.rule()) return thought ? 28 : 32;
        if (row.depth() > 0 && prev.depth() > 0) {
            if (row.depth() > prev.depth()) return 4;
            return row.marker().isEmpty() ? 8 : 6;
        }
        if (row.depth() > 0 && prev.heading() >= (thought ? 3 : 4)) return 8;
        if (thought) return 10;
        return row.heading() > 0 && row.heading() <= 3 ? 20 : 12;
    }

    static final class Paragraph implements LineHeightSpan, LeadingMarginSpan {
        private final int line, indent, quotes, secondary;
        private final boolean rule, dark;
        private final float scale;
        private final String marker;
        Paragraph(NativeMarkdown.Row row, int indent, int line, float scale, int secondary, boolean dark) {
            this.line = line;
            this.scale = scale;
            this.secondary = secondary;
            this.dark = dark;
            this.indent = indent;
            marker = row.marker();
            quotes = row.quotes();
            rule = row.rule();
        }

        @Override public void chooseHeight(CharSequence text, int start, int end, int spanStartY, int y, Paint.FontMetricsInt fm) {
            int h = rule ? line : Math.max(line, fm.descent - fm.ascent);
            int below = rule ? 0 : fm.descent + (h - (fm.descent - fm.ascent)) / 2;
            fm.bottom = fm.descent = below;
            fm.top = fm.ascent = below - h;
        }

        @Override public int getLeadingMargin(boolean first) {
            return indent + Math.round(scale * quotes * 16);
        }

        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline,
                int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
            if (!rule && quotes == 0 && marker.isEmpty()) return;
            if (text instanceof Spanned spans) first = start == spans.getSpanStart(this);
            int old = p.getColor();
            if (rule) {
                p.setColor(dark ? 0xff424448 : 0xffebedf0);
                c.drawRect(0, bottom - line, layout.getWidth(), bottom, p);
            }
            if (quotes > 0) {
                p.setColor(dark ? 0xff81858c : 0xffadb2b8);
                for (int q = 0; q < quotes; q++) {
                    float bar = x + dir * q * 16 * scale;
                    c.drawRect(Math.min(bar, bar + dir*2*scale), top,
                            Math.max(bar, bar + dir*2*scale), bottom, p);
                }
            }
            if (first && !marker.isEmpty()) {
                p.setColor(secondary);
                float right = x + dir * (getLeadingMargin(true) - 5 * scale);
                c.drawText(marker, dir > 0 ? right - p.measureText(marker) : right, baseline, p);
            }
            p.setColor(old);
        }
    }

    private static final class SourceLink extends ClickableSpan {
        private final String numbers;
        SourceLink(String numbers) { this.numbers = numbers; }
        @Override public void onClick(View widget) {
            if (widget instanceof ChatMessageText text) text.showCitations(numbers);
        }
        @Override public void updateDrawState(TextPaint paint) { paint.setUnderlineText(false); }
    }

    private static final class Badge extends ReplacementSpan {
        private final float unit;
        private final boolean dark;
        private final Paint badge = new Paint(Paint.ANTI_ALIAS_FLAG);
        Badge(float unit, boolean dark) {
            this.unit = unit;
            this.dark = dark;
            badge.setTextSize(9*unit);
            badge.setTypeface(Typeface.MONOSPACE);
        }
        private float width(CharSequence text, int start, int end) {
            return Math.max(14*unit,badge.measureText(text,start,end)+8*unit);
        }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            return (int)Math.ceil(width(text,start,end) + 2*unit);
        }
        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            float w = width(text,start,end), base = y - 5*unit;
            badge.setColor(dark ? 0xff2c2c2e : 0xfff5f6f7);
            canvas.drawRoundRect(x,base-11*unit,x+w,base+3*unit,6*unit,6*unit,badge);
            canvas.drawRect(x,base-4*unit,x+6*unit,base+3*unit,badge);
            badge.setColor(dark ? 0xffadb2b8 : 0xff81858c);
            canvas.drawText(text,start,end,x+(w-badge.measureText(text,start,end))/2,base,badge);
        }
    }

    private static final class WebLink extends ClickableSpan {
        private final String url;
        private final int color;
        private final Consumer<String> open;
        WebLink(String url, int color, Consumer<String> open) {
            this.url = url;
            this.color = color;
            this.open = open;
        }
        @Override public void onClick(View widget) { open.accept(url); }
        @Override public void updateDrawState(TextPaint paint) {
            paint.setColor(color);
            paint.setUnderlineText(false);
        }
    }

    private static final class InlineCode extends ReplacementSpan {
        private final float scale;
        private final int background;
        InlineCode(float scale, boolean dark) {
            this.scale = scale;
            background = dark ? 0xff2c2c2e : 0xffebeef2;
        }
        private Paint font(Paint paint) {
            Paint code = new Paint(paint);
            code.setTypeface(Typeface.MONOSPACE);
            code.setTextSize(paint.getTextSize() * .875f);
            return code;
        }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            return (int) Math.ceil(font(p).measureText(text, start, end) + 10*scale);
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            Paint code = font(p);
            code.setColor(background);
            c.drawRoundRect(x, y + code.ascent() - scale, x + code.measureText(text,start,end) + 10*scale,
                    y + code.descent() + scale, 6*scale, 6*scale, code);
            code.setColor(p.getColor());
            c.drawText(text, start, end, x + 5*scale, y, code);
        }
    }
}
