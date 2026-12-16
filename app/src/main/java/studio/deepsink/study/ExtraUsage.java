package studio.deepsink.study;

import org.json.JSONArray;

// Immutable records are shared with background saves. They contain no prompt or reply text.
final class ExtraUsage {
    record Totals(long calls, long tokens, long cost) {
        static final Totals ZERO = new Totals(0,0,0);
        Totals plus(long n, long amount) {
            return new Totals(calls+1,add(tokens,n),add(cost,amount));
        }
        private static long add(long a,long b) {
            return a < 0 || b < 0 || Long.MAX_VALUE-a < b ? -1 : a+b;
        }
        boolean shown(boolean existing) { return existing || calls > 0; }
    }
    record Summary(Totals memory, Totals compression,long priorReplies) {
        long total(long replies) {
            return Totals.add(Totals.add(replies,priorReplies),Totals.add(memory.cost(),compression.cost()));
        }
    }

    // Only the newest request's detail survives when a reply is continued.
    // Keep its previous charge separately, without counting it as a memory call.
    ExtraUsage beforeResume(long turn,ReplyUsage previous) {
        return previous == null ? this : new ExtraUsage(this,turn,false,0,previous.total(),true);
    }

    static long replyCosts(java.util.List<ChatStore.Message> messages,long cutoff) {
        long sum=0;
        var lines = new java.util.ArrayDeque<java.util.Iterator<ChatStore.Message>>();
        lines.push(messages.iterator());
        while (!lines.isEmpty()) {
            if (Thread.currentThread().isInterrupted()) return -1;
            if (!lines.peek().hasNext()) { lines.pop(); continue; }
            var m=lines.peek().next();
            if (!m.fromUser) {
                if (m.createdAt<=cutoff && m.usage!=null) sum=Totals.add(sum,m.usage.total());
                for (int i=0;i<m.versions.size();i++) {
                    if (i==m.versionIndex) continue;
                    var v=m.versions.get(i);
                    if (v.createdAt()<=cutoff && v.usage()!=null) sum=Totals.add(sum,v.usage().total());
                }
            }
            if (sum<0) return -1;
            for (var tail:m.replyBranches.values()) lines.push(tail.iterator());
            for (var branch:m.branches) if (branch!=null) lines.push(branch.following().iterator());
        }
        return sum;
    }
    static final ExtraUsage EMPTY = new ExtraUsage(null,0,false,0,0);
    private final ExtraUsage previous;
    private final long turn, tokens, cost;
    private final boolean compression, priorReply;
    private ExtraUsage(ExtraUsage previous,long turn,boolean compression,long tokens,long cost) {
        this(previous,turn,compression,tokens,cost,false);
    }
    private ExtraUsage(ExtraUsage previous,long turn,boolean compression,long tokens,long cost,boolean priorReply) {
        this.priorReply=priorReply;
        this.previous=previous;
        this.turn=turn;
        this.compression=compression;
        this.tokens=tokens;
        this.cost=cost;
    }
    ExtraUsage record(long turn,boolean compression,ReplyUsage usage) {
        long n=usage==null || usage.input()<0 || usage.output()<0 ? -1 : (long)usage.input()+usage.output();
        return new ExtraUsage(this,turn,compression,n,usage==null ? -1 : usage.total());
    }
    Summary through(long cutoff) {
        Totals memory=Totals.ZERO, compact=Totals.ZERO;
        long prior=0;
        for (ExtraUsage e=this; e.previous!=null; e=e.previous) {
            if (e.turn>cutoff) continue;
            if (e.priorReply) prior=Totals.add(prior,e.cost);
            else if (e.compression) compact=compact.plus(e.tokens,e.cost);
            else memory=memory.plus(e.tokens,e.cost);
        }
        return new Summary(memory,compact,prior);
    }
    JSONArray json() {
        JSONArray out=new JSONArray();
        for (ExtraUsage e=this; e.previous!=null; e=e.previous) {
            JSONArray entry=new JSONArray().put(e.turn).put(e.compression).put(e.tokens).put(e.cost);
            if (e.priorReply) entry.put(true);
            out.put(entry);
        }
        return out;
    }
    static ExtraUsage read(JSONArray data) {
        ExtraUsage result=EMPTY;
        if (data!=null) for (int i=data.length()-1;i>=0;i--) {
            JSONArray e=data.optJSONArray(i);
            if (e!=null && e.length()>=4) result=new ExtraUsage(result,e.optLong(0),e.optBoolean(1),e.optLong(2,-1),e.optLong(3,-1),e.optBoolean(4,false));
        }
        return result;
    }
}
