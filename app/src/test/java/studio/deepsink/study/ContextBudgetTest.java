package studio.deepsink.study;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ContextBudgetTest {
    @Test public void historySearchIncludesReasoningAndAlternateVersionsOnce() {
        var s = new ChatStore.Session("test");
        var a = new ChatStore.Message(false,"旧正文",1);
        s.messages.add(a);
        a.reasoning = "🧋找到  旧版本";
        a.rememberFirstVersion();
        a.text = "找到新正文";
        a.reasoning = "找到新思考";
        a.createdAt = 2;
        s.addReplyVersion(a);
        var results = HistorySearch.forQuery("找到").find(s,"找到标题",1);
        assertEquals(2,results.messages().size());
        assertTrue(results.messages().get(0).preview().text().contains("新正文"));
        var old = results.messages().get(1).target().locate(s);
        assertTrue(old.changesBranch());
        old.activate(s);
        assertEquals("旧正文",a.text);
        assertNotNull(HistorySearch.forQuery("找到 旧版本").find(s,"",1));
    }

    @Test public void preparedRequestUsesCapturedTurnAndContinuation() throws Exception {
        var s = new ChatStore.Session("snapshot");
        s.messages.add(new ChatStore.Message(true,"before"));
        var a = new ChatStore.Message(false,"answer");
        a.remote = true;
        s.messages.add(a);
        var history = ContextCompaction.capture(s,2);
        a.text = "changed";
        var suffix = List.of(new DeepSeekClient.Turn("user","prompt"),
                new DeepSeekClient.Turn("assistant","partial"),new DeepSeekClient.Turn("user","continue"));
        var options = new DeepSeekClient.Options(true,false,false,true,"system","date");
        var p = DeepSeekClient.prepare(history,suffix,options,new DeepSeekClient.Request());
        assertEquals(2,p.promptIndex());
        assertEquals("answer",p.turns().get(1).content());
        assertEquals(suffix,p.turns().subList(2,5));
        assertFalse(p.options().title());
        assertEquals("date",p.options().latestReminder());
        var empty = ContextCompaction.capture(s,0);
        assertTrue(DeepSeekClient.prepare(empty,suffix,options,new DeepSeekClient.Request()).options().title());
    }

    @Test public void summarizedPrefixStreamedAcrossSkippedPairsAndNewMessages() throws Exception {
        var s = new ChatStore.Session("paged");
        for (int k=0;k<4;k++) {
            s.messages.add(new ChatStore.Message(true,"prompt"+k));
            var a = new ChatStore.Message(false,"answer"+k);
            a.remote = k!=1;
            s.messages.add(a);
        }
        var turns = ContextCompaction.history(s.messages,8);
        var saved = new ContextCompaction.Checkpoint(4,ContextCompaction.fingerprint(turns,4),"summary");
        var input = new ContextCompaction.Input(s.messages,8,null,saved);
        assertEquals(6,input.prefixEnd(saved,()->false));
        assertEquals(-1,input.prefixEnd(saved,()->true));
        var suffix = List.of(new DeepSeekClient.Turn("user","now"));
        var options = new DeepSeekClient.Options(true,false,true,true,"system","date");
        var plan = DeepSeekClient.prepare(input,suffix,options,new DeepSeekClient.Request());
        assertEquals("prompt3",plan.turns().get(0).content());
        assertEquals(2,plan.promptIndex());
        assertTrue(plan.options().systemPrompt().endsWith("summary"));
        assertFalse(plan.options().title());
        s.messages.get(2).text = "not used";
        assertEquals(6,input.prefixEnd(saved,()->false));
        s.messages.get(0).text = "changed";
        assertEquals(-1,input.prefixEnd(saved,()->false));
        var other = DeepSeekClient.prepare(input,suffix,options,new DeepSeekClient.Request());
        assertEquals(6,other.promptIndex());
        assertEquals("system",other.options().systemPrompt());
    }

    @Test public void stoppedBeforePreparationNeverSendsPartialHistory() {
        var request = new DeepSeekClient.Request();
        request.cancel();
        var empty = ContextCompaction.capture(new ChatStore.Session("test"),0);
        assertThrows(java.io.InterruptedIOException.class, () -> DeepSeekClient.prepare(empty,List.of(),
                new DeepSeekClient.Options(false,false,false,false,""),request));
    }

    @Test public void reminderCanBeOmittedWithoutRemovingSystem() throws Exception {
        var turns = List.of(new DeepSeekClient.Turn("user","之前"), new DeepSeekClient.Turn("assistant","嗯"),
                new DeepSeekClient.Turn("user","今天"));
        var on = new DeepSeekClient.Options(false,false,false,false,"设定","日期");
        var off = new DeepSeekClient.Options(false,false,false,false,"设定","");
        var included = DeepSeekClient.body(turns,null,on,null).getJSONArray("messages");
        var omitted = DeepSeekClient.body(turns,null,off,null).getJSONArray("messages");
        assertEquals(5,included.length());
        assertEquals("latest_reminder",included.getJSONObject(3).getString("role"));
        assertEquals(4,omitted.length());
        assertEquals("设定",omitted.getJSONObject(0).getString("content"));
        assertFalse(omitted.toString().contains("latest_reminder"));
    }

    @Test public void independentRepliesAndFailedRegeneration() {
        var a = new ChatStore.Session("A");
        var b = new ChatStore.Session("B");
        var first = new ChatStore.Message(false,"原回复");
        var second = new ChatStore.Message(false,"第二个会话");
        a.messages.add(first);
        b.messages.add(second);
        first.pending = second.pending = true;
        ReplyJobs.settle(b,second,false,false,false);
        assertTrue(first.pending);
        assertFalse(second.pending);
        assertFalse(second.stopped);
        first.rememberFirstVersion();
        first.text = "";
        first.replyError = "中断";
        assertTrue(ReplyJobs.settle(a,first,true,false,true).restoredVersion());
        assertEquals("原回复",first.text);
        assertFalse(first.pending);
        assertEquals("第二个会话",second.text);
    }

    private static JSONObject memoryResult(JSONObject edits) throws Exception {
        return new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", edits.toString()))));
    }

    @Test public void learnsBothSidesAndCorrectsOnlyUniqueEntries() throws Exception {
        JSONObject source = SessionMemory.input("改名为雪", "角色从此叫雪", "- 原名雨");
        assertEquals("改名为雪", source.getString("user_message"));
        assertEquals("角色从此叫雪", source.getString("assistant_message"));
        String original = "保留\n- 原名雨\n- 已放弃的约定";
        JSONObject edits = new JSONObject().put("memories", new JSONArray().put("新设定").put("新设定"))
                .put("updates", new JSONArray().put(new JSONObject().put("from","原名雨").put("to","角色名雪")))
                .put("deletions", new JSONArray().put("已放弃的约定"));
        assertEquals("保留\n- 角色名雪\n- 新设定", SessionMemory.merge(original, memoryResult(edits)));
        assertEquals("保留", SessionMemory.merge("保留", memoryResult(edits)));
        String ambiguous = original + "\n- 原名雨";
        assertEquals(ambiguous, SessionMemory.merge(ambiguous, memoryResult(edits)));
        edits.put("deletions", new JSONArray().put("保留"));
        assertEquals(original, SessionMemory.merge(original, memoryResult(edits)));
    }

    @Test public void oldMemoryTemplatesAndFullNotes() throws Exception {
        JSONObject edits = new JSONObject().put("memories", new JSONArray().put("设定"));
        assertEquals("- 设定", SessionMemory.merge("", memoryResult(edits)));
        String full = "中".repeat(31996) + "\n- A";
        edits.put("updates",new JSONArray().put(new JSONObject().put("from","A").put("to","B")));
        assertEquals(full.replace('A','B'), SessionMemory.merge(full, memoryResult(edits)));
        JSONObject partial = memoryResult(edits);
        partial.getJSONArray("choices").getJSONObject(0).put("finish_reason","length");
        assertEquals(full, SessionMemory.merge(full,partial));
    }

    private static List<DeepSeekClient.Turn> history(int rounds, int length) {
        var turns = new ArrayList<DeepSeekClient.Turn>();
        String text = "中".repeat(length);
        for (int i = 0; i < rounds; i++) {
            turns.add(new DeepSeekClient.Turn("user", text));
            turns.add(new DeepSeekClient.Turn("assistant", text));
        }
        return turns;
    }

    @Test public void autoThresholdAndManualShortHistory() {
        var turns = history(10, 29_991); // 599,980 including per-message overhead
        assertNull(ContextCompaction.plan(turns, null, "", true));
        assertEquals(8, ContextCompaction.plan(turns, null, "中".repeat(20), true).to());
        assertEquals(8, ContextCompaction.plan(history(10, 5), null, "", false).to());
        assertNull(ContextCompaction.plan(history(6, 5), null, "", false));
        assertNull(ContextCompaction.plan(history(10, 500), null, "中".repeat(600_000), true));
    }

    @Test public void respectsWholePairsAndHandlesHugeRecentRounds() {
        var plan = ContextCompaction.plan(history(30, 12_000), null, "", true);
        assertEquals(42, plan.to());
        assertEquals(2, ContextCompaction.plan(history(3, 110_000), null, "", true).to());
        assertNull(ContextCompaction.plan(history(1, 310_000), null, "", true));
        String content = "x".repeat(12_000);
        assertEquals(content, ContextCompaction.sourceText(content));
        String clipped = ContextCompaction.sourceText("x".repeat(95_999) + "🥛" + "y".repeat(96_000));
        assertFalse(clipped.contains("\ud83e"));
        assertTrue(clipped.contains("已省略"));
    }

    @Test public void summarySizeAndCompletionAreValidated() throws Exception {
        JSONObject summary = new JSONObject().put("goal", "中".repeat(32_000));
        for (String key : List.of("constraints","decisions","progress","open_questions","references"))
            summary.put(key, new JSONArray());
        JSONObject choice = new JSONObject().put("message", new JSONObject().put("content", summary.toString()));
        JSONObject response = new JSONObject().put("choices",new JSONArray().put(choice));
        String valid = ContextCompaction.readSummary(response);
        var cp = new ContextCompaction.Checkpoint(2,"a".repeat(64),valid);
        assertEquals(cp,ContextCompaction.Checkpoint.read(cp.toJson()));
        choice.put("finish_reason","length");
        assertThrows(JSONException.class, () -> ContextCompaction.readSummary(response));
        choice.put("finish_reason","stop");
        choice.getJSONObject("message").put("content",summary.put("goal","x".repeat(98_305)).toString());
        assertThrows(JSONException.class, () -> ContextCompaction.readSummary(response));
    }

    @Test public void explicitMessagesCarryLiteralPromptAndDynamicInput() throws Exception {
        for (var kind : List.of(AdvancedApi.Kind.MEMORY, AdvancedApi.Kind.COMPACTION)) {
            var t = AdvancedApi.defaults(kind);
            var body = t.request().getJSONObject("body");
            boolean memory = kind == AdvancedApi.Kind.MEMORY;
            assertEquals(memory ? 2_048 : 16_384, body.getInt("max_tokens"));
            assertEquals(memory ? 60_000 : 300_000,t.request().getInt("timeout_ms"));
            var messages = body.getJSONArray("messages");
            assertEquals(AdvancedApi.defaultPrompt(kind), messages.getJSONObject(0).getString("content"));
            String prompt = "新提示 <character> <API Key>";
            String data = "角色说 <API Key> 和 <Messages>";
            messages.getJSONObject(0).put("content", prompt);
            AdvancedApi.validate(kind,t.request().toString(),t.response().toString());
            var values = java.util.Map.<String,Object>of(AdvancedApi.inputName(kind),data,"API Key","never-inline");
            var actual = (JSONArray) AdvancedApi.expand(messages,values);
            assertEquals(prompt,actual.getJSONObject(0).getString("content"));
            assertEquals(data,actual.getJSONObject(1).getString("content"));
            assertThrows(JSONException.class, () -> AdvancedApi.validate(memory ? AdvancedApi.Kind.COMPACTION :
                    AdvancedApi.Kind.MEMORY,t.request().toString(),t.response().toString()));
        }
        assertEquals(180_000,AdvancedApi.defaults(AdvancedApi.Kind.CHAT).request().getInt("timeout_ms"));
        assertEquals("<Messages>",AdvancedApi.defaults(AdvancedApi.Kind.CHAT).request().getJSONObject("body").getString("messages"));
    }

    @Test public void longMemoryInputKeepsBothEndsAndAllowsLongerMemory() throws Exception {
        String message = "开场" + "中".repeat(65_000) + "结尾";
        String clipped = ContextCompaction.excerpt(message,SessionMemory.MESSAGE_LIMIT);
        assertTrue(clipped.startsWith("开场") && clipped.endsWith("结尾"));
        assertEquals(12_000,ContextCompaction.excerpt("中".repeat(12_000),SessionMemory.MESSAGE_LIMIT).length());
        assertTrue(SessionMemory.append("中".repeat(7_000),List.of("设定")).endsWith("设定"));
        assertEquals(32_000,SessionMemory.append("中".repeat(32_000),List.of("设定")).length());
    }

    @Test public void legacyPromptMigratesWithoutChangingEndpointOrOutputLimit() throws Exception {
        var kind = AdvancedApi.Kind.COMPACTION;
        var old = AdvancedApi.defaults(kind);
        old.request().getJSONObject("body").put("messages","<Messages>").put("max_tokens",9876);
        old.request().put("url","https://example.org/test");
        String template = new JSONObject().put("request",old.request()).put("response",old.response()).toString();
        boolean[] enabled = { true };
        SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (p, method, args) -> switch(method.getName()) {
                    case "getBoolean" -> enabled[0];
                    case "getString" -> switch((String)args[0]) {
                        case "advancedApi.COMPACTION" -> template;
                        case "advancedPrompt.COMPACTION" -> "  只保留决定 <API Key> ";
                        case "advancedPrompt.MEMORY" -> "保存用户偏好";
                        default -> args[1];
                    };
                    case "contains" -> true;
                    default -> throw new AssertionError(method.getName());
                });
        AdvancedApi.initialize(prefs);
        try {
            assertTrue(AdvancedApi.custom(kind));
            String input = new JSONObject().put("new_history",new JSONArray()).toString();
            var payload = new JSONObject().put("messages",new JSONArray().put(
                    new JSONObject().put("role","user").put("content",input)));
            var request = AdvancedApi.prepare(kind,java.net.URI.create("https://example.org"),"private",
                    payload,java.util.Map.of()).request();
            assertEquals("https://example.org/test",request.getString("url"));
            assertEquals(9876,request.getJSONObject("body").getInt("max_tokens"));
            var filled = request.getJSONObject("body").getJSONArray("messages");
            assertEquals("只保留决定 <API Key>",filled.getJSONObject(0).getString("content"));
            assertEquals(input,filled.getJSONObject(1).getString("content"));
            var memory = AdvancedApi.load(prefs,AdvancedApi.Kind.MEMORY);
            assertEquals("保存用户偏好",memory.request().getJSONObject("body").getJSONArray("messages")
                    .getJSONObject(0).getString("content"));
            assertEquals("只保留决定 <API Key>", AdvancedApi.systemPrompt(kind));
            assertEquals("保存用户偏好", AdvancedApi.systemPrompt(AdvancedApi.Kind.MEMORY));
            enabled[0] = false;
            assertFalse(AdvancedApi.custom(kind));
            assertEquals(ContextCompaction.INSTRUCTIONS, AdvancedApi.systemPrompt(kind));
            assertEquals(SessionMemory.EXTRACTION_RULES, AdvancedApi.systemPrompt(AdvancedApi.Kind.MEMORY));
        } finally { AdvancedApi.initialize(null); }
    }
}
