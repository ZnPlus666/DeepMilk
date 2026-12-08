package studio.deepsink.study;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static studio.deepsink.study.Ui.*;

final class AttachmentPanel extends LinearLayout {
    static final int RECENT_PREVIEW_LIMIT = 20;
    enum Source { CAMERA, GALLERY, FILE, RECENTS }

    static final class Item {
        final Uri uri;
        String name;
        Bitmap thumbnail;
        Bitmap fullImage;
        long sizeBytes = -1;
        long readyAt;
        boolean image;
        boolean pending;
        boolean failed;

        Item(Uri uri, String name, boolean image, Bitmap thumbnail) {
            this.uri = uri;
            this.name = name;
            this.image = image;
            this.thumbnail = thumbnail;
        }
    }

    static String fileSize(long bytes) {
        if (bytes < 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return Math.round(bytes / 1024d) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024d * 1024));
    }

    static String fileType(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "";
        String extension = name.substring(dot + 1).toUpperCase(Locale.ROOT);
        return switch (extension) {
            case "PDF", "DOC", "DOCX", "PPT", "PPTX", "XLS", "XLSX", "CSV", "TXT", "ZIP", "MD" -> extension;
            default -> "";
        };
    }

    private final LinearLayout strip;
    private final HorizontalScrollView photoScroll;
    private final List<Item> recent = new ArrayList<>();
    private final Consumer<Source> onPick;
    private final Consumer<Item> onToggle;
    private Item pressedPhoto;
    private boolean showRecentAccess;

    AttachmentPanel(Context c, Consumer<Source> onPick, Consumer<Item> onToggle) {
        super(c);
        this.onPick = onPick;
        this.onToggle = onToggle;
        Colors skin = colors(c);
        setOrientation(VERTICAL);
        setPadding(dp(c, 12), dp(c, 2), dp(c, 12), dp(c, 12));

        photoScroll = new HorizontalScrollView(c);
        photoScroll.setHorizontalScrollBarEnabled(false);
        strip = new LinearLayout(c);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        photoScroll.addView(strip, new FrameLayout.LayoutParams(WRAP, MATCH));
        addView(photoScroll, linear(c, MATCH, 78));
        showSelection(Collections.emptySet());

        LinearLayout buttons = new LinearLayout(c);
        LinearLayout.LayoutParams row = linear(c, MATCH, 75);
        row.topMargin = dp(c, 12);
        addView(buttons, row);
        addButton(buttons, skin, AppLanguage.text("拍照"), R.drawable.study_camera, () -> onPick.accept(Source.CAMERA));
        addButton(buttons, skin, AppLanguage.text("相册"), R.drawable.study_gallery, () -> onPick.accept(Source.GALLERY));
        addButton(buttons, skin, AppLanguage.text("文件"), R.drawable.study_clip, () -> onPick.accept(Source.FILE));
    }

    void updateRecent(List<Item> items) {
        recent.clear();
        recent.addAll(items);
    }

    boolean setRecentAccessPrompt(boolean visible) {
        if (visible == showRecentAccess) return false;
        showRecentAccess = visible;
        return true;
    }

    void showSelection(Set<Item> selected) {
        Context c = getContext();
        int scrollX = photoScroll.getScrollX();
        strip.removeAllViews();
        if (recent.isEmpty() && showRecentAccess) {
            TextView access = action(c, AppLanguage.text("允许访问最近照片"), colors(c).subtle, () -> onPick.accept(Source.RECENTS));
            access.setTextSize(13);
            access.setPadding(dp(c, 12), 0, dp(c, 12), 0);
            strip.addView(access, linear(c, WRAP, 36));
        }
        for (Item photo : recent) {
            FrameLayout tile = new FrameLayout(c);
            tile.setBackground(round(c, colors(c).subtle, 13, colors(c).border));
            tile.setForeground(round(c, 0, 13, colors(c).dark ? 0xff434347 : 0xffe5e5e7));
            tile.setClipToOutline(true);
            ImageView art = new ImageView(c);
            tile.setContentDescription(photo.name);
            tile.setSelected(selected.contains(photo));
            tile.setOnClickListener(v -> {
                pressedPhoto = photo;
                onToggle.accept(photo);
            });
            tile.setOnTouchListener((view, event) -> {
                int gesture = event.getActionMasked();
                if (gesture == android.view.MotionEvent.ACTION_DOWN) {
                    tile.animate().scaleX(.91f).scaleY(.91f).setDuration(85).start();
                } else if (gesture == android.view.MotionEvent.ACTION_UP || gesture == android.view.MotionEvent.ACTION_CANCEL) {
                    tile.animate().scaleX(1).scaleY(1).setDuration(140).start();
                }
                return false;
            });
            art.setImageBitmap(photo.thumbnail);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (photo.pending && tile.isSelected()) art.setAlpha(.58f);
            tile.addView(art, frame(c, MATCH, MATCH, Gravity.CENTER));
            if (photo == pressedPhoto) {
                tile.setScaleX(.91f);
                tile.setScaleY(.91f);
                tile.animate().scaleX(1).scaleY(1).setDuration(165).setInterpolator(EASE_OUT).start();
            }
            FrameLayout selection = new FrameLayout(c);
            selection.setBackground(round(c, tile.isSelected() ? 0xffffffff : 0x22000000, 10, 0xffffffff));
            if (tile.isSelected()) {
                ImageView mark = new ImageView(c);
                mark.setImageResource(R.drawable.photo_selected);
                mark.setColorFilter(0xff161719);
                selection.addView(mark, frame(c, 15, 15, Gravity.CENTER));
            }
            FrameLayout.LayoutParams dot = frame(c, 19, 19, Gravity.TOP | Gravity.END);
            dot.topMargin = dot.rightMargin = dp(c, 5);
            tile.addView(selection, dot);
            LinearLayout.LayoutParams item = linear(c, 77, MATCH);
            item.rightMargin = dp(c, 8);
            strip.addView(tile, item);
        }
        pressedPhoto = null;
        photoScroll.post(() -> photoScroll.scrollTo(scrollX, 0));
    }

    private void addButton(LinearLayout row, Colors skin, String title, int image, Runnable click) {
        Context c = getContext();
        LinearLayout item = new LinearLayout(c);
        item.setOrientation(VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setContentDescription(title);
        item.setBackground(ripple(c, skin.dark ? skin.card : skin.subtle, 15));
        item.setOnClickListener(v -> click.run());
        ImageView icon = new ImageView(c);
        icon.setImageResource(image);
        icon.setColorFilter(skin.ink);
        item.addView(icon, linear(c, 21, 21));
        TextView label = text(c, title, 14, skin.ink, true);
        label.setGravity(Gravity.CENTER);
        item.addView(label, linear(c, MATCH, 22));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, MATCH, 1);
        if (row.getChildCount() != 0) params.leftMargin = dp(c, 8);
        row.addView(item, params);
    }
}
