package studio.deepsink.study;

import java.io.*;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class UsageAndBranchTest {
    private static final String SAMPLE = "{\"usage\":{\"prompt_tokens\":10297,\"prompt_cache_hit_tokens\":9856,"
            + "\"prompt_cache_miss_tokens\":441,\"completion_tokens\":1334}}";
    private static long time(String datetime) {
        return java.time.Instant.parse(datetime+"Z").toEpochMilli();
    }
    private static ReplyUsage sample() throws Exception {
        return ReplyUsage.parse(new JSONObject(SAMPLE),true,"deepseek-flash",time("2026-12-13T03:28:00"));
    }
    @Test public void officialScreenshotAndStorage() throws Exception {
        var u=sample();
        assertEquals("0.00597412",ReplyUsage.decimal(u.total(),8));
        assertEquals(1,u.percent());
        assertEquals(441,u.miss());
        assertEquals(u,ReplyUsage.read(new JSONObject(u.json().toString())));
        var a=new ChatStore.Message(false,"first");
        a.usage=u;
        assertEquals(u,ChatStore.ReplyVersion.read(a.snapshot().toJson()).usage());
        assertNull(ChatStore.ReplyVersion.read(new JSONObject()).usage());
    }
    @Test public void priceWindowsUseBeijingNotDeviceZone() throws Exception {
        assertTrue(ReplyUsage.peak(time("2026-12-16T01:00:00")));
        assertFalse(ReplyUsage.peak(time("2026-12-16T04:00:00")));
        assertTrue(ReplyUsage.peak(time("2026-12-16T06:00:00")));
        assertFalse(ReplyUsage.peak(time("2026-12-16T10:00:00")));
        assertFalse(ReplyUsage.peak(time("2027-02-08T02:00:00")));
        var u=ReplyUsage.parse(new JSONObject(SAMPLE),true,"deepseek-flash",time("2026-12-16T01:00:00"));
        assertEquals(sample().total()*2,u.total());
    }
    @Test public void usageOnlyStreamFrameIsReadBeforeChoices() throws Exception {
        var request=new DeepSeekClient.Request();
        request.official=true;
        request.model="deepseek-flash";
        request.startedAt=time("2026-12-13T03:28:00");
        var seen=new ArrayList<ReplyUsage>();
        String frames="data: {\"choices\":[{\"delta\":{\"content\":\"hello\"},\"finish_reason\":\"stop\"}]}\n\n"
                +"data: "+SAMPLE+"\n\ndata: [DONE]\n\n";
        String error=DeepSeekClient.readReply(new BufferedReader(new StringReader(frames)),request,
                new DeepSeekClient.Listener() {
                    public void onText(String text,boolean thinking) {}
                    public void onFinished(String error) {}
                    public void onUsage(ReplyUsage u) { seen.add(u); }
                });
        assertNull(error);
        assertEquals(List.of(sample()),seen);
    }
    @Test public void neverInventProviderPriceOrCacheMiss() throws Exception {
        assertNull(ReplyUsage.parse(new JSONObject(),true,"deepseek-flash",0));
        var custom=ReplyUsage.parse(new JSONObject(SAMPLE),false,"deepseek-flash",0);
        assertEquals(-1,custom.total());
        assertEquals(-1,custom.percent());
        var missing=ReplyUsage.parse(new JSONObject("{\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":1}}"),true,"deepseek-flash",0);
        assertEquals(-1,missing.total());
        assertEquals(-1,missing.miss());
        assertEquals(-1,ReplyUsage.parse(new JSONObject(SAMPLE),true,"custom",0).total());
    }
    @Test public void searchCanLeavePromptAndFinishInItsInactiveTail() throws Exception {
        var s=new ChatStore.Session("a");
        var q=new ChatStore.Message(true,"before");
        s.messages.add(q);
        s.messages.add(new ChatStore.Message(false,"old answer"));
        s.forkPrompt(q,new ChatStore.Message(true,"after"));
        var a=new ChatStore.Message(false,"live");
        a.pending=a.remote=true;
        s.messages.add(a);
        var hit=HistorySearch.forQuery("old answer").find(s,"",1).messages().get(0).target().locate(s);
        var route=new ReplyJobs.Route(s,a,false);
        var live=route.navigate(()->hit.activate(s));
        assertTrue(live.pending);
        assertSame(hit.message(),s.messages.get(1));
        live.text+=" done";
        live.usage=sample();
        route.finish(false);
        assertEquals("old answer",s.messages.get(1).text);
        s.switchPrompt(q,1);
        assertEquals("live done",s.messages.get(1).text);
        assertFalse(a.stopped);
        assertFalse(a.pending);
        assertEquals(sample(),a.usage);
    }
    @Test public void leaveAndReturnToRegeneratingVersion() throws Exception {
        var s=new ChatStore.Session("b");
        s.messages.add(new ChatStore.Message(true,"q"));
        var a=new ChatStore.Message(false,"old");
        a.remote=true;
        s.messages.add(a);
        a.rememberFirstVersion();
        s.messages.add(new ChatStore.Message(true,"child"));
        a.text="partial";
        a.pending=true;
        var route=new ReplyJobs.Route(s,a,true);
        var live=route.navigate(()->s.switchReply(a,0));
        assertNotSame(live,a);
        assertEquals("old",a.text);
        assertEquals("child",s.messages.get(2).text);
        live.text+=" (continued)";
        live=route.navigate(()->s.switchReply(a,1));
        assertSame(live,a);
        assertTrue(a.pending);
        assertFalse(a.stopped);
        assertEquals("partial (continued)",a.text);
        live=route.navigate(()->s.switchReply(a,0));
        live.usage=sample();
        live.text+=" done";
        route.finish(false);
        assertEquals("old",a.text);
        assertNull(a.usage);
        s.switchReply(a,1);
        assertEquals("partial (continued) done",a.text);
        assertEquals(sample(),a.usage);
        assertFalse(a.stopped);
    }
    @Test public void exactVersionSearchDuringRegenerationRetainsBothBills() throws Exception {
        var s = new ChatStore.Session("search");
        var q = new ChatStore.Message(true,"q",1);
        var a = new ChatStore.Message(false,"old",2);
        s.messages.add(q);
        s.messages.add(a);
        a.usage=sample();
        a.rememberFirstVersion();
        var old=HistorySearch.forQuery("old").find(s,"",1).messages().get(0).target();
        a.createdAt=3;
        a.text="live";
        a.usage=null;
        a.pending=a.remote=true;
        var path=old.locate(s);
        assertNotNull(path);
        var route=new ReplyJobs.Route(s,a,true);
        var output=route.navigate(()->path.activate(s));
        assertNotSame(output,a);
        assertEquals("old",a.text);
        output.text+=" complete";
        output.usage=ReplyUsage.parse(new JSONObject(SAMPLE),true,"deepseek-v4-pro",time("2026-12-13T03:28:00"));
        route.finish(false);
        var saved=s.snapshotForWrite();
        var row=saved.messages.get(1);
        assertEquals(sample(),row.usage);
        var latest=HistorySearch.forQuery("live complete").find(saved,"",1).messages().get(0).target();
        latest.locate(saved).activate(saved);
        assertEquals(output.usage,row.usage);
        assertFalse(row.stopped);
        assertEquals("old",a.text);
    }

    @Test public void backgroundUsageTracksOriginAndPreservesHistory() throws Exception {
        var s = new ChatStore.Session("mem");
        s.extras = s.extras.record(10,false,sample()).record(20,false,sample());
        var snap = s.snapshotForWrite();
        s.extras = s.extras.record(10,true,sample()).record(20,true,sample());
        var saved = ExtraUsage.read(new org.json.JSONArray(s.extras.json().toString()));
        var earlier = saved.through(10);
        assertEquals(new ExtraUsage.Totals(1,11631,597412),earlier.memory());
        assertEquals(earlier.compression(),earlier.memory());
        assertEquals(0,snap.extras.through(20).compression().calls());
        assertEquals(2,saved.through(20).memory().calls());
        assertEquals(23262,saved.through(20).compression().tokens());
        assertEquals(1194824,saved.through(20).compression().cost());
    }

    @Test public void usageRowsAreIndependentAndUnknownIsNotZero() throws Exception {
        var empty = ExtraUsage.read(null).through(10);
        assertFalse(empty.memory().shown(false));
        assertFalse(empty.compression().shown(false));
        assertTrue(empty.compression().shown(true));
        var stats = ExtraUsage.EMPTY.record(10,false,null).record(10,false,sample()).through(10);
        assertTrue(stats.memory().shown(false));
        assertFalse(stats.compression().shown(false));
        assertEquals(2,stats.memory().calls());
        assertEquals(-1,stats.memory().tokens());
        assertEquals(-1,stats.memory().cost());
    }

    @Test public void totalIncludesBranchesAndEarlierCallsButNotDuplicateSelectedVersions() throws Exception {
        var s=new ChatStore.Session("charges");
        var q=new ChatStore.Message(true,"q",1);
        var a=new ChatStore.Message(false,"first",2);
        s.messages.add(q);
        s.messages.add(a);
        a.usage=sample();
        a.rememberFirstVersion();
        a.text="other version";
        a.createdAt=3;
        s.addReplyVersion(a);
        s.extras = s.extras.record(2,false,sample()).record(3,true,sample()).beforeResume(3,sample());
        var saved=ExtraUsage.read(new org.json.JSONArray(s.extras.json().toString()));
        var stats=saved.through(3);
        assertEquals(1,stats.memory().calls());
        assertEquals(1,stats.compression().calls());
        assertEquals(sample().total()*5,stats.total(ExtraUsage.replyCosts(s.messages,3)));
        assertEquals(sample().total()*2,saved.through(2).total(ExtraUsage.replyCosts(s.messages,2)));
        s.switchReply(a,0);
        assertEquals(sample().total()*5,stats.total(ExtraUsage.replyCosts(s.messages,3)));
        s.forkPrompt(q,new ChatStore.Message(true,"revised",4));
        var b=new ChatStore.Message(false,"next",5);
        b.usage=sample();
        s.messages.add(b);
        assertEquals(sample().total()*6,stats.total(ExtraUsage.replyCosts(s.messages,5)));
        assertEquals(-1,stats.total(-1));
        assertEquals(-1,saved.record(5,true,null).through(5).total(5));
    }

    @Test public void interruptedResumeKeepsSelectedVersion() {
        var s=new ChatStore.Session("c");
        var a=new ChatStore.Message(false,"v1");
        s.messages.add(a);
        a.rememberFirstVersion();
        a.text="v2";
        s.addReplyVersion(a);
        a.pending=true;
        var route=new ReplyJobs.Route(s,a,false);
        var writing=route.navigate(()->s.switchReply(a,0));
        writing.text+=" more";
        route.finish(true);
        assertEquals("v1",a.text);
        assertFalse(a.stopped);
        s.switchReply(a,1);
        assertEquals("v2 more",a.text);
        assertTrue(a.stopped);
    }
}
