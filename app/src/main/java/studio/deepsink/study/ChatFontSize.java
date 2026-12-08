package studio.deepsink.study;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.TextView;

record ChatFontSize(boolean followSystem, int level) {
    private static final int[] PERCENT = {80, 90, 100, 110, 120, 140, 160};
    static final int STANDARD = 2;
    private static final String FOLLOW_SYSTEM = "chatFontFollowSystem";
    private static final String LEVEL = "chatFontLevel";

    ChatFontSize {
        if (level < 0 || level >= PERCENT.length) level = STANDARD;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("study", Context.MODE_PRIVATE);
    }

    static ChatFontSize read(Context context) {
        SharedPreferences preferences = preferences(context);
        return new ChatFontSize(preferences.getBoolean(FOLLOW_SYSTEM, true),
                preferences.getInt(LEVEL, STANDARD));
    }

    void save(Context context) {
        preferences(context).edit().putBoolean(FOLLOW_SYSTEM, followSystem).putInt(LEVEL, level).apply();
    }

    static int maximumLevel() { return PERCENT.length - 1; }

    static Context activityContext(Context base) {
        ChatFontSize choice = read(base);
        if (choice.followSystem) return base;
        Configuration override = new Configuration();
        override.fontScale = choice.percentage() / 100f;
        return base.createConfigurationContext(override);
    }

    int percentage() { return PERCENT[level]; }

    String summary() {
        if (followSystem) return AppLanguage.text("跟随系统");
        return level == STANDARD ? AppLanguage.text("标准") : percentage() + "%";
    }

    void apply(TextView view, float sp) {
        if (followSystem) {
            float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, systemMetrics(view.getContext()));
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        } else view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp * percentage() / 100f);
    }

    static void applySaved(TextView view, float sp) {
        read(view.getContext()).apply(view, sp);
    }

    int webZoom(Context context) {
        if (!followSystem) return percentage();
        DisplayMetrics metrics = systemMetrics(context);
        float textPixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16, metrics);
        return Math.round(100 * textPixels / (16 * metrics.density));
    }

    private static DisplayMetrics systemMetrics(Context context) {
        return context.getApplicationContext().getResources().getDisplayMetrics();
    }
}
