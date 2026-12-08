package studio.deepsink.study;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

final class Ui {
    static final int BG = 0xff0f0f0f;
    static final int SURFACE = 0xff242424;
    static final int LINE = 0xff353535;
    static final int TEXT = 0xfff5f5f5;
    static final int MUTED = 0xffa0a1a6;
    static final int LIGHT_BLUE = 0xff426efe;
    static final int DARK_BLUE_TEXT = 0xff7598eb;
    static final int DARK_TINT = 0xff2a3141;
    static final int MILK_LIGHT_TEXT = 0xffa38f00;
    static final int MATCH = -1;
    static final int WRAP = -2;
    static final long NOTICE_HOLD_MS = 2200, NOTICE_ENTER_MS = 185, NOTICE_FADE_MS = 150;
    static final PathInterpolator EASE_OUT = new PathInterpolator(.2f, .75f, .2f, 1f);

    static final class Colors {
        final boolean dark, milk;
        final int page, card, subtle, border, ink, hint, accent, accentText, tint;

        private Colors(boolean dark, boolean milk, int page, int card, int subtle, int border,
                       int ink, int hint, int accent, int accentText, int tint) {
            this.dark = dark;
            this.milk = milk;
            this.page = page;
            this.card = card;
            this.subtle = subtle;
            this.border = border;
            this.ink = ink;
            this.hint = hint;
            this.accent = accent;
            this.accentText = accentText;
            this.tint = tint;
        }

        int onAccent() { return milk ? 0xff111008 : 0xffffffff; }

        int messageBubble() { return dark ? 0xff333333 : milk ? 0xfffdfcd5 : 0xffeaf0ff; }

        int historySelection() { return milk || dark ? tint : 0xffe4edfb; }
    }

    private static final Colors LIGHT = new Colors(false, false, 0xffffffff, 0xffffffff, 0xfff5f5f6,
            0xffececef, 0xff141415, 0xff8e8e96, LIGHT_BLUE, LIGHT_BLUE, 0xffedf2ff);
    private static final Colors DARK = new Colors(true, false, BG, SURFACE, 0xff1d1d1e,
            LINE, TEXT, MUTED, 0xff507bf2, DARK_BLUE_TEXT, DARK_TINT);
    private static final Colors MILK_LIGHT = new Colors(false, true, LIGHT.page, LIGHT.card, LIGHT.subtle,
            LIGHT.border, LIGHT.ink, LIGHT.hint, 0xfffbc616, MILK_LIGHT_TEXT, 0xfffff7d8);
    private static final Colors MILK_DARK = new Colors(true, true, DARK.page, DARK.card, DARK.subtle,
            DARK.border, DARK.ink, DARK.hint, 0xffecc000, 0xffffda55, 0xff38340d);

    private Ui() {}

    static int theme(boolean dark, Personalization mode) {
        if (mode != Personalization.DEEP_MILK) return dark ? R.style.AppTheme_Dark : R.style.AppTheme;
        return dark ? R.style.AppTheme_Dark_Milk : R.style.AppTheme_Milk;
    }

    static Colors colors(Context context) {
        TypedValue value = new TypedValue();
        boolean dark = context.getTheme().resolveAttribute(R.attr.studyDark, value, true) && value.data != 0;
        boolean milk = context.getTheme().resolveAttribute(R.attr.studyMilk, value, true) && value.data != 0;
        return dark ? (milk ? MILK_DARK : DARK) : (milk ? MILK_LIGHT : LIGHT);
    }

    static int historySurface(Colors skin) {
        return skin.dark ? skin.page : 0xfff7faf9;
    }

    static int historyDivider(Colors skin) {
        return skin.dark ? 0xff333333 : 0xffe3e9e8;
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int dimension(Context context, int value) {
        return value < 0 ? value : dp(context, value);
    }

    static FrameLayout.LayoutParams frame(Context c, int width, int height, int gravity) {
        return new FrameLayout.LayoutParams(dimension(c, width), dimension(c, height), gravity);
    }

    static LinearLayout.LayoutParams linear(Context c, int width, int height) {
        return new LinearLayout.LayoutParams(dimension(c, width), dimension(c, height));
    }

    static void showAvatar(FrameLayout holder, Bitmap bitmap) {
        Context c = holder.getContext();
        holder.removeAllViews();
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(bitmap == null ? 0xffffffff : 0xffffcf50);
        holder.setBackground(background);
        holder.setClipToOutline(true);
        holder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (bitmap != null) {
            ImageView image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(bitmap);
            holder.addView(image, frame(c, MATCH, MATCH, Gravity.CENTER));
        } else {
            ImageView logo = new ImageView(c);
            logo.setImageResource(R.drawable.deepmilk_whale);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int inset = dp(c, 2);
            logo.setPadding(inset, inset, inset, inset);
            holder.addView(logo, frame(c, MATCH, MATCH, Gravity.CENTER));
        }
    }

    static GradientDrawable round(Context c, int fill, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(c, radius));
        if (border != 0) drawable.setStroke(dp(c, 1), border);
        return drawable;
    }

    static RippleDrawable ripple(Context c, int fill, int radius) {
        Colors skin = colors(c);
        GradientDrawable background = round(c, fill, radius, 0);
        int highlight = skin.dark ? 0x24ffffff : 0x16000000;
        if (skin.milk && fill == skin.accent) {
            background.setColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_pressed}, new int[0]},
                    new int[]{skin.dark ? 0xffd7ac00 : 0xffe4b400, fill}));
            highlight = 0;
        }
        return new RippleDrawable(ColorStateList.valueOf(highlight), background, round(c, 0xffffffff, radius, 0));
    }

    static TextView text(Context c, String value, int sp, int color, boolean medium) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setIncludeFontPadding(false);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static void tintSwitch(Switch toggle, Colors skin) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        int offTrack = skin.dark ? 0xff4b4b4d : 0xffdedee0;
        int offThumb = skin.dark ? 0xffbdbdbf : 0xffffffff;
        toggle.setTrackTintList(new ColorStateList(states, new int[]{skin.accent, offTrack}));
        toggle.setThumbTintList(new ColorStateList(states, new int[]{skin.accent, offThumb}));
    }

    static ImageButton icon(Context c, int resource, String description, Runnable onClick) {
        return iconButton(c, c.getDrawable(resource), description, onClick, false);
    }

    static ImageButton glyphButton(Context c, int resource, String description, Runnable onClick) {
        return glyphButton(c, c.getDrawable(resource), description, onClick);
    }

    static ImageButton glyphButton(Context c, Drawable image, String description, Runnable onClick) {
        return iconButton(c, image, description, onClick, true);
    }

    private static ImageButton iconButton(Context c, Drawable image, String description,
                                          Runnable onClick, boolean glyphOnly) {
        ImageButton button = new ImageButton(c);
        Colors skin = colors(c);
        button.setImageDrawable(image);
        if (glyphOnly) {
            button.setBackground(null);
            button.setImageTintList(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_pressed}, new int[0]},
                    new int[]{skin.dark ? 0xff96969a : 0xff969696, skin.ink}));
        } else {
            button.setBackground(ripple(c, 0x00000000, 24));
            button.setColorFilter(skin.ink);
        }
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        button.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        button.setContentDescription(description);
        button.setOnClickListener(view -> onClick.run());
        return button;
    }

    static TextView action(Context c, String value, int fill, Runnable onClick) {
        TextView button = text(c, value, 16, colors(c).ink, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(ripple(c, fill, 28));
        button.setOnClickListener(view -> onClick.run());
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return button;
    }
}
