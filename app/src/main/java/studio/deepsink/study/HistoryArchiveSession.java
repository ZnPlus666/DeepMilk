package studio.deepsink.study;

import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;

// The v3 ZIP uses a flat message tree. The app keeps one visible line and the tails of other versions.
final class HistoryArchiveSession implements AutoCloseable {
    private static final int MAX_BRANCH_DEPTH = 64;
    private static final Pattern UTC_TIME = Pattern.compile("(\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d)(?:\\.(\\d+))?Z");
    private static final List<String> STATUSES = Arrays.asList("WIP", "FINISHED", "CONTENT_FILTER", "FAILED", "INCOMPLETE",
            "CONTEXT_LENGTH_EXCEEDED", "TIMEOUT");

    interface ReadMedia {
        ChatStore.Media read(JSONObject file) throws IOException, JSONException;
    }

    interface WriteMedia {
        JSONObject write(ChatStore.Media media, long date) throws IOException, JSONException;
    }

    private record Node(long id, long parent, boolean user, long offset) {}

    private final ReadMedia mediaReader;
    private final java.io.File temporary;
    private final java.io.RandomAccessFile spool;
    private final Map<Long, List<Node>> children = new HashMap<>();
    private final Map<Long, Long> active = new HashMap<>();

    HistoryArchiveSession(ReadMedia reader, java.io.File directory) throws IOException {
        mediaReader = reader;
        temporary = java.io.File.createTempFile("history-import-", ".nodes", directory);
        try {
            spool = new java.io.RandomAccessFile(temporary, "rw");
        } catch (IOException failure) {
            temporary.delete();
            throw failure;
        }
    }

    @Override public void close() throws IOException {
        try {
            spool.close();
        } finally {
            temporary.delete();
        }
    }

