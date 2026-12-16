package studio.deepsink.study;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

import static studio.deepsink.study.Ui.*;

public final class MainActivity extends Activity implements ChatPage.Actions {
    private static final int SELECT_ATTACHMENT = 1;
    private static final int SELECT_AVATAR = 3;
    private static final int SELECT_PHOTOS = 4;
    private static final int RECENT_PHOTOS_PERMISSION = 5;
    private static final int MICROPHONE_PERMISSION = 6;
    private static final int IMPORT_HISTORY = 7;
    private static final int EXPORT_HISTORY = 8;
    private static final int REVIEW_CAMERA_PHOTO = 9;
    private static final int LOCATION_PERMISSION = 10;
    private static final Uri DEEPSEEK_TOP_UP = Uri.parse("https://platform.deepseek.com/top_up");
    private static final int HISTORY_DATE_HEIGHT_DP = HistoryListAdapter.DATE_HEIGHT_DP;
    private static final int HISTORY_DATE_FADE_DP = 12;
    private static final int HISTORY_FOOTER_FADE_DP = 17;
    private static final int HISTORY_SEARCH_DELAY_MS = 150;
    private enum HistoryImportMode { MERGE, REPLACE }
    private record DialogAction(String title, int textColor, Runnable run) {}

    private ChatStore store;
    private ProfileStore profileStore;
    private UserLocation userLocation;
    private GitHubUpdates gitHubUpdates;
    private FrameLayout root;
    private final Rect safeArea = new Rect();
    private ChatPage chat;
    private HistoryDrawer drawer;
    private EditText historySearch;
    private HistoryListAdapter historyAdapter;
    private TextView historyGroup, historyCount, historyPinLabel;
    private View historyHeading, historyFooterFade;
    private View historyDateFade;
    private FrameLayout historyAvatar;
    private TextView historyNickname;
    private TextView historyBalance;
    private ProfileStore.Credentials balanceAccount;
    private DeepSeekClient.Request balanceRequest;
    private View historyPin, historyDelete;
    private View historySelect, historyActions, historyProfile, historySearchBar, historyBatchBar;
    private ListView historyScroll;
    private ProgressBar historySearchLoading;
    private final ExecutorService historySearchWorker = Executors.newSingleThreadExecutor();
    private Future<?> historySearchJob;
    private Runnable pendingHistorySearch;
    private int historySearchGeneration, historyPosition, historyTop;
    private boolean searchingHistory;
    private boolean selectingHistory;
    private final Set<ChatStore.Session> selectedHistory = new LinkedHashSet<>();
    private final ExecutorService attachmentReader = Executors.newSingleThreadExecutor();
    private final RecentPhotoLoader recentPhotoLoader = new RecentPhotoLoader();
    private Uri pendingCameraOutput, cameraPhotoToRead;
    private String cameraQuestion = "";
    private boolean sendCameraPhoto;
    private final ExecutorService historyTransfer = Executors.newSingleThreadExecutor();
    private boolean loadingRecentPhotos;
    private boolean transferringHistory;
    private HistoryTransferDialog activeHistoryTransfer;
    private Future<?> historyTransferJob;
    private boolean clearingCache;
    private FrameLayout sheet;
    private TextView centerNotice;
    private final Runnable hideCenterNotice = this::fadeCenterNotice;
    private SettingsPage settings;
    private Colors skin;
    private int appearance;
    private Personalization personalization;
    private int voice;
    private boolean recreatingForFont;
    private final Runnable refreshUiFont = this::refreshUiFontWhenIdle;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.activityContext(ChatFontSize.activityContext(base)));
    }

    @Override protected void onCreate(Bundle state) {
        store = ChatStore.get(this);
        profileStore = new ProfileStore(store.preferences);
        userLocation = new UserLocation(this, profileStore, this::showNotice, this::updateProfile);
        appearance = Math.max(0, Math.min(2, store.preferences.getInt("appearance", 0)));
        personalization = profileStore.personalization();
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        setTheme(Ui.theme(appearance == 2 || appearance == 0 && systemDark, personalization));
        super.onCreate(state);
        skin = colors(this);
        gitHubUpdates = new GitHubUpdates(this, this::showNotice,
                available -> { if (settings != null) settings.setUpdateAvailable(available); },
                () -> settings != null && !transferringHistory);
        voice = VoicePicker.fromPreference(store.preferences.getInt("voice", 2));
        root = new FrameLayout(this);
        root.setBackgroundColor(skin.page);
        chat = new ChatPage(this, store, profileStore, state == null ? null : state.getString("session"), this);
        if (state != null) {
            pendingCameraOutput = state.getParcelable("pendingCameraOutput");
            cameraPhotoToRead = state.getParcelable("cameraPhotoToRead");
            cameraQuestion = state.getString(CameraReviewActivity.PROMPT, "");
            sendCameraPhoto = state.getBoolean(CameraReviewActivity.SEND);
        }
        drawer = new HistoryDrawer(this, chat, createHistory(), this::prepareHistory, this::historyDrawerClosed,
                chat::setDrawerMoving);
        root.addView(drawer, frame(this, MATCH, MATCH, Gravity.TOP));
        drawBehindSystemBars();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            applySafeArea(insets);
            return insets;
        });
        setContentView(root);
        store.whenHistoryReady(() -> {
            if (!isDestroyed() && drawer.isOpen()) refreshHistory();
        });
        root.requestApplyInsets();
        chat.requestFocus();
        if (state != null && state.getBoolean("historyOpen")) drawer.setOpen(true);
        if (state != null && state.getBoolean("settingsOpen")) {
            showSettings(false, SettingsPage.Page.restore(state.getString("settingsPage", "MAIN")));
            settings.restoreEditorDraft(state);
        }
        if (cameraPhotoToRead != null) readCameraPhoto(cameraPhotoToRead);
    }

    private void drawBehindSystemBars() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(0);
        if (Build.VERSION.SDK_INT >= 29) window.setStatusBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setNavigationBarColor(0);
            window.setNavigationBarContrastEnforced(false);
        } else {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    private void applySafeArea(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            safeArea.set(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard));
            chat.updateKeyboardVisibility(insets.isVisible(WindowInsets.Type.ime()));
        } else {
            safeArea.set(0, Math.max(insets.getSystemWindowInsetTop(), insets.getStableInsetTop()), 0, 0);
        }
        drawer.setSafeArea(safeArea);
        if (settings != null) padToSafeArea(settings);
        if (sheet != null) {
            View picker = sheet.getChildAt(1);
            var layout = (FrameLayout.LayoutParams) picker.getLayoutParams();
            if (layout.bottomMargin != safeArea.bottom) {
                layout.bottomMargin = safeArea.bottom;
                picker.setLayoutParams(layout);
            }
        }
    }

    private void padToSafeArea(View page) {
        page.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
    }

    @Override public void openHistory() {
        drawer.setOpen(true);
    }

    private void prepareHistory() {
        chat.hideKeyboard();
        refreshHistory();
        refreshBalance();
    }

    private void openVoices() {
        chat.hideKeyboard();
        showVoicePicker(AppLanguage.text("朗读音色"));
    }

    @Override public void pickAttachment(AttachmentPanel.Source source) {
        chat.hideKeyboard();
        if (source == AttachmentPanel.Source.RECENTS) {
            if (canReadRecentPhotos()) {
                refreshRecentPhotos();
                pickPhotos(SELECT_PHOTOS, true);
            } else {
                String[] permissions = Build.VERSION.SDK_INT >= 34 ? new String[]{
                        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                        : new String[]{Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                        : Manifest.permission.READ_EXTERNAL_STORAGE};
                requestPermissions(permissions, RECENT_PHOTOS_PERMISSION);
            }
            return;
        }
        if (source == AttachmentPanel.Source.GALLERY) {
            pickPhotos(SELECT_PHOTOS, true);
            return;
        }
        if (source == AttachmentPanel.Source.CAMERA) {
            openCamera();
            return;
        }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(picker, SELECT_ATTACHMENT);
        } catch (ActivityNotFoundException e) {
            showNotice(AppLanguage.text("当前设备没有可用的文件选择器"));
        }
    }

    private void openCamera() {
        if (pendingCameraOutput != null || cameraPhotoToRead != null) return;
        try {
            pendingCameraOutput = CameraPhotoProvider.createOutput(this);
            Intent camera = new Intent(this, CameraReviewActivity.class)
                    .putExtra(CameraReviewActivity.OUTPUT, pendingCameraOutput)
                    .putExtra(CameraReviewActivity.CAPTURE, true);
            startActivityForResult(chat.withComposerModes(camera), REVIEW_CAMERA_PHOTO);
        } catch (ActivityNotFoundException unavailable) {
            discardPendingCameraOutput();
            showNotice(AppLanguage.text("当前设备没有可用的相机"));
        } catch (IOException | SecurityException unavailable) {
            discardPendingCameraOutput();
            showNotice(AppLanguage.text("无法保存拍摄的照片"));
        }
    }

    private void discardPendingCameraOutput() {
        CameraPhotoProvider.discard(this, pendingCameraOutput);
        pendingCameraOutput = null;
    }

    private void readCameraPhoto(Uri output) {
        attachmentReader.execute(() -> {
            AttachmentPanel.Item photo = null;
            try {
                Bitmap full = readPhoto(output, ChatImages.MAX_EDGE);
                if (full != null) {
                    int edge = Math.max(full.getWidth(), full.getHeight());
                    float scale = Math.min(1f, 320f / edge);
                    Bitmap thumbnail = scale == 1f ? full : Bitmap.createScaledBitmap(full,
                            Math.max(1, Math.round(full.getWidth() * scale)),
                            Math.max(1, Math.round(full.getHeight() * scale)), true);
                    photo = new AttachmentPanel.Item(null, AppLanguage.text("拍摄的照片"), true, thumbnail);
                    photo.fullImage = full;
                }
            } catch (IOException | SecurityException | IllegalArgumentException unavailable) {
                // The cache file may have been removed before the photo was imported.
            }
            AttachmentPanel.Item captured = photo;
            runOnUiThread(() -> {
                if (isDestroyed() || !output.equals(cameraPhotoToRead)) return;
                cameraPhotoToRead = null;
                CameraPhotoProvider.discard(this, output);
                if (captured == null) showNotice(AppLanguage.text("无法读取拍摄的照片，请重新拍摄"));
                else chat.acceptCameraPhoto(captured, cameraQuestion, sendCameraPhoto);
                cameraQuestion = "";
                sendCameraPhoto = false;
            });
        });
    }

    @Override public void onHistoryChanged() {
        if (drawer != null && drawer.isOpen()) refreshHistory();
        if (settings != null) settings.refreshHistorySize();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REVIEW_CAMERA_PHOTO) {
            if (result != RESULT_OK || chat == null) discardPendingCameraOutput();
            else if (pendingCameraOutput != null) {
                cameraPhotoToRead = pendingCameraOutput;
                pendingCameraOutput = null;
                String question = data == null ? null : data.getStringExtra(CameraReviewActivity.PROMPT);
                cameraQuestion = question == null ? "" : question;
                sendCameraPhoto = data != null && data.getBooleanExtra(CameraReviewActivity.SEND, false);
                readCameraPhoto(cameraPhotoToRead);
            }
            return;
        }
        if (request == IMPORT_HISTORY || request == EXPORT_HISTORY) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                if (request == IMPORT_HISTORY) confirmHistoryImport(data.getData(),null);
                else exportHistory(data.getData());
            }
            return;
        }
        if (request == SELECT_AVATAR) {
            if (result == RESULT_OK && data != null && data.getData() != null) loadAvatar(data.getData());
            return;
        }
        if ((request != SELECT_ATTACHMENT && request != SELECT_PHOTOS) || result != RESULT_OK || data == null) return;
        Set<Uri> chosen = new LinkedHashSet<>();
        if (data.getData() != null) chosen.add(data.getData());
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null) chosen.add(uri);
            }
        }
        if (chosen.isEmpty()) return;
        List<AttachmentPanel.Item> items = chat.prepareAttachments(chosen, request == SELECT_PHOTOS);
        attachmentReader.execute(() -> {
            for (AttachmentPanel.Item item : items) {
                if (Thread.currentThread().isInterrupted()) return;
                AttachmentPanel.Item loaded = readAttachment(item.uri, request == SELECT_PHOTOS);
                runOnUiThread(() -> {
                    chat.finishAttachment(item, loaded);
                });
            }
        });
    }

    private AttachmentPanel.Item readAttachment(Uri file, boolean assumeImage) {
        String name = AppLanguage.text("已选文件");
        long sizeBytes = -1;
        try (Cursor cursor = getContentResolver().query(file, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameColumn >= 0 && !TextUtils.isEmpty(cursor.getString(nameColumn))) name = cursor.getString(nameColumn);
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) sizeBytes = cursor.getLong(sizeColumn);
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
            // Some document providers omit metadata.
        }
        Bitmap thumbnail = null;
        boolean image = assumeImage;
        boolean failed = false;
        try {
            String type = getContentResolver().getType(file);
            image |= type != null && type.startsWith("image/");
            if (image) {
                thumbnail = readThumbnail(file);
                failed = thumbnail == null;
            } else try (InputStream stream = getContentResolver().openInputStream(file)) {
                failed = stream == null || stream.read() == -1;
            }
        } catch (IOException | SecurityException | IllegalArgumentException ignored) {
            failed = true;
        }
        AttachmentPanel.Item item = new AttachmentPanel.Item(file, name, image, thumbnail);
        item.sizeBytes = sizeBytes;
        item.failed = failed;
        return item;
    }

    private boolean canReadRecentPhotos() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                || Build.VERSION.SDK_INT >= 34 && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void onLocationSettingChanged() {
        updateProfile();
        if (userLocation == null) return;
        if (profileStore.locationMode() != ProfileStore.LocationMode.AUTO) {
            userLocation.cancel();
        } else if (UserLocation.hasPermission(this)) {
            userLocation.refresh(true);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_PERMISSION);
        }
    }

    @Override public void refreshRecentPhotos() {
        boolean readable = canReadRecentPhotos();
        chat.setRecentAccessPrompt(!readable);
        if (!readable || loadingRecentPhotos) return;
        loadingRecentPhotos = true;
        recentPhotoLoader.load(getContentResolver(), photos -> {
            if (!isDestroyed() && canReadRecentPhotos()) chat.preloadRecentPhotos(photos);
        }, () -> loadingRecentPhotos = false);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == LOCATION_PERMISSION) {
            if (UserLocation.hasPermission(this)) {
                if (userLocation != null) userLocation.refresh(true);
            } else {
                profileStore.clearAutomaticLocation();
                updateProfile();
                showNotice(AppLanguage.text("定位未授权，可选择自定义位置"));
            }
            return;
        }
        if (request == MICROPHONE_PERMISSION) {
            boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            showNotice(granted ? AppLanguage.text("已授权，再次按住说话即可录音") : AppLanguage.text("语音输入需要麦克风权限"));
            return;
        }
        if (request != RECENT_PHOTOS_PERMISSION) return;
        if (canReadRecentPhotos()) refreshRecentPhotos();
        else pickPhotos(SELECT_PHOTOS, true);
    }

    @Override public boolean ensureMicrophonePermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE_PERMISSION);
        return false;
    }

    private Bitmap readThumbnail(Uri file) throws IOException {
        return readPhoto(file, 320);
    }

    @Override public void prepareChatMedia(List<AttachmentPanel.Item> selected, Consumer<List<ChatStore.Media>> done) {
        attachmentReader.execute(() -> {
            List<ChatStore.Media> prepared = new ArrayList<>();
            try {
                for (AttachmentPanel.Item item : selected) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Image preparation interrupted");
                    if (!item.image) {
                        try (InputStream input = getContentResolver().openInputStream(item.uri)) {
                            String document = store.documents.save(input, ChatDocuments.purpose(item.name));
                            prepared.add(new ChatStore.Media(item.name, "", store.documents.size(document), "", document));
                        }
                        continue;
                    }
                    Bitmap image = item.fullImage;
                    if (image == null && item.uri != null) {
                        try {
                            image = readPhoto(item.uri, ChatImages.MAX_EDGE);
                        } catch (IOException | SecurityException | IllegalArgumentException unavailable) {
                            // A previously decoded thumbnail is still available if the provider loses the original.
                        }
                    }
                    if (image == null) image = item.thumbnail;
                    if (image == null) throw new IOException("Missing image");
                    ByteArrayOutputStream thumbnail = new ByteArrayOutputStream();
                    if (item.thumbnail == null || !item.thumbnail.compress(Bitmap.CompressFormat.JPEG, 76, thumbnail)) {
                        throw new IOException("Could not encode thumbnail");
                    }
                    String preview = Base64.encodeToString(thumbnail.toByteArray(), Base64.NO_WRAP);
                    String stored;
                    try {
                        stored = store.images.save(image);
                    } finally {
                        if (image != item.fullImage && image != item.thumbnail) image.recycle();
                    }
                    prepared.add(new ChatStore.Media(item.name, preview, item.sizeBytes, stored));
                }
                runOnUiThread(() -> {
                    if (isDestroyed()) store.discardMedia(prepared);
                    else done.accept(prepared);
                });
            } catch (IOException | IllegalArgumentException | SecurityException failure) {
                store.discardMedia(prepared);
                runOnUiThread(() -> { if (!isDestroyed()) done.accept(null); });
            }
        });
    }

    @Override public void loadPreviewPhoto(Uri uri, java.util.function.Consumer<Bitmap> onLoaded) {
        attachmentReader.execute(() -> {
            try {
                Bitmap photo = readPhoto(uri, 1800);
                runOnUiThread(() -> { if (!isDestroyed() && photo != null) onLoaded.accept(photo); });
            } catch (IOException | SecurityException | IllegalArgumentException ignored) {
                // The preview can still use the local copy already displayed.
            }
        });
    }

    private Bitmap readPhoto(Uri file, int maximumSide) throws IOException {
        return readPhoto(getContentResolver(), file, maximumSide);
    }

    static Bitmap readPhoto(android.content.ContentResolver resolver, Uri file, int maximumSide) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, file),
                    (decoder, info, source) -> {
                        int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                        int edge = Math.max(width, height);
                        if (edge > maximumSide) {
                            float scale = maximumSide / (float) edge;
                            decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                                    Math.max(1, Math.round(height * scale)));
                        }
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream metadata = resolver.openInputStream(file)) {
            if (metadata == null) return null;
            BitmapFactory.decodeStream(metadata, null, options);
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        int size = Math.max(options.outWidth, options.outHeight);
        while (size / options.inSampleSize > maximumSide) options.inSampleSize *= 2;
        try (InputStream bytes = resolver.openInputStream(file)) {
            return bytes == null ? null : BitmapFactory.decodeStream(bytes, null, options);
        }
    }

    private void pickAvatar() {
        pickPhotos(SELECT_AVATAR, false);
    }

    private void pickPhotos(int request, boolean multiple) {
        if (Build.VERSION.SDK_INT >= 33) {
            Intent picker = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
            if (multiple) picker.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX,
                    Math.min(9, MediaStore.getPickImagesMaxLimit()));
            try {
                startActivityForResult(picker, request);
                return;
            } catch (ActivityNotFoundException ignored) {
                // Some Android builds use the document picker for photos.
            }
        }
        Intent image = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*");
        image.addCategory(Intent.CATEGORY_OPENABLE);
        image.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        try {
            startActivityForResult(image, request);
        } catch (ActivityNotFoundException unavailable) {
            showNotice(AppLanguage.text("当前设备没有可用的照片选择器"));
        }
    }

    private void loadAvatar(Uri uri) {
        attachmentReader.execute(() -> {
            Bitmap image = null;
            try {
                image = readPhoto(uri, 1400);
            } catch (IOException | SecurityException | IllegalArgumentException ignored) {
                // The chosen document may be unavailable or unreadable.
            }
            Bitmap selected = image;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (selected == null) {
                    showNotice(AppLanguage.text("无法读取这张照片"));
                    return;
                }
                new AvatarCropDialog(this, selected, avatar -> {
                    profileStore.saveAvatar(avatar);
                    updateProfile();
                }).show();
            });
        });
    }

    @Override public void onBackPressed() {
        if (sheet != null) dismissSheet();
        else if (settings != null) {
            if (!settings.goBack()) closeSettings();
        }
        else if (selectingHistory) toggleHistorySelection();
        else if (drawer.isOpen()) hideHistory();
        else if (chat.dismissTextSelection()) return;
        else if (chat.closeAttachments()) return;
        else if (chat.cancelMessageEdit()) return;
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putParcelable("pendingCameraOutput", pendingCameraOutput);
        state.putParcelable("cameraPhotoToRead", cameraPhotoToRead);
        state.putString(CameraReviewActivity.PROMPT, cameraQuestion);
        state.putBoolean(CameraReviewActivity.SEND, sendCameraPhoto);
        state.putString("session", chat.sessionId());
        state.putBoolean("historyOpen", drawer.isOpen());
        state.putBoolean("settingsOpen", settings != null);
        if (settings != null) {
            state.putString("settingsPage", settings.currentPage().name());
            settings.saveEditorDraft(state);
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onPause() {
        if (chat != null) chat.pauseVoiceInput();
        if (userLocation != null) userLocation.cancel();
        if (store != null) store.replies.checkpoint();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        chat.syncComposerModes();
        if (userLocation != null && store.preferences.getBoolean(ProfileStore.SEND_REMINDER, true)) userLocation.refresh(false);
        refreshRecentPhotos();
        if (settings != null) refreshBalance();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (chat != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) chat.dismissHistoryHighlight();
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onDestroy() {
        if (isFinishing()) {
            discardPendingCameraOutput();
            CameraPhotoProvider.discard(this, cameraPhotoToRead);
            cameraPhotoToRead = null;
        }
        if (root != null) root.removeCallbacks(refreshUiFont);
        if (historyTransferJob != null) historyTransferJob.cancel(true);
        if (activeHistoryTransfer != null) {
            activeHistoryTransfer.fetch.cancel();
            activeHistoryTransfer.dialog.dismiss();
        }
        cancelHistorySearch();
        historySearchWorker.shutdownNow();
        attachmentReader.shutdown();
        recentPhotoLoader.close();
        if (userLocation != null) userLocation.close();
        if (gitHubUpdates != null) gitHubUpdates.close();
        historyTransfer.shutdown();
        if (balanceRequest != null) balanceRequest.cancel();
        chat.endPendingWork();
        root.removeCallbacks(hideCenterNotice);
        if (centerNotice != null) centerNotice.animate().cancel();
        super.onDestroy();
    }

    private LinearLayout createHistory() {
        LinearLayout panel = new LinearLayout(this);
        panel.setFocusableInTouchMode(true);
        panel.setClickable(true);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(historySurface(skin));
        panel.setPadding(dp(this, 11), dp(this, 9), dp(this, 11), dp(this, 6));

        LinearLayout top = new LinearLayout(this);
        historySearchBar = top;
        top.setGravity(Gravity.CENTER_VERTICAL);
        historySearch = new EditText(this);
        historySearch.setSingleLine(true);
        historySearch.setInputType(InputType.TYPE_CLASS_TEXT);
        historySearch.setHint(AppLanguage.text("搜索对话内容…"));
        historySearch.setTextSize(15);
        historySearch.setTextColor(skin.ink);
        historySearch.setHintTextColor(historyMuted());
        historySearch.setPadding(dp(this, 14), 0, dp(this, 12), 0);
        historySearch.setBackground(ripple(this, skin.dark ? 0xff292929 : 0xfff1f4f3, 24));
        var searchIcon = getDrawable(R.drawable.ds_search).mutate();
        searchIcon.setBounds(0, 0, dp(this, 18), dp(this, 18));
        searchIcon.setTint(historyMuted());
        historySearch.setCompoundDrawables(searchIcon, null, null, null);
        historySearch.setCompoundDrawablePadding(dp(this, 8));
        historySearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshHistory();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        var searchLayout = linear(this, MATCH, 46);
        searchLayout.setMargins(dp(this, 4), 0, dp(this, 4), 0);
        top.addView(historySearch, searchLayout);
        FrameLayout header = new FrameLayout(this);
        header.addView(top, frame(this, MATCH, MATCH, Gravity.TOP));
        LinearLayout batch = new LinearLayout(this);
        historyBatchBar = batch;
        batch.setGravity(Gravity.CENTER_VERTICAL);
        historyCount = text(this, AppLanguage.text("选择对话"), 16, skin.ink, true);
        historyCount.setPadding(dp(this, 8), 0, 0, 0);
        batch.addView(historyCount, new LinearLayout.LayoutParams(0, MATCH, 1));
        batch.addView(icon(this, R.drawable.study_close, AppLanguage.text("退出多选"), this::toggleHistorySelection), linear(this, 43, 46));
        batch.setVisibility(View.INVISIBLE);
        header.addView(batch, frame(this, MATCH, MATCH, Gravity.TOP));
        panel.addView(header, linear(this, MATCH, 60));

        FrameLayout historyPane = new FrameLayout(this);
        historyScroll = new ListView(this);
        historyScroll.setVerticalScrollBarEnabled(false);
        historyScroll.setDivider(new ColorDrawable(0));
        historyScroll.setDividerHeight(dp(this, 1));
        historyScroll.setSelector(new ColorDrawable(0));
        historyScroll.setCacheColorHint(0);
        historyScroll.setPadding(0, 0, 0, dp(this, HISTORY_FOOTER_FADE_DP));
        historyScroll.setClipToPadding(false);
        historyScroll.setItemsCanFocus(true);
        historyAdapter = new HistoryListAdapter(this, historyMuted(), historyTint(), selectedHistory, new HistoryListAdapter.Actions() {
            @Override public void open(ChatStore.Session session, HistorySearch.Target target) {
                openHistoryResult(session, target);
            }

            @Override public void showMenu(ChatStore.Session session, View anchor) {
                showRowActions(session, anchor);
            }

            @Override public void select(ChatStore.Session session, boolean selected) {
                if (selected) selectedHistory.add(session);
                else selectedHistory.remove(session);
                refreshHistoryActions();
            }
        });
        historyScroll.setAdapter(historyAdapter);
        historyScroll.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView list, int state) {}
            @Override public void onScroll(AbsListView list, int first, int visible, int total) { updateHistoryGroup(); }
        });
        historyPane.addView(historyScroll, frame(this, MATCH, MATCH, Gravity.TOP));
        historySearchLoading = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        historySearchLoading.setIndeterminateTintList(ColorStateList.valueOf(skin.accent));
        historySearchLoading.setContentDescription(AppLanguage.text("正在搜索对话"));
        historySearchLoading.setVisibility(View.GONE);
        var loadingLayout = frame(this, 25, 25, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        loadingLayout.topMargin = dp(this, 12);
        historyPane.addView(historySearchLoading, loadingLayout);

        FrameLayout headingClip = new FrameLayout(this);
        FrameLayout stickyHeading = new FrameLayout(this);
        historyHeading = stickyHeading;
        historyHeading.setVisibility(View.INVISIBLE);
        historyGroup = historyDateLabel("");
        historyGroup.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stickyHeading.addView(historyGroup, frame(this, MATCH, HISTORY_DATE_HEIGHT_DP, Gravity.TOP));
        historyDateFade = historyFade(GradientDrawable.Orientation.TOP_BOTTOM);
        stickyHeading.addView(historyDateFade,
                frame(this, MATCH, HISTORY_DATE_FADE_DP, Gravity.BOTTOM));
        int headingHeight = HISTORY_DATE_HEIGHT_DP + HISTORY_DATE_FADE_DP;
        headingClip.addView(stickyHeading, frame(this, MATCH, headingHeight, Gravity.TOP));
        historyPane.addView(headingClip, frame(this, MATCH, headingHeight, Gravity.TOP));
        historyFooterFade = historyFade(GradientDrawable.Orientation.BOTTOM_TOP);
        historyPane.addView(historyFooterFade, frame(this, MATCH, HISTORY_FOOTER_FADE_DP, Gravity.BOTTOM));
        ImageButton select = glyphButton(this, R.drawable.ds_checklist, AppLanguage.text("多选对话"), this::toggleHistorySelection);
        select.setImageTintList(historyIconTint());
        select.setPadding(dp(this, 12), dp(this, 7), dp(this, 12), dp(this, 7));
        historySelect = select;
        historyPane.addView(select, frame(this, 42, HISTORY_DATE_HEIGHT_DP, Gravity.TOP | Gravity.END));
        panel.addView(historyPane, new LinearLayout.LayoutParams(MATCH, 0, 1));
        FrameLayout footer = new FrameLayout(this);
        FrameLayout batchFooter = new FrameLayout(this);
        historyActions = batchFooter;
        int dividerColor = historyDivider();
        View topDivider = new View(this);
        topDivider.setBackgroundColor(dividerColor);
        batchFooter.addView(topDivider, frame(this, MATCH, 1, Gravity.TOP));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        historyPinLabel = text(this, AppLanguage.text("置顶"), 15, skin.ink, false);
        historyPin = historyFooterAction(historyPinLabel, R.drawable.history_pin, skin.ink, this::updatePinnedHistory);
        TextView deleteLabel = text(this, AppLanguage.text("删除"), 15, historyDanger(), false);
        historyDelete = historyFooterAction(deleteLabel, R.drawable.history_trash, historyDanger(), this::confirmDeleteHistory);
        controls.addView(historyPin, new LinearLayout.LayoutParams(0, MATCH, 1));
        View middleDivider = new View(this);
        middleDivider.setBackgroundColor(dividerColor);
        controls.addView(middleDivider, linear(this, 1, 23));
        controls.addView(historyDelete, new LinearLayout.LayoutParams(0, MATCH, 1));
        batchFooter.addView(controls, frame(this, MATCH, 49, Gravity.BOTTOM));
        batchFooter.setVisibility(View.INVISIBLE);
        footer.addView(batchFooter, frame(this, MATCH, MATCH, Gravity.TOP));
        LinearLayout profile = new LinearLayout(this);
        historyProfile = profile;
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setPadding(dp(this, 9), 0, 0, 0);
        profile.setBackground(ripple(this, 0, 10));
        profile.setOnClickListener(v -> showSettings(true, SettingsPage.Page.MAIN));
        historyAvatar = new FrameLayout(this);
        profile.addView(historyAvatar, linear(this, 29, 29));
        historyNickname = text(this, "", 15, skin.ink, true);
        historyNickname.setPadding(dp(this, 9), 0, 0, 0);
        historyNickname.setSingleLine(true);
        historyNickname.setEllipsize(TextUtils.TruncateAt.END);
        profile.addView(historyNickname, new LinearLayout.LayoutParams(0, MATCH, 1));
        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.history_more);
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setColorFilter(historyMuted());
        historyBalance = text(this, "", 11, historyMuted(), false);
        historyBalance.setSingleLine(true);
        historyBalance.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        historyBalance.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        historyBalance.setVisibility(View.GONE);
        profile.addView(historyBalance, linear(this, WRAP, MATCH));
        profile.addView(more, linear(this, 42, 43));
        updateProfile();
        footer.addView(profile, frame(this, MATCH, 49, Gravity.CENTER));
        panel.addView(footer, linear(this, MATCH, 56));
        return panel;
    }

    private View historyFooterAction(TextView label, int iconId, int color, Runnable onClick) {
        LinearLayout button = new LinearLayout(this);
        button.setGravity(Gravity.CENTER);
        button.setBackground(ripple(this, 0, 9));
        ImageView symbol = new ImageView(this);
        symbol.setImageResource(iconId);
        symbol.setColorFilter(color);
        symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.addView(symbol, linear(this, 19, 19));
        var labelLayout = linear(this, WRAP, WRAP);
        labelLayout.setMarginStart(dp(this, 8));
        button.addView(label, labelLayout);
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    private void refreshHistory() {
        cancelHistorySearch();
        if (!store.historyReady()) {
            historySelect.setVisibility(View.INVISIBLE);
            historyHeading.setVisibility(View.INVISIBLE);
            historyScroll.setVisibility(View.INVISIBLE);
            historySearchLoading.setVisibility(View.VISIBLE);
            return;
        }
        HistorySearch search = selectingHistory ? null : HistorySearch.forQuery(historySearch.getText().toString());
        historySelect.setVisibility(store.sessions().isEmpty() || selectingHistory || search != null
                ? View.INVISIBLE : View.VISIBLE);
        refreshHistoryActions();
        if (!searchingHistory && historyScroll.getChildCount() != 0) {
            historyPosition = historyScroll.getFirstVisiblePosition();
            historyTop = historyScroll.getChildAt(0).getTop();
        }
        if (search == null) {
            searchingHistory = false;
            showHistoryRows(store.historyRows(), false);
            return;
        }
        searchingHistory = true;
        historyHeading.setVisibility(View.INVISIBLE);
        historyScroll.setVisibility(View.INVISIBLE);
        historySearchLoading.setVisibility(View.VISIBLE);
        int generation = historySearchGeneration;
        pendingHistorySearch = () -> startHistorySearch(search, generation);
        historySearch.postDelayed(pendingHistorySearch, HISTORY_SEARCH_DELAY_MS);
    }

    private List<ChatStore.Session> orderedHistory() {
        var ordered = new ArrayList<>(store.sessions());
        ordered.sort(Comparator.comparing((ChatStore.Session session) -> !session.pinned)
                .thenComparing(Comparator.comparingLong((ChatStore.Session session) -> session.updatedAt).reversed()));
        return ordered;
    }

    private void cancelHistorySearch() {
        historySearchGeneration++;
        if (pendingHistorySearch != null) {
            historySearch.removeCallbacks(pendingHistorySearch);
            pendingHistorySearch = null;
        }
        if (historySearchJob != null) {
            historySearchJob.cancel(true);
            historySearchJob = null;
        }
    }

    private record SearchInput(ChatStore.Session session, String title, long updatedAt) {}

    private void startHistorySearch(HistorySearch search, int generation) {
        pendingHistorySearch = null;
        store.afterHistoryWrites(() -> {
            if (generation != historySearchGeneration || isDestroyed()) return;
            List<SearchInput> inputs = new ArrayList<>();
            for (ChatStore.Session session : orderedHistory())
                inputs.add(new SearchInput(session, session.title(), session.updatedAt));
            findHistoryResults(search, generation, inputs);
        });
    }

    private void findHistoryResults(HistorySearch search, int generation, List<SearchInput> inputs) {
        historySearchJob = historySearchWorker.submit(() -> {
            Calendar now = Calendar.getInstance();
            List<HistoryListAdapter.Row> visible = new ArrayList<>(); // main thread only
            List<HistoryListAdapter.Row> rows = new ArrayList<>();
            long nextDelivery = 0;
            for (SearchInput item : inputs) {
                if (Thread.currentThread().isInterrupted()) return;
                ChatStore.Session loaded = null;
                try {
                    loaded = store.readCommittedSession(item.session().id);
                } catch (java.io.InterruptedIOException canceled) {
                    return;
                } catch (IOException unavailable) {
                    android.util.Log.w("DeepMilkHistory", "Could not search conversation", unavailable);
                }
                HistorySearch.Result result;
                try {
                    result = search.find(loaded, item.title(), item.updatedAt());
                } catch (IllegalStateException badPage) {
                    if (Thread.currentThread().isInterrupted()) return;
                    android.util.Log.w("DeepMilkHistory", "Unreadable history page", badPage);
                    result = search.find(null, item.title(), item.updatedAt());
                }
                if (result == null) continue;
                if (!result.title().matches().isEmpty()) {
                    rows.add(new HistoryListAdapter.SearchResult(item.session(), null, item.title(),
                            HistorySearch.timeLabel(item.updatedAt(), now), result.title(), null));
                }
                for (HistorySearch.MessageMatch hit : result.messages()) {
                    if (Thread.currentThread().isInterrupted()) return;
                    rows.add(new HistoryListAdapter.SearchResult(item.session(), hit.target(), item.title(),
                            HistorySearch.timeLabel(hit.timestamp(), now), null, hit.preview()));
                }
                long time = android.os.SystemClock.uptimeMillis();
                if (time >= nextDelivery) {
                    publishSearch(generation, visible, rows, false);
                    rows = new ArrayList<>();
                    nextDelivery = time + 150;
                }
            }
            if (!Thread.currentThread().isInterrupted()) publishSearch(generation, visible, rows, true);
        });
    }

    private void publishSearch(int generation, List<HistoryListAdapter.Row> visible,
                               List<HistoryListAdapter.Row> batch, boolean done) {
        runOnUiThread(() -> {
            if (isDestroyed() || generation != historySearchGeneration) return;
            if (done) historySearchJob = null;
            boolean first = visible.isEmpty();
            visible.addAll(batch);
            if (first) showHistoryRows(visible, true);
            else if (!batch.isEmpty()) historyAdapter.notifyDataSetChanged();
        });
    }

    private void showHistoryRows(List<HistoryListAdapter.Row> rows, boolean search) {
        if (rows.isEmpty()) rows.add(new HistoryListAdapter.Empty(search ? AppLanguage.text("没有找到相关对话") : AppLanguage.text("暂无对话")));
        boolean changed = historyAdapter.submit(rows, chat.sessionId(), selectingHistory);
        historySearchLoading.setVisibility(View.GONE);
        historyScroll.setVisibility(View.VISIBLE);
        if (changed)
            historyScroll.setSelectionFromTop(search ? 0 : Math.min(historyPosition, rows.size() - 1), search ? 0 : historyTop);
        historyScroll.post(this::updateHistoryGroup);
    }

    private void openHistoryResult(ChatStore.Session session, HistorySearch.Target match) {
        chat.openHistory(session, match, opened -> {
            if (isDestroyed() || !drawer.isOpen()) return;
            if (!opened) refreshHistory();
            else if (match == null) hideHistory();
            else drawer.setOpen(false, chat::showHistoryHighlight);
        });
    }

    private int historyTint() { return skin.historySelection(); }

    private int historyMuted() { return skin.dark ? 0xff909090 : 0xff8e9094; }

    private int historyDivider() { return Ui.historyDivider(skin); }

    private int historyDanger() { return skin.dark ? 0xffff9398 : 0xffbf363b; }

    private ColorStateList historyIconTint() {
        return new ColorStateList(new int[][]{{android.R.attr.state_pressed}, {}},
                new int[]{skin.accentText, historyMuted()});
    }

    private TextView historyDateLabel(String group) {
        TextView label = text(this, group, 13, historyMuted(), false);
        label.setPadding(dp(this, 11), 0, 0, 0);
        label.setBackgroundColor(historySurface(skin));
        return label;
    }

    private View historyFade(GradientDrawable.Orientation orientation) {
        View fade = new View(this);
        int color = historySurface(skin);
        fade.setBackground(new GradientDrawable(orientation, new int[]{color, color & 0x00ffffff}));
        fade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return fade;
    }

    private void updateHistoryGroup() {
        if (historyHeading == null) return;
        String group = "";
        int nextHeading = Integer.MAX_VALUE;
        View selected = null;
        int first = historyScroll.getFirstVisiblePosition();
        if (!searchingHistory && historyScroll.getChildCount() > 0 && first < historyAdapter.getCount()) {
            HistoryListAdapter.Row start = historyAdapter.getItem(first);
            group = start.group();
            if (start instanceof HistoryListAdapter.DateRow && historyScroll.getChildAt(0).getTop() > 0) {
                group = first > 0 ? historyAdapter.getItem(first - 1).group() : "";
            }
            for (int i = 0; i < historyScroll.getChildCount() && first + i < historyAdapter.getCount(); i++) {
                View row = historyScroll.getChildAt(i);
                HistoryListAdapter.Row data = historyAdapter.getItem(first + i);
                if (data instanceof HistoryListAdapter.DateRow && row.getTop() > 0) {
                    nextHeading = Math.min(nextHeading, row.getTop());
                }
                if (historyAdapter.isActive(data)) selected = row;
            }
        }
        int translation = Math.min(0, nextHeading - historyGroup.getHeight());
        if (!TextUtils.equals(historyGroup.getText(), group)) historyGroup.setText(group);
        historyHeading.setTranslationY(translation);
        historyHeading.setVisibility(group.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        int fadeTop = translation + historyGroup.getHeight();
        boolean overlapsSelection = selected != null
                && selected.getTop() < fadeTop + dp(this, HISTORY_DATE_FADE_DP)
                && selected.getBottom() > fadeTop;
        historyDateFade.setVisibility(overlapsSelection ? View.INVISIBLE : View.VISIBLE);
    }

    private void refreshHistoryActions() {
        historyCount.setText(selectedHistory.isEmpty() ? AppLanguage.text("选择对话") : AppLanguage.text("已选择 ") + selectedHistory.size() + AppLanguage.text(" 个对话"));
        historyPin.setEnabled(!selectedHistory.isEmpty());
        historyDelete.setEnabled(!selectedHistory.isEmpty());
        historyPin.setAlpha(historyPin.isEnabled() ? 1f : .4f);
        historyDelete.setAlpha(historyDelete.isEnabled() ? 1f : .4f);
        historyPinLabel.setText(allSelectedPinned() ? AppLanguage.text("取消置顶") : AppLanguage.text("置顶"));
    }

    private void toggleHistorySelection() {
        setHistorySelection(!selectingHistory, null);
    }

    private void setHistorySelection(boolean selecting, ChatStore.Session initial) {
        selectingHistory = selecting;
        selectedHistory.clear();
        if (initial != null) selectedHistory.add(initial);
        clearHistoryFocus();
        refreshHistory();
        crossfadeHistory(historySearchBar, !selectingHistory);
        crossfadeHistory(historyBatchBar, selectingHistory);
        crossfadeHistory(historyProfile, !selectingHistory);
        crossfadeHistory(historyActions, selectingHistory);
        historyFooterFade.animate().alpha(selectingHistory ? 0 : 1)
                .setDuration(185).setInterpolator(EASE_OUT).start();
        historyScroll.post(() -> {
            if (selectingHistory != selecting) return;
            int first = historyScroll.getFirstVisiblePosition();
            for (int i = 0; i < historyScroll.getChildCount() && first + i < historyAdapter.getCount(); i++) {
                if (!(historyAdapter.getItem(first + i) instanceof HistoryListAdapter.Conversation)) continue;
                View row = historyScroll.getChildAt(i);
                row.setTranslationX(dp(this, selecting ? -18 : 18));
                row.animate().translationX(0).setDuration(185).setInterpolator(EASE_OUT).start();
            }
        });
    }

    private void crossfadeHistory(View view, boolean visible) {
        view.animate().cancel();
        view.setImportantForAccessibility(visible ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (visible && view.getVisibility() != View.VISIBLE) {
            view.setAlpha(0);
            view.setTranslationY(dp(this, 6));
            view.setVisibility(View.VISIBLE);
        }
        view.animate().alpha(visible ? 1 : 0).translationY(visible ? 0 : dp(this, 6))
                .setDuration(185).setInterpolator(EASE_OUT)
                .withEndAction(() -> { if (!visible) view.setVisibility(View.INVISIBLE); }).start();
    }

    private boolean allSelectedPinned() {
        return !selectedHistory.isEmpty() && selectedHistory.stream().allMatch(item -> item.pinned);
    }

    private void updatePinnedHistory() {
        setHistoryPinned(new LinkedHashSet<>(selectedHistory), !allSelectedPinned());
    }

    private void confirmDeleteHistory() {
        confirmHistoryDelete(new LinkedHashSet<>(selectedHistory), true);
    }

    private void setHistoryPinned(Set<ChatStore.Session> items, boolean pinned) {
        if (items.isEmpty()) return;
        store.setSessionsPinned(items, pinned, saved -> {
            if (isDestroyed()) return;
            if (saved && selectingHistory && selectedHistory.equals(items)) setHistorySelection(false, null);
            else refreshHistory();
            if (!saved) showNotice(AppLanguage.text("无法保存历史对话"));
        });
    }

    private void confirmHistoryDelete(Set<ChatStore.Session> items, boolean batch) {
        if (items.isEmpty()) return;
        String title = batch ? AppLanguage.text("删除选择的 ") + items.size() + AppLanguage.text(" 个对话？") : AppLanguage.text("删除后，该对话将不可恢复");
        showRemovalDialog(title, batch ? AppLanguage.text("删除后，对话将不可恢复。") : null, batch ? AppLanguage.text("删除") : AppLanguage.text("删除该对话"), () -> {
            chat.stopSessions(items);
            if (items.stream().anyMatch(item -> item.id.equals(chat.sessionId()))) {
                chat.openSession(store.createSession());
            }
            store.removeSessions(items, saved -> {
                if (saved) items.forEach(item -> store.drafts.remove(item.id));
                if (saved) java.util.concurrent.CompletableFuture.runAsync(
                        () -> items.forEach(store::discardSessionMedia));
                if (isDestroyed()) return;
                if (saved) historyUpdated(items.size(), AppLanguage.text("删除"));
                else showNotice(AppLanguage.text("无法保存删除结果"));
            });
        });
    }

    private void confirmDeleteAllHistory() {
        if (transferringHistory) {
            showNotice(AppLanguage.text("正在处理历史对话，请稍候"));
        } else if (store.sessions().isEmpty()) {
            showNotice(AppLanguage.text("没有可删除的历史对话"));
        } else {
            showRemovalDialog(AppLanguage.text("删除所有历史对话？"), AppLanguage.text("删除后，所有本机对话和附件将不可恢复。"), AppLanguage.text("删除全部"), () -> {
                if (transferringHistory) {
                    showNotice(AppLanguage.text("正在处理历史对话，请稍候"));
                    return;
                }
                replaceLocalHistory(Collections.emptyList(), Collections.emptyMap(), saved -> {
                    if (!isDestroyed()) showNotice(saved ? AppLanguage.text("已删除所有历史对话") : AppLanguage.text("无法保存删除结果"));
                });
            });
        }
    }

    private void confirmClearCache() {
        if (clearingCache) {
            showNotice(AppLanguage.text("正在清除缓存，请稍候"));
            return;
        }
        showRemovalDialog(AppLanguage.text("清除缓存？"), AppLanguage.text("将清除临时文件和可重新生成的缓存。"), AppLanguage.text("清除"), this::clearCache);
    }

    private void clearCache() {
        if (clearingCache) return;
        clearingCache = true;
        SourceLogos.clearCache();
        var cacheClear = ReplyRenderCache.get(this).clearAppCache();
        historyTransfer.execute(() -> {
            boolean cleared = cacheClear.join();
            try {
                cleared = store.documents.clearCache() && cleared;
            } catch (IOException | SecurityException unavailable) {
                cleared = false;
            }
            boolean completed = cleared;
            runOnUiThread(() -> {
                clearingCache = false;
                if (isDestroyed()) return;
                if (settings != null) settings.refreshCacheSize();
                showNotice(completed ? AppLanguage.text("已清除缓存") : AppLanguage.text("部分缓存未能清除"));
            });
        });
    }

    private void showRemovalDialog(String title, String message, String button, Runnable onConfirm) {
        showRoundedDialog(title, message, new DialogAction(button, 0xffdf504d, onConfirm));
    }

    private void showRoundedDialog(String title, String message, DialogAction... choices) {
        Dialog dialog = new Dialog(this);
        LinearLayout panel = SettingsPage.dialogCard(this, title);
        if (message != null) {
            TextView warning = text(this, message, 14, skin.hint, false);
            warning.setGravity(Gravity.CENTER);
            warning.setPadding(dp(this, 18), 0, dp(this, 18), dp(this, 10));
            panel.addView(warning, linear(this, MATCH, WRAP));
        }
        for (DialogAction choice : choices) {
            TextView confirm = action(this, choice.title(), 0, () -> {
                dialog.dismiss();
                choice.run().run();
            });
            confirm.setTextColor(choice.textColor());
            panel.addView(confirm, linear(this, MATCH, 48));
        }
        TextView cancel = action(this, AppLanguage.text("取消"), 0, dialog::dismiss);
        cancel.setTextColor(skin.hint);
        panel.addView(cancel, linear(this, MATCH, 48));
        SettingsPage.showCardDialog(root, dialog, panel, false);
        cancel.requestFocus();
    }

    private void historyUpdated(int count, String operation) {
        if (selectingHistory) toggleHistorySelection();
        else refreshHistory();
        if (settings != null) settings.refreshHistorySize();
        showNotice(AppLanguage.text("已") + operation + " " + count + AppLanguage.text(" 个对话"));
    }

    private void showRowActions(ChatStore.Session session, View anchor) {
        boolean pin = !session.pinned;
        List<ChatMessageMenu.Item> items = new ArrayList<>(java.util.Arrays.asList(
                new ChatMessageMenu.Item(R.drawable.history_rename, AppLanguage.text("重命名"), () -> renameHistory(session)),
                new ChatMessageMenu.Item(R.drawable.history_pin, pin ? AppLanguage.text("置顶") : AppLanguage.text("取消置顶"),
                        () -> setHistoryPinned(Collections.singleton(session), pin)),
                new ChatMessageMenu.Item(R.drawable.study_data, AppLanguage.text("压缩上下文"),
                        () -> compactHistoryContext(session))));
        boolean sessionPrompt = store.preferences.getBoolean(ProfileStore.SESSION_PROMPT_ENABLED, false);
        boolean sessionMemory = store.preferences.getBoolean(ProfileStore.SESSION_MEMORY_ENABLED, false);
        if (sessionPrompt || sessionMemory) {
            String label = sessionPrompt && sessionMemory ? AppLanguage.text("提示词和记忆")
                    : sessionPrompt ? AppLanguage.text("会话提示词") : AppLanguage.text("会话记忆");
            items.add(new ChatMessageMenu.Item(R.drawable.reply_select_text, label,
                    () -> editSessionNotes(session, label, sessionPrompt, sessionMemory)));
        }
        items.add(new ChatMessageMenu.Item(R.drawable.ds_checklist, AppLanguage.text("多选"), () -> setHistorySelection(true, session)));
        items.add(new ChatMessageMenu.Item(R.drawable.history_trash, AppLanguage.text("删除"),
                () -> confirmHistoryDelete(Collections.singleton(session), false), historyDanger()));
        PopupWindow menu = ChatMessageMenu.create(this, items);
        var idleBackground = anchor.getBackground();
        int menuHighlight = session.id.equals(chat.sessionId()) ? historyTint()
                : skin.dark ? 0x24ffffff : 0x16000000;
        anchor.setBackground(round(this, menuHighlight, 14, 0));
        menu.setOnDismissListener(() -> anchor.setBackground(idleBackground));
        int height = ChatMessageMenu.measureHeight(menu);
        Rect visible = new Rect();
        root.getWindowVisibleDisplayFrame(visible);
        int[] position = new int[2];
        root.getLocationOnScreen(position);
        int top = Math.max(visible.top, position[1] + safeArea.top);
        int bottom = Math.min(visible.bottom, position[1] + root.getHeight() - safeArea.bottom);
        anchor.getLocationOnScreen(position);
        int gap = dp(this, 5);
        int above = position[1] - top - gap;
        int below = bottom - position[1] - anchor.getHeight() - gap;
        boolean placeAbove = above >= height || (below < height && above > below);
        int menuHeight = Math.min(height, Math.max(1, placeAbove ? above : below));
        menu.setHeight(menuHeight);
        int offset = placeAbove ? -anchor.getHeight() - menuHeight - gap : gap;
        menu.showAsDropDown(anchor, 0, offset, Gravity.END);
    }

    private void compactHistoryContext(ChatStore.Session session) {
        if (!profileStore.hasKey()) {
            showNotice(AppLanguage.text("请先在调用管理中设置 API Key"));
            return;
        }
        store.compactContext(session, profileStore.credentials(), "", false, this::showNotice);
    }

    private void editSessionNotes(ChatStore.Session session, String title, boolean prompt, boolean memory) {
        List<SettingsPage.PromptField> fields = new ArrayList<>(2);
        ChatStore.SessionNotes original = session.notes;
        if (prompt) fields.add(new SettingsPage.PromptField(AppLanguage.text("会话提示词"), original.prompt(), 5));
        if (memory) fields.add(new SettingsPage.PromptField(AppLanguage.text("会话记忆"), original.memory(), 5));
        SettingsPage.showPromptEditor(root, title, fields, values -> store.saveSessionNotes(session,
                prompt ? values.get(0) : null,
                memory && !original.memory().equals(values.get(values.size() - 1)) ? values.get(values.size() - 1) : null,
                saved -> {
                    if (!saved && !isDestroyed()) showNotice(AppLanguage.text("无法保存会话设置"));
                }));
    }

    private void renameHistory(ChatStore.Session session) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(round(this, skin.card, 20, 0));
        panel.setClipToOutline(true);

        TextView heading = text(this, AppLanguage.text("重命名对话"), 17, skin.ink, true);
        heading.setGravity(Gravity.CENTER);
        panel.addView(heading, linear(this, MATCH, 62));

        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        name.setTextSize(16);
        name.setTextColor(skin.ink);
        name.setHintTextColor(skin.hint);
        name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        name.setHint(AppLanguage.text("对话名称"));
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        name.setText(session.title());
        name.setSelection(name.length());
        name.setBackground(round(this, skin.subtle, 12, 0));
        name.setPaddingRelative(dp(this, 14), 0, dp(this, 14), 0);
        var inputLayout = linear(this, MATCH, 46);
        inputLayout.setMargins(dp(this, 19), 0, dp(this, 19), dp(this, 19));
        panel.addView(name, inputLayout);

        Runnable save = () -> {
            if (!name.isEnabled()) return;
            String title = name.getText().toString().trim();
            if (title.isEmpty()) {
                name.setError(AppLanguage.text("请输入对话名称"));
                return;
            }
            String previous = session.customTitle;
            session.customTitle = title;
            name.setEnabled(false);
            store.writeSessionMetadata(saved -> {
                if (!saved && session.customTitle.equals(title)) session.customTitle = previous;
                if (isDestroyed()) return;
                if (!saved) {
                    name.setEnabled(true);
                    name.setError(AppLanguage.text("无法保存对话名称"));
                    return;
                }
                chat.refreshSessionTitle();
                refreshHistory();
                dialog.dismiss();
            });
        };
        name.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            save.run();
            return true;
        });

        View horizontalRule = new View(this);
        horizontalRule.setBackgroundColor(skin.border);
        panel.addView(horizontalRule, new LinearLayout.LayoutParams(MATCH, 1));
        LinearLayout buttons = new LinearLayout(this);
        TextView cancel = action(this, AppLanguage.text("取消"), 0, dialog::dismiss);
        cancel.setTextColor(skin.hint);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, MATCH, 1));
        View verticalRule = new View(this);
        verticalRule.setBackgroundColor(skin.border);
        buttons.addView(verticalRule, new LinearLayout.LayoutParams(1, MATCH));
        TextView confirm = action(this, AppLanguage.text("确认"), 0, save);
        confirm.setTextColor(skin.accentText);
        buttons.addView(confirm, new LinearLayout.LayoutParams(0, MATCH, 1));
        panel.addView(buttons, linear(this, MATCH, 48));

        dialog.setContentView(panel);
        name.requestFocus();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.58f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        window.setLayout(Math.min(dp(this, 310), Math.round(root.getWidth() * .76f)), WRAP);
    }

    private void updateProfile() {
        String name = profileStore.name();
        historyNickname.setText(name);
        showAvatar(historyAvatar, profileStore.avatar());
        boolean accountChanged = bindBalanceAccount();
        updateHistoryProfileDescription();
        if (accountChanged && (settings != null || drawer != null && drawer.isOpen())) refreshBalance();
        chat.refreshConnectionMode();
        if (settings != null) settings.profileChanged();
    }

    private boolean bindBalanceAccount() {
        ProfileStore.Credentials current = profileStore.credentials();
        if (current.sameAccount(balanceAccount)) return false;
        if (balanceRequest != null) balanceRequest.cancel();
        balanceRequest = null;
        balanceAccount = current;
        showBalance("");
        return true;
    }

    private void refreshBalance() {
        bindBalanceAccount();
        if (balanceRequest != null || !profileStore.hasKey()) return;
        ProfileStore.Credentials account = balanceAccount;
        balanceRequest = DeepSeekBalance.fetch(account, label -> runOnUiThread(() -> {
            if (isDestroyed() || balanceAccount != account) return;
            balanceRequest = null;
            showBalance(label);
        }));
    }

    private void showBalance(String label) {
        historyBalance.setText(label);
        historyBalance.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
        if (settings != null) settings.updateBalance(label);
        updateHistoryProfileDescription();
    }

    private void updateHistoryProfileDescription() {
        String balance = historyBalance.getVisibility() == View.VISIBLE ? "，" + historyBalance.getText() : "";
        historyProfile.setContentDescription(profileStore.name() + balance + AppLanguage.text("，打开设置"));
    }

    private void applyUiFont() {
        chat.refreshFontSize();
        root.removeCallbacks(refreshUiFont);
        refreshUiFontWhenIdle();
    }

    private void refreshUiFontWhenIdle() {
        if (isFinishing() || isDestroyed() || recreatingForFont) return;
        if (chat.isBusyForFontUpdate() || (settings != null && settings.currentPage() == SettingsPage.Page.FONT_SIZE)) {
            root.postDelayed(refreshUiFont, 350);
            return;
        }
        recreatingForFont = true;
        recreate();
    }

    private void showSettings(boolean animate, SettingsPage.Page initial) {
        if (settings != null) return;
        clearHistoryFocus();
        settings = new SettingsPage(this, appearance, personalization, historyBalance.getText().toString(), profileStore, initial,
                this::closeSettings,
                this::openVoices, this::pickAvatar, this::updateProfile, this::onLocationSettingChanged, chosen -> {
                    store.preferences.edit().putInt("appearance", chosen).apply();
                    recreate();
                }, this::changePersonalization, this::chooseHistorySource, () -> pickHistoryArchive(false),
                this::openDeepSeekTopUp, this::confirmDeleteAllHistory, this::loadHistorySize,
                this::confirmClearCache, this::loadCacheSize, this::applyUiFont, () -> gitHubUpdates.check(true), this::showNotice);
        settings.setUpdateAvailable(gitHubUpdates.updateAvailable());
        settings.setClickable(true);
        padToSafeArea(settings);
        root.addView(settings, frame(this, MATCH, MATCH, Gravity.TOP));
        if (Build.VERSION.SDK_INT < 30) getWindow().setNavigationBarColor(skin.subtle);
        drawer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (animate) {
            settings.setAlpha(0);
            settings.setTranslationX(dp(this, SettingsPage.SLIDE_DP));
            settings.animate().alpha(1).translationX(0).setDuration(235).setInterpolator(EASE_OUT).start();
        }
        refreshBalance();
        gitHubUpdates.check(false);
    }

    private void openDeepSeekTopUp() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, DEEPSEEK_TOP_UP));
        } catch (ActivityNotFoundException unavailable) {
            showNotice(AppLanguage.text("当前设备没有可用的浏览器"));
        }
    }

    private void changePersonalization(Personalization selected) {
        if (selected == personalization) return;
        personalization = selected;
        selected.save(store.preferences);
        recreate();
    }

    private void pickHistoryArchive(boolean importing) {
        if (transferringHistory) {
            showNotice(AppLanguage.text("正在处理历史对话，请稍候"));
            return;
        }
        Intent picker = new Intent(importing ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        if (importing) {
            picker.setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        } else {
            picker.setType("application/zip");
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            picker.putExtra(Intent.EXTRA_TITLE, "deepseek_data-" + date + ".zip");
        }
        try {
            startActivityForResult(picker, importing ? IMPORT_HISTORY : EXPORT_HISTORY);
        } catch (ActivityNotFoundException unavailable) {
            showNotice(AppLanguage.text("当前设备没有可用的文件选择器"));
        }
    }

    private void chooseHistorySource() {
        showRoundedDialog(AppLanguage.text("导入历史对话"), null,
                new DialogAction(AppLanguage.text("通过下载链接导入"),skin.accentText,() -> enterHistoryLink(false)),
                new DialogAction(AppLanguage.text("通过分享链接导入"),skin.accentText,() -> enterHistoryLink(true)),
                new DialogAction(AppLanguage.text("选择本地 ZIP 文件"),skin.accentText,() -> pickHistoryArchive(true)));
    }

    private void enterHistoryLink(boolean share) {
        Dialog dialog = new Dialog(this);
        LinearLayout panel = SettingsPage.dialogCard(this, share ? "请输入分享链接" : "请输入下载链接");
        LinearLayout field = new LinearLayout(this);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(round(this,skin.subtle,12,0));
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setSaveEnabled(false);
        input.setBackground(null);
        input.setTextSize(14);
        input.setTextColor(skin.ink);
        input.setHintTextColor(skin.hint);
        input.setPaddingRelative(dp(this,12),0,0,0);
        input.setHint(share ? "https://chat.deepseek.com/share/…" : "https://…myhuaweicloud.com/….zip");
        field.addView(input, new LinearLayout.LayoutParams(0,MATCH,1));
        ImageButton paste = glyphButton(this,R.drawable.history_paste,AppLanguage.text("粘贴"),() -> {
            var clipboard = getSystemService(android.content.ClipboardManager.class);
            var clip = clipboard == null ? null : clipboard.getPrimaryClip();
            CharSequence value = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
            if (value == null || value.length() == 0) input.setError(AppLanguage.text("剪贴板中没有链接"));
            else {
                input.setText(value.toString());
                input.setSelection(input.length());
            }
        });
        paste.setColorFilter(skin.accentText);
        field.addView(paste,linear(this,44,44));
        var margins = linear(this, MATCH, 47);
        margins.leftMargin = margins.rightMargin = dp(this, 18);
        panel.addView(field,margins);
        Runnable submit = () -> {
            var link = HistoryLinks.parse(input.getText().toString());
            if (link == null) {
                input.setError(AppLanguage.text("请输入有效的 DeepSeek 下载链接或分享链接"));
                return;
            }
            dialog.dismiss();
            if (link.download() != null) confirmHistoryImport(null,link);
            else importHistory(null,HistoryImportMode.MERGE,link);
        };
        input.setOnEditorActionListener((view,action,event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            submit.run();
            return true;
        });
        LinearLayout buttons = new LinearLayout(this);
        TextView cancel = action(this, AppLanguage.text("取消"), 0, dialog::dismiss);
        cancel.setTextColor(skin.hint);
        buttons.addView(cancel,new LinearLayout.LayoutParams(0,MATCH,1));
        TextView confirm = action(this, AppLanguage.text("导入"), 0, submit);
        confirm.setTextColor(skin.accentText);
        buttons.addView(confirm,new LinearLayout.LayoutParams(0,MATCH,1));
        var actions = linear(this, MATCH, 54);
        actions.topMargin = dp(this, 9);
        panel.addView(buttons, actions);
        input.requestFocus();
        SettingsPage.showCardDialog(root, dialog, panel, true);
    }

    private void confirmHistoryImport(Uri source, HistoryLinks.Input link) {
        showRoundedDialog(AppLanguage.text("导入历史对话"), AppLanguage.text("合并会保留本机对话，跳过相同会话 ID。替换会用备份覆盖本机历史。"),
                new DialogAction(AppLanguage.text("合并导入"), skin.accentText, () -> importHistory(source, HistoryImportMode.MERGE, link)),
                new DialogAction(AppLanguage.text("替换本机历史"), 0xffdf504d, () -> importHistory(source, HistoryImportMode.REPLACE, link)));
    }

    private void importHistory(Uri source, HistoryImportMode mode, HistoryLinks.Input link) {
        if (transferringHistory) return;
        transferringHistory = true;
        Set<String> existing = new java.util.HashSet<>();
        var loading = new HistoryTransferDialog(AppLanguage.text("导入"), AppLanguage.text(
                link == null ? "正在读取备份…" : link.download() != null ? "正在下载备份…" : "正在读取分享…"));
        if (link != null) loading.allowCancel();
        activeHistoryTransfer = loading;
        Runnable start = () -> {
            if (isDestroyed() || loading.fetch.cancelled()) return;
            if (mode == HistoryImportMode.MERGE) {
                for (ChatStore.Session session : store.sessions()) existing.add(session.id);
            }
            historyTransferJob = historyTransfer.submit(() -> readHistoryImport(source, mode, existing, loading, link));
        };
        store.whenHistoryReady(start);
    }

    private void readHistoryImport(Uri source, HistoryImportMode mode, Set<String> existing, HistoryTransferDialog loading, HistoryLinks.Input link) {
        File staged = null;
        try {
            if (link != null && link.download() == null) {
                var result = loading.fetch.shares(link.shares(),getCacheDir(),store,existing,
                        (processed,total,ignored) -> loading.progress(processed,total,
                                AppLanguage.text("已处理 ") + processed + " / " + total + AppLanguage.text(" 个会话")));
                runOnUiThread(() -> finishHistoryImport(result,mode,loading));
                return;
            }
            staged = File.createTempFile("history-import-", ".zip", getCacheDir());
            if (link != null) {
                loading.fetch.download(link.download(),staged,(copied,total) ->
                        loading.progress(copied,total,AppLanguage.text("正在下载备份…") + " " + (copied / HistoryBudget.MIB) + " MiB"));
                if (loading.fetch.cancelled()) return;
            } else try (var descriptor = getContentResolver().openAssetFileDescriptor(source, "r")) {
                if (descriptor == null) throw new IOException("Missing history backup");
                long total = descriptor.getLength();
                if (total > HistoryArchive.MAX_ARCHIVE_BYTES) throw new HistoryArchive.ArchiveTooLarge();
                try (InputStream input = descriptor.createInputStream();
                     OutputStream output = new FileOutputStream(staged)) {
                    if (total >= 0) HistoryBudget.require(getCacheDir(), total);
                    HistoryArchive.transfer(input, HistoryBudget.guard(getCacheDir(),output), HistoryArchive.MAX_ARCHIVE_BYTES, null, copied ->
                            loading.progress(copied, total, AppLanguage.text("读取备份 · ") + (copied / (1024 * 1024)) + " MiB"));
                }
            }
            var result = HistoryArchive.read(staged, store, existing, (processed, total, sessionProgress) ->
                    loading.progress(processed * 1000L + sessionProgress, total * 1000L,
                            AppLanguage.text("已处理 ") + processed + " / " + total + AppLanguage.text(" 个会话")));
            runOnUiThread(() -> finishHistoryImport(result, mode, loading));
        } catch (HistoryArchive.UnsupportedVersion unsupported) {
            runOnUiThread(() -> loading.complete(0, -1, 0, AppLanguage.text("备份版本不受支持，目前支持 v3 历史对话 ZIP")));
        } catch (IOException | JSONException | RuntimeException | OutOfMemoryError failure) {
            String reason = HistoryFetch.reason(failure);
            runOnUiThread(() -> loading.complete(0, -1, 0, reason));
        } finally {
            if (staged != null) staged.delete();
        }
    }

    private void finishHistoryImport(HistoryArchive.ImportResult result, HistoryImportMode mode,
                                     HistoryTransferDialog loading) {
        if (isDestroyed() || loading.fetch.cancelled()) {
            cleanImport(result, Collections.emptySet());
            return;
        }
        loading.dialog.setCancelable(false);
        loading.cancelButton.setVisibility(View.GONE);
        loading.render(0, -1, AppLanguage.text("正在保存导入结果…"));
        String summary = result.details();
        int failed = result.failed();
        int duplicates = result.duplicates();
        if (mode == HistoryImportMode.REPLACE) {
            if (result.sessions().isEmpty()) {
                String message = AppLanguage.text("备份中没有可导入的会话，已保留本机历史。");
                loading.complete(0, failed, duplicates, summary == null ? message : message + "\n" + summary);
                cleanImport(result, Collections.emptySet());
                return;
            }
            if (failed != 0) {
                String message = AppLanguage.text("已保留本机历史。可使用合并导入其余 ") + result.sessions().size() + AppLanguage.text(" 个会话。");
                loading.complete(0, failed, 0, summary == null ? message : message + "\n" + summary);
                cleanImport(result, Collections.emptySet());
                return;
            }
            replaceLocalHistory(result.sessions(), result.records(), saved -> {
                cleanImport(result, saved ? new java.util.HashSet<>(result.sessions()) : Collections.emptySet());
                if (isDestroyed()) return;
                if (saved) loading.complete(result.sessions().size(), failed, duplicates, summary);
                else loading.complete(0, result.total(), 0, AppLanguage.text("无法保存导入结果，已保留本机历史。"));
            });
            return;
        }

        store.mergeSessions(result.sessions(), result.records(), (plan, saved) -> {
            Set<ChatStore.Session> kept = new java.util.HashSet<>();
            if (saved) {
                int start = plan.sessions().size() - plan.added();
                kept.addAll(plan.sessions().subList(start, plan.sessions().size()));
            }
            cleanImport(result, kept);
            if (isDestroyed()) return;
            int skipped = duplicates + plan.skipped().size();
            if (saved) {
                if (plan.added() > 0) refreshAfterHistoryImport();
                loading.complete(plan.added(), failed, skipped, summary);
            } else loading.complete(0, failed + plan.added(), skipped, AppLanguage.text("无法保存导入结果，已保留本机历史。"));
        });
    }

    private void cleanImport(HistoryArchive.ImportResult result, Set<ChatStore.Session> kept) {
        var stagedMedia = new java.util.LinkedHashMap<ChatStore.Session, List<ChatStore.Media>>();
        for (ChatStore.Session session : result.sessions())
            stagedMedia.put(session, ChatStore.mediaReferences(session));
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            stagedMedia.forEach((session, media) -> {
                if (kept.contains(session)) media.forEach(store::releaseImportImage);
                else HistoryArchive.discardImages(media, store);
            });
            store.discardImport(result.records());
        });
    }

    private final class HistoryTransferDialog {
        private final Dialog dialog = new Dialog(MainActivity.this);
        private final String operation;
        private final TextView heading;
        private final TextView status;
        private final ProgressBar bar;
        private final TextView confirm;
        private long lastUpdate;
        private boolean completed;

        final HistoryFetch fetch = new HistoryFetch();
        final TextView cancelButton = action(MainActivity.this,AppLanguage.text("取消"),0,() -> dialog.cancel());

        void allowCancel() {
            cancelButton.setVisibility(View.VISIBLE);
            dialog.setCancelable(true);
            dialog.setOnCancelListener(d -> {
                if (completed) return;
                fetch.cancel();
                if (activeHistoryTransfer == this && historyTransferJob != null) historyTransferJob.cancel(true);
            });
        }

        HistoryTransferDialog(String operation, String initialStatus) {
            this.operation = operation;
            dialog.setCancelable(false);
            dialog.setCanceledOnTouchOutside(false);
            heading = text(MainActivity.this, operation + AppLanguage.text("中，请勿关闭应用"), 16, skin.ink, true);
            LinearLayout panel = SettingsPage.dialogCard(MainActivity.this, heading);
            bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setIndeterminateTintList(ColorStateList.valueOf(skin.accent));
            bar.setProgressTintList(ColorStateList.valueOf(skin.accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(skin.border));
            var barLayout = linear(MainActivity.this, MATCH, 9);
            barLayout.leftMargin = barLayout.rightMargin = dp(MainActivity.this, 18);
            panel.addView(bar, barLayout);

            status = text(MainActivity.this, "", 14, skin.hint, false);
            status.setGravity(Gravity.CENTER);
            var statusLayout = linear(MainActivity.this, MATCH, WRAP);
            statusLayout.leftMargin = statusLayout.rightMargin = dp(MainActivity.this, 18);
            statusLayout.bottomMargin = dp(MainActivity.this, 16);
            panel.addView(status, statusLayout);

            confirm = action(MainActivity.this, AppLanguage.text("确定"), 0, dialog::dismiss);
            confirm.setTextColor(skin.accentText);
            panel.addView(confirm, linear(MainActivity.this, MATCH, 54));
            confirm.setVisibility(View.GONE);
            cancelButton.setVisibility(View.GONE);
            cancelButton.setTextColor(skin.hint);
            panel.addView(cancelButton, linear(MainActivity.this, MATCH, 54));

            dialog.setOnDismissListener(ignored -> {
                if (activeHistoryTransfer == this) {
                    activeHistoryTransfer = null;
                    historyTransferJob = null;
                    transferringHistory = false;
                }
            });
            render(0, -1, initialStatus);
            SettingsPage.showCardDialog(root, dialog, panel, false);
        }

        void progress(long current, long total, String message) {
            long now = android.os.SystemClock.uptimeMillis();
            if (current != 0 && current != total && now - lastUpdate < 80) return;
            lastUpdate = now;
            runOnUiThread(() -> render(current, total, message));
        }

        void render(long current, long total, String message) {
            if (isDestroyed() || completed) return;
            bar.setIndeterminate(total <= 0);
            if (total > 0) bar.setProgress((int) Math.min(1000, current * 1000 / total));
            status.setText(message);
        }

        void complete(int success, int failed, int skipped, String details) {
            String summary = AppLanguage.text("成功 ") + success + AppLanguage.text(" 个，失败 ") + failed + AppLanguage.text(" 个");
            if (skipped > 0) summary += AppLanguage.text("\n跳过 ") + skipped + AppLanguage.text(" 个重复会话");
            finish(failed >= 0, failed < 0 ? details : details == null ? summary : summary + "\n" + details);
        }

        void finish(boolean success, String message) {
            if (isDestroyed() || isFinishing()) return;
            completed = true;
            cancelButton.setVisibility(View.GONE);
            heading.setText(operation + (success ? AppLanguage.text("完成") : AppLanguage.text("失败")));
            bar.setVisibility(View.GONE);
            var layout = (LinearLayout.LayoutParams) status.getLayoutParams();
            layout.topMargin = 0;
            layout.bottomMargin = dp(MainActivity.this, 9);
            status.setLayoutParams(layout);
            status.setText(message);
            confirm.setVisibility(View.VISIBLE);
            confirm.requestFocus();
        }
    }

    private void replaceLocalHistory(List<ChatStore.Session> replacement, java.util.Map<String, String> records,
                                     Consumer<Boolean> complete) {
        ChatStore.Session active = store.find(chat.sessionId());
        chat.stopSessions(new ArrayList<>(store.sessions()));
        chat.openSession(store.createSession());
        List<ChatStore.Session> previous = new ArrayList<>(store.sessions());
        store.replaceSessions(replacement, records, saved -> {
            if (saved) previous.forEach(item -> store.drafts.remove(item.id));
            if (saved) java.util.concurrent.CompletableFuture.runAsync(
                    () -> previous.forEach(store::discardSessionMedia));
            if (!isDestroyed()) {
                if (saved) refreshAfterHistoryImport();
                else chat.openSession(active);
            }
            complete.accept(saved);
        });
    }

    private void refreshAfterHistoryImport() {
        closeHistorySelection();
        refreshHistory();
        if (settings != null) settings.refreshHistorySize();
        if (settings != null) settings.refreshCacheSize();
    }

    private void loadHistorySize(LongConsumer ready) {
        loadStorageSize(store::historyStorageBytes, ready);
    }

    private void loadCacheSize(LongConsumer ready) {
        loadStorageSize(() -> CacheDirectory.bytes(getCacheDir()) + store.documents.cacheBytes(), ready);
    }

    private void loadStorageSize(Callable<Long> measure, LongConsumer ready) {
        historyTransfer.execute(() -> {
            long bytes;
            try {
                bytes = measure.call();
            } catch (Exception unavailable) {
                bytes = -1;
            }
            long result = bytes;
            runOnUiThread(() -> {
                if (!isDestroyed()) ready.accept(result);
            });
        });
    }

    private void exportHistory(Uri destination) {
        if (transferringHistory) return;
        transferringHistory = true;
        var loading = new HistoryTransferDialog(AppLanguage.text("导出"), AppLanguage.text("正在准备历史对话…"));
        activeHistoryTransfer = loading;
        // Let the dialog draw before taking a snapshot of any open conversations on the UI thread.
        store.afterHistoryWrites(() -> root.postOnAnimation(() -> root.postOnAnimation(() -> {
            if (isDestroyed() || isFinishing()) return;
            try {
                var snapshot = store.snapshot();
                historyTransferJob = historyTransfer.submit(() -> writeHistoryExport(destination, snapshot, loading));
            } catch (OutOfMemoryError exhausted) {
                loading.finish(false, AppLanguage.text("设备可用内存不足，无法准备导出"));
            } catch (RuntimeException unavailable) {
                loading.finish(false, AppLanguage.text("无法读取本机历史对话"));
            }
        })));
    }

    private void writeHistoryExport(Uri destination, List<ChatStore.ExportSession> snapshot, HistoryTransferDialog loading) {
        File staged = null;
        try {
            staged = File.createTempFile("history-export-", ".zip", getCacheDir());
            try (OutputStream output = new FileOutputStream(staged)) {
                HistoryArchive.write(HistoryBudget.guard(getCacheDir(),output), snapshot, store.images, (processed, total, images) -> {
                    long step = total == 0 ? 100 : processed * 100L / total;
                    long progress = images ? 700 + step * 150 / 100 : step * 700 / 100;
                    String label = images ? AppLanguage.text("已打包 ") + processed + " / " + total + AppLanguage.text(" 张图片")
                            : AppLanguage.text("已打包 ") + processed + " / " + total + AppLanguage.text(" 个会话");
                    loading.progress(progress, 1000, label);
                });
            }
            HistoryBudget.checkZip(staged);
            long bytes = staged.length();
            if (bytes > HistoryArchive.MAX_ARCHIVE_BYTES) throw new HistoryArchive.ArchiveTooLarge();
            loading.progress(850, 1000, AppLanguage.text("正在写入备份文件…"));
            try (InputStream input = new FileInputStream(staged);
                 OutputStream output = getContentResolver().openOutputStream(destination, "wt")) {
                if (output == null) throw new IOException("Unable to create archive");
                HistoryArchive.transfer(input, output, HistoryArchive.MAX_ARCHIVE_BYTES, null, copied ->
                        loading.progress(850 + copied * 149 / Math.max(1, bytes), 1000, AppLanguage.text("正在写入备份文件…")));
            }
            runOnUiThread(() -> loading.finish(true, AppLanguage.text("已导出 ") + snapshot.size() + AppLanguage.text(" 个会话")));
        } catch (IOException | JSONException | RuntimeException | OutOfMemoryError failure) {
            String reason = HistoryArchive.reason(failure);
            runOnUiThread(() -> loading.finish(false, reason));
        } finally {
            if (staged != null) staged.delete();
        }
    }

    private void closeSettings() {
        if (settings == null) return;
        SettingsPage page = settings;
        settings = null;
        page.animate().cancel();
        page.animate().alpha(0).translationX(dp(this, SettingsPage.SLIDE_DP)).setDuration(195).setInterpolator(EASE_OUT)
                .withEndAction(() -> root.removeView(page)).start();
        if (Build.VERSION.SDK_INT < 30) getWindow().setNavigationBarColor(skin.page);
        drawer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private void hideHistory() {
        chat.cancelHistoryOpen();
        drawer.setOpen(false);
    }

    private void historyDrawerClosed() {
        chat.cancelHistoryOpen();
        closeHistorySelection();
    }

    private void closeHistorySelection() {
        if (selectingHistory) toggleHistorySelection();
        else clearHistoryFocus();
    }

    private void clearHistoryFocus() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(historySearch.getWindowToken(), 0);
        historySearch.clearFocus();
        historySearch.setText("");
        chat.requestFocus();
    }

    private void showVoicePicker(String title) {
        if (sheet != null) return;
        FrameLayout layer = new FrameLayout(this);
        sheet = layer;
        View dim = new View(this);
        dim.setBackgroundColor(0x58000000);
        dim.setAlpha(0);
        dim.setOnClickListener(view -> dismissSheet());
        dim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        layer.addView(dim, frame(this, MATCH, MATCH, Gravity.TOP));
        VoicePicker picker = new VoicePicker(this, title, voice, item -> {
            voice = item;
            store.preferences.edit().putInt("voice", VoicePicker.toPreference(item)).apply();
            dismissSheet();
            showNotice(AppLanguage.text("朗读音色已切换为 ") + AppLanguage.text(VoicePicker.NAMES[item]));
        }, this::dismissSheet);
        int available = root.getHeight() - safeArea.top - safeArea.bottom;
        FrameLayout.LayoutParams params = frame(this, MATCH, WRAP, Gravity.BOTTOM);
        params.height = VoicePicker.heightFor(this, available);
        params.bottomMargin = safeArea.bottom;
        layer.addView(picker, params);
        root.addView(layer, frame(this, MATCH, MATCH, Gravity.TOP));
        drawer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (settings != null) settings.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        picker.setAlpha(0);
        picker.setTranslationX(dp(this, SettingsPage.SLIDE_DP));
        picker.animate().translationX(0).alpha(1).setDuration(235).setInterpolator(EASE_OUT).start();
        dim.animate().alpha(1).setDuration(230).start();
    }

    private void dismissSheet() {
        if (sheet == null) return;
        FrameLayout layer = sheet;
        sheet = null;
        View dim = layer.getChildAt(0);
        View picker = layer.getChildAt(1);
        dim.animate().alpha(0).setDuration(165).start();
        picker.animate().translationX(dp(this, SettingsPage.SLIDE_DP)).alpha(0).setDuration(195).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    root.removeView(layer);
                    if (sheet != null) return;
                    if (settings != null) settings.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                    else drawer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                }).start();
    }

    @Override public void showNotice(String message) {
        if (root == null || isFinishing() || isDestroyed()) return;
        root.removeCallbacks(hideCenterNotice);
        if (centerNotice == null) {
            centerNotice = text(this, "", 14, 0xffffffff, true);
            centerNotice.setGravity(Gravity.CENTER);
            centerNotice.setPadding(dp(this, 18), dp(this, 9), dp(this, 18), dp(this, 9));
            centerNotice.setBackground(round(this, 0xff333333, 16, 0));
            centerNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        } else {
            centerNotice.animate().cancel();
            root.removeView(centerNotice);
        }
        centerNotice.setText(AppLanguage.text(message));
        centerNotice.setAlpha(0);
        centerNotice.setScaleX(.9f);
        centerNotice.setScaleY(.9f);
        FrameLayout.LayoutParams noticeLayout = frame(this, WRAP, WRAP, Gravity.CENTER);
        noticeLayout.setMargins(dp(this, 22), 0, dp(this, 22), 0);
        root.addView(centerNotice, noticeLayout);
        centerNotice.animate().alpha(1).scaleX(1).scaleY(1).setDuration(NOTICE_ENTER_MS).setInterpolator(EASE_OUT).start();
        root.postDelayed(hideCenterNotice, NOTICE_HOLD_MS);
    }

    private void fadeCenterNotice() {
        centerNotice.animate().alpha(0).scaleX(.9f).scaleY(.9f).setDuration(NOTICE_FADE_MS).setInterpolator(EASE_OUT)
                .withEndAction(() -> root.removeView(centerNotice)).start();
    }
}
