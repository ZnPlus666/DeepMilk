package studio.deepsink.study;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import androidx.exifinterface.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static studio.deepsink.study.Ui.*;
import static studio.deepsink.study.ChatPage.COMPOSER_ACTION_HEIGHT_DP;
import static studio.deepsink.study.ChatPage.COMPOSER_ACTION_WIDTH_DP;

@SuppressWarnings("deprecation")
public final class CameraReviewActivity extends Activity {
    static final String OUTPUT = "cameraOutput";
    static final String PROMPT = "cameraPrompt";
    static final String SEND = "cameraSend";
    static final String CAPTURE = "captureImmediately";
    private static final String PHOTO_READY = "photoReady", PHOTO_MIRRORED = "photoMirrored";
    private static final String CAMERA_ZOOM = "cameraZoom";
    private static final int CAMERA_PERMISSION = 1;
    private static final int MICROPHONE_PERMISSION = 2;
    private static final int CAMERA_BACKGROUND = 0xff0c0d0e;
    private static final int CAMERA_INK = 0xfff7f7f8;

    private record ReviewDraft(PhotoMarkupView.Draft markup, String prompt) {}
    private final ExecutorService photos = Executors.newSingleThreadExecutor();

    private Uri output;
    private Colors skin;
    private PhotoMarkupView markup;
    private LinearLayout reviewControls, reviewToolbar, markupCaption, captureControls, captureCaption, zoomButtons;
    private SurfaceView preview;
    private CameraPreviewTransition previewTransition;
    private NativePhotoCamera photoCamera;
    private ImageButton shutter, flash, flip;
    private boolean nativeCapture, capturing, cameraReady, mirrorPhoto, askingCameraPermission, cameraPermissionRequested, photoWritten;
    private int photoReadGeneration;
    private float cameraZoom = 1, cameraMaxZoom = 1;
    private int cameraFlash;
    private CameraReviewLayout root;
    private TextView voiceNoticeView;
    private final Runnable dismissVoiceNotice = this::fadeVoiceNotice;
    private TextView notice, voicePad;
    private ImageButton undo, redo, crop, add, voice, send;
    private EditText question;
    private View questionHoldTarget, voiceDivider;
    private VoiceHold questionHold, padHold, voiceHold;
    private RecordingFeedback recordingFeedback;
    private VoiceCapture recording;
    private VoiceRecognitionPanel voiceStatus;
    private boolean voiceMode, keyboardVisible, dismissInputTouch;
    private long voiceGeneration;
    private boolean reviewing, saving;
    private PhotoPreviewDialog cropDialog;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.activityContext(ChatFontSize.activityContext(base)));
    }

    @Override protected void onCreate(Bundle state) {
        var preferences = getSharedPreferences("study", MODE_PRIVATE);
        setTheme(theme(true, Personalization.read(preferences)));
        super.onCreate(state);
        output = getIntent().getParcelableExtra(OUTPUT);
        if (output == null) {
            finish();
            return;
        }
        skin = colors(this);
        nativeCapture = getIntent().getBooleanExtra(CAPTURE, false);
        if (state != null) cameraZoom = state.getFloat(CAMERA_ZOOM, 1);
        getWindow().setStatusBarColor(CAMERA_BACKGROUND);
        getWindow().setNavigationBarColor(CAMERA_BACKGROUND);
        getWindow().getDecorView().setSystemUiVisibility(0);
        buildUi();

        if (getLastNonConfigurationInstance() instanceof ReviewDraft draft) {
            markup.restore(draft.markup());
            question.setText(draft.prompt());
            showReview();
        } else {
            if (state != null) question.setText(state.getString(PROMPT, ""));
            if (nativeCapture && (state == null || !state.getBoolean(PHOTO_READY))) beginCapture();
            else {
                mirrorPhoto = state != null && state.getBoolean(PHOTO_MIRRORED);
                photoWritten = true;
                loadPhoto();
            }
        }
    }

    private void buildUi() {
        root = new CameraReviewLayout(this);
        root.setBackgroundColor(CAMERA_BACKGROUND);
        root.setFocusableInTouchMode(true);
        LinearLayout screen = column();
        screen.setBackgroundColor(CAMERA_BACKGROUND);
        screen.setFocusableInTouchMode(true);
        root.setScene(screen);
        setContentView(root);
        buildHeader(screen);

        FrameLayout imageArea = nativeCapture ? new PhotoViewport(this) : new FrameLayout(this);
        LinearLayout.LayoutParams imageLayout = nativeCapture ? linear(this, MATCH, WRAP)
                : new LinearLayout.LayoutParams(MATCH, 0, 1);
        imageLayout.setMargins(dp(this, 6), dp(this, nativeCapture ? 28 : 4), dp(this, 6), dp(this, 4));
        screen.addView(imageArea, imageLayout);
        if (nativeCapture) {
            preview = new SurfaceView(this);
            imageArea.addView(preview, frame(this, MATCH, MATCH, Gravity.TOP));
        }
        notice = text(this, AppLanguage.text("正在读取照片…"), 14, CAMERA_INK, false);
        notice.setGravity(Gravity.CENTER);
        notice.setPadding(dp(this, 12), dp(this, 8), dp(this, 12), dp(this, 8));
        notice.setBackground(round(this, 0xff26272b, 12, 0xff37383b));
        imageArea.addView(notice, frame(this, WRAP, WRAP, Gravity.CENTER));

        markup = new PhotoMarkupView(this, skin.accent, this::updateReviewActions);
        if (nativeCapture) markup.setBackgroundColor(CAMERA_BACKGROUND);
        markup.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                dismissInputTouch = question != null && question.hasFocus();
                if (dismissInputTouch) hideKeyboard();
            }
            boolean consumed = dismissInputTouch;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) dismissInputTouch = false;
            return consumed;
        });
        markup.setVisibility(View.GONE);
        imageArea.addView(markup, frame(this, MATCH, MATCH, Gravity.CENTER));
        if (nativeCapture) {
            previewTransition = new CameraPreviewTransition(this);
            imageArea.addView(previewTransition, frame(this, MATCH, MATCH, Gravity.CENTER));
            notice.bringToFront();
        }
        LinearLayout composer = column();
        ChatPage.styleComposerCard(composer);
        reviewControls = ChatPage.createComposerArea(composer);
        reviewControls.setVisibility(View.INVISIBLE);
        root.addView(reviewControls, frame(this, MATCH, WRAP, Gravity.BOTTOM));
        buildReviewComposer(root, composer);
        if (nativeCapture) buildCaptureControls(imageArea);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) updateKeyboardVisibility(insets.isVisible(WindowInsets.Type.ime()));
            return view.onApplyWindowInsets(insets);
        });
        root.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (Build.VERSION.SDK_INT < 30)
                updateKeyboardVisibility(root.sceneHeight() - root.getHeight() > dp(this, 100));
        });
        root.requestFocus();
        root.requestApplyInsets();
    }

    private void buildHeader(LinearLayout screen) {
        FrameLayout header = new FrameLayout(this);
        screen.addView(header, linear(this, MATCH, 56));
        ImageButton close = cameraIcon(R.drawable.study_close, AppLanguage.text("退出相机"), () -> {
            if (!saving) finish();
        });
        FrameLayout.LayoutParams left = frame(this, 48, 48, Gravity.START | Gravity.CENTER_VERTICAL);
        left.setMarginStart(dp(this, 4));
        header.addView(close, left);
        markupCaption = cameraCaption(R.drawable.camera_lasso, AppLanguage.text("圈选区域提问"));
        header.addView(markupCaption, frame(this, WRAP, WRAP, Gravity.CENTER));
        markupCaption.setVisibility(View.GONE);
        captureCaption = cameraCaption(R.drawable.camera_recognize, AppLanguage.text("图像识别"));
        captureCaption.setVisibility(nativeCapture ? View.VISIBLE : View.GONE);
        header.addView(captureCaption, frame(this, WRAP, WRAP, Gravity.CENTER));

        reviewToolbar = row();
        undo = cameraIcon(R.drawable.camera_undo, AppLanguage.text("撤销笔迹"), () -> markup.undo());
        redo = cameraIcon(R.drawable.camera_redo, AppLanguage.text("重做笔迹"), () -> markup.redo());
        for (ImageButton button : new ImageButton[]{undo, redo}) {
            int inset = dp(this, 13);
            button.setPadding(inset, inset, inset, inset);
        }
        reviewToolbar.addView(undo, linear(this, 48, 48));
        reviewToolbar.addView(redo, linear(this, 48, 48));
        header.addView(reviewToolbar, frame(this, WRAP, 48, Gravity.CENTER));
        reviewToolbar.setVisibility(View.GONE);

        crop = cameraIcon(R.drawable.photo_crop, AppLanguage.text("裁剪照片"), this::cropPhoto);
        FrameLayout.LayoutParams right = frame(this, 48, 48, Gravity.END | Gravity.CENTER_VERTICAL);
        right.setMarginEnd(dp(this, 4));
        header.addView(crop, right);
        crop.setVisibility(View.GONE);
    }

    private LinearLayout cameraCaption(int resource, String label) {
        LinearLayout caption = row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(resource);
        icon.setColorFilter(CAMERA_INK);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        caption.addView(icon, linear(this, 18, 18));
        TextView text = text(this, label, 15, CAMERA_INK, true);
        text.setPaddingRelative(dp(this, 6), 0, 0, 0);
        caption.addView(text, linear(this, WRAP, 36));
        return caption;
    }

    private ImageButton cameraIcon(int resource, String label, Runnable action) {
        ImageButton button = glyphButton(this, resource, label, action);
        button.setImageTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[0]},
                new int[]{0xff96969a, CAMERA_INK}));
        return button;
    }

    private void buildCaptureControls(FrameLayout imageArea) {
        captureControls = column();
        captureControls.setGravity(Gravity.CENTER_HORIZONTAL);
        captureControls.setPadding(0, dp(this, 8), 0, dp(this, 52));
        zoomButtons = row();
        zoomButtons.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams zoomPosition = frame(this, WRAP, 40, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        zoomPosition.bottomMargin = dp(this, 8);
        imageArea.addView(zoomButtons, zoomPosition);
        FrameLayout buttons = new FrameLayout(this);
        captureControls.addView(buttons, linear(this, MATCH, 100));
        shutter = new ImageButton(this);
        shutter.setContentDescription(AppLanguage.text("拍照"));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xfffafafa);
        circle.setStroke(dp(this, 5), 0xff343434);
        shutter.setBackground(circle);
        shutter.setOnClickListener(view -> {
            if (!cameraReady || capturing) return;
            capturing = true;
            setCameraReady(false);
            shutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            photoCamera.capture();
        });
        buttons.addView(shutter, frame(this, 82, 82, Gravity.CENTER));
        flash = cameraIcon(R.drawable.camera_flash_off, AppLanguage.text("闪光灯关闭"), () -> {
            cameraFlash = (cameraFlash + 1) % 3;
            photoCamera.flash(cameraFlash);
            flash.setImageResource(switch (cameraFlash) {
                case 1 -> R.drawable.camera_flash_auto;
                case 2 -> R.drawable.camera_flash;
                default -> R.drawable.camera_flash_off;
            });
            String value = new String[]{AppLanguage.text("关闭"), AppLanguage.text("自动"), AppLanguage.text("开启")}[cameraFlash];
            flash.setContentDescription(AppLanguage.text("闪光灯") + value);
            voiceNotice(AppLanguage.text("闪光灯：") + value);
        });
        styleCaptureSideButton(flash);
        var flashPosition = frame(this, 48, 48, Gravity.START | Gravity.CENTER_VERTICAL);
        flashPosition.leftMargin = dp(this, 36);
        buttons.addView(flash, flashPosition);
        flip = cameraIcon(R.drawable.camera_flip, AppLanguage.text("切换前后摄像头"), () -> {
            if (capturing) return;
            setCameraReady(false);
            cameraZoom = 1;
            previewTransition.cover(null);
            photoCamera.switchLens();
        });
        styleCaptureSideButton(flip);
        var flipPosition = frame(this, 48, 48, Gravity.END | Gravity.CENTER_VERTICAL);
        flipPosition.rightMargin = dp(this, 36);
        buttons.addView(flip, flipPosition);
        root.addView(captureControls, frame(this, MATCH, WRAP, Gravity.BOTTOM));
        photoCamera = new NativePhotoCamera(this, preview, output, new NativePhotoCamera.Listener() {
            @Override public void ready(boolean front, boolean canFlash, float maxZoom) {
                if (reviewing || isFinishing() || isDestroyed()) return;
                cameraMaxZoom = maxZoom;
                cameraZoom = Math.max(1, Math.min(cameraZoom, maxZoom));
                capturing = false;
                setCameraReady(true);
                flash.setEnabled(canFlash);
                flash.setAlpha(canFlash ? 1 : .35f);
                notice.setVisibility(View.GONE);
                rebuildZoomButtons();
                previewTransition.reveal(preview);
            }
            @Override public void captured(boolean front) {
                if (isFinishing() || isDestroyed()) return;
                mirrorPhoto = front;
                photoWritten = true;
                loadPhoto();
            }
            @Override public void failed(String message) {
                if (isFinishing() || isDestroyed()) return;
                capturing = false;
                setCameraReady(false);
                notice.setText(AppLanguage.text("无法启动相机，点击重试"));
                notice.setVisibility(View.VISIBLE);
                voiceNotice(message);
            }
        });
        photoCamera.zoom(cameraZoom);
        notice.setOnClickListener(view -> {
            cameraPermissionRequested = false;
            startCamera();
        });
        ScaleGestureDetector pinch = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                if (!cameraReady || capturing) return false;
                cameraZoom = Math.max(1, Math.min(cameraMaxZoom, cameraZoom * detector.getScaleFactor()));
                photoCamera.zoom(cameraZoom);
                return true;
            }
        });
        preview.setOnTouchListener((view, event) -> {
            pinch.onTouchEvent(event);
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) updateZoomButtons(true);
            return true;
        });
        setCameraReady(false);
        rebuildZoomButtons();
    }

    private void styleCaptureSideButton(ImageButton button) {
        // Keep a generous touch target around the smaller official 24dp glyph.
        int inset = dp(this, 12);
        button.setPadding(inset, inset, inset, inset);
        button.setBackground(round(this, 0xff202020, 24, 0));
    }

    private void rebuildZoomButtons() {
        updateZoomButtons(false);
    }

    private void updateZoomButtons(boolean animate) {
        int count = 0, selectedIndex = 0;
        float nearest = Float.MAX_VALUE;
        for (int zoom : new int[]{1, 2, 5}) {
            if (zoom > cameraMaxZoom) continue;
            float distance = Math.abs((float) Math.log(cameraZoom / zoom));
            if (distance < nearest) {
                nearest = distance;
                selectedIndex = count;
            }
            count++;
        }
        if (zoomButtons.getChildCount() != count) {
            zoomButtons.removeAllViews();
            for (int zoom : new int[]{1, 2, 5}) {
                if (zoom > cameraMaxZoom) continue;
                TextView choice = text(this, "", 13, CAMERA_INK, true);
                choice.setTag(zoom);
                choice.setGravity(Gravity.CENTER);
                choice.setContentDescription(zoom + AppLanguage.text("倍变焦"));
                choice.setOnClickListener(view -> {
                    if (!cameraReady || capturing) return;
                    cameraZoom = zoom;
                    photoCamera.zoomSmooth(zoom);
                    updateZoomButtons(true);
                });
                LinearLayout.LayoutParams position = linear(this, 32, 32);
                position.setMargins(dp(this, 4), 0, dp(this, 4), 0);
                zoomButtons.addView(choice, position);
            }
        }
        String selectedLabel = (Math.abs(cameraZoom - Math.round(cameraZoom)) < .05f
                ? Integer.toString(Math.round(cameraZoom))
                : String.format(java.util.Locale.ROOT, "%.1f", cameraZoom)) + "×";
        for (int i = 0; i < count; i++) {
            TextView choice = (TextView) zoomButtons.getChildAt(i);
            boolean selected = i == selectedIndex;
            choice.setSelected(selected);
            choice.setText(selected ? selectedLabel : choice.getTag().toString());
            choice.setTextColor(selected ? 0xffffcd70 : CAMERA_INK);
            choice.setBackground(selected ? round(this, 0x99000000, 16, 0) : null);
        }
        // Translate the existing strip so each selected ratio arrives at the finder center.
        float target = dp(this, (count - 1 - 2 * selectedIndex) * 20);
        zoomButtons.animate().cancel();
        if (animate) zoomButtons.animate().translationX(target).setDuration(180).setInterpolator(EASE_OUT).start();
        else zoomButtons.setTranslationX(target);
    }

    private void setCameraReady(boolean ready) {
        cameraReady = ready;
        if (shutter != null) {
            shutter.setEnabled(ready);
            shutter.setAlpha(ready ? 1 : .45f);
            flip.setEnabled(ready);
            flash.setEnabled(ready);
        }
    }

    private void beginCapture() {
        root.setKeepScreenOn(true);
        setCameraReady(false);
        stopReviewVoice();
        hideKeyboard();
        reviewing = capturing = mirrorPhoto = false;
        photoWritten = false;
        ++photoReadGeneration;
        reviewControls.setVisibility(View.INVISIBLE);
        previewTransition.cover(markup.draft().photo());
        markup.setVisibility(View.GONE);
        preview.setVisibility(View.VISIBLE);
        captureControls.setVisibility(View.VISIBLE);
        zoomButtons.setVisibility(View.VISIBLE);
        captureCaption.setVisibility(View.VISIBLE);
        updateReviewActions();
        notice.setVisibility(View.GONE);
        startCamera();
    }

    private void startCamera() {
        if (!nativeCapture || reviewing || isFinishing() || isDestroyed()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!askingCameraPermission && !cameraPermissionRequested) {
                askingCameraPermission = true;
                cameraPermissionRequested = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            } else if (!askingCameraPermission) {
                notice.setText(AppLanguage.text("拍照需要相机权限，点击重试"));
                notice.setVisibility(View.VISIBLE);
            }
            return;
        }
        photoCamera.start();
    }

    private void buildReviewComposer(FrameLayout root, LinearLayout composer) {
        HorizontalScrollView suggestions = ChatPage.createAttachmentSuggestions(this);
        ChatPage.bindAttachmentSuggestions(suggestions, ChatPage.PHOTO_SUGGESTIONS, false, prompt -> {
            if (saving) return;
            question.setText(prompt);
            exportPhoto(true);
        });
        LinearLayout.LayoutParams card = (LinearLayout.LayoutParams) composer.getLayoutParams();
        LinearLayout.LayoutParams suggestionRow = linear(this, MATCH, ChatPage.ATTACHMENT_SUGGESTIONS_HEIGHT_DP);
        int startPadding = composer.getPaddingStart();
        int endPadding = composer.getPaddingEnd();
        suggestionRow.topMargin = composer.getPaddingTop();
        suggestionRow.bottomMargin = dp(this, 7);
        suggestionRow.setMarginStart(card.getMarginStart() + startPadding);
        suggestionRow.setMarginEnd(card.getMarginEnd() + endPadding);
        reviewControls.addView(suggestions, 0, suggestionRow);
        composer.setPaddingRelative(startPadding, 0, endPadding, composer.getPaddingBottom());
        FrameLayout inputSlot = new FrameLayout(this);
        inputSlot.setMinimumHeight(dp(this, 48));
        composer.addView(inputSlot, linear(this, MATCH, WRAP));
        question = ChatPage.createComposerInput(this);
        inputSlot.addView(question, frame(this, MATCH, WRAP, Gravity.TOP));
        questionHoldTarget = new View(this);
        questionHoldTarget.setContentDescription(AppLanguage.text("发消息或按住说话"));
        questionHoldTarget.setOnClickListener(v -> focusQuestion());
        inputSlot.addView(questionHoldTarget, frame(this, MATCH, 48, Gravity.TOP));
        voicePad = text(this, AppLanguage.text("按住说话"), 16, skin.ink, true);
        voicePad.setGravity(Gravity.CENTER);
        voicePad.setOnClickListener(v -> voiceNotice(AppLanguage.text("按住说话，上滑取消")));
        inputSlot.addView(voicePad, frame(this, MATCH, 48, Gravity.TOP));
        voiceDivider = new View(this);
        voiceDivider.setBackgroundColor(skin.dark ? skin.border : 0xffeeeeef);
        FrameLayout.LayoutParams divider = frame(this, MATCH, 1, Gravity.BOTTOM);
        divider.leftMargin = divider.rightMargin = dp(this, 5);
        inputSlot.addView(voiceDivider, divider);

        LinearLayout submit = row();
        composer.addView(submit, ChatPage.composerToolbarLayout(this));
        add = glyphButton(this, R.drawable.study_plus, AppLanguage.text("添加附件"), () -> exportPhoto(false));
        voice = glyphButton(this, R.drawable.ds_voice, AppLanguage.text("切换到语音输入"), () -> setVoiceMode(!voiceMode));
        send = ChatPage.composerSendButton(this, () -> exportPhoto(true));
        ChatPage.addComposerModeButtons(submit,
                modeButton(skin.milk ? AppLanguage.text("深度求奶") : AppLanguage.text("深度思考"), true),
                modeButton(skin.milk ? AppLanguage.text("智奶搜索") : AppLanguage.text("智能搜索"), false));
        ChatPage.sizeComposerIcon(add, 26);
        ChatPage.sizeComposerIcon(voice, 26);
        submit.addView(add, composerActionLayout(0));
        int gap = ChatPage.composerActionGap(this);
        submit.addView(voice, composerActionLayout(gap));
        submit.addView(send, composerActionLayout(gap));
        installReviewVoice(root, inputSlot);
    }

    private ComposerModeButton modeButton(String label, boolean thinking) {
        boolean initial = getIntent().getBooleanExtra(ChatPage.modePreference(thinking), true);
        return ChatPage.createModeButton(this, getSharedPreferences("study", MODE_PRIVATE), label, thinking, initial);
    }

    private LinearLayout.LayoutParams composerActionLayout(int gap) {
        LinearLayout.LayoutParams params = linear(this, COMPOSER_ACTION_WIDTH_DP, COMPOSER_ACTION_HEIGHT_DP);
        params.setMarginStart(dp(this, gap));
        return params;
    }

    private void installReviewVoice(FrameLayout root, FrameLayout inputSlot) {
        ProfileStore profile = new ProfileStore(getSharedPreferences("study", MODE_PRIVATE));
        voiceStatus = new VoiceRecognitionPanel(this, profile, text -> {
            String previous = question.getText().toString().trim();
            question.setText(previous.isEmpty() ? text : previous + "\n" + text);
            setVoiceMode(false);
        }, this::voiceNotice);
        reviewControls.addView(voiceStatus, 0, linear(this, MATCH, WRAP));
        recordingFeedback = new RecordingFeedback(this, inputSlot);
        recordingFeedback.setVisibility(View.GONE);
        root.addView(recordingFeedback, frame(this, MATCH, MATCH, Gravity.BOTTOM));
        VoiceHold.Listener events = new VoiceHold.Listener() {
            private final int[] position = new int[2];

            @Override public void onHoldStarted(float x, float y) {
                if (!reviewing || saving || recording != null) return;
                if (!profile.hasKey()) {
                    voiceNotice(AppLanguage.text("请先在调用管理中填写 API Key"));
                    return;
                }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE_PERMISSION);
                    return;
                }
                cancelTranscription();
                recording = VoiceCapture.start(CameraReviewActivity.this, ended -> runOnUiThread(() -> {
                    if (recording != ended) return;
                    onHoldEnded(false, android.os.SystemClock.uptimeMillis());
                    questionHold.reset(true);
                    padHold.reset(true);
                    voiceHold.reset(true);
                }));
                recordingFeedback.getLocationOnScreen(position);
                recordingFeedback.begin(screenX(x), screenY(y), true, recording);
                recordingFeedback.setVisibility(View.VISIBLE);
                inputSlot.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override public void onFingerMoved(float x, float y) {
                if (recording != null) recordingFeedback.moveTo(screenX(x), screenY(y));
            }

            @Override public void onCancelChanged(boolean cancel) {
                if (recording != null) recordingFeedback.setCancelling(cancel);
            }

            @Override public void onHoldEnded(boolean cancelled, long releasedAt) {
                VoiceCapture capture = recording;
                if (capture == null) return;
                recording = null;
                recordingFeedback.end();
                if (cancelled) capture.end(releasedAt, null);
                else transcribe(capture, releasedAt);
            }

            private float screenX(float x) { return (x - position[0]) / Math.max(1, root.getWidth()); }
            private float screenY(float y) { return (y - position[1]) / Math.max(1, root.getHeight()); }
        };
        questionHold = new VoiceHold(questionHoldTarget, events);
        padHold = new VoiceHold(voicePad, events, 0);
        voiceHold = new VoiceHold(voice, events);
        question.setOnFocusChangeListener((view, focused) -> refreshQuestionMode());
        question.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                refreshQuestionMode();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        refreshQuestionMode();
    }

    private void focusQuestion() {
        question.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(question, InputMethodManager.SHOW_IMPLICIT);
    }

    private void refreshQuestionMode() {
        question.setVisibility(voiceMode ? View.INVISIBLE : View.VISIBLE);
        voicePad.setVisibility(voiceMode ? View.VISIBLE : View.GONE);
        voiceDivider.setVisibility(voiceMode ? View.VISIBLE : View.GONE);
        questionHoldTarget.setVisibility(!voiceMode && !question.hasFocus() && question.length() == 0
                ? View.VISIBLE : View.GONE);
        question.setHint(question.hasFocus() ? AppLanguage.text("发消息") : AppLanguage.text("发消息或按住说话"));
    }

    private void updateKeyboardVisibility(boolean visible) {
        if (keyboardVisible && !visible && question.hasFocus()) {
            question.clearFocus();
            root.requestFocus();
        }
        keyboardVisible = visible;
        refreshQuestionMode();
    }

    private void setVoiceMode(boolean enabled) {
        voiceMode = enabled;
        voice.setImageResource(enabled ? R.drawable.ds_keyboard : R.drawable.ds_voice);
        voice.setContentDescription(enabled ? AppLanguage.text("切换到文字输入") : AppLanguage.text("切换到语音输入"));
        if (enabled) hideKeyboard();
        refreshQuestionMode();
        if (!enabled) focusQuestion();
    }

    private void voiceNotice(String message) {
        if (root == null || isFinishing() || isDestroyed()) return;
        root.removeCallbacks(dismissVoiceNotice);
        if (voiceNoticeView == null) {
            voiceNoticeView = text(this, "", 14, 0xffffffff, true);
            voiceNoticeView.setGravity(Gravity.CENTER);
            voiceNoticeView.setPadding(dp(this, 18), dp(this, 9), dp(this, 18), dp(this, 9));
            voiceNoticeView.setBackground(round(this, 0xff333333, 16, 0));
            voiceNoticeView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        } else {
            voiceNoticeView.animate().cancel();
            root.removeView(voiceNoticeView);
        }
        voiceNoticeView.setText(AppLanguage.text(message));
        voiceNoticeView.setAlpha(0);
        voiceNoticeView.setScaleX(.9f);
        voiceNoticeView.setScaleY(.9f);
        var position = frame(this, WRAP, WRAP, Gravity.CENTER);
        position.setMargins(dp(this, 22), 0, dp(this, 22), 0);
        root.addView(voiceNoticeView, position);
        voiceNoticeView.animate().alpha(1).scaleX(1).scaleY(1).setDuration(NOTICE_ENTER_MS)
                .setInterpolator(EASE_OUT).start();
        root.postDelayed(dismissVoiceNotice, NOTICE_HOLD_MS);
    }

    private void fadeVoiceNotice() {
        if (root == null || voiceNoticeView == null) return;
        voiceNoticeView.animate().alpha(0).scaleX(.9f).scaleY(.9f).setDuration(NOTICE_FADE_MS)
                .setInterpolator(EASE_OUT).withEndAction(() -> root.removeView(voiceNoticeView)).start();
    }

    private void transcribe(VoiceCapture capture, long releasedAt) {
        long token = ++voiceGeneration;
        capture.end(releasedAt, result -> runOnUiThread(() -> {
            if (token != voiceGeneration || !reviewing || saving) { voiceStatus.keep(result.draft()); return; }
            if (result.error() != null) {
                if (result.draft() != null) voiceStatus.failed(result.draft(), result.error());
                else voiceNotice(result.error());
                return;
            }
            if (result.draft() == null) { voiceStatus.recover(); return; }
            voiceStatus.start(result.draft(), text -> {
                String previous = question.getText().toString().trim();
                question.setText(previous.isEmpty() ? text : previous + "\n" + text);
                if (previous.isEmpty()) exportPhoto(true);
                else setVoiceMode(false);
            });
        }));
    }

    private void cancelTranscription() {
        ++voiceGeneration;
        if (voiceStatus != null) voiceStatus.cancel();
    }

    private void stopReviewVoice() {
        if (questionHold != null) {
            questionHold.reset(true);
            padHold.reset(true);
            voiceHold.reset(true);
        }
        cancelTranscription();
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void setAvailable(View button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : .4f);
    }

    private void updateReviewActions() {
        boolean hasInkHistory = markup.canUndo() || markup.canRedo();
        crop.setVisibility(reviewing ? View.VISIBLE : View.GONE);
        reviewToolbar.setVisibility(reviewing && hasInkHistory ? View.VISIBLE : View.GONE);
        markupCaption.setVisibility(reviewing && !hasInkHistory ? View.VISIBLE : View.GONE);
        setAvailable(undo, !saving && markup.canUndo());
        setAvailable(redo, !saving && markup.canRedo());
        setAvailable(crop, !saving);
        setAvailable(add, !saving);
        setAvailable(voice, !saving);
        setAvailable(send, !saving);
    }

    @Override protected void onPause() {
        stopReviewVoice();
        if (photoCamera != null) {
            if (!reviewing && !photoWritten) previewTransition.cover(null);
            photoCamera.stop();
            capturing = false;
            setCameraReady(false);
        }
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (photoCamera != null && !reviewing && !photoWritten) startCamera();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == CAMERA_PERMISSION) {
            askingCameraPermission = false;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startCamera();
            else {
                notice.setText(AppLanguage.text("拍照需要相机权限，点击重试"));
                notice.setVisibility(View.VISIBLE);
                voiceNotice(AppLanguage.text("拍照需要相机权限"));
            }
        } else if (request == MICROPHONE_PERMISSION) {
            voiceNotice(results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED
                    ? AppLanguage.text("已授权，再次按住说话即可录音") : AppLanguage.text("语音输入需要麦克风权限"));
        }
    }

    @Override protected void onDestroy() {
        if (root != null) root.removeCallbacks(dismissVoiceNotice);
        if (voiceNoticeView != null) voiceNoticeView.animate().cancel();
        if (photoCamera != null) photoCamera.destroy();
        if (previewTransition != null) previewTransition.clear();
        if (cropDialog != null) cropDialog.dismiss();
        photos.shutdown();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (question != null) state.putString(PROMPT, question.getText().toString());
        state.putBoolean(PHOTO_READY, reviewing || photoWritten);
        state.putBoolean(PHOTO_MIRRORED, mirrorPhoto);
        state.putFloat(CAMERA_ZOOM, cameraZoom);
        super.onSaveInstanceState(state);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return reviewing ? new ReviewDraft(markup.draft(), question.getText().toString()) : null;
    }

    @Override public void onBackPressed() {
        if (saving) return;
        if (keyboardVisible || question.hasFocus()) {
            hideKeyboard();
            return;
        }
        if (nativeCapture && reviewing) {
            beginCapture();
            return;
        }
        finish();
    }

    private void loadPhoto() {
        int token = ++photoReadGeneration;
        boolean mirror = mirrorPhoto;
        photos.execute(() -> {
            Bitmap loaded = null;
            try {
                loaded = MainActivity.readPhoto(getContentResolver(), output, ChatImages.MAX_EDGE);
                if (loaded != null && Build.VERSION.SDK_INT < 28) loaded = orientLegacyPhoto(loaded);
                if (loaded != null && mirror) {
                    Matrix flip = new Matrix();
                    flip.setScale(-1, 1);
                    Bitmap mirrored = Bitmap.createBitmap(loaded, 0, 0, loaded.getWidth(), loaded.getHeight(), flip, true);
                    if (mirrored != loaded) loaded.recycle();
                    loaded = mirrored;
                }
            } catch (IOException | RuntimeException ignored) {
                // An interrupted or unreadable capture returns to the live viewfinder.
            }
            Bitmap photo = loaded;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || token != photoReadGeneration) return;
                if (photo == null) {
                    voiceNotice(AppLanguage.text("无法读取拍摄的照片，请重新拍摄"));
                    if (nativeCapture) { photoCamera.stop(); beginCapture(); }
                    else finish();
                    return;
                }
                markup.setPhoto(photo);
                showReview();
            });
        });
    }

    private Bitmap orientLegacyPhoto(Bitmap photo) {
        try (InputStream input = getContentResolver().openInputStream(output)) {
            if (input == null) return photo;
            Matrix transform = legacyJpegOrientation(input);
            if (transform.isIdentity()) return photo;
            Bitmap rotated = Bitmap.createBitmap(photo, 0, 0, photo.getWidth(), photo.getHeight(), transform, true);
            if (rotated != photo) photo.recycle();
            return rotated;
        } catch (IOException ignored) {
            return photo;
        }
    }

    private static Matrix legacyJpegOrientation(InputStream jpeg) throws IOException {
        Matrix transform = new Matrix();
        int orientation = new ExifInterface(jpeg).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL);
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1, 1);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1, -1);
            case ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90);
            case ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180);
            case ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(270);
            case ExifInterface.ORIENTATION_TRANSPOSE -> {
                transform.setRotate(90);
                transform.postScale(-1, 1);
            }
            case ExifInterface.ORIENTATION_TRANSVERSE -> {
                transform.setRotate(270);
                transform.postScale(-1, 1);
            }
        }
        return transform;
    }

    private void showReview() {
        root.setKeepScreenOn(false);
        reviewing = true;
        capturing = false;
        notice.setVisibility(View.GONE);
        markup.setAlpha(nativeCapture ? 1 : 0);
        markup.setVisibility(View.VISIBLE);
        if (!nativeCapture) markup.animate().alpha(1f).setDuration(180).start();
        else {
            captureControls.setVisibility(View.GONE);
            zoomButtons.setVisibility(View.GONE);
            previewTransition.clear();
            captureCaption.setVisibility(View.GONE);
            photoCamera.stop();
        }
        reviewControls.setVisibility(View.VISIBLE);
        updateReviewActions();
        animateFooter(reviewControls);
    }

    private void animateFooter(View footer) {
        footer.animate().cancel();
        footer.setAlpha(0f);
        footer.setTranslationY(dp(this, 10));
        footer.animate().alpha(1f).translationY(0f).setInterpolator(EASE_OUT).setDuration(190).start();
    }

    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(question.getWindowToken(), 0);
        question.clearFocus();
        root.requestFocus();
    }

    private void cropPhoto() {
        if (saving) return;
        hideKeyboard();
        Bitmap image = markup.snapshot().flatten();
        cropDialog = new PhotoPreviewDialog(this, image, AppLanguage.text("拍摄的照片"), markup::setPhoto);
        cropDialog.openCrop(markup.imageBoundsOnScreen());
    }

    private void exportPhoto(boolean immediateSend) {
        if (saving) return;
        saving = true;
        stopReviewVoice();
        hideKeyboard();
        updateReviewActions();
        PhotoMarkupView.Snapshot photo = markup.snapshot();
        String prompt = question.getText().toString().trim();
        photos.execute(() -> {
            boolean written;
            try (OutputStream stream = getContentResolver().openOutputStream(output, "wt")) {
                written = stream != null && photo.flatten().compress(Bitmap.CompressFormat.JPEG, 94, stream);
            } catch (IOException | RuntimeException failure) {
                written = false;
            }
            boolean saved = written;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (saved) {
                    setResult(RESULT_OK, new Intent().putExtra(PROMPT, prompt).putExtra(SEND, immediateSend));
                    finish();
                } else {
                    saving = false;
                    updateReviewActions();
                    Toast.makeText(this, AppLanguage.text("无法保存照片，请重试"), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }
}
