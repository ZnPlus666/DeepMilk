package studio.deepsink.study;

import android.database.sqlite.SQLiteDatabase;
import android.util.JsonReader;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static studio.deepsink.study.ChatStore.Message;

// The immutable JSON remains authoritative. SQLite indexes byte ranges in bounded
// transactions, so a missing index can always be rebuilt from the original record.
final class HistoryPages extends AbstractList<Message> implements RandomAccess {
    static final int THRESHOLD = 2 << 20;
    private static final int BATCH = 512;
    private static final class Slot {
        final long start;
        final int length;
        volatile WeakReference<Message> loaded;
        volatile Message dirty;
        Slot(long start,int length) { this.start=start; this.length=length; }
        Slot(Message m) { this(-1,0); dirty=m; }
        Message peek() { return dirty!=null ? dirty : loaded==null ? null : loaded.get(); }
    }
    private final ArrayList<Slot> rows = new ArrayList<>();
    private final LinkedHashMap<Slot,Message> cache = new LinkedHashMap<>(32,0.75f,true);
    private int cached;
    private final Source source;

    static final class Source {
        // Read-only mappings keep snapshots valid after an atomic replacement unlinks the old file.
        static final int WINDOW = 32 << 20;
        final ArrayList<ByteBuffer> blocks = new ArrayList<>();
        final long size;
        Source(FileChannel input) throws IOException {
            size=input.size();
            for (long at=0; at<size; at+=WINDOW)
                blocks.add(input.map(FileChannel.MapMode.READ_ONLY,at,Math.min(WINDOW,size-at)));
        }
        // Use the same JSON parser for a single message and a whole session.
        // Stream large mapped spans through a bounded decoder, including UTF-8
        // characters split across two map windows.
        Reader reader(long start, int count, boolean message) throws IOException {
            if (count <= 0 || start < 0 || start > size-count) throw new IOException("Invalid message span");
            String prefix = message ? "[" : "";
            String suffix = message ? "]" : "[]}";
            var span = new InputStream() {
                long at = start;
                int left = count;
                ByteBuffer block;
                private ByteBuffer current() {
                    if (block == null || !block.hasRemaining()) {
                        block = blocks.get((int)(at/WINDOW)).duplicate();
                        block.position((int)(at%WINDOW));
                    }
                    return block;
                }
                @Override public int read() {
                    if (left == 0) return -1;
                    int value = current().get() & 255;
                    at++;
                    left--;
                    return value;
                }
                @Override public int read(byte[] data,int off,int length) {
                    if (length == 0) return 0;
                    if (left == 0) return -1;
                    int take = Math.min(Math.min(left,length),current().remaining());
                    block.get(data,off,take);
                    at += take;
                    left -= take;
                    return take;
                }
            };
            // Avoid allocating a decoder buffer per short chat message.
            if (count <= 8192) {
                byte[] bytes = new byte[count];
                for (int n=0;n<count;) n+=span.read(bytes,n,count-n);
                return new StringReader(prefix + new String(bytes,StandardCharsets.UTF_8) + suffix);
            }
            InputStream input = new SequenceInputStream(Collections.enumeration(Arrays.asList(
                    new ByteArrayInputStream(prefix.getBytes(StandardCharsets.US_ASCII)),span,
                    new ByteArrayInputStream(suffix.getBytes(StandardCharsets.US_ASCII)))));
            return new InputStreamReader(input,StandardCharsets.UTF_8);
        }
    }
    private HistoryPages(Source source) { this.source=source; }
    static File index(File file) { return new File(file.getPath()+".pages"); }
    static void delete(File file) {
        file.delete();
        File idx=index(file);
        if (idx.exists()) SQLiteDatabase.deleteDatabase(idx);
    }

