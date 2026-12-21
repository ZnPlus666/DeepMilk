package studio.deepsink.study;

import org.commonmark.node.*;
import org.commonmark.ext.gfm.tables.*;
import org.commonmark.ext.gfm.strikethrough.*;
import io.noties.markwon.inlineparser.MarkwonInlineParser;
import org.commonmark.parser.Parser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

/** Immutable display data. A null result delegates the entire message to the Web renderer. */
final class NativeMarkdown {
    record Run(String text, boolean bold, boolean italic, boolean code, String link, boolean strike, boolean math) {
        Run(String text, boolean bold, boolean italic, boolean code, String link) {
            this(text,bold,italic,code,link,false,false);
        }
    }
    record Cell(String alignment, List<Run> runs) {}
    record Row(int heading, int depth, int quotes, String marker, boolean rule, List<Run> runs,
               String language, List<List<Cell>> cells) {
        Row(int heading, int depth, int quotes, String marker, boolean rule, List<Run> runs) {
            this(heading, depth, quotes, marker, rule, runs, null, Collections.emptyList());
        }
        boolean code() { return language != null; }
        boolean table() { return !cells.isEmpty(); }
        boolean formula() { return runs.size() == 1 && runs.get(0).math(); }
    }
    record Document(List<Row> rows) {}
    private record Prefix(String text, List<Row> rows) {}

