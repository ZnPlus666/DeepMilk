package studio.deepsink.study;

import io.noties.markwon.inlineparser.InlineProcessor;
import org.commonmark.node.CustomNode;
import org.commonmark.node.Node;
import org.commonmark.node.Text;

/** Called by the inline parser only outside code. Unpaired delimiters stay literal. */
final class ReplyMathSyntax {
    static final class Formula extends CustomNode {
        final String source;
        Formula(String source) { this.source = source.trim(); }
    }

    static InlineProcessor dollars() {
        return new InlineProcessor() {
            @Override public char specialCharacter() { return '$'; }
            @Override protected Node parse() {
                int start = index;
                boolean block = input.startsWith("$$", index);
                int width = block ? 2 : 1;
                index += width;
                if (index < input.length() && (block || !Character.isWhitespace(input.charAt(index)))) {
                    for (int end=index; end<input.length(); end++) {
                        char c = input.charAt(end);
                        if (c == '\\') { end++; continue; }
                        if (!block && c == '\n') break;
                        if (c != '$' || block && !input.startsWith("$$",end)) continue;
                        if (end == index || !block && (Character.isWhitespace(input.charAt(end-1))
                                || end+1<input.length() && (Character.isDigit(input.charAt(end+1))
                                || input.charAt(end+1)=='$'))) break;
                        String body = input.substring(index,end);
                        if (body.trim().isEmpty()) break;
                        index = end + width;
                        return new Formula(body);
                    }
                }
                return new Text(input.substring(start,index));
            }
        };
    }

    static InlineProcessor brackets() {
        return new InlineProcessor() {
            @Override public char specialCharacter() { return '\\'; }
            @Override protected Node parse() {
                boolean block = input.startsWith("\\[",index);
                if (!block && !input.startsWith("\\(",index)) return null;
                int start = index;
                index += 2;
                int end = input.indexOf(block ? "\\]" : "\\)",index);
                if (end > index && !input.substring(index,end).trim().isEmpty()) {
                    String body = input.substring(index,end);
                    index = end + 2;
                    return new Formula(body);
                }
                return new Text(input.substring(start,index));
            }
        };
    }
}
