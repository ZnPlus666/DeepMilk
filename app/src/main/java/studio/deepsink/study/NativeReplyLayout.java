package studio.deepsink.study;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

/** A single reply coordinate system shared by drawing, hit testing and selection. */
final class NativeReplyLayout {
    static final class Piece {
        final StaticLayout layout;
        final int x, y;
        final String separator;
        int start;
        Block block;
        Piece(StaticLayout layout, int x, int y, String separator) {
            this.layout = layout;
            this.x = x;
            this.y = y;
            this.separator = separator;
        }
        int left() { return x - block.scroll; }
        int top() { return block.top + y; }
        int end() { return start + layout.getText().length(); }
        int bottom() { return top()+layout.getHeight(); }
        int line(int offset) { return layout.getLineForOffset(offset-start); }
        float edge(int line, int position) {
            if (position >= layout.getLineEnd(line))
                return layout.getParagraphDirection(line)>0 ? layout.getLineRight(line) : layout.getLineLeft(line);
            return layout.getPrimaryHorizontal(position);
        }
        float lineTop(int line) { return top()+layout.getLineTop(line); }
        float lineBottom(int line) { return top()+layout.getLineBottom(line); }
    }

    private final class Block implements Runnable {
        final NativeMarkdown.Row row;
        final int indent;
        final ArrayList<Piece> pieces = new ArrayList<>();
        final ArrayList<Integer> rules = new ArrayList<>();
        int top, height, overflow, scroll;
        final ReplyArtwork.Layer layer;
        boolean dirty;
        Block(NativeMarkdown.Row row, int indent, ReplyArtwork.Layer prior, boolean last) {
            this.row = row;
            this.indent = indent;
            boolean simple = !row.table() && !row.code();
            if (simple) for (var run : row.runs()) if (run.math()) { simple=false; break; }
            layer = simple ? null : prior == null ? new ReplyArtwork.Layer() : prior;
            if (row.code()) code(streaming && last && prior == null);
            else if (row.table()) table();
            else {
                var key = simple && !(streaming && last)
                        ? new ReplyArtwork.Paragraph(row,width,indent,style.scale,style.color(),thought,body.getTypeface())
                        : null;
                StaticLayout layout = key == null ? null : artwork.paragraphs.get(key);
                if (layout == null) {
                    CharSequence text = style.layout(row,indent,width,layer,this);
                    layout = make(text,body,width,row.formula() ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL);
                    if (key != null) artwork.paragraphs.put(key,layout);
                }
                pieces.add(new Piece(layout,0,0,"\n"));
                height = layout.getHeight();
            }
        }

        @Override public void run() {
            if (owner.content() != NativeReplyLayout.this || !blocks.contains(this)) return;
            dirty = true;
            owner.artworkReady();
        }

        void code(boolean typing) {
            String source = row.runs().get(0).text();
            CharSequence text = source;
            if (!row.language().isEmpty() && source.length() <= 32768 && !source.isEmpty()) {
                var key = new ReplyArtwork.Key(source,row.language(),0,0);
                if (typing) {
                    // Paint immediately, but avoid queuing a full parse for each new token.
                    owner.postDelayed(this,120);
                } else {
                    Object value = layer.lookup(artwork,key,this);
                    if (value instanceof CharSequence highlighted) text = highlighted;
                }
            }
            TextPaint font = new TextPaint(body);
            font.setTypeface(Typeface.MONOSPACE);
            font.setTextSize(style.px(13));
            int inset = dp(16);
            // Preserve the Web version's pre-wrap behaviour, including long unbroken identifiers.
            var layout = StaticLayout.Builder.obtain(text,0,text.length(),font,Math.max(1,width-inset*2))
                    .setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                    .setLineSpacing(Math.max(0,style.px(20)-font.getFontSpacing()),1).build();
            pieces.add(new Piece(layout,inset,dp(40)+inset,"\n"));
            height = dp(40)+inset*2+layout.getHeight();
        }

