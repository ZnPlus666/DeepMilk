package studio.deepsink.study;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.function.Consumer;

import static studio.deepsink.study.Ui.*;

final class AdvancedApiEditor extends LinearLayout {
    private final AdvancedApi.Kind kind;
    private final SharedPreferences preferences;
    private final ApiJsonInput request, response;
    private final Consumer<String> notice;
    private final TextView requestTab, responseTab, status;
    private final ImageButton undo, redo;
    private final ApiEditorCard card;
    private String savedRequest, savedResponse;
    private boolean confirming;
    private boolean showingResponse;

    AdvancedApiEditor(Context context, AdvancedApi.Kind kind, SharedPreferences preferences, Consumer<String> notice) {
        super(context);
        this.kind = kind;
        this.preferences = preferences;
        this.notice = notice;
        Colors skin = colors(context);
        setOrientation(VERTICAL);
        setPadding(dp(context, 13), dp(context, 8), dp(context, 13), dp(context, 8));

        card = new ApiEditorCard(context);
        LinearLayout tabs = new LinearLayout(context);
        requestTab = tab(AppLanguage.text("请求"), () -> selectTab(false));
        responseTab = tab(AppLanguage.text("响应"), () -> selectTab(true));
        tabs.addView(requestTab, new LinearLayout.LayoutParams(0, dp(context, 40), 1));
        tabs.addView(responseTab, new LinearLayout.LayoutParams(0, dp(context, 40), 1));
        card.addView(tabs, linear(context, MATCH, WRAP));

        LinearLayout tools = new LinearLayout(context);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(context, 4), 0, dp(context, 4), 0);
        undo = glyphButton(context, R.drawable.camera_undo, AppLanguage.text("撤销"), () -> current().undoEdit());
        redo = glyphButton(context, R.drawable.camera_redo, AppLanguage.text("重做"), () -> current().redoEdit());
        ImageButton help = glyphButton(context, R.drawable.settings_help, AppLanguage.text("占位符与格式说明"), this::showHelp);
        ImageButton format = glyphButton(context, R.drawable.editor_format_json, AppLanguage.text("格式化 JSON"), this::format);
        for (ImageButton button : new ImageButton[]{format, help, undo, redo}) {
            button.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
        }
        tools.addView(format, linear(context, 40, 40));
        tools.addView(help, linear(context, 40, 40));
        tools.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        tools.addView(undo, linear(context, 40, 40));
        tools.addView(redo, linear(context, 40, 40));
        card.addView(tools, linear(context, MATCH, 40));
        addDivider(card);

        FrameLayout documents = new FrameLayout(context);
        request = editor(documents, AppLanguage.text("请求 JSON"));
        response = editor(documents, AppLanguage.text("响应 JSON"));
        card.addView(documents, new LinearLayout.LayoutParams(MATCH, 0, 1));
        addView(card, new LinearLayout.LayoutParams(MATCH, 0, 1));

