package studio.deepsink.study;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Collections;
import java.util.function.IntConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

import static studio.deepsink.study.Ui.*;

final class SettingsPage extends FrameLayout {
    static final int SLIDE_DP = 32;
    private static final String[] APPEARANCES = {"系统", "浅色", "深色"};
    private static final Personalization[] PERSONALIZATIONS = Personalization.values();
    private static final String[] PERSONALIZATION_LABELS = Arrays.stream(PERSONALIZATIONS)
            .map(mode -> mode.label).toArray(String[]::new);

    enum Page {
        MAIN("设置"), ACCOUNT("账号管理"), CALLS("调用管理"),
        DATA("数据管理"), HELP("关于"), FONT_SIZE("字体大小"), API_EDITOR("高级自定义");

        final String title;
        Page(String title) { this.title = title; }

        static Page restore(String name) {
            try { return valueOf(name); }
            catch (IllegalArgumentException invalid) { return MAIN; }
        }
    }

    private enum Field {
        NAME("昵称"), KEY("API Key"), LOCATION("位置");
        final String title;
        Field(String title) { this.title = title; }
    }

    private final Colors skin;
    private final ProfileStore profile;
    private final SharedPreferences preferences;
    private final Runnable back, voice, pickAvatar, profileChanged, locationChanged;
    private final Runnable importHistory, exportHistory, openTopUp, deleteAllHistory, clearCache;
    private final Consumer<ThoughtDisplay> applyThoughtDisplay;
    private final Runnable applyChatFont;
    private final Runnable checkUpdates;
    private final Consumer<String> showNotice;
    private final Consumer<LongConsumer> loadHistorySize, loadCacheSize;
    private final IntConsumer appearanceChanged;
    private final Consumer<Personalization> personalizationChanged;
    private final int appearance;
    private String balance;
    private TextView balanceSummary, storageSummary, cacheSummary;
    private LinearLayout updateRow;
    private View updateDot;
    private boolean updateAvailable;
    private final Personalization personalization;
    private Page page;
    private View content;
    private boolean transitioning;
    private boolean profileRefreshPending;
    private ChatFontSize fontSizeAtEntry;
    private AdvancedApi.Kind editingApi = AdvancedApi.Kind.CHAT;
    private AdvancedApiEditor apiEditor;

    SettingsPage(Context context, int appearance, Personalization personalization, String balance, ProfileStore profile, Page initial,
                 Runnable back, Runnable voice, Runnable pickAvatar, Runnable profileChanged, Runnable locationChanged,
                 IntConsumer appearanceChanged, Consumer<Personalization> personalizationChanged,
                 Runnable importHistory, Runnable exportHistory,
                 Runnable openTopUp, Runnable deleteAllHistory, Consumer<LongConsumer> loadHistorySize,
                 Runnable clearCache, Consumer<LongConsumer> loadCacheSize,
                 Consumer<ThoughtDisplay> applyThoughtDisplay, Runnable applyChatFont, Runnable checkUpdates, Consumer<String> showNotice) {
        super(context);
        skin = colors(context);
        this.profile = profile;
        preferences = context.getSharedPreferences("study", Context.MODE_PRIVATE);
        this.back = back;
        this.voice = voice;
        this.pickAvatar = pickAvatar;
        this.profileChanged = profileChanged;
        this.locationChanged = locationChanged;
        this.appearance = appearance;
        this.personalization = personalization;
        this.balance = balance;
        this.appearanceChanged = appearanceChanged;
        this.personalizationChanged = personalizationChanged;
        this.importHistory = importHistory;
        this.exportHistory = exportHistory;
        this.openTopUp = openTopUp;
        this.deleteAllHistory = deleteAllHistory;
        this.loadHistorySize = loadHistorySize;
        this.clearCache = clearCache;
        this.loadCacheSize = loadCacheSize;
        this.applyThoughtDisplay = applyThoughtDisplay;
        this.applyChatFont = applyChatFont;
        this.checkUpdates = checkUpdates;
        this.showNotice = showNotice;
        setBackgroundColor(skin.subtle);
        setFocusableInTouchMode(true);
        page = initial;
        replacePage();
    }

