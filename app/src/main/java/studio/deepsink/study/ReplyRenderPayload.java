package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts saved reply content to the existing offline renderer wire format. */
final class ReplyRenderPayload {
    private static final Pattern SOURCE_MARK = Pattern.compile("\\[[^\\]\\n]+\\]\\(deepsink-source:([0-9,]+)\\)");

    static JSONArray sources(List<ReplySources.Source> sources) throws JSONException {
        JSONArray rows = new JSONArray();
        for (ReplySources.Source source : sources) {
            rows.put(new JSONObject().put("index", source.number()).put("url", source.url())
                    .put("title", source.title()).put("siteName", source.site())
                    .put("snippet", source.snippet()).put("publishedAt", source.date())
                    .put("siteIcon", ""));
        }
        return rows;
    }

    static String citationMarkup(String text) {
        if (!text.contains("deepsink-source:")) return text;
        Matcher matcher = SOURCE_MARK.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            StringBuilder group = new StringBuilder();
            for (String number : matcher.group(1).split(",")) group.append("[citation:").append(number).append(']');
            matcher.appendReplacement(result, Matcher.quoteReplacement(group.toString()));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private ReplyRenderPayload() {}
}