    // Keep document-wide references in the existing renderer. A currency sign, less-than
    // comparison or literal pipe never decides how the entire reply is drawn.
    private static final Pattern REFERENCES = Pattern.compile("(?m)^ {0,3}\\[[^\\n\\]]+\\]:");
    static final String SOURCE = "deepsink-source:";
    private static final Pattern SOURCE_GROUP = Pattern.compile("deepsink-source:[0-9]+(?:,[0-9]+){0,7}");
    private static final Pattern AUTO_LINK = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s<>，。；！？、（）【】「」“”]+");
    private static final Pattern COMPLEX_BLOCK = Pattern.compile("(?m)^[ \\t]*(?:[>+*#\\-\u0060~]|\\d+[.)])|[\\[\\r$\\\\]");
    private static final Pattern INLINE = Pattern.compile("[~<$*_&\\[\\\\\u0060\\r\\n]|[ \\t]{2}|^(?:\\s|[>+#-]|\\d+[.)])");
    private static final Pattern SPACES = Pattern.compile("[ \\t]{2,}");
    private static final Pattern TASK = Pattern.compile("^\\[[xX ]]\\s+");
    static final int MAX_NESTING = 12;
    private static final int MAX_UNITS = 128 * 1024;
    private final LinkedHashMap<String, Document> cache = new LinkedHashMap<>(32, .75f, true);
    private int units;
    private static final ThreadLocal<Parser> PARSERS = new ThreadLocal<>();

    static final class Stream {
        private Prefix prefix;
        private String latest;
        private Document result;

        Document update(NativeMarkdown engine, String text) {
            if (text.equals(latest)) return result;
            latest = text;
            result = engine.parse(text, this);
            return result;
        }
    }

    Document saved(String source) {
        synchronized (cache) {
            Document hit = cache.get(source);
            if (hit != null) return hit;
        }
        Document result = parse(source, null);
        if (result == null) return null;
        synchronized (cache) {
            Document hit = cache.get(source);
            if (hit != null) return hit;
            cache.put(source, result);
            units += source.length() + result.rows.size() * 48;
            while (units > MAX_UNITS || cache.size() > 80) {
                var it = cache.entrySet().iterator();
                var first = it.next();
                units -= first.getKey().length() + first.getValue().rows.size() * 48;
                it.remove();
            }
        }
        return result;
    }

    private Document parse(String source, Stream stream) {
        if (source.isEmpty() || REFERENCES.matcher(source).find()) return null;
        try {
            ArrayList<Row> rows = new ArrayList<>();
            int from = 0;
            if (stream != null) {
                Prefix previous = stream.prefix;
                if (previous != null && source.startsWith(previous.text)) {
                    rows.addAll(previous.rows);
                    from = previous.text.length();
                } else stream.prefix = null;
                // Only freeze complete prose paragraphs. Lists, definitions and quotes can
                // change earlier blocks when the next line arrives.
                int cut = source.lastIndexOf("\n\n") + 2;
                if (cut > from + 1 && !COMPLEX_BLOCK.matcher(source).region(from, cut).find()) {
                    if (!append(rows, source.substring(from, cut))) return null;
                    stream.prefix = new Prefix(source.substring(0, cut), new ArrayList<>(rows));
                    from = cut;
                }
            }
            if (from < source.length() && !append(rows, source.substring(from))) return null;
            return rows.isEmpty() ? null : new Document(Collections.unmodifiableList(rows));
        } catch (RuntimeException | StackOverflowError malformed) {
            return null;
        }
    }

    private boolean append(List<Row> rows, String text) {
        if (!INLINE.matcher(text).find() && !AUTO_LINK.matcher(text).find() && !text.endsWith(" ")) {
            rows.add(new Row(0, 0, 0, "", false,
                    Collections.singletonList(new Run(text, false, false, false, null))));
            return true;
        }
        Parser parser = PARSERS.get();
        if (parser == null) {
            var inline = MarkwonInlineParser.factoryBuilderNoDefaults();
            inline.addInlineProcessor(ReplyMathSyntax.dollars());
            inline.addInlineProcessor(ReplyMathSyntax.brackets());
            inline.addDelimiterProcessor(new org.commonmark.ext.gfm.strikethrough.internal.StrikethroughDelimiterProcessor());
            parser = Parser.builder().extensions(Collections.singletonList(TablesExtension.create()))
                    .inlineParserFactory(inline.includeDefaults().build()).build();
            PARSERS.set(parser);
        }
        return blocks(parser.parse(text), rows, 0, 0, "");
    }

    static boolean sourcesValid(Document doc, List<ReplySources.Source> sources) {
        for (Row row : doc.rows) {
            if (!validRuns(row.runs,sources)) return false;
            for (var cells : row.cells) for (Cell cell : cells)
                if (!validRuns(cell.runs,sources)) return false;
        }
        return true;
    }

    private static boolean validRuns(List<Run> runs, List<ReplySources.Source> sources) {
        for (Run run : runs) {
            if (run.link == null || !run.link.startsWith(SOURCE)) continue;
            for (String number : run.link.substring(SOURCE.length()).split(",")) {
                boolean found = false;
                for (ReplySources.Source source : sources) {
                    if (number.equals(Integer.toString(source.number()))) {
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
        }
        return true;
    }

    private boolean blocks(Node parent, List<Row> rows, int depth, int quotes, String marker) {
        if (depth + quotes > MAX_NESTING) return false;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            if (node instanceof Paragraph || node instanceof Heading) {
                ArrayList<Run> runs = new ArrayList<>();
                if (!inline(node, runs, false, false, null, 0)) return false;
                if (runs.isEmpty()) {
                    if (!(node instanceof Heading h)) return false;
                    runs.add(new Run("######".substring(0,h.getLevel()),false,false,false,null));
                }
                int level = node instanceof Heading h ? h.getLevel() : 0;
                if (!marker.isEmpty() && TASK.matcher(runs.get(0).text).find()) {
                    Run r = runs.get(0);
                    marker = r.text.charAt(1) == ' ' ? "☐" : "☑";
                    runs.set(0, new Run(TASK.matcher(r.text).replaceFirst(""), r.bold, r.italic, r.code, r.link, r.strike, r.math));
                }
                rows.add(new Row(level, depth, quotes, marker, false, Collections.unmodifiableList(runs)));
            } else if (node instanceof FencedCodeBlock code) {
                String info = code.getInfo() == null ? "" : code.getInfo().trim().split("\\s+", 2)[0];
                if (info.equalsIgnoreCase("mermaid") || info.equalsIgnoreCase("html")) return false;
                String content = code.getLiteral();
                if (content.endsWith("\n")) content = content.substring(0, content.length()-1);
                rows.add(new Row(0,depth,quotes,marker,false,
                        Collections.singletonList(new Run(content,false,false,true,null)), info, Collections.emptyList()));
            } else if (node instanceof TableBlock) {
                List<List<Cell>> grid = new ArrayList<>();
                for (Node section=node.getFirstChild(); section!=null; section=section.getNext()) {
                    for (Node tr=section.getFirstChild(); tr!=null; tr=tr.getNext()) {
                        List<Cell> cells = new ArrayList<>();
                        for (Node td=tr.getFirstChild(); td!=null; td=td.getNext()) {
                            ArrayList<Run> runs = new ArrayList<>();
                            if (!inline(td,runs,grid.isEmpty(),false,null,0)) return false;
                            String align = td instanceof TableCell c && c.getAlignment()!=null ? c.getAlignment().name() : "LEFT";
                            cells.add(new Cell(align,Collections.unmodifiableList(runs)));
                        }
                        if (!cells.isEmpty()) grid.add(Collections.unmodifiableList(cells));
                    }
                }
                if (grid.isEmpty()) return false;
                rows.add(new Row(0,depth,quotes,marker,false,Collections.emptyList(),null,Collections.unmodifiableList(grid)));
            } else if (node instanceof ListBlock) {
                if (!marker.isEmpty()) return false;
                int number = node instanceof OrderedList ol ? ol.getStartNumber() : 0;
                for (Node item = node.getFirstChild(); item != null; item = item.getNext()) {
                    String bullet = node instanceof OrderedList ? number++ + "." : depth == 0 ? "•" : depth == 1 ? "◦" : "▪";
                    if (item.getFirstChild() == null) {
                        // A lone '*' also occurs on the first frame of a streamed bold phrase.
                        rows.add(new Row(0,depth+1,quotes,bullet,false,Collections.emptyList()));
                    } else if (!blocks(item, rows, depth + 1, quotes, bullet)) return false;
                }
            } else if (node instanceof BlockQuote) {
                if (node.getFirstChild() == null)
                    rows.add(new Row(0,depth,quotes+1,marker,false,Collections.emptyList()));
                else if (!marker.isEmpty() || !blocks(node, rows, depth, quotes + 1, "")) return false;
            } else if (node instanceof ThematicBreak && depth == 0 && quotes == 0) {
                rows.add(new Row(0, 0, 0, "", true, Collections.emptyList()));
            } else return false;
            marker = "";
        }
        return true;
    }

    private boolean inline(Node parent, List<Run> runs, boolean bold, boolean italic, String link, int depth) {
        if (depth > 24) return false;
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            String value;
            if (child instanceof Text t) {
                value = t.getLiteral();
                if (value.contains("[citation:")) return false;
                value = SPACES.matcher(value).replaceAll(" ");
                if (link == null) {
                    var matcher = AUTO_LINK.matcher(value);
                    int at = 0;
                    while (matcher.find()) {
                        int end = matcher.end();
                        while (end > matcher.start() && ".,;!?)".indexOf(value.charAt(end-1)) >= 0) end--;
                        if (end <= matcher.start()) continue;
                        String url = value.substring(matcher.start(),end);
                        String target = url.regionMatches(true,0,"www.",0,4) ? "https://" + url : url;
                        if (!ReplySources.isWebUrl(target)) continue;
                        if (matcher.start() > at) runs.add(new Run(value.substring(at,matcher.start()),bold,italic,false,null));
                        runs.add(new Run(url,bold,italic,false,target));
                        at = end;
                    }
                    if (at > 0) {
                        if (at < value.length()) runs.add(new Run(value.substring(at),bold,italic,false,null));
                        continue;
                    }
                }
            } else if (child instanceof Code code) {
                value = code.getLiteral();
            } else if (child instanceof ReplyMathSyntax.Formula formula) {
                runs.add(new Run(formula.source, bold, italic, false, link, false, true));
                continue;
            } else if (child instanceof Strikethrough) {
                int start = runs.size();
                if (!inline(child,runs,bold,italic,link,depth+1)) return false;
                for (int i=start; i<runs.size(); i++) {
                    Run run = runs.get(i);
                    runs.set(i,new Run(run.text,run.bold,run.italic,run.code,run.link,true,run.math));
                }
                continue;
            } else if (child instanceof SoftLineBreak || child instanceof HardLineBreak) value = "\n";
            else if (child instanceof Emphasis || child instanceof StrongEmphasis || child instanceof Link) {
                String target = link;
                if (child instanceof Link a) {
                    target = a.getDestination();
                    if (target.startsWith(SOURCE)) {
                        if (!SOURCE_GROUP.matcher(target).matches() || !(a.getFirstChild() instanceof Text label)
                                || label.getNext() != null || !target.substring(SOURCE.length()).equals(label.getLiteral().replace('\u2009',',')))
                            return false;
                    } else if (target.startsWith("#") || target.startsWith("mailto:")) target = null;
                    else if (!target.contains("://")) target = "https://" + target;
                }
                if (!inline(child, runs, bold || child instanceof StrongEmphasis,
                        italic || child instanceof Emphasis, target, depth + 1)) return false;
                continue;
            } else return false;
            runs.add(new Run(value, bold, italic, child instanceof Code, link));
        }
        return true;
    }
}
