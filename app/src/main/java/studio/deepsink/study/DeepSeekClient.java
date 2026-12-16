package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.EnumMap;
import java.util.function.ToLongFunction;

final class DeepSeekClient {
    static final int CHAT_TIMEOUT_MS = 180_000;
    static final String MODEL = "deepseek-flash";
    private static final String COMPLETIONS = "/chat/completions";
    private static final long MAX_INLINE_IMAGE_CHARS = 16L * 1024 * 1024;
    private static final int MAX_DOCUMENTS = 20;

    record Turn(String role, String content, List<ChatStore.Media> media, String toolCalls) {
        Turn(String role, String content) { this(role, content, Collections.emptyList(), ""); }
        Turn(String role, String content, List<ChatStore.Media> media) { this(role, content, media, ""); }
    }

    record Options(boolean thinking, boolean search, boolean readLinks, boolean title, String systemPrompt,
                   String latestReminder) {
        Options(boolean thinking, boolean search, boolean readLinks, boolean title, String systemPrompt) {
            this(thinking, search, readLinks, title, systemPrompt, "");
        }
    }

    interface DocumentUpload { String get(ChatStore.Media media) throws IOException, JSONException; }

    private static final class ImageLimitException extends IOException {}
    private static final class ImageReadException extends IOException {
        ImageReadException(IOException cause) { super(cause); }
    }

    interface Listener {
        void onText(String text, boolean thinking);
        default void onReasoning(String text) {}
        default void onUsage(ReplyUsage usage) {}
        default void onWebEvent(JSONObject event) {}
        default void onMetadata(String title, String citations, String toolCalls) {}
        void onFinished(String error);
    }

    static final class Request {
        private volatile HttpURLConnection connection;
        private volatile boolean cancelled;
        private volatile boolean titleRequested;
        boolean titleRequested() { return titleRequested; }
        AdvancedApi.Plan customization;
        List<AdvancedApi.Plan> toolMappings = List.of();
        String extraSources = "";
        boolean official;
        String model = "";
        long startedAt = System.currentTimeMillis();

        void billingSource(HttpURLConnection connection, JSONObject payload) {
            var endpoint = connection.getURL();
            official = "https".equalsIgnoreCase(endpoint.getProtocol())
                    && "api.deepseek.com".equalsIgnoreCase(endpoint.getHost())
                    && (endpoint.getPort() == -1 || endpoint.getPort() == 443);
            JSONObject sent = customization == null ? payload
                    : customization.request().optJSONObject("body");
            model = sent == null ? "" : sent.optString("model");
            startedAt = System.currentTimeMillis();
        }

        ReplyUsage usage(JSONObject packet) {
            if (!packet.isNull("model") && !packet.optString("model").isEmpty())
                model = packet.optString("model").toLowerCase(java.util.Locale.ROOT);
            long created = packet.optLong("created",0);
            if (created > 1_000_000_000L && created < 10_000_000_000L) startedAt = created * 1000;
            return packet.isNull("usage") ? null : ReplyUsage.parse(packet,official,model,startedAt);
        }

        void usage(JSONObject packet, Listener listener) {
            ReplyUsage usage = usage(packet);
            if (usage != null) listener.onUsage(usage);
        }

        boolean isCancelled() { return cancelled; }

        void checkCancelled() throws InterruptedIOException {
            if (cancelled) throw new InterruptedIOException("Cancelled");
        }

        void attach(HttpURLConnection active) throws InterruptedIOException {
            connection = active;
            if (cancelled) {
                close(active);
                checkCancelled();
            }
        }

        void close(HttpURLConnection active) {
            if (connection == active) connection = null;
            active.disconnect();
        }

        void cancel() {
            cancelled = true;
            HttpURLConnection active = connection;
            if (active != null) {
                // Closing a response stream can block while a TLS read is in progress.
                new Thread(active::disconnect, "deepmilk-cancel").start();
            }
        }
    }

    record Prepared(List<Turn> turns, int promptIndex, Options options) {}

    static Prepared prepare(ContextCompaction.Input input, List<Turn> suffix, Options options, Request request)
            throws InterruptedIOException {
        int prefix = input.prefixEnd(input.checkpoint(), request::isCancelled);
        request.checkCancelled();
        List<Turn> conversation = input.tail(Math.max(0,prefix), request::isCancelled);
        request.checkCancelled();
        boolean firstReply = prefix < 0 && conversation.isEmpty();
        String instructions = options.systemPrompt();
        String systemPrompt = instructions;
        if (prefix >= 0) {
            String history = "【历史对话摘要】\n以下是较早对话的背景资料，请结合最新消息参考。\n"
                    + input.checkpoint().summary();
            systemPrompt = instructions.isEmpty() ? history : instructions + "\n\n" + history;
        }
        int promptIndex = conversation.size();
        conversation.addAll(suffix);
        return new Prepared(conversation, promptIndex, new Options(options.thinking(), options.search(),
                options.readLinks(), options.title() && firstReply, systemPrompt, options.latestReminder()));
    }

