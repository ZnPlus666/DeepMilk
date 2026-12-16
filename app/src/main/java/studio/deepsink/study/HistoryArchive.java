package studio.deepsink.study;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.util.JsonReader;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.function.LongConsumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static studio.deepsink.study.HistoryArchiveSession.*;

final class HistoryArchive {
    static final long MAX_ARCHIVE_BYTES = HistoryBudget.ZIP32;
    static final long MAX_SESSION_BYTES = HistoryBudget.ZIP32;
    private static final long MAX_IMAGE_BYTES = 100 * HistoryBudget.MIB;
    private static final long MAX_INDEX_BYTES = 64 * HistoryBudget.MIB;
    private static final int MAX_ENTRIES = HistoryBudget.ENTRIES;
    private static final String MANIFEST = "manifest.json";
    private static final String INDEX = "chat_session_index.json";
    private static final int VERSION = 3;
    static final class UnsupportedVersion extends IOException {}
    static final class ArchiveTooLarge extends IOException {}
    private static final class SessionTooLarge extends IOException {}
    record ImportResult(List<ChatStore.Session> sessions, Map<String, String> records,
                        int failed, int duplicates, int total, String details) {}

    private static final class ItemFailure extends IOException {
        final String item;
        ItemFailure(String item,Throwable cause) { super(cause); this.item=item; }
    }
    static String reason(Throwable t) {
        for (Throwable p=t;p!=null;p=p.getCause()) {
            if (p instanceof HistoryBudget.Space || p instanceof android.database.sqlite.SQLiteFullException
                    || String.valueOf(p.getMessage()).contains("ENOSPC")) return AppLanguage.text("可用存储空间不足");
            if (p instanceof OutOfMemoryError || "Insufficient memory".equals(p.getMessage())) return AppLanguage.text("设备可用内存不足");
            if (p instanceof ArchiveTooLarge) return AppLanguage.text("超出普通 ZIP 格式上限");
            if (p instanceof SessionTooLarge) return AppLanguage.text("会话或附件超出大小限制");
        }
        return AppLanguage.text("文件损坏或格式不支持");
    }
    private static String label(String value) {
        String s=value.replaceAll("[\\p{Cntrl}\\u2028\\u2029]"," ").trim();
        return s.substring(0,s.offsetByCodePoints(0,Math.min(40,s.codePointCount(0,s.length()))));
    }
    private static String describe(JSONObject row,String id,Throwable failure) {
        String title=label(row.optString("title",""));
        if (title.isEmpty() || title.equals("null")) title=label(id);
        if (failure instanceof ItemFailure bad) title+=" / "+label(bad.item);
        return title+" · "+reason(failure);
    }
    interface ImportProgress { void update(int processed, int total, int sessionProgress); }
    interface ExportProgress { void update(int processed, int total, boolean images); }
    private static final Pattern SESSION_PATH = Pattern.compile("chat_sessions/([^/]+)\\.json");
    private static final Pattern IMAGE_PATH = Pattern.compile("chat_sessions/([^/]+)_files/[^/]+");
    private record ImageEntry(File original, String preview) {
        InputStream open() throws IOException {
            return original == null ? new ByteArrayInputStream(Base64.decode(preview, Base64.DEFAULT))
                    : new FileInputStream(original);
        }
    }

    private HistoryArchive() {}

