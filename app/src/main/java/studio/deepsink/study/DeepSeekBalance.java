package studio.deepsink.study;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class DeepSeekBalance {
    private static final String PATH = "/user/balance";
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]{1,15}(?:\\.[0-9]{1,12})?");

    static DeepSeekClient.Request fetch(ProfileStore.Credentials credentials, Consumer<String> onFinished) {
        DeepSeekClient.Request request = new DeepSeekClient.Request();
        new Thread(() -> {
            String label = "";
            try {
                String key = credentials.apiKey();
                if (!key.isEmpty()) label = format(DeepSeekHttp.getJson(url(credentials.endpoint()), key, request));
            } catch (IOException | JSONException | GeneralSecurityException | IllegalArgumentException ignored) {
                // A balance label is available only when the configured service supplies a valid balance.
            }
            if (!request.isCancelled()) onFinished.accept(label);
        }, "deepsink-balance").start();
        return request;
    }

    static URI url(String configured) {
        URI endpoint = DeepSeekClient.completionUrl(configured);
        if ("api.deepseek.com".equalsIgnoreCase(endpoint.getHost()) && (endpoint.getPort() < 0 || endpoint.getPort() == 443)) {
            return URI.create(ProfileStore.DEFAULT_ENDPOINT + PATH);
        }
        return DeepSeekHttp.serviceUrl(configured, PATH);
    }

    static String format(JSONObject response) {
        JSONArray balances = response.optJSONArray("balance_infos");
        if (balances == null) return "";
        String dollars = "";
        for (int i = 0; i < balances.length(); i++) {
            JSONObject balance = balances.optJSONObject(i);
            String currency = ReplySources.field(balance, "currency");
            if (!currency.equals("CNY") && !currency.equals("USD")) continue;
            String total = ReplySources.field(balance, "total_balance");
            if (!DECIMAL.matcher(total).matches()) continue;
            String amount = new BigDecimal(total).setScale(2, RoundingMode.HALF_UP).toPlainString();
            if (currency.equals("CNY")) return AppLanguage.text("余额") + amount + "¥";
            if (dollars.isEmpty()) dollars = AppLanguage.text("余额") + amount + "$";
        }
        return dollars;
    }

    private DeepSeekBalance() {}
}
