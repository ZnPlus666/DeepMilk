package studio.deepsink.study;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ThumbnailUtils;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class ProfileStore {
    static final String DEFAULT_NAME = "奶家人";
    static final String DEFAULT_ENDPOINT = "https://api.deepseek.com";
    static final String SESSION_PROMPT_ENABLED = "callSessionPromptEnabled";
    static final String SEND_REMINDER = "callSendReminder";
    static final String SESSION_MEMORY_ENABLED = "callSessionMemoryEnabled";
    private static final String GLOBAL_PROMPT = "callGlobalPrompt";
    private static final String KEY_ALIAS = "deepsink.api-key";
    private final SharedPreferences preferences;
    private Bitmap avatar;

    ProfileStore(SharedPreferences preferences) {
        this.preferences = preferences;
        AdvancedApi.initialize(preferences);
        try {
            byte[] stored = Base64.decode(preferences.getString("profileAvatar", ""), Base64.DEFAULT);
            if (stored.length > 0) avatar = BitmapFactory.decodeByteArray(stored, 0, stored.length);
        } catch (IllegalArgumentException ignored) {
            // A corrupt saved image falls back to the default avatar.
        }
    }

    String name() {
        String saved = value("profileName", "");
        return saved.isEmpty() || saved.equals("学习账号") ? defaultName() : saved;
    }
    String defaultName() { return DEFAULT_NAME; }
    Personalization personalization() { return Personalization.read(preferences); }
    String endpoint() { return value("apiEndpoint", DEFAULT_ENDPOINT); }
    boolean hasKey() { return !value("encryptedApiKey", "").isEmpty(); }
    String globalPrompt() { return value(GLOBAL_PROMPT, "").trim(); }
    void saveGlobalPrompt(String prompt) { preferences.edit().putString(GLOBAL_PROMPT, prompt.trim()).apply(); }
    Bitmap avatar() { return avatar; }

    enum LocationMode {
        OFF("关"), AUTO("自动获取"), CUSTOM("自定义");
        final String label;
        LocationMode(String label) { this.label = label; }
    }

    LocationMode locationMode() {
        int saved = preferences.getInt("profileLocationMode", 0);
        return saved >= 0 && saved < LocationMode.values().length ? LocationMode.values()[saved] : LocationMode.OFF;
    }
    void saveLocationMode(LocationMode mode) { preferences.edit().putInt("profileLocationMode", mode.ordinal()).apply(); }
    String customLocation() { return value("profileCustomLocation", ""); }
    void saveCustomLocation(String location) {
        preferences.edit().putString("profileCustomLocation", LatestReminder.cleanLocation(location))
                .putInt("profileLocationMode", LocationMode.CUSTOM.ordinal()).apply();
    }
    String automaticLocation() {
        long age = System.currentTimeMillis() - preferences.getLong("profileAutomaticLocationTime", 0);
        return age >= 0 && age < 30 * 60_000L ? value("profileAutomaticLocation", "") : "";
    }
    void saveAutomaticLocation(String location) {
        preferences.edit().putString("profileAutomaticLocation", LatestReminder.cleanLocation(location))
                .putLong("profileAutomaticLocationTime", System.currentTimeMillis()).apply();
    }
    void clearAutomaticLocation() {
        preferences.edit().remove("profileAutomaticLocation").remove("profileAutomaticLocationTime").apply();
    }
    String reminderLocation(boolean permitted) {
        return switch (locationMode()) {
            case OFF -> "";
            case CUSTOM -> customLocation();
            case AUTO -> permitted ? automaticLocation() : "";
        };
    }
    String locationSummary() {
        String location = locationMode() == LocationMode.CUSTOM ? customLocation() : automaticLocation();
        return AppLanguage.text(locationMode().label) + (locationMode() == LocationMode.OFF || location.isEmpty() ? "" : " · " + location);
    }

    Credentials credentials() { return credentials(preferences); }

    static Credentials credentials(SharedPreferences prefs) {
        return new Credentials(prefs.getString("apiEndpoint", DEFAULT_ENDPOINT), prefs.getString("encryptedApiKey", ""));
    }

    static final class Credentials {
        private final String endpoint;
        private final String sealed;

        Credentials(String endpoint, String sealed) {
            this.endpoint = endpoint;
            this.sealed = sealed;
        }

        String endpoint() { return endpoint; }
        String apiKey() throws GeneralSecurityException, IOException { return decryptKey(sealed); }

        boolean sameAccount(Credentials other) {
            return other != null && endpoint.equals(other.endpoint) && sealed.equals(other.sealed);
        }
    }

    private static String decryptKey(String sealed) throws GeneralSecurityException, IOException {
        if (sealed.isEmpty()) return "";
        int separator = sealed.indexOf('.');
        if (separator < 1) throw new GeneralSecurityException("Invalid saved credential");
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv = Base64.decode(sealed.substring(0, separator), Base64.DEFAULT);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] encrypted = Base64.decode(sealed.substring(separator + 1), Base64.DEFAULT);
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | java.security.ProviderException invalid) {
            throw new GeneralSecurityException("Invalid saved credential", invalid);
        }
    }

    private String value(String key, String fallback) {
        return preferences.getString(key, fallback);
    }

    void saveName(String name) {
        if (name.isEmpty()) preferences.edit().remove("profileName").apply();
        else preferences.edit().putString("profileName", name).apply();
    }

    void saveAvatar(Bitmap bitmap) {
        if (bitmap == null) {
            avatar = null;
            preferences.edit().remove("profileAvatar").apply();
            return;
        }
        avatar = ThumbnailUtils.extractThumbnail(bitmap, 128, 128);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        avatar.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        preferences.edit().putString("profileAvatar", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)).apply();
    }

    boolean saveKey(String value) {
        if (value.isEmpty()) {
            preferences.edit().remove("encryptedApiKey").apply();
            return true;
        }
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
            if (key == null) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build());
                key = generator.generateKey();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            String sealed = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "."
                    + Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            preferences.edit().putString("encryptedApiKey", sealed).apply();
            return true;
        } catch (GeneralSecurityException | IOException | java.security.ProviderException unavailable) {
            return false;
        }
    }
}
