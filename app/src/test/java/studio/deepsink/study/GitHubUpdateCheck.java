package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class GitHubUpdateCheck {
    private static int checks;
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
    private interface Checked { void run() throws Exception; }
    private static void fails(Class<? extends Exception> type, Checked run, String label) throws Exception {
        try { run.run(); }
        catch (Exception error) { check(type.isInstance(error), label + ": " + error); return; }
        throw new AssertionError(label + ": did not fail");
    }
    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    }
    private static JSONObject release(String tag, int code, boolean preview) throws Exception {
        String name = "DeepMilk-" + tag + "-code" + code + ".apk";
        JSONObject asset = new JSONObject().put("name", name).put("size", 3000000).put("state", "uploaded")
                .put("browser_download_url", "https://github.com/ZnPlus666/DeepMilk/releases/download/" + encode(tag) + "/" + encode(name));
        return new JSONObject().put("tag_name", tag).put("draft", false).put("prerelease", preview)
                .put("body", "DeepMilk\n\n- 更新说明\n- 修复问题\n\n版本：v1.2.0\n发布日期：2026.12.08").put("assets", new JSONArray().put(asset));
    }
    private static JSONObject asset(JSONObject release) throws org.json.JSONException { return release.getJSONArray("assets").getJSONObject(0); }
    private static GitHubReleaseFeed.Release find(JSONObject release, int code, String name) {
        return GitHubReleaseFeed.find(new JSONArray().put(release), code, name);
    }
    private static int compare(String left, String right) {
        return GitHubReleaseFeed.Version.parse(left).compareTo(GitHubReleaseFeed.Version.parse(right));
    }

    public static void main(String[] args) throws Exception {
        check(compare("v1.2.0", "v1.2.0-beta.2") > 0, "stable succeeds beta");
        check(compare("v1.2.0-beta.10", "v1.2.0-beta.2") > 0, "numeric preview components");
        check(compare("v1.10.0", "v1.9.99") > 0, "numeric minor versions");
        check(compare("v1.2", "1.2.0") == 0, "legacy two-component version");
        check(compare("v1.2.0+23", "1.2.0+24") == 0, "build metadata does not affect ordering");
        check(compare("1.2.0-alpha.1", "1.2.0-beta.1") < 0, "alpha before beta");
        check(compare("1.2.0-beta.1", "1.2.0-rc.1") < 0, "beta before candidate");
        check(compare("1.2.0-beta.1", "1.2.0-beta.1.1") < 0, "longer matching preview");
        check(compare("1.2.0-9", "1.2.0-alpha") < 0, "numeric preview before named preview");
        for (String invalid : new String[]{"latest", "v1", "v01.2.0", "v1.02.0", "v1.2.03", "v1.2.0-beta.01", "v2147483648.0.0", "1.2.0-", "1.2.0 beta"})
            check(GitHubReleaseFeed.Version.parse(invalid) == null, "invalid version rejected: " + invalid);

        JSONObject stable = release("v1.2.0", 25, false);
        GitHubReleaseFeed.Release result = find(stable, 24, "v1.2.0-beta.2");
        check(result != null && result.code() == 25 && result.name().equals("v1.2.0"), "beta receives stable update");
        check(result.notes().equals("- 更新说明\n- 修复问题"), "Unicode release notes");
        check(result.download().toString().endsWith("DeepMilk-v1.2.0-code25.apk"), "exact asset download URL");
        check(find(stable, 25, "v1.2.0") == null, "same build is not an update");
        check(find(stable, 26, "v1.2.0-beta.2") == null, "lower code cannot be installed as update");
        check(find(release("v1.2.0", 24, false), 24, "v1.2.0-beta.2") == null, "stable transition also requires higher code");
        check(find(release("v1.3.0-beta.1", 30, true), 24, "v1.2.0-beta.2") == null, "beta build excludes GitHub prereleases");
        check(find(release("v1.3.0-beta.1", 30, false), 24, "v1.2.0-beta.2") == null, "beta tag excluded even without prerelease checkbox");
        check(find(release("v1.3.0-alpha.1", 30, false), 24, "v1.2.0-beta.2") == null, "alpha tag excluded");
        check(find(release("v1.3.0-rc.1", 30, false), 24, "v1.2.0-beta.2") == null, "candidate tag excluded");
        check(find(release("v1.3.0", 30, true), 24, "v1.2.0-beta.2") == null, "GitHub prerelease checkbox takes precedence over stable tag");
        check(find(release("v1.3.0-beta.1", 30, false), 25, "v1.2.0") == null, "stable build excludes previews too");
        check(find(release("v1.2.1", 26, false), 25, "v1.2.0") != null, "stable receives newer stable");
        check(find(release("v1.1.9", 99, false), 25, "v1.2.0") == null, "higher code with older version rejected");
        check(find(release("v1.2.0", 99, false), 25, "v1.2.0") == null, "same tag cannot replace published version");
        check(find(release("v1.2.1", 26, false).put("draft", true), 25, "v1.2.0") == null, "draft ignored");
        check(GitHubReleaseFeed.find(new JSONArray(), 24, "v1.2.0-beta.2") == null, "empty repository releases");
        check(GitHubReleaseFeed.find(new JSONArray().put(JSONObject.NULL).put(new JSONObject()), 24, "v1.2.0-beta.2") == null, "malformed entries ignored");
        check(find(new JSONObject(stable.toString()).put("assets", new JSONArray()), 24, "v1.2.0-beta.2") == null, "release without downloadable APK");
        JSONArray unordered = new JSONArray().put(release("v1.2.0", 25, false)).put(release("v1.2.2", 27, false)).put(release("v1.2.1", 26, false));
        check(GitHubReleaseFeed.find(unordered, 24, "v1.2.0-beta.2").code() == 27, "highest installable code selected independent of API order");
        JSONArray mixed = new JSONArray().put(release("v9.0.0-beta.1", 999, false)).put(stable);
        check(GitHubReleaseFeed.find(mixed, 24, "v1.2.0-beta.2").code() == 25, "previews do not hide older formal release");

        JSONObject changed = new JSONObject(stable.toString());
        asset(changed).put("browser_download_url", "https://example.com/DeepMilk.apk");
        check(find(changed, 24, "v1.2.0-beta.2") == null, "external download URL rejected");
        changed = new JSONObject(stable.toString()); asset(changed).put("browser_download_url", "https://github.com/other/repo/releases/download/v1.2.0/DeepMilk-v1.2.0-code25.apk");
        check(find(changed, 24, "v1.2.0-beta.2") == null, "other repository rejected");
        for (String filename : new String[]{"DeepMilk-Other-v1.2.0-code25.apk", "UnrelatedApp-v1.2.0-code25.apk", "DeepMilk-v1.2.0-code25.aab", "DeepMilk-v1.2.0.apk", "DeepMilk-v1.2.1-code25.apk", "DeepMilk-v1.2.0-code2147483648.apk"}) {
            changed = new JSONObject(stable.toString()); asset(changed).put("name", filename);
            check(find(changed, 24, "v1.2.0-beta.2") == null, "incompatible or ambiguous asset ignored: " + filename);
        }
        changed = new JSONObject(stable.toString()); asset(changed).put("state", "new");
        check(find(changed, 24, "v1.2.0-beta.2") == null, "unfinished upload ignored");
        changed = new JSONObject(stable.toString()); asset(changed).put("size", 0);
        check(find(changed, 24, "v1.2.0-beta.2") == null, "empty APK ignored");
        changed = new JSONObject(stable.toString());
        String githubName = "DeepMilk-GitHub-v1.2.0-code25.apk";
        asset(changed).put("name", githubName).put("browser_download_url", "https://github.com/ZnPlus666/DeepMilk/releases/download/v1.2.0/" + githubName);
        check(find(changed, 24, "v1.2.0-beta.2") != null, "explicit GitHub edition filename accepted");
        changed = new JSONObject(stable.toString()).put("body", "- " + "x".repeat(7000));
        check(find(changed, 24, "v1.2.0-beta.2").notes().length() == 6001, "release notes have display limit");
        check(find(release("v1.2.0+build.25", 25, false), 24, "v1.2.0-beta.2") != null, "encoded build metadata in URL");

        FakeConnection ok = new FakeConnection(200, "[{\"body\":\"更新说明\"}]".getBytes(StandardCharsets.UTF_8), -1);
        check(new GitHubUpdateRequest().read(ok).getJSONObject(0).getString("body").equals("更新说明"), "transport decodes UTF-8");
        check(ok.streamClosed, "response stream closed after success");
        for (int status : new int[]{403, 404, 429, 503}) {
            try { new GitHubUpdateRequest().read(new FakeConnection(status, new byte[0], 0)); throw new AssertionError("HTTP did not fail"); }
            catch (GitHubUpdateRequest.HttpFailure failure) { check(failure.status == status, "HTTP failure preserves status " + status); }
        }
        fails(IOException.class, () -> new GitHubUpdateRequest().read(new FakeConnection(200, new byte[0], GitHubUpdateRequest.LIMIT + 1L)), "declared content length cap");
        byte[] large = new byte[GitHubUpdateRequest.LIMIT + 1]; Arrays.fill(large, (byte) ' ');
        FakeConnection oversized = new FakeConnection(200, large, -1);
        fails(IOException.class, () -> new GitHubUpdateRequest().read(oversized), "streaming content length cap");
        check(oversized.streamClosed, "response stream closed after size failure");
        fails(JSONException.class, () -> new GitHubUpdateRequest().read(new FakeConnection(200, "{}".getBytes(StandardCharsets.UTF_8), -1)), "wrong JSON root rejected");
        GitHubUpdateRequest cancelled = new GitHubUpdateRequest(); cancelled.cancel();
        fails(InterruptedIOException.class, () -> cancelled.read(ok), "cancel before network work");
        Thread.currentThread().interrupt();
        try { fails(InterruptedIOException.class, () -> new GitHubUpdateRequest().read(ok), "interrupted worker stops"); }
        finally { Thread.interrupted(); }
        System.out.println("PASS: " + checks + " GitHub update checks");
        if (args.length > 0 && args[0].equals("--live")) {
            JSONArray live = new GitHubUpdateRequest().fetch();
            GitHubReleaseFeed.Release available = GitHubReleaseFeed.find(live, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
            System.out.println("LIVE: fetched " + live.length() + " release(s); installed=" + BuildConfig.VERSION_NAME + "; update=" + (available == null ? "none" : available.name()));
        }
    }

    private static final class FakeConnection extends HttpURLConnection {
        final int status; final byte[] body; final long length; boolean streamClosed;
        FakeConnection(int status, byte[] body, long length) throws Exception {
            super(new URL("https://api.github.com/repos/ZnPlus666/DeepMilk/releases"));
            this.status = status; this.body = body; this.length = length;
        }
        @Override public int getResponseCode() { return status; }
        @Override public long getContentLengthLong() { return length; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(body) { @Override public void close() throws IOException { streamClosed = true; super.close(); } };
        }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
    }
}