        void table() {
            int count = 0;
            for (var cells : row.cells()) count = Math.max(count,cells.size());
            int[] widths = new int[count];
            int pad = dp(12);
            int max = Math.max(dp(100), Math.min(dp(320), Math.round(width*.42f)));
            ArrayList<CharSequence> texts = new ArrayList<>();
            for (var cells : row.cells()) {
                for (int c=0; c<cells.size(); c++) {
                    var cell = cells.get(c);
                    var data = new NativeMarkdown.Row(0,0,0,"",false,cell.runs());
                    CharSequence text = style.layout(data,0,max,layer,this);
                    int desired = (int)Math.ceil(Layout.getDesiredWidth(text,body));
                    widths[c] = Math.max(widths[c],Math.min(max,Math.max(dp(74),desired)));
                    texts.add(text);
                }
            }
            int i = 0;
            for (var cells : row.cells()) {
                int x = 0, h = 0;
                for (int c=0; c<cells.size(); c++) {
                    Layout.Alignment align = switch (cells.get(c).alignment()) {
                        case "RIGHT" -> Layout.Alignment.ALIGN_OPPOSITE;
                        case "CENTER" -> Layout.Alignment.ALIGN_CENTER;
                        default -> Layout.Alignment.ALIGN_NORMAL;
                    };
                    StaticLayout layout = make(texts.get(i++),body,widths[c],align);
                    pieces.add(new Piece(layout,x,height+dp(8),c==0 ? "\n" : "\t"));
                    h = Math.max(h,layout.getHeight());
                    x += widths[c] + 2*pad;
                }
                height += h + dp(16);
                rules.add(height);
                overflow = Math.max(overflow,x-2*pad-width);
            }
        }

        void draw(Canvas c) {
            c.save();
            c.translate(0,top);
            c.clipRect(0,0,width,height);
            if (row.code()) {
                brush.setColor(skin.dark ? 0xff202124 : 0xfff6f7f9);
                c.drawRoundRect(0,0,width,height,dp(12),dp(12),brush);
                brush.setColor(skin.border);
                c.drawRect(0,dp(40)-1,width,dp(40),brush);
                brush.setColor(style.color());
                brush.setTextSize(style.px(12));
                String lang = row.language().isEmpty() ? "text" : row.language();
                c.save();
                c.clipRect(0,0,Math.max(0,width-button),dp(40));
                c.drawText(lang,dp(14),dp(20)-(brush.ascent()+brush.descent())/2,brush);
                c.restore();
                brush.setColor(skin.hint);
                brush.setTextSize(style.px(13));
                float tx = width-dp(16)-brush.measureText(copyLabel);
                c.drawText(copyLabel,tx,dp(20)-(brush.ascent()+brush.descent())/2,brush);
                if (copyIcon != null) {
                    copyIcon.setBounds((int)tx-dp(19),dp(12),(int)tx-dp(3),dp(28));
                    copyIcon.draw(c);
                }
            }
            brush.setColor(skin.border);
            for (int y : rules) c.drawRect(0,y-1,width,y,brush);
            Rect clip = bounds;
            c.getClipBounds(clip);
            for (Piece part : pieces) {
                if (part.y > clip.bottom || part.y+part.layout.getHeight()<clip.top
                        || part.left()>width || part.left()+part.layout.getWidth()<0) continue;
                c.save();
                c.translate(part.left(),part.y);
                part.layout.draw(c);
                c.restore();
            }
            if (overflow>0 && dragging && gesture==this) {
                float w = (float)width * width / (width+overflow);
                float x = scroll*(width-w)/overflow;
                brush.setColor(skin.hint);
                c.drawRoundRect(x,height-dp(4),x+w,height,dp(2),dp(2),brush);
            }
            c.restore();
        }
    }

    private final ChatMessageText owner;
    private final NativeReplyText style;
    private final ReplyArtwork artwork;
    private final Ui.Colors skin;
    private final TextPaint body;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private final android.graphics.drawable.Drawable copyIcon;
    private final String copyLabel = AppLanguage.text("复制");
    private final int button;
    private final ArrayList<Block> blocks = new ArrayList<>();
    private final ArrayList<Piece> parts = new ArrayList<>();
    private final boolean thought;
    private final float density;
    private NativeMarkdown.Document document;
    private int width, height, length;
    private boolean changed, streaming;
    private String plain;
    private Block gesture;
    private float downX, downY;
    private int downScroll;
    private boolean dragging;

