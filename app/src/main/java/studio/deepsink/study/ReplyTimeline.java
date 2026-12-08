package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static studio.deepsink.study.ReplySources.field;

final class ReplyTimeline {
    final List<Step> steps = new ArrayList<>();
    private final Map<String, Step> byId = new LinkedHashMap<>();

    static final class Step {
        final String action;
        final String kind;
        final StringBuilder thought = new StringBuilder();
        final Map<String, JSONObject> calls = new LinkedHashMap<>();

        Step(String action, String kind) { this.action = action; this.kind = kind; }
        boolean isThinking() { return action.equals("thinking"); }
        boolean isDeep() { return kind.startsWith("deep_"); }
        boolean isPending() { return calls.values().stream().anyMatch(call -> field(call, "status").isEmpty()); }
        boolean allFailed() { return calls.values().stream().allMatch(call -> field(call, "status").equals("failed")); }
        List<ReplySources.Source> sources() {
            ReplySources sources = new ReplySources("", "");
            for (JSONObject call : calls.values()) sources.collect(call);
            return sources.list();
        }
    }

    void clear() { steps.clear(); byId.clear(); }

    Step last() { return steps.isEmpty() ? null : steps.get(steps.size() - 1); }

    List<ReplySources.Source> browsedSources(Step browsing) {
        List<ReplySources.Source> pages = browsing.sources();
        if (pages.isEmpty()) return pages;
        ReplySources search = new ReplySources("", "");
        for (Step step : steps) {
            if (step.action.equals("search")) step.calls.values().forEach(search::collect);
        }
        for (int i = 0; i < pages.size(); i++) {
            ReplySources.Source page = pages.get(i);
            ReplySources.Source known = search.byUrl(page.url());
            if (known != null) {
                String title = page.title().equals(page.url()) ? known.title() : page.title();
                String date = page.date().isEmpty() ? known.date() : page.date();
                String snippet = page.snippet().isEmpty() ? known.snippet() : page.snippet();
                String icon = page.iconUrl().isEmpty() ? known.iconUrl() : page.iconUrl();
                pages.set(i, new ReplySources.Source(title, page.url(), known.site(), snippet, date, icon, page.number()));
            }
        }
        return pages;
    }

    Step appendThought(String text) {
        Step step = last();
        if (step == null || !step.isThinking()) {
            step = new Step("thinking", "");
            steps.add(step);
        }
        step.thought.append(text);
        return step;
    }

    Step updateCall(JSONObject call) {
        if (call == null) return null;
        String id = field(call, "id");
        if (id.isEmpty()) return null;
        Step existing = byId.get(id);
        if (existing != null) {
            existing.calls.put(id, call);
            return existing;
        }
        String action = field(call.optJSONObject("action"), "type");
        String kind = field(call, "kind");
        if (action.isEmpty()) action = kind.equals("read_link") ? "read_link" : "search";
        Step step = last();
        if (action.equals("search") && !kind.startsWith("deep_")) {
            for (Step candidate : steps) {
                if (candidate.action.equals(action) && candidate.kind.equals(kind)) {
                    step = candidate;
                    break;
                }
            }
        }
        if (step == null || !step.action.equals(action) || !step.kind.equals(kind)) {
            step = new Step(action, kind);
            steps.add(step);
        }
        step.calls.put(id, call);
        byId.put(id, step);
        return step;
    }

    void restore(String reasoning, String savedCalls) {
        clear();
        int cursor = 0;
        JSONArray groups = ReplySources.array(savedCalls);
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group == null) continue;
            String thought = group.optString("reasoning_content", "");
            if (!group.isNull("reasoning_content") && !thought.isEmpty()) {
                if (reasoning.startsWith(thought, cursor)) {
                    appendThought(thought);
                    cursor += thought.length();
                }
            }
            JSONArray calls = group.optJSONArray("calls");
            if (calls != null) for (int j = 0; j < calls.length(); j++) updateCall(calls.optJSONObject(j));
        }
        if (cursor < reasoning.length()) appendThought(reasoning.substring(cursor));
    }
}