    Page currentPage() { return page; }

    void saveEditorDraft(android.os.Bundle state) {
        if (page != Page.API_EDITOR || apiEditor == null) return;
        state.putString("advancedApiKind", editingApi.name());
        apiEditor.saveDraft(state);
    }

    void restoreEditorDraft(android.os.Bundle state) {
        if (page != Page.API_EDITOR) return;
        try { editingApi = AdvancedApi.Kind.valueOf(state.getString("advancedApiKind", "CHAT")); }
        catch (IllegalArgumentException invalid) { editingApi = AdvancedApi.Kind.CHAT; }
        replacePage();
        apiEditor.restoreDraft(state);
    }

    void updateBalance(String value) {
        balance = value;
        if (balanceSummary != null) balanceSummary.setText(balanceText());
    }

    void setUpdateAvailable(boolean available) {
        updateAvailable = available;
        if (updateDot == null) return;
        updateDot.setVisibility(available ? View.VISIBLE : View.GONE);
        updateRow.setContentDescription(AppLanguage.text("检查更新，当前版本 ") + BuildConfig.VERSION_NAME
                + (available ? AppLanguage.text("，有新版本") : ""));
    }

    void refreshHistorySize() {
        if (page != Page.DATA || storageSummary == null) return;
        TextView summary = storageSummary;
        loadHistorySize.accept(bytes -> {
            if (page == Page.DATA && summary == storageSummary) {
                summary.setText(bytes < 0 ? "—" : AttachmentPanel.fileSize(bytes));
            }
        });
    }

    void refreshCacheSize() {
        if (page != Page.MAIN || cacheSummary == null) return;
        TextView summary = cacheSummary;
        loadCacheSize.accept(bytes -> {
            if (page == Page.MAIN && summary == cacheSummary) {
                summary.setText(bytes < 0 ? "—" : AttachmentPanel.fileSize(bytes));
            }
        });
    }

    boolean goBack() {
        if (transitioning) return true;
        if (page == Page.MAIN) return false;
        if (page == Page.API_EDITOR) {
            apiEditor.leave(() -> navigate(Page.CALLS, false, null));
            return true;
        }
        boolean fontChanged = page == Page.FONT_SIZE && !ChatFontSize.read(getContext()).equals(fontSizeAtEntry);
        navigate(Page.MAIN, false, fontChanged ? applyChatFont : null);
        return true;
    }

    void profileChanged() {
        if (page != Page.ACCOUNT && page != Page.CALLS) return;
        if (transitioning) profileRefreshPending = true;
        else replacePage();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return transitioning || super.onInterceptTouchEvent(event);
    }

    private void replacePage() {
        removeAllViews();
        content = createPage();
        addView(content, frame(getContext(), MATCH, MATCH, Gravity.TOP));
    }

    private void open(Page next) { navigate(next, true, null); }

