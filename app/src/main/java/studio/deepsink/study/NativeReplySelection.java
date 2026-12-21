package studio.deepsink.study;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.text.Layout;
import android.view.MotionEvent;

import java.util.Arrays;

/** Native counterpart of renderer/selection.ts and host.css. No system ActionMode. */
final class NativeReplySelection {
    private final ChatMessageText view;
    private final NativeReplyLayout content;
    private final RichSelectionMenu menu;
    private final float unit;
    private final int handle, outline, tint;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final Rect clip = new Rect();
    private final Runnable copied;
    private final Runnable lensUpdate = this::updateLens;
    private RichSelectionMenu.Endpoint first, last;
    private RichSelectionMagnifier lens;
    private int from, to, pointer = -1;
    private boolean startDrag, all;
    private float dx, dy, finger;

    NativeReplySelection(ChatMessageText view, Runnable copied) {
        this.view = view;
        content = view.content();
        this.copied = copied;
        unit = view.getResources().getDisplayMetrics().density;
        Ui.Colors skin = Ui.colors(view.getContext());
        handle = skin.milk ? (skin.dark ? 0xffecc000 : 0xffa98900) : 0xff4f7af3;
        outline = skin.milk ? 0x29211e12 : 0x292a4fa0;
        tint = skin.milk ? (skin.dark ? 0x3dfbc616 : 0x42fbc616) : 0x3b4d80f5;
        menu = new RichSelectionMenu(view, this::copy, this::selectAll);
        float a = 2*unit, b = 9*unit;
        shape.addRoundRect(new RectF(0,0,16*unit,18*unit),
                new float[]{a,a,b,b,b,b,b,b},Path.Direction.CW);
    }

    void start(float x, float y) {
        String text = content.text();
        Range range = wordAt(text, offset(x,y));
        from = range.start();
        to = range.end();
        var piece = content.nearest(x-left(),y-top());
        if (piece.layout.getText() instanceof android.text.Spanned spans) {
            int local = offset(x,y)-piece.start;
            for (var formula : spans.getSpans(local,local,ReplyArtwork.Formula.class)) {
                from = piece.start+spans.getSpanStart(formula);
                to = piece.start+spans.getSpanEnd(formula);
                break;
            }
        }
        refresh();
    }

    record Range(int start, int end) {}
    static Range wordAt(String text, int position) {
        int index = Math.max(0, Math.min(text.length()-1, position));
        if (index > 0 && Character.isLowSurrogate(text.charAt(index))) index--;
        if (text.charAt(index) == '\n' && index > 0) index = text.offsetByCodePoints(index, -1);
        int from = index;
        int to = text.offsetByCodePoints(index, 1);
        if (word(text.codePointAt(from))) {
            while (from > 0 && word(text.codePointBefore(from))) from = text.offsetByCodePoints(from,-1);
            while (to < text.length() && word(text.codePointAt(to))) to = text.offsetByCodePoints(to,1);
        }
        return new Range(from,to);
    }

    private static boolean word(int cp) {
        int type = Character.getType(cp);
        return cp == '_' || Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN ||
                Character.isDigit(cp) || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    private void selectAll() {
        all = true;
        from = 0;
        to = content.length();
        refresh();
    }

    private void copy() {
        String value = content.text().substring(from,to).replace("\u200b","");
        view.getContext().getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("DeepMilk", value));
        if (copied != null) copied.run();
        view.closeNativeSelection(true);
    }

    private int left() { return view.getPaddingLeft(); }
    private int top() { return view.getPaddingTop(); }

    private int offset(float x, float y) {
        return content.offset(x-left(),y-top());
    }

    private RichSelectionMenu.Endpoint endpoint(int pos, boolean start) {
        var p = content.at(start ? pos : pos-1);
        int line = p.line(start ? pos : pos-1);
        float x = Math.max(0,Math.min(view.getWidth(),left()+p.left()+p.edge(line,pos-p.start)));
        float upper = top()+p.lineTop(line), lower = top()+p.lineBottom(line);
        Handle h = place(x,upper,lower,start,view.getWidth(),view.getHeight(),unit);
        return new RichSelectionMenu.Endpoint(new RectF(h.hit(),h.y(),h.hit()+24*unit,h.y()+30*unit),
                new RectF(h.gx(),h.gy(),h.gx()+16*unit,h.gy()+18*unit), x, upper, lower);
    }

