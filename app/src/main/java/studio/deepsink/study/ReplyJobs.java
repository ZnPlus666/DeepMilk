package studio.deepsink.study;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import org.json.JSONObject;

// The application store owns streams. A page observes only the conversation on screen.
final class ReplyJobs {
    private final Context app;
    private final ChatStore store;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HashMap<ChatStore.Session, Job> running = new HashMap<>();
    private WeakReference<ChatPage> observer = new WeakReference<>(null);

    ReplyJobs(Context app, ChatStore store) {
        this.app = app;
        this.store = store;
    }

    void observe(ChatPage page) { observer = new WeakReference<>(page); }
    void detach(ChatPage page) { if (observer.get() == page) observer.clear(); }
    Job get(ChatStore.Session session) { return running.get(session); }
    boolean busy() { return !running.isEmpty(); }

    void attachmentReady(AttachmentPanel.Item item) {
        ChatPage page = observer.get();
        if (page != null) page.attachmentPrepared(item);
    }

    void checkpoint() {
        for (Job job : running.values()) {
            if (job.route != null) job.route.checkpoint();
            store.writeSession(job.session, ignored -> {});
        }
    }

    void start(ChatStore.Session session, ChatStore.Message prompt, ChatStore.Message answer,
               boolean regenerate, boolean resume, boolean learn, String instructions,
               ProfileStore.Credentials credentials, ContextCompaction.Input history,
               List<DeepSeekClient.Turn> conversation, DeepSeekClient.Options options) {
        Job job = new Job(session, prompt, answer, regenerate, resume, learn, instructions, credentials, options);
        running.put(session, job);
        if (running.size() == 1) ReplyService.begin(app);
        job.request = DeepSeekClient.start(credentials, history, conversation, store.images, store.documents, options, job);
    }

    final class Job implements DeepSeekClient.Listener {
        final ChatStore.Session session;
        final ChatStore.Message prompt;
        ChatStore.Message answer;
        Route route;
        final boolean regenerate, resume, learn;
        final String instructions, oldCitations;
        final int citationOffset;
        final ProfileStore.Credentials credentials;
        final DeepSeekClient.Options options;
        private DeepSeekClient.Request request;
        private long started, before;
        private boolean reasoningDone;

        Job(ChatStore.Session session, ChatStore.Message prompt, ChatStore.Message answer,
            boolean regenerate, boolean resume, boolean learn, String instructions,
            ProfileStore.Credentials credentials, DeepSeekClient.Options options) {
            this.session = session;
            this.prompt = prompt;
            this.answer = answer;
            this.regenerate = regenerate;
            this.resume = resume;
            this.learn = learn;
            this.instructions = instructions;
            this.credentials = credentials;
            this.options = options;
            oldCitations = answer.citations;
            citationOffset = answer.text.codePointCount(0, answer.text.length());
            before = answer.thinkingMillis;
        }

        void navigate(Runnable select) {
            if (route == null) route = new Route(session,answer,regenerate);
            answer = route.navigate(select);
        }

        Result finishMessage(boolean interrupted) {
            return route == null ? settle(session,answer,regenerate,resume,interrupted)
                    : route.finish(interrupted);
        }

        private boolean active() { return running.get(session) == this; }
        private void finishThinking() {
            if (started != 0) answer.thinkingMillis = before + SystemClock.elapsedRealtime() - started;
            started = 0;
            reasoningDone = true;
        }

        @Override public void onReasoning(String text) {
            ui.post(() -> {
                if (!active()) return;
                if (!reasoningDone) {
                    if (started == 0) started = SystemClock.elapsedRealtime();
                    answer.thinkingMillis = before + SystemClock.elapsedRealtime() - started;
                }
                answer.reasoning += text;
                ChatPage page = observer.get();
                if (page != null) page.updateStream(answer, text, null);
            });
        }

        @Override public void onWebEvent(JSONObject event) {
            ui.post(() -> {
                if (!active()) return;
                if ("step_reasoning_done".equals(event.optString("type"))) finishThinking();
                ChatPage page = observer.get();
                if (page != null) page.updateStream(answer, null, event);
            });
        }

        @Override public void onText(String text, boolean thinking) {
            if (text.isEmpty()) return;
            ui.post(() -> {
                if (!active()) return;
                finishThinking();
                answer.text += text;
                ChatPage page = observer.get();
                if (page != null) page.updateStream(answer, null, null);
            });
        }

        @Override public void onUsage(ReplyUsage usage) {
            ui.post(() -> { if (active()) answer.usage = usage; });
        }

