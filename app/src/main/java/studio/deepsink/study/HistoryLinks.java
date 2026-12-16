package studio.deepsink.study;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HistoryLinks {
    private static final Pattern LINK = Pattern.compile("(?i)https://[^\\s<>\"'，。；！？、【】（）\\[\\]()]+");
    private static final Pattern SHARE = Pattern.compile("/share/([A-Za-z0-9_-]+)/?");
    private static final Pattern BUCKET = Pattern.compile("deepseek-chat-history-exports-prod\\.obs\\.[a-z0-9-]+\\.myhuaweicloud\\.com");

    record Input(String download, List<String> shares) {}

    // Keep the raw query byte-for-byte. URLDecoder would turn '+' into a space.
    static Input parse(String pasted) {
        Matcher urls = LINK.matcher(pasted.replace("\\&","&").replace("&amp;","&"));
        String download = null;
        List<String> shares = new ArrayList<>();
        while (urls.find()) {
            String value = urls.group().replaceFirst("[.,;!]+$", "");
            URI uri;
            try { uri = URI.create(value); } catch (IllegalArgumentException bad) { return null; }
            if (uri.getHost() == null || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())) return null;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            Matcher share = SHARE.matcher(uri.getRawPath());
            if (host.equals("chat.deepseek.com") && share.matches()) {
                if (download != null) return null;
                shares.add(share.group(1));
            } else if (BUCKET.matcher(host).matches() && uri.getRawPath().endsWith(".zip")) {
                if (!shares.isEmpty() || download != null && !value.equals(download)) return null;
                download = value;
            } else return null;
        }
        return download == null && shares.isEmpty() ? null : new Input(download,shares);
    }
}