    ChatStore.Session read(JsonReader reader, String id, long expectedMessages) throws IOException, JSONException {
        JSONObject row = new JSONObject();
        Map<Long, Node> nodes = new HashMap<>();
        boolean readMessages = false;
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (!field.equals("messages")) {
                switch (field) {
                    case "id", "updated_at", "inserted_at", "pinned", "title", "current_message_id" ->
                            row.put(field, HistoryJson.read(reader, 0));
                    default -> reader.skipValue();
                }
                continue;
            }
            if (readMessages) throw invalid();
            readMessages = true;
            reader.beginArray();
            while (reader.hasNext()) {
                if (nodes.size() >= expectedMessages) throw invalid();
                readNode(HistoryJson.object(reader, 0), nodes);
            }
            reader.endArray();
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT || !readMessages || nodes.size() != expectedMessages
                || !id.equals(string(row, "id"))) throw invalid();
        ChatStore.Session session = new ChatStore.Session(id);
        session.updatedAt = millis(string(row, "updated_at"));
        millis(string(row, "inserted_at"));
        if (!(row.get("pinned") instanceof Boolean)) throw invalid();
        session.pinned = row.getBoolean("pinned");
        session.customTitle = nullableString(row, "title");
        for (List<Node> siblings : children.values()) siblings.sort((a, b) -> Long.compare(a.id(), b.id()));
        long selected = integer(row, "current_message_id");
        if (nodes.isEmpty() ? selected != 0 : !nodes.containsKey(selected)) throw invalid();
        for (Node node = nodes.get(selected); node != null; node = nodes.get(node.parent())) {
            active.put(node.parent(), node.id());
        }
        return nodes.isEmpty() ? null : session;
    }

    private void readNode(JSONObject data, Map<Long, Node> nodes) throws IOException, JSONException {
        long number = integer(data, "id");
        long parent = data.get("parent_id") == JSONObject.NULL ? 0 : integer(data, "parent_id");
        String role = string(data, "role");
        boolean user = role.equals("USER");
        if ((!user && !role.equals("ASSISTANT")) || number <= parent || nodes.containsKey(number)
                || parent == 0 && (!user || !data.isNull("parent_id"))
                || parent != 0 && (!nodes.containsKey(parent) || nodes.get(parent).user() == user)
                || !STATUSES.contains(string(data, "status"))) throw invalid();
        if (!(data.get("thinking_enabled") instanceof Boolean) || !(data.get("search_enabled") instanceof Boolean)) {
            throw invalid();
        }
        integer(data, "accumulated_token_usage");
        JSONObject fields = ChatStore.writeMessageFields(readMessage(data, user));
        byte[] bytes = fields.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Node node = new Node(number, parent, user, spool.getFilePointer());
        spool.writeInt(bytes.length);
        spool.write(bytes);
        nodes.put(number, node);
        children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(node);
    }

    private JSONObject message(Node node) throws IOException, JSONException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
        spool.seek(node.offset());
        byte[] payload = new byte[spool.readInt()];
        spool.readFully(payload);
        return new JSONObject(new String(payload, java.nio.charset.StandardCharsets.UTF_8));
    }

    private int selected(long parent, List<Node> siblings) throws JSONException {
        long chosen = active.getOrDefault(parent, siblings.get(siblings.size() - 1).id());
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i).id() == chosen) return i;
        }
        throw invalid();
    }

    String defaultTitle() throws IOException, JSONException {
        List<Node> roots = children.get(0L);
        return ChatStore.Session.defaultTitle(ChatStore.messageFields(message(roots.get(selected(0, roots)))));
    }

    void writeStored(JsonWriter writer, ChatStore.Session session) throws IOException, JSONException {
        writer.beginObject();
        writer.name("id").value(session.id);
        writer.name("updatedAt").value(session.updatedAt);
        writer.name("pinned").value(session.pinned);
        writer.name("title").value(session.customTitle);
        writer.name("generatedTitle").value(session.generatedTitle);
        writer.name("messages");
        writeStoredLine(writer, 0, 0);
        writer.endObject();
    }

    private void writeStoredLine(JsonWriter writer, long parent, int depth) throws IOException, JSONException {
        if (depth > MAX_BRANCH_DEPTH) throw invalid();
        writer.beginArray();
        List<Node> siblings;
        while ((siblings = children.get(parent)) != null) {
            int selected = selected(parent, siblings);
            Node visible = siblings.get(selected);
            writer.beginObject();
            HistoryJson.fields(writer, message(visible));
            if (siblings.size() > 1) {
                if (visible.user()) writeUserBranches(writer, siblings, selected, depth);
                else writeReplyBranches(writer, siblings, selected, depth);
            }
            writer.endObject();
            parent = visible.id();
        }
        writer.endArray();
    }

    private void writeUserBranches(JsonWriter writer, List<Node> siblings, int selected, int depth)
            throws IOException, JSONException {
        writer.name("branchIndex").value(selected);
        writer.name("branches").beginArray();
        for (int i = 0; i < siblings.size(); i++) {
            if (i == selected) {
                writer.nullValue();
                continue;
            }
            Node node = siblings.get(i);
            writer.beginObject();
            writeUserVersion(writer, node);
            writer.name("following");
            writeStoredLine(writer, node.id(), depth + 1);
            writer.endObject();
        }
        writer.endArray();
    }

    private void writeUserVersion(JsonWriter writer, Node node) throws IOException, JSONException {
        JSONObject stored = message(node);
        JSONObject version = new JSONObject().put("text", stored.getString("text")).put("createdAt", stored.optLong("createdAt"));
        JSONArray media = stored.optJSONArray("media");
        version.put("media", media == null ? new JSONArray() : media);
        HistoryJson.fields(writer, version);
    }

    private void writeReplyBranches(JsonWriter writer, List<Node> siblings, int selected, int depth)
            throws IOException, JSONException {
        writer.name("versionIndex").value(selected);
        writer.name("versions").beginArray();
        for (Node node : siblings) {
            writer.beginObject();
            HistoryJson.fields(writer, ChatStore.messageFields(message(node)).snapshot().toJson());
            writer.endObject();
        }
        writer.endArray();
        writer.name("replyBranches").beginArray();
        for (int i = 0; i < siblings.size(); i++) {
            if (i == selected) writer.nullValue();
            else writeStoredLine(writer, siblings.get(i).id(), depth + 1);
        }
        writer.endArray();
    }

    private ChatStore.Message readMessage(JSONObject data, boolean user) throws IOException, JSONException {
        ChatStore.Message message = new ChatStore.Message(user, "", millis(string(data, "inserted_at")));
        String status = data.getString("status");
        StringBuilder text = new StringBuilder(), reasoning = new StringBuilder(), template = new StringBuilder();
        JSONArray calls = new JSONArray();
        int groupedReasoning = 0;
        JSONArray fragments = data.getJSONArray("fragments");
        for (int i = 0; i < fragments.length(); i++) {
            JSONObject fragment = fragments.optJSONObject(i);
            if (fragment == null) continue;
            String content = fragment.optString("content");
            switch (fragment.optString("type")) {
                case "REQUEST" -> { if (user) text.append(content); }
                case "RESPONSE" -> { if (!user) text.append(content); }
                case "TEMPLATE_RESPONSE" -> { if (!user) template.append(content); }
                case "THINK" -> {
                    if (!user) {
                        reasoning.append(content);
                        double seconds = fragment.optDouble("elapsed_secs", 0);
                        if (Double.isFinite(seconds) && seconds > 0) message.thinkingMillis = Math.round(seconds * 1000);
                    }
                }
                case "FILE" -> {
                    JSONArray files = fragment.optJSONArray("files");
                    if (user && files != null) for (int n = 0; n < files.length(); n++) {
                        JSONObject file = files.optJSONObject(n);
                        if (file != null) message.media.add(mediaReader.read(file));
                    }
                }
                default -> {
                    if (!user && HistoryArchiveTools.read(fragment, calls, reasoning.substring(groupedReasoning))) {
                        groupedReasoning = reasoning.length();
                    }
                }
            }
        }
        message.text = text.toString();
        if (!user) {
            message.formatted = true;
            message.remote = true;
            message.reasoning = reasoning.toString();
            if (calls.length() != 0) message.toolCalls = calls.toString();
            message.stopped = !status.equals("FINISHED") || template.length() != 0;
            if (template.length() != 0) message.replyError = template.toString();
            else if (message.stopped && !status.equals("WIP") && !status.equals("INCOMPLETE")) message.replyError = "回复未完成";
        }
        return message;
    }

    static JSONObject write(JsonWriter writer, ChatStore.Session session, WriteMedia mediaWriter)
            throws IOException, JSONException {
        long created = session.messages.isEmpty() ? session.updatedAt : session.messages.get(0).createdAt;
        JSONObject header = new JSONObject().put("id", session.id).put("title", session.title()).put("pinned", session.pinned)
                .put("inserted_at", iso(created == 0 ? session.updatedAt : created)).put("updated_at", iso(session.updatedAt));
        writer.beginObject();
        HistoryJson.fields(writer, header);
        writer.name("messages").beginArray();
        MessageOutput messages = new MessageOutput(writer);
        long selected = writeLine(session.messages, 0, true, messages, mediaWriter, 0);
        writer.endArray();
        writer.name("current_message_id").value(selected);
        writer.endObject();
        writer.flush();
        return header.put("message_count", messages.count);
    }

    private static long writeLine(List<ChatStore.Message> line, long parent, boolean user, MessageOutput out, WriteMedia media, int depth)
            throws IOException, JSONException {
        if (depth > MAX_BRANCH_DEPTH) throw invalid();
        for (ChatStore.Message message : line) {
            if (message.fromUser != user) throw invalid();
            long selected = 0;
            if (message.fromUser && !message.branches.isEmpty()) {
                for (ChatStore.UserBranch variant : message.branches) {
                    if (variant == null) selected = writeUser(message.text, message.createdAt, message.media, parent, out, media);
                    else {
                        long id = writeUser(variant.text(), variant.createdAt(), variant.media(), parent, out, media);
                        writeLine(variant.following(), id, false, out, media, depth + 1);
                    }
                }
            } else if (message.fromUser) {
                selected = writeUser(message.text, message.createdAt, message.media, parent, out, media);
            } else if (message.versions.size() > 1) {
                for (int i = 0; i < message.versions.size(); i++) {
                    long id = writeReply(i == message.versionIndex ? message.snapshot() : message.versions.get(i), parent, out);
                    if (i == message.versionIndex) selected = id;
                    else if (message.replyBranches.containsKey(i)) writeLine(message.replyBranches.get(i), id, true, out, media, depth + 1);
                }
            } else {
                selected = writeReply(message.snapshot(), parent, out);
            }
            if (selected == 0) throw invalid();
            parent = selected;
            user = !user;
        }
        return parent;
    }

    private static long writeUser(String content, long date, List<ChatStore.Media> attachments, long parent,
                                  MessageOutput out, WriteMedia media) throws IOException, JSONException {
        JSONArray fragments = new JSONArray();
        if (!attachments.isEmpty()) {
            JSONArray files = new JSONArray();
            for (ChatStore.Media item : attachments) files.put(media.write(item, date));
            fragments.put(new JSONObject().put("type", "FILE").put("files", files));
        }
        fragments.put(fragment("REQUEST", content));
        return out.append(parent, "USER", "FINISHED", false, false, date, fragments);
    }

    private static long writeReply(ChatStore.ReplyVersion message, long parent, MessageOutput out)
            throws IOException, JSONException {
        JSONArray fragments = new JSONArray();
        if (!message.reasoning().isEmpty()) fragments.put(fragment("THINK", message.reasoning())
                .put("elapsed_secs", message.thinkingMillis() > 0 ? message.thinkingMillis() / 1000d : JSONObject.NULL));
        boolean search = HistoryArchiveTools.write(message.toolCalls(), fragments);
        if (!message.text().isEmpty()) fragments.put(fragment("RESPONSE", message.text()));
        if (!message.replyError().isEmpty()) fragments.put(fragment("TEMPLATE_RESPONSE", message.replyError()));
        String status = !message.replyError().isEmpty() ? "FAILED" : message.stopped() ? "INCOMPLETE" : "FINISHED";
        return out.append(parent, "ASSISTANT", status, !message.reasoning().isEmpty(), search, message.createdAt(), fragments);
    }

    private static JSONObject fragment(String type, String content) throws JSONException {
        return new JSONObject().put("type", type).put("content", content);
    }

    private static final class MessageOutput {
        private final JsonWriter writer;
        private int count;

        MessageOutput(JsonWriter writer) { this.writer = writer; }

        long append(long parent, String role, String status, boolean thought, boolean search,
                    long date, JSONArray fragments) throws IOException, JSONException {
            int id = ++count;
            writer.beginObject();
            HistoryJson.fields(writer, new JSONObject().put("id", id)
                    .put("parent_id", parent == 0 ? JSONObject.NULL : parent)
                    .put("role", role).put("status", status).put("thinking_enabled", thought).put("search_enabled", search)
                    .put("inserted_at", iso(date)).put("accumulated_token_usage", 0).put("fragments", fragments));
            writer.endObject();
            return id;
        }
    }

    static String string(JSONObject object, String key) throws JSONException {
        if (object.get(key) instanceof String value) return value;
        throw invalid();
    }

    static String nullableString(JSONObject object, String key) throws JSONException {
        return object.get(key) == JSONObject.NULL ? "" : string(object, key);
    }

    static long integer(JSONObject object, String key) throws JSONException {
        if (object.get(key) instanceof Number number) {
            double value = number.doubleValue();
            if (value >= 0 && value <= 9_007_199_254_740_991L && value == number.longValue()) return number.longValue();
        }
        throw invalid();
    }

    static JSONException invalid() { return new JSONException("Invalid v3 chat history"); }

    static String iso(long time) { return formatter().format(new Date(Math.max(0, time))); }

    static long millis(String value) throws JSONException {
        var match = UTC_TIME.matcher(value);
        if (!match.matches()) throw invalid();
        String fraction = match.group(2);
        String text = match.group(1) + "." + (fraction == null ? "000" : (fraction + "000").substring(0, 3)) + "Z";
        ParsePosition position = new ParsePosition(0);
        Date date = formatter().parse(text, position);
        if (date == null || position.getIndex() != text.length()) throw invalid();
        return date.getTime();
    }

    private static SimpleDateFormat formatter() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        format.setLenient(false);
        return format;
    }
}
