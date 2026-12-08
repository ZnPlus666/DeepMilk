package studio.deepsink.study;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonWriter;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.UUID;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.os.Handler;
import android.os.Looper;

final class ChatStore {
    static final class Message {
        final boolean fromUser;
        String text;
        long createdAt;
        boolean formatted;
        boolean stopped;
        boolean remote;
        boolean pending;
        String replyError = "";
        String toolCalls = "";
        String citations = "";
        String reasoning = "";
        long thinkingMillis;
        String continuation = "";
        final List<Media> media = new ArrayList<>();
        final List<ReplyVersion> versions = new ArrayList<>();
        // Only inactive versions store a tail here; the selected tail lives in Session.messages.
        final Map<Integer, List<Message>> replyBranches = new LinkedHashMap<>();
        int versionIndex;
        final List<UserBranch> branches = new ArrayList<>();
        int branchIndex;

        Message(boolean fromUser, String text) {
            this(fromUser, text, System.currentTimeMillis());
        }

        Message(boolean fromUser, String text, long createdAt) {
            this.fromUser = fromUser;
            this.text = text;
            this.createdAt = createdAt;
        }

        void rememberFirstVersion() {
            if (versions.isEmpty()) addVersion();
        }

        private void addVersion() {
            versions.add(snapshot());
            versionIndex = versions.size() - 1;
        }

        void updateVersion() {
            if (!versions.isEmpty()) versions.set(versionIndex, snapshot());
        }

        ReplyVersion snapshot() {
            return new ReplyVersion(text, formatted, stopped, continuation, remote, replyError,
                    toolCalls, citations, reasoning, thinkingMillis, createdAt);
        }

        void selectVersion(int index) {
            ReplyVersion version = versions.get(index);
            versionIndex = index;
            text = version.text;
            formatted = version.formatted;
            stopped = version.stopped;
            continuation = version.continuation;
            remote = version.remote;
            replyError = version.replyError;
            toolCalls = version.toolCalls;
            citations = version.citations;
            reasoning = version.reasoning;
            thinkingMillis = version.thinkingMillis;
            createdAt = version.createdAt;
        }
    }

    record Media(String name, String preview, long sizeBytes, String imageFile, String documentFile, boolean isImage) {
        Media(String name, String preview, long sizeBytes, String imageFile, String documentFile) {
            this(name, preview, sizeBytes, imageFile, documentFile, !preview.isEmpty());
        }
        Media(String name, String preview, long sizeBytes, String imageFile) { this(name, preview, sizeBytes, imageFile, ""); }
        boolean isRemoteReady() { return isImage ? !preview.isEmpty() : !documentFile.isEmpty(); }
    }

    record UserBranch(String text, long createdAt, List<Media> media, List<Message> following) {}

    record ReplyVersion(String text, boolean formatted, boolean stopped,
                                String continuation, boolean remote, String replyError,
                                String toolCalls, String citations, String reasoning, long thinkingMillis, long createdAt) {
        static ReplyVersion read(JSONObject value) {
            return new ReplyVersion(value.optString("text"), value.optBoolean("formatted"),
                    value.optBoolean("stopped"), value.optString("continuation"), value.optBoolean("remote"),
                    value.optString("replyError"), value.optString("toolCalls"), value.optString("citations"),
                    value.optString("reasoning"), value.optLong("thinkingMillis"), value.optLong("createdAt"));
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("text", text).put("formatted", formatted)
                    .put("stopped", stopped).put("continuation", continuation)
                    .put("remote", remote).put("replyError", replyError).put("toolCalls", toolCalls).put("citations", citations)
                    .put("reasoning", reasoning).put("thinkingMillis", thinkingMillis).put("createdAt", createdAt);
        }
    }

    record SessionNotes(String prompt, String memory) {
        static final SessionNotes EMPTY = new SessionNotes("", "");

        static SessionNotes read(JSONObject header) {
            return new SessionNotes(header.optString("sessionPrompt", ""), header.optString("sessionMemory", ""));
        }
    }

    static final class Session {
        final String id;
        final List<Message> messages = new ArrayList<>();
        long updatedAt;
        boolean pinned;
        String customTitle = "";
        String generatedTitle = "";
        SessionNotes notes = SessionNotes.EMPTY;
        ContextCompaction.Checkpoint compaction;
        private HistoryStorage deferredStore;
        private String deferredRecord;
        private String fallbackTitle;
        private List<Media> deferredMedia;
        private boolean metadataOnly;
        private Session savedHeader;
        private long saveRevision;

        Session(String id) {
            this.id = id;
        }

        void deferMessages(HistoryStorage store, String record, String defaultTitle, List<Media> media) {
            deferredStore = store;
            deferredRecord = record;
            fallbackTitle = defaultTitle;
            deferredMedia = media;
        }

        boolean isDeferred() { return deferredStore != null; }

        boolean hasMessages() { return metadataOnly || isDeferred() || !messages.isEmpty(); }

        Session readCopy() throws IOException {
            if (!isDeferred()) return this;
            Session loaded = deferredStore.readRecord(id, deferredRecord);
            loaded.customTitle = customTitle;
            loaded.generatedTitle = generatedTitle;
            loaded.updatedAt = updatedAt;
            loaded.pinned = pinned;
            loaded.notes = notes;
            loaded.compaction = compaction;
            return loaded;
        }

        Session deferredSnapshot() {
            if (!isDeferred()) return this;
            Session snapshot = new Session(id);
            snapshot.updatedAt = updatedAt;
            snapshot.pinned = pinned;
            snapshot.customTitle = customTitle;
            snapshot.generatedTitle = generatedTitle;
            snapshot.notes = notes;
            snapshot.compaction = compaction;
            snapshot.deferMessages(deferredStore, deferredRecord, fallbackTitle, deferredMedia);
            return snapshot;
        }