        LinearLayout keys = new LinearLayout(context);
        String[] symbols = {"{}", "[]", "\"\"", ":", ",", AppLanguage.text("缩进")};
        for (int index = 0; index < symbols.length; index++) {
            String symbol = symbols[index];
            TextView key = tool(symbol, () -> insert(symbol));
            key.setTypeface(android.graphics.Typeface.MONOSPACE);
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(0, dp(context, 38), 1);
            position.setMargins(0, dp(context, 6), index < symbols.length - 1 ? dp(context, 6) : 0, 0);
            key.setBackground(ripple(context, skin.card, 9));
            keys.addView(key, position);
        }
        addView(keys, linear(context, MATCH, WRAP));
        status = text(context, "", 11, skin.hint, false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(context, 8), 0, dp(context, 3));
        addView(status, linear(context, MATCH, WRAP));
        try {
            AdvancedApi.Template template = AdvancedApi.load(preferences, kind);
            savedRequest = template.request().toString(2);
            savedResponse = template.response().toString(2);
            request.loadDocument(savedRequest);
            response.loadDocument(savedResponse);
        } catch (JSONException invalid) {
            notice.accept(AppLanguage.text("配置读取失败，请恢复默认"));
            savedRequest = savedResponse = "";
        }
        request.onChanged(this::updateTools);
        response.onChanged(this::updateTools);
        selectTab(false);
    }

    private void addDivider(LinearLayout card) {
        View divider = new View(getContext());
        divider.setBackgroundColor(colors(getContext()).border);
        card.addView(divider, linear(getContext(), MATCH, 1));
    }

    private TextView tab(String label, Runnable click) {
        TextView button = tool(label, click);
        button.setTextSize(14);
        button.setBackground(null);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
                info.setSelected(host.isSelected());
            }
        });
        return button;
    }

    private TextView tool(String label, Runnable click) {
        TextView button = action(getContext(), label, 0, click);
        button.setTextSize(13);
        return button;
    }

    private ApiJsonInput editor(FrameLayout holder, String label) {
        ApiJsonInput input = (ApiJsonInput) LayoutInflater.from(getContext()).inflate(R.layout.api_json_input, holder, false);
        input.setBackground(null);
        input.setContentDescription(label);
        input.setSaveEnabled(false); // Drafts are saved together with both documents by SettingsPage.
        holder.addView(input, frame(getContext(), MATCH, MATCH, Gravity.TOP));
        return input;
    }

    private ApiJsonInput current() { return showingResponse ? response : request; }

    private void selectTab(boolean selectedResponse) {
        boolean hadFocus = current().hasFocus();
        showingResponse = selectedResponse;
        request.setVisibility(showingResponse ? GONE : VISIBLE);
        response.setVisibility(showingResponse ? VISIBLE : GONE);
        Colors skin = colors(getContext());
        requestTab.setSelected(!showingResponse);
        responseTab.setSelected(showingResponse);
        card.setResponseSelected(showingResponse);
        requestTab.setTextColor(showingResponse ? skin.hint : skin.accentText);
        responseTab.setTextColor(showingResponse ? skin.accentText : skin.hint);
        if (hadFocus) current().requestFocus();
        updateTools();
    }

    private void updateTools() {
        ApiJsonInput input = current();
        undo.setEnabled(input.canUndoEdit());
        redo.setEnabled(input.canRedoEdit());
        undo.setAlpha(undo.isEnabled() ? 1 : 0.28f);
        redo.setAlpha(redo.isEnabled() ? 1 : 0.28f);
        boolean dirtyRequest = !request.getText().toString().equals(savedRequest);
        boolean dirtyResponse = !response.getText().toString().equals(savedResponse);
        requestTab.setText(dirtyRequest ? AppLanguage.text("请求(未保存)") : AppLanguage.text("请求"));
        responseTab.setText(dirtyResponse ? AppLanguage.text("响应(未保存)") : AppLanguage.text("响应"));
        int cursor = Math.max(0, Math.min(input.length(), input.getSelectionStart())), line = 1, column = 1;
        for (int i = 0; i < cursor; i++) {
            if (input.getText().charAt(i) == '\n') { line++; column = 1; }
            else column++;
        }
        status.setText(AppLanguage.text("第 ") + line + AppLanguage.text(" 行，第 ") + column + AppLanguage.text(" 列")
                + ((showingResponse ? dirtyResponse : dirtyRequest) ? AppLanguage.text(" (未保存)") : ""));
    }

    private void format() {
        ApiJsonInput input = current();
        try {
            String formatted = new JSONObject(input.getText().toString()).toString(2);
            if (formatted.equals(input.getText().toString())) return;
            if (formatted.length() > 100_000) { notice.accept(AppLanguage.text("格式化后内容过长，请先精简 JSON")); return; }
            int cursor = Math.max(0, input.getSelectionStart());
            input.getText().replace(0, input.length(), formatted);
            input.setSelection(Math.min(cursor, input.length()));
        } catch (JSONException invalid) {
            notice.accept(AppLanguage.text("JSON 格式有误：") + invalid.getMessage());
        }
    }

    private void insert(String symbol) {
        ApiJsonInput input = current();
        int start = Math.max(0, input.getSelectionStart()), end = Math.max(start, input.getSelectionEnd());
        String value = symbol.equals(AppLanguage.text("缩进")) ? "  " : symbol;
        input.requestFocus();
        input.getText().replace(start, end, value);
        input.setSelection(Math.min(input.length(), start + (value.length() == 2 && !symbol.equals(AppLanguage.text("缩进")) ? 1 : value.length())));
        android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)
                getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }

    private void showHelp() {
        Context context = getContext();
        Colors skin = colors(context);
        TextView help = text(context, AppLanguage.text("""
                占位符

                <API URL> 当前功能的默认完整地址
                <Base URL> 调用管理中的 API 根地址
                <API Key> 已保存的 API Key
                <Model> 当前默认模型
                <Request Body> 应用生成的完整请求体
                <Messages> 含提示词、记忆和历史的消息数组
                <Stream> 流式开关（布尔值）
                <Thinking> 深度思考参数对象
                <Tools> 当前工具数组
                <Title> 自动标题参数对象
                <Query> 本轮用户文字
                <URL> 本轮文字中的第一个链接
                <File> 待上传的文件或录音
                <File Name> 上传文件名
                <Purpose> 文件用途
                <Text> 待朗读文字
                <Voice> 当前音色
                <Language> 默认识别语言 zh

                占位符写在引号内。单独作为字段值时会填入对应的数组、对象或布尔值，嵌入字符串时填入文字。

                请求格式
                mode 为 request 时独立调用接口。联网搜索、链接阅读和自动标题可用 chat_tool，将 body 参数合入聊天请求。
                url 使用 HTTPS。encoding 为 json 或上传文件时的 multipart。上传 body 中应保留一个值为 <File> 的字段。

                响应映射
                json 映射普通响应，event 映射 SSE 数据。左侧为应用需要的字段，右侧为接口返回路径，例如 choices[0].message.content 或 data.text。路径 $ 表示整个 JSON。固定值可写成 {"value":"CNY"}。保持左侧结构可供现有功能读取。
                done 是 SSE 结束标记。format 支持 json、聊天的 sse 和朗读的 pcm。PCM 为单声道 16 位，sample_rate 配置采样率。

                记忆请求需返回含 memories 数组的 JSON 文本，压缩请求需返回 goal、constraints、decisions、progress、open_questions、references。
                独立搜索或阅读响应的 context 为背景文字，sources 为来源数组，各项可含 title、url、snippet、site_name。
                """), 13, skin.hint, false);
        if (AdvancedApi.inputName(kind) != null) {
            String tip = kind == AdvancedApi.Kind.MEMORY ? "记忆提取的 system.content 是可编辑的提示词，按原文发送。保留 <Memory Input>，它会填入已有记忆、本轮用户消息和助手回复。返回 JSON，memories 为新增字符串数组，可选 updates 为 from、to 对象数组，deletions 为旧条目字符串数组。" : "上下文压缩的 system.content 是可编辑的提示词，按原文发送。保留 <Compaction Input>，它会填入旧摘要和待压缩的历史。返回 JSON 对象，goal 为字符串，constraints、decisions、progress、open_questions、references 为字符串数组。";
            help.setText(AppLanguage.text(tip) + "\n\n" + help.getText());
        }
        help.setTextIsSelectable(true);
        android.text.SpannableString instructions = new android.text.SpannableString(help.getText());
        for (String heading : new String[]{AppLanguage.text("占位符"), AppLanguage.text("请求格式"), AppLanguage.text("响应映射")}) {
            int start = instructions.toString().indexOf(heading + "\n");
            if (start < 0) continue;
            int end = start + heading.length();
            instructions.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            instructions.setSpan(new android.text.style.ForegroundColorSpan(skin.dark ? skin.ink : android.graphics.Color.BLACK),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        java.util.regex.Matcher tokens = java.util.regex.Pattern.compile("<[A-Za-z][A-Za-z ]*>").matcher(instructions);
        while (tokens.find()) {
            instructions.setSpan(new android.text.style.ForegroundColorSpan(skin.accentText),
                    tokens.start(), tokens.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            instructions.setSpan(new RoundedPlaceholderSpan(help, skin.dark ? 0x35ffffff : 0x18000000),
                    tokens.start(), tokens.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        help.setText(instructions);
        help.setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 20));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(VERTICAL);
        card.setBackground(round(context, skin.card, 20, 0));
        TextView title = text(context, AppLanguage.text("占位符与格式说明"), 16, skin.ink, true);
        title.setGravity(Gravity.CENTER);
        card.addView(title, linear(context, MATCH, 56));
        ScrollView scroll = new ScrollView(context);
        scroll.addView(help);
        card.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        card.addView(tool(AppLanguage.text("知道了"), dialog::dismiss), linear(context, MATCH, 48));
        dialog.setContentView(card);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
            dialog.getWindow().setLayout(Math.min(dp(context, 520), getResources().getDisplayMetrics().widthPixels - dp(context, 32)),
                    Math.min(dp(context, 580), (int) (getResources().getDisplayMetrics().heightPixels * 0.82f)));
        }
    }

    boolean save() {
        try {
            String requestText = request.getText().toString();
            String responseText = response.getText().toString();
            if (!AdvancedApi.save(preferences, kind, requestText, responseText)) {
                notice.accept(AppLanguage.text("无法保存配置，请重试"));
                return false;
            }
            savedRequest = requestText;
            savedResponse = responseText;
            updateTools();
            notice.accept(AppLanguage.text("已保存"));
            return true;
        } catch (JSONException | IllegalArgumentException invalid) {
            notice.accept(AppLanguage.text("配置无效，请检查 JSON 和字段：") + invalid.getMessage());
            return false;
        }
    }

    void saveDraft(android.os.Bundle state) {
        state.putBoolean("advancedApiResponseTab", showingResponse);
        state.putInt("advancedApiRequestCursor", request.getSelectionStart());
        state.putInt("advancedApiResponseCursor", response.getSelectionStart());
        state.putInt("advancedApiRequestScroll", request.getScrollY());
        state.putInt("advancedApiResponseScroll", response.getScrollY());
        state.putString("advancedApiRequestDraft", request.getText().toString());
        state.putString("advancedApiResponseDraft", response.getText().toString());
        state.putString("advancedApiSavedRequest", savedRequest);
        state.putString("advancedApiSavedResponse", savedResponse);
    }

    void restoreDraft(android.os.Bundle state) {
        if (!state.containsKey("advancedApiRequestDraft")) return;
        request.loadDocument(state.getString("advancedApiRequestDraft", savedRequest));
        response.loadDocument(state.getString("advancedApiResponseDraft", savedResponse));
        savedRequest = state.getString("advancedApiSavedRequest", savedRequest);
        savedResponse = state.getString("advancedApiSavedResponse", savedResponse);
        request.setSelection(Math.max(0, Math.min(request.length(), state.getInt("advancedApiRequestCursor", 0))));
        response.setSelection(Math.max(0, Math.min(response.length(), state.getInt("advancedApiResponseCursor", 0))));
        selectTab(state.getBoolean("advancedApiResponseTab", false));
        post(() -> {
            request.scrollTo(0, state.getInt("advancedApiRequestScroll", 0));
            response.scrollTo(0, state.getInt("advancedApiResponseScroll", 0));
        });
    }

    void leave(Runnable exit) {
        if (request.getText().toString().equals(savedRequest) && response.getText().toString().equals(savedResponse)) {
            exit.run();
            return;
        }
        confirm(AppLanguage.text("是否保存修改？"), AppLanguage.text("保存"), () -> { if (save()) exit.run(); },
                AppLanguage.text("不保存"), exit, true);
    }

    void reset() {
        confirm(AppLanguage.text("是否恢复默认？"), AppLanguage.text("恢复默认"), () -> {
            try {
                AdvancedApi.Template original = AdvancedApi.defaults(kind);
                if (!AdvancedApi.reset(preferences, kind)) {
                    notice.accept(AppLanguage.text("无法恢复默认，请重试"));
                    return;
                }
                savedRequest = original.request().toString(2);
                savedResponse = original.response().toString(2);
                request.loadDocument(savedRequest);
                response.loadDocument(savedResponse);
                updateTools();
                notice.accept(AppLanguage.text("已恢复默认"));
            } catch (JSONException invalid) {
                notice.accept(AppLanguage.text("无法恢复默认"));
            }
        }, AppLanguage.text("取消"), () -> {}, false);
    }

    private void confirm(String title, String positive, Runnable accept, String negative, Runnable decline,
                         boolean cancelButton) {
        if (confirming) return;
        confirming = true;
        Context context = getContext();
        Colors skin = colors(context);
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(context, skin.card, 20, 0));
        TextView heading = text(context, title, 16, skin.ink, true);
        heading.setGravity(Gravity.CENTER);
        card.addView(heading, linear(context, MATCH, 64));
        for (String label : cancelButton ? new String[]{positive, negative, AppLanguage.text("取消")} : new String[]{positive, negative}) {
            TextView button = action(context, label, 0, () -> {
                dialog.dismiss();
                if (label.equals(positive)) accept.run();
                else if (label.equals(negative)) decline.run();
            });
            button.setTextColor(label.equals(positive) ? skin.accentText : skin.hint);
            card.addView(button, linear(context, MATCH, 48));
        }
        dialog.setContentView(card);
        dialog.setOnDismissListener(ignored -> confirming = false);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
            dialog.getWindow().setLayout(Math.min(dp(context, 310), getResources().getDisplayMetrics().widthPixels - dp(context, 40)), WRAP);
        }
    }
}
