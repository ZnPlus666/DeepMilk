package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;

final class ReplySources {
    record Source(String title, String url, String site, String snippet, String date, String iconUrl, int number) {}
    private record Mark(int offset, int number) {}
    private final LinkedHashMap<String, Source> sources = new LinkedHashMap<>();
    private final List<Mark> marks = new ArrayList<>();

    ReplySources(String citations, String toolCalls) {
        JSONArray annotations = array(citations);
        for (int i = 0; i < annotations.length(); i++) {
            JSONObject item = annotations.optJSONObject(i);
            JSONObject citation = item == null ? null : item.optJSONObject("url_citation");
            Source source = add(citation);
            int end = citation == null ? -1 : citation.optInt("end_index", -1);
            if (source != null && end >= 0) marks.add(new Mark(end, source.number()));
        }
        JSONArray steps = array(toolCalls);
        for (int i = 0; i < steps.length(); i++) {
            JSONObject step = steps.optJSONObject(i);
            JSONArray calls = step == null ? null : step.optJSONArray("calls");
            if (calls == null) continue;
            for (int j = 0; j < calls.length(); j++) {
                collect(calls.optJSONObject(j));
            }
        }
    }

    List<Source> list() { return new ArrayList<>(sources.values()); }

    Source byUrl(String url) { return sources.get(url); }

    void collect(JSONObject call) {
        if (call == null) return;
        JSONArray results = call.optJSONArray("sources");
        if (results != null) for (int i = 0; i < results.length(); i++) add(results.optJSONObject(i));
        add(call.optJSONObject("page"));
    }

    String mark(String text) {
        if (marks.isEmpty()) return text;
        StringBuilder output = new StringBuilder(text);
        int length = text.codePointCount(0, text.length());
        TreeMap<Integer, Set<Integer>> positions = new TreeMap<>(Comparator.reverseOrder());
        for (Mark mark : marks) {
            if (mark.offset() > length) continue;
            int position = text.offsetByCodePoints(0, mark.offset());
            while (position > 0 && Character.isWhitespace(text.charAt(position - 1))) position--;
            positions.computeIfAbsent(position, key -> new TreeSet<>()).add(mark.number());
        }
        for (var group : positions.entrySet()) {
            StringJoiner label = new StringJoiner("\u2009", " [", "]");
            StringJoiner target = new StringJoiner(",", "(deepsink-source:", ")");
            for (int number : group.getValue()) {
                String value = Integer.toString(number);
                label.add(value);
                target.add(value);
            }
            output.insert(group.getKey(), label.toString() + target);
        }
        return output.toString();
    }

    static String merge(String previous, String next, int offset) {
        if (offset == 0) return next;
        JSONArray combined = array(previous), additions = array(next);
        for (int i = 0; i < additions.length(); i++) {
            JSONObject item = additions.optJSONObject(i);
            JSONObject citation = item == null ? null : item.optJSONObject("url_citation");
            if (citation != null) try {
                for (String key : new String[]{"start_index", "end_index"}) {
                    if (citation.has(key)) citation.put(key, citation.getInt(key) + offset);
                }
            } catch (JSONException invalidOffset) { continue; }
            if (item != null) combined.put(item);
        }
        return combined.toString();
    }

    private Source add(JSONObject item) {
        if (item == null) return null;
        String url = field(item, "url");
        String host;
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return null;
            host = uri.getHost().replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException invalidUrl) { return null; }
        Source existing = sources.get(url);
        String title = field(item, "title");
        String site = field(item, "site_name");
        String snippet = field(item, "snippet");
        String date = field(item, "published_at");
        String icon = field(item, "site_icon");
        if (existing != null) {
            if (!existing.title().equals(url)) title = existing.title();
            if (!existing.site().equals(host) || site.isEmpty()) site = existing.site();
            if (!existing.snippet().isEmpty()) snippet = existing.snippet();
            if (!existing.date().isEmpty()) date = existing.date();
            if (!existing.iconUrl().isEmpty()) icon = existing.iconUrl();
        }
        if (date.length() >= 10 && date.charAt(4) == '-' && date.charAt(7) == '-') date = date.substring(0, 10);
        Source source = new Source(title.isEmpty() ? url : title, url, site.isEmpty() ? host : site,
                snippet, date, icon, existing == null ? sources.size() + 1 : existing.number());
        sources.put(url, source);
        return source;
    }

    static String field(JSONObject item, String key) {
        return item == null || item.isNull(key) ? "" : item.optString(key).trim();
    }

    static boolean isWebUrl(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException invalidUrl) {
            return false;
        }
    }

    static JSONArray array(String json) {
        try { return json.isEmpty() ? new JSONArray() : new JSONArray(json); }
        catch (JSONException invalid) { return new JSONArray(); }
    }
}
