package studio.deepsink.study;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Map;
import java.util.Iterator;

final class DeepSeekHttp {
    static final class Failure extends IOException {
        final int status;
        Failure(int status, String message) { super(message); this.status = status; }
    }

    static URI serviceUrl(String endpoint, String path) {
        String completion = DeepSeekClient.completionUrl(endpoint).toString();
        String base = completion.substring(0, completion.length() - "/chat/completions".length());
        if (path.startsWith("/v1/") && base.endsWith("/v1")) path = path.substring(3);
        return URI.create(base + path);
    }

    static HttpURLConnection post(URI url, String key, String type, String accept, int readTimeout,
                                  DeepSeekClient.Request request) throws IOException {
        request.checkCancelled();
        HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(readTimeout);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Authorization", "Bearer " + key);
        connection.setRequestProperty("Content-Type", type);
        connection.setRequestProperty("Accept", accept);
        connection.setDoOutput(true);
        request.attach(connection);
        return connection;
    }

    static JSONObject getJson(URI url, String key, DeepSeekClient.Request request) throws IOException, JSONException {
        if (AdvancedApi.custom(AdvancedApi.Kind.BALANCE)) {
            HttpURLConnection custom = jsonRequest(AdvancedApi.Kind.BALANCE, url, key, new JSONObject(), 6000, request);
            try { return readJson(custom, request); }
            finally { request.close(custom); }
        }
        request.customization = null;
        request.checkCancelled();
        HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(6000);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Authorization", "Bearer " + key);
        connection.setRequestProperty("Accept", "application/json");
        request.attach(connection);
        try { return readJson(connection); }
        finally { request.close(connection); }
    }

    static void jsonBody(HttpURLConnection connection, JSONObject payload) throws IOException {
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(bytes.length);
        try (var output = connection.getOutputStream()) { output.write(bytes); }
    }

    static HttpURLConnection jsonRequest(AdvancedApi.Kind kind, URI uri, String key, JSONObject payload,
                                          int timeout, DeepSeekClient.Request request) throws IOException, JSONException {
        AdvancedApi.Plan plan = AdvancedApi.custom(kind) ? AdvancedApi.prepare(kind, uri, key, payload, Map.of()) : null;
        request.customization = plan;
        if (plan == null) {
            HttpURLConnection connection = post(uri, key, "application/json",
                    kind == AdvancedApi.Kind.TTS ? "application/octet-stream, audio/pcm"
                            : payload.optBoolean("stream") ? "text/event-stream" : "application/json", timeout, request);
            try { jsonBody(connection, payload); }
            catch (IOException failure) { request.close(connection); throw failure; }
            return connection;
        }
        HttpURLConnection connection = plan.open(request, "application/json",
                kind == AdvancedApi.Kind.TTS ? "application/octet-stream, audio/pcm"
                        : "sse".equals(plan.response().optString("format")) ? "text/event-stream" : "application/json");
        try {
            if (!"GET".equals(connection.getRequestMethod())) {
                Object body = plan.request().get("body");
                if (!(body instanceof JSONObject object)) throw new JSONException(AppLanguage.text("请求 body 应为 JSON 对象"));
                jsonBody(connection, object);
            }
            return connection;
        } catch (IOException | JSONException failure) {
            request.close(connection);
            throw failure;
        }
    }

    static JSONObject upload(AdvancedApi.Kind kind, URI url, String key, String purpose, String filename, String contentType,
                             InputStream bytes, long length, boolean expires, int timeout,
                             DeepSeekClient.Request request) throws IOException, JSONException {
        return upload(kind, url, key, purpose, filename, contentType, bytes, length, expires, timeout, request, null);
    }

    static JSONObject upload(AdvancedApi.Kind kind, URI url, String key, String purpose, String filename, String contentType,
                             InputStream bytes, long length, boolean expires, int timeout,
                             DeepSeekClient.Request request, Runnable uploaded) throws IOException, JSONException {
        String boundary = "DeepMilk-" + UUID.randomUUID();
        StringBuilder fields = new StringBuilder();
        AdvancedApi.Plan plan = AdvancedApi.custom(kind) ? AdvancedApi.prepare(kind, url, key, new JSONObject(),
                Map.of("Purpose", purpose == null ? "" : purpose, "File Name", filename)) : null;
        request.customization = plan;
        String fileField = "file";
        if (plan == null) {
            if (purpose != null) field(fields, boundary, "purpose", purpose);
            if (expires) {
                field(fields, boundary, "expires_after[anchor]", "created_at");
                field(fields, boundary, "expires_after[seconds]", "2592000");
            }
        } else {
            JSONObject form = plan.request().getJSONObject("body");
            for (Iterator<String> keys = form.keys(); keys.hasNext();) {
                String name = keys.next();
                String value = form.getString(name);
                if (value.equals("<File>")) fileField = name;
                else field(fields, boundary, name, value);
            }
        }
        String name = filename.replaceAll("[\\p{Cntrl}\"\\\\]", "_");
        fields.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"")
                .append(fileField).append("\"; filename=\"")
                .append(name).append("\"\r\nContent-Type: ").append(contentType).append("\r\n\r\n");
        byte[] prefix = fields.toString().getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        String type = "multipart/form-data; boundary=" + boundary;
        HttpURLConnection connection = plan == null ? post(url, key, type, "application/json", timeout, request)
                : plan.open(request, type, "application/json");
        try {
            connection.setFixedLengthStreamingMode(length + prefix.length + suffix.length);
            try (var out = connection.getOutputStream()) {
                out.write(prefix);
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = bytes.read(buffer)) != -1) {
                    request.checkCancelled();
                    out.write(buffer, 0, count);
                }
                out.write(suffix);
            }
            if (uploaded != null) uploaded.run();
            return readJson(connection, request);
        } finally {
            request.close(connection);
        }
    }

    private static void field(StringBuilder form, String boundary, String name, String value) {
        form.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"")
                .append(name).append("\"\r\n\r\n").append(value).append("\r\n");
    }

    static void checkStatus(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) throw new Failure(status, DeepSeekClient.statusError(status));
    }

    static JSONObject readJson(HttpURLConnection connection) throws IOException, JSONException {
        return readJson(connection, 1024 * 1024);
    }

    static JSONObject readChatJson(HttpURLConnection connection, DeepSeekClient.Request request) throws IOException, JSONException {
        JSONObject raw = readJson(connection, 8 * 1024 * 1024);
        return request.customization == null ? raw : request.customization.normalize(raw, false);
    }

    private static JSONObject readJson(HttpURLConnection connection, int limit) throws IOException, JSONException {
        checkStatus(connection);
        try (InputStream input = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (out.size() + count > limit) throw new IOException("Unexpected response size");
                out.write(buffer, 0, count);
            }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    static JSONObject readJson(HttpURLConnection connection, DeepSeekClient.Request request) throws IOException, JSONException {
        JSONObject raw = readJson(connection);
        return request.customization == null ? raw : request.customization.normalize(raw, false);
    }

    private DeepSeekHttp() {}
}