    // The local record writer always places the messages array last.
    interface Span { void accept(int sequence, long start, long length) throws IOException; }
    static void scan(InputStream input,Span sink) throws IOException {
        int depth=0,seq=0;
        boolean string=false,escape=false,closed=false;
        long pos=0,first=-1,start=-1;
        byte[] buf=new byte[65536];
        for (int n;(n=input.read(buf))!=-1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            for (int i=0;i<n;i++,pos++) {
                int c=buf[i];
                if (string) {
                    if (escape) escape=false;
                    else if (c=='\\') escape=true;
                    else if (c=='"') string=false;
                } else if (c=='"') string=true;
                else if (c=='{' || c=='[') {
                    if (depth==1 && c=='[') {
                        if (first!=-1) throw new IOException("Unexpected record layout");
                        first=pos;
                    }
                    if (depth==2 && first>=0 && !closed && c=='{') start=pos;
                    depth++;
                } else if (c=='}' || c==']') {
                    depth--;
                    if (depth==1 && c==']' && first>=0) closed=true;
                    if (depth==2 && c=='}' && start>=0) {
                        if (pos-start>=Integer.MAX_VALUE) throw new IOException("Invalid row");
                        sink.accept(++seq,start,pos-start+1);
                        start=-1;
                    }
                }
            }
        }
        if (string || depth!=0 || first<0 || !closed || first>Integer.MAX_VALUE || start>=0)
            throw new IOException("Incomplete record");
        sink.accept(0,pos,first);
    }

    static void build(File file,boolean importing) throws IOException {
        if (file.length()<THRESHOLD) return;
        File path=index(file);
        boolean done=false;
        try (SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(path,(SQLiteDatabase.CursorFactory)null);
             FileInputStream input=new FileInputStream(file)) {
            db.execSQL("DROP TABLE IF EXISTS spans");
            db.execSQL("CREATE TABLE spans(seq INTEGER PRIMARY KEY, at INTEGER NOT NULL, bytes INTEGER NOT NULL)");
            try (var insert=db.compileStatement("INSERT INTO spans VALUES(?,?,?)")) {
                db.beginTransaction();
                try {
                    scan(input,(seq,start,len) -> {
                        insert.bindLong(1,seq);
                        insert.bindLong(2,start);
                        insert.bindLong(3,len);
                        insert.executeInsert();
                        if (seq>0 && seq%BATCH==0) {
                            db.setTransactionSuccessful();
                            db.endTransaction();
                            if (importing) HistoryBudget.require(file.getParentFile(),65536);
                            db.beginTransaction();
                        }
                    });
                    db.setTransactionSuccessful();
                } finally { if (db.inTransaction()) db.endTransaction(); }
            }
            done=true;
        } catch (android.database.sqlite.SQLiteFullException full) { throw new HistoryBudget.Space(); }
        catch (RuntimeException bad) { throw new IOException("Index failed",bad); }
        finally { if (!done) SQLiteDatabase.deleteDatabase(path); }
    }

    static ChatStore.Session open(File file, String id) throws IOException {
        if (index(file).isFile()) {
            try { return load(file,id); }
            catch (InterruptedIOException stop) { throw stop; }
            catch (IOException broken) { SQLiteDatabase.deleteDatabase(index(file)); }
        }
        build(file,false);
        return load(file,id);
    }