        private Session snapshotHeader() {
            if (isDeferred()) return deferredSnapshot();
            Session snapshot = new Session(id);
            snapshot.updatedAt = updatedAt;
            snapshot.pinned = pinned;
            snapshot.customTitle = customTitle;
            snapshot.generatedTitle = generatedTitle;
            snapshot.notes = notes;
            snapshot.compaction = compaction;
            snapshot.fallbackTitle = defaultTitle();
            snapshot.metadataOnly = hasMessages();
            return snapshot;
        }

        Session snapshotForWrite() {
            Session snapshot = snapshotHeader();
            if (!isDeferred()) {
                snapshot.metadataOnly = false;
                copyMessages(messages, snapshot.messages);
            }
            return snapshot;
        }

        private static void copyMessages(List<Message> source, List<Message> target) {
            for (Message original : source) {
                Message copy = new Message(original.fromUser, original.text, original.createdAt);
                copy.formatted = original.formatted;
                copy.stopped = original.stopped;
                copy.remote = original.remote;
                copy.pending = original.pending;
                copy.replyError = original.replyError;
                copy.toolCalls = original.toolCalls;
                copy.citations = original.citations;
                copy.reasoning = original.reasoning;
                copy.thinkingMillis = original.thinkingMillis;
                copy.continuation = original.continuation;
                copy.media.addAll(original.media);
                copy.versions.addAll(original.versions);
                copy.versionIndex = original.versionIndex;
                copy.branchIndex = original.branchIndex;
                original.replyBranches.forEach((version, tail) -> {
                    List<Message> following = new ArrayList<>(tail.size());
                    copyMessages(tail, following);
                    copy.replyBranches.put(version, following);
                });
                for (UserBranch branch : original.branches) {
                    if (branch == null) {
                        copy.branches.add(null);
                    } else {
                        List<Message> following = new ArrayList<>(branch.following().size());
                        copyMessages(branch.following(), following);
                        copy.branches.add(new UserBranch(branch.text(), branch.createdAt(),
                                new ArrayList<>(branch.media()), following));
                    }
                }
                target.add(copy);
            }
        }

        void adoptMessages(Session loaded) {
            if (!isDeferred()) return;
            savedHeader = deferredSnapshot();
            messages.addAll(loaded.messages);
            deferredStore = null;
            deferredRecord = null;
            fallbackTitle = null;
            deferredMedia = null;
        }

        boolean unloadMessages() {
            if (savedHeader == null || isDeferred()) return false;
            deferMessages(savedHeader.deferredStore, savedHeader.deferredRecord,
                    savedHeader.fallbackTitle, savedHeader.deferredMedia);
            savedHeader = null;
            messages.clear();
            return true;
        }

        void forkPrompt(Message prompt, Message revision) {
            if (prompt.branches.isEmpty()) prompt.branches.add(null);
            saveBranch(prompt);
            prompt.branchIndex = prompt.branches.size();
            prompt.branches.add(null);
            prompt.text = revision.text;
            prompt.createdAt = revision.createdAt;
            prompt.media.clear();
            prompt.media.addAll(revision.media);
        }

        void switchPrompt(Message prompt, int index) {
            UserBranch alternate = prompt.branches.get(index);
            if (alternate == null) return;
            saveBranch(prompt);
            prompt.text = alternate.text();
            prompt.createdAt = alternate.createdAt();
            prompt.media.clear();
            prompt.media.addAll(alternate.media());
            messages.addAll(alternate.following());
            prompt.branchIndex = index;
            prompt.branches.set(index, null);
        }

        boolean addReplyVersion(Message reply) {
            boolean detached = saveReplyTail(reply);
            reply.addVersion();
            return detached;
        }

        boolean switchReply(Message reply, int index) {
            if (index == reply.versionIndex) return false;
            List<Message> alternate = reply.replyBranches.remove(index);
            boolean detached = saveReplyTail(reply);
            boolean restored = alternate != null && !alternate.isEmpty();
            if (restored) messages.addAll(alternate);
            reply.selectVersion(index);
            return detached || restored;
        }

        private boolean saveReplyTail(Message reply) {
            int position = messages.indexOf(reply);
            if (position < 0) throw new IllegalArgumentException("Reply is outside the active branch");
            List<Message> tail = messages.subList(position + 1, messages.size());
            if (tail.isEmpty()) return false;
            reply.replyBranches.put(reply.versionIndex, new ArrayList<>(tail));
            tail.clear();
            return true;
        }

        private void saveBranch(Message prompt) {
            int position = messages.indexOf(prompt);
            List<Message> tail = messages.subList(position + 1, messages.size());
            prompt.branches.set(prompt.branchIndex, new UserBranch(prompt.text, prompt.createdAt,
                    new ArrayList<>(prompt.media), new ArrayList<>(tail)));
            tail.clear();
        }

        String title() {
            if (!customTitle.isEmpty()) return customTitle;
            if (!generatedTitle.isEmpty()) return generatedTitle;
            return defaultTitle();
        }

        String defaultTitle() {
            if (isDeferred() || metadataOnly) return fallbackTitle;
            if (messages.isEmpty()) return AppLanguage.text("新对话");
            return defaultTitle(messages.get(0));
        }

        static String defaultTitle(Message prompt) {
            String first = prompt.text.isEmpty() && !prompt.media.isEmpty()
                    ? prompt.media.get(0).name() : prompt.text;
            int offset = 0;
            for (int character = 0; character < 25 && offset < first.length(); character++) {
                offset += Character.charCount(first.codePointAt(offset));
            }
            return first.substring(0, offset).replace('\n', ' ') + (offset < first.length() ? "…" : "");
        }

