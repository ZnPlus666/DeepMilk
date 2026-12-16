package studio.deepsink.study;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiConsumer;

final class HistoryFetch {
    static final class Unavailable extends IOException {
        Unavailable(boolean share) { super(share ? "分享链接已失效或无法访问" : "下载链接已失效或无法访问"); }
    }
    static String reason(Throwable failure) {
        if (failure instanceof Unavailable) return AppLanguage.text(failure.getMessage());
        if (failure instanceof java.net.SocketException || failure instanceof java.net.UnknownHostException
                || failure instanceof java.net.SocketTimeoutException || failure instanceof javax.net.ssl.SSLException)
            return AppLanguage.text("网络连接失败，请稍后重试");
        return HistoryArchive.reason(failure);
    }

    private volatile HttpURLConnection active;
    private volatile boolean cancelled;
    void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) java.util.concurrent.CompletableFuture.runAsync(connection::disconnect);
    }
    boolean cancelled() { return cancelled; }
    private void check() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }
    void download(String address, File file, BiConsumer<Long,Long> progress) throws IOException {
        HistoryLinks.Input link = HistoryLinks.parse(address);
        if (link == null || !address.equals(link.download())) throw new Unavailable(false);
        fetch(address, null, file, progress);
    }
    private JSONObject fetch(String address, String share, File file, BiConsumer<Long,Long> progress) throws IOException {
        check();
        HttpURLConnection connection = (HttpURLConnection)new URL(address).openConnection();
        active = connection;
        try {
            check();
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(45000);
            connection.setRequestProperty("Accept-Encoding","identity");
            if (share != null) {
                connection.setRequestProperty("Accept","application/json");
                connection.setRequestProperty("Referer","https://chat.deepseek.com/share/"+share);
            }
            if (connection.getResponseCode() != 200) throw new Unavailable(share != null);
            long total = connection.getContentLengthLong();
            try (InputStream in = connection.getInputStream()) {
                if (share != null) {
                    long budget = Math.max(0,Runtime.getRuntime().maxMemory() / 8);
                    if (total > budget) throw new IOException("Insufficient memory");
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] chunk = new byte[32768];
                    for (int n; (n = in.read(chunk)) != -1;) {
                        check();
                        if ((long)bytes.size()+n > budget) throw new IOException("Insufficient memory");
                        bytes.write(chunk,0,n);
                    }
                    try {
                        JSONObject response = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
                        JSONObject data = response.getJSONObject("data");
                        if (response.getInt("code") != 0 || data.getInt("biz_code") != 0) throw new Unavailable(true);
                        return data.getJSONObject("biz_data");
                    } catch (JSONException bad) { throw new Unavailable(true); }
                }
                if (total > HistoryArchive.MAX_ARCHIVE_BYTES) throw new HistoryArchive.ArchiveTooLarge();
                if (total >= 0) HistoryBudget.require(file.getParentFile(),total);
                try (OutputStream out = new FileOutputStream(file)) {
                    long size = HistoryArchive.transfer(in, HistoryBudget.guard(file.getParentFile(),out),
                            HistoryArchive.MAX_ARCHIVE_BYTES, null, n -> progress.accept(n,total));
                    if (total >= 0 && size != total) throw new Unavailable(false);
                }
                return null;
            }
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    HistoryArchive.ImportResult shares(List<String> ids, File cache, ChatStore store, Set<String> existing,
                                       HistoryArchive.ImportProgress progress) throws IOException {
        var sessions = new ArrayList<ChatStore.Session>();
        var records = new LinkedHashMap<String,String>();
        var errors = new ArrayList<String>();
        int skipped = 0, failed = 0, processed = 0;
        try {
            for (String share : ids) {
                check();
                String id = "share-"+share;
                if (existing.contains(id)) skipped++;
                else {
                    String record = UUID.randomUUID()+".json";
                    try (var converter = new HistoryArchiveSession(f -> new ChatStore.Media(
                            f.optString("file_name","附件"),"",Math.max(0,f.optLong("file_size")), "", "",
                            f.optBoolean("is_image")),cache)) {
                        JSONObject data = fetch("https://chat.deepseek.com/api/v0/share/content?share_id="+share,share,null,null);
                        ChatStore.Session header = converter.readShare(data,id);
                        check();
                        records.put(id,record);
                        store.stageImport(header,record,converter.defaultTitle(),Collections.emptyList(),converter::writeStored);
                        sessions.add(header);
                        existing.add(id);
                    } catch (IOException | JSONException | RuntimeException problem) {
                        check();
                        if (existing.contains(id)) throw new IOException(problem);
                        if (records.remove(id) != null) store.discardImport(Collections.singletonMap(id,record));
                        if (++failed <= 3) errors.add("#"+(processed+1)+" · "+reason(problem));
                    }
                }
                progress.update(++processed,ids.size(),0);
            }
            check();
            if (failed>3) errors.add(AppLanguage.text("另有 ")+(failed-3)+AppLanguage.text(" 项失败"));
            return new HistoryArchive.ImportResult(sessions,records,failed,skipped,ids.size(),
                    errors.isEmpty()?null:String.join("\n",errors));
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            store.discardImport(records);
            throw failure;
        }
    }
}