    private static ChatStore.Session load(File file, String id) throws IOException {
        try (FileInputStream input=new FileInputStream(file);
             SQLiteDatabase db=SQLiteDatabase.openDatabase(index(file).getPath(),null,SQLiteDatabase.OPEN_READONLY);
             var cursor=db.rawQuery("SELECT seq,at,bytes FROM spans ORDER BY seq",null)) {
            Source source=new Source(input.getChannel());
            if (!cursor.moveToFirst() || cursor.getInt(0)!=0 || cursor.getLong(1)!=source.size)
                throw new IOException("Invalid page index");
            ChatStore.Session session;
            try (JsonReader reader=new JsonReader(source.reader(0,cursor.getInt(2),false))) {
                session=ChatStore.readRecord(reader);
            }
            if (!session.id.equals(id)) throw new IOException("Invalid chat id");
            HistoryPages pages=new HistoryPages(source);
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                long start=cursor.getLong(1);
                int length=cursor.getInt(2);
                if (cursor.getInt(0)!=pages.rows.size()+1 || length<=0 || start<0 || start>source.size-length)
                    throw new IOException("Invalid message span");
                pages.rows.add(new Slot(start,length));
            }
            session.messages=pages;
            // Warm the first title and the last screen on the history reader.
            if (!pages.isEmpty()) pages.get(0);
            for (int i=Math.max(0,pages.size()-32);i<pages.size();i++) pages.get(i);
            return session;
        } catch (OutOfMemoryError oom) { throw new IOException("Insufficient memory",oom); }
        catch (org.json.JSONException | RuntimeException invalid) { throw new IOException("Invalid pages",invalid); }
    }

    @Override public int size() { return rows.size(); }
    @Override public Message get(int index) { return load(rows.get(index)); }

    // Capture stable slots on the owning thread. Never index a live list from
    // the reader thread while an edit may replace the tail of a branch.
    Runnable prefetch(int start,int end) {
        List<Slot> missing=new ArrayList<>();
        for (Slot slot:rows.subList(start,end)) if (slot.peek()==null) missing.add(slot);
        if (missing.isEmpty()) return null;
        return () -> {
            for (Slot slot:missing) {
                if (Thread.currentThread().isInterrupted()) return;
                load(slot);
            }
        };
    }
    private Message load(Slot slot) {
        Message m=slot.peek();
        if (m!=null) return m;
        try (JsonReader r=new JsonReader(source.reader(slot.start,slot.length,true))) {
            m=ChatStore.readLine(r,0).get(0);
        } catch (Exception bad) { throw new IllegalStateException("Unreadable history page",bad); }
        return remember(slot,m);
    }
    private synchronized Message remember(Slot slot,Message m) {
        Message existing=slot.peek();
        if (existing!=null) return existing;
        slot.loaded=new WeakReference<>(m);
        cache.put(slot,m);
        cached+=slot.length;
        while (cache.size()>1 && (cached>4*1024*1024 || cache.size()>96)) {
            var it=cache.keySet().iterator();
            cached-=it.next().length;
            it.remove();
        }
        return m;
    }
    @Override public int indexOf(Object key) {
        if (key!=null) for (int i=0;i<rows.size();i++) if (rows.get(i).peek()==key) return i;
        return -1;
    }
    @Override public boolean contains(Object key) { return indexOf(key)>=0; }
    @Override public void add(int index,Message m) { rows.add(index,new Slot(m)); modCount++; }
    @Override protected synchronized void removeRange(int from,int to) {
        rows.subList(from,to).clear();
        cache.clear();
        cached=0;
        modCount++;
    }
    void pin(Message m) {
        int i=indexOf(m);
        if (i>=0) rows.get(i).dirty=m;
    }
    // A branch move transfers immutable file offsets and pinned messages,
    // without decoding the entire suffix while the user is navigating.
    HistoryPages takeTail(int start) {
        HistoryPages tail = new HistoryPages(source);
        tail.rows.addAll(rows.subList(start,rows.size()));
        removeRange(start,rows.size());
        return tail;
    }
    void restoreTail(List<Message> tail) {
        if (tail instanceof HistoryPages pages && source == pages.source) {
            rows.addAll(pages.rows);
            modCount++;
        } else addAll(tail);
    }
    HistoryPages blankCopy() { return new HistoryPages(source); }
    boolean copyClean(int index, List<Message> target) {
        if (!(target instanceof HistoryPages out) || source != out.source) return false;
        Slot slot = rows.get(index);
        if (slot.dirty != null) return false;
        out.rows.add(new Slot(slot.start,slot.length));
        return true;
    }
    HistoryPages snapshot() {
        HistoryPages copy=blankCopy();
        ChatStore.Session.copyMessages(this,copy);
        return copy;
    }
}