        String group(HistoryDates dates) {
            if (pinned) return AppLanguage.text("置顶");
            if (updatedAt >= dates.today()) return AppLanguage.text("今天");
            if (updatedAt >= dates.yesterday()) return AppLanguage.text("昨天");
            if (updatedAt >= dates.week()) return AppLanguage.text("7 天内");
            return updatedAt >= dates.month() ? AppLanguage.text("30 天内") : AppLanguage.text("更早");
        }
    }

    record HistoryDates(long today, long yesterday, long week, long month) {
        static HistoryDates now() {
            Calendar boundary = Calendar.getInstance();
            boundary.set(Calendar.HOUR_OF_DAY, 0);
            boundary.set(Calendar.MINUTE, 0);
            boundary.set(Calendar.SECOND, 0);
            boundary.set(Calendar.MILLISECOND, 0);
            long today = boundary.getTimeInMillis();
            boundary.add(Calendar.DATE, -1);
            long yesterday = boundary.getTimeInMillis();
            boundary.add(Calendar.DATE, -6);
            long week = boundary.getTimeInMillis();
            boundary.add(Calendar.DATE, -23);
            return new HistoryDates(today, yesterday, week, boundary.getTimeInMillis());
        }
    }

    record MergePlan(List<Session> sessions, List<Session> skipped, int added) {}

    static MergePlan mergePlan(List<Session> existing, List<Session> imported) {
        Set<String> ids = new HashSet<>();
        List<Session> combined = new ArrayList<>(existing);
        List<Session> skipped = new ArrayList<>();
        for (Session session : existing) ids.add(session.id);
        for (Session session : imported) {
            if (ids.add(session.id)) combined.add(session);
            else skipped.add(session);
        }
        return new MergePlan(combined, skipped, combined.size() - existing.size());
    }

    private static final class LoadedHistory {
        final List<Session> sessions = new ArrayList<>();
        final HistoryDates dates = HistoryDates.now();
        List<HistoryListAdapter.Row> rows;
    }

    private static final int RESIDENT_CONVERSATIONS = 2;
    private static final String LEGACY_SESSIONS = "sessions";
    private static ChatStore instance;

    static synchronized ChatStore get(Context context) {
        if (instance == null) instance = new ChatStore(context.getApplicationContext());
        return instance;
    }

    private final List<Session> sessions = new ArrayList<>();
    private final Set<Session> resident = new java.util.LinkedHashSet<>();
    private final Set<Session> compacting = new HashSet<>();
    private Session activeConversation;
    final SharedPreferences preferences;
    final ChatImages images;
    final ChatDocuments documents;
    private final File filesDir;
    private final File cacheDir;
    private final HistoryStorage storage;
    private volatile CompletableFuture<LoadedHistory> historyLoad;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService historyWriter = Executors.newSingleThreadExecutor();
    // Start the next commit after the UI has applied the result of its predecessor.
    private final ArrayDeque<Runnable> historyCommits = new ArrayDeque<>();
    private boolean writingHistory;
    private boolean storageReady;
    private boolean needsMigration;
    private List<HistoryListAdapter.Row> cachedHistoryRows;
    private HistoryDates cachedHistoryDates;

    private ChatStore(Context context) {
        preferences = context.getSharedPreferences("study", Context.MODE_PRIVATE);
        filesDir = context.getFilesDir();
        cacheDir = context.getCacheDir();
        images = new ChatImages(filesDir);
        documents = new ChatDocuments(filesDir);
        storage = new HistoryStorage(filesDir);
        historyLoad = CompletableFuture.supplyAsync(this::loadHistory);
    }

    private LoadedHistory loadHistory() {
        LoadedHistory history = new LoadedHistory();
        try {
            if (storage.load(history.sessions)) {
                storageReady = true;
                clearLegacyHistory();
            } else {
                String saved = preferences.getString(LEGACY_SESSIONS, null);
                if (saved != null) readLegacyHistory(saved, history.sessions);
                storageReady = true;
                needsMigration = saved != null;
                migrateLegacyHistory(history.sessions);
            }
        } catch (IOException | JSONException | RuntimeException failure) {
            Log.w("DeepMilkHistory", "Could not load or migrate all chat history: " + failure.getClass().getSimpleName());
        }
        if (storageReady && !needsMigration) clearInterruptedImports(history.sessions);
        history.rows = HistoryListAdapter.historyRows(history.sessions, history.dates);
        return history;
    }

    private static void readLegacyHistory(String saved, List<Session> sessions) throws JSONException {
        JSONTokener records = new JSONTokener(saved);
        if (records.nextClean() != '[') throw records.syntaxError("Expected history array");
        if (records.nextClean() == ']') return;
        records.back();
        char separator;
        do {
            Object record = records.nextValue();
            if (!(record instanceof JSONObject row)) throw records.syntaxError("Expected session object");
            Session session = readSession(row);
            if (!session.messages.isEmpty()) sessions.add(session);
            separator = records.nextClean();
        } while (separator == ',');
        if (separator != ']') throw records.syntaxError("Incomplete history array");
    }

    private void migrateLegacyHistory(List<Session> loaded) throws IOException {
        if (!needsMigration) return;
        Map<String, String> staged = storage.prepare(loaded);
        try {
            storage.commit(loaded, staged);
        } finally {
            storage.discard(staged);
        }
        needsMigration = false;
        clearLegacyHistory();
    }

    private void clearLegacyHistory() {
        if (preferences.contains(LEGACY_SESSIONS)) preferences.edit().remove(LEGACY_SESSIONS).commit();
    }