    NativeReplyLayout(ChatMessageText owner, NativeReplyText style, ReplyArtwork artwork, boolean thought) {
        this.owner = owner;
        this.style = style;
        this.artwork = artwork;
        this.thought = thought;
        skin = Ui.colors(owner.getContext());
        density = owner.getResources().getDisplayMetrics().density;
        body = new TextPaint(owner.getPaint());
        body.setTextSize(style.bodySize());
        body.setColor(style.color());
        body.density = density;
        brush.setTextSize(style.px(13));
        button = Math.round(brush.measureText(copyLabel))+dp(48);
        copyIcon = owner.getContext().getDrawable(R.drawable.reply_copy);
        if (copyIcon != null) copyIcon.mutate().setTint(skin.hint);
    }

    private int dp(int n) { return Math.round(density*n); }
    private static StaticLayout make(CharSequence text,TextPaint paint,int width,Layout.Alignment alignment) {
        return StaticLayout.Builder.obtain(text,0,text.length(),paint,Math.max(width,1))
                .setIncludePad(false).setAlignment(alignment).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build();
    }

    boolean matches(NativeReplyText next,boolean reasoning) {
        return thought == reasoning && style.scale == next.scale && style.color()==next.color();
    }

    void set(NativeMarkdown.Document next, boolean live) {
        streaming = live;
        if (document == next) return;
        document = next;
        changed = true;
    }

    void artworkChanged() { changed = true; }

    int measure(int available) {
        if (!changed && available==width) return height;
        if (available != width) { width = available; blocks.clear(); }
        int[] insets = style.insets(document);
        int previousHeight = height;
        height = length = 0;
        parts.clear();
        plain = null;
        NativeMarkdown.Row prev = null;
        int i = 0;
        for (var row : document.rows()) {
            int indent = insets == null ? 0 : insets[row.depth()];
            Block block = i < blocks.size() ? blocks.get(i) : null;
            boolean same = block != null && (block.row == row || block.row.equals(row));
            if (!same || block.dirty || block.indent!=indent) {
                Block next = new Block(row,indent,same ? block.layer : null,i+1 == document.rows().size());
                if (block == null) blocks.add(next);
                else {
                    if (block.row.code()) owner.removeCallbacks(block);
                    next.scroll = Math.min(next.overflow,block.scroll);
                    blocks.set(i,next);
                }
                block = next;
            }
            height += dp(style.spacing(prev,row));
            block.top = height;
            for (Piece piece : block.pieces) {
                if (!parts.isEmpty()) length++;
                piece.start = length;
                piece.block = block;
                length += piece.layout.getText().length();
                parts.add(piece);
            }
            height += block.height;
            prev = row;
            i++;
        }
        if (i < blocks.size()) blocks.subList(i,blocks.size()).clear();
        changed = false;
        if (height!=previousHeight && previousHeight>0) owner.beforeNativeResize();
        return height;
    }

    void draw(Canvas c) {
        c.save();
        c.translate(owner.getPaddingLeft(),owner.getPaddingTop());
        if (c.getClipBounds(bounds)) {
            int top = bounds.top, bottom = bounds.bottom;
            for (Block b : blocks) {
                if (b.top>bottom) break;
                if (b.top+b.height>=top) b.draw(c);
            }
        }
        c.restore();
    }

    List<Piece> parts() { return parts; }
    int length() { return length; }

    String text() {
        if (plain == null) {
            StringBuilder value = new StringBuilder(length);
            for (Piece piece : parts) {
                if (piece.start > value.length()) value.append(piece.separator);
                int offset = value.length();
                var source = piece.layout.getText();
                value.append(source);
                if (source instanceof Spanned spans) {
                    for (var formula : spans.getSpans(0,source.length(),ReplyArtwork.Formula.class)) {
                        value.replace(offset+spans.getSpanStart(formula),offset+spans.getSpanEnd(formula),formula.source);
                    }
                }
            }
            plain = value.toString();
        }
        return plain;
    }