        @Override public void onMetadata(String title, String citations, String calls) {
            ui.post(() -> {
                if (!active()) return;
                if (!citations.isEmpty()) answer.citations = ReplySources.merge(oldCitations, citations, citationOffset);
                if (!calls.isEmpty()) answer.toolCalls = calls;
                if (request != null && request.titleRequested() && session.customTitle.isEmpty() && session.generatedTitle.isEmpty()) {
                    String clean = title.replaceAll("\\s+", " ").trim();
                    int end = clean.offsetByCodePoints(0, Math.min(80, clean.codePointCount(0, clean.length())));
                    if (end > 0) {
                        session.generatedTitle = clean.substring(0, end);
                        ChatPage page = observer.get();
                        if (page != null) page.streamHistoryChanged(session);
                    }
                }
            });
        }

        @Override public void onFinished(String error) {
            ui.post(() -> {
                if (!active()) return;
                request = null;
                answer.replyError = error == null ? "" : error;
                ChatPage page = observer.get();
                if (page == null || !page.streamFinished(this, error)) finishDetached(error != null);
                if (error == null && !answer.text.isEmpty() && session.messages.contains(answer)
                        && credentials.sameAccount(ProfileStore.credentials(store.preferences))) {
                    if (learn) store.learnSessionMemory(session, prompt, answer, credentials);
                    store.compactContext(session, credentials, instructions, true, null);
                }
            });
        }

        void remove() {
            if (!active()) return;
            running.remove(session);
            finishThinking();
            if (request != null) request.cancel();
            if (running.isEmpty()) ReplyService.end(app);
        }

        void finishDetached(boolean interrupted) {
            if (!active()) return;
            remove();
            finishMessage(interrupted);
            store.save(session, saved -> {
                ChatPage page = observer.get();
                if (page != null) page.streamHistoryChanged(session);
            });
        }
    }

    // Session.switchReply reuses the same Message for all versions. Keep a
    // separate stream destination only while a different version is visible.
    // An ancestor switch just moves the existing row into its parent's tail.
    static final class Route {
        final ChatStore.Session session;
        final ChatStore.Message row;
        final int live, previous;
        final boolean regenerate;
        private ChatStore.Message output;

        Route(ChatStore.Session session, ChatStore.Message row, boolean regenerate) {
            this.session = session;
            this.row = output = row;
            this.regenerate = regenerate;
            previous = row.versionIndex;
            if (regenerate) session.addReplyVersion(row);
            live = row.versions.isEmpty() ? -1 : row.versionIndex;
        }

        void checkpoint() {
            if (live >= 0) row.versions.set(live,output.snapshot());
        }

        ChatStore.Message navigate(Runnable select) {
            checkpoint();
            select.run();
            if (live < 0) return row;
            if (row.versionIndex == live) {
                output = row;
                row.pending = true;
                row.stopped = false;
            } else {
                row.pending = false;
                if (output == row) {
                    output = new ChatStore.Message(false,"");
                    output.restore(row.versions.get(live));
                    output.pending = true;
                    output.stopped = false;
                }
            }
            return output;
        }

        Result finish(boolean interrupted) {
            settle(session,output,false,false,interrupted);
            if (regenerate && output.text.isEmpty() && !output.replyError.isEmpty()) {
                if (row.versionIndex != live || session.messages.contains(row)) {
                    boolean restore = row.versionIndex == live;
                    boolean tail = restore && session.switchReply(row,previous);
                    row.versions.remove(live);
                    return new Result(restore,tail);
                }
            }
            checkpoint();
            return new Result(false,false);
        }
    }

    record Result(boolean restoredVersion, boolean detachedTail) {}

    static Result settle(ChatStore.Session session, ChatStore.Message response,
                         boolean generatingVersion, boolean resumingVersion, boolean interrupted) {
        response.pending = false;
        response.stopped = interrupted;
        boolean restoredVersion = false;
        boolean detachedTail = false;
        if (!interrupted) response.continuation = "";
        if (generatingVersion) {
            boolean manuallyStopped = interrupted && response.replyError.isEmpty();
            if (!response.text.isEmpty() || manuallyStopped) {
                detachedTail = session.addReplyVersion(response);
            } else if (!response.versions.isEmpty()) {
                response.selectVersion(response.versionIndex);
                restoredVersion = true;
            }
        }
        if (resumingVersion) response.updateVersion();
        return new Result(restoredVersion, detachedTail);
    }
}
