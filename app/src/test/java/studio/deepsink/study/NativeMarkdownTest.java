package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeMarkdownTest {
    final NativeMarkdown parser = new NativeMarkdown();

    @Test public void chatAndRolePlay() {
        var rows = parser.saved("你好 👋\n\n**她说**，*晚安*。\n天黑了。").rows();
        assertEquals(2, rows.size());
        assertTrue(rows.get(1).runs().get(0).bold());
        assertTrue(rows.get(1).runs().get(2).italic());
        assertEquals("\n", rows.get(1).runs().get(4).text());
        assertEquals("你好 👋", rows.get(0).runs().get(0).text());
    }
    @Test public void groupedSourcesStayBoundToMatchingNumbers() {
        var doc = parser.saved("文字 [1\u20092](deepsink-source:1,2)。");
        assertEquals("deepsink-source:1,2",doc.rows().get(0).runs().get(1).link());
        var one = new ReplySources.Source("Title","https://example.org","site","","","",1);
        var two = new ReplySources.Source("Page","https://example.net","site","","","",2);
        assertTrue(NativeMarkdown.sourcesValid(doc, java.util.Arrays.asList(one,two)));
        assertFalse(NativeMarkdown.sourcesValid(doc, java.util.Collections.singletonList(two)));
        assertNull(parser.saved("[1](deepsink-source:2)"));
    }
    @Test public void chatPunctuationAndTasks() {
        assertNotNull(parser.saved("你好呀~"));
        var rows = parser.saved("- [x] 完成\n- [ ] 待办").rows();
        assertEquals("☑",rows.get(0).marker());
        assertEquals("☐",rows.get(1).marker());
    }

    @Test public void blockStructure() {
        var rows = parser.saved("## 标题\n\n> 温馨提示\n\n3. 甲\n4. 乙\n   - **子项**\n\n---\n\n正文").rows();
        assertEquals(2, rows.get(0).heading());
        assertEquals(1, rows.get(1).quotes());
        assertEquals("3.", rows.get(2).marker());
        assertEquals("4.", rows.get(3).marker());
        assertEquals(2, rows.get(4).depth());
        assertTrue(rows.get(4).runs().get(0).bold());
        assertTrue(rows.get(5).rule());
    }
    @Test public void multiDigitAndWrappedLists() {
        var rows = parser.saved("99. first\n    wrapped\n100. second\n     - inner").rows();
        assertEquals("99.",rows.get(0).marker());
        assertEquals("100.",rows.get(1).marker());
        assertEquals(2,rows.get(2).depth());
        assertEquals("\n",rows.get(0).runs().get(1).text());
    }

    @Test public void historyReaderAndForegroundCanShareImmutableResults() throws Exception {
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var warmup = pool.submit(() -> {
                for (int n=0;n<250;n++) assertEquals("答案"+n,
                        parser.saved("**答案"+n+"**").rows().get(0).runs().get(0).text());
            });
            for (int n=249;n>=0;n--) assertTrue(parser.saved("**答案"+n+"**").rows().get(0).runs().get(0).bold());
            warmup.get();
        } finally { pool.shutdownNow(); }
    }

    @Test public void linksAndCode() {
        var runs = parser.saved("[链接](https://example.org) 和 \u0060x + 1\u0060").rows().get(0).runs();
        assertEquals("https://example.org", runs.get(0).link());
        assertTrue(runs.get(2).code());
        assertEquals("https://example.org",parser.saved("裸链接 https://example.org。").rows().get(0).runs().get(1).link());
    }
    @Test public void nativeBlockKindsAndLiteralPunctuation() {
        for (String sample : new String[]{"$x$", "\\(x\\)", "\\[x\\]", "$$\nx^2\n$$"}) {
            assertTrue(sample,parser.saved(sample).rows().get(0).formula());
        }
        for (String sample : new String[]{"付 $20 或 $30","a < b","A | B", "x \\$y", "价格 $20"}) {
            assertEquals(sample,1,parser.saved(sample).rows().size());
            assertFalse(sample,parser.saved(sample).rows().get(0).formula());
        }
        var doc = parser.saved("普通段落\n\n~~~java\nString s = \"$x$\";\n~~~\n\n|A|B|\n|---|:---:|\n|1|**2**|\n\n最后一段");
        assertEquals(4,doc.rows().size());
        assertEquals("java",doc.rows().get(1).language());
        assertTrue(doc.rows().get(1).runs().get(0).text().contains("$x$"));
        assertEquals("CENTER",doc.rows().get(2).cells().get(0).get(1).alignment());
        assertTrue(doc.rows().get(2).cells().get(1).get(1).runs().get(0).bold());
        assertTrue(parser.saved("~~删除线~~").rows().get(0).runs().get(0).strike());
    }
    @Test public void preserveSpecialRichDocuments() {
        for (String value : new String[]{"~~~mermaid\nA-->B", "A[citation:1]", " [bad](deepsink-source:1)",
                "<b>html</b>", "[label][ref]\n\n[ref]: https://example.org", "![a](b)"})
            assertNull(value, parser.saved(value));
    }
    @Test public void incrementalResultsMatchFreshParseAtEveryStep() {
        var stream = new NativeMarkdown.Stream();
        for (String reply : new String[]{"这是**正文**。\n\n第二段\n\n> 引用\n\n# 标题\n\n1. 任务\n2. 其他",
                "切换版本\n\nA\n\nB *C* 😄", "plain\n\n\n\n---\n\n后面有 $x$",
                "答案\n\n1. 一\n\n2. 二\n\n   - 详情", "她说：\n\n“你**好**。”\n\n她笑了。"}) {
            for (int i=1; i<=reply.length(); i++) {
                String s=reply.substring(0,i);
                assertEquals(s,parser.saved(s),stream.update(parser,s));
            }
        }
    }
    @Test public void reusesParagraphsAndReturnsToNativeAfterEdit() {
        var stream = new NativeMarkdown.Stream();
        var previous = stream.update(parser,"你好\n\nA");
        assertSame(previous.rows().get(0),stream.update(parser,"你好\n\nABC").rows().get(0));
        assertTrue(stream.update(parser,"你好\n\nABC $x$").rows().get(1).runs().get(1).math());
        assertEquals(parser.saved("新版本"),stream.update(parser,"新版本"));
        assertSame(parser.saved("新版本"),parser.saved("新版本"));
    }

    @Test public void longReplyStaysNative() {
        String longText = "长段落".repeat(14000);
        assertEquals(longText,parser.saved(longText).rows().get(0).runs().get(0).text());
        String history = "她说：**今晚见**。\n\n".repeat(300);
        assertEquals(300,parser.saved(history).rows().size());
        assertTrue(parser.saved("~~~python\n"+longText+"\n~~~").rows().get(0).code());
    }

    @Test public void partialBlocksStayNative() {
        var stream = new NativeMarkdown.Stream();
        String content="**开头**\n\n~~~js\nconst x = 2;\n\nconsole.log(x);\n~~~\n\n"
                +"|A|B|\n|---|---|\n|$x$|2|\n\n中间 \\(x^2\\)\n\n$$\na+b\n$$";
        for (int end=1; end<=content.length(); end++) {
            String s=content.substring(0,end);
            var current=stream.update(parser,s);
            assertNotNull(s,current);
            assertEquals(s,parser.saved(s),current);
        }
        var rows = parser.saved(content).rows();
        assertTrue(rows.get(1).code());
        assertTrue(rows.get(2).cells().get(1).get(0).runs().get(0).math());
        assertTrue(rows.get(4).formula());
    }

    @Test public void validateCitationsInsideTables() {
        var table = parser.saved("|列1|列2|\n|---|---|\n|[2](deepsink-source:2)|文字|");
        assertFalse(NativeMarkdown.sourcesValid(table, java.util.Collections.emptyList()));
        var source = new ReplySources.Source("Page","https://example.org","site","","","",2);
        assertTrue(NativeMarkdown.sourcesValid(table, java.util.Collections.singletonList(source)));
    }
}
