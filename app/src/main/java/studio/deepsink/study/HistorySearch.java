package studio.deepsink.study;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HistorySearch {
    private static final int PREVIEW_LENGTH = 34;
    private static final int LEADING_CONTEXT = 6;
    private static final int SHORT_PREVIEW = 14;
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    private final Pattern keyword;
    private final Pattern rawKeyword;

    record Range(int start, int end) {}
    record Fragment(String text, List<Range> matches) {}
    record MessageMatch(Fragment preview, Target target, long timestamp) {}
    record Result(Fragment title, List<MessageMatch> messages) {}
    private record Choice(Choice parent, int offset, int version, boolean user) {}
    private record Line(List<ChatStore.Message> messages, Choice parent) {}
    private record ResolvedChoice(ChatStore.Message message, int version) {
        boolean selected() { return version == (message.fromUser ? message.branchIndex : message.versionIndex); }
    }

    // Offsets run from the previous choice, or from the start of the chosen alternate tail.
    // Search results keep only their address, so they never hold a parsed conversation in memory.
    record Target(Choice path, int offset, long createdAt) {
        Navigation locate(ChatStore.Session session) {
            ArrayDeque<Choice> ordered = new ArrayDeque<>();
            for (Choice part = path; part != null; part = part.parent()) ordered.addFirst(part);
            ArrayList<ResolvedChoice> resolved = new ArrayList<>(ordered.size());
            List<ChatStore.Message> line = session.messages;
            int start = 0;
            for (Choice choice : ordered) {
                int index = start + choice.offset();
                if (index < 0 || index >= line.size()) return null;
                ChatStore.Message ancestor = line.get(index);
                if (ancestor.fromUser != choice.user()) return null;
                int count = ancestor.fromUser ? ancestor.branches.size() : ancestor.versions.size();
                if (choice.version() < 0 || choice.version() >= count) return null;
                ResolvedChoice decision = new ResolvedChoice(ancestor, choice.version());
                resolved.add(decision);
                if (choice == ordered.peekLast() && offset == -1) {
                    long stamp = decision.selected() ? ancestor.createdAt : versionTime(ancestor, choice.version());
                    boolean savedDuringRegeneration = ancestor.pending && !ancestor.fromUser
                            && versionTime(ancestor,choice.version()) == createdAt;
                    return stamp == createdAt || savedDuringRegeneration ? new Navigation(resolved, ancestor) : null;
                }
                if (decision.selected()) {
                    start = index + 1;
                } else {
                    line = tail(ancestor, choice.version());
                    start = 0;
                }
            }
            int index = start + offset;
            if (offset < 0 || index >= line.size()) return null;
            ChatStore.Message message = line.get(index);
            return message.createdAt == createdAt ? new Navigation(resolved, message) : null;
        }
    }

    static final class Navigation {
        private final List<ResolvedChoice> path;
        private final ChatStore.Message message;

        private Navigation(List<ResolvedChoice> path, ChatStore.Message message) {
            this.path = path;
            this.message = message;
        }

        ChatStore.Message message() { return message; }

        boolean changesBranch() {
            for (ResolvedChoice choice : path) if (!choice.selected()) return true;
            return false;
        }

        boolean includes(ChatStore.Message message) {
            if (this.message == message) return true;
            for (ResolvedChoice choice : path) if (choice.message() == message) return true;
            return false;
        }

        void activate(ChatStore.Session session) {
            for (ResolvedChoice choice : path) {
                if (choice.selected()) continue;
                if (choice.message().fromUser) session.switchPrompt(choice.message(), choice.version());
                else session.switchReply(choice.message(), choice.version());
            }
        }
    }

    static HistorySearch forQuery(String value) {
        String query = singleLine(value);
        return query.isEmpty() ? null : new HistorySearch(query);
    }

    private HistorySearch(String query) {
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        keyword = Pattern.compile(Pattern.quote(query), flags);
        if (query.indexOf(' ') < 0) rawKeyword = keyword;
        else if (query.length() > 256) rawKeyword = null; // Avoid deep regex chains on pasted paragraphs.
        else {
            var words = new java.util.StringJoiner(WHITESPACE.pattern() + "+");
            for (String word : query.split(" ")) words.add(Pattern.quote(word));
            rawKeyword = Pattern.compile(words.toString(), flags);
        }
    }

    Result find(ChatStore.Session session, String title, long updatedAt) {
        String name = singleLine(title);
        Matcher titleMatch = keyword.matcher(name);
        Fragment label = titleMatch.find() ? fragment(name, titleMatch.start(), titleMatch.end())
                : new Fragment(name, Collections.emptyList());
        List<MessageMatch> hits = new ArrayList<>();
        ArrayDeque<Line> pending = new ArrayDeque<>();
        if (session != null) pending.add(new Line(session.messages, null));
        while (!pending.isEmpty()) {
            Line line = pending.removeFirst();
            Choice path = line.parent();
            int start = 0;
            for (int i = 0; i < line.messages().size(); i++) {
                if (Thread.currentThread().isInterrupted()) return null;
                ChatStore.Message message = line.messages().get(i);
                int count = message.fromUser ? message.branches.size() : message.versions.size();
                int selected = message.fromUser ? message.branchIndex : message.versionIndex;
                int offset = i - start;
                if (count == 0) {
                    collect(hits, message.text, message.reasoning, path, offset, message.createdAt, updatedAt);
                    continue;
                }
                Choice active = new Choice(path, offset, selected, message.fromUser);
                collect(hits, message.text, message.reasoning, active, -1, message.createdAt, updatedAt);
                for (int version = 0; version < count; version++) {
                    if (version == selected) continue;
                    Choice alternate = new Choice(path, offset, version, message.fromUser);
                    if (message.fromUser) {
                        ChatStore.UserBranch branch = message.branches.get(version);
                        if (branch == null) continue;
                        collect(hits, branch.text(), "", alternate, -1, branch.createdAt(), updatedAt);
                    } else {
                        ChatStore.ReplyVersion reply = message.versions.get(version);
                        collect(hits, reply.text(), reply.reasoning(), alternate, -1, reply.createdAt(), updatedAt);
                    }
                    List<ChatStore.Message> following = tail(message, version);
                    if (!following.isEmpty()) pending.add(new Line(following, alternate));
                }
                path = active;
                start = i + 1;
            }
        }
        hits.sort(Comparator.comparingLong(MessageMatch::timestamp).reversed());
        return label.matches().isEmpty() && hits.isEmpty() ? null : new Result(label, hits);
    }

    private void collect(List<MessageMatch> hits, String text, String reasoning, Choice path, int offset,
                         long stamp, long updatedAt) {
        int before = hits.size();
        collectText(hits, text, path, offset, stamp, updatedAt);
        if (before == hits.size() && !reasoning.isEmpty())
            collectText(hits, reasoning, path, offset, stamp, updatedAt);
    }

    private void collectText(List<MessageMatch> hits, String text, Choice path, int offset, long stamp, long updatedAt) {
        if (text.isEmpty()) return;
        Matcher raw = rawKeyword == null ? null : rawKeyword.matcher(text);
        if (raw != null && !raw.find()) return;
        // Normalize a window around the first hit. Expand only when whitespace
        // collapses too much context. Long pasted queries use the full text.
        int radius = 2 * PREVIEW_LENGTH;
        while (true) {
            int lo = raw == null ? 0 : Math.max(0, raw.start() - radius);
            int hi = raw == null ? text.length() : raw.end() + Math.min(radius, text.length() - raw.end());
            String content = singleLine(text.substring(lo, hi));
            Matcher match = keyword.matcher(content);
            if (!match.find()) {
                if (lo == 0 && hi == text.length()) return;
            } else if ((lo == 0 || match.start() > 2 * SHORT_PREVIEW)
                    && (hi == text.length() || content.length() - match.end() > 2 * PREVIEW_LENGTH)) {
                hits.add(new MessageMatch(fragment(content, match.start(), match.end()),
                        new Target(path, offset, stamp), stamp > 0 ? stamp : updatedAt));
                return;
            }
            radius = radius > text.length() / 2 ? text.length() : radius * 2;
        }
    }

    private static long versionTime(ChatStore.Message message, int index) {
        if (!message.fromUser) return message.versions.get(index).createdAt();
        ChatStore.UserBranch branch = message.branches.get(index);
        return branch == null ? Long.MIN_VALUE : branch.createdAt();
    }

    private static List<ChatStore.Message> tail(ChatStore.Message message, int index) {
        if (!message.fromUser) return message.replyBranches.getOrDefault(index, Collections.emptyList());
        ChatStore.UserBranch branch = message.branches.get(index);
        return branch == null ? Collections.emptyList() : branch.following();
    }

    private Fragment fragment(String text, int matchStart, int matchEnd) {
        int count = text.codePointCount(0, text.length());
        int first = text.codePointCount(0, matchStart);
        int matchLength = text.codePointCount(matchStart, matchEnd);
        int startPoint = count <= SHORT_PREVIEW ? 0 : Math.max(0, first - LEADING_CONTEXT);
        int lastPoint = Math.min(count, Math.max(startPoint + PREVIEW_LENGTH, first + matchLength));
        int start = text.offsetByCodePoints(0, startPoint);
        int end = text.offsetByCodePoints(0, lastPoint);
        String excerpt = (start == 0 ? "" : "…") + text.substring(start, end) + (end == text.length() ? "" : "…");
        Matcher matches = keyword.matcher(excerpt);
        List<Range> ranges = new ArrayList<>();
        while (matches.find()) ranges.add(new Range(matches.start(), matches.end()));
        return new Fragment(excerpt, ranges);
    }

    private static String singleLine(String value) {
        return WHITESPACE.matcher(value).replaceAll(" ").trim();
    }

    static String timeLabel(long timestamp, Calendar now) {
        if (timestamp <= 0) return "";
        Calendar date = (Calendar) now.clone();
        date.setTimeInMillis(timestamp);
        if (sameDay(date, now)) return String.format(Locale.ROOT, "%02d:%02d",
                date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE));
        Calendar yesterday = (Calendar) now.clone();
        yesterday.add(Calendar.DATE, -1);
        if (sameDay(date, yesterday)) return AppLanguage.text("昨天");
        return (date.get(Calendar.MONTH) + 1) + AppLanguage.text("月") + date.get(Calendar.DAY_OF_MONTH) + AppLanguage.text("日");
    }

    private static boolean sameDay(Calendar left, Calendar right) {
        return left.get(Calendar.YEAR) == right.get(Calendar.YEAR) && left.get(Calendar.DAY_OF_YEAR) == right.get(Calendar.DAY_OF_YEAR);
    }
}