    boolean historyReady() {
        var loading = historyLoad;
        return loading == null || loading.isDone();
    }

    void whenHistoryReady(Runnable action) {
        var loading = historyLoad;
        if (loading == null) action.run();
        else loading.thenRun(() -> new android.os.Handler(android.os.Looper.getMainLooper()).post(action));
    }

    List<Session> sessions() {
        // Adopt the completed snapshot before any operation that may change persisted history.
        if (historyLoad != null) {
            LoadedHistory loaded = historyLoad.join();
            sessions.addAll(loaded.sessions);
            cachedHistoryRows = loaded.rows;
            cachedHistoryDates = loaded.dates;
            historyLoad = null;
        }
        return sessions;
    }

    List<HistoryListAdapter.Row> historyRows() {
        sessions();
        HistoryDates dates = HistoryDates.now();
        if (cachedHistoryRows == null || !dates.equals(cachedHistoryDates)) {
            cachedHistoryRows = HistoryListAdapter.historyRows(sessions, dates);
            cachedHistoryDates = dates;
        }
        return cachedHistoryRows;
    }

    Session createSession() {
        return new Session(UUID.randomUUID().toString());
    }

    Session find(String id) {
        if (id == null) return createSession();
        for (Session session : sessions()) if (session.id.equals(id)) return session;
        return createSession();
    }

    void openedConversation(Session session) {
        activeConversation = session;
        if (!session.messages.isEmpty()) {
            resident.remove(session);
            resident.add(session);
        }
        trimResident();
    }

    private void trimResident() {
        if (resident.size() <= RESIDENT_CONVERSATIONS) return;
        var iterator = resident.iterator();
        while (resident.size() > RESIDENT_CONVERSATIONS && iterator.hasNext()) {
            Session session = iterator.next();
            if (session != activeConversation && session.unloadMessages()) iterator.remove();
        }
    }

    void save(Session active, Consumer<Boolean> complete) {
        long revision = ++active.saveRevision;
        active.savedHeader = null;
        resident.add(active);
        enqueueCommit(() -> {
            sessions();
            if (!active.messages.isEmpty()) {
                active.updatedAt = System.currentTimeMillis();
                sessions.remove(active);
                sessions.add(0, active);
                cachedHistoryRows = null;
            }
            persistConversation(active, revision, complete);
        });
    }

    void writeSession(Session item, Consumer<Boolean> complete) {
        cachedHistoryRows = null;
        long revision = ++item.saveRevision;
        item.savedHeader = null;
        enqueueCommit(() -> persistConversation(item, revision, complete));
    }

    private void persistConversation(Session item, long revision, Consumer<Boolean> complete) {
        Session snapshot;
        try {
            snapshot = item.snapshotForWrite();
        } catch (OutOfMemoryError exhausted) {
            finishCommit(complete, false);
            return;
        }
        persist(sessions(), Collections.singletonMap(item.id, snapshot), Collections.emptyMap(), saved -> {
            if (saved && revision == item.saveRevision) {
                item.savedHeader = snapshot.savedHeader;
                trimResident();
            }
            complete.accept(saved);
        });
    }

    void writeSessionMetadata(Consumer<Boolean> complete) {
        cachedHistoryRows = null;
        enqueueCommit(() -> persist(sessions(), Collections.emptyMap(), Collections.emptyMap(), complete));
    }

    void saveSessionNotes(Session session, String prompt, String memory, Consumer<Boolean> complete) {
        updateSessionNotes(session, previous -> new SessionNotes(prompt == null ? previous.prompt() : prompt,
                memory == null ? previous.memory() : memory), complete);
    }

    void learnSessionMemory(Session session, Message source, ProfileStore.Credentials credentials) {
        if (!preferences.getBoolean(ProfileStore.SESSION_MEMORY_ENABLED, false)) return;
        String userText = source.text;
        String existing = session.notes.memory();
        SessionMemory.extract(credentials, userText, existing, additions -> ui.post(() ->
                updateSessionNotes(session, previous -> {
                    if (!preferences.getBoolean(ProfileStore.SESSION_MEMORY_ENABLED, false)
                            || !previous.memory().equals(existing)
                            || !source.text.equals(userText)
                            || (!session.isDeferred() && !session.messages.contains(source))) return previous;
                    return new SessionNotes(previous.prompt(), SessionMemory.append(existing, additions));
                }, saved -> {})));
    }

    void compactContext(Session session, ProfileStore.Credentials credentials, String instructions,
                        boolean automatic, Consumer<String> notice) {
        if (automatic && !preferences.getBoolean(ContextCompaction.AUTO_ENABLED, false)) return;
        if (!sessions().contains(session)) return;
        if (!compacting.add(session)) {
            if (!automatic) notice.accept(AppLanguage.text("正在压缩上下文，请稍候"));
            return;
        }
        long revision = session.saveRevision;
        ContextCompaction.Checkpoint previous = session.compaction;
        Session deferred = session.isDeferred() ? session.deferredSnapshot() : null;
        List<DeepSeekClient.Turn> loaded = deferred == null
                ? ContextCompaction.history(session.messages, session.messages.size()) : null;
        new Thread(() -> {
            try {
                List<DeepSeekClient.Turn> history = loaded;
                if (deferred != null) {
                    List<Message> messages = deferred.readCopy().messages;
                    history = ContextCompaction.history(messages, messages.size());
                }
                ContextCompaction.Plan plan = ContextCompaction.plan(history, previous, instructions, automatic);
                if (plan == null) {
                    ui.post(() -> finishCompaction(session, automatic, notice, AppLanguage.text("没有需要压缩的较早对话")));
                    return;
                }
                if (!automatic) ui.post(() -> notice.accept(AppLanguage.text("正在压缩上下文…")));
                ContextCompaction.Checkpoint result = ContextCompaction.summarize(credentials, history, plan);
                ui.post(() -> saveCompaction(session, revision, result, automatic, notice));
            } catch (IOException | JSONException | GeneralSecurityException | IllegalArgumentException failure) {
                ui.post(() -> finishCompaction(session, automatic, notice, AppLanguage.text("上下文压缩失败，可稍后重试")));
            }
        }, "deepsink-context-compaction").start();
    }

