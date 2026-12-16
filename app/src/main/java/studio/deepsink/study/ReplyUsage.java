package studio.deepsink.study;

import java.math.BigDecimal;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONObject;
import org.json.JSONException;

// One immutable chat completion. Rates are hundredths of a yuan per million
// tokens, so all line items and their sum are exact multiples of 10^-8 yuan.
record ReplyUsage(int input, int hit, int output, int hitRate, int missRate, int outputRate,
                  boolean peak, int context) {
    static int count(JSONObject data, String key) {
        if (data == null || !(data.opt(key) instanceof Number n)) return -1;
        double v = n.doubleValue();
        return v >= 0 && v <= Integer.MAX_VALUE && v == (int)v ? (int)v : -1;
    }

    static ReplyUsage parse(JSONObject packet, boolean official, String model, long time) {
        JSONObject u = packet.optJSONObject("usage");
        if (u == null) return null;
        int in = count(u,"prompt_tokens"), out = count(u,"completion_tokens");
        if (in < 0) in = count(u,"input_tokens");
        if (out < 0) out = count(u,"output_tokens");
        int hit = count(u,"prompt_cache_hit_tokens"), miss = count(u,"prompt_cache_miss_tokens");
        if (hit < 0) hit = count(u.optJSONObject("prompt_tokens_details"),"cached_tokens");
        if (hit < 0) hit = count(u.optJSONObject("input_tokens_details"),"cached_tokens");
        if (in < 0 && hit >= 0 && miss >= 0 && hit <= Integer.MAX_VALUE - miss) in = hit + miss;
        if (in < 0 && out < 0) return null;
        if (hit < 0 && miss >= 0 && miss <= in) hit = in - miss;
        if (hit > in || (miss >= 0 && hit >= 0 && in - hit != miss)) hit = -1;
        boolean flash = model.equals("deepseek-flash") || model.equals("deepseek-v4-flash")
                || model.equals("deepseek-v4-flash-vision-exp") || model.equals("deepseek-v4.1-flash-1214");
        boolean pro = model.equals("deepseek-v4-pro") || model.equals("deepseek-v4-pro-0813");
        if (!official || (!flash && !pro)) return new ReplyUsage(in,hit,out,0,0,0,false,0);
        boolean peak = peak(time);
        int k = peak ? 2 : 1;
        return new ReplyUsage(in,hit,out,(flash ? 2:15)*k,(flash ? 100:450)*k,
                (flash ? 400:1350)*k,peak,1_000_000);
    }

    static boolean peak(long time) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"), Locale.US);
        c.setTimeInMillis(time);
        int day = c.get(Calendar.DAY_OF_WEEK), year = c.get(Calendar.YEAR);
        int date = (c.get(Calendar.MONTH)+1)*100 + c.get(Calendar.DAY_OF_MONTH);
        if (day == Calendar.SUNDAY || day == Calendar.SATURDAY || date == 101
                || date >= 1001 && date <= 1007) return false;
        if (year == 2026 && (date <= 103 || date >= 215 && date <= 223 || date >= 404 && date <= 406
                || date >= 501 && date <= 505 || date >= 619 && date <= 621 || date >= 925 && date <= 927)) return false;
        if (year == 2027 && (date <= 103 || date >= 205 && date <= 213 || date >= 403 && date <= 405
                || date >= 501 && date <= 505 || date == 609 || date == 915)) return false;
        int hour = c.get(Calendar.HOUR_OF_DAY);
        return hour >= 9 && hour < 12 || hour >= 14 && hour < 18;
    }

    int miss() { return hit < 0 ? -1 : input-hit; }
    long total() {
        return hitRate <= 0 || hit < 0 || output < 0 ? -1 :
                (long)hit*hitRate + (long)miss()*missRate + (long)output*outputRate;
    }
    int percent() {
        return context <= 0 || input < 0 || output < 0 ? -1 :
                (int)Math.min(100,Math.round(((long)input + output)*100.0/context));
    }
    static String decimal(long n, int scale) {
        return n < 0 ? "—" : BigDecimal.valueOf(n,scale).stripTrailingZeros().toPlainString();
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("in",input).put("hit",hit).put("out",output).put("h",hitRate)
                .put("m",missRate).put("o",outputRate).put("peak",peak).put("context",context);
    }
    static ReplyUsage read(JSONObject obj) {
        if (obj == null) return null;
        int in = count(obj,"in"), hit = count(obj,"hit"), out = count(obj,"out");
        if (in < 0 && out < 0 || hit > in) return null;
        return new ReplyUsage(in,hit,out,obj.optInt("h"),obj.optInt("m"),obj.optInt("o"),
                obj.optBoolean("peak"),obj.optInt("context"));
    }
}
