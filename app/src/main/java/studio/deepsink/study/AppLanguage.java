package studio.deepsink.study;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/** UI-only literal translations; conversation text and user-entered values are never translated. */
final class AppLanguage {
    private static final String KEY = "appLanguage";
    private static volatile Locale applied = Locale.SIMPLIFIED_CHINESE;
    private static volatile Map<String, String> english = Collections.emptyMap();
    private static boolean loaded;

    static int mode(Context context) {
        int value = context.getSharedPreferences("study", Context.MODE_PRIVATE).getInt(KEY, 0);
        return value >= 0 && value <= 2 ? value : 0;
    }

    static void save(Context context, int mode) {
        context.getSharedPreferences("study", Context.MODE_PRIVATE).edit().putInt(KEY, Math.max(0, Math.min(2, mode))).apply();
    }

    static Context activityContext(Context base) {
        int mode = mode(base);
        Locale system = Resources.getSystem().getConfiguration().getLocales().get(0);
        applied = resolve(mode, system);
        load(base);
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocale(applied);
        configuration.setLayoutDirection(applied);
        return base.createConfigurationContext(configuration);
    }

    static Locale resolve(int mode, Locale system) {
        return mode == 1 || mode == 0 && "zh".equals(system.getLanguage())
                ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
    }

    private static synchronized void load(Context context) {
        if (loaded) return;
        try (InputStream source = context.getAssets().open("i18n/en.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = source.read(buffer)) != -1) bytes.write(buffer, 0, count);
            JSONObject catalog = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            Map<String, String> values = new HashMap<>();
            for (var keys = catalog.keys(); keys.hasNext();) {
                String key = keys.next();
                values.put(key, catalog.getString(key));
            }
            english = values;
            loaded = true;
        } catch (Exception unavailable) {
            // Keep the original UI text if packaged translations cannot be read.
        }
    }

    static boolean isEnglish() { return "en".equals(applied.getLanguage()); }
    static Locale locale() { return applied; }
    static String code() { return isEnglish() ? "en" : "zh"; }

    static String text(String source) {
        return isEnglish() && source != null ? english.getOrDefault(source, source) : source;
    }

    static String englishText(String source) { return english.getOrDefault(source, source); }
    static String format(String source, Object... values) { return String.format(applied, text(source), values); }

    static String summary(Context context) {
        return switch (mode(context)) {
            case 1 -> "中文（简体中文）";
            case 2 -> "English";
            default -> text("系统");
        };
    }
}
