package studio.deepsink.study;

import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

final class ChatDocuments {
    private static final long MIB = 1024L * 1024;
    private static final Pattern UPLOAD_CACHE = Pattern.compile("[0-9a-f-]{36}\\.bin\\.json(?:\\.bak|\\.new)?");
    private static final Object cacheLock = new Object();
    private final File directory;

    ChatDocuments(File filesDir) { directory = new File(filesDir, "chat-documents"); }

    static String purpose(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "";
        return switch (name.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "pdf", "doc", "docx", "ppt", "pptx" -> "rich_layout_recognition";
            case "txt", "md", "csv", "tsv", "json", "xml", "yaml", "yml", "log", "rst", "html", "css", "js", "ts",
                 "py", "java", "kt", "c", "cpp", "h", "cs", "go", "rs", "sql", "sh", "xlsx", "xls", "epub", "mobi" -> "user_data";
            default -> "";
        };
    }

    static long limit(String purpose) { return "user_data".equals(purpose) ? 32 * MIB : 100 * MIB; }

    String save(InputStream input, String purpose) throws IOException {
        if (input == null || purpose.isEmpty()) throw new IOException("Unreadable document");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException("Document storage unavailable");
        String name = UUID.randomUUID() + ".bin";
        File temporary = File.createTempFile("document-", ".tmp", directory);
        try {
            long length = 0;
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    length += count;
                    if (Thread.currentThread().isInterrupted() || length > limit(purpose)) throw new IOException("Document too large or cancelled");
                    output.write(buffer, 0, count);
                }
            }
            if (length == 0 || !temporary.renameTo(new File(directory, name))) throw new IOException("Could not save document");
            return name;
        } finally {
            temporary.delete();
        }
    }

    String upload(ChatStore.Media media, String endpoint, String key, DeepSeekClient.Request request)
            throws IOException, JSONException {
        File file = local(media.documentFile());
        if (file == null || !file.isFile()) throw new IOException("Local document missing");
        var url = DeepSeekHttp.serviceUrl(endpoint, "/files");
        String auth = fingerprint(url + "\n" + key + AdvancedApi.cacheIdentity(AdvancedApi.Kind.FILE));
        AtomicFile cache = new AtomicFile(new File(directory, file.getName() + ".json"));
        synchronized (cacheLock) {
            try {
                JSONObject saved = new JSONObject(new String(cache.readFully(), StandardCharsets.UTF_8));
                String id = saved.optString("id");
                if (auth.equals(saved.optString("auth")) && !id.isEmpty()
                        && saved.optLong("expires") > System.currentTimeMillis() / 1000 + 60) return id;
            } catch (IOException | JSONException missingOrInvalid) {
                // A missing or expired reference can be recreated from the local document.
            }
        }
        JSONObject result;
        try (FileInputStream input = new FileInputStream(file)) {
            result = DeepSeekHttp.upload(AdvancedApi.Kind.FILE, url, key, purpose(media.name()), media.name(), "application/octet-stream",
                    input, file.length(), true, 150_000, request);
        }
        String id = result.getString("id");
        if (id.isEmpty()) throw new JSONException("Empty file ID");
        long expiry = result.optLong("expires_at", System.currentTimeMillis() / 1000 + 2_592_000);
        byte[] metadata = new JSONObject().put("auth", auth).put("id", id).put("expires", expiry)
                .toString().getBytes(StandardCharsets.UTF_8);
        synchronized (cacheLock) {
            FileOutputStream output = null;
            try {
                if (file.isFile()) {
                    output = cache.startWrite();
                    output.write(metadata);
                    cache.finishWrite(output);
                }
            } catch (IOException cacheFailure) {
                if (output != null) cache.failWrite(output);
            }
        }
        return id;
    }

    long size(String name) {
        File file = local(name);
        return file == null ? 0 : file.length();
    }

    long cacheBytes() throws IOException {
        synchronized (cacheLock) {
            long bytes = 0;
            for (File file : cacheFiles()) bytes += file.length();
            return bytes;
        }
    }

    boolean clearCache() throws IOException {
        synchronized (cacheLock) {
            boolean complete = true;
            for (File file : cacheFiles()) if (!file.delete() && file.exists()) complete = false;
            return complete;
        }
    }

    private File[] cacheFiles() throws IOException {
        File[] files = directory.listFiles((folder, name) -> UPLOAD_CACHE.matcher(name).matches());
        if (files != null) return files;
        if (!directory.exists()) return new File[0];
        throw new IOException("Could not read document cache");
    }

    void discard(List<ChatStore.Media> media) {
        for (ChatStore.Media item : media) {
            File file = local(item.documentFile());
            if (file == null) continue;
            synchronized (cacheLock) {
                file.delete();
                new AtomicFile(new File(directory, file.getName() + ".json")).delete();
            }
        }
    }

    private File local(String name) {
        return name.matches("[0-9a-f-]{36}\\.bin") ? new File(directory, name) : null;
    }

    private static String fingerprint(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
