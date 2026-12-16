package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import static studio.deepsink.study.ReplySources.field;

final class HistoryArchiveTools {
    private HistoryArchiveTools() {}

    static boolean read(JSONObject fragment, JSONArray groups, String recentReasoning) throws JSONException {
        JSONArray calls = new JSONArray();
        String id = "archive-" + groups.length();
        switch (fragment.optString("type")) {
            case "TOOL_SEARCH" -> {
                JSONArray queries = fragment.optJSONArray("queries");
                JSONArray results = fragment.optJSONArray("results");
                calls.put(call(id, "search", fragment).put("action", new JSONObject().put("type", "search")
                        .put("queries", queries == null ? new JSONArray() : queries))
                        .put("sources", results == null ? new JSONArray() : results));
            }
            case "TOOL_OPEN" -> {
                JSONObject page = fragment.optJSONObject("result");
                if (page == null) page = fragment;
                String url = field(page, "url");
                JSONObject call = call(id, "open_page", fragment).put("kind", "deep_open");
                if (ReplySources.isWebUrl(url)) call.put("page", page);
                calls.put(call);
            }
            case "TOOL_FIND" -> calls.put(call(id, "find_in_page", fragment).put("kind", "deep_find")
                    .put("action", new JSONObject().put("type", "find_in_page").put("pattern", field(fragment, "pattern"))));
            case "READ_LINK" -> {
                JSONArray results = fragment.optJSONArray("results");
                if (results != null) for (int i = 0; i < results.length(); i++) {
                    JSONObject result = results.optJSONObject(i);
                    if (result == null || field(result, "signature").isEmpty()) continue;
                    JSONObject call = call(id + "-" + i, "read_link", fragment).put("signature", field(result, "signature"));
                    if (ReplySources.isWebUrl(field(result, "url"))) call.put("page", result);
                    calls.put(call);
                }
            }
            default -> { return false; }
        }
        if (calls.length() == 0) return false;
        JSONObject group = new JSONObject().put("calls", calls).put("archive_display_only", true);
        if (!recentReasoning.isEmpty()) group.put("reasoning_content", recentReasoning);
        groups.put(group);
        return true;
    }

    private static JSONObject call(String id, String action, JSONObject fragment) throws JSONException {
        return new JSONObject().put("id", id).put("kind", action)
                .put("action", new JSONObject().put("type", action))
                .put("status", switch (fragment.optString("status")) {
                    case "FAILED" -> "failed";
                    case "WIP" -> "";
                    case "NO_RESULT" -> "no_result";
                    default -> "finished";
                });
    }

    private static void thought(JSONArray parts, String text, long duration) throws JSONException {
        if (!text.isEmpty()) parts.put(new JSONObject().put("type","THINK").put("content",text)
                .put("elapsed_secs",duration > 0 ? duration/1000d : JSONObject.NULL));
    }

    static boolean write(String saved, JSONArray fragments, String reasoning, long millis) throws JSONException {
        boolean searched = false;
        JSONArray groups = ReplySources.array(saved);
        int cursor = 0;
        if (groups.length() == 0 || groups.optJSONObject(0) == null || !groups.optJSONObject(0).optBoolean("archive_display_only")) {
            thought(fragments,reasoning,millis);
            cursor = reasoning.length();
        }
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            JSONArray calls = group == null ? null : group.optJSONArray("calls");
            if (calls == null) continue;
            String piece = group.optString("reasoning_content","");
            if (!piece.isEmpty() && reasoning.startsWith(piece,cursor)) {
                thought(fragments,piece,cursor == 0 ? millis : 0);
                cursor += piece.length();
            }
            for (int n = 0; n < calls.length(); n++) {
                JSONObject call = calls.optJSONObject(n);
                if (call == null) continue;
                JSONObject action = call.optJSONObject("action");
                JSONObject page = call.optJSONObject("page");
                String status = switch (field(call, "status")) {
                    case "failed" -> "FAILED";
                    case "" -> "WIP";
                    default -> "FINISHED";
                };
                switch (field(action, "type")) {
                    case "search" -> {
                        JSONArray queries = action.optJSONArray("queries");
                        JSONArray results = new JSONArray();
                        JSONArray sources = call.optJSONArray("sources");
                        if (sources != null) for (int j = 0; j < sources.length(); j++) {
                            JSONObject source = sources.optJSONObject(j);
                            String url = field(source, "url");
                            if (ReplySources.isWebUrl(url)) results.put(new JSONObject().put("url", url)
                                    .put("title", field(source, "title")).put("snippet", field(source, "snippet"))
                                    .put("published_at", date(source)).put("site_name", nullable(field(source, "site_name")))
                                    .put("site_icon", nullable(field(source, "site_icon"))));
                        }
                        fragments.put(new JSONObject().put("type", "TOOL_SEARCH").put("status", status)
                                .put("queries", queries == null ? new JSONArray() : queries).put("results", results));
                        searched = true;
                    }
                    case "open_page" -> fragments.put(new JSONObject().put("type", "TOOL_OPEN").put("status", status)
                            .put("url", nullable(field(page, "url"))).put("title", nullable(field(page, "title")))
                            .put("snippet", nullable(field(page, "snippet"))).put("published_at", date(page))
                            .put("site_name", nullable(field(page, "site_name"))));
                    case "find_in_page" -> fragments.put(new JSONObject().put("type", "TOOL_FIND")
                            .put("status", field(call, "status").equals("no_result") ? "NO_RESULT" : status)
                            .put("pattern", field(action, "pattern")));
                    case "read_link" -> {
                        String signature = field(call, "signature");
                        if (signature.isEmpty()) continue;
                        JSONObject result = new JSONObject().put("signature", signature)
                                .put("title", nullable(field(page, "title")));
                        String url = field(page, "url");
                        if (ReplySources.isWebUrl(url)) result.put("url", url);
                        fragments.put(new JSONObject().put("type", "READ_LINK").put("results", new JSONArray().put(result)));
                    }
                    default -> { }
                }
            }
        }
        if (cursor < reasoning.length()) thought(fragments,reasoning.substring(cursor),cursor == 0 ? millis : 0);
        return searched;
    }

    private static Object date(JSONObject source) {
        String date = field(source, "published_at");
        try {
            if (date.length() == 10) date += "T00:00:00Z";
            return HistoryArchiveSession.iso(HistoryArchiveSession.millis(date));
        } catch (JSONException unavailable) {
            return JSONObject.NULL;
        }
    }

    private static Object nullable(String value) { return value.isEmpty() ? JSONObject.NULL : value; }
}