    private void navigate(Page next, boolean entering, Runnable onComplete) {
        if (transitioning) return;
        transitioning = true;
        requestFocus();
        if (!entering) getContext().getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(getWindowToken(), 0);
        View previous = content;
        previous.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        page = next;
        content = createPage();
        addView(content, frame(getContext(), MATCH, MATCH, Gravity.TOP));
        if (!entering) previous.bringToFront();
        View animated = entering ? content : previous;
        animated.setTranslationX(entering ? dp(getContext(), SLIDE_DP) : 0);
        animated.setAlpha(entering ? 0 : 1);
        animated.animate().translationX(entering ? 0 : dp(getContext(), SLIDE_DP))
                .alpha(entering ? 1 : 0).setDuration(entering ? 235 : 195).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    removeView(previous);
                    transitioning = false;
                    if (profileRefreshPending) {
                        profileRefreshPending = false;
                        replacePage();
                    }
                    if (onComplete != null) onComplete.run();
                }).start();
    }

    private LinearLayout createPage() {
        Context c = getContext();
        LinearLayout screen = new LinearLayout(c);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(skin.subtle);
        FrameLayout top = new FrameLayout(c);
        TextView title = text(c, AppLanguage.text(page == Page.API_EDITOR ? editingApi.title : page.title), 16, skin.ink, true);
        if (page == Page.API_EDITOR) title.setPadding(dp(c, 95), 0, dp(c, 95), 0);
        title.setGravity(Gravity.CENTER);
        top.addView(title, frame(c, MATCH, MATCH, Gravity.CENTER));
        ImageButton returnButton = icon(c, R.drawable.study_back, AppLanguage.text("返回"), () -> {
            if (!goBack()) back.run();
        });
        returnButton.setBackground(ripple(c, skin.dark ? skin.card : 0xffeeeeef, 18));
        returnButton.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        FrameLayout.LayoutParams returnPosition = frame(c, 32, 32, Gravity.START | Gravity.CENTER_VERTICAL);
        returnPosition.leftMargin = dp(c, 13);
        top.addView(returnButton, returnPosition);
        screen.addView(top, linear(c, MATCH, 49));
        if (page == Page.API_EDITOR) {
            apiEditor = new AdvancedApiEditor(c, editingApi, preferences, showNotice);
            ImageButton save = glyphButton(c, R.drawable.settings_save, AppLanguage.text("保存"), apiEditor::save);
            var savePosition = frame(c, 42, 42, Gravity.END | Gravity.CENTER_VERTICAL);
            savePosition.rightMargin = dp(c, 8);
            top.addView(save, savePosition);
            ImageButton reset = glyphButton(c, R.drawable.reply_regenerate, AppLanguage.text("恢复默认"), apiEditor::reset);
            var resetPosition = frame(c, 42, 42, Gravity.END | Gravity.CENTER_VERTICAL);
            resetPosition.rightMargin = dp(c, 50);
            top.addView(reset, resetPosition);
            screen.addView(apiEditor, new LinearLayout.LayoutParams(MATCH, 0, 1));
            return screen;
        }
        if (page == Page.FONT_SIZE) {
            fontSizeAtEntry = ChatFontSize.read(c);
            screen.addView(new FontSizePage(c),
                    new LinearLayout.LayoutParams(MATCH, 0, 1));
            return screen;
        }

        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(c, 13), 0, dp(c, 13), dp(c, 19));
        scroll.addView(body, frame(c, MATCH, WRAP, Gravity.TOP));
        screen.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));

        switch (page) {
            case MAIN -> showMain(body);
            case ACCOUNT -> showAccount(body);
            case CALLS -> showCalls(body);
            case DATA -> {
                LinearLayout backup = group(body, AppLanguage.text("历史对话"));
                row(backup, 0, AppLanguage.text("导入历史对话"), "", importHistory);
                row(backup, 0, AppLanguage.text("导出历史对话"), "", exportHistory);
                storageSummary = summary("…");
                storageSummary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                row(group(body, ""), 0, AppLanguage.text("删除所有历史对话"), skin.dark ? 0xffff7275 : 0xffc93336,
                        storageSummary, false, deleteAllHistory);
                refreshHistorySize();
            }
            case HELP -> AboutPage.addTo(body, showNotice);
        }
        return screen;
    }

    private void showMain(LinearLayout body) {
        LinearLayout account = group(body, AppLanguage.text("账户"));
        row(account, R.drawable.study_account, AppLanguage.text("账号管理"), "", () -> open(Page.ACCOUNT));
        row(account, R.drawable.ds_source_link, Page.CALLS.title, "", () -> open(Page.CALLS));
        row(account, R.drawable.study_data, AppLanguage.text("数据管理"), "", () -> open(Page.DATA));
        balanceSummary = summary(balanceText());
        balanceSummary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        balanceSummary.setPaddingRelative(0, 0, dp(getContext(), 4), 0);
        row(account, R.drawable.settings_wallet, AppLanguage.text("余额管理"), skin.ink, balanceSummary, false, openTopUp);
        LinearLayout app = group(body, AppLanguage.text("应用"));
        row(app, R.drawable.settings_language, AppLanguage.text("语言"), AppLanguage.summary(getContext()), this::showLanguageChoice);
        row(app, skin.dark ? R.drawable.settings_moon : R.drawable.settings_sun,
                AppLanguage.text("外观"), APPEARANCES[appearance], () -> showChoice(AppLanguage.text("外观"), APPEARANCES, appearance, appearanceChanged));
        row(app, R.drawable.settings_font_size, AppLanguage.text("字体大小"), ChatFontSize.read(getContext()).summary(),
                () -> open(Page.FONT_SIZE));
        TextView thoughtSummary = summary(AppLanguage.text(ThoughtDisplay.read(preferences).label));
        row(app, R.drawable.ds_think, AppLanguage.text("思考过程"), thoughtSummary,
                () -> showThoughtChoice(thoughtSummary));
        row(app, R.drawable.settings_personalization, AppLanguage.text("个性化"), AppLanguage.text(personalization.label),
                () -> showChoice(AppLanguage.text("个性化"), PERSONALIZATION_LABELS, personalization.ordinal(),
                        index -> personalizationChanged.accept(PERSONALIZATIONS[index])));
        cacheSummary = summary("…");
        cacheSummary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row(app, R.drawable.history_trash, AppLanguage.text("清除缓存"), skin.ink, cacheSummary, false, clearCache);
        refreshCacheSize();
        row(group(body, AppLanguage.text("语音")), R.drawable.ds_read_aloud, AppLanguage.text("朗读音色"), "", voice);
        LinearLayout about = group(body, AppLanguage.text("其他"));
        row(about, R.drawable.settings_help, AppLanguage.text("关于"), "", () -> open(Page.HELP));
        TextView version = summary(BuildConfig.VERSION_NAME);
        version.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        version.setPaddingRelative(0, 0, dp(getContext(), 4), 0);
        updateRow = row(about, R.drawable.settings_info, AppLanguage.text("检查更新"), skin.ink, version, false, checkUpdates);
        updateDot = new View(getContext());
        updateDot.setBackground(round(getContext(), 0xffdf504d, 3, 0));
        updateDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var dotLayout = linear(getContext(), 6, 6);
        dotLayout.setMarginEnd(dp(getContext(), 7));
        updateRow.addView(updateDot, updateRow.getChildCount() - 1, dotLayout);
        setUpdateAvailable(updateAvailable);
    }

    private void showAccount(LinearLayout body) {
        Context c = getContext();
        LinearLayout account = group(body, AppLanguage.text("账户"));
        LinearLayout avatarRow = row(account, R.drawable.study_account, AppLanguage.text("头像"), "", pickAvatar);
        FrameLayout avatar = new FrameLayout(c);
        showAvatar(avatar, profile.avatar());
        avatarRow.addView(avatar, avatarRow.getChildCount() - 1, linear(c, 28, 28));
        row(account, R.drawable.history_rename, AppLanguage.text("昵称"), profile.name(), () -> showTextEditor(Field.NAME));
        row(account, R.drawable.settings_location, AppLanguage.text("位置"), profile.locationSummary(), this::showLocationChoice);
    }

    private void showCalls(LinearLayout body) {
        LinearLayout api = group(body, AppLanguage.text("接口设置"));
        row(api, R.drawable.ds_source_link, AppLanguage.text("API 接口"), profile.endpoint(), null);
        row(api, R.drawable.settings_security, Field.KEY.title, profile.hasKey() ? AppLanguage.text("已设置") : AppLanguage.text("未设置"),
                () -> showTextEditor(Field.KEY));

        LinearLayout features = group(body, AppLanguage.text("功能设置"));
        addFeatureSwitch(features, AppLanguage.text("发送日期、位置和语言"), ProfileStore.SEND_REMINDER,
                AppLanguage.text("位置按账号管理中的设置发送"));
        TextView promptStatus = summary(profile.globalPrompt().isEmpty() ? AppLanguage.text("未设置") : AppLanguage.text("已设置"));
        row(features, 0, AppLanguage.text("全局提示词"), promptStatus, () -> showGlobalPromptEditor(promptStatus));
        addFeatureSwitch(features, AppLanguage.text("会话提示词"), ProfileStore.SESSION_PROMPT_ENABLED, AppLanguage.text("可在会话菜单中管理"));
        addFeatureSwitch(features, AppLanguage.text("会话记忆"), ProfileStore.SESSION_MEMORY_ENABLED,
                AppLanguage.text("可在会话菜单中管理，将带来额外的token消耗"));
        addFeatureSwitch(features, AppLanguage.text("自动压缩上下文"), ContextCompaction.AUTO_ENABLED, AppLanguage.text("将带来额外的token消耗"));
        showAdvancedApi(body);
    }

    private void showAdvancedApi(LinearLayout body) {
        Context c = getContext();
        LinearLayout card = group(body, AppLanguage.text("高级自定义（实验性）"));
        Switch enabled = new Switch(c);
        enabled.setText(AppLanguage.text("启用高级自定义"));
        enabled.setTextSize(15);
        enabled.setTextColor(skin.ink);
        enabled.setGravity(Gravity.CENTER_VERTICAL);
        enabled.setMinHeight(dp(c, 46));
        enabled.setPaddingRelative(dp(c, 15), 0, dp(c, 15), 0);
        enabled.setSwitchPadding(dp(c, 10));
        tintSwitch(enabled, skin);
        card.addView(enabled, linear(c, MATCH, WRAP));
        LinearLayout options = new LinearLayout(c);
        options.setOrientation(LinearLayout.VERTICAL);
        for (AdvancedApi.Kind kind : AdvancedApi.Kind.values()) {
            TextView status = summary(AdvancedApi.customized(preferences, kind) ? AppLanguage.text("自定义") : AppLanguage.text("默认"));
            status.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            status.setPaddingRelative(0, 0, dp(c, 6), 0);
            row(options, 0, kind.title, status, () -> {
                editingApi = kind;
                open(Page.API_EDITOR);
            });
        }
        card.addView(options, linear(c, MATCH, WRAP));
        boolean initial = preferences.getBoolean(AdvancedApi.ENABLED, false);
        enabled.setChecked(initial);
        options.setVisibility(initial ? VISIBLE : GONE);
        enabled.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(AdvancedApi.ENABLED, checked).apply();
            showNotice.accept(checked ? AppLanguage.text("对应功能将被覆盖") : AppLanguage.text("对应功能恢复默认"));
            android.transition.TransitionManager.beginDelayedTransition(card,
                    new android.transition.AutoTransition().setDuration(195));
            options.setVisibility(checked ? VISIBLE : GONE);
        });
    }

    private void addFeatureSwitch(LinearLayout parent, String title, String preference, String enabledNotice) {
        Context c = getContext();
        Switch toggle = new Switch(c);
        toggle.setText(title);
        toggle.setTextSize(15);
        toggle.setTextColor(skin.ink);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setMinHeight(dp(c, 46));
        toggle.setPaddingRelative(dp(c, 15), 0, dp(c, 15), 0);
        toggle.setSwitchPadding(dp(c, 10));
        toggle.setBackground(ripple(c, 0, 12));
        tintSwitch(toggle, skin);
        toggle.setChecked(preferences.getBoolean(preference, ProfileStore.SEND_REMINDER.equals(preference)));
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            preferences.edit().putBoolean(preference, enabled).apply();
            if (enabled) showNotice.accept(enabledNotice);
        });
        parent.addView(toggle, linear(c, MATCH, WRAP));
    }

    private void showGlobalPromptEditor(TextView status) {
        showPromptEditor(this, AppLanguage.text("全局提示词"),
                Collections.singletonList(new PromptField(AppLanguage.text("全局提示词"), profile.globalPrompt(), 10)), values -> {
                    String value = values.get(0);
                    profile.saveGlobalPrompt(value);
                    status.setText(value.isEmpty() ? AppLanguage.text("未设置") : AppLanguage.text("已设置"));
                });
    }

    record PromptField(String label, String value, int lines) {}

    static void showPromptEditor(View parent, String title, List<PromptField> fields, Consumer<List<String>> onSave) {
        Context c = parent.getContext();
        Colors skin = colors(c);
        Dialog dialog = new Dialog(c);
        LinearLayout body = dialogCard(c, title);
        LinearLayout form = new LinearLayout(c);
        form.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(form, frame(c, MATCH, WRAP, Gravity.TOP));
        var position = new LinearLayout.LayoutParams(MATCH, WRAP, 1);
        position.leftMargin = position.rightMargin = dp(c, 18);
        body.addView(scroll, position);
        List<EditText> inputs = new ArrayList<>(fields.size());
        boolean combined = fields.size() > 1;
        for (PromptField field : fields) {
            if (combined) {
                TextView label = text(c, AppLanguage.text(field.label()), 13, skin.ink, true);
                label.setPadding(dp(c, 1), inputs.isEmpty() ? 0 : dp(c, 9), 0, dp(c, 5));
                form.addView(label, linear(c, MATCH, WRAP));
            }
            EditText input = (EditText) LayoutInflater.from(c).inflate(R.layout.prompt_editor_input, form, false);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setLines(field.lines());
            input.setTextSize(15);
            input.setTextColor(skin.ink);
            input.setHintTextColor(skin.hint);
            input.setHint(AppLanguage.text("输入") + AppLanguage.text(field.label()));
            input.setText(field.value());
            input.setSelection(input.length());
            input.setBackground(round(c, skin.subtle, 12, skin.border));
            input.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
            input.setOnTouchListener(new View.OnTouchListener() {
                private float previousY;

                @Override public boolean onTouch(View view, MotionEvent event) {
                    int action = event.getActionMasked();
                    float y = event.getY();
                    if (action == MotionEvent.ACTION_DOWN) {
                        view.getParent().requestDisallowInterceptTouchEvent(
                                view.canScrollVertically(-1) || view.canScrollVertically(1));
                    } else if (action == MotionEvent.ACTION_MOVE && y != previousY) {
                        view.getParent().requestDisallowInterceptTouchEvent(
                                view.canScrollVertically(y > previousY ? -1 : 1));
                    }
                    previousY = y;
                    return false;
                }
            });
            form.addView(input, linear(c, MATCH, WRAP));
            inputs.add(input);
        }

        LinearLayout controls = new LinearLayout(c);
        var actions = linear(c, MATCH, 54);
        actions.topMargin = dp(c, 9);
        body.addView(controls, actions);
        TextView cancel = action(c, AppLanguage.text("取消"), 0, dialog::dismiss);
        cancel.setTextColor(skin.hint);
        controls.addView(cancel, new LinearLayout.LayoutParams(0, MATCH, 1));
        TextView save = action(c, AppLanguage.text("保存"), 0, () -> {
            List<String> values = new ArrayList<>(inputs.size());
            for (EditText input : inputs) values.add(input.getText().toString().trim());
            onSave.accept(values);
            dialog.dismiss();
        });
        save.setTextColor(skin.accentText);
        controls.addView(save, new LinearLayout.LayoutParams(0, MATCH, 1));
        inputs.get(0).requestFocus();
        showCardDialog(parent, dialog, body, true);
    }

    private void showTextEditor(Field field) {
        Context c = getContext();
        boolean key = field == Field.KEY;
        boolean location = field == Field.LOCATION;
        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setTextColor(skin.ink);
        input.setHintTextColor(skin.hint);
        input.setContentDescription(AppLanguage.text(field.title));
        input.setInputType(InputType.TYPE_CLASS_TEXT | (key ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(key ? 4096 : location ? 120 : 32)});
        input.setSaveEnabled(false);
        input.setHint(key ? (profile.hasKey() ? AppLanguage.text("输入新密钥以替换") : AppLanguage.text("输入 API Key"))
                : location ? AppLanguage.text("例如：北京市、上海市") : profile.defaultName());
        if (!key) input.setText(location ? profile.customLocation() : profile.name());
        input.setSelectAllOnFocus(true);
        Dialog dialog = new Dialog(c);
        LinearLayout body = dialogCard(field.title);
        input.setBackground(round(c, skin.subtle, 12, skin.border));
        input.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        LinearLayout.LayoutParams inputLayout = linear(c, MATCH, 47);
        inputLayout.leftMargin = inputLayout.rightMargin = dp(c, 18);
        body.addView(input, inputLayout);

        LinearLayout controls = new LinearLayout(c);
        LinearLayout.LayoutParams actionsLayout = linear(c, MATCH, 54);
        actionsLayout.topMargin = dp(c, 9);
        body.addView(controls, actionsLayout);
        if (key && profile.hasKey()) {
            TextView clear = action(c, AppLanguage.text("清除"), 0, () -> {
                profile.saveKey("");
                dialog.dismiss();
                profileChanged.run();
            });
            clear.setTextColor(skin.hint);
            controls.addView(clear, new LinearLayout.LayoutParams(0, MATCH, 1));
        }
        TextView cancel = action(c, AppLanguage.text("取消"), 0, dialog::dismiss);
        cancel.setTextColor(skin.hint);
        controls.addView(cancel, new LinearLayout.LayoutParams(0, MATCH, 1));
        TextView save = action(c, AppLanguage.text("保存"), 0, () -> {
            String value = input.getText().toString().trim();
            if (key && !value.isEmpty() && !profile.saveKey(value)) {
                input.setError(AppLanguage.text("无法保存 API Key"));
                return;
            }
            if (location && value.isEmpty()) { input.setError(AppLanguage.text("请输入位置，或选择关")); return; }
            if (location) profile.saveCustomLocation(value);
            if (field == Field.NAME) profile.saveName(value);
            input.setText("");
            dialog.dismiss();
            if (location) locationChanged.run(); else profileChanged.run();
        });
        save.setTextColor(skin.accentText);
        controls.addView(save, new LinearLayout.LayoutParams(0, MATCH, 1));
        if (key) dialog.setOnDismissListener(ignored -> input.setText(""));
        input.requestFocus();
        showCardDialog(dialog, body, true);
    }

    private void showThoughtChoice(TextView summary) {
        ThoughtDisplay[] modes = ThoughtDisplay.values();
        String[] labels = Arrays.stream(modes).map(mode -> mode.label).toArray(String[]::new);
        showChoice(AppLanguage.text("思考过程"), labels, ThoughtDisplay.read(preferences).ordinal(), index -> {
            ThoughtDisplay selected = modes[index];
            selected.save(preferences);
            summary.setText(AppLanguage.text(selected.label));
            applyThoughtDisplay.accept(selected);
        });
    }

    private void showLanguageChoice() {
        showChoice(AppLanguage.text("语言"), new String[]{AppLanguage.text("系统"), "中文（简体中文）", "English"},
                AppLanguage.mode(getContext()), selected -> {
                    AppLanguage.save(getContext(), selected);
                    applyChatFont.run();
                });
    }

    private void showLocationChoice() {
        ProfileStore.LocationMode[] modes = ProfileStore.LocationMode.values();
        String[] labels = Arrays.stream(modes).map(mode -> mode.label).toArray(String[]::new);
        showChoice(AppLanguage.text("位置"), labels, profile.locationMode().ordinal(), selection -> {
            ProfileStore.LocationMode mode = modes[selection];
            if (mode == ProfileStore.LocationMode.CUSTOM) showTextEditor(Field.LOCATION);
            else {
                profile.saveLocationMode(mode);
                locationChanged.run();
            }
        }, true);
    }

    private void showChoice(String title, String[] entries, int current, IntConsumer onChanged) {
        showChoice(title, entries, current, onChanged, false);
    }

    private void showChoice(String title, String[] entries, int current, IntConsumer onChanged, boolean repeatSelection) {
        Context c = getContext();
        Dialog dialog = new Dialog(c);
        LinearLayout body = dialogCard(title);
        RadioGroup group = new RadioGroup(c);
        group.setPadding(dp(c, 19), 0, dp(c, 18), 0);
        int[] ids = new int[entries.length];
        for (int index = 0; index < entries.length; index++) {
            RadioButton option = new RadioButton(c);
            option.setId(ids[index] = View.generateViewId());
            option.setText(AppLanguage.text(entries[index]));
            option.setTextSize(15);
            option.setTextColor(skin.ink);
            option.setButtonTintList(ColorStateList.valueOf(skin.ink));
            option.setCompoundDrawablePadding(dp(c, 11));
            group.addView(option, new RadioGroup.LayoutParams(MATCH, dp(c, 52)));
        }
        group.check(ids[current]);
        body.addView(group, linear(c, MATCH, WRAP));
        TextView confirm = action(c, AppLanguage.text("确认"), 0, () -> {
            int selection = group.getCheckedRadioButtonId();
            dialog.dismiss();
            for (int index = 0; index < ids.length; index++) {
                if (ids[index] == selection && (index != current || repeatSelection)) onChanged.accept(index);
            }
        });
        confirm.setTextColor(skin.accentText);
        body.addView(confirm, linear(c, MATCH, 54));
        showCardDialog(dialog, body, false);
    }

    private LinearLayout dialogCard(String label) {
        return dialogCard(getContext(), label);
    }

    static LinearLayout dialogCard(Context c, String label) {
        return dialogCard(c, text(c, AppLanguage.text(label), 16, colors(c).ink, true));
    }

    static LinearLayout dialogCard(Context c, TextView title) {
        Colors skin = colors(c);
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackground(round(c, skin.card, 20, 0));
        body.setClipToOutline(true);
        title.setGravity(Gravity.CENTER);
        body.addView(title, linear(c, MATCH, 61));
        return body;
    }

    private void showCardDialog(Dialog dialog, LinearLayout body, boolean showKeyboard) {
        showCardDialog(this, dialog, body, showKeyboard);
    }

    static void showCardDialog(View parent, Dialog dialog, LinearLayout body, boolean showKeyboard) {
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(body);
        if (showKeyboard && dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(.58f);
            dialog.getWindow().setLayout(Math.min(dp(parent.getContext(), 310), Math.round(parent.getWidth() * .78f)), WRAP);
        }
    }

    private String balanceText() { return balance.isEmpty() ? AppLanguage.text("余额—") : balance; }

    private LinearLayout group(LinearLayout body, String title) {
        Context c = getContext();
        if (!title.isEmpty()) {
            TextView label = text(c, title, 12, skin.hint, false);
            label.setPadding(dp(c, 15), 0, 0, 0);
            LinearLayout.LayoutParams labelParams = linear(c, MATCH, 24);
            labelParams.topMargin = dp(c, body.getChildCount() == 0 ? 0 : 15);
            body.addView(label, labelParams);
        }
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(c, skin.card, 16, 0));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams cardParams = linear(c, MATCH, WRAP);
        if (title.isEmpty()) cardParams.topMargin = dp(c, 15);
        body.addView(card, cardParams);
        return card;
    }

    private LinearLayout row(LinearLayout parent, int icon, String title, String value, Runnable tap) {
        return row(parent, icon, title, value.isEmpty() ? null : summary(value), tap);
    }

    private TextView summary(String value) {
        Context c = getContext();
        TextView summary = text(c, value, 14, skin.hint, false);
        summary.setSingleLine(true);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setMaxWidth(dp(c, 176));
        return summary;
    }

    private LinearLayout row(LinearLayout parent, int icon, String title, TextView summary, Runnable tap) {
        return row(parent, icon, title, skin.ink, summary, tap != null, tap);
    }

    private LinearLayout row(LinearLayout parent, int icon, String title, int titleColor, TextView summary,
                             boolean chevron, Runnable tap) {
        Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 15), 0, dp(c, 10), 0);
        if (icon != 0) {
            ImageView symbol = image(icon, skin.ink);
            LinearLayout.LayoutParams symbolParams = linear(c, 22, 22);
            symbolParams.rightMargin = dp(c, 8);
            row.addView(symbol, symbolParams);
        }
        row.addView(text(c, AppLanguage.text(title), 15, titleColor, false), new LinearLayout.LayoutParams(0, MATCH, 1));
        if (summary != null) row.addView(summary, linear(c, WRAP, MATCH));
        if (chevron) row.addView(image(R.drawable.study_next, skin.hint), linear(c, 16, 16));
        row.setBackground(ripple(c, 0, 12));
        if (tap != null) row.setOnClickListener(v -> tap.run());
        else row.setClickable(true);
        parent.addView(row, linear(c, MATCH, 46));
        return row;
    }

    private ImageView image(int icon, int tint) {
        ImageView image = new ImageView(getContext());
        image.setImageResource(icon);
        image.setColorFilter(tint);
        return image;
    }
}
