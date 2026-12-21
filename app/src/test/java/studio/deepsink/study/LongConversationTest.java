package studio.deepsink.study;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LongConversationTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void pageSpanningEmojiUsesBoundedReader() throws Exception {
        File file = temp.newFile();
        String body = "{\"text\":\"🌙" + "中文".repeat(5000) +
                "\",\"branches\":[null,{\"following\":[{\"text\":\"续写\"}]}]}";
        long start = HistoryPages.Source.WINDOW - "{\"text\":\"".length() - 2;
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try (var f = new RandomAccessFile(file,"rw")) {
            f.seek(start);
            f.write(bytes);
            var source = new HistoryPages.Source(f.getChannel());
            var text = new StringWriter();
            try (var input = source.reader(start,bytes.length,true)) { input.transferTo(text); }
            assertEquals("["+body+"]",text.toString());
            assertThrows(IOException.class,()->source.reader(Long.MAX_VALUE,1,true));
            assertThrows(IOException.class,()->source.reader(start,bytes.length+1,true));
        }
    }

    @Test public void searchKeepsContextAcrossWhitespaceAndEmoji() {
        var chat = new ChatStore.Session("test");
        String gap = " \t\n".repeat(1600);
        var message = new ChatStore.Message(true,"前".repeat(2000)+"abc🌙de目标"+gap+"词"+"后".repeat(4000),1);
        chat.messages.add(message);
        var result = HistorySearch.forQuery("目标 词").find(chat,"test",2);
        var hit = result.messages().get(0);
        assertSame(message,hit.target().locate(chat).message());
        assertEquals("…abc🌙de目标 词"+"后".repeat(24)+"…",hit.preview().text());
        assertEquals(new HistorySearch.Range(8,12),hit.preview().matches().get(0));
        String phrase = "长 句 ".repeat(120).trim();
        message.text = phrase;
        assertNotNull(HistorySearch.forQuery(phrase).find(chat,"",1));
    }

    @Test public void groupedReferencesRespectCodePoints() throws Exception {
        var refs = new JSONArray();
        for (int index : new int[]{5,3,1,1,999}) {
            String url = "https://example.org/" + (index==1 ? 1 : 2);
            refs.put(new JSONObject().put("url_citation",new JSONObject().put("url",url).put("end_index",index)));
        }
        var sources = new ReplySources(refs.toString(),"");
        String result = sources.mark("🌙  小猫");
        assertEquals("🌙 [1\u20092](deepsink-source:1,2)  小猫 [1](deepsink-source:1)",result);
        assertEquals(2,sources.list().size());
    }
}
