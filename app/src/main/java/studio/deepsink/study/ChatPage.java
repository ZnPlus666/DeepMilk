package studio.deepsink.study;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.SystemClock;
import android.os.Build;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.io.ByteArrayOutputStream;
import java.io.File;
import android.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static studio.deepsink.study.Ui.*;

final class ChatPage extends FrameLayout {
    private enum ComposerMode { VOICE, SEND, ATTACHMENTS, STOP }
    static final int COMPOSER_ACTION_HEIGHT_DP = 39;
    static final int COMPOSER_ACTION_WIDTH_DP = 34;
    private static final int COMPOSER_DISC_DIAMETER_DP = 31;
    static final int COMPOSER_SIDE_MARGIN_DP = 11;
    private static final int COMPOSER_CORNER_DP = 26;
    private static final int COMPOSER_START_PADDING_DP = 9;
    private static final int COMPOSER_END_PADDING_DP = 6;
    static final int ATTACHMENT_SUGGESTIONS_HEIGHT_DP = 42;
    private static final int MESSAGE_SMALL_CORNER_DP = 4;
    private static final String VERSION_CONTROLS = "version-controls";
    private static final int MESSAGE_PAGE = 24;
    private static final int MESSAGE_WINDOW = 96;
    private static final List<String> WELCOME_MESSAGES = List.of(
            "你好，有什么我能帮你的吗？",
            "嗨！今天想聊些什么？",
            "欢迎回来，随时开始吧");
    private static final String DEFAULT_BRAND_WELCOME = "全网呼叫奶家人！";
    private static final Pattern WEB_LINK = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s<>]+");

    interface Actions {
        void openHistory();
        void pickAttachment(AttachmentPanel.Source source);
        void refreshRecentPhotos();
        boolean ensureMicrophonePermission();
        void loadPreviewPhoto(Uri uri, Consumer<Bitmap> onLoaded);
        void prepareChatMedia(List<AttachmentPanel.Item> selected, Consumer<List<ChatStore.Media>> done);
        void onHistoryChanged();
        void showNotice(String message);
    }

    private final ChatStore store;
    private ThoughtDisplay thoughtDisplay;
    private final ProfileStore profile;
    private final boolean milkWording;
    private final Actions actions;
    private final Colors skin;
    private final ChatMarkdown markdown;
    private final int replyInk;
    private final int replyHint;
    private final int thoughtInk;
    private final ScrollView scroll;
    private final ReplyJumpButton jumpLatest;
    private final View scrollThumb;
    private final Runnable fadeScrollThumb = () -> fadeScrollIndicator();
    private final Rect scrollTouchBounds = new Rect();
    private float scrollTouchX, scrollTouchY;
    private boolean trackingScrollTouch, draggingScrollThumb, editingMessageTouch;
    private boolean keyboardVisible;
    private final LinearLayout messages;
    private final View welcome;
    private final TextView welcomeMessage;
    private final TextView title;
    private final HorizontalScrollView attachedFiles;
    private final LinearLayout attachmentChips;
    private final HorizontalScrollView attachmentSuggestions;
    private final View editTip;
    private final View inputHoldTarget;
    private final TextView pressPad;
    private final View voiceDivider;
    private final EditText input;
    private final ImageButton toggleVoice;
    private final ImageButton sendButton;
    private final FrameLayout composerActions;
    private final int actionGapDp;
    private final RecordingFeedback recording;
    private final AttachmentPanel attachmentPanel;
    private final ImageButton attachButton;
    private final ReadAloudIcon readAloud;
    private final ReplySpeech replySpeech;
    private ImageButton readingReply;
    private ChatStore.Message readingMessage;
    private boolean readingStarted;
    private DeepSeekClient.Request speechPlayback;
    private long readingGeneration;
    private boolean automaticReading;
    private VoiceCapture voiceCapture;
    private VoiceRecognitionPanel voiceStatus;
    private long voiceGeneration;
    private final int[] screenPosition = new int[2];
    private final VoiceHold placeholderHold;
    private final VoiceHold padHold;
    private final GestureDetector outsideInputTap;
    private final Runnable nextChunk = this::renderChunk;
    private ChatStore.Session session;
    private ChatStore.Message response;
    private TextView responseView;
    private PromptEdit promptEdit;
    private float editShade;
    private ValueAnimator editShadeAnimation;
    private int firstDisplayed;
    private boolean pagingMessages;
    private int pageGeneration;
    private final ExecutorService conversationReader = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnailReader = Executors.newSingleThreadExecutor();
    private Future<?> pendingConversation;
    private long conversationRequest;
    private boolean closed;
    private long replyStart;
    private String replyText;
    private int replyCodePoints;
    private boolean generatingVersion;
    private boolean resumingVersion;
    private boolean followLatest = true;
    private boolean applyingLatest;
    private boolean easingReplyTail;
    private boolean replyFramePosted;
    private final Runnable followReplyFrame = this::advanceReplyFollow;
    private boolean jumpingToLatest;
    private final Runnable finishJump = this::finishScrollJump;
    private VersionAnchor versionAnchor;
    private ViewportAnchor replyResizeAnchor;
    private long viewportGesture;
    private boolean drawerMoving;
    private boolean showSessionAtBottom;
    private boolean showSessionAtTop;
    private View historyMatchRow;
    private boolean alignHistoryMatch;
    private float historyHighlight;
    private ValueAnimator historyHighlightAnimation;
    private ValueAnimator composerWidthAnimation;
    private ComposerMode composerMode;
    private int voiceIcon = R.drawable.ds_voice;
    private final Set<AttachmentPanel.Item> attachments = new LinkedHashSet<>();
    private final List<AttachmentPanel.Item> recentAttachments = new ArrayList<>();
    private final HashMap<AttachmentPanel.Item, Long> attachmentEntrance = new HashMap<>();
    private boolean voiceMode;
    private final ComposerModeButton think, search;
    private boolean attachmentsExpanded;
    private boolean recordingActive;
    private Object preparingPhotos;
    private boolean connectedPreviously;
    private static final String THINKING_PREFERENCE = "deepThinking";
    private static final String SEARCH_PREFERENCE = "smartSearch";
    static final List<String> PHOTO_SUGGESTIONS = java.util.Arrays.asList("这是什么", "分析一下", "怎么办", "解释一下");
    private ValueAnimator attachmentAnimation;
    private ValueAnimator composerAttachmentAnimation;
    private int fileRowTarget, suggestionRowTarget;

    private record PromptEdit(ChatStore.Message message, View row, String draft,
                              int selectionStart, int selectionEnd, boolean voice, int scrollY, boolean follow,
                              List<AttachmentPanel.Item> draftAttachments,
                              LinkedHashMap<AttachmentPanel.Item, ChatStore.Media> originals) {}

    private record VersionAnchor(View row, int bottomOffset) {}
    private record ViewportAnchor(View row, int topOffset) {}

    ChatPage(Context c, ChatStore store, ProfileStore profile, String restoreId, Actions actions) {
        super(c);
        this.store = store;
        thoughtDisplay = ThoughtDisplay.read(store.preferences);
        this.profile = profile;
        milkWording = profile.personalization() == Personalization.DEEP_MILK;
        this.actions = actions;
        skin = colors(c);
        markdown = new ChatMarkdown(c, this::openBrowser, this::showNotice, this::keepReplyResizeAnchor);
        replyInk = skin.dark ? 0xffe3e3e5 : skin.ink;
        replyHint = skin.dark ? 0xff909090 : skin.hint;
        thoughtInk = skin.dark ? 0xffb9b9b9 : skin.hint;
        replySpeech = new ReplySpeech(c);
        actionGapDp = composerActionGap(c);
        store.replies.observe(this);
        session = store.createSession();
        store.openedConversation(session);
        setClickable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(skin.page);

        LinearLayout page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        addView(page, frame(c, MATCH, MATCH, Gravity.TOP));

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(c, 3), 0, dp(c, 2), 0);
        ImageButton history = glyphButton(c, R.drawable.ds_menu, AppLanguage.text("打开历史对话"), actions::openHistory);
        history.setPadding(dp(c, 11), dp(c, 10), dp(c, 11), dp(c, 10));
        header.addView(history, linear(c, 48, 48));
        FrameLayout headerCenter = new FrameLayout(c);
        header.addView(headerCenter, new LinearLayout.LayoutParams(0, dp(c, 48), 1));
        title = text(c, "", 15, replyInk, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setOnClickListener(v -> jumpToTop());
        GestureDetector titleTap = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override public boolean onDoubleTapEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) title.performClick();
                return true;
            }
        });
        titleTap.setIsLongpressEnabled(false);
        title.setOnTouchListener((v, event) -> {
            titleTap.onTouchEvent(event);
            return true;
        });
        headerCenter.addView(title, frame(c, MATCH, MATCH, Gravity.CENTER));
        readAloud = new ReadAloudIcon(c);
        ImageButton speaker = glyphButton(c, readAloud, AppLanguage.text("开启自动朗读"), () -> {});
        speaker.setPadding(dp(c, 11), dp(c, 10), dp(c, 11), dp(c, 10));
        speaker.setOnClickListener(v -> {
            boolean muted = readAloud.toggleMuted();
            if (muted && automaticReading) stopReadingReply();
            speaker.setContentDescription(muted ? AppLanguage.text("开启自动朗读") : AppLanguage.text("关闭自动朗读"));
            showNotice(muted ? AppLanguage.text("已关闭自动朗读") : AppLanguage.text("已开启自动朗读"));
        });
        header.addView(speaker, linear(c, 48, 48));
        ImageButton newChat = glyphButton(c, R.drawable.ds_new_chat, AppLanguage.text("开启新对话"), this::newChat);
        newChat.setPadding(dp(c, 11), dp(c, 10), dp(c, 11), dp(c, 10));
        header.addView(newChat, linear(c, 48, 48));
        page.addView(header, linear(c, MATCH, 48));

        FrameLayout body = new FrameLayout(c);
        page.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1));
        scroll = new ScrollView(c) {
            private final ReplyScrollGesture gesture = new ReplyScrollGesture(
                    ViewConfiguration.get(c).getScaledTouchSlop());
            private Integer restoreRichFocusY;

            @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        restoreRichFocusY = null;
                        float x = event.getX(), y = event.getY();
                        int child = HistoryDrawer.gestureAt(this,x,y);
                        return gesture.down(x,y,child == HistoryDrawer.HORIZONTAL_CONTENT,
                                child == HistoryDrawer.SELECTION_HANDLE,super.onInterceptTouchEvent(event));
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        if (gesture.deferToChild(event.getX(),event.getY())) return false;
                    }
                    case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> gesture.clear();
                }
                return super.onInterceptTouchEvent(event);
            }

            @Override public void requestDisallowInterceptTouchEvent(boolean disallow) {
                // WebView can claim a scrollable region before the swipe direction is clear.
                // Keep observing movement. Selection handles still own their entire gesture.
                if (disallow && gesture.decidingTableDrag()) return;
                super.requestDisallowInterceptTouchEvent(disallow);
            }

            @Override public void requestChildFocus(View child, View focused) {
                if (!(focused instanceof ChatRichText)) {
                    restoreRichFocusY = null;
                    super.requestChildFocus(child, focused);
                    return;
                }
                int oldY = getScrollY();
                restoreRichFocusY = oldY;
                boolean wasApplying = applyingLatest;
                applyingLatest = true;
                try {
                    super.requestChildFocus(child, focused);
                    scrollTo(0, oldY);
                } finally { applyingLatest = wasApplying; }
            }

            @Override public boolean requestChildRectangleOnScreen(View child, Rect rectangle, boolean immediate) {
                // Focusing an anchor inside a full-height WebView must not reveal the whole reply.
                if (findFocus() instanceof ChatRichText) return false;
                return super.requestChildRectangleOnScreen(child, rectangle, immediate);
            }

            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                boolean wasApplying = applyingLatest;
                applyingLatest = true;
                try { super.onLayout(changed, left, top, right, bottom); }
                finally { applyingLatest = wasApplying; }
                Integer focusY = restoreRichFocusY;
                restoreRichFocusY = null;
                // A newly opened conversation can be laid out several times while the
                // drawer closes. Keep its bottom fixed before each draw, even when the
                // animated reply follower is paused during that transition.
                if (showSessionAtBottom || (drawerMoving && followsBottom())) {
                    showSessionAtBottom = false;
                    scrollProgrammatically(messages.getHeight());
                } else if (showSessionAtTop) {
                    showSessionAtTop = false;
                    scrollProgrammatically(0);
                } else if (focusY != null && versionAnchor == null && replyResizeAnchor == null) {
                    scrollProgrammatically(focusY);
                }
                // Apply the anchor after ScrollView clamps its position and before drawing.
                restoreVersionAnchor();
                restoreReplyResizeAnchor();
            }
        };
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        messages = new LinearLayout(c) {
            private final Paint highlightPaint = new Paint();
            private final Paint shadePaint = new Paint();
            private final Rect shadeBounds = new Rect();

            @Override public void addChildrenForAccessibility(ArrayList<View> children) {
                if (promptEdit == null) super.addChildrenForAccessibility(children);
                else children.add(promptEdit.row());
            }

            @Override protected void dispatchDraw(Canvas canvas) {
                if (historyMatchRow != null && historyMatchRow.getParent() == this && historyHighlight > 0) {
                    highlightPaint.setColor(skin.dark ? 0xff282828 : 0xffeeeeef);
                    highlightPaint.setAlpha(Math.round(255 * historyHighlight));
                    canvas.drawRect(0, historyMatchRow.getTop(), getWidth(), historyMatchRow.getBottom(), highlightPaint);
                }
                super.dispatchDraw(canvas);
                if (promptEdit == null || editShade <= 0) return;
                View row = promptEdit.row();
                if (!canvas.getClipBounds(shadeBounds)) return;
                Rect clip = shadeBounds;
                shadePaint.setColor(skin.page);
                shadePaint.setAlpha(Math.round(230 * editShade));
                if (clip.top < row.getTop())
                    canvas.drawRect(clip.left, clip.top, clip.right, Math.min(clip.bottom, row.getTop()), shadePaint);
                if (clip.bottom > row.getBottom())
                    canvas.drawRect(clip.left, Math.max(clip.top, row.getBottom()), clip.right, clip.bottom, shadePaint);
            }
        };
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(c, 18), dp(c, 12), dp(c, 18), dp(c, 10));
        scroll.addView(messages, frame(c, MATCH, WRAP, Gravity.TOP));
        body.addView(scroll, frame(c, MATCH, MATCH, Gravity.TOP));
        markdown.observe(scroll);
        jumpLatest = new ReplyJumpButton(c);
        jumpLatest.setOnClickListener(v -> {
            showSessionAtTop = false;
            dismissHistoryHighlight();
            cancelReplyFollow();
            replyResizeAnchor = null;
            if (displayedEnd() < session.messages.size()) {
                redrawMessages(true);
                return;
            }
            followLatest = true;
            jumpingToLatest = true;
            removeCallbacks(finishJump);
            scroll.smoothScrollTo(0, messages.getHeight());
            postDelayed(finishJump, 325);
        });
        jumpLatest.setVisibility(GONE);
        FrameLayout.LayoutParams jump = frame(c, 30, 30, Gravity.BOTTOM | Gravity.END);
        jump.bottomMargin = dp(c, 12);
        jump.rightMargin = dp(c, 15);
        body.addView(jumpLatest, jump);
        scrollThumb = new View(c);
        scrollThumb.setBackground(round(c, skin.dark ? 0xffa2a2a2 : 0xff4e7877, 2, 0));
        scrollThumb.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrollThumb.setVisibility(INVISIBLE);
        scrollThumb.setAlpha(0);
        FrameLayout.LayoutParams thumb = frame(c, 4, 14, Gravity.TOP | Gravity.END);
        thumb.rightMargin = dp(c, 2);
        body.addView(scrollThumb, thumb);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (applyingLatest || versionAnchor != null) return;
            if (!jumpingToLatest) {
                if (displayedEnd() == session.messages.size() && distanceFromLatest() < dp(c, 3)) followLatest = true;
                else if (y < oldY) followLatest = false;
            }
            refreshJumpButton();
            refreshScrollIndicator(y != oldY);
            if (y != oldY) requestMessagePage(y < oldY);
        });
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateReplyViewport());
        messages.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateReplyViewport());

        LinearLayout greeting = new LinearLayout(c);
        greeting.setOrientation(LinearLayout.VERTICAL);
        greeting.setGravity(Gravity.CENTER);
        greeting.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        if (milkWording) {
            ImageView logo = new ImageView(c);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (skin.dark) {
                var options = new BitmapFactory.Options();
                options.inSampleSize = 4;
                logo.setImageBitmap(BitmapFactory.decodeResource(
                        getResources(), R.drawable.deepmilk_welcome_transparent, options));
            } else {
                logo.setImageResource(R.drawable.deepmilk_whale);
                logo.setBackground(round(c, 0xffffffff, 14, 0));
            }
            greeting.addView(logo, linear(c, 58, 58));
        }
        welcomeMessage = text(c, "", 19, skin.ink, true);
        welcomeMessage.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams helloParams = linear(c, MATCH, WRAP);
        if (milkWording) helloParams.topMargin = dp(c, 17);
        greeting.addView(welcomeMessage, helloParams);
        chooseWelcomeMessage();
        body.addView(greeting, frame(c, MATCH, WRAP, Gravity.CENTER));
        welcome = greeting;

        LinearLayout composer = new LinearLayout(c);
        styleComposerCard(composer);
        LinearLayout composerArea = createComposerArea(composer);
        voiceStatus = new VoiceRecognitionPanel(c, profile, this::pasteVoiceResult, this::showNotice);
        body.addView(voiceStatus, frame(c, MATCH, WRAP, Gravity.BOTTOM));
        page.addView(composerArea, linear(c, MATCH, WRAP));
        int composerTopInset = dp(c, 5);
        int composerStartInset = dp(c, COMPOSER_START_PADDING_DP);
        int composerEndInset = dp(c, COMPOSER_END_PADDING_DP);

        LinearLayout editing = new LinearLayout(c);
        editing.setGravity(Gravity.CENTER_VERTICAL);
        // Use the same inset on three sides so the strip and the card share their upper corner centers.
        int editStartMargin = composerTopInset - composerStartInset;
        int editEndMargin = composerTopInset - composerEndInset;
        editing.setPaddingRelative(dp(c, 8) - editStartMargin, 0, dp(c, 3) - editEndMargin, 0);
        var editBackground = round(c, skin.subtle, 0, 0);
        float upperCorner = dp(c, COMPOSER_CORNER_DP) - composerTopInset;
        float lowerCorner = dp(c, MESSAGE_SMALL_CORNER_DP);
        editBackground.setCornerRadii(new float[]{upperCorner, upperCorner, upperCorner, upperCorner,
                lowerCorner, lowerCorner, lowerCorner, lowerCorner});
        editing.setBackground(editBackground);
        TextView editLabel = text(c, AppLanguage.text("修改输入"), 13, skin.ink, false);
        editing.addView(editLabel, new LinearLayout.LayoutParams(0, MATCH, 1));
        ImageButton cancelEdit = glyphButton(c, R.drawable.study_close, AppLanguage.text("取消修改"), this::cancelMessageEdit);
        cancelEdit.setBackground(new InsetDrawable(ripple(c, skin.dark ? 0xff383838 : 0xffe9e9e9, 10), dp(c, 3)));
        cancelEdit.setPadding(dp(c, 7), dp(c, 7), dp(c, 7), dp(c, 7));
        editing.addView(cancelEdit, linear(c, 26, 26));
        LinearLayout.LayoutParams editParams = linear(c, MATCH, 34);
        editParams.setMarginStart(editStartMargin);
        editParams.setMarginEnd(editEndMargin);
        composer.addView(editing, editParams);
        editing.setVisibility(GONE);
        editTip = editing;

        attachedFiles = new HorizontalScrollView(c);
        attachedFiles.setHorizontalScrollBarEnabled(false);
        attachedFiles.setVisibility(GONE);
        attachmentChips = new LinearLayout(c);
        attachmentChips.setGravity(Gravity.CENTER_VERTICAL);
        attachedFiles.addView(attachmentChips, new FrameLayout.LayoutParams(WRAP, MATCH));
        composer.addView(attachedFiles, linear(c, MATCH, 0));
        attachmentSuggestions = createAttachmentSuggestions(c);
        attachmentSuggestions.setVisibility(GONE);
        composer.addView(attachmentSuggestions, linear(c, MATCH, 0));

        FrameLayout inputSlot = new FrameLayout(c);
        inputSlot.setMinimumHeight(dp(c, 48));
        composer.addView(inputSlot, linear(c, MATCH, WRAP));
        input = createComposerInput(c);
        inputSlot.addView(input, frame(c, MATCH, WRAP, Gravity.TOP));

        inputHoldTarget = new View(c);
        inputHoldTarget.setContentDescription(AppLanguage.text("发消息或按住说话"));
        inputHoldTarget.setOnClickListener(v -> focusInput());
        inputSlot.addView(inputHoldTarget, frame(c, MATCH, 48, Gravity.TOP));
        pressPad = text(c, AppLanguage.text("按住说话"), 16, skin.ink, true);
        pressPad.setGravity(Gravity.CENTER);
        pressPad.setOnClickListener(v -> showNotice(AppLanguage.text("按住说话，上滑取消")));
        inputSlot.addView(pressPad, frame(c, MATCH, MATCH, Gravity.CENTER));
        voiceDivider = new View(c);
        voiceDivider.setBackgroundColor(skin.dark ? skin.border : 0xffeeeeef);
        FrameLayout.LayoutParams dividerParams = frame(c, MATCH, 1, Gravity.BOTTOM);
        dividerParams.leftMargin = dividerParams.rightMargin = dp(c, 5);
        inputSlot.addView(voiceDivider, dividerParams);

        LinearLayout toolbar = new LinearLayout(c);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        composer.addView(toolbar, composerToolbarLayout(c));
        think = createModeButton(c, store.preferences, milkWording ? AppLanguage.text("深度求奶") : AppLanguage.text("深度思考"), true, true);
        search = createModeButton(c, store.preferences, milkWording ? AppLanguage.text("智奶搜索") : AppLanguage.text("智能搜索"), false, true);
        refreshConnectionMode();
        addComposerModeButtons(toolbar, think, search);
        attachButton = glyphButton(c, R.drawable.study_plus, AppLanguage.text("添加附件"), () -> {
            hideKeyboard();
            setAttachmentsExpanded(!attachmentsExpanded);
        });
        centerComposerIcon(attachButton, 26);
        toolbar.addView(attachButton, linear(c, COMPOSER_ACTION_WIDTH_DP, COMPOSER_ACTION_HEIGHT_DP));
        composerActions = new FrameLayout(c);
        var actionsLayout = linear(c, COMPOSER_ACTION_WIDTH_DP, COMPOSER_ACTION_HEIGHT_DP);
        actionsLayout.setMarginStart(dp(c, actionGapDp));
        toolbar.addView(composerActions, actionsLayout);
        toggleVoice = glyphButton(c, R.drawable.ds_voice, AppLanguage.text("切换到语音输入"), () -> setVoiceMode(!voiceMode));
        centerComposerIcon(toggleVoice, 26);
        composerActions.addView(toggleVoice, frame(c, COMPOSER_ACTION_WIDTH_DP, COMPOSER_ACTION_HEIGHT_DP, Gravity.START));
        sendButton = composerSendButton(c, this::sendOrStop);
        composerActions.addView(sendButton, frame(c, COMPOSER_ACTION_WIDTH_DP, COMPOSER_ACTION_HEIGHT_DP, Gravity.END));

        attachmentPanel = new AttachmentPanel(c, actions::pickAttachment, this::toggleAttachment);
        attachmentPanel.setVisibility(GONE);
        page.addView(attachmentPanel, linear(c, MATCH, 0));


        recording = new RecordingFeedback(c, inputSlot);
        recording.setVisibility(GONE);
        addView(recording, frame(c, MATCH, MATCH, Gravity.BOTTOM));

        VoiceHold.Listener recordingEvents = new VoiceHold.Listener() {
            @Override public void onHoldStarted(float screenX, float screenY) {
                if (!connectedMode()) {
                    showNotice(AppLanguage.text("请先在调用管理中设置 API Key"));
                    return;
                }
                if (!actions.ensureMicrophonePermission()) return;
                cancelRecognition();
                stopReadingReply();
                voiceCapture = VoiceCapture.start(getContext(), ended -> post(() -> {
                    if (voiceCapture != ended || !recordingActive) return;
                    onHoldEnded(false, android.os.SystemClock.uptimeMillis());
                    placeholderHold.reset(true);
                    padHold.reset(true);
                }));
                recordingActive = true;
                boolean withAttachments = attachmentsExpanded || !attachments.isEmpty();
                getLocationOnScreen(screenPosition);
                recording.begin((screenX - screenPosition[0]) / Math.max(1, getWidth()),
                        (screenY - screenPosition[1]) / Math.max(1, getHeight()), withAttachments,
                        voiceCapture);
                composerArea.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                composerArea.animate().cancel();
                if (withAttachments) composerArea.setAlpha(1);
                else composerArea.animate().alpha(0).setDuration(150).start();
                recording.setVisibility(VISIBLE);
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override public void onFingerMoved(float screenX, float screenY) {
                if (!recordingActive) return;
                recording.moveTo((screenX - screenPosition[0]) / Math.max(1, getWidth()),
                        (screenY - screenPosition[1]) / Math.max(1, getHeight()));
            }

            @Override public void onCancelChanged(boolean cancel) {
                if (!recordingActive) return;
                recording.setCancelling(cancel);
                performHapticFeedback(Build.VERSION.SDK_INT >= 34
                        ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
            }

            @Override public void onHoldEnded(boolean cancelled, long releasedAt) {
                if (!recordingActive) return;
                recordingActive = false;
                recording.end();
                composerArea.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                composerArea.animate().cancel();
                composerArea.animate().alpha(1).setDuration(180).start();
                VoiceCapture capture = voiceCapture;
                voiceCapture = null;
                if (capture != null) {
                    if (cancelled || !connectedMode()) capture.end(releasedAt, null);
                    else recognizeVoice(capture, releasedAt);
                }
            }
        };
        placeholderHold = new VoiceHold(inputHoldTarget, recordingEvents);
        padHold = new VoiceHold(pressPad, recordingEvents, 0);

        input.setOnFocusChangeListener((v, focused) -> {
            refreshComposer();
        });
        int[] composerLocation = new int[2];
        outsideInputTap = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override public boolean onSingleTapUp(MotionEvent event) {
                if (trackingScrollTouch) {
                    markdown.dismissSelectionOutside(event.getRawX(), event.getRawY(), true);
                }
                composerArea.getLocationOnScreen(composerLocation);
                float x = event.getRawX() - composerLocation[0];
                float y = event.getRawY() - composerLocation[1];
                if (y < 0) closeAttachments();
                if (input.hasFocus() && (x < 0 || y < 0 || x >= composerArea.getWidth() || y >= composerArea.getHeight())) {
                    hideKeyboard();
                }
                return false;
            }
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshComposer();
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
        redrawMessages();
        if (restoreId == null && store.drafts.containsKey("")) restoreDraft(store.drafts.remove(""));
        if (restoreId != null) {
            long request = conversationRequest;
            store.whenHistoryReady(() -> post(() -> {
                if (!closed && request == conversationRequest && session.messages.isEmpty()
                        && input.length() == 0 && attachments.isEmpty()) openSession(store.find(restoreId));
            }));
        }
        refreshComposer();
        requestFocus();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        outsideInputTap.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                viewportGesture++;
                scrollTouchX = event.getX();
                scrollTouchY = event.getY();
                scroll.getDrawingRect(scrollTouchBounds);
                offsetDescendantRectToMyCoords(scroll, scrollTouchBounds);
                boolean overMessages = scroll.getVisibility() == VISIBLE
                        && scrollTouchBounds.contains((int) scrollTouchX, (int) scrollTouchY);
                if (!overMessages) markdown.dismissSelectionOutside(event.getRawX(), event.getRawY(), false);
                editingMessageTouch = overMessages && promptEdit != null;
                trackingScrollTouch = overMessages && !editingMessageTouch;
                if (trackingScrollTouch) {
                    showSessionAtTop = false;
                    markdown.setSelectionViewportTouch(true);
                    replyResizeAnchor = null;
                    cancelReplyFollow();
                    if (jumpingToLatest) {
                        cancelScrollJump();
                        followLatest = displayedEnd() == session.messages.size() && distanceFromLatest() < dp(getContext(), 3);
                    }
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                if (trackingScrollTouch && !draggingScrollThumb) {
                    float dx = Math.abs(event.getX() - scrollTouchX), dy = Math.abs(event.getY() - scrollTouchY);
                    if (dy >= dp(getContext(), 4) && dy >= dx) {
                        draggingScrollThumb = true;
                        followLatest = false;
                        refreshScrollIndicator(true);
                    }
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (editingMessageTouch) {
                    editingMessageTouch = false;
                    return true;
                }
                boolean wasTracking = trackingScrollTouch;
                trackingScrollTouch = false;
                if (wasTracking) markdown.setSelectionViewportTouch(false);
                if (draggingScrollThumb) {
                    draggingScrollThumb = false;
                    followLatest = displayedEnd() == session.messages.size() && distanceFromLatest() < dp(getContext(), 3);
                    refreshScrollIndicator(true);
                }
                if (wasTracking && followLatest) scroll.post(this::updateReplyViewport);
                if (wasTracking && event.getActionMasked() == MotionEvent.ACTION_UP
                        && Math.abs(event.getY() - scrollTouchY) > dp(getContext(), 12))
                    requestMessagePage(event.getY() > scrollTouchY);
            }
            default -> { }
        }
        return editingMessageTouch || super.dispatchTouchEvent(event);
    }

    String sessionId() {
        return session.id;
    }

    record ComposerDraft(String text, int selectionStart, int selectionEnd, boolean voice,
                         List<AttachmentPanel.Item> attachments) {}

    boolean isBusyForFontUpdate() {
        return response != null || store.replies.busy() || readingMessage != null
                || attachments.stream().anyMatch(item -> item.pending);
    }

    ComposerDraft retainDraft() {
        if (promptEdit != null) {
            return new ComposerDraft(promptEdit.draft(), promptEdit.selectionStart(), promptEdit.selectionEnd(),
                    promptEdit.voice(), new ArrayList<>(promptEdit.draftAttachments()));
        }
        return new ComposerDraft(input.getText().toString(), input.getSelectionStart(), input.getSelectionEnd(),
                voiceMode, new ArrayList<>(attachments));
    }

    void restoreDraft(ComposerDraft draft) {
        voiceMode = draft.voice();
        input.setText(draft.text());
        if (draft.selectionStart() >= 0 && draft.selectionEnd() >= 0) {
            input.setSelection(Math.min(draft.selectionStart(), input.length()),
                    Math.min(draft.selectionEnd(), input.length()));
        }
        attachments.addAll(draft.attachments());
        showAttachments();
    }

    private void chooseWelcomeMessage() {
        int commonCount = WELCOME_MESSAGES.size();
        int index = ThreadLocalRandom.current().nextInt(commonCount + 1);
        welcomeMessage.setText(AppLanguage.text(index == commonCount ? DEFAULT_BRAND_WELCOME : WELCOME_MESSAGES.get(index)));
    }

    private void showNotice(String message) {
        actions.showNotice(message);
    }

    boolean areAttachmentsExpanded() { return attachmentsExpanded; }

    boolean closeAttachments() {
        if (!attachmentsExpanded) return false;
        setAttachmentsExpanded(false);
        return true;
    }

    private void setAttachmentsExpanded(boolean expanded) {
        if (expanded == attachmentsExpanded) return;
        attachmentsExpanded = expanded;
        attachButton.animate().cancel();
        attachButton.animate().rotation(expanded ? 45 : 0).setDuration(175).start();
        if (expanded) actions.refreshRecentPhotos();
        attachButton.setContentDescription(expanded ? AppLanguage.text("关闭附件面板") : AppLanguage.text("添加附件"));
        if (attachmentAnimation != null) attachmentAnimation.cancel();
        cancelScrollJump();
        refreshComposer();
        int target = expanded ? dp(getContext(), 179) : 0;
        int current = attachmentPanel.getLayoutParams().height;
        attachmentAnimation = ValueAnimator.ofInt(current, target);
        attachmentAnimation.setDuration(245);
        attachmentAnimation.setInterpolator(EASE_OUT);
        attachmentAnimation.addUpdateListener(value -> layoutAttachmentHeight((int) value.getAnimatedValue()));
        attachmentAnimation.start();
    }

    private void layoutAttachmentHeight(int height) {
        attachmentPanel.getLayoutParams().height = height;
        attachmentPanel.setVisibility(height == 0 ? GONE : VISIBLE);
        attachmentPanel.requestLayout();
    }


    List<AttachmentPanel.Item> prepareAttachments(Set<Uri> chosen, boolean images) {
        List<AttachmentPanel.Item> pending = new ArrayList<>();
        for (Uri uri : chosen) {
            if (attachments.size() >= 9) break;
            if (attachments.stream().anyMatch(item -> uri.equals(item.uri))) continue;
            AttachmentPanel.Item item = new AttachmentPanel.Item(uri, images ? AppLanguage.text("照片") : AppLanguage.text("文件"), images, null);
            item.pending = true;
            attachments.add(item);
            pending.add(item);
        }
        setVoiceMode(false);
        if (!attachmentsExpanded) focusInput();
        showAttachments();
        return pending;
    }

    void finishAttachment(AttachmentPanel.Item item, AttachmentPanel.Item loaded) {
        item.name = loaded.name;
        item.image = loaded.image;
        item.thumbnail = loaded.thumbnail;
        item.sizeBytes = loaded.sizeBytes;
        item.failed = loaded.failed;
        if (!closed && attachments.contains(item)) showAttachments();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            item.pending = false;
            if (!item.failed) item.readyAt = SystemClock.uptimeMillis();
            store.replies.attachmentReady(item);
        }, 420);
    }

    void attachmentPrepared(AttachmentPanel.Item item) {
        if (item.thumbnail != null) updateRecentPhotos(java.util.Collections.singletonList(item));
        else if (attachments.contains(item)) showAttachments();
    }

    static LinearLayout createComposerArea(LinearLayout composer) {
        Context c = composer.getContext();
        Colors skin = colors(c);
        SoftOutlineShadow shadow = new SoftOutlineShadow(c);
        LinearLayout area = new LinearLayout(c) {
            @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
                if (child == composer && !skin.dark) {
                    shadow.draw(canvas, child.getLeft(), child.getTop(), child.getRight(),
                            child.getBottom(), dp(c, COMPOSER_CORNER_DP), 17, 3, 1);
                }
                return super.drawChild(canvas, child, drawingTime);
            }
        };
        area.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams card = linear(c, MATCH, WRAP);
        card.leftMargin = card.rightMargin = dp(c, COMPOSER_SIDE_MARGIN_DP);
        area.addView(composer, card);
        TextView note = text(c, AppLanguage.text("回答由AI生成，仅供参考"), 11, skin.dark ? 0xff454545 : 0xffcfcfd4, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(c, 5), 0, dp(c, 6));
        area.addView(note, linear(c, MATCH, WRAP));
        return area;
    }

    static LinearLayout.LayoutParams composerToolbarLayout(Context c) {
        LinearLayout.LayoutParams layout = linear(c, MATCH, COMPOSER_ACTION_HEIGHT_DP);
        layout.topMargin = dp(c, 8);
        return layout;
    }

    static int composerActionGap(Context c) {
        int width = c.getResources().getConfiguration().screenWidthDp;
        return width <= 350 ? 7 : width <= 370 ? 9 : 11;
    }

    static void addComposerModeButtons(LinearLayout toolbar, ComposerModeButton think, ComposerModeButton search) {
        Context c = toolbar.getContext();
        int screenWidth = c.getResources().getConfiguration().screenWidthDp;
        int chipGap = screenWidth <= 370 ? 4 : 6;
        int chipHeight = screenWidth <= 350 ? 28 : screenWidth <= 370 ? 29 : 30;
        if (screenWidth > 0) {
            int actionRowWidth = 3 * dp(c, COMPOSER_ACTION_WIDTH_DP) + 2 * dp(c, composerActionGap(c));
            int composerInsets = 2 * dp(c, COMPOSER_SIDE_MARGIN_DP)
                    + dp(c, COMPOSER_START_PADDING_DP) + dp(c, COMPOSER_END_PADDING_DP);
            int availableWidth = dp(c, screenWidth) - composerInsets - dp(c, chipGap) - actionRowWidth;
            int maxChipWidth = Math.max(1, availableWidth / 2);
            think.setMaxWidth(maxChipWidth);
            search.setMaxWidth(maxChipWidth);
        }
        toolbar.addView(think, linear(c, WRAP, chipHeight));
        LinearLayout.LayoutParams searchParams = linear(c, WRAP, chipHeight);
        searchParams.setMarginStart(dp(c, chipGap));
        toolbar.addView(search, searchParams);
        toolbar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
    }

    static void styleComposerCard(LinearLayout card) {
        Context c = card.getContext();
        Colors skin = colors(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipToPadding(false);
        var background = round(c, skin.card, COMPOSER_CORNER_DP, 0);
        background.setStroke(1, skin.dark ? 0xff323232 : 0xfff5f5f5);
        card.setBackground(background);
        card.setPaddingRelative(dp(c, COMPOSER_START_PADDING_DP), dp(c, 5),
                dp(c, COMPOSER_END_PADDING_DP), dp(c, 4));
    }

    static EditText createComposerInput(Context c) {
        Colors skin = colors(c);
        EditText input = new EditText(c);
        ChatFontSize.applySaved(input, 16);
        input.setTextColor(skin.ink);
        input.setHint(AppLanguage.text("发消息或按住说话"));
        input.setHintTextColor(skin.dark ? 0xff7e7e7e : 0xffb3b3b3);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setBackgroundColor(0);
        input.setMinHeight(dp(c, 48));
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setPadding(dp(c, 8), dp(c, 11), dp(c, 5), dp(c, 8));
        return input;
    }

    static ImageButton composerSendButton(Context c, Runnable send) {
        Colors skin = colors(c);
        ImageButton button = icon(c, R.drawable.ds_send, AppLanguage.text("发送"), send);
        button.setColorFilter(skin.onAccent());
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        int insetX = dp(c, COMPOSER_ACTION_WIDTH_DP) - dp(c, COMPOSER_DISC_DIAMETER_DP);
        int insetY = dp(c, COMPOSER_ACTION_HEIGHT_DP) - dp(c, COMPOSER_DISC_DIAMETER_DP);
        button.setBackground(new InsetDrawable(ripple(c, skin.accent, 16),
                insetX / 2, insetY / 2, insetX - insetX / 2, insetY - insetY / 2));
        return button;
    }

    static String modePreference(boolean thinking) { return thinking ? THINKING_PREFERENCE : SEARCH_PREFERENCE; }

    static ComposerModeButton createModeButton(Context context, SharedPreferences preferences,
                                                String label, boolean thinking, boolean initial) {
        String key = modePreference(thinking);
        return new ComposerModeButton(context, label, thinking, preferences.getBoolean(key, initial),
                selected -> preferences.edit().putBoolean(key, selected).apply());
    }

    Intent withComposerModes(Intent intent) {
        return intent.putExtra(THINKING_PREFERENCE, think.isSelected())
                .putExtra(SEARCH_PREFERENCE, search.isSelected());
    }

    void syncComposerModes() {
        if (voiceStatus != null) voiceStatus.recover();
        think.setSelected(store.preferences.getBoolean(THINKING_PREFERENCE, think.isSelected()));
        search.setSelected(store.preferences.getBoolean(SEARCH_PREFERENCE, search.isSelected()));
    }

    void acceptCameraPhoto(AttachmentPanel.Item item, String question, boolean sendNow) {
        syncComposerModes();
        if (!sendNow) {
            addCameraPhotoToDraft(item, question);
            setAttachmentsExpanded(true);
            return;
        }
        if (response != null || preparingPhotos != null || promptEdit != null) {
            addCameraPhotoToDraft(item, question);
            return;
        }
        Object token = new Object();
        preparingPhotos = token;
        closeAttachments();
        hideKeyboard();
        refreshComposer();
        actions.prepareChatMedia(java.util.Collections.singletonList(item), prepared -> {
            if (preparingPhotos != token) {
                if (prepared != null) store.discardMedia(prepared);
                return;
            }
            preparingPhotos = null;
            refreshComposer();
            if (prepared == null) {
                addCameraPhotoToDraft(item, question);
                showNotice(AppLanguage.text("无法准备照片，已保留在草稿中"));
                return;
            }
            ChatStore.Message message = new ChatStore.Message(true, question);
            message.media.addAll(prepared);
            send(message);
        });
    }

    private void addCameraPhotoToDraft(AttachmentPanel.Item item, String question) {
        if (attachments.size() >= 9) {
            updateRecentPhotos(java.util.Collections.singletonList(item));
            showNotice(AppLanguage.text("最多选择 9 个附件，照片已保留在最近图片中"));
            return;
        }
        setVoiceMode(false);
        updateRecentPhotos(java.util.Collections.singletonList(item));
        toggleAttachment(item);
        if (!question.isEmpty()) {
            String draft = input.getText().toString();
            input.setText(draft.isEmpty() ? question : draft + "\n" + question);
            input.setSelection(input.length());
        }
    }

    void updateRecentPhotos(List<AttachmentPanel.Item> photos) {
        updateRecentPhotos(photos, true);
    }

    void preloadRecentPhotos(List<AttachmentPanel.Item> photos) {
        updateRecentPhotos(photos, false);
    }

    private void updateRecentPhotos(List<AttachmentPanel.Item> photos, boolean refreshDraft) {
        for (int i = photos.size() - 1; i >= 0; i--) {
            AttachmentPanel.Item photo = photos.get(i);
            AttachmentPanel.Item selected = photo.uri == null ? photo : attachments.stream()
                    .filter(item -> photo.uri.equals(item.uri)).findFirst().orElse(photo);
            if (selected.thumbnail == null) selected.thumbnail = photo.thumbnail;
            recentAttachments.removeIf(old -> old == selected || photo.uri != null && photo.uri.equals(old.uri));
            recentAttachments.add(0, selected);
        }
        while (recentAttachments.size() > AttachmentPanel.RECENT_PREVIEW_LIMIT)
            recentAttachments.remove(recentAttachments.size() - 1);
        attachmentPanel.updateRecent(recentAttachments);
        if (refreshDraft) showAttachments();
        else attachmentPanel.showSelection(attachments);
    }

    void setRecentAccessPrompt(boolean visible) {
        if (attachmentPanel.setRecentAccessPrompt(visible)) attachmentPanel.showSelection(attachments);
    }

    private void toggleAttachment(AttachmentPanel.Item item) {
        if (!attachments.remove(item)) {
            if (attachments.size() >= 9) return;
            item.pending = true;
            attachments.add(item);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                item.pending = false;
                store.replies.attachmentReady(item);
            }, 420);
        }
        showAttachments();
    }

    private boolean attachmentsBlocked() {
        return preparingPhotos != null || attachments.stream().anyMatch(item -> item.pending || item.failed);
    }

    private void sendAttachmentSuggestion(String prompt) {
        if (response != null || attachmentsBlocked()) return;
        input.setText(prompt);
        sendOrStop();
    }

    private void clearSelectedAttachments() {
        attachments.clear();
        showAttachments();
    }

    private void showAttachments() {
        Context c = getContext();
        int scrollX = attachedFiles.getScrollX();
        attachmentEntrance.keySet().retainAll(attachments);
        long now = SystemClock.uptimeMillis();
        attachmentChips.removeAllViews();
        for (AttachmentPanel.Item item : attachments) {
            FrameLayout preview = item.image ? new FrameLayout(c) : fileTile(item.name, item.sizeBytes,
                    item.pending, item.failed, now - item.readyAt < 180);
            if (item.image) preview.setBackground(round(c, skin.subtle, 14, skin.border));
            preview.setClipToOutline(true);
            if (item.image && item.thumbnail != null) {
                preview.addView(attachmentImage(item.thumbnail, ImageView.ScaleType.CENTER_CROP),
                        frame(c, MATCH, MATCH, Gravity.CENTER));
                preview.setContentDescription(item.name);
                preview.setOnClickListener(v -> {
                    PhotoPreviewDialog dialog = previewPhoto(item.thumbnail, item.name, item);
                    ChatStore.Media original = promptEdit == null ? null : promptEdit.originals().get(item);
                    if (original != null) loadOriginalPhoto(original, dialog);
                });
            } else if (item.image) {
                TextView name = text(c, item.name, 13, skin.ink, false);
                name.setSingleLine();
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPadding(dp(c, 9), 0, dp(c, 24), 0);
                preview.addView(name, frame(c, MATCH, MATCH, Gravity.CENTER));
            }
            if (item.image && item.pending) {
                View scrim = new View(c);
                scrim.setBackgroundColor(item.thumbnail == null ? 0x33808080 : 0x57000000);
                preview.addView(scrim, frame(c, MATCH, MATCH, Gravity.CENTER));
                ProgressBar progress = new ProgressBar(c);
                progress.setIndeterminateTintList(ColorStateList.valueOf(item.thumbnail == null ? skin.hint : 0xffffffff));
                progress.setContentDescription(AppLanguage.text("正在准备附件"));
                preview.addView(progress, frame(c, 19, 19, Gravity.CENTER));
            } else if (item.image && item.failed) {
                TextView failed = text(c, AppLanguage.text("读取失败"), 11, 0xffbe464a, false);
                failed.setBackgroundColor(skin.subtle);
                failed.setGravity(Gravity.CENTER);
                preview.addView(failed, frame(c, MATCH, 20, Gravity.BOTTOM));
            }
            ImageButton remove = glyphButton(c, R.drawable.study_close, AppLanguage.text("移除附件 ") + item.name,
                    () -> toggleAttachment(item));
            remove.setImageTintList(ColorStateList.valueOf(0xffffffff));
            remove.setBackground(round(c, 0xff63666a, 11, 0));
            remove.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
            var close = frame(c, 19, 19, Gravity.TOP | Gravity.END);
            close.topMargin = close.rightMargin = dp(c, 5);
            preview.addView(remove, close);
            LinearLayout.LayoutParams params = linear(c, item.image ? 75 : 206, 74);
            params.setMarginEnd(dp(c, 8));
            attachmentChips.addView(preview, params);
            long elapsed = now - attachmentEntrance.computeIfAbsent(item, ignored -> now);
            if (elapsed < 225) {
                float remaining = 1f - EASE_OUT.getInterpolation(elapsed / 225f);
                preview.setTranslationY(dp(c, 15) * remaining);
                preview.setAlpha(1 - remaining);
                preview.setScaleX(1 - .06f * remaining);
                preview.setScaleY(1 - .06f * remaining);
                preview.animate().translationY(0).alpha(1).scaleX(1).scaleY(1)
                        .setDuration(225 - elapsed).setInterpolator(EASE_OUT).start();
            }
        }
        attachedFiles.post(() -> attachedFiles.scrollTo(scrollX, 0));
        attachmentPanel.showSelection(attachments);
        refreshComposer();
    }

    private FrameLayout fileTile(String name, long sizeBytes, boolean pending, boolean failed, boolean animate) {
        Context c = getContext();
        FrameLayout card = new FrameLayout(c);
        card.setBackground(round(c, skin.card, 15, skin.border));
        LinearLayout content = new LinearLayout(c);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(c, 10), 0, dp(c, 23), 0);
        card.addView(content, frame(c, MATCH, MATCH, Gravity.CENTER));

        FrameLayout badge = new FrameLayout(c);
        badge.setBackground(round(c, skin.subtle, 10, 0));
        content.addView(badge, linear(c, 48, 48));
        if (pending) {
            ProgressBar progress = new ProgressBar(c);
            progress.setIndeterminateTintList(ColorStateList.valueOf(skin.hint));
            progress.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            badge.addView(progress, frame(c, 24, 24, Gravity.CENTER));
        } else {
            String type = AttachmentPanel.fileType(name);
            int color = type.equals("PDF") ? 0xffc85246 : type.startsWith("XL") || type.equals("CSV")
                    ? 0xff388064 : skin.accent;
            ImageView icon = new ImageView(c);
            icon.setImageResource(R.drawable.study_document);
            icon.setColorFilter(type.isEmpty() ? skin.hint : color);
            var iconLayout = frame(c, 23, 23, Gravity.CENTER);
            if (!type.isEmpty()) iconLayout.bottomMargin = dp(c, 8);
            badge.addView(icon, iconLayout);
            if (!type.isEmpty()) {
                TextView extension = text(c, type, 8, color, true);
                extension.setGravity(Gravity.CENTER);
                var extensionLayout = frame(c, MATCH, 13, Gravity.BOTTOM);
                extensionLayout.bottomMargin = dp(c, 3);
                badge.addView(extension, extensionLayout);
            }
        }

        LinearLayout details = new LinearLayout(c);
        details.setOrientation(LinearLayout.VERTICAL);
        var detailLayout = new LinearLayout.LayoutParams(0, WRAP, 1);
        detailLayout.setMarginStart(dp(c, 9));
        content.addView(details, detailLayout);
        TextView label = text(c, name, 13, skin.ink, false);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(label, linear(c, MATCH, WRAP));
        String description = pending ? AppLanguage.text("准备中…") : failed ? AppLanguage.text("读取失败") : AttachmentPanel.fileSize(sizeBytes);
        if (!description.isEmpty()) {
            TextView subtitle = text(c, description, 12, failed && !pending ? 0xffbe464a : skin.hint, false);
            details.addView(subtitle, linear(c, MATCH, WRAP));
            if (animate) {
                subtitle.setAlpha(0);
                subtitle.animate().alpha(1).setDuration(180).start();
            }
        }
        if (animate) {
            badge.setScaleX(.86f);
            badge.setScaleY(.86f);
            badge.setAlpha(.35f);
            badge.animate().scaleX(1).scaleY(1).alpha(1).setDuration(180).setInterpolator(EASE_OUT).start();
        }
        return card;
    }

    void hideKeyboard() {
        InputMethodManager manager = getContext().getSystemService(InputMethodManager.class);
        manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
        requestFocus();
    }

    void openSession(ChatStore.Session next) {
        openHistory(next, null, ignored -> {});
    }

    void openHistory(ChatStore.Session next, HistorySearch.Target match, Consumer<Boolean> complete) {
        cancelHistoryOpen();
        long request = ++conversationRequest;
        if (!next.isDeferred()) {
            complete.accept(showConversation(next, match));
            return;
        }
        String id = next.id;
        pendingConversation = conversationReader.submit(() -> {
            ChatStore.Session loaded = null;
            try {
                loaded = store.readCommittedSession(id);
                if (loaded != null && match == null) markdown.prepareHistory(loaded, MESSAGE_PAGE);
            } catch (java.io.InterruptedIOException canceled) {
                return;
            } catch (java.io.IOException unavailable) {
                android.util.Log.w("DeepMilkHistory", "Could not open conversation", unavailable);
            }
            ChatStore.Session result = loaded;
            post(() -> {
                if (closed || request != conversationRequest) return;
                pendingConversation = null;
                if (result == null) {
                    showNotice(AppLanguage.text("无法读取这条历史对话"));
                    complete.accept(false);
                } else {
                    next.adoptMessages(result);
                    complete.accept(showConversation(next, match));
                }
            });
        });
    }

    private boolean showConversation(ChatStore.Session next, HistorySearch.Target match) {
        if (match != null) return openSessionAt(next, match);
        openSession(next, true);
        return true;
    }

    void cancelHistoryOpen() {
        if (pendingConversation == null) return;
        conversationRequest++;
        pendingConversation.cancel(true);
        pendingConversation = null;
    }

    void setDrawerMoving(boolean moving) {
        drawerMoving = moving;
        if (moving) cancelReplyFollow();
        markdown.setLayoutPaused(moving);
        if (!moving) updateReplyViewport();
    }

    boolean dismissTextSelection() {
        return markdown.dismissSelection();
    }

    private void openSession(ChatStore.Session next, boolean followBottom) {
        if (session == next) return;
        switchConversation(next);
        redrawMessages(followBottom);
    }

    private void switchConversation(ChatStore.Session next) {
        endPromptEdit(false);
        pauseVoiceInput();
        preparingPhotos = null;
        stopReadingReply();
        rememberComposer();
        detachStream();
        session = next;
        ReplyJobs.Job running = store.replies.get(next);
        if (running != null) {
            response = running.answer;
            generatingVersion = running.regenerate;
            resumingVersion = running.resume;
        }
        store.openedConversation(next);
        if (next.messages.isEmpty()) chooseWelcomeMessage();
        closeAttachments();
        input.setText("");
        clearSelectedAttachments();
        ComposerDraft saved = store.drafts.remove(draftKey());
        if (saved != null) restoreDraft(saved);
        else voiceMode = false;
        refreshComposer();
        hideKeyboard();
    }

    private String draftKey() { return session.messages.isEmpty() ? "" : session.id; }

    private void rememberComposer() {
        ComposerDraft draft = retainDraft();
        if (!draft.text().isEmpty() || !draft.attachments().isEmpty()) store.drafts.put(draftKey(), draft);
    }

    private void detachStream() {
        if (response != null && !response.remote) finishReply(true);
        response = null;
        responseView = null;
        generatingVersion = resumingVersion = false;
        cancelReplyFollow();
    }

    void stopSessions(java.util.Collection<ChatStore.Session> sessions) {
        for (ChatStore.Session item : sessions) {
            ReplyJobs.Job job = store.replies.get(item);
            if (job == null) continue;
            if (session == item) finishReply(true);
            else job.finishDetached(true);
        }
    }

    private boolean openSessionAt(ChatStore.Session next, HistorySearch.Target match) {
        HistorySearch.Navigation navigation = match.locate(next);
        if (navigation == null) return false;
        clearHistoryHighlight();
        boolean sameSession = session == next;
        ReplyJobs.Job running = store.replies.get(next);
        boolean changedBranch = navigation.changesBranch() || running != null && running.regenerate
                && running.route == null && navigation.includes(running.answer);
        if (sameSession) endPromptEdit(false);
        if (changedBranch) {
            if (sameSession) {
                pauseVoiceInput();
                preparingPhotos = null;
                stopReadingReply();
                if (running == null) finishReply(true);
            }
            if (running != null) {
                running.navigate(() -> navigation.activate(next));
                if (sameSession) response = running.answer;
            } else navigation.activate(next);
            store.writeSession(next, this::showHistorySaveResult);
        }
        int index = next.messages.indexOf(navigation.message());
        if (index < 0) return false;
        if (!sameSession) {
            switchConversation(next);
            showMessageWindow(Math.max(0, index - MESSAGE_PAGE / 2), index + MESSAGE_PAGE, false);
        } else if (changedBranch || messageRow(index) == null) {
            if (response != null && !response.remote) finishReply(true);
            showMessageWindow(Math.max(0, index - MESSAGE_PAGE / 2), index + MESSAGE_PAGE, false);
        }
        cancelScrollJump();
        followLatest = false;
        historyMatchRow = messageRow(index);
        alignHistoryMatch = historyMatchRow != null;
        if (alignHistoryMatch) scroll.post(this::updateReplyViewport);
        return alignHistoryMatch;
    }

    void showHistoryHighlight() {
        if (!alignHistoryMatch) return;
        updateReplyViewport();
        animateHistoryHighlight(1);
    }

    void dismissHistoryHighlight() {
        if (!alignHistoryMatch) return;
        alignHistoryMatch = false;
        if (historyHighlight == 0) clearHistoryHighlight();
        else animateHistoryHighlight(0);
    }

    private void animateHistoryHighlight(float target) {
        stopHistoryHighlightAnimation();
        historyHighlightAnimation = ValueAnimator.ofFloat(historyHighlight, target);
        historyHighlightAnimation.setDuration(target == 0 ? 540 : 560);
        historyHighlightAnimation.setInterpolator(EASE_OUT);
        historyHighlightAnimation.addUpdateListener(animation -> {
            historyHighlight = (float) animation.getAnimatedValue();
            messages.invalidate();
        });
        historyHighlightAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                historyHighlightAnimation = null;
                if (target == 0) historyMatchRow = null;
            }
        });
        historyHighlightAnimation.start();
    }

    private void clearHistoryHighlight() {
        if (historyMatchRow == null) return;
        stopHistoryHighlightAnimation();
        historyMatchRow = null;
        alignHistoryMatch = false;
        historyHighlight = 0;
        messages.invalidate();
    }

    private void stopHistoryHighlightAnimation() {
        if (historyHighlightAnimation == null) return;
        historyHighlightAnimation.removeAllListeners();
        historyHighlightAnimation.cancel();
        historyHighlightAnimation = null;
    }

    void endPendingWork() {
        closed = true;
        cancelHistoryOpen();
        conversationReader.shutdownNow();
        thumbnailReader.shutdownNow();
        clearHistoryHighlight();
        endPromptEdit(false);
        pauseVoiceInput();
        preparingPhotos = null;
        stopReadingReply();
        replySpeech.close();
        removeCallbacks(fadeScrollThumb);
        scrollThumb.animate().cancel();
        readAloud.jumpToCurrentState();
        if (attachmentAnimation != null) attachmentAnimation.cancel();
        if (composerAttachmentAnimation != null) composerAttachmentAnimation.cancel();
        placeholderHold.reset(true);
        padHold.reset(true);
        rememberComposer();
        store.replies.detach(this);
        detachStream();
        markdown.close();
    }

    void pauseVoiceInput() {
        placeholderHold.reset(true);
        padHold.reset(true);
        cancelRecognition();
    }

    private void cancelRecognition() {
        voiceGeneration++;
        if (voiceStatus != null) voiceStatus.cancel();
    }

    private void pasteVoiceResult(String text) {
        String previous = input.getText().toString().trim();
        setVoiceMode(false);
        input.setText(previous.isEmpty() ? text : previous + "\n" + text);
    }

    private void recognizeVoice(VoiceCapture capture, long releasedAt) {
        long generation = ++voiceGeneration;
        List<AttachmentPanel.Item> selected = new ArrayList<>(attachments);
        capture.end(releasedAt, result -> post(() -> {
            if (generation != voiceGeneration) { voiceStatus.keep(result.draft()); return; }
            if (result.error() != null) {
                if (result.draft() != null) voiceStatus.failed(result.draft(), result.error());
                else showNotice(result.error());
                return;
            }
            if (result.draft() == null) { voiceStatus.recover(); return; }
            voiceStatus.start(result.draft(), text -> {
                String existing = input.getText().toString().trim();
                boolean sameAttachments = selected.size() == attachments.size() && attachments.containsAll(selected);
                setVoiceMode(false);
                input.setText(existing.isEmpty() ? text : existing + "\n" + text);
                boolean supported = attachments.stream().allMatch(item -> item.image || !ChatDocuments.purpose(item.name).isEmpty());
                if (response == null && existing.isEmpty() && sameAttachments && supported && !attachmentsBlocked()) submitText(text);
            });
        }));
    }

    private void focusInput() {
        closeAttachments();
        input.requestFocus();
        input.post(() -> {
            if (input.hasFocus()) getContext().getSystemService(InputMethodManager.class)
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    void updateKeyboardVisibility(boolean visible) {
        if (keyboardVisible && !visible && input.hasFocus()) {
            input.clearFocus();
            requestFocus();
        }
        keyboardVisible = visible;
    }

    private void setVoiceMode(boolean enabled) {
        voiceMode = enabled;
        if (enabled) hideKeyboard();
        refreshComposer();
    }

    private void refreshComposer() {
        boolean textDraft = !input.getText().toString().trim().isEmpty();
        boolean editing = promptEdit != null;
        input.setHint(editing || input.hasFocus() ? AppLanguage.text("发消息") : AppLanguage.text("发消息或按住说话"));
        ComposerMode nextMode = editing ? ComposerMode.SEND : response != null ? ComposerMode.STOP
                : !attachments.isEmpty() || attachmentsExpanded && !voiceMode && textDraft ? ComposerMode.ATTACHMENTS
                : !voiceMode && textDraft ? ComposerMode.SEND : ComposerMode.VOICE;
        inputHoldTarget.setVisibility(!editing && !voiceMode && !input.hasFocus() && input.length() == 0 ? VISIBLE : GONE);
        input.setVisibility(voiceMode ? INVISIBLE : VISIBLE);
        input.setImportantForAccessibility(inputHoldTarget.getVisibility() == VISIBLE
                ? IMPORTANT_FOR_ACCESSIBILITY_NO : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        pressPad.setVisibility(voiceMode ? VISIBLE : GONE);
        voiceDivider.setVisibility(voiceMode ? VISIBLE : GONE);
        int nextVoiceIcon = voiceMode ? R.drawable.ds_keyboard : R.drawable.ds_voice;
        if (voiceIcon != nextVoiceIcon) {
            voiceIcon = nextVoiceIcon;
            toggleVoice.setImageResource(voiceIcon);
            toggleVoice.setContentDescription(voiceMode ? AppLanguage.text("切换到文字输入") : AppLanguage.text("切换到语音输入"));
        }
        jumpLatest.setGenerating(response != null);
        if (composerMode != nextMode) changeComposerActions(nextMode);
        boolean blocked = editing ? attachmentsBlocked() || !textDraft && attachments.isEmpty()
                : response == null && attachmentsBlocked();
        sendButton.setEnabled(nextMode != ComposerMode.VOICE && !blocked);
        sendButton.setImageAlpha(blocked ? 120 : 255);
        sendButton.getBackground().setAlpha(blocked ? 120 : 255);
        boolean suggest = !editing && response == null && input.length() == 0 && !attachments.isEmpty()
                && attachments.stream().noneMatch(item -> item.failed);
        animateComposerAttachments(!attachments.isEmpty(), suggest);
        if (suggest) updateAttachmentSuggestions(blocked, attachments.stream().allMatch(item -> item.image));
    }

    private void animateComposerAttachments(boolean files, boolean suggestions) {
        Context c = getContext();
        int fileHeight = files ? dp(c, 78) : 0;
        int suggestionHeight = suggestions ? dp(c, ATTACHMENT_SUGGESTIONS_HEIGHT_DP) : 0;
        if (fileRowTarget == fileHeight && suggestionRowTarget == suggestionHeight) return;
        fileRowTarget = fileHeight;
        suggestionRowTarget = suggestionHeight;
        if (composerAttachmentAnimation != null) composerAttachmentAnimation.cancel();
        int startFiles = attachedFiles.getLayoutParams().height;
        int startSuggestions = attachmentSuggestions.getLayoutParams().height;
        if (!isLaidOut()) {
            setComposerRowHeight(attachedFiles, fileHeight);
            setComposerRowHeight(attachmentSuggestions, suggestionHeight);
            return;
        }
        composerAttachmentAnimation = ValueAnimator.ofFloat(0, 1);
        composerAttachmentAnimation.setDuration(225);
        composerAttachmentAnimation.setInterpolator(EASE_OUT);
        composerAttachmentAnimation.addUpdateListener(animation -> {
            float progress = (float) animation.getAnimatedValue();
            setComposerRowHeight(attachedFiles, Math.round(startFiles + (fileHeight - startFiles) * progress));
            setComposerRowHeight(attachmentSuggestions,
                    Math.round(startSuggestions + (suggestionHeight - startSuggestions) * progress));
        });
        composerAttachmentAnimation.start();
    }

    private void setComposerRowHeight(View row, int height) {
        row.setVisibility(height == 0 ? GONE : VISIBLE);
        if (row.getLayoutParams().height == height) return;
        row.getLayoutParams().height = height;
        row.requestLayout();
    }

    static HorizontalScrollView createAttachmentSuggestions(Context c) {
        HorizontalScrollView scroll = new HorizontalScrollView(c);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(c);
        row.setPadding(0, dp(c, 10), 0, 0);
        for (int index = 0; index < PHOTO_SUGGESTIONS.size(); index++) {
            TextView suggestion = action(c, "", colors(c).card, () -> {});
            suggestion.setTextSize(12);
            suggestion.setPadding(dp(c, 11), 0, dp(c, 11), 0);
            LinearLayout.LayoutParams item = linear(c, WRAP, 29);
            item.rightMargin = dp(c, 7);
            row.addView(suggestion, item);
        }
        scroll.addView(row, frame(c, WRAP, MATCH, Gravity.TOP));
        return scroll;
    }

    private void updateAttachmentSuggestions(boolean loading, boolean photos) {
        bindAttachmentSuggestions(attachmentSuggestions, photos ? PHOTO_SUGGESTIONS
                : java.util.Arrays.asList(AppLanguage.text("分析一下"), AppLanguage.text("答案是什么"), AppLanguage.text("总结"), AppLanguage.text("解释一下")),
                loading, this::sendAttachmentSuggestion);
    }

    static void bindAttachmentSuggestions(HorizontalScrollView scroll, List<String> prompts,
                                          boolean loading, Consumer<String> select) {
        Context c = scroll.getContext();
        Colors skin = colors(c);
        LinearLayout row = (LinearLayout) scroll.getChildAt(0);
        for (int index = 0; index < row.getChildCount(); index++) {
            TextView hint = (TextView) row.getChildAt(index);
            String prompt = AppLanguage.text(prompts.get(index));
            String label = prompt + " →";
            if (TextUtils.equals(hint.getText(), label) && hint.isEnabled() == !loading) continue;
            hint.setText(label);
            hint.setOnClickListener(v -> select.accept(prompt));
            hint.setEnabled(!loading);
            hint.setTextColor(loading ? 0 : skin.dark ? skin.ink : 0xff53545a);
            var background = round(c, skin.card, 9, skin.border);
            hint.setBackground(new RippleDrawable(ColorStateList.valueOf(skin.dark ? 0x22ffffff : 0x17000000),
                    background, null));
            hint.setForeground(loading ? new InsetDrawable(round(c, skin.subtle, 8, 0),
                    dp(c, 9), dp(c, 7), dp(c, 9), dp(c, 7)) : null);
        }
    }

    private void centerComposerIcon(ImageButton button, int size) {
        sizeComposerIcon(button, size);
    }

    static void sizeComposerIcon(ImageButton button, int size) {
        Context c = button.getContext();
        int horizontal = dp(c, COMPOSER_ACTION_WIDTH_DP) - dp(c, size);
        int vertical = dp(c, COMPOSER_ACTION_HEIGHT_DP) - dp(c, size);
        button.setPadding(horizontal / 2, vertical / 2, horizontal - horizontal / 2, vertical - vertical / 2);
    }

    private void changeComposerActions(ComposerMode mode) {
        boolean animate = composerMode != null && isLaidOut();
        boolean stopping = mode == ComposerMode.STOP;
        boolean showVoice = mode != ComposerMode.SEND;
        boolean showSend = mode != ComposerMode.VOICE;
        int targetWidth = dp(getContext(), COMPOSER_ACTION_WIDTH_DP);
        if (stopping || mode == ComposerMode.ATTACHMENTS) targetWidth = targetWidth * 2 + dp(getContext(), actionGapDp);
        var layout = composerActions.getLayoutParams();
        if (composerWidthAnimation != null) composerWidthAnimation.cancel();
        if (animate && layout.width != targetWidth) {
            composerWidthAnimation = ValueAnimator.ofInt(layout.width, targetWidth);
            composerWidthAnimation.setInterpolator(EASE_OUT);
            composerWidthAnimation.setDuration(200);
            composerWidthAnimation.addUpdateListener(value -> {
                layout.width = (int) value.getAnimatedValue();
                composerActions.setLayoutParams(layout);
            });
            composerWidthAnimation.start();
        } else {
            layout.width = targetWidth;
            composerActions.setLayoutParams(layout);
        }
        int icon = stopping ? R.drawable.ds_stop : R.drawable.ds_send;
        if (animate && showSend && composerMode != ComposerMode.VOICE) {
            int previous = composerMode == ComposerMode.STOP ? R.drawable.ds_stop : R.drawable.ds_send;
            TransitionDrawable transition = new TransitionDrawable(new Drawable[]{
                    getContext().getDrawable(previous), getContext().getDrawable(icon)});
            transition.setCrossFadeEnabled(true);
            sendButton.setImageDrawable(transition);
            transition.startTransition(145);
        } else if (showSend || !animate) sendButton.setImageResource(icon);
        sendButton.setContentDescription(stopping ? AppLanguage.text("停止生成") : AppLanguage.text("发送"));
        if (!animate || showVoice != (composerMode != ComposerMode.SEND)) setComposerControl(toggleVoice, showVoice, animate);
        if (!animate || showSend != (composerMode != ComposerMode.VOICE)) setComposerControl(sendButton, showSend, animate);
        composerMode = mode;
    }

    private void setComposerControl(ImageButton view, boolean visible, boolean animate) {
        view.animate().cancel();
        view.setEnabled(visible);
        view.setImportantForAccessibility(visible ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO);
        float alpha = visible ? 1f : 0f;
        float scale = visible ? 1f : .8f;
        if (!animate) {
            view.setVisibility(visible ? VISIBLE : INVISIBLE);
            view.setAlpha(alpha);
            view.setScaleX(scale);
            view.setScaleY(scale);
            return;
        }
        if (visible) view.setVisibility(VISIBLE);
        view.animate().alpha(alpha).scaleX(scale).scaleY(scale).setDuration(165).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    if (!visible) view.setVisibility(INVISIBLE);
                }).start();
    }

    private void newChat() {
        if (session.messages.isEmpty() && input.length() == 0 && attachments.isEmpty() && !store.drafts.containsKey("")) {
            closeAttachments();
            showNotice(AppLanguage.text("已经在新对话中"));
            return;
        }
        openSession(store.createSession());
        setVoiceMode(false);
    }

    private void sendOrStop() {
        if (promptEdit == null && response != null) {
            finishReply(true);
            return;
        }
        cancelRecognition();
        submitText(input.getText().toString().trim());
    }

    private void submitText(String text) {
        if (attachmentsBlocked() || text.isEmpty() && attachments.isEmpty()) return;
        if (promptEdit != null) {
            submitPromptEdit(text, promptEdit);
            return;
        }
        if (connectedMode() && !attachments.isEmpty()) {
            if (!validateNewAttachments(attachments)) return;
            prepareMediaMessage(text);
            return;
        }
        ChatStore.Message message = new ChatStore.Message(true, text);
        for (AttachmentPanel.Item item : attachments) message.media.add(localMedia(item));
        closeAttachments();
        send(message);
        if (input.getText().toString().trim().equals(text)) input.setText("");
        clearSelectedAttachments();
        hideKeyboard();
    }

    private boolean validateNewAttachments(Iterable<AttachmentPanel.Item> selected) {
        for (AttachmentPanel.Item item : selected) {
            if (item.image) continue;
            String purpose = ChatDocuments.purpose(item.name);
            if (purpose.isEmpty()) {
                showNotice(AppLanguage.text("暂不支持此文档格式，请移除后重试"));
                return false;
            }
            if (item.sizeBytes > ChatDocuments.limit(purpose)) {
                showNotice(AppLanguage.text("文档大小超过上传上限"));
                return false;
            }
        }
        return true;
    }

    private ChatStore.Media localMedia(AttachmentPanel.Item item) {
        String preview = "";
        if (item.thumbnail != null) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            item.thumbnail.compress(Bitmap.CompressFormat.JPEG, 76, bytes);
            preview = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        }
        return new ChatStore.Media(item.name, preview, item.sizeBytes, "");
    }

    private void submitPromptEdit(String text, PromptEdit edit) {
        List<AttachmentPanel.Item> selected = new ArrayList<>(attachments);
        List<AttachmentPanel.Item> added = new ArrayList<>();
        for (AttachmentPanel.Item item : selected) {
            ChatStore.Media original = edit.originals().get(item);
            if (original == null) added.add(item);
            else if (connectedMode() && !original.isRemoteReady()) {
                showNotice(AppLanguage.text("这条历史消息没有文档原件，请重新选择后发送"));
                return;
            }
        }
        if (!connectedMode() || added.isEmpty()) {
            List<ChatStore.Media> prepared = new ArrayList<>();
            for (AttachmentPanel.Item item : added) prepared.add(localMedia(item));
            sendPromptRevision(text, edit, selected, prepared);
            return;
        }
        if (!validateNewAttachments(added)) return;
        Object token = new Object();
        preparingPhotos = token;
        refreshComposer();
        actions.prepareChatMedia(added, prepared -> {
            if (preparingPhotos != token || promptEdit != edit) {
                if (prepared != null) store.discardMedia(prepared);
                return;
            }
            preparingPhotos = null;
            if (prepared == null) {
                showNotice(AppLanguage.text("无法读取附件或附件超过大小上限，请重新选择"));
                refreshComposer();
                return;
            }
            if (!selected.equals(new ArrayList<>(attachments)) || !text.equals(input.getText().toString().trim())) {
                store.discardMedia(prepared);
                refreshComposer();
                return;
            }
            sendPromptRevision(text, edit, selected, prepared);
        });
    }

    private void sendPromptRevision(String text, PromptEdit edit, List<AttachmentPanel.Item> selected,
                                    List<ChatStore.Media> prepared) {
        ChatStore.Message revision = new ChatStore.Message(true, text);
        int next = 0;
        for (AttachmentPanel.Item item : selected) {
            ChatStore.Media original = edit.originals().get(item);
            revision.media.add(original == null ? prepared.get(next++) : original);
        }
        endPromptEdit(false);
        stopReadingReply();
        finishReply(true);
        if (!session.messages.contains(edit.message())) {
            store.discardMedia(prepared);
            return;
        }
        session.forkPrompt(edit.message(), revision);
        redrawMessages(false);
        ChatStore.Message answer = new ChatStore.Message(false, "");
        TextView reply = appendNewReply(answer);
        saveSession();
        actions.onHistoryChanged();
        startReply(answer, reply, false);
    }

    private void prepareMediaMessage(String text) {
        Object token = new Object();
        preparingPhotos = token;
        List<AttachmentPanel.Item> selected = new ArrayList<>(attachments);
        refreshComposer();
        actions.prepareChatMedia(selected, prepared -> {
            if (preparingPhotos != token) {
                if (prepared != null) store.discardMedia(prepared);
                return;
            }
            preparingPhotos = null;
            if (!attachments.containsAll(selected)) {
                if (prepared != null) store.discardMedia(prepared);
                refreshComposer();
                return;
            }
            if (prepared == null) {
                refreshComposer();
                showNotice(AppLanguage.text("无法读取附件或附件超过大小上限，请重新选择"));
                return;
            }
            ChatStore.Message message = new ChatStore.Message(true, text);
            message.media.addAll(prepared);
            if (input.getText().toString().trim().equals(text)) input.setText("");
            attachments.removeAll(selected);
            showAttachments();
            closeAttachments();
            hideKeyboard();
            send(message);
        });
    }

    private void send(ChatStore.Message message) {
        ++conversationRequest;
        cancelHistoryOpen();
        finishReply(true);
        if (displayedEnd() < session.messages.size()) redrawMessages(true);
        session.messages.add(message);
        boolean remote = connectedMode();
        if (!remote) saveSession();
        updateEmptyState();
        View submitted = (View) appendMessage(message).getParent();
        submitted.setAlpha(0);
        submitted.setTranslationY(dp(getContext(), 12));
        submitted.animate().alpha(1).translationY(0).setDuration(230).setInterpolator(EASE_OUT).start();

        ChatStore.Message answer = new ChatStore.Message(false, "");
        startReply(answer, appendNewReply(answer), false);
        // Starting a remote reply already saves both the prompt and the pending reply.
        if (remote && !answer.pending) saveSession();
        actions.onHistoryChanged();
    }

    private void startReply(ChatStore.Message answer, TextView bubble, boolean regenerate) {
        session.pinMessage(answer);
        if (connectedMode()) {
            startRemoteReply(answer, bubble, regenerate, false);
            return;
        }
        traceOf(bubble).reset();
        bubble.setVisibility(VISIBLE);
        boolean alternative = regenerate && !answer.text.startsWith(ApiKeyGuide.REGENERATED_INTRO);
        generatingVersion = regenerate;
        if (regenerate) {
            answer.rememberFirstVersion();
            answer.createdAt = System.currentTimeMillis();
        }
        response = answer;
        responseView = bubble;
        answer.formatted = true;
        answer.remote = false;
        answer.replyError = "";
        answer.stopped = false;
        answer.text = "";
        responseView.setTextColor(thoughtInk);
        responseView.setText("•  •  •");
        replyText = ApiKeyGuide.keyGuide(alternative);
        answer.continuation = replyText;
        replyCodePoints = replyText.codePointCount(0, replyText.length());
        replyStart = SystemClock.uptimeMillis();
        postDelayed(nextChunk, 48);
        refreshComposer();
        positionReply(answer, bubble, regenerate);
    }

    private void positionReply(ChatStore.Message answer, TextView bubble, boolean regenerate) {
        if (!regenerate || session.messages.get(session.messages.size() - 1) == answer) followNewReply();
        else {
            cancelScrollJump();
            followLatest = false;
            scroll.post(() -> {
                if (response == answer) scroll.scrollTo(0, ((View) bubble.getParent()).getTop() - dp(getContext(), 36));
            });
        }
    }

    private boolean connectedMode() { return profile.hasKey(); }

    void refreshConnectionMode() {
        cancelRecognition();
        if (preparingPhotos != null) {
            preparingPhotos = null;
            refreshComposer();
        }
        boolean connected = connectedMode();
        if (connected && !connectedPreviously && !store.preferences.contains(SEARCH_PREFERENCE)) {
            search.setSelected(false);
        }
        connectedPreviously = connected;
    }

    void setThoughtDisplay(ThoughtDisplay mode) {
        if (mode == thoughtDisplay) return;
        thoughtDisplay = mode;
        keepReplyResizeAnchor();
        for (int i = 0; i < messages.getChildCount(); i++) {
            ReplyTraceView trace = messages.getChildAt(i).findViewWithTag("reply-trace");
            if (trace != null) trace.setThoughtDisplay(mode);
        }
        messages.requestLayout();
    }

    void refreshFontSize() {
        ChatFontSize choice = ChatFontSize.read(getContext());
        choice.apply(input, 16);
        refreshMessageFonts(messages, choice);
        markdown.refreshFontSize();
    }

    private static void refreshMessageFonts(View view, ChatFontSize choice) {
        if (view instanceof ChatMessageText text) text.refreshChatFontSize(choice);
        if (view instanceof ReplyTraceView trace) trace.refreshHeadingFontSize(choice);
        if (view instanceof ViewGroup group && !(view instanceof ChatRichText)) {
            for (int index = 0; index < group.getChildCount(); index++) {
                refreshMessageFonts(group.getChildAt(index), choice);
            }
        }
    }

    private String replyInstructions(ChatStore.Session conversation) {
        StringJoiner sections = new StringJoiner("\n\n");
        String global = profile.globalPrompt();
        if (!global.isEmpty()) sections.add(global);
        ChatStore.SessionNotes notes = conversation.notes;
        if (store.preferences.getBoolean(ProfileStore.SESSION_PROMPT_ENABLED, false) && !notes.prompt().isEmpty()) {
            sections.add("【会话提示词】\n" + notes.prompt());
        }
        if (store.preferences.getBoolean(ProfileStore.SESSION_MEMORY_ENABLED, false) && !notes.memory().isEmpty()) {
            sections.add("【会话记忆】\n以下是当前会话的背景资料，按需参考。\n" + notes.memory());
        }
        return sections.toString();
    }

    private void startRemoteReply(ChatStore.Message answer, TextView bubble, boolean regenerate, boolean resume) {
        session.pinMessage(answer);
        int index = session.messages.indexOf(answer);
        if (!connectedMode()) {
            showNotice(AppLanguage.text("请先在调用管理中设置 API Key"));
            return;
        }
        if (index < 1 || !session.messages.get(index - 1).fromUser) return;
        ChatStore.Message prompt = session.messages.get(index - 1);
        if (prompt.media.stream().anyMatch(item -> !item.isRemoteReady())) {
            showNotice(AppLanguage.text("这条历史消息没有文档原件，请重新选择后发送"));
            updateReplyFooter(answer, bubble, false);
            return;
        }
        String instructions = replyInstructions(session);
        var history = ContextCompaction.capture(session, index - 1);
        List<DeepSeekClient.Turn> conversation = new ArrayList<>();
        conversation.add(new DeepSeekClient.Turn("user", prompt.text, new ArrayList<>(prompt.media)));
        if (resume && !answer.text.isEmpty()) {
            conversation.add(new DeepSeekClient.Turn("assistant", answer.text, java.util.Collections.emptyList(), answer.toolCalls));
            conversation.add(new DeepSeekClient.Turn("user", "请从这条回复中断的位置继续，避免重复已经输出的内容。"));
        }

        generatingVersion = regenerate;
        resumingVersion = resume;
        if (regenerate) {
            answer.rememberFirstVersion();
            answer.createdAt = System.currentTimeMillis();
        }
        if (!resume) {
            answer.text = answer.toolCalls = answer.citations = answer.reasoning = "";
            answer.thinkingMillis = 0;
        }
        answer.remote = true;
        if (resume) session.extras = session.extras.beforeResume(answer.createdAt,answer.usage);
        answer.usage = null;
        answer.pending = true;
        if (resume) answer.updateVersion();
        answer.formatted = true;
        answer.stopped = false;
        answer.replyError = answer.continuation = "";
        response = answer;
        responseView = bubble;
        ReplyTraceView trace = traceOf(bubble);
        trace.begin(think.isSelected(), answer.reasoning, answer.toolCalls);
        bubble.setVisibility(VISIBLE);
        if (answer.text.isEmpty()) {
            bubble.setTextColor(thoughtInk);
            bubble.setText("•  •  •");
            if (bubble instanceof ChatMessageText messageText) messageText.waiting(true);
            if (trace.getVisibility() == VISIBLE) bubble.setVisibility(GONE);
        }
        saveSession();
        refreshComposer();
        positionReply(answer, bubble, regenerate || resume);
        boolean requestTitle = session.generatedTitle.isEmpty() && session.customTitle.isEmpty()
                && (!resume || answer.text.isEmpty());
        ProfileStore.Credentials credentials = profile.credentials();
        boolean learnMemory = !regenerate && store.preferences.getBoolean(ProfileStore.SESSION_MEMORY_ENABLED, false);
        var options = new DeepSeekClient.Options(think.isSelected(), search.isSelected(),
                WEB_LINK.matcher(prompt.text).find(), requestTitle, instructions,
                store.preferences.getBoolean(ProfileStore.SEND_REMINDER, true) ? LatestReminder.current(getContext(), profile) : "");
        store.replies.start(session, prompt, answer, regenerate, resume, learnMemory, instructions,
                credentials, history, conversation, options);
    }

    void updateStream(ChatStore.Message answer, String thought, org.json.JSONObject event) {
        if (response != answer || responseView == null) return;
        ReplyTraceView trace = traceOf(responseView);
        if (thought != null || event != null) {
            if (!trace.isLive()) return;
            if (event != null) trace.showToolEvent(event);
            else trace.showReasoning(thought);
            if (answer.text.isEmpty()) responseView.setVisibility(trace.getVisibility() == VISIBLE ? GONE : VISIBLE);
            return;
        }
        if (trace.isLive()) finishTrace(answer, trace);
        responseView.setVisibility(VISIBLE);
        responseView.setTextColor(replyInk);
        if (responseView instanceof ChatMessageText messageText) messageText.waiting(false);
        markdown.answer(responseView, answer.text, true);
    }

    void streamHistoryChanged(ChatStore.Session changed) {
        if (changed == session) refreshSessionTitle();
        actions.onHistoryChanged();
    }

    boolean streamFinished(ReplyJobs.Job job, String error) {
        if (session != job.session || response != job.answer) return false;
        if (error != null && generatingVersion && response.text.isEmpty() && !response.versions.isEmpty()) showNotice(error);
        finishReply(error != null);
        return true;
    }

    private void resumeReply(ChatStore.Message answer, TextView bubble) {
        session.pinMessage(answer);
        if (answer.remote && !connectedMode()) {
            showNotice(AppLanguage.text("请先在调用管理中设置 API Key"));
            return;
        }
        finishReply(true);
        if (!session.messages.contains(answer)) return;
        stopReadingReply();
        clearReplyFooter((LinearLayout) bubble.getParent());
        if (answer.remote) {
            startRemoteReply(answer, bubble, false, true);
            return;
        }
        String target = answer.continuation;
        if (target.isEmpty()) {
            target = ApiKeyGuide.keyGuide(false);
            if (!target.startsWith(answer.text)) target = ApiKeyGuide.keyGuide(true);
            if (!target.startsWith(answer.text)) target = answer.text + "\n\n" + target;
        }
        answer.continuation = target;
        answer.stopped = false;
        answer.formatted = true;
        response = answer;
        responseView = bubble;
        bubble.setVisibility(VISIBLE);
        replyText = target;
        replyCodePoints = target.codePointCount(0, target.length());
        int alreadyShown = answer.text.codePointCount(0, answer.text.length());
        int cadence = replyCodePoints < 80 ? 38 : 12;
        replyStart = SystemClock.uptimeMillis() - 410L - (long) alreadyShown * cadence;
        resumingVersion = true;
        postDelayed(nextChunk, 48);
        refreshComposer();
        if (session.messages.get(session.messages.size() - 1) == answer) followNewReply();
    }

    private void renderChunk() {
        if (response == null) return;
        long elapsed = SystemClock.uptimeMillis() - replyStart;
        int wait = 410;
        if (elapsed < wait) {
            postDelayed(nextChunk, 48);
            return;
        }
        int cadence = replyCodePoints < 80 ? 38 : 12;
        int count = Math.min(replyCodePoints, 1 + (int) ((elapsed - wait) / cadence));
        response.text = replyText.substring(0, replyText.offsetByCodePoints(0, count));
        if (responseView != null) {
            responseView.setTextColor(replyInk);
            markdown.answer(responseView, response.text, true);
        }
        if (count >= replyCodePoints) finishReply(false);
        else postDelayed(nextChunk, 48);
    }

    private void finishReply(boolean interrupted) {
        removeCallbacks(nextChunk);
        if (response == null) return;
        ReplyJobs.Job job = store.replies.get(session);
        if (job != null) job.remove();
        var result = job != null ? job.finishMessage(interrupted)
                : ReplyJobs.settle(session, response, generatingVersion, resumingVersion, interrupted);
        boolean restoredVersion = result.restoredVersion();
        boolean detachedTail = result.detachedTail();
        ChatStore.Message completed = response;
        boolean autoRead = !interrupted && completed.remote && !readAloud.isMuted() && !completed.text.isEmpty();
        if (responseView == null) {
            boolean onPath = session.messages.contains(completed);
            response = null;
            detachStream();
            saveSession();
            refreshComposer();
            if (detachedTail && displayedEnd() > session.messages.size()) redrawMessages();
            if (job != null && job.route != null && job.route.row != completed) {
                int index = session.messages.indexOf(job.route.row);
                if (index >= 0 && messageRow(index) instanceof LinearLayout visible) {
                    keepReplyResizeAnchor();
                    updateReplyFooter(job.route.row, (TextView) visible.getChildAt(1), false);
                }
            }
            if (autoRead && onPath) readReply(completed, null, true);
            return;
        }
        if (responseView instanceof ChatMessageText messageText) messageText.waiting(false);
        renderSavedReply(response, responseView);
        ReplyTraceView trace = traceOf(responseView);
        if (restoredVersion) trace.reset();
        if (response.remote) finishTrace(response, trace);
        updateReplyFooter(response, responseView, true);
        View completedRow = (View) responseView.getParent();
        response = null;
        responseView = null;
        generatingVersion = false;
        resumingVersion = false;
        if (detachedTail) refreshChangedReplyTail(completedRow);
        saveSession();
        actions.onHistoryChanged();
        refreshComposer();
        updateReplyViewport();
        if (autoRead) readReply(completed, completedRow.findViewWithTag("read-reply"), true);
    }

    private void saveSession() {
        store.save(session, saved -> {
            showHistorySaveResult(saved);
            if (saved && !closed) actions.onHistoryChanged();
        });
    }

    private void showHistorySaveResult(boolean saved) {
        if (!saved && !closed) showNotice(AppLanguage.text("无法保存历史对话"));
    }

    private void redrawMessages() {
        redrawMessages(true);
    }

    private void redrawMessages(boolean followBottom) {
        int end = session.messages.size();
        showMessageWindow(Math.max(0, end - MESSAGE_PAGE), end, followBottom);
    }

    private void showMessageWindow(int start, int end, boolean followBottom) {
        versionAnchor = null;
        replyResizeAnchor = null;
        endPromptEdit(false);
        clearHistoryHighlight();
        cancelScrollJump();
        showSessionAtBottom = followBottom;
        showSessionAtTop = false;
        followLatest = followBottom;
        easingReplyTail = false;
        pageGeneration++;
        pagingMessages = false;
        messages.removeAllViews();
        responseView = null;
        firstDisplayed = start;
        for (int i = start; i < Math.min(end, session.messages.size()); i++)
            appendMessage(session.messages.get(i));
        updateEmptyState();
        scroll.requestLayout();
    }

    private int displayedEnd() { return firstDisplayed + messages.getChildCount(); }

    private View messageRow(int index) { return messages.getChildAt(index - firstDisplayed); }

    private void requestMessagePage(boolean older) {
        if (pagingMessages || promptEdit != null || alignHistoryMatch || drawerMoving
                || pendingConversation != null || showSessionAtBottom || showSessionAtTop || versionAnchor != null) return;
        int margin = dp(getContext(), 160);
        if (older ? firstDisplayed == 0 || scroll.getScrollY() > margin
                : displayedEnd() == session.messages.size() || distanceFromLatest() > margin) return;
        // Decode disk-backed rows before the frame that inserts them. A jump or a
        // conversation switch invalidates the pending insertion, never the reply.
        ChatStore.Session selected = session;
        int start = firstDisplayed, endBefore = displayedEnd();
        int generation = ++pageGeneration;
        int batch = MESSAGE_PAGE / 3;
        pagingMessages = true;
        Runnable insert = () -> {
            if (generation != pageGeneration) return;
            pagingMessages = false;
            if (closed || session != selected || firstDisplayed != start || displayedEnd() != endBefore
                    || promptEdit != null || alignHistoryMatch || pendingConversation != null
                    || drawerMoving || showSessionAtBottom || showSessionAtTop || versionAnchor != null) return;
            if (older ? scroll.getScrollY() > margin : distanceFromLatest() > margin) return;
            followLatest = false;
            keepReplyResizeAnchor();
            if (older) {
                int prepend = Math.min(batch, firstDisplayed);
                firstDisplayed -= prepend;
                for (int i = 0; i < prepend; i++) appendMessage(session.messages.get(firstDisplayed + i), i);
            } else {
                int from = displayedEnd();
                int end = Math.min(from + batch, session.messages.size());
                for (int i = from; i < end; i++) appendMessage(session.messages.get(i));
            }
            int overflow = messages.getChildCount() - MESSAGE_WINDOW;
            if (overflow > 0 && scroll.getHeight() > 0) {
                View edge = messages.getChildAt(older ? messages.getChildCount() - overflow : overflow - 1);
                int top = scroll.getScrollY();
                if (older ? edge.getTop() > top + scroll.getHeight() && edge.getHeight() > 0
                        : edge.getBottom() < top && edge.getHeight() > 0) {
                    int first = older ? messages.getChildCount() - overflow : 0;
                    if (responseView != null) {
                        int row = messages.indexOfChild((View) responseView.getParent());
                        if (row >= first && row < first + overflow) responseView = null;
                    }
                    messages.removeViews(first, overflow);
                    if (!older) firstDisplayed += overflow;
                }
            }
        };
        if (selected.messages instanceof HistoryPages pages) {
            Runnable warm = pages.prefetch(older ? Math.max(0, start - batch) : endBefore,
                    older ? start : Math.min(pages.size(), endBefore + batch));
            if (warm != null && !conversationReader.isShutdown()) {
                conversationReader.execute(() -> {
                    try {
                        warm.run();
                        scroll.postOnAnimation(insert);
                    } catch (IllegalStateException badPage) {
                        scroll.post(() -> {
                            if (!closed && generation == pageGeneration) {
                                pagingMessages = false;
                                showNotice(AppLanguage.text("无法读取这条历史对话"));
                            }
                        });
                    }
                });
                return;
            }
        }
        scroll.postOnAnimation(insert);
    }

    private void updateEmptyState() {
        boolean empty = session.messages.isEmpty();
        welcome.setVisibility(empty ? VISIBLE : GONE);
        scroll.setVisibility(empty ? INVISIBLE : VISIBLE);
        if (empty) {
            jumpLatest.setVisibility(GONE);
            refreshScrollIndicator(false);
        }
        refreshSessionTitle();
    }

    void refreshSessionTitle() {
        title.setText(session.messages.isEmpty() ? "" : session.title());
    }

    private void jumpToTop() {
        if (session.messages.isEmpty() || pendingConversation != null || promptEdit != null) return;
        clearHistoryHighlight();
        cancelScrollJump();
        replyResizeAnchor = null;
        versionAnchor = null;
        showSessionAtBottom = false;
        followLatest = false;
        if (firstDisplayed != 0) showMessageWindow(0, MESSAGE_PAGE, false);
        showSessionAtTop = true;
        scrollProgrammatically(0);
        scroll.fling(0);
        scroll.requestLayout();
        refreshJumpButton();
    }

    private TextView appendNewReply(ChatStore.Message answer) {
        int previous = lastReplyBefore(session.messages.size());
        session.messages.add(answer);
        refreshReplyActions(previous);
        return appendMessage(answer);
    }

    private int lastReplyBefore(int end) {
        for (int index = Math.min(end, session.messages.size()) - 1; index >= 0; index--)
            if (!session.messages.get(index).fromUser) return index;
        return -1;
    }

    private void refreshReplyActions(int index) {
        if (!(messageRow(index) instanceof LinearLayout answer)) return;
        ChatStore.Message message = session.messages.get(index);
        if (message == response || !hasReplyFooter(message)) return;
        boolean hasActions = answer.findViewWithTag("read-reply") != null;
        if (hasActions != (index == lastReplyBefore(session.messages.size())))
            updateReplyFooter(message, (TextView) answer.getChildAt(1), false);
    }

    private static boolean hasReplyFooter(ChatStore.Message message) {
        return !message.text.isEmpty() || message.stopped || message.versions.size() > 1;
    }

    private TextView appendMessage(ChatStore.Message message) {
        return appendMessage(message, messages.getChildCount());
    }

    private TextView appendMessage(ChatStore.Message message, int position) {
        Context c = getContext();
        ChatMessageText bubble = new ChatMessageText(c);
        bubble.onSelectionCopied(() -> showNotice(AppLanguage.text("已复制")));
        bubble.setChatFontSize(16);
        bubble.setTextColor(message.fromUser ? skin.ink : replyInk);
        if (message.fromUser || !message.formatted) bubble.setText(message.text);
        bubble.setTextIsSelectable(true);
        bubble.setLineSpacing(dp(c, 4), 1);
        LinearLayout.LayoutParams params = linear(c, message.fromUser ? WRAP : MATCH, WRAP);
        params.gravity = message.fromUser ? Gravity.END : Gravity.START;
        params.bottomMargin = dp(c, 17);
        if (message.fromUser) {
            bubble.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
            var background = round(c, skin.messageBubble(), 22, 0);
            float corner = dp(c, 22);
            float bottomRight = dp(c, MESSAGE_SMALL_CORNER_DP);
            background.setCornerRadii(new float[]{corner, corner, corner, corner,
                    bottomRight, bottomRight, corner, corner});
            bubble.setBackground(background);
            params.leftMargin = dp(c, 44);
            LinearLayout group = new LinearLayout(c);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setGravity(Gravity.END);
            if (!message.media.isEmpty()) appendSentMedia(group, message.media);
            bubble.setVisibility(message.text.isEmpty() ? GONE : VISIBLE);
            LinearLayout.LayoutParams textLayout = linear(c, WRAP, WRAP);
            if (!message.media.isEmpty()) textLayout.topMargin = dp(c, 10);
            group.addView(bubble, textLayout);
            LinearLayout versions = promptVersions(message, group);
            group.addView(versions, linear(c, WRAP, 30));
            View menuAnchor = message.text.isEmpty() ? group : bubble;
            Runnable edit = () -> editPrompt(message, group);
            bubble.onMenu(() -> showMessageMenu(message, menuAnchor, edit), this);
            if (message.text.isEmpty()) {
                View attachmentsMenu = replyControl(R.drawable.history_rename, AppLanguage.text("修改附件消息"));
                attachmentsMenu.setOnClickListener(v -> showMessageMenu(message, v, edit));
                group.addView(attachmentsMenu, linear(c, 30, 30));
            }
            messages.addView(group, position, params);
            return bubble;
        }
        bubble.setPadding(0, dp(c, 4), 0, dp(c, 4));
        LinearLayout answer = new LinearLayout(c);
        answer.setOrientation(LinearLayout.VERTICAL);
        ReplyTraceView trace = new ReplyTraceView(c, this::openSources, this::openBrowser, markdown, milkWording, thoughtDisplay);
        trace.onManualToggle(() -> {
            followLatest = false;
            cancelScrollJump();
        });
        trace.setTag("reply-trace");
        LinearLayout.LayoutParams traceParams = linear(c, MATCH, WRAP);
        traceParams.bottomMargin = dp(c, 8);
        answer.addView(trace, traceParams);
        answer.addView(bubble, linear(c, MATCH, WRAP));
        bubble.onMenu(() -> showMessageMenu(message, bubble, null), null);
        messages.addView(answer, position, params);
        if (message.formatted) renderSavedReply(message, bubble);
        if (message == response) {
            responseView = bubble;
            ReplyJobs.Job job = store.replies.get(session);
            if (message.text.isEmpty()) {
                trace.begin(job != null && job.options.thinking(), message.reasoning, message.toolCalls);
                bubble.setTextColor(thoughtInk);
                bubble.setText("•  •  •");
                bubble.waiting(true);
                bubble.setVisibility(trace.getVisibility() == VISIBLE ? GONE : VISIBLE);
            } else finishTrace(message, trace);
            return bubble;
        }
        if (message.remote) {
            if (message.text.isEmpty()) bubble.setVisibility(GONE);
            finishTrace(message, trace);
        }
        if (hasReplyFooter(message)) updateReplyFooter(message, bubble, false);
        return bubble;
    }

    private void showMessageMenu(ChatStore.Message message, View anchor, Runnable edit) {
        if (promptEdit != null) return;
        List<ChatMessageMenu.Item> items = new ArrayList<>();
        int nearTop = 0;
        int nearBottom = anchor.getHeight();
        if (!message.text.isEmpty() && anchor instanceof ChatMessageText text) {
            items.add(new ChatMessageMenu.Item(R.drawable.reply_copy, AppLanguage.text("复制"), () -> copyMessage(message.text)));
            items.add(new ChatMessageMenu.Item(R.drawable.reply_select_text, AppLanguage.text("选择文本"), () -> {
                followLatest = false;
                cancelReplyFollow();
                text.selectText();
            }));
            nearTop = text.touchedLineEdge(false);
            nearBottom = text.touchedLineEdge(true);
        }
        if (edit != null) items.add(new ChatMessageMenu.Item(R.drawable.history_rename, AppLanguage.text("修改"), edit));
        else if (message != response) {
            TextView bubble = (TextView) anchor;
            items.add(new ChatMessageMenu.Item(R.drawable.reply_regenerate, AppLanguage.text("重新生成"), () -> regenerateReply(message, bubble)));
            ImageButton read = ((View) bubble.getParent()).findViewWithTag("read-reply");
            if (!message.text.isEmpty()) {
                String label = message == readingMessage ? AppLanguage.text("停止朗读") : AppLanguage.text("朗读");
                items.add(new ChatMessageMenu.Item(R.drawable.ds_read_aloud, label,
                        () -> readReply(message, read, false)));
            }
        }
        View menuAnchor = anchor instanceof ChatMessageText text ? text.renderAnchor() : anchor;
        if (!items.isEmpty()) ChatMessageMenu.show(menuAnchor, scroll, message.fromUser, nearTop, nearBottom, items);
    }

    private LinearLayout promptVersions(ChatStore.Message message, LinearLayout group) {
        Context c = getContext();
        LinearLayout controls = new LinearLayout(c);
        controls.setTag(VERSION_CONTROLS);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        int count = message.branches.size();
        if (count < 2) {
            controls.setVisibility(GONE);
            return controls;
        }
        int selected = message.branchIndex;
        ImageButton previous = replyVersionArrow(R.drawable.reply_previous, AppLanguage.text("上一版消息"), dp(c, 14));
        ImageButton next = replyVersionArrow(R.drawable.reply_next, AppLanguage.text("下一版消息"), dp(c, 14));
        previous.setBackground(null);
        next.setBackground(null);
        previous.setPadding(dp(c, 7), dp(c, 7), dp(c, 7), dp(c, 7));
        next.setPadding(dp(c, 7), dp(c, 7), dp(c, 7), dp(c, 7));
        previous.setEnabled(selected > 0);
        next.setEnabled(selected + 1 < count);
        previous.setOnClickListener(v -> switchPrompt(message, group, selected - 1));
        next.setOnClickListener(v -> switchPrompt(message, group, selected + 1));
        controls.addView(previous, linear(c, 28, 30));
        controls.addView(text(c, (selected + 1) + " / " + count, 13, replyHint, false), linear(c, WRAP, 30));
        controls.addView(next, linear(c, 28, 30));
        return controls;
    }

    private void editPrompt(ChatStore.Message message, View row) {
        if (promptEdit != null || preparingPhotos != null || row.getParent() != messages) return;
        if (generatingVersion && response != null
                && session.messages.indexOf(response) < session.messages.indexOf(message)) {
            finishReply(true);
            if (row.getParent() != messages) return;
        }
        pauseVoiceInput();
        dismissHistoryHighlight();
        cancelScrollJump();
        LinkedHashMap<AttachmentPanel.Item, ChatStore.Media> originals = new LinkedHashMap<>();
        for (ChatStore.Media media : message.media) {
            AttachmentPanel.Item item = new AttachmentPanel.Item(null, media.name(), media.isImage(), null);
            item.sizeBytes = media.sizeBytes();
            originals.put(item, media);
        }
        promptEdit = new PromptEdit(message, row, input.getText().toString(), input.getSelectionStart(),
                input.getSelectionEnd(), voiceMode, scroll.getScrollY(), followLatest, new ArrayList<>(attachments), originals);
        followLatest = false;
        voiceMode = false;
        attachments.clear();
        attachments.addAll(originals.keySet());
        editTip.animate().cancel();
        editTip.setVisibility(VISIBLE);
        editTip.setAlpha(0);
        editTip.animate().alpha(1).setDuration(175).setInterpolator(EASE_OUT).start();
        updateEditEmphasis(true);
        input.setText(message.text);
        input.setSelection(input.length());
        showAttachments();
        focusInput();
        updateReplyViewport();
        PromptEdit edit = promptEdit;
        Runnable refreshPreview = () -> { if (promptEdit == edit) showAttachments(); };
        originals.forEach((item, media) -> loadThumbnail(media, bitmap -> {
            if (promptEdit != edit || !attachments.contains(item)) return;
            item.thumbnail = bitmap;
            removeCallbacks(refreshPreview);
            postOnAnimation(refreshPreview);
        }));
    }

    boolean cancelMessageEdit() {
        return endPromptEdit(true);
    }

    private boolean endPromptEdit(boolean restoreViewport) {
        PromptEdit edit = promptEdit;
        if (edit == null) return false;
        promptEdit = null;
        preparingPhotos = null;
        editTip.animate().cancel();
        editTip.setVisibility(GONE);
        closeAttachments();
        hideKeyboard();
        input.setText(edit.draft());
        if (edit.selectionStart() >= 0 && edit.selectionEnd() >= 0) {
            input.setSelection(Math.min(input.length(), edit.selectionStart()), Math.min(input.length(), edit.selectionEnd()));
        }
        voiceMode = edit.voice();
        attachments.clear();
        attachments.addAll(edit.draftAttachments());
        showAttachments();
        updateEditEmphasis(false);
        followLatest = restoreViewport && edit.follow();
        if (restoreViewport) scroll.post(() -> {
            if (promptEdit != null || edit.row().getParent() != messages) return;
            if (!followLatest) scrollProgrammatically(edit.scrollY());
            updateReplyViewport();
        });
        return true;
    }

    private void updateEditEmphasis(boolean editing) {
        if (editShadeAnimation != null) editShadeAnimation.cancel();
        if (!editing) {
            editShade = 0;
            messages.invalidate();
            return;
        }
        editShadeAnimation = ValueAnimator.ofFloat(0f, 1f);
        editShadeAnimation.setDuration(185);
        editShadeAnimation.setInterpolator(EASE_OUT);
        editShadeAnimation.addUpdateListener(animation -> {
            editShade = (float) animation.getAnimatedValue();
            messages.invalidate();
        });
        editShadeAnimation.start();
    }

    private void switchPrompt(ChatStore.Message message, View group, int index) {
        int rowIndex = messages.indexOfChild(group);
        if (rowIndex < 0 || index == message.branchIndex) return;
        endPromptEdit(false);
        clearHistoryHighlight();
        cancelRecognition();
        if (preparingPhotos != null) {
            preparingPhotos = null;
            refreshComposer();
        }
        stopReadingReply();
        ReplyJobs.Job job = store.replies.get(session);
        if (job == null) finishReply(true);
        if (group.getParent() != messages) return;
        keepVersionAnchor(group);
        int offset = versionAnchor.bottomOffset();
        if (job == null) session.switchPrompt(message, index);
        else {
            job.navigate(() -> session.switchPrompt(message,index));
            response = job.answer;
            responseView = null;
        }
        rebuildMessageTail(rowIndex);
        versionAnchor = new VersionAnchor(messages.getChildAt(rowIndex), offset);
        refreshSessionTitle();
        store.writeSession(session, this::showHistorySaveResult);
        actions.onHistoryChanged();
    }

    private void appendSentMedia(LinearLayout group, List<ChatStore.Media> media) {
        Context c = getContext();
        LinearLayout photos = null;
        int columns = 0;
        for (ChatStore.Media item : media) {
            if (!item.isImage() || item.preview().isEmpty()) {
                photos = null;
                FrameLayout file = fileTile(item.name(), item.sizeBytes(), false, false, false);
                LinearLayout.LayoutParams layout = linear(c, 206, 67);
                layout.topMargin = dp(c, 6);
                group.addView(file, layout);
                continue;
            }
            if (photos == null || columns == 3) {
                photos = new LinearLayout(c);
                photos.setGravity(Gravity.END);
                LinearLayout.LayoutParams layout = linear(c, WRAP, WRAP);
                layout.topMargin = dp(c, 6);
                group.addView(photos, layout);
                columns = 0;
            }
            ImageView photo = attachmentImage(null, ImageView.ScaleType.CENTER_CROP);
            photo.setBackground(round(c, skin.subtle, 14, 0));
            photo.setClipToOutline(true);
            photo.setContentDescription(item.name());
            SentPhotoSize known = media.size() == 1
                    ? SentPhotoSize.fromPreview(item.preview()) : SentPhotoSize.TILE;
            SentPhotoSize size = known != null ? known : SentPhotoSize.TILE;
            LinearLayout.LayoutParams layout = linear(c, size.width(), size.height());
            if (columns++ > 0) layout.leftMargin = dp(c, 8);
            photos.addView(photo, layout);
            loadThumbnail(item, bitmap -> {
                if (group.getParent() != messages) return;
                if (known == null) {
                    SentPhotoSize actual = SentPhotoSize.fit(bitmap.getWidth(),bitmap.getHeight());
                    keepReplyResizeAnchor();
                    layout.width = dp(c, actual.width());
                    layout.height = dp(c, actual.height());
                    photo.setLayoutParams(layout);
                }
                photo.setImageBitmap(bitmap);
                photo.setOnClickListener(v -> loadOriginalPhoto(item, previewPhoto(bitmap, item.name(), null)));
            });
        }
    }

    private void loadThumbnail(ChatStore.Media item, Consumer<Bitmap> ready) {
        if (closed || !item.isImage() || item.preview().isEmpty()) return;
        thumbnailReader.execute(() -> {
            Bitmap bitmap = savedThumbnail(item);
            if (bitmap != null) post(() -> { if (!closed) ready.accept(bitmap); });
        });
    }

    private static Bitmap savedThumbnail(ChatStore.Media item) {
        if (!item.isImage()) return null;
        try {
            byte[] bytes = Base64.decode(item.preview(), Base64.DEFAULT);
            var options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 640)
                options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (IllegalArgumentException | OutOfMemoryError unreadable) {
            return null;
        }
    }

    private void loadOriginalPhoto(ChatStore.Media item, PhotoPreviewDialog dialog) {
        File stored = store.images.file(item.imageFile());
        if (stored != null && stored.isFile()) actions.loadPreviewPhoto(Uri.fromFile(stored), dialog::upgradePhoto);
    }

    private ImageView attachmentImage(Bitmap bitmap, ImageView.ScaleType scale) {
        ImageView image = new ImageView(getContext());
        image.setImageBitmap(bitmap);
        image.setScaleType(scale);
        return image;
    }

    private PhotoPreviewDialog previewPhoto(Bitmap bitmap, String name, AttachmentPanel.Item draft) {
        hideKeyboard();
        Bitmap initial = draft != null && draft.fullImage != null ? draft.fullImage : bitmap;
        PhotoPreviewDialog dialog = new PhotoPreviewDialog(getContext(), initial, name,
                cropped -> applyCroppedPhoto(cropped, name, draft));
        dialog.show();
        if (draft != null && draft.uri != null) actions.loadPreviewPhoto(draft.uri, dialog::upgradePhoto);
        return dialog;
    }

    private void applyCroppedPhoto(Bitmap cropped, String name, AttachmentPanel.Item original) {
        if (original == null && attachments.size() >= 9) {
            showNotice(AppLanguage.text("最多选择 9 个附件"));
            return;
        }
        AttachmentPanel.Item result = new AttachmentPanel.Item(null, name, true, scaledPhoto(cropped, 640));
        result.fullImage = scaledPhoto(cropped, ChatImages.MAX_EDGE);
        if (original != null && attachments.contains(original)) {
            List<AttachmentPanel.Item> ordered = new ArrayList<>(attachments);
            ordered.set(ordered.indexOf(original), result);
            attachments.clear();
            attachments.addAll(ordered);
        } else {
            if (attachments.size() >= 9) return;
            attachments.add(result);
        }
        result.pending = true;
        setVoiceMode(false);
        focusInput();
        showAttachments();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            result.pending = false;
            store.replies.attachmentReady(result);
        }, 420);
    }

    private static Bitmap scaledPhoto(Bitmap bitmap, int maximumSide) {
        int edge = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (edge <= maximumSide) return bitmap;
        float scale = (float) maximumSide / edge;
        return Bitmap.createScaledBitmap(bitmap,
                Math.max(1, Math.round(bitmap.getWidth() * scale)),
                Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
    }

    private void renderSavedReply(ChatStore.Message message, TextView bubble) {
        bubble.setVisibility(message.text.isEmpty() ? GONE : VISIBLE);
        bubble.setTextColor(replyInk);
        if (!message.formatted) bubble.setText(message.text);
        else if (message.remote && bubble instanceof ChatMessageText remote) {
            ReplySources sources = new ReplySources(message.citations, message.toolCalls);
            remote.sources(sources.list(), this::openSources);
            markdown.answer(bubble, sources.mark(message.text), false);
        } else markdown.answer(bubble, message.text, false);
    }

    private ReplyTraceView traceOf(TextView bubble) {
        return ((View) bubble.getParent()).findViewWithTag("reply-trace");
    }

    private void finishTrace(ChatStore.Message message, ReplyTraceView trace) {
        trace.finish(message.reasoning, message.toolCalls, message.thinkingMillis, !message.text.isEmpty(), message.stopped);
    }

    private void clearReplyFooter(LinearLayout answer) {
        if (readingReply != null && readingReply.getParent() instanceof View controls
                && controls.getParent() == answer) setReadingButton(null);
        int keep = answer.getChildCount() > 2 && ChatRichText.TAG.equals(answer.getChildAt(2).getTag()) ? 3 : 2;
        if (answer.getChildCount() > keep) answer.removeViews(keep, answer.getChildCount() - keep);
    }

    private void selectReplyVersion(ChatStore.Message message, TextView bubble, int index) {
        View answer = (View) bubble.getParent();
        if (answer == null || answer.getParent() != messages || index == message.versionIndex) return;
        ReplyJobs.Job job = store.replies.get(session);
        if (job != null && (job.route != null || session.messages.indexOf(response) >= session.messages.indexOf(message))) {
            int rowIndex = messages.indexOfChild(answer);
            int offset = answer.getTop() - scroll.getScrollY();
            if (readingMessage == message) stopReadingReply();
            job.navigate(() -> session.switchReply(message,index));
            response = job.answer;
            responseView = null;
            followLatest = false;
            rebuildMessageTail(rowIndex);
            replyResizeAnchor = new ViewportAnchor(messages.getChildAt(rowIndex),offset);
            store.writeSession(session,this::showHistorySaveResult);
            actions.onHistoryChanged();
            return;
        }
        if (response != null && session.messages.indexOf(response) >= session.messages.indexOf(message)) {
            finishReply(true);
            if (answer.getParent() != messages || index == message.versionIndex) return;
        }
        keepVersionAnchor(answer);
        VersionAnchor anchor = versionAnchor;
        long gesture = viewportGesture;
        if (bubble instanceof ChatMessageText rich) rich.preserveRichAnchor(() -> {
            if (gesture == viewportGesture && answer.getParent() == messages) {
                replyResizeAnchor = null;
                versionAnchor = anchor;
            } else keepReplyResizeAnchor();
        });
        if (readingMessage == message) stopReadingReply();
        boolean switchedTail = session.switchReply(message, index);
        renderSavedReply(message, bubble);
        ReplyTraceView trace = traceOf(bubble);
        trace.reset();
        if (message.remote) finishTrace(message, trace);
        updateReplyFooter(message, bubble, false);
        if (switchedTail) refreshChangedReplyTail(answer);
        store.writeSession(session, this::showHistorySaveResult);
        if (switchedTail) actions.onHistoryChanged();
    }

    private void refreshChangedReplyTail(View answer) {
        if (readingMessage != null && !session.messages.contains(readingMessage)) stopReadingReply();
        clearHistoryHighlight();
        rebuildMessageTail(messages.indexOfChild(answer) + 1);
    }

    private void rebuildMessageTail(int start) {
        if (start < messages.getChildCount()) messages.removeViews(start, messages.getChildCount() - start);
        int from = firstDisplayed + start;
        int end = Math.min(session.messages.size(), from + MESSAGE_PAGE);
        for (int i = from; i < end; i++) appendMessage(session.messages.get(i));
        refreshReplyActions(lastReplyBefore(from));
    }

    private void updateReplyFooter(ChatStore.Message message, TextView bubble, boolean animate) {
        Context c = getContext();
        LinearLayout answer = (LinearLayout) bubble.getParent();
        clearReplyFooter(answer);
        int replyIndex = firstDisplayed + messages.indexOfChild(answer);
        boolean latestReply = replyIndex >= 0 && replyIndex == lastReplyBefore(session.messages.size());
        ChatStore.Message prompt = latestReply && replyIndex > 0 ? session.messages.get(replyIndex - 1) : null;
        if (message.stopped) {
            TextView stopped = text(c, message.replyError.isEmpty() ? AppLanguage.text("已停止") : message.replyError, 15, replyHint, false);
            answer.addView(stopped, linear(c, MATCH, WRAP));
            if (prompt != null && prompt.fromUser) {
                TextView resume = action(c, message.remote && message.text.isEmpty() && !message.replyError.isEmpty()
                                ? AppLanguage.text("重试") : AppLanguage.text("继续生成"), skin.card,
                        () -> resumeReply(message, bubble));
                int border = skin.dark ? 0xff4a4a50 : 0xffd6d6d8;
                resume.setBackground(new RippleDrawable(ColorStateList.valueOf(skin.dark ? 0x24ffffff : 0x16000000),
                        round(c, skin.card, 22, border), null));
                resume.setTextSize(14);
                resume.setPadding(dp(c, 14), 0, dp(c, 14), 0);
                LinearLayout.LayoutParams resumeLayout = linear(c, WRAP, 37);
                resumeLayout.gravity = Gravity.END;
                resumeLayout.setMargins(0, dp(c, 12), 0, dp(c, 7));
                answer.addView(resume, resumeLayout);
            }
        }
        boolean keyGuide = !message.remote && ApiKeyGuide.isKeyGuide(message.text);
        List<ReplySources.Source> webSources = message.formatted && message.remote && bubble instanceof ChatMessageText remote
                ? remote.richSources() : new ReplySources(message.citations, message.toolCalls).list();
        if (!webSources.isEmpty()) {
            String label = AppLanguage.format("%1$d 个网页", webSources.size());
            LinearLayout badge = new LinearLayout(c);
            badge.setGravity(Gravity.CENTER_VERTICAL);
            badge.setPadding(dp(c, 6), 0, dp(c, 10), 0);
            badge.setBackground(sourceBadgeBackground(c));
            badge.setOnClickListener(v -> openSources(webSources));
            badge.setContentDescription(label);
            int logoWidth = 20 + 13 * (Math.min(4, webSources.size()) - 1);
            badge.addView(SourceLogos.stack(c, webSources), linear(c, logoWidth, 22));
            LinearLayout.LayoutParams labelParams = linear(c, WRAP, WRAP);
            labelParams.leftMargin = dp(c, 6);
            badge.addView(text(c, label, 13, skin.ink, false), labelParams);
            answer.addView(badge, linear(c, WRAP, 33));
        } else if (latestReply && keyGuide) {
            TextView sources = action(c, AppLanguage.text("打开 DeepSeek API Keys"), skin.subtle, this::openKeyPortal);
            sources.setTextSize(13);
            sources.setPadding(dp(c, 10), 0, dp(c, 10), 0);
            var link = c.getDrawable(R.drawable.ds_source_link).mutate();
            link.setBounds(0, 0, dp(c, 15), dp(c, 15));
            link.setTint(replyHint);
            sources.setCompoundDrawablesRelative(link, null, null, null);
            sources.setCompoundDrawablePadding(dp(c, 5));
            answer.addView(sources, linear(c, WRAP, 33));
        }
        int versionCount = message.versions.size();
        if (!latestReply && versionCount < 2) return;
        LinearLayout controls = new LinearLayout(c);
        controls.setTag(VERSION_CONTROLS);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        if (versionCount > 1) {
            int selected = message.versionIndex;
            TextView position = text(c, (selected + 1) + " / " + versionCount, 14, replyHint, false);
            position.setGravity(Gravity.CENTER);
            position.setSingleLine();
            Rect digitBounds = new Rect();
            position.getPaint().getTextBounds("0", 0, 1, digitBounds);
            // The chevron occupies 11.6 units of its 20-unit drawable viewport.
            int arrowSize = Math.round(digitBounds.height() * 20f / 11.6f);
            ImageButton previous = replyVersionArrow(R.drawable.reply_previous, AppLanguage.text("上一版回复"), arrowSize);
            previous.setEnabled(selected > 0);
            previous.setOnClickListener(v -> selectReplyVersion(message, bubble, selected - 1));
            controls.addView(previous, linear(c, 28, 36));
            controls.addView(position, linear(c, WRAP, 36));
            ImageButton next = replyVersionArrow(R.drawable.reply_next, AppLanguage.text("下一版回复"), arrowSize);
            next.setEnabled(selected + 1 < versionCount);
            next.setOnClickListener(v -> selectReplyVersion(message, bubble, selected + 1));
            controls.addView(next, linear(c, 28, 36));
        }
        if (latestReply) appendReplyActions(controls, message, bubble, prompt != null && prompt.fromUser);
        answer.addView(controls, linear(c, MATCH, 36));
        if (animate) {
            controls.setAlpha(0);
            controls.setTranslationY(dp(c, 4));
            controls.animate().alpha(1).translationY(0).setDuration(180).setInterpolator(EASE_OUT).start();
        }
    }

    private void appendUsage(LinearLayout controls, ChatStore.Message message) {
        if (message.usage == null) return;
        ImageButton usage = replyControl(R.drawable.ic_usage_outline_20, AppLanguage.text("本轮消耗额度"));
        usage.setOnClickListener(v -> {
            if (message.usage != null && session.messages.indexOf(message)==lastReplyBefore(session.messages.size()))
                new UsageSheet(getContext(),message.usage,session,message.createdAt,conversationReader).show();
        });
        controls.addView(usage, linear(getContext(),38,36));
    }

    private void appendReplyActions(LinearLayout controls, ChatStore.Message message, TextView bubble,
                                    boolean canRegenerate) {
        Context c = getContext();
        ImageButton copy = replyControl(R.drawable.reply_copy, AppLanguage.text("复制回复"));
        copy.setBackground(null);
        copy.setImageTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{skin.border, replyHint}));
        copy.setOnClickListener(v -> copyReply(copy, message.text));
        ImageButton read = replyControl(R.drawable.ds_read_aloud, AppLanguage.text("朗读回复"));
        read.setBackground(null);
        read.setTag("read-reply");
        read.setOnClickListener(v -> readReply(message, read, false));
        copy.setEnabled(!message.text.isEmpty());
        read.setEnabled(!message.text.isEmpty());
        controls.addView(copy, linear(c, 38, 36));
        controls.addView(read, linear(c, 38, 36));
        appendUsage(controls,message);
        if (readingMessage == message) setReadingButton(read);
        controls.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        ImageButton regenerate = replyControl(R.drawable.reply_regenerate, AppLanguage.text("重新生成"));
        regenerate.setEnabled(canRegenerate);
        regenerate.setOnClickListener(v -> regenerateReply(message, bubble));
        controls.addView(regenerate, linear(c, 38, 36));
    }

    private void regenerateReply(ChatStore.Message message, TextView bubble) {
        int index = session.messages.indexOf(message);
        if (index < 1 || !session.messages.get(index - 1).fromUser) return;
        if (message.remote && !connectedMode()) {
            showNotice(AppLanguage.text("请先在调用管理中设置 API Key"));
            return;
        }
        stopReadingReply();
        finishReply(true);
        if (!session.messages.contains(message)) return;
        clearReplyFooter((LinearLayout) bubble.getParent());
        startReply(message, bubble, true);
    }

    private void openKeyPortal() {
        openBrowser(ApiKeyGuide.KEY_PORTAL);
    }

    private void openSources(List<ReplySources.Source> sources) {
        if (!sources.isEmpty()) new SearchSourcesSheet(getContext(), sources, this::openBrowser).show();
    }

    private void openBrowser(String url) {
        try {
            getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException unavailable) {
            showNotice(AppLanguage.text("当前设备没有可用的浏览器"));
        }
    }

    private ImageButton replyVersionArrow(int icon, String description, int size) {
        Context c = getContext();
        ImageButton button = replyControl(icon, description);
        int disabled = skin.dark ? 0xff5f5f5f : 0xffd1d1d1;
        button.setImageTintList(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_pressed}, {}},
                new int[]{disabled, skin.ink, replyHint}));
        int horizontal = Math.max(0, (dp(c, 28) - size) / 2);
        int vertical = Math.max(0, (dp(c, 36) - size) / 2);
        button.setPadding(horizontal, vertical, horizontal, vertical);
        return button;
    }

    private ImageButton replyControl(int icon, String description) {
        Context c = getContext();
        ImageButton button = glyphButton(c, icon, description, () -> {});
        button.setPadding(dp(c, 9), dp(c, 8), dp(c, 9), dp(c, 8));
        resetReplyIcon(button, icon, description);
        button.setBackground(null);
        button.setForeground(null);
        return button;
    }

    private void resetReplyIcon(ImageButton button, int icon, String description) {
        button.setImageResource(icon);
        button.setImageTintList(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_pressed}, {}},
                new int[]{skin.border, skin.ink, replyHint}));
        button.setContentDescription(description);
    }

    private void copyReply(ImageButton button, String text) {
        copyMessage(text);
        button.setImageResource(R.drawable.reply_copied);
        button.setContentDescription(AppLanguage.text("已复制"));
        button.animate().cancel();
        button.setScaleX(1);
        button.setScaleY(1);
        if (button.getTag() instanceof Runnable priorReset) button.removeCallbacks(priorReset);
        Runnable reset = () -> {
            button.setTag(null);
            button.setImageResource(R.drawable.reply_copy);
            button.setContentDescription(AppLanguage.text("复制回复"));
            if (!button.isAttachedToWindow()) return;
            button.setScaleX(.75f);
            button.setScaleY(.75f);
            button.animate().scaleX(1).scaleY(1).setDuration(180).setInterpolator(EASE_OUT).start();
        };
        button.setTag(reset);
        button.postDelayed(reset, 1200);
    }

    private void copyMessage(String text) {
        getContext().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(AppLanguage.text("对话消息"), text));
        showNotice(AppLanguage.text("已复制"));
    }

    private void readReply(ChatStore.Message message, ImageButton button, boolean automatic) {
        boolean wasReading = readingMessage == message;
        stopReadingReply();
        String text = message.text;
        if (wasReading || text.trim().isEmpty()) return;
        readingMessage = message;
        automaticReading = automatic;
        setReadingButton(button);
        int voice = store.preferences.getInt("voice", 2);
        long generation = readingGeneration;
        Runnable started = () -> {
            if (generation != readingGeneration) return;
            readingStarted = true;
            if (readingReply != null && readingReply.getDrawable() instanceof ReplyReadingBars bars) bars.start();
        };
        if (connectedMode()) {
            speechPlayback = DeepSeekSpeech.play(profile.credentials(), text, VoicePicker.cloudVoice(voice),
                    () -> post(started), error -> post(() -> {
                        if (generation != readingGeneration) return;
                        speechPlayback = null;
                        stopReadingReply();
                        if (error != null) showNotice(error);
                    }));
        } else {
            replySpeech.play(markdown.plainAnswer(text), started, failed -> {
                if (generation != readingGeneration) return;
                stopReadingReply();
                if (failed) showNotice(AppLanguage.text("暂时无法朗读，请检查系统文字转语音"));
            });
        }
    }

    private void setReadingButton(ImageButton button) {
        if (readingReply == button) return;
        if (readingReply != null) {
            if (readingReply.getDrawable() instanceof ReplyReadingBars bars) bars.stop();
            resetReplyIcon(readingReply, R.drawable.ds_read_aloud, AppLanguage.text("朗读回复"));
        }
        readingReply = button;
        if (button == null) return;
        ReplyReadingBars bars = new ReplyReadingBars(dp(getContext(), 20), replyHint, skin.accent);
        button.setImageTintList(null);
        button.setImageDrawable(bars);
        button.setContentDescription(AppLanguage.text("停止朗读"));
        if (readingStarted) bars.start();
    }

    private void stopReadingReply() {
        readingGeneration++;
        readingMessage = null;
        readingStarted = false;
        automaticReading = false;
        if (speechPlayback != null) {
            speechPlayback.cancel();
            speechPlayback = null;
        }
        replySpeech.stop();
        setReadingButton(null);
    }

    private int distanceFromLatest() {
        return messages.getHeight() - scroll.getHeight() - scroll.getScrollY();
    }

    private Drawable sourceBadgeBackground(Context context) {
        var outline = round(context, skin.page, 18, 0);
        outline.setStroke(1, skin.border);
        return new RippleDrawable(ColorStateList.valueOf(skin.dark ? 0x24ffffff : 0x16000000), outline, null);
    }

    private void cancelScrollJump() {
        removeCallbacks(finishJump);
        jumpingToLatest = false;
        cancelReplyFollow();
    }

    private void finishScrollJump() {
        jumpingToLatest = false;
        updateReplyViewport();
    }

    private void followNewReply() {
        cancelScrollJump();
        followLatest = true;
        easingReplyTail = false;
        scroll.post(() -> {
            if (canFollowReply()) scrollProgrammatically(messages.getHeight());
            updateReplyViewport();
        });
    }

    private void keepVersionAnchor(View row) {
        replyResizeAnchor = null;
        int offset = versionAnchor != null && versionAnchor.row() == row ? versionAnchor.bottomOffset()
                : versionControlsBottom(row) - scroll.getScrollY();
        versionAnchor = new VersionAnchor(row, offset);
        cancelScrollJump();
        followLatest = false;
    }

    private int versionControlsBottom(View row) {
        View controls = row.findViewWithTag(VERSION_CONTROLS);
        return controls == null ? row.getBottom() : row.getTop() + controls.getBottom();
    }

    private void restoreVersionAnchor() {
        if (versionAnchor == null) return;
        VersionAnchor anchor = versionAnchor;
        versionAnchor = null;
        if (anchor.row().getParent() == messages) {
            scrollProgrammatically(versionControlsBottom(anchor.row()) - anchor.bottomOffset());
        }
        updateReplyViewport();
    }

    private void keepReplyResizeAnchor() {
        if (replyResizeAnchor != null || versionAnchor != null || followLatest
                || promptEdit != null || alignHistoryMatch || scroll.getHeight() == 0) return;
        int viewportTop = scroll.getScrollY();
        int start = 0;
        int end = messages.getChildCount();
        while (start < end) {
            int middle = (start + end) >>> 1;
            if (messages.getChildAt(middle).getBottom() <= viewportTop) start = middle + 1;
            else end = middle;
        }
        View row = messages.getChildAt(start);
        if (row != null) replyResizeAnchor = new ViewportAnchor(row, row.getTop() - viewportTop);
    }

    private void restoreReplyResizeAnchor() {
        ViewportAnchor anchor = replyResizeAnchor;
        replyResizeAnchor = null;
        if (anchor == null) return;
        if (anchor.row().getParent() == messages && !followLatest)
            scrollProgrammatically(anchor.row().getTop() - anchor.topOffset());
        updateReplyViewport();
    }

    private void updateReplyViewport() {
        if (drawerMoving || showSessionAtBottom || showSessionAtTop
                || versionAnchor != null || replyResizeAnchor != null) return;
        if (promptEdit != null) {
            int bottom = promptEdit.row().getBottom() + dp(getContext(), 8);
            scrollProgrammatically(Math.max(0, bottom - scroll.getHeight()));
        } else if (alignHistoryMatch && historyMatchRow.getHeight() > 0 && scroll.getHeight() > 0) {
            int inset = Math.max(dp(getContext(), 12), (scroll.getHeight() - historyMatchRow.getHeight()) / 2);
            int target = Math.max(0, Math.min(messages.getHeight() - scroll.getHeight(), historyMatchRow.getTop() - inset));
            scrollProgrammatically(target);
            followLatest = false;
        } else if (canFollowReply()) {
            if (response != null) easingReplyTail = true;
            if (distanceFromLatest() > 0) {
                if (easingReplyTail) scheduleReplyFollow();
                else scrollProgrammatically(messages.getHeight());
            }
        }
        refreshJumpButton();
        refreshScrollIndicator(false);
    }

    private boolean canFollowReply() {
        return !drawerMoving && followsBottom();
    }

    private boolean followsBottom() {
        return followLatest && !showSessionAtBottom && !showSessionAtTop
                && displayedEnd() == session.messages.size() && versionAnchor == null && replyResizeAnchor == null
                && promptEdit == null
                && !jumpingToLatest && !trackingScrollTouch && !alignHistoryMatch
                && scroll.getVisibility() == VISIBLE;
    }

    private void scheduleReplyFollow() {
        if (replyFramePosted) return;
        replyFramePosted = true;
        scroll.postOnAnimation(followReplyFrame);
    }

    private void cancelReplyFollow() {
        if (!replyFramePosted) return;
        scroll.removeCallbacks(followReplyFrame);
        replyFramePosted = false;
    }

    private void advanceReplyFollow() {
        replyFramePosted = false;
        if (!canFollowReply()) return;
        int distance = distanceFromLatest();
        if (distance > 0) {
            int step = Math.min(dp(getContext(), 64), (int) Math.ceil(distance * .28));
            scrollProgrammatically(scroll.getScrollY() + step);
            if (distanceFromLatest() > 0) scheduleReplyFollow();
        }
        refreshJumpButton();
        refreshScrollIndicator(false);
    }

    private void scrollProgrammatically(int offset) {
        boolean previous = applyingLatest;
        applyingLatest = true;
        try { scroll.scrollTo(0, offset); }
        finally { applyingLatest = previous; }
    }

    private void refreshJumpButton() {
        boolean visible = promptEdit == null && scroll.getVisibility() == VISIBLE && !(easingReplyTail && canFollowReply())
                && (displayedEnd() < session.messages.size() || distanceFromLatest() >= dp(getContext(), 48));
        if (visible == (jumpLatest.getVisibility() == VISIBLE)) return;
        jumpLatest.animate().cancel();
        if (visible) {
            jumpLatest.setVisibility(VISIBLE);
            jumpLatest.setAlpha(0);
            jumpLatest.setTranslationY(dp(getContext(), 4));
            jumpLatest.animate().alpha(1).translationY(0).setDuration(170).setInterpolator(EASE_OUT).start();
        } else jumpLatest.setVisibility(GONE);
    }

    private void refreshScrollIndicator(boolean scrolling) {
        if (!scrolling && scrollThumb.getVisibility() != VISIBLE) return;
        int viewport = scroll.getHeight();
        int total = messages.getHeight();
        int range = total - viewport;
        if (scroll.getVisibility() != VISIBLE || range <= 1) {
            removeCallbacks(fadeScrollThumb);
            scrollThumb.animate().cancel();
            scrollThumb.setVisibility(INVISIBLE);
            scrollThumb.setAlpha(0);
            return;
        }
        int inset = dp(getContext(), 4);
        int track = Math.max(1, viewport - 2 * inset);
        int size = Math.min(track, Math.max(dp(getContext(), 14), Math.round(track * (float) viewport / total)));
        var params = scrollThumb.getLayoutParams();
        if (params.height != size) {
            params.height = size;
            scrollThumb.setLayoutParams(params);
        }
        float position = Math.max(0, Math.min(1, scroll.getScrollY() / (float) range));
        scrollThumb.setTranslationY(inset + (track - size) * position);
        if (!scrolling) return;
        removeCallbacks(fadeScrollThumb);
        scrollThumb.animate().cancel();
        scrollThumb.setVisibility(VISIBLE);
        scrollThumb.setAlpha(.55f);
        if (!draggingScrollThumb) postDelayed(fadeScrollThumb, 550);
    }

    private void fadeScrollIndicator() {
        scrollThumb.animate().alpha(0).setDuration(220)
                .withEndAction(() -> scrollThumb.setVisibility(INVISIBLE)).start();
    }
}