    private void saveCompaction(Session session, long revision, ContextCompaction.Checkpoint result, boolean automatic,
                                Consumer<String> notice) {
        enqueueCommit(() -> {
            List<Session> current = sessions();
            boolean sameHistory = session.saveRevision == revision || (!session.isDeferred()
                    && ContextCompaction.matches(result, ContextCompaction.history(session.messages, session.messages.size())));
            if (!current.contains(session) || !sameHistory
                    || (automatic && !preferences.getBoolean(ContextCompaction.AUTO_ENABLED, false))) {
                finishCommit(saved -> finishCompaction(session, automatic, notice, AppLanguage.text("会话已变化，请重新压缩")), false);
                return;
            }
            ContextCompaction.Checkpoint previous = session.compaction;
            session.compaction = result;
            persist(current, Collections.emptyMap(), Collections.emptyMap(), saved -> {
                if (!saved) session.compaction = previous;
                finishCompaction(session, automatic, notice, saved ? AppLanguage.text("上下文已压缩") : AppLanguage.text("无法保存上下文摘要"));
            });
        });
    }

    private void finishCompaction(Session session, boolean automatic, Consumer<String> notice, String message) {
        compacting.remove(session);
        if (!automatic) notice.accept(message);
    }

    private void updateSessionNotes(Session session, UnaryOperator<SessionNotes> change, Consumer<Boolean> complete) {
        enqueueCommit(() -> {
            List<Session> current = sessions();
            if (!current.contains(session)) {
                finishCommit(complete, false);
                return;
            }
            SessionNotes previous = session.notes;
            SessionNotes updated = change.apply(previous);
            if (updated.equals(previous)) {
                finishCommit(complete, true);
                return;
            }
            session.notes = updated;
            persist(current, Collections.emptyMap(), Collections.emptyMap(), saved -> {
                if (!saved) session.notes = previous;
                complete.accept(saved);
            });
        });
    }

    void setSessionsPinned(Set<Session> selected, boolean pinned, Consumer<Boolean> complete) {
        enqueueCommit(() -> {
            List<Session> current = sessions();
            List<Session> changed = new ArrayList<>();
            for (Session session : current) {
                if (selected.contains(session) && session.pinned != pinned) {
                    session.pinned = pinned;
                    changed.add(session);
                }
            }
            if (changed.isEmpty()) {
                finishCommit(complete, true);
                return;
            }
            cachedHistoryRows = null;
            persist(current, Collections.emptyMap(), Collections.emptyMap(), saved -> {
                if (!saved) {
                    for (Session session : changed) session.pinned = !pinned;
                    cachedHistoryRows = null;
                }
                complete.accept(saved);
            });
        });
    }

    void removeSessions(Set<Session> removed, Consumer<Boolean> complete) {
        enqueueCommit(() -> {
            List<Session> retained = new ArrayList<>(sessions());
            retained.removeAll(removed);
            persist(retained, Collections.emptyMap(), Collections.emptyMap(), saved -> {
                if (saved) {
                    sessions.removeAll(removed);
                    resident.removeAll(removed);
                    cachedHistoryRows = null;
                }
                complete.accept(saved);
            });
        });
    }

    private void enqueueCommit(Runnable job) {
        historyCommits.addLast(job);
        if (!historyReady()) whenHistoryReady(this::startCommit);
        else startCommit();
    }

    private void startCommit() {
        if (writingHistory || historyCommits.isEmpty()) return;
        writingHistory = true;
        historyCommits.removeFirst().run();
    }

    private void persist(List<Session> ordered, Map<String, Session> updated, Map<String, String> imported,
                         Consumer<Boolean> complete) {
        List<Session> headers = new ArrayList<>(ordered.size());
        for (Session session : ordered) {
            Session snapshot = updated.get(session.id);
            if (snapshot == null) snapshot = session.snapshotHeader();
            else {
                // Keep the current metadata when saving an earlier message snapshot.
                snapshot.customTitle = session.customTitle;
                snapshot.generatedTitle = session.generatedTitle;
                snapshot.updatedAt = session.updatedAt;
                snapshot.pinned = session.pinned;
                snapshot.notes = session.notes;
                snapshot.compaction = session.compaction;
            }
            headers.add(snapshot);
        }
        List<Session> legacy = null;
        if (needsMigration) {
            try {
                legacy = new ArrayList<>();
                for (Session session : sessions()) legacy.add(session.snapshotForWrite());
            } catch (OutOfMemoryError exhausted) {
                finishCommit(complete, false);
                return;
            }
        }
        List<Session> migration = legacy;
        historyWriter.execute(() -> {
            boolean saved = false;
            Map<String, String> staged = new LinkedHashMap<>(imported);
            try {
                if (storageReady) {
                    if (migration != null) migrateLegacyHistory(migration);
                    staged.putAll(storage.prepare(updated.values()));
                    storage.commit(headers, staged);
                    saved = true;
                    for (Session snapshot : updated.values()) {
                        try {
                            snapshot.savedHeader = storage.currentHeader(snapshot.id);
                        } catch (JSONException invalid) {
                            Log.w("DeepMilkHistory", "Could not cache saved conversation header", invalid);
                        }
                    }
                }
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                Log.w("DeepMilkHistory", "Could not commit chat history", failure);
            } finally {
                // The transfer job owns uncommitted imported records and their attachments.
                for (String id : imported.keySet()) staged.remove(id);
                storage.discard(staged);
            }
            boolean result = saved;
            ui.post(() -> finishCommit(complete, result));
        });
    }

