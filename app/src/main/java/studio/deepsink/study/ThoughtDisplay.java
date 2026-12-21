package studio.deepsink.study;

import android.content.SharedPreferences;

/** A display preference only. Never changes what reasoning is requested or saved. */
enum ThoughtDisplay {
    AUTO("自动折叠"),
    COLLAPSED("始终折叠"),
    EXPANDED("始终展开");

    private static final String KEY = "thoughtDisplayMode";
    final String label;

    ThoughtDisplay(String label) { this.label = label; }

    static ThoughtDisplay fromName(String name) {
        for (ThoughtDisplay mode : values()) if (mode.name().equals(name)) return mode;
        return AUTO;
    }

    static ThoughtDisplay read(SharedPreferences preferences) {
        return fromName(preferences.getString(KEY, null));
    }

    void save(SharedPreferences preferences) {
        preferences.edit().putString(KEY, name()).apply();
    }

    boolean initiallyExpanded(boolean thinking, boolean hasAnswer) {
        // Tool-only traces have no disclosure arrow, so they must stay visible.
        return !thinking || this == EXPANDED || (this == AUTO && !hasAnswer);
    }

    boolean collapseOnAnswer(boolean hasAnswer, boolean alreadyStarted) {
        return this == AUTO && hasAnswer && !alreadyStarted;
    }
}
