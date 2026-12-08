package studio.deepsink.study;

/** Coalesces manual/background checks and retains the availability dot for this activity. */
final class GitHubUpdateState {
    private static final long BACKGROUND_INTERVAL_MS = 5 * 60_000L;
    private long lastCheck = -1;
    private boolean checking, promptRequested, available;

    boolean begin(boolean manual, long now) {
        if (manual) promptRequested = true;
        else if (lastCheck >= 0 && now - lastCheck < BACKGROUND_INTERVAL_MS) return false;
        if (checking) return false;
        checking = true;
        lastCheck = now;
        return true;
    }

    boolean promptRequested() { return promptRequested; }
    boolean available() { return available; }

    boolean finish(Boolean foundUpdate) {
        checking = false;
        if (foundUpdate != null) available = foundUpdate;
        boolean prompt = promptRequested;
        promptRequested = false;
        return prompt;
    }
}
