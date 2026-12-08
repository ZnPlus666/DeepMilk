package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

/** One cancellable, credential-free request to the public releases endpoint. */
final class GitHubUpdateRequest {
    static final int LIMIT = 2 * 1024 * 1024;
    static final int TIMEOUT_MS = 8000;
    private volatile HttpURLConnection connection;
    private volatile boolean cancelled;

    static final class HttpFailure extends IOException {
        final int status;
        HttpFailure(int status) { super("GitHub HTTP " + status); this.status = status; }
    }

    JSONArray fetch() throws IOException, JSONException {
        HttpURLConnection request = (HttpURLConnection) GitHubReleaseFeed.ENDPOINT.toURL().openConnection();
        connection = request;
        try {
            ensureActive();
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(TIMEOUT_MS);
            request.setReadTimeout(TIMEOUT_MS);
            request.setUseCaches(false);
            request.setRequestProperty("Accept", "application/vnd.github+json");
            request.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            request.setRequestProperty("User-Agent", "DeepMilk/" + BuildConfig.VERSION_NAME);
            request.setRequestProperty("Cache-Control", "no-cache");
            return read(request);
        } finally {
            connection = null;
            request.disconnect();
        }
    }

    JSONArray read(HttpURLConnection request) throws IOException, JSONException {
        ensureActive();
        int status = request.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK) throw new HttpFailure(status);
        if (request.getContentLengthLong() > LIMIT) throw new IOException("Release response too large");
        try (var source = request.getInputStream(); var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = source.read(buffer)) != -1) {
                ensureActive();
                if (count > LIMIT - bytes.size()) throw new IOException("Release response too large");
                bytes.write(buffer, 0, count);
            }
            ensureActive();
            return new JSONArray(bytes.toString(StandardCharsets.UTF_8.name()));
        }
    }

    void cancel() {
        cancelled = true;
        HttpURLConnection request = connection;
        // Disconnecting while TLS is reading can block; keep it off the UI thread.
        if (request != null) new Thread(request::disconnect, "deepmilk-update-cancel").start();
    }

    private void ensureActive() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Update check cancelled");
    }
}
