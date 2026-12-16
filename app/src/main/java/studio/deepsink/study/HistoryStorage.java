package studio.deepsink.study;

import android.system.ErrnoException;
import android.system.Os;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class HistoryStorage {
    private final File directory;
    private final File index;
    private Map<String, String> files = new LinkedHashMap<>();
    private Map<String, JSONObject> headers = new LinkedHashMap<>();

    HistoryStorage(File root) {
        directory = new File(root, "chat-history");
        index = new File(directory, "index.json");
    }

    boolean load(List<ChatStore.Session> sessions) throws IOException, JSONException {
        JSONArray entries = new JSONArray();
        try (JsonReader r = new JsonReader(new InputStreamReader(new FileInputStream(index), StandardCharsets.UTF_8))) {
            r.beginArray();
            while (r.hasNext()) entries.put(HistoryJson.read(r,0));
            r.endArray();
            if (r.peek()!=JsonToken.END_DOCUMENT) throw new IOException("Invalid history index");
        } catch (FileNotFoundException missing) {
            if (index.exists()) throw missing;
            removeOrphans();
            return false;
        }
        Map<String, String> loaded = new LinkedHashMap<>();
        Map<String, JSONObject> loadedHeaders = new LinkedHashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONArray entry = entries.getJSONArray(i);
            String id = entry.getString(0);
            String name = entry.getString(1);
            if (!name.matches("[0-9a-f-]{36}\\.json") || loaded.put(id, name) != null) {
                throw new IOException("Invalid chat history index");
            }
            ChatStore.Session session;
            JSONObject header = entry.optJSONObject(2);
            if (header == null) {
                session = headerOf(readRecord(id, name), name);
                header = metadata(session, null);
            } else {
                session = readHeader(id, name, header);
            }
            sessions.add(session);
            loadedHeaders.put(id, header);
        }
        synchronized (this) {
            files = loaded;
            headers = loadedHeaders;
        }
        removeOrphans();
        return true;
    }

    synchronized ChatStore.Session currentHeader(String id) throws JSONException {
        JSONObject header = headers.get(id);
        return header == null ? null : readHeader(id, files.get(id), header);
    }

    private ChatStore.Session readHeader(String id, String name, JSONObject header) throws JSONException {
        ChatStore.Session session = new ChatStore.Session(id);
        session.updatedAt = header.getLong("updatedAt");
        session.pinned = header.getBoolean("pinned");
        session.customTitle = header.getString("title");
        session.generatedTitle = header.getString("generatedTitle");
        session.notes = ChatStore.SessionNotes.read(header);
        session.extras = ExtraUsage.read(header.optJSONArray("extraUsage"));
        session.compaction = ContextCompaction.Checkpoint.read(header.optJSONObject("contextCompaction"));
        var media = new java.util.ArrayList<ChatStore.Media>();
        JSONArray stored = header.getJSONArray("media");
        for (int i = 0; i < stored.length(); i++) {
            JSONArray names = stored.getJSONArray(i);
            media.add(new ChatStore.Media("", "", 0, names.getString(0), names.getString(1)));
        }
        session.deferMessages(this, name, header.getString("defaultTitle"), media);
        return session;
    }

    Map<String, String> prepare(Iterable<ChatStore.Session> sessions) throws IOException {
        Map<String, String> staged = new LinkedHashMap<>();
        boolean complete = false;
        try {
            for (ChatStore.Session session : sessions) {
                if (!session.hasMessages() || session.isDeferred()) continue;
                String name = UUID.randomUUID() + ".json";
                String previous = staged.put(session.id, name);
                if (previous != null) HistoryPages.delete(record(previous));
                writeRecord(name, session);
            }
            complete = true;
            return staged;
        } finally {
            if (!complete) discard(staged);
        }
    }

    interface StageWriter {
        void write(JsonWriter writer, ChatStore.Session header) throws IOException, JSONException;
    }

    ChatStore.Session stage(ChatStore.Session header, String name, String title, List<ChatStore.Media> media,
                            StageWriter content) throws IOException {
        write(record(name), true, writer -> {
            JsonWriter json = new JsonWriter(writer);
            content.write(json, header);
            json.flush();
        });
        HistoryPages.build(record(name),true);
        header.deferMessages(this, name, title, media);
        return header;
    }

    private ChatStore.Session headerOf(ChatStore.Session session, String name) {
        ChatStore.Session header = new ChatStore.Session(session.id);
        header.updatedAt = session.updatedAt;
        header.pinned = session.pinned;
        header.customTitle = session.customTitle;
        header.generatedTitle = session.generatedTitle;
        header.notes = session.notes;
        header.extras = session.extras;
        header.compaction = session.compaction;
        header.deferMessages(this, name, session.defaultTitle(), ChatStore.mediaReferences(session));
        return header;
    }

    ChatStore.Session readRecord(String id, String name) throws IOException {
        File source = record(name);
        if (source.length() >= HistoryPages.THRESHOLD) return HistoryPages.open(source,id);
        return readRecord(id, new FileInputStream(source));
    }

    ChatStore.Session readCurrent(String id) throws IOException {
        FileInputStream input;
        synchronized (this) {
            String name = files.get(id);
            if (name == null) return null;
            if (record(name).length() >= HistoryPages.THRESHOLD) return HistoryPages.open(record(name),id);
            input = new FileInputStream(record(name));
        }
        return readRecord(id, input);
    }

    private static ChatStore.Session readRecord(String id, FileInputStream input) throws IOException {
        try (JsonReader reader = new JsonReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            ChatStore.Session session = ChatStore.readRecord(reader);
            if (!id.equals(session.id) || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Chat history session ID mismatch");
            }
            return session;
        } catch (OutOfMemoryError tooLarge) {
            throw new IOException("Insufficient memory to open chat", tooLarge);
        } catch (JSONException | RuntimeException invalid) {
            throw new IOException("Invalid chat history session", invalid);
        }
    }

    private void writeRecord(String name, ChatStore.Session session) throws IOException {
        write(record(name), writer -> {
            JsonWriter json = new JsonWriter(writer);
            ChatStore.writeRecord(json, session);
            json.flush();
        });
        HistoryPages.build(record(name),false);
    }

    private static JSONObject metadata(ChatStore.Session session, JSONObject previous) throws JSONException {
        JSONArray media;
        if (previous != null) {
            media = previous.getJSONArray("media");
        } else {
            media = new JSONArray();
            for (ChatStore.Media item : ChatStore.mediaReferences(session)) {
                media.put(new JSONArray().put(item.imageFile()).put(item.documentFile()));
            }
        }
        JSONObject result = new JSONObject().put("updatedAt", session.updatedAt).put("pinned", session.pinned)
                .put("title", session.customTitle).put("generatedTitle", session.generatedTitle)
                .put("sessionPrompt", session.notes.prompt()).put("sessionMemory", session.notes.memory())
                .put("defaultTitle", session.defaultTitle()).put("media", media);
        if (session.extras != ExtraUsage.EMPTY) result.put("extraUsage",session.extras.json());
        if (session.compaction != null) result.put("contextCompaction", session.compaction.toJson());
        return result;
    }

    synchronized void commit(List<ChatStore.Session> ordered, Map<String, String> staged) throws IOException {
        Map<String, String> next = new LinkedHashMap<>();
        Map<String, JSONObject> nextHeaders = new LinkedHashMap<>();
        JSONArray entries = new JSONArray();
        for (ChatStore.Session session : ordered) {
            if (!session.hasMessages()) continue;
            String name = staged.getOrDefault(session.id, files.get(session.id));
            // A previously failed save may have left a session available only in memory.
            if (name == null) continue;
            if (next.put(session.id, name) == null) {
                try {
                    JSONObject priorHeader = name.equals(files.get(session.id)) ? headers.get(session.id) : null;
                    JSONObject header = metadata(session, priorHeader);
                    nextHeaders.put(session.id, header);
                    entries.put(new JSONArray().put(session.id).put(name).put(header));
                } catch (JSONException invalid) {
                    throw new IOException("Could not write history index", invalid);
                }
            }
        }
        write(index, writer -> {
            writer.write('[');
            for (int i=0;i<entries.length();i++) {
                if (i!=0) writer.write(',');
                writer.write(entries.getJSONArray(i).toString());
            }
            writer.write(']');
        });
        Map<String, String> previous = files;
        files = next;
        headers = nextHeaders;
        discard(previous);
        discard(staged);
    }

    synchronized void discard(Map<String, String> staged) {
        Set<String> retained = new HashSet<>(files.values());
        for (String name : staged.values()) {
            if (!retained.contains(name)) HistoryPages.delete(record(name));
        }
    }

    synchronized long bytes() {
        long total = index.length();
        for (String name : files.values()) total += record(name).length()+HistoryPages.index(record(name)).length();
        return total;
    }

    private synchronized void removeOrphans() {
        File[] records = directory.listFiles((dir, name) -> name.matches("[0-9a-f-]{36}\\.json|pending-.*\\.tmp"));
        if (records == null) return;
        Set<String> retained = new HashSet<>(files.values());
        for (File file : records) {
            if (!retained.contains(file.getName())) HistoryPages.delete(file);
        }
        File[] pages = directory.listFiles((dir,name) -> name.endsWith(".json.pages"));
        if (pages != null) for (File page : pages) {
            String name = page.getName().substring(0,page.getName().length()-6);
            if (!retained.contains(name)) android.database.sqlite.SQLiteDatabase.deleteDatabase(page);
        }
    }

    private File record(String name) { return new File(directory, name); }

    private interface WriteContent {
        void write(OutputStreamWriter writer) throws IOException, JSONException;
    }

    private void write(File destination, WriteContent content) throws IOException {
        write(destination, false, content);
    }

    private void write(File destination, boolean importing, WriteContent content) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create chat history directory");
        }
        File temporary = File.createTempFile("pending-", ".tmp", directory);
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary);
                 OutputStreamWriter writer = new OutputStreamWriter(importing ? HistoryBudget.guard(directory,stream) : stream, StandardCharsets.UTF_8)) {
                content.write(writer);
                writer.flush();
                stream.getFD().sync();
            }
            Os.rename(temporary.getPath(), destination.getPath());
        } catch (ErrnoException | JSONException failure) {
            throw new IOException("Could not commit chat history", failure);
        } finally {
            temporary.delete();
        }
    }
}