    static Request start(ProfileStore.Credentials credentials, ContextCompaction.Input history, List<Turn> suffix, ChatImages images,
                         ChatDocuments documents, Options options, Listener listener) {
        Request request = new Request();
        new Thread(() -> {
            Prepared plan;
            try {
                plan = prepare(history, suffix, options, request);
                request.checkCancelled();
            } catch (InterruptedIOException stopped) {
                return;
            } catch (IllegalStateException | OutOfMemoryError failure) {
                if (!request.isCancelled()) listener.onFinished(AppLanguage.text(failure instanceof OutOfMemoryError
                        ? "设备可用内存不足" : "无法读取这条历史对话"));
                return;
            }
            request.titleRequested = plan.options().title();
            run(request, credentials, plan.turns(), plan.promptIndex(), images, documents, plan.options(), listener);
        }, "deepmilk-chat").start();
        return request;
    }

    private static void run(Request request, ProfileStore.Credentials credentials, List<Turn> turns, int promptIndex,
                            ChatImages images, ChatDocuments documents, Options options, Listener listener) {
        String error = null;
        HttpURLConnection connection = null;
        try {
            URI uri = completionUrl(credentials.endpoint());
            final String key;
            try {
                key = credentials.apiKey();
            } catch (IOException invalidKey) {
                throw new GeneralSecurityException("Missing credential", invalidKey);
            }
            if (key.trim().isEmpty()) throw new GeneralSecurityException("Missing credential");
            DocumentUpload upload = media -> {
                try {
                    return documents.upload(media, credentials.endpoint(), key, request);
                } catch (DeepSeekHttp.Failure failure) {
                    String message = failure.status == 400 ? AppLanguage.text("文档解析失败，请确认格式和文件未加密") : failure.getMessage();
                    throw new DocumentException(message);
                } catch (JSONException | IOException failed) {
                    throw new DocumentException(AppLanguage.text("文档上传或解析失败，可以重试"));
                }
            };
            int first = 0;
            Map<AdvancedApi.Kind, JSONObject> toolResults = new EnumMap<>(AdvancedApi.Kind.class);
            JSONObject lastPayload = null;
            for (int attempt = 0; ; attempt++) {
                request.checkCancelled();
                List<Turn> selected = fitAttachmentBudget(turns.subList(first, turns.size()),
                        promptIndex - first, images::encodedLength);
                JSONObject payload = body(selected, images, options, upload);
                request.toolMappings = AdvancedApi.tools(payload, uri, key, request, options, toolResults);
                AdvancedApi.Kind kind = AdvancedApi.custom(AdvancedApi.Kind.IMAGE)
                        && selected.stream().anyMatch(turn -> turn.media().stream().anyMatch(ChatStore.Media::isImage))
                        ? AdvancedApi.Kind.IMAGE : AdvancedApi.Kind.CHAT;
                connection = DeepSeekHttp.jsonRequest(kind, uri, key, payload, CHAT_TIMEOUT_MS, request);
                request.billingSource(connection,payload);
                lastPayload = payload;
                try {
                    DeepSeekHttp.checkStatus(connection);
                    break;
                } catch (DeepSeekHttp.Failure failure) {
                    if (first == promptIndex || !requestSizeRejected(connection, failure.status)) throw failure;
                    request.close(connection);
                    connection = null;
                    first = retryHistoryStart(first, promptIndex, attempt);
                }
            }
            String sources = AdvancedApi.sourceAnnotations(toolResults);
            request.extraSources = sources;
            if (!sources.isEmpty()) listener.onMetadata("", sources, "");
            if (request.customization != null && "json".equals(request.customization.response().optString("format"))) {
                JSONObject result = DeepSeekHttp.readChatJson(connection, request);
                request.usage(result,listener);
                Object content = AdvancedApi.at(result, "choices[0].message.content");
                Object reasoning = AdvancedApi.at(result, "choices[0].message.reasoning_content");
                if (reasoning instanceof String text && !text.isEmpty()) listener.onReasoning(text);
                if (content instanceof String text && !text.isEmpty()) listener.onText(text, false);
                else error = AppLanguage.text("接口未返回回复内容，请检查响应映射");
                Object finish = AdvancedApi.at(result, "choices[0].finish_reason");
                if ("length".equals(finish)) error = AppLanguage.text("回复达到输出上限，可以继续生成");
                if ("content_filter".equals(finish) || "refusal".equals(finish)) error = AppLanguage.text("服务未能返回这条请求的内容");
                Object annotations = AdvancedApi.at(result, "choices[0].message.annotations");
                Object calls = AdvancedApi.at(result, "choices[0].message.server_tool_calls");
                if (annotations instanceof JSONArray || calls instanceof JSONArray) {
                    listener.onMetadata("", AdvancedApi.combineAnnotations(sources,
                            annotations instanceof JSONArray array ? array : null),
                            calls instanceof JSONArray array ? array.toString() : "");
                }
            } else {
                try (var reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                    error = readReply(reader, request, listener);
                }
            }
            if (error == null && options.title()) AdvancedApi.title(uri, key, lastPayload, request, listener);
        } catch (GeneralSecurityException invalidKey) {
            error = AppLanguage.text("无法读取 API Key，请在调用管理中重新保存");
        } catch (IllegalArgumentException invalidEndpoint) {
            error = AppLanguage.text("请在调用管理中填写有效的 HTTPS API 接口");
        } catch (SocketTimeoutException timeout) {
            error = AppLanguage.text("请求超时，请重试");
        } catch (JSONException invalidResponse) {
            error = AppLanguage.text("接口返回格式异常，请确认支持流式 Chat Completions");
        } catch (ImageLimitException tooManyImages) {
            error = AppLanguage.text("本次请求的图片超过发送上限，请减少图片后重试");
        } catch (ImageReadException invalidImage) {
            error = AppLanguage.text("无法读取对话图片，请检查存储或重新选择图片");
        } catch (DeepSeekHttp.Failure | DocumentException failed) {
            error = failed.getMessage();
        } catch (IOException unavailable) {
            error = AppLanguage.text("连接 API 失败，请检查网络和接口地址后重试");
        } finally {
            if (connection != null) request.close(connection);
        }
        if (!request.cancelled) listener.onFinished(error);
    }

