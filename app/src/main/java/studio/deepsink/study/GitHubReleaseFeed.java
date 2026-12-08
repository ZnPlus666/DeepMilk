package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Release selection is independent of Android so version and channel rules can be verified. */
final class GitHubReleaseFeed {
    static final String REPOSITORY = "ZnPlus666/DeepMilk";
    static final URI ENDPOINT = URI.create("https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=100");
    private static final String REPOSITORY_URL = "https://github.com/" + REPOSITORY;
    private static final Pattern APK = Pattern.compile("^DeepMilk(?:-GitHub)?-(.+)-code([1-9][0-9]*)\\.apk$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION = Pattern.compile("[vV]?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:\\.(0|[1-9][0-9]*))?"
            + "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    private static final Pattern RELEASE_METADATA = Pattern.compile(
            "^(?:版本(?:代码|号|名称)?|发布日期|发布时间|日期|version(?:[ \t]*(?:code|name))?|release[ \t]*date|date)[ \t]*[:：]",
            Pattern.CASE_INSENSITIVE);

    record Release(int code, String name, String notes, URI download) {}

    static Release find(JSONArray releases, int installedCode, String installedName) {
        Version installed = Version.parse(installedName);
        if (installed == null) throw new IllegalArgumentException("Invalid installed version");
        Release selected = null;
        Version selectedVersion = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject item = releases.optJSONObject(i);
            if (item == null || item.optBoolean("draft", false)) continue;
            String tag = item.optString("tag_name", "");
            Version version = Version.parse(tag);
            if (version == null || version.preview() || item.optBoolean("prerelease", false)
                    || version.compareTo(installed) <= 0) continue;
            JSONArray assets = item.optJSONArray("assets");
            if (assets == null) continue;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.optJSONObject(j);
                if (asset == null || !"uploaded".equals(asset.optString("state", "")) || asset.optLong("size", 0) <= 0) continue;
                String filename = asset.optString("name", "");
                Matcher match = APK.matcher(filename);
                if (!match.matches()) continue;
                Version assetVersion = Version.parse(match.group(1));
                if (assetVersion == null || assetVersion.compareTo(version) != 0) continue;
                int code;
                try { code = Integer.parseInt(match.group(2)); }
                catch (NumberFormatException invalid) { continue; }
                if (code <= installedCode || selected != null && code < selected.code()) continue;
                if (selected != null && code == selected.code() && version.compareTo(selectedVersion) <= 0) continue;
                String download = REPOSITORY_URL + "/releases/download/" + encode(tag) + "/" + encode(filename);
                if (!download.equals(asset.optString("browser_download_url", ""))) continue;
                String notes = item.opt("body") instanceof String text ? updateNotes(text) : "";
                selected = new Release(code, tag, notes, URI.create(download));
                selectedVersion = version;
            }
        }
        return selected;
    }

    /** Keep top-level release bullets; prose, metadata and fenced examples stay out of the dialog. */
    static String updateNotes(String body) {
        if (body == null || body.isEmpty()) return "";
        StringBuilder notes = new StringBuilder();
        char fence = 0;
        int fenceLength = 0;
        for (String line : body.split("\r\n|\n|\r")) {
            String stripped = line.trim();
            char first = stripped.isEmpty() ? 0 : stripped.charAt(0);
            if (first == '`' || first == '~') {
                int length = 0;
                while (length < stripped.length() && stripped.charAt(length) == first) length++;
                if (length >= 3) {
                    if (fence == 0) { fence = first; fenceLength = length; }
                    else if (fence == first && length >= fenceLength && stripped.substring(length).trim().isEmpty()) fence = 0;
                    continue;
                }
            }
            if (fence != 0 || !line.startsWith("- ")) continue;
            String entry = line.substring(2).trim();
            if (entry.isEmpty() || RELEASE_METADATA.matcher(entry).find()) continue;
            if (notes.length() != 0) notes.append('\n');
            notes.append("- ").append(entry);
            if (notes.length() > 6000) return notes.substring(0, 6000) + "…";
        }
        return notes.toString();
    }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    record Version(int major, int minor, int patch, List<String> identifiers) implements Comparable<Version> {
        static Version parse(String name) {
            if (name == null || name.length() > 96) return null;
            Matcher match = VERSION.matcher(name);
            if (!match.matches()) return null;
            List<String> identifiers = match.group(4) == null ? List.of() : Arrays.asList(match.group(4).split("\\."));
            for (String identifier : identifiers)
                if (numeric(identifier) && identifier.length() > 1 && identifier.charAt(0) == '0') return null;
            try {
                return new Version(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                        match.group(3) == null ? 0 : Integer.parseInt(match.group(3)), identifiers);
            } catch (NumberFormatException invalid) { return null; }
        }

        boolean preview() { return !identifiers.isEmpty(); }

        @Override public int compareTo(Version other) {
            int comparison = Integer.compare(major, other.major);
            if (comparison == 0) comparison = Integer.compare(minor, other.minor);
            if (comparison == 0) comparison = Integer.compare(patch, other.patch);
            if (comparison != 0) return comparison;
            if (!preview() || !other.preview()) return Boolean.compare(other.preview(), preview());
            for (int i = 0; i < Math.min(identifiers.size(), other.identifiers.size()); i++) {
                String left = identifiers.get(i), right = other.identifiers.get(i);
                boolean leftNumber = numeric(left), rightNumber = numeric(right);
                if (leftNumber && rightNumber) {
                    comparison = Integer.compare(left.length(), right.length());
                    if (comparison == 0) comparison = left.compareTo(right);
                } else if (leftNumber != rightNumber) comparison = leftNumber ? -1 : 1;
                else comparison = left.compareTo(right);
                if (comparison != 0) return comparison;
            }
            return Integer.compare(identifiers.size(), other.identifiers.size());
        }

        private static boolean numeric(String value) {
            for (int i = 0; i < value.length(); i++) if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
            return true;
        }
    }

    private GitHubReleaseFeed() {}
}
