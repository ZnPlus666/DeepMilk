package studio.deepsink.study;

import static org.junit.Assert.*;
import org.junit.Test;
import org.json.*;

public class HistoryLinksTest {
    @Test public void signedQueryIsNotDecoded() {
        String link="https://deepseek-chat-history-exports-prod.obs.cn-east-3.myhuaweicloud.com/example.zip?x=1&Signature=A+%2B%3D%26";
        assertEquals(link,HistoryLinks.parse("下载链接："+link.replace("&","\\&")+"。").download());
        assertNull(HistoryLinks.parse(link.replace(".com/",".com.example.org/")));
        assertNull(HistoryLinks.parse(link.replace("https:","http:")));
        assertNull(HistoryLinks.parse(link+" https://chat.deepseek.com/share/abc"));
    }
    @Test public void extractsMultipleAndRejectsLookalikes() {
        var input=HistoryLinks.parse("分享 https://chat.deepseek.com/share/abc?x=1\nhttps://chat.deepseek.com/share/def/");
        assertEquals(java.util.Arrays.asList("abc","def"),input.shares());
        assertNull(HistoryLinks.parse("https://chat.deepseek.com@other.com/share/test"));
        assertNull(HistoryLinks.parse("https://chat.deepseek.com/share/a%2Fb"));
        assertNull(HistoryLinks.parse("https://chat.deepseek.com:8080/share/test"));
    }
    @Test public void roundTripPreservesThoughtOrder() throws Exception {
        JSONArray calls = new JSONArray(), fragments = new JSONArray();
        HistoryArchiveTools.read(new JSONObject().put("type","TOOL_SEARCH"),calls,"before");
        HistoryArchiveTools.read(new JSONObject().put("type","TOOL_OPEN"),calls,"between");
        HistoryArchiveTools.write(calls.toString(),fragments,"beforebetweenafter",2580);
        assertEquals("before",fragments.getJSONObject(0).getString("content"));
        assertEquals(2.58,fragments.getJSONObject(0).getDouble("elapsed_secs"),0.00001);
        assertEquals("TOOL_SEARCH",fragments.getJSONObject(1).getString("type"));
        assertEquals("between",fragments.getJSONObject(2).getString("content"));
        assertEquals("TOOL_OPEN",fragments.getJSONObject(3).getString("type"));
        assertEquals("after",fragments.getJSONObject(4).getString("content"));
    }
    @Test public void resolvesUnicodeCitationOffsetsAndOpenResults() throws Exception {
        JSONObject page = new JSONObject().put("url","https://example.org/").put("title","Example");
        JSONObject tool = new JSONObject().put("type","TOOL_OPEN").put("id",7).put("result",page);
        JSONArray refs = new JSONArray().put(new JSONObject().put("type","TOOL_OPEN").put("id",7));
        var citations = new HistoryReferences(new JSONArray().put(tool));
        StringBuilder text = new StringBuilder("🌙");
        citations.append(text,"中[reference:0]文[reference:0][reference:1]",refs);
        assertEquals("🌙中文[reference:1]",text.toString());
        assertEquals(2,citations.annotations.getJSONObject(0).getJSONObject("url_citation").getInt("end_index"));
        assertEquals(3,citations.annotations.getJSONObject(1).getJSONObject("url_citation").getInt("end_index"));
        var calls = new JSONArray();
        assertTrue(HistoryArchiveTools.read(tool,calls,"思考"));
        assertEquals(1,new ReplySources(citations.annotations.toString(),calls.toString()).list().size());
        assertEquals("Example",calls.getJSONObject(0).getJSONArray("calls").getJSONObject(0).getJSONObject("page").getString("title"));
    }
}