    static void write(OutputStream output, List<ChatStore.ExportSession> snapshot, ChatImages images,
                      ExportProgress progress) throws IOException, JSONException {
        if (snapshot.size() > MAX_ENTRIES-2) throw new ArchiveTooLarge();
        try (ZipOutputStream zip = new ZipOutputStream(new LimitedOutput(output, MAX_ARCHIVE_BYTES))) {
            writeJson(zip, MANIFEST, new JSONObject().put("export_format_version", VERSION), 64 * 1024);
            JSONArray index = new JSONArray();
            Map<String, ImageEntry> pictures = new LinkedHashMap<>();
            Set<String> sessionIds = new HashSet<>();
            progress.update(0, snapshot.size(), false);
            for (ChatStore.ExportSession source : snapshot) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                ChatStore.Session session = source.read();
                String sessionPath = normalized(sessionPath(session.id));
                if (!sessionIds.add(sessionPath) || !SESSION_PATH.matcher(sessionPath).matches() || !validPath(sessionPath)) {
                    throw invalid();
                }
                Map<ChatStore.Media, String> ids = new LinkedHashMap<>();
                zip.putNextEntry(new ZipEntry(sessionPath));
                var entry = new LimitedOutput(zip, MAX_SESSION_BYTES);
                var json = new JsonWriter(new OutputStreamWriter(entry, StandardCharsets.UTF_8));
                index.put(HistoryArchiveSession.write(json, session,
                        (item, date) -> writeMedia(item, date, session.id, ids, pictures, images)));
                zip.closeEntry();
                progress.update(index.length(), snapshot.size(), false);
            }
            zip.putNextEntry(new ZipEntry(INDEX));
            JsonWriter indexWriter = new JsonWriter(new OutputStreamWriter(new LimitedOutput(zip, MAX_INDEX_BYTES), StandardCharsets.UTF_8));
            indexWriter.beginArray();
            for (int i=0; i<index.length(); i++) {
                indexWriter.beginObject();
                HistoryJson.fields(indexWriter,index.getJSONObject(i));
                indexWriter.endObject();
            }
            indexWriter.endArray();
            indexWriter.flush();
            zip.closeEntry();
            if (index.length() + pictures.size() + 2 > MAX_ENTRIES) {
                throw new ArchiveTooLarge();
            }
            int imagesWritten = 0;
            progress.update(0, pictures.size(), true);
            for (var image : pictures.entrySet()) {
                zip.putNextEntry(new ZipEntry(image.getKey()));
                if (image.getValue().original()!=null && image.getValue().original().length()>MAX_IMAGE_BYTES)
                    throw new SessionTooLarge();
                try (InputStream input = image.getValue().open()) {
                    transfer(input, zip, MAX_IMAGE_BYTES, null);
                }
                zip.closeEntry();
                progress.update(++imagesWritten, pictures.size(), true);
            }
        }
    }

    private static final class LimitedOutput extends OutputStream {
        private final OutputStream output;
        private final long limit;
        private long size;

        LimitedOutput(OutputStream output, long limit) {
            this.output = output;
            this.limit = limit;
        }

        private void count(int length) throws IOException {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            if (length > limit - size) {
                if (limit == MAX_INDEX_BYTES) throw new SessionTooLarge();
                throw new ArchiveTooLarge();
            }
            size += length;
        }

        @Override public void write(int value) throws IOException {
            count(1);
            output.write(value);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            count(length);
            output.write(bytes, offset, length);
        }
    }

    private static JSONObject writeMedia(ChatStore.Media item, long date, String sessionId,
                                         Map<ChatStore.Media, String> ids, Map<String, ImageEntry> pictures,
                                         ChatImages images) throws JSONException {
        String id = ids.computeIfAbsent(item, ignored -> UUID.randomUUID().toString());
        File original = item.isImage() ? images.file(item.imageFile()) : null;
        if (original != null && !original.isFile()) original = null;
        String path = null;
        if (original != null || item.isImage() && !item.preview().isEmpty()) {
            String name = item.name().replace('/', '_').replace('\\', '_').replace('\0', '_');
            path = normalized("chat_sessions/" + sessionId + "_files/" + id + "_" + name);
            pictures.putIfAbsent(path, new ImageEntry(original, item.preview()));
        }
        return new JSONObject().put("id", id).put("file_name", item.name())
                .put("file_size", Math.max(0, item.sizeBytes())).put("token_usage", JSONObject.NULL)
                .put("inserted_at", iso(date)).put("export_path", path == null ? JSONObject.NULL : path)
                .put("is_image", item.isImage()).put("width", JSONObject.NULL).put("height", JSONObject.NULL);
    }

    static ImportResult read(File file, ChatStore store, Set<String> existingIds, ImportProgress progress)
            throws IOException, JSONException {
        List<ChatStore.Session> staged = new ArrayList<>();
        Map<String, String> records = new LinkedHashMap<>();
        HistoryBudget.checkZip(file);
        try (ZipFile zip = new ZipFile(file)) {
            Map<String, ZipEntry> entries = archiveEntries(zip, HistoryBudget.available(file.getParentFile()));
            Set<String> verified = new HashSet<>();
            JSONObject manifest = new JSONObject(readJson(zip, entries.get(MANIFEST), 64 * 1024, verified));
            if (integer(manifest, "export_format_version") != VERSION) throw new UnsupportedVersion();
            ZipEntry catalog = entries.get(INDEX);
            if (catalog == null) throw invalid();
            if (catalog.getSize() > MAX_INDEX_BYTES) throw new SessionTooLarge();
            JSONArray index = new JSONArray();
            try (var stream = new CheckedEntry(zip.getInputStream(catalog), catalog, ignored -> {});
                 var reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                reader.beginArray();
                while (reader.hasNext()) {
                    if (index.length() >= MAX_ENTRIES-2) throw new ArchiveTooLarge();
                    JSONObject row = new JSONObject();
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        switch (key) {
                            case "id", "title", "updated_at", "inserted_at", "pinned", "message_count" ->
                                    row.put(key,HistoryJson.read(reader,0));
                            default -> reader.skipValue();
                        }
                    }
                    reader.endObject();
                    index.put(row);
                }
                reader.endArray();
                if (reader.peek()!=android.util.JsonToken.END_DOCUMENT) throw invalid();
                stream.check();
                verified.add(INDEX);
            }
            Set<String> sessions = new HashSet<>();
            for (int i = 0; i < index.length(); i++) {
                String id = string(index.getJSONObject(i), "id");
                if (id.isEmpty() || !sessions.add(normalized(id))) throw invalid();
            }
            Map<String, List<ZipEntry>> attachments = new LinkedHashMap<>();
            for (var entry : entries.entrySet()) {
                String path = entry.getKey();
                var image = IMAGE_PATH.matcher(path);
                var session = SESSION_PATH.matcher(path);
                if (verified.contains(path)) continue;
                if (path.equals("user.json")) verify(zip, entry.getValue(), null, MAX_IMAGE_BYTES);
                else if (image.matches() && sessions.contains(image.group(1))) {
                    attachments.computeIfAbsent(image.group(1), ignored -> new ArrayList<>()).add(entry.getValue());
                } else if (!session.matches() || !sessions.contains(session.group(1))) throw invalid();
            }
            int failed = 0, duplicates = 0;
            List<String> errors = new ArrayList<>();
            progress.update(0, index.length(), 0);
            for (int i = 0; i < index.length(); i++) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                JSONObject row = index.getJSONObject(i);
                String id = string(row, "id");
                if (existingIds.contains(id)) {
                    duplicates++;
                } else {
                    List<ChatStore.Media> images = new ArrayList<>();
                    boolean retained = false;
                    try {
                        String record = UUID.randomUUID() + ".json";
                        records.put(id, record);
                        int processed = i;
                        ChatStore.Session session = stageSession(zip, entries, file.getParentFile(), id, row, record,
                                attachments.getOrDefault(normalized(id), java.util.Collections.emptyList()), images, store,
                                percent -> progress.update(processed, index.length(), (int) percent));
                        if (session != null) {
                            staged.add(session);
                            retained = true;
                        } else {
                            failed++;
                            if (errors.size()<3) errors.add(describe(row,id,invalid()));
                        }
                    } catch (java.io.InterruptedIOException cancelled) {
                        throw cancelled;
                    } catch (HistoryBudget.Space full) {
                        throw full;
                    } catch (IOException | JSONException | RuntimeException | OutOfMemoryError problem) {
                        failed++;
                        if (errors.size()<3) errors.add(describe(row,id,problem));
                    } finally {
                        if (!retained) {
                            discardImages(images, store);
                            String record = records.remove(id);
                            if (record != null) store.discardImport(java.util.Collections.singletonMap(id,record));
                        }
                    }
                }
                progress.update(i + 1, index.length(), 0);
            }
            if (failed>3) errors.add(AppLanguage.text("另有 ")+(failed-3)+AppLanguage.text(" 项失败"));
            return new ImportResult(staged, records, failed, duplicates, index.length(),
                    errors.isEmpty()?null:String.join("\n",errors));
        } catch (IOException | JSONException | RuntimeException | OutOfMemoryError failure) {
            for (ChatStore.Session session : staged) discardImages(ChatStore.mediaReferences(session), store);
            store.discardImport(records);
            throw failure;
        }
    }

    private static ChatStore.Session stageSession(ZipFile zip, Map<String, ZipEntry> entries, File tempDir, String id,
                                                 JSONObject row, String record, List<ZipEntry> attachments,
                                                 List<ChatStore.Media> saved, ChatStore store, LongConsumer progress)
            throws IOException, JSONException {
        nullableString(row, "title");
        millis(string(row, "updated_at"));
        millis(string(row, "inserted_at"));
        if (!(row.get("pinned") instanceof Boolean)) throw invalid();
        ZipEntry entry = entries.get(normalized(sessionPath(id)));
        requireSessionSize(entry, MAX_SESSION_BYTES);
        HistoryBudget.require(tempDir, entry.getSize());
        for (ZipEntry attachment : attachments) {
            if (attachment.getSize()>MAX_IMAGE_BYTES) {
                String name=new File(attachment.getName()).getName();
                throw new ItemFailure(name.substring(name.indexOf('_')+1),new SessionTooLarge());
            }
        }
        Set<String> verified = new HashSet<>();
        Map<String, String> sessionImages = new LinkedHashMap<>();
        try (var converter = new HistoryArchiveSession(item -> {
            try { return readMedia(item, id, zip, entries, verified, sessionImages, saved, store, tempDir); }
            catch (HistoryBudget.Space | java.io.InterruptedIOException stop) { throw stop; }
            catch (IOException | JSONException | RuntimeException problem) {
                throw new ItemFailure(item.optString("file_name",""),problem);
            }
        }, tempDir)) {
            ChatStore.Session header;
            try (var input = new CheckedEntry(zip.getInputStream(entry), entry, progress);
                 var json = new JsonReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                header = converter.read(json, id, integer(row, "message_count"));
                input.check();
            }
            for (ZipEntry attachment : attachments) {
                if (!verified.contains(normalized(attachment.getName()))) {
                    try { verify(zip,attachment,null,MAX_IMAGE_BYTES); }
                    catch (java.io.InterruptedIOException cancel) { throw cancel; }
                    catch (IOException invalid) { throw new ItemFailure(new File(attachment.getName()).getName(),invalid); }
                }
            }
            return header == null ? null
                    : store.stageImport(header, record, converter.defaultTitle(), saved, converter::writeStored);
        }
    }

    private static void requireSessionSize(ZipEntry entry, long limit) throws IOException {
        if (entry == null) throw new IOException("Missing chat entry");
        if (entry.getSize() > limit) throw new SessionTooLarge();
    }

    static void discardImages(List<ChatStore.Media> images, ChatStore store) {
        store.discardMedia(images);
        for (ChatStore.Media image : images) {
            File file = store.images.file(image.imageFile());
            if (file == null || !file.exists()) store.releaseImportImage(image);
        }
    }

    private static final class CheckedEntry extends FilterInputStream {
        private final ZipEntry entry;
        private final CRC32 crc = new CRC32();
        private final LongConsumer progress;
        private long size;

        CheckedEntry(InputStream input, ZipEntry entry, LongConsumer progress) {
            super(input);
            this.entry = entry;
            this.progress = progress;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            int count = in.read(bytes, offset, length);
            if (count > 0) {
                advance(count);
                crc.update(bytes, offset, count);
            }
            return count;
        }

        @Override public int read() throws IOException {
            int value = in.read();
            if (value >= 0) {
                advance(1);
                crc.update(value);
            }
            return value;
        }

        private void advance(int count) throws IOException {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            size += count;
            if (size > entry.getSize()) throw new IOException("Oversize ZIP entry");
            progress.accept(size * 850 / Math.max(1, entry.getSize()));
        }

        void check() throws IOException {
            if (size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("Corrupt ZIP entry");
        }
    }

    private static Map<String, ZipEntry> archiveEntries(ZipFile zip, long available) throws IOException {
        Map<String, ZipEntry> entries = new LinkedHashMap<>();
        Set<String> paths = new HashSet<>();
        long expanded = 0;
        int count = 0;
        Enumeration<? extends ZipEntry> items = zip.entries();
        while (items.hasMoreElements()) {
            ZipEntry entry = items.nextElement();
            long size = entry.getSize();
            String path = normalized(entry.getName());
            String identity = entry.isDirectory() ? path.substring(0, path.length() - 1) : path;
            if (size < 0 || !validPath(identity) || !paths.add(identity)) {
                throw new IOException("Unsupported archive entry");
            }
            if (++count > MAX_ENTRIES || size > MAX_ARCHIVE_BYTES) throw new ArchiveTooLarge();
            if (size > available - expanded) throw new HistoryBudget.Space();
            expanded += size;
            if (entry.isDirectory()) {
                if (size != 0) throw new IOException("Invalid archive directory");
                continue;
            }
            entries.put(path, entry);
        }
        return entries;
    }

    private static ChatStore.Media readMedia(JSONObject item, String sessionId, ZipFile zip, Map<String, ZipEntry> entries,
                                             Set<String> verified, Map<String, String> images,
                                             List<ChatStore.Media> saved, ChatStore store, File tempDir) throws IOException, JSONException {
        String name = string(item, "file_name");
        long size = integer(item, "file_size");
        String id = string(item, "id");
        if (!(item.get("is_image") instanceof Boolean)) throw invalid();
        boolean image = item.getBoolean("is_image");
        String path = normalized(nullableString(item, "export_path"));
        ZipEntry entry = entries.get(path);
        if (image && !path.isEmpty() && entry==null) throw invalid();
        if (!image || entry == null) return new ChatStore.Media(name, "", size, "", "", image);
        if (!path.startsWith(normalized("chat_sessions/" + sessionId + "_files/"))) throw invalid();
        String previous = images.get(id);
        if (previous != null) {
            Bitmap cached = decodeImage(store.images.file(previous));
            try {
                return new ChatStore.Media(name, cached == null ? "" : thumbnail(cached), size, previous, "", true);
            } finally {
                if (cached != null) cached.recycle();
            }
        }
        File file = File.createTempFile("history-import-", ".img", tempDir);
        Bitmap bitmap;
        try {
            try (OutputStream output = HistoryBudget.guard(tempDir,new FileOutputStream(file))) {
                verify(zip, entry, output, MAX_IMAGE_BYTES);
            }
            verified.add(path);
            bitmap = decodeImage(file);
        } finally {
            file.delete();
        }
        if (bitmap == null) throw new IOException("Invalid image");
        try {
            String preview = thumbnail(bitmap);
            String nameOnDisk = store.saveImportedImage(bitmap);
            ChatStore.Media media = new ChatStore.Media(name, preview, size, nameOnDisk, "", true);
            images.put(id, nameOnDisk);
            saved.add(new ChatStore.Media("", "", 0, nameOnDisk, "", true));
            return media;
        } finally {
            bitmap.recycle();
        }
    }

    private static Bitmap decodeImage(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        int edge = Math.max(options.outHeight, options.outWidth);
        if (edge < 1) return null;
        options.inSampleSize = 1;
        while (edge / options.inSampleSize > ChatImages.MAX_EDGE) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    private static String thumbnail(Bitmap image) throws IOException {
        float ratio = Math.min(1, 320f / Math.max(image.getWidth(), image.getHeight()));
        Bitmap preview = ratio == 1 ? image : Bitmap.createScaledBitmap(image,
                Math.max(1, Math.round(image.getWidth() * ratio)), Math.max(1, Math.round(image.getHeight() * ratio)), true);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!preview.compress(Bitmap.CompressFormat.JPEG, 76, bytes)) throw new IOException("Could not encode preview");
            return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } finally {
            if (preview != image) preview.recycle();
        }
    }

    private static String readJson(ZipFile zip, ZipEntry entry, long limit, Set<String> verified) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        verify(zip, entry, bytes, limit);
        verified.add(normalized(entry.getName()));
        return bytes.toString(StandardCharsets.UTF_8.name());
    }

    private static void verify(ZipFile zip, ZipEntry entry, OutputStream output, long limit) throws IOException {
        if (entry == null || entry.getSize() > limit) throw new IOException("Missing or oversized ZIP entry");
        CRC32 crc = new CRC32();
        try (InputStream input = zip.getInputStream(entry)) {
            long size = transfer(input, output, entry.getSize(), crc);
            if (size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("Corrupt ZIP entry");
        }
    }

    private static int writeJson(ZipOutputStream zip, String path, Object value, long limit) throws IOException {
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > limit) throw new ArchiveTooLarge();
        zip.putNextEntry(new ZipEntry(path));
        zip.write(bytes);
        zip.closeEntry();
        return bytes.length;
    }

    static long transfer(InputStream input, OutputStream output, long limit, CRC32 crc) throws IOException {
        return transfer(input, output, limit, crc, ignored -> {});
    }

    static long transfer(InputStream input, OutputStream output, long limit, CRC32 crc, LongConsumer progress) throws IOException {
        if (input == null) throw new IOException("Input unavailable");
        byte[] buffer = new byte[32 * 1024];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            if (total > limit) throw new ArchiveTooLarge();
            if (output != null) output.write(buffer, 0, count);
            if (crc != null) crc.update(buffer, 0, count);
            progress.accept(total);
        }
        return total;
    }

    private static String sessionPath(String id) { return "chat_sessions/" + id + ".json"; }

    private static String normalized(String path) { return Normalizer.normalize(path, Normalizer.Form.NFC); }

    private static boolean validPath(String path) {
        if (path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) return false;
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }
}