    record Handle(float hit, float y, float gx, float gy) {}
    static Handle place(float x, float upper, float lower, boolean start, float width, float height, float unit) {
        boolean above = lower + 18*unit > height && upper >= 18*unit;
        boolean leftward = start ? x >= 16*unit : x > width - 16*unit;
        float y = above ? upper - 30*unit : Math.min(lower, height - 18*unit);
        float hit = x - (leftward ? 21 : 3)*unit;
        float gy = above ? upper - 18*unit : y;
        float gx = leftward ? x - 16*unit : x;
        return new Handle(hit,y,gx,gy);
    }

    void refresh() {
        if (to <= from || to > content.length()) return;
        first = endpoint(from,true);
        last = endpoint(to,false);
        menu.update(Arrays.asList(first,last),all);
        view.invalidate();
    }

    void draw(Canvas canvas) {
        if (first == null || !canvas.getClipBounds(clip)) return;
        brush.setColor(tint);
        for (var p : content.parts()) {
            int a = Math.max(p.start,from), b = Math.min(to,p.end());
            if (b<=a || p.bottom()+top()<clip.top || p.top()+top()>clip.bottom) continue;
            Layout layout = p.layout;
            int begin = Math.max(p.line(a),layout.getLineForVertical(clip.top-top()-p.top()));
            int end = Math.min(p.line(b-1),layout.getLineForVertical(clip.bottom-top()-p.top()));
            for (int i=begin; i<=end; i++) {
                float x = p.edge(i,Math.max(a-p.start,layout.getLineStart(i)));
                float y = p.edge(i,Math.min(b-p.start,layout.getLineVisibleEnd(i)));
                canvas.drawRect(left()+p.left()+Math.min(x,y),top()+p.lineTop(i),
                        left()+p.left()+Math.max(x,y),top()+p.lineBottom(i),brush);
            }
        }
        drawHandle(canvas,first);
        drawHandle(canvas,last);
    }

    private void drawHandle(Canvas canvas, RichSelectionMenu.Endpoint end) {
        RectF glyph = end.glyphBounds();
        boolean up = glyph.top < end.lineTop();
        canvas.save();
        canvas.translate(end.x(),up ? glyph.bottom : glyph.top);
        canvas.scale(glyph.left < end.x() ? -1 : 1,up ? -1 : 1);
        brush.setColor(handle);
        canvas.drawPath(shape,brush);
        canvas.clipPath(shape);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeWidth(2*unit);
        brush.setColor(outline);
        canvas.drawPath(shape,brush);
        brush.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    boolean hit(float x, float y) {
        return first != null && (first.touchBounds().contains(x,y) || last.touchBounds().contains(x,y));
    }

    boolean touch(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!hit(event.getX(),event.getY())) return false;
            startDrag = first.touchBounds().contains(event.getX(),event.getY());
            var point = startDrag ? first : last;
            pointer = event.getPointerId(0);
            finger = event.getX();
            dx = finger - point.x();
            dy = event.getY() - (point.lineTop()+point.lineBottom())/2;
            view.getParent().requestDisallowInterceptTouchEvent(true);
            menu.setDragging(true);
            updateLens();
            return true;
        }
        if (pointer == -1) return false;
        int index = event.findPointerIndex(pointer);
        if (index < 0 || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
                action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index) {
            endDrag();
        } else if (action == MotionEvent.ACTION_MOVE && content.length() > 0) {
            finger = event.getX(index);
            int position = offset(finger-dx, event.getY(index)-dy);
            if (startDrag ? position < to : position > from) {
                if (startDrag) from = position;
                else to = position;
                all = false;
                refresh();
            }
            updateLens();
        }
        return true;
    }

    private void updateLens() {
        if (Build.VERSION.SDK_INT < 28 || pointer == -1 || !view.isAttachedToWindow()) return;
        view.removeCallbacks(lensUpdate);
        if (lens == null) lens = new RichSelectionMagnifier(view);
        var point = startDrag ? first : last;
        if (lens.show(finger,dx,point.lineTop(),point.lineBottom())) view.postOnAnimation(lensUpdate);
    }

    private void endDrag() {
        if (pointer == -1) return;
        pointer = -1;
        view.removeCallbacks(lensUpdate);
        if (view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(false);
        if (Build.VERSION.SDK_INT >= 28 && lens != null) lens.dismiss();
        menu.setDragging(false);
    }

    void viewportTouch(boolean active) { menu.setViewportTouch(active); }
    void close() {
        endDrag();
        menu.close();
        view.invalidate();
    }
}
