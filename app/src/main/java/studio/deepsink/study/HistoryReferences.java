package studio.deepsink.study;

import java.util.*;
import java.util.regex.*;
import org.json.*;

final class HistoryReferences {
    private static final Pattern MARKER = Pattern.compile("\\[reference:(\\d{1,9})\\]");
    final JSONArray annotations = new JSONArray();
    private final Map<String,JSONObject> tools = new HashMap<>();

    HistoryReferences(JSONArray parts) {
        for (int n=0; n<parts.length(); n++) {
            JSONObject f = parts.optJSONObject(n);
            if (f != null && !f.isNull("id") && f.optString("type").startsWith("TOOL_"))
                tools.put(f.optString("id"),f);
        }
    }

    void append(StringBuilder text, String body, JSONArray refs) throws JSONException {
        if (refs == null || refs.length()==0) { text.append(body); return; }
        Matcher marker = MARKER.matcher(body);
        int previous = 0, offset = text.codePointCount(0,text.length());
        while (marker.find()) {
            JSONObject ref = refs.optJSONObject(Integer.parseInt(marker.group(1)));
            if (ref == null) continue;
            JSONObject tool = tools.get(ref.optString("id"));
            if (tool == null || !tool.optString("type").equals(ref.optString("type"))) continue;
            int end = offset + body.codePointCount(previous,marker.start());
            int before = annotations.length();
            if ("TOOL_OPEN".equals(ref.optString("type"))) {
                cite(tool.optJSONObject("result") == null ? tool : tool.optJSONObject("result"),end);
            } else if ("TOOL_SEARCH".equals(ref.optString("type"))) {
                JSONArray urls = ref.optJSONArray("urls"), pages = tool.optJSONArray("results");
                if (pages != null && urls != null) for (int i=0;i<urls.length();i++) {
                    for (int j=0;j<pages.length();j++) {
                        JSONObject page = pages.optJSONObject(j);
                        if (page != null && urls.optString(i).equals(page.optString("url"))) {
                            cite(page,end);
                            break;
                        }
                    }
                }
            }
            if (before == annotations.length()) continue;
            text.append(body,previous,marker.start());
            previous = marker.end();
            offset = end;
        }
        text.append(body,previous,body.length());
    }

    private void cite(JSONObject page,int offset) throws JSONException {
        if (!ReplySources.isWebUrl(page.optString("url"))) return;
        JSONObject citation = new JSONObject().put("start_index",offset).put("end_index",offset);
        for (String key : new String[]{"url","title","site_name","snippet","published_at","site_icon"})
            if (!page.isNull(key)) citation.put(key,page.opt(key));
        annotations.put(new JSONObject().put("type","url_citation").put("url_citation",citation));
    }
}
