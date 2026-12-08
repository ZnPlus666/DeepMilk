package studio.deepsink.study;

import android.content.Context;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** DeepSeek's user metadata marker, generated afresh for each chat request. */
final class LatestReminder {
    static String current(Context context, ProfileStore profile) {
        return format(System.currentTimeMillis(), TimeZone.getDefault(),
                profile.reminderLocation(UserLocation.hasPermission(context)), AppLanguage.locale());
    }

    static String format(long time, TimeZone zone, String location) {
        return format(time, zone, location, Locale.SIMPLIFIED_CHINESE);
    }

    static String format(long time, TimeZone zone, String location, Locale locale) {
        SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        boolean english = "en".equals(locale.getLanguage());
        SimpleDateFormat weekday = new SimpleDateFormat("EEEE", english ? Locale.ENGLISH : Locale.SIMPLIFIED_CHINESE);
        date.setTimeZone(zone);
        weekday.setTimeZone(zone);
        Date now = new Date(time);
        return date.format(now) + "," + weekday.format(now) + "," + cleanLocation(location) + ",App," + (english ? "English" : "中文");
    }

    static String cleanLocation(String value) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}\\u2028\\u2029]", " ").trim();
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }
}
