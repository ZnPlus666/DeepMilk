package studio.deepsink.study;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.style.ReplacementSpan;
import android.util.LruCache;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import io.noties.markwon.syntax.Prism4jSyntaxHighlight;
import io.noties.markwon.syntax.Prism4jThemeDarkula;
import io.noties.markwon.syntax.Prism4jThemeDefault;
import io.noties.prism4j.Prism4j;
import io.noties.prism4j.annotations.PrismBundle;
import ru.noties.jlatexmath.JLatexMathDrawable;

/** Serialize font/grammar work off the main thread. Cache only immutable results for this page. */
@PrismBundle(include = {"java","javascript","python","json","markup","css","sql","c","cpp","csharp",
        "kotlin","go","yaml","dart","swift","scala","latex","makefile","markdown"},
        grammarLocatorClassName = ".ReplyGrammars")
final class ReplyArtwork {
    // A page owns its layouts. Never share link callbacks with a different chat screen.
    record Paragraph(NativeMarkdown.Row row, int width, int indent, float scale, int color,
                     boolean thought, android.graphics.Typeface typeface) {}
    final LruCache<Paragraph,android.text.StaticLayout> paragraphs = new LruCache<>(384 * 1024) {
        @Override protected int sizeOf(Paragraph key, android.text.StaticLayout layout) {
            return 1024 + layout.getText().length()*4 + layout.getLineCount()*48 + key.row.runs().size()*96;
        }
    };

    record Key(String text, String language, int size, int color) {}
    private static final Pattern COMMAND = Pattern.compile(
            "\\\\(?:input|include|open|write|read|def|newcommand|renewcommand|newenvironment|newcolumntype|DeclareMath|href|url|scalebox|resizebox|rule|kern|hspace|vspace|raisebox|rotatebox)");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final HashMap<Key,ArrayList<WeakReference<Layer>>> jobs = new HashMap<>();
    private final boolean dark;
    private Prism4jSyntaxHighlight prism;
    private final LruCache<Key,Object> cache = new LruCache<>(192 * 1024) {
        @Override protected int sizeOf(Key key, Object result) {
            return 256 + key.text.length() * (key.language == null ? 16 : 4);
        }
    };
    private static final Object FAILED = new Object();

    ReplyArtwork(boolean dark) { this.dark = dark; }

    // A displayed block keeps its results while other blocks may evict them from the page cache.
    // Rebuilding a large table for one completed formula must not restart all the other jobs.
    static final class Layer {
        private final HashMap<Key,Object> ready = new HashMap<>();
        private final java.util.HashSet<Key> pending = new java.util.HashSet<>();
        private Runnable refresh;
        Object lookup(ReplyArtwork page, Key key, Runnable invalidate) {
            refresh = invalidate;
            Object value = ready.get(key);
            if (value != null || !pending.add(key)) return value;
            page.request(key,this);
            return ready.get(key);
        }
        void receive(Key key, Object value, boolean changed) {
            ready.put(key,value);
            pending.remove(key);
            if (changed && value != FAILED) refresh.run();
        }
    }

    private void request(Key key, Layer listener) {
        Object value = cache.get(key);
        if (value != null || worker.isShutdown()) {
            listener.receive(key,value == null ? FAILED : value,false);
            return;
        }
        var existing = jobs.get(key);
        if (existing != null) {
            existing.add(new WeakReference<>(listener));
            return;
        }
        ArrayList<WeakReference<Layer>> listeners = new ArrayList<>();
        listeners.add(new WeakReference<>(listener));
        jobs.put(key,listeners);
        worker.execute(() -> {
            Object result = paint(key);
            main.post(() -> {
                var callbacks = jobs.remove(key);
                if (callbacks == null) return;
                cache.put(key,result);
                for (var ref : callbacks) {
                    Layer callback = ref.get();
                    if (callback != null) callback.receive(key,result,true);
                }
            });
        });
    }

    private Object paint(Key key) {
        try {
            if (key.language != null) {
                if (prism == null) prism = Prism4jSyntaxHighlight.create(new Prism4j(new ReplyGrammars()),
                        dark ? Prism4jThemeDarkula.create() : Prism4jThemeDefault.create());
                CharSequence text = prism.highlight(alias(key.language),key.text);
                return text != null && key.text.contentEquals(text) ? text : FAILED;
            }
            if (key.text.length() > 4096 || COMMAND.matcher(key.text).find()) return FAILED;
            Drawable math = JLatexMathDrawable.builder(key.text).textSize(key.size).color(key.color).build();
            int width = math.getIntrinsicWidth(), height = math.getIntrinsicHeight();
            if (width < 1 || height < 1 || width > 32768 || height > 4096) return FAILED;
            math.setBounds(0,0,width,height);
            return math;
        } catch (RuntimeException | LinkageError | StackOverflowError invalid) {
            return FAILED; // Unfinished or unsupported syntax keeps readable source text.
        }
    }

    private static String alias(String lang) {
        return switch (lang.toLowerCase(Locale.ROOT)) {
            case "py" -> "python";
            case "js" -> "javascript";
            case "xml","vue" -> "markup";
            case "c++","cc" -> "cpp";
            case "cs","c#" -> "csharp";
            case "kt" -> "kotlin";
            case "golang" -> "go";
            case "yml" -> "yaml";
            case "md" -> "markdown";
            case "tex" -> "latex";
            default -> lang.toLowerCase(Locale.ROOT);
        };
    }

    void close() {
        worker.shutdownNow();
        jobs.clear();
        cache.evictAll();
        paragraphs.evictAll();
    }

    static final class Formula extends ReplacementSpan {
        final Drawable math;
        final String source;
        final int width, above, below;
        final float scale;
        Formula(Drawable math, String source, int limit, int size) {
            this.math = math;
            this.source = source;
            scale = Math.min(1f,(float)limit / math.getIntrinsicWidth());
            width = Math.round(math.getIntrinsicWidth() * scale);
            int height = Math.round(math.getIntrinsicHeight()*scale);
            above = (height+size/2)/2;
            below = height-above;
        }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                p.getFontMetricsInt(fm);
                fm.top = fm.ascent = Math.min(fm.ascent,-above);
                fm.bottom = fm.descent = Math.max(fm.descent,below);
            }
            return width;
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            c.save();
            c.translate(x,y-above);
            c.scale(scale,scale);
            math.draw(c);
            c.restore();
        }
    }
}
