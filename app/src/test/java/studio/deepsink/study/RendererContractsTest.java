package studio.deepsink.study;

import org.junit.Test;
import org.json.JSONArray;
import java.util.List;
import static org.junit.Assert.*;

public final class RendererContractsTest {
    @Test public void onlyTheExistingLocalOriginIsServed() {
        assertEquals("chat-renderer/index.html", RendererAssets.assetPath("https", "deepmilk.local", "/index.html"));
        assertEquals("chat-renderer/font.woff2", RendererAssets.assetPath("https", "deepmilk.local", "/font.woff2"));
        assertNull(RendererAssets.assetPath("http", "deepmilk.local", "/index.html"));
        assertNull(RendererAssets.assetPath("https", "example.org", "/index.html"));
        assertNull(RendererAssets.assetPath("file", null, "/index.html"));
        assertNull(RendererAssets.assetPath("https", "deepmilk.local", "/../private"));
        assertNull(RendererAssets.assetPath("https", "deepmilk.local", null));
    }

    @Test public void scriptStyleAndFontMimeTypesStayStable() {
        String[][] cases = {{"/a.js", "application/javascript"}, {"/a.css", "text/css"},
                {"/a.woff2", "font/woff2"}, {"/a.woff", "font/woff"}, {"/a.ttf", "font/ttf"}, {"/index.html", "text/html"}};
        for (String[] sample : cases) assertEquals(sample[1], RendererAssets.mimeType(sample[0]));
    }

    @Test public void adjacentCitationsKeepTheirNumbersAndSurroundingText() {
        assertEquals("text[citation:1][citation:2]。[citation:3]", ReplyRenderPayload.citationMarkup(
                "text[1,2](deepsink-source:1,2)。[3](deepsink-source:3)"));
        assertEquals("plain $x$", ReplyRenderPayload.citationMarkup("plain $x$"));
        assertEquals("[label](https://example.org)", ReplyRenderPayload.citationMarkup("[label](https://example.org)"));
    }

    @Test public void sourceBridgeKeepsEveryExistingFieldAndOrder() throws Exception {
        var one = new ReplySources.Source("Title", "https://example.org", "Site", "Snippet", "2026/12/08", "https://example.org/icon", 7);
        JSONArray rows = ReplyRenderPayload.sources(List.of(one));
        assertEquals(1, rows.length());
        var row = rows.getJSONObject(0);
        assertEquals(7, row.length());
        assertEquals(7, row.getInt("index"));
        assertEquals(one.url(), row.getString("url"));
        assertEquals(one.title(), row.getString("title"));
        assertEquals(one.site(), row.getString("siteName"));
        assertEquals(one.snippet(), row.getString("snippet"));
        assertEquals(one.date(), row.getString("publishedAt"));
        assertEquals("", row.getString("siteIcon"));
        assertEquals(0, ReplyRenderPayload.sources(List.of()).length());
    }
}