    Piece at(int position) {
        int lo=0,hi=parts.size()-1;
        while (lo<hi) {
            int mid=(lo+hi+1)>>>1;
            if (parts.get(mid).start<=position) lo=mid;
            else hi=mid-1;
        }
        return parts.get(lo);
    }

    Piece nearest(float x, float y) {
        Piece match = parts.get(0);
        float best = Float.MAX_VALUE;
        for (Piece p : parts) {
            if (p.top()>y+best) break;
            float dy = Math.max(0,Math.max(p.top()-y,y-p.bottom()));
            float dx = Math.max(0,Math.max(p.left()-x,x-p.left()-p.layout.getWidth()));
            float distance = dy+dx;
            if (distance<best) { best = distance; match=p; }
        }
        return match;
    }

    int offset(float x,float y) {
        Piece p = nearest(x,y);
        int line = p.layout.getLineForVertical((int)(y-p.top()));
        return p.start+p.layout.getOffsetForHorizontal(line,x-p.left());
    }

    int touchedLine(float x,float y,boolean bottom) {
        Piece p = nearest(x-owner.getPaddingLeft(),y-owner.getPaddingTop());
        int line = p.layout.getLineForVertical((int)(y-owner.getPaddingTop()-p.top()));
        return owner.getPaddingTop()+(int)(bottom ? p.lineBottom(line) : p.lineTop(line));
    }

    ClickableSpan link(float x,float y) {
        if (parts.isEmpty()) return null;
        x -= owner.getPaddingLeft();
        y -= owner.getPaddingTop();
        Piece p = nearest(x,y);
        if (!(p.layout.getText() instanceof Spanned s) || y<p.top() || y>p.bottom()) return null;
        int line = p.layout.getLineForVertical((int)y-p.top());
        x -= p.left();
        if (x<p.layout.getLineLeft(line) || x>p.layout.getLineRight(line)) return null;
        int offset = p.layout.getOffsetForHorizontal(line,x);
        for (ClickableSpan link : s.getSpans(offset,offset,ClickableSpan.class)) return link;
        return null;
    }

    private Block block(float y) {
        for (Block b : blocks) if (y>=b.top && y<b.top+b.height) return b;
        return null;
    }
    boolean horizontal(float y) {
        Block b = block(y-owner.getPaddingTop());
        return b!=null && b.overflow>0;
    }

    boolean touch(MotionEvent event) {
        float x = event.getX()-owner.getPaddingLeft(), y = event.getY()-owner.getPaddingTop();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            gesture = block(y);
            dragging = false;
            downX=x; downY=y;
            if (gesture != null) downScroll = gesture.scroll;
        }
        if (gesture == null) return false;
        if (gesture.row.code() && downX>=width-button && downY<gesture.top+dp(40)) {
            if (action==MotionEvent.ACTION_UP && blocks.contains(gesture)
                    && x>=width-button && y>=gesture.top && y<gesture.top+dp(40)) {
                owner.getContext().getSystemService(ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText("DeepMilk",gesture.row.runs().get(0).text()));
                owner.copiedCode();
            }
            return true;
        }
        if (gesture.overflow==0) return false;
        if (action==MotionEvent.ACTION_MOVE) {
            if (!dragging && ReplyScrollGesture.horizontalIntent(x-downX,y-downY,
                    ViewConfiguration.get(owner.getContext()).getScaledTouchSlop())) {
                dragging = true;
                owner.cancelLongPress();
            }
            if (dragging) {
                gesture.scroll = Math.max(0,Math.min(gesture.overflow,downScroll+Math.round(downX-x)));
                owner.invalidate();
                return true;
            }
        }
        if (dragging && (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)) {
            dragging=false;
            owner.invalidate();
            return true;
        }
        return false;
    }
}