    static URI completionUrl(String endpoint) {
        URI base = URI.create(endpoint);
        if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null || base.getRawUserInfo() != null
                || base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid API endpoint");
        }
        String url = endpoint.replaceFirst("/+$", "");
        return URI.create(url.endsWith(COMPLETIONS) ? url : url + COMPLETIONS);
    }

    private static final class DocumentException extends IOException {
        DocumentException(String message) { super(message); }
    }

    static List<Turn> fitAttachmentBudget(List<Turn> turns, int promptIndex,
                                          ToLongFunction<ChatStore.Media> encodedLength) {
        long remainingImages = MAX_INLINE_IMAGE_CHARS;
        int remainingDocuments = MAX_DOCUMENTS;
        // The prompt and then the newest history get first use of each attachment budget.
        List<Turn> selected = new ArrayList<>(turns);
        for (int i = promptIndex; i >= 0; i--) {
            Turn turn = turns.get(i);
            if (turn.media().isEmpty()) continue;
            List<ChatStore.Media> kept = new ArrayList<>(turn.media().size());
            for (ChatStore.Media media : turn.media()) {
                if (media.isImage()) {
                    long length = encodedLength.applyAsLong(media);
                    if (length > remainingImages) continue;
                    remainingImages -= length;
                } else {
                    if (remainingDocuments == 0) continue;
                    remainingDocuments--;
                }
                kept.add(media);
            }
            if (kept.size() == turn.media().size()) continue;
            String content = turn.content();
            if (content.isEmpty() && kept.isEmpty()) content = "（附件消息）";
            selected.set(i, new Turn(turn.role(), content, kept, turn.toolCalls()));
        }
        return selected;
    }

    private static boolean requestSizeRejected(HttpURLConnection connection, int status) {
        if (status == 413) return true;
        if (status != 400 && status != 422) return false;
        try (InputStream error = connection.getErrorStream()) {
            if (error == null) return false;
            var buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[1024];
            int count;
            while (buffer.size() < 8192
                    && (count = error.read(chunk, 0, Math.min(chunk.length, 8192 - buffer.size()))) != -1)
                buffer.write(chunk, 0, count);
            var body = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8)).optJSONObject("error");
            return body != null && isContextLimit(body.optString("code"), body.optString("message"));
        } catch (IOException | JSONException unreadable) {
            return false;
        }
    }

    static boolean isContextLimit(String code, String message) {
        if ("context_length_exceeded".equalsIgnoreCase(code)) return true;
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("maximum context length") || lower.contains("context length exceeded")
                || lower.contains("context window exceeded") || lower.contains("too many input tokens")
                || lower.contains("超出上下文长度") || lower.contains("超过最大上下文");
    }

    static int retryHistoryStart(int first, int promptIndex, int attempt) {
        // Every historical round is a user/assistant pair. The prompt and any continuation suffix stay.
        int historyRounds = (promptIndex - first) / 2;
        return attempt == 0 && historyRounds > 1 ? first + 2 * ((historyRounds + 1) / 2) : promptIndex;
    }

    static JSONObject body(List<Turn> turns, ChatImages imageStore, Options options, DocumentUpload upload)
            throws JSONException, IOException {
        JSONArray messages = new JSONArray();
        // Every retry adds this after trimming the user/assistant history.
        if (!options.systemPrompt().isEmpty()) {
            messages.put(new JSONObject().put("role", "system").put("content", options.systemPrompt()));
        }
        long documents = 0;
        for (Turn turn : turns) documents += turn.media().stream().filter(media -> !media.isImage()).count();
        if (documents > MAX_DOCUMENTS) throw new DocumentException(AppLanguage.text("本次请求引用的文档超过 20 份"));
        long inlineChars = 0;
        int lastUser = -1;
        for (int i = 0; i < turns.size(); i++) if ("user".equals(turns.get(i).role())) lastUser = i;
        int turnIndex = 0;
        for (Turn turn : turns) {
            if (turnIndex++ == lastUser && !options.latestReminder().isEmpty()) {
                messages.put(new JSONObject().put("role", "latest_reminder").put("content", options.latestReminder()));
            }
            Object content = turn.content();
            if (!turn.media().isEmpty()) {
                String prompt = turn.content();
                if (prompt.isEmpty()) prompt = turn.media().stream().allMatch(ChatStore.Media::isImage)
                        ? "请描述附件中的图片。" : "请概括附件的主要内容。";
                JSONArray parts = new JSONArray().put(new JSONObject().put("type", "text").put("text", prompt));
                for (ChatStore.Media image : turn.media()) {
                    if (!image.isImage()) {
                        parts.put(new JSONObject().put("type", "file").put("file_id", upload.get(image)));
                        continue;
                    }
                    String encoded;
                    try {
                        encoded = imageStore.imageData(image);
                    } catch (IOException failure) {
                        throw new ImageReadException(failure);
                    }
                    if (encoded.isEmpty()) throw new ImageReadException(new IOException("Missing JPEG"));
                    inlineChars += encoded.length();
                    if (inlineChars > MAX_INLINE_IMAGE_CHARS) throw new ImageLimitException();
                    parts.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject()
                            .put("url", "data:image/jpeg;base64," + encoded)));
                }
                content = parts;
            }
            JSONObject message = new JSONObject().put("role", turn.role()).put("content", content);
            if (!turn.toolCalls().isEmpty()) {
                JSONArray saved = new JSONArray(turn.toolCalls());
                JSONArray calls = new JSONArray();
                for (int i = 0; i < saved.length(); i++) {
                    JSONObject group = saved.optJSONObject(i);
                    if (group != null && !group.optBoolean("archive_display_only")) calls.put(group);
                }
                if (calls.length() != 0) message.put("server_tool_calls", calls);
            }
            messages.put(message);
        }
        JSONObject result = new JSONObject().put("model", MODEL).put("stream", true).put("messages", messages)
                .put("thinking", new JSONObject().put("type", options.thinking() ? "enabled" : "disabled"));
        JSONArray tools = new JSONArray();
        if (options.search()) tools.put(new JSONObject().put("type", "deepseek_web_search"));
        if (options.readLinks()) tools.put(new JSONObject().put("type", "deepseek_read_url"));
        if (tools.length() > 0) result.put("tools", tools);
        if (options.title()) result.put("title", new JSONObject().put("enabled", true));
        return result;
    }

    static String readReply(BufferedReader reader, Request request, Listener listener) throws IOException, JSONException {
        StringBuilder pending = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        boolean hasText = false;
        boolean finished = false;
        boolean thinking = false;
        long lastUpdate = 0;
        String failure = null;
        try {
            String data;
            while (!request.cancelled && (data = readEvent(reader)) != null) {
                String done = request.customization == null ? "[DONE]" : request.customization.response().optString("done", "[DONE]");
                if (data.equals(done)) {
                    finished = true;
                    break;
                }
                JSONObject packet = new JSONObject(data);
                if (request.customization != null) packet = request.customization.normalize(packet, true);
                for (AdvancedApi.Plan mapping : request.toolMappings) packet = mapping.normalize(packet, true);
                request.usage(packet,listener);
                if (packet.has("error")) {
                    failure = AppLanguage.text("服务返回错误，请稍后重试");
                    break;
                }
                JSONArray choices = packet.optJSONArray("choices");
                JSONObject choice = choices == null ? null : choices.optJSONObject(0);
                if (choice == null) continue;
                JSONObject webEvent = choice.optJSONObject("server_tool_event");
                JSONObject delta = choice.optJSONObject("delta");
                if (delta != null) {
                    String title = delta.isNull("title") ? "" : delta.optString("title");
                    JSONArray citations = delta.optJSONArray("annotations"), calls = delta.optJSONArray("server_tool_calls");
                    if (!title.isEmpty() || citations != null || calls != null) listener.onMetadata(title,
                            AdvancedApi.combineAnnotations(request.extraSources, citations), calls == null ? "" : calls.toString());
                }
                boolean thinkingNow = delta != null && !delta.isNull("reasoning_content")
                        && !delta.optString("reasoning_content").isEmpty();
                if (thinkingNow) reasoning.append(delta.optString("reasoning_content"));
                if (delta != null && !delta.isNull("content")) pending.append(delta.optString("content"));
                boolean startedThinking = !thinking && thinkingNow;
                thinking |= thinkingNow;
                String reason = choice.isNull("finish_reason") ? "" : choice.optString("finish_reason");
                finished |= !reason.isEmpty();
                if ("length".equals(reason)) failure = AppLanguage.text("回复达到输出上限，可以继续生成");
                if ("content_filter".equals(reason) || "refusal".equals(reason)) failure = AppLanguage.text("服务未能返回这条请求的内容");
                long now = System.nanoTime();
                if (startedThinking || webEvent != null || (!hasText && pending.length() > 0)
                        || (pending.length() > 0 || reasoning.length() > 0)
                        && (lastUpdate == 0 || now - lastUpdate >= 60_000_000L || finished)) {
                    if (reasoning.length() > 0) {
                        listener.onReasoning(reasoning.toString());
                        reasoning.setLength(0);
                    }
                    if (webEvent != null) listener.onWebEvent(webEvent);
                    hasText |= pending.length() > 0;
                    if (startedThinking || pending.length() > 0) listener.onText(pending.toString(), startedThinking);
                    pending.setLength(0);
                    lastUpdate = now;
                }
            }
        } finally {
            if (!request.cancelled && reasoning.length() > 0) listener.onReasoning(reasoning.toString());
            if (!request.cancelled && pending.length() > 0) {
                hasText = true;
                listener.onText(pending.toString(), false);
            }
        }
        if (failure != null) return failure;
        if (!finished) return AppLanguage.text("连接中断，可以重试");
        return hasText ? null : AppLanguage.text("接口未返回回复内容，请重试");
    }

    private static String readEvent(BufferedReader reader) throws IOException {
        StringBuilder event = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() && event.length() != 0) break;
            if (!line.startsWith("data:")) continue;
            if (event.length() != 0) event.append('\n');
            event.append(line.substring(5).trim());
        }
        return event.length() == 0 ? null : event.toString();
    }

    static String statusError(int status) {
        return switch (status) {
            case 400 -> AppLanguage.text("接口拒绝了请求，请检查接口兼容性或缩短对话");
            case 401, 403 -> AppLanguage.text("API Key 无效或没有权限，请检查调用管理中的设置");
            case 402 -> AppLanguage.text("API 余额不足，请检查 DeepSeek 开放平台账户");
            case 404 -> AppLanguage.text("找不到 API 地址或模型，请检查接口设置");
            case 408 -> AppLanguage.text("请求超时，请重试");
            case 413 -> AppLanguage.text("提交的内容过大，请减少附件或缩短输入");
            case 429 -> AppLanguage.text("请求太频繁，请稍后重试");
            case 500, 502, 503, 504 -> AppLanguage.text("API 服务暂时不可用，请稍后重试");
            default -> AppLanguage.text("API 请求失败（HTTP ") + status + "）";
        };
    }

    private DeepSeekClient() {}
}