    private void finishCommit(Consumer<Boolean> complete, boolean saved) {
        try {
            complete.accept(saved);
        } finally {
            writingHistory = false;
            ui.post(this::startCommit);
        }
    }

    Session readCommittedSession(String id) throws IOException {
        return storage.readCurrent(id);
    }

    void afterHistoryWrites(Runnable action) {
        if (!historyReady()) {
            whenHistoryReady(() -> afterHistoryWrites(action));
            return;
        }
        enqueueCommit(() -> {
            try {
                action.run();
            } finally {
                writingHistory = false;
                ui.post(this::startCommit);
            }
        });
    }

    void awaitHistoryLoad() {
        var loading = historyLoad;
        if (loading != null) loading.join();
    }

    Session stageImport(Session header, String record, String title, List<Media> media,
                        HistoryStorage.StageWriter writer) throws IOException {
        return storage.stage(header, record, title, media, writer);
    }

    String saveImportedImage(android.graphics.Bitmap bitmap) throws IOException {
        File directory = new File(filesDir, "history-image-staging");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot prepare history image storage");
        }
        String name = UUID.randomUUID() + ".jpg";
        File marker = new File(directory, name);
        if (!marker.createNewFile()) throw new IOException("Cannot reserve history image");
        try {
            return images.save(bitmap, name);
        } catch (IOException | RuntimeException failure) {
            marker.delete();
            throw failure;
        }
    }

    void releaseImportImage(Media media) {
        if (images.file(media.imageFile()) != null) {
            new File(new File(filesDir, "history-image-staging"), media.imageFile()).delete();
        }
    }

    private void clearInterruptedImports(List<Session> existing) {
        Set<String> retained = new HashSet<>();
        for (Session session : existing) {
            for (Media media : mediaReferences(session)) retained.add(media.imageFile());
        }
        File[] markers = new File(filesDir, "history-image-staging").listFiles();
        if (markers != null) for (File marker : markers) {
            File image = images.file(marker.getName());
            if (image != null && !retained.contains(marker.getName()) && image.exists() && !image.delete()) continue;
            marker.delete();
        }
        File[] archives = cacheDir.listFiles((directory, name) ->
                name.startsWith("history-export-") && name.endsWith(".zip")
                        || name.startsWith("history-import-") && (name.endsWith(".zip") || name.endsWith(".img") || name.endsWith(".nodes")));
        if (archives != null) for (File archive : archives) archive.delete();
    }

    void discardImport(Map<String, String> staged) { storage.discard(staged); }

    void replaceSessions(List<Session> replacement, Map<String, String> staged, Consumer<Boolean> complete) {
        enqueueCommit(() -> persist(replacement, Collections.emptyMap(), staged, saved -> {
            if (saved) {
                sessions.clear();
                sessions.addAll(replacement);
                resident.clear();
                cachedHistoryRows = null;
            }
            complete.accept(saved);
        }));
    }

    void mergeSessions(List<Session> imported, Map<String, String> staged,
                       java.util.function.BiConsumer<MergePlan, Boolean> complete) {
        enqueueCommit(() -> {
            MergePlan plan = mergePlan(sessions(), imported);
            if (plan.added() == 0) {
                finishCommit(saved -> complete.accept(plan, saved), true);
                return;
            }
            Map<String, String> additions = new LinkedHashMap<>(staged);
            for (Session duplicate : plan.skipped()) additions.remove(duplicate.id);
            persist(plan.sessions(), Collections.emptyMap(), additions, saved -> {
                if (saved) {
                    sessions.clear();
                    sessions.addAll(plan.sessions());
                    cachedHistoryRows = null;
                }
                complete.accept(plan, saved);
            });
        });
    }

    record ExportSession(Session snapshot) {
        Session read() throws IOException { return snapshot.readCopy(); }
    }

    List<ExportSession> snapshot() {
        List<ExportSession> snapshot = new ArrayList<>();
        for (Session session : sessions()) snapshot.add(new ExportSession(session.snapshotForWrite()));
        return snapshot;
    }

    long historyStorageBytes() {
        var loading = historyLoad;
        if (loading != null) loading.join();
        String legacy = preferences.getString(LEGACY_SESSIONS, null);
        long bytes = legacy == null ? storage.bytes() : legacy.getBytes(StandardCharsets.UTF_8).length;
        return bytes + storageBytes("chat-images", ".jpg") + storageBytes("chat-documents", ".bin");
    }

    private long storageBytes(String folder, String extension) {
        File[] records = new File(filesDir, folder).listFiles((directory, name) -> name.endsWith(extension));
        long bytes = 0;
        if (records != null) {
            for (File record : records) bytes += record.length();
        }
        return bytes;
    }

    static Session readSession(JSONObject row) throws JSONException {
        Session session = sessionHeader(row);
        session.messages.addAll(readMessages(row.getJSONArray("messages")));
        return session;
    }

    private static Session sessionHeader(JSONObject row) throws JSONException {
        Session session = new Session(row.getString("id"));
        session.updatedAt = row.optLong("updatedAt", 0);
        session.pinned = row.optBoolean("pinned", false);
        session.customTitle = row.optString("title").trim();
        session.generatedTitle = row.optString("generatedTitle").trim();
        session.notes = SessionNotes.read(row);
        session.compaction = ContextCompaction.Checkpoint.read(row.optJSONObject("contextCompaction"));
        return session;
    }

    static List<Message> readMessages(JSONArray json) throws JSONException {
        List<Message> messages = new ArrayList<>();
        for (int i = 0; i < json.length(); i++) messages.add(readMessage(json.getJSONObject(i)));
        return messages;
    }

    private static Message readMessage(JSONObject message) throws JSONException {
        Message item = messageFields(message);
        JSONArray tails = message.optJSONArray("replyBranches");
        if (!item.versions.isEmpty() && tails != null) {
            for (int index = 0; index < item.versions.size(); index++) {
                JSONArray branch = tails.optJSONArray(index);
                if (index != item.versionIndex && branch != null) item.replyBranches.put(index, readMessages(branch));
            }
        }
        JSONArray branches = message.optJSONArray("branches");
        if (item.fromUser && branches != null) {
            for (int i = 0; i < branches.length(); i++) {
                JSONObject branch = branches.optJSONObject(i);
                item.branches.add(branch == null ? null : new UserBranch(branch.getString("text"), branch.optLong("createdAt"),
                        branch.has("media") ? readMedia(branch.optJSONArray("media")) : new ArrayList<>(item.media),
                        readMessages(branch.getJSONArray("following"))));
            }
            setActiveBranch(item, message.optInt("branchIndex", -1));
        }
        return item;
    }

    private static void setActiveBranch(Message item, int active) {
        if (active >= 0 && active < item.branches.size() && item.branches.get(active) == null) item.branchIndex = active;
        else item.branches.clear();
    }

    static Message messageFields(JSONObject message) throws JSONException {
        Message item = new Message(message.getBoolean("user"), message.getString("text"), message.optLong("createdAt"));
        item.formatted = message.optBoolean("formatted");
        item.stopped = message.optBoolean("stopped");
        item.remote = message.optBoolean("remote");
        item.replyError = message.optString("replyError");
        item.toolCalls = message.optString("toolCalls");
        item.citations = message.optString("citations");
        item.reasoning = message.optString("reasoning");
        item.thinkingMillis = message.optLong("thinkingMillis");
        item.continuation = message.optString("continuation");
        item.media.addAll(readMedia(message.optJSONArray("media")));
        JSONArray versions = message.optJSONArray("versions");
        if (!item.fromUser && versions != null) {
            for (int v = 0; v < versions.length(); v++) {
                JSONObject version = versions.optJSONObject(v);
                if (version != null) {
                    item.versions.add(ReplyVersion.read(version));
                }
            }
            if (!item.versions.isEmpty()) {
                int last = item.versions.size() - 1;
                int selected = message.optInt("versionIndex", last);
                item.selectVersion(Math.max(0, Math.min(last, selected)));
            }
        }
        return item;
    }

    private static List<Media> readMedia(JSONArray json) {
        List<Media> media = new ArrayList<>();
        if (json == null) return media;
        for (int i = 0; i < json.length(); i++) {
            JSONObject attachment = json.optJSONObject(i);
            if (attachment != null) {
                String preview = attachment.optString("preview");
                media.add(new Media(attachment.optString("name", "附件"), preview,
                        attachment.optLong("sizeBytes", -1), attachment.optString("imageFile"),
                        attachment.optString("documentFile"), attachment.optBoolean("isImage", !preview.isEmpty())));
            }
        }
        return media;
    }

    private static JSONArray writeMedia(List<Media> media) throws JSONException {
        JSONArray json = new JSONArray();
        for (Media attachment : media) {
            JSONObject saved = new JSONObject().put("name", attachment.name())
                    .put("preview", attachment.preview()).put("sizeBytes", attachment.sizeBytes())
                    .put("isImage", attachment.isImage());
            if (!attachment.imageFile().isEmpty()) saved.put("imageFile", attachment.imageFile());
            if (!attachment.documentFile().isEmpty()) saved.put("documentFile", attachment.documentFile());
            json.put(saved);
        }
        return json;
    }

    static JSONObject writeMessageFields(Message message) throws JSONException {
        JSONObject row = new JSONObject().put("user", message.fromUser).put("text", message.text)
                .put("formatted", message.formatted)
                .put("stopped", message.stopped || message.pending);
        if (message.createdAt > 0) row.put("createdAt", message.createdAt);
        if (message.remote) row.put("remote", true);
        if (!message.replyError.isEmpty()) row.put("replyError", message.replyError);
        if (!message.toolCalls.isEmpty()) row.put("toolCalls", message.toolCalls);
        if (!message.citations.isEmpty()) row.put("citations", message.citations);
        if (!message.reasoning.isEmpty()) row.put("reasoning", message.reasoning).put("thinkingMillis", message.thinkingMillis);
        if (!message.continuation.isEmpty()) row.put("continuation", message.continuation);
        if (!message.media.isEmpty()) row.put("media", writeMedia(message.media));
        if (!message.versions.isEmpty()) {
            JSONArray versions = new JSONArray();
            for (ReplyVersion version : message.versions) versions.put(version.toJson());
            row.put("versions", versions).put("versionIndex", message.versionIndex);
        }
        if (!message.branches.isEmpty()) row.put("branchIndex", message.branchIndex);
        return row;
    }

    static void writeRecord(JsonWriter writer, Session session) throws IOException, JSONException {
        writer.beginObject();
        writer.name("id").value(session.id);
        writer.name("updatedAt").value(session.updatedAt);
        writer.name("pinned").value(session.pinned);
        writer.name("title").value(session.customTitle);
        writer.name("generatedTitle").value(session.generatedTitle);
        writer.name("sessionPrompt").value(session.notes.prompt());
        writer.name("sessionMemory").value(session.notes.memory());
        if (session.compaction != null) {
            writer.name("contextCompaction");
            writer.beginObject();
            HistoryJson.fields(writer, session.compaction.toJson());
            writer.endObject();
        }
        writer.name("messages");
        writeLine(writer, session.readCopy().messages);
        writer.endObject();
    }

    private static void writeLine(JsonWriter writer, List<Message> line) throws IOException, JSONException {
        writer.beginArray();
        for (Message message : line) {
            writer.beginObject();
            HistoryJson.fields(writer, writeMessageFields(message));
            if (!message.replyBranches.isEmpty()) {
                writer.name("replyBranches").beginArray();
                for (int i = 0; i < message.versions.size(); i++) {
                    var tail = message.replyBranches.get(i);
                    if (tail == null) writer.nullValue(); else writeLine(writer, tail);
                }
                writer.endArray();
            }
            if (!message.branches.isEmpty()) {
                writer.name("branches").beginArray();
                for (UserBranch branch : message.branches) {
                    if (branch == null) {
                        writer.nullValue();
                        continue;
                    }
                    writer.beginObject();
                    HistoryJson.fields(writer, new JSONObject().put("text", branch.text()).put("createdAt", branch.createdAt())
                            .put("media", writeMedia(branch.media())));
                    writer.name("following");
                    writeLine(writer, branch.following());
                    writer.endObject();
                }
                writer.endArray();
            }
            writer.endObject();
        }
        writer.endArray();
    }

    static Session readRecord(JsonReader reader) throws IOException, JSONException {
        JSONObject header = new JSONObject();
        List<Message> line = null;
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (field.equals("messages")) line = readLine(reader, 0);
            else header.put(field, HistoryJson.read(reader, 0));
        }
        reader.endObject();
        if (line == null) throw new JSONException("Missing history messages");
        Session session = sessionHeader(header);
        session.messages.addAll(line);
        return session;
    }

    private static List<Message> readLine(JsonReader reader, int depth) throws IOException, JSONException {
        if (depth > 128) throw new JSONException("Chat history branches nested too deeply");
        List<Message> line = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            JSONObject fields = new JSONObject();
            List<List<Message>> tails = new ArrayList<>();
            List<JSONObject> branchFields = new ArrayList<>();
            List<List<Message>> followups = new ArrayList<>();
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                switch (field) {
                    case "replyBranches" -> {
                        reader.beginArray();
                        while (reader.hasNext()) {
                            if (consumeNull(reader)) tails.add(null);
                            else tails.add(readLine(reader, depth + 1));
                        }
                        reader.endArray();
                    }
                    case "branches" -> {
                        reader.beginArray();
                        while (reader.hasNext()) {
                            JSONObject branch = null;
                            List<Message> following = null;
                            if (!consumeNull(reader)) {
                                branch = new JSONObject();
                                reader.beginObject();
                                while (reader.hasNext()) {
                                    String key = reader.nextName();
                                    if (key.equals("following")) following = readLine(reader, depth + 1);
                                    else branch.put(key, HistoryJson.read(reader, 0));
                                }
                                reader.endObject();
                            }
                            branchFields.add(branch);
                            followups.add(following);
                        }
                        reader.endArray();
                    }
                    default -> fields.put(field, HistoryJson.read(reader, 0));
                }
            }
            reader.endObject();
            Message item = messageFields(fields);
            for (int i = 0; i < Math.min(item.versions.size(), tails.size()); i++) {
                if (i != item.versionIndex && tails.get(i) != null) item.replyBranches.put(i, tails.get(i));
            }
            for (int i = 0; i < branchFields.size(); i++) {
                JSONObject branch = branchFields.get(i);
                item.branches.add(branch == null ? null : new UserBranch(branch.getString("text"), branch.optLong("createdAt"),
                        branch.has("media") ? readMedia(branch.optJSONArray("media")) : new ArrayList<>(item.media),
                        followups.get(i) == null ? Collections.emptyList() : followups.get(i)));
            }
            setActiveBranch(item, fields.optInt("branchIndex", -1));
            line.add(item);
        }
        reader.endArray();
        return line;
    }

    private static boolean consumeNull(JsonReader reader) throws IOException {
        if (reader.peek() != android.util.JsonToken.NULL) return false;
        reader.nextNull();
        return true;
    }

    void discardSessionMedia(Session session) {
        discardMedia(mediaReferences(session));
    }

    static List<Media> mediaReferences(Session session) {
        if (session.isDeferred()) return session.deferredMedia;
        Set<Media> files = new java.util.LinkedHashSet<>();
        visitSessionMedia(session, batch -> {
            for (Media item : batch) {
                if (!item.imageFile().isEmpty() || !item.documentFile().isEmpty()) {
                    files.add(new Media("", "", 0, item.imageFile(), item.documentFile(), item.isImage()));
                }
            }
        });
        return new ArrayList<>(files);
    }

    private static void visitSessionMedia(Session session, Consumer<List<Media>> visit) {
        List<Message> remaining = new ArrayList<>(session.messages);
        while (!remaining.isEmpty()) {
            Message message = remaining.remove(remaining.size() - 1);
            visit.accept(message.media);
            for (List<Message> branch : message.replyBranches.values()) remaining.addAll(branch);
            for (UserBranch branch : message.branches) {
                if (branch == null) continue;
                visit.accept(branch.media());
                remaining.addAll(branch.following());
            }
        }
    }

    void discardMedia(List<Media> media) {
        images.discard(media);
        documents.discard(media);
    }
}
