package studio.deepsink.study;

import android.content.SharedPreferences;

enum Personalization {
    DEFAULT(0, "默认"),
    DEEP_MILK(2, "DeepMilk");

    private static final String KEY = "personalization";
    private final int storedId;
    final String label;

    Personalization(int storedId, String label) {
        this.storedId = storedId;
        this.label = label;
    }

    static Personalization read(SharedPreferences preferences) {
        return switch (preferences.getInt(KEY, DEFAULT.storedId)) {
            case 2 -> DEEP_MILK;
            default -> DEFAULT;
        };
    }

    void save(SharedPreferences preferences) {
        preferences.edit().putInt(KEY, storedId).apply();
    }
}
