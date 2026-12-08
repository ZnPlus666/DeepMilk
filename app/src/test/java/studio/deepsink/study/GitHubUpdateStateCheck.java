package studio.deepsink.study;

public final class GitHubUpdateStateCheck {
    private static int checks;
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        GitHubUpdateState state = new GitHubUpdateState();
        check(!state.available() && !state.promptRequested(), "initially no dot and no requested popup");
        check(state.begin(false, 0), "opening Settings starts a background check");
        check(!state.promptRequested(), "background checks stay silent");
        check(!state.begin(false, 1000), "reopening Settings does not duplicate a running check");
        check(!state.begin(true, 1500), "manual click joins running background check");
        check(state.promptRequested(), "joined check requests manual completion feedback");
        check(!state.begin(true, 1600), "repeated clicks do not start extra requests");
        check(state.finish(true), "manual joined result may show the update dialog");
        check(state.available() && !state.promptRequested(), "successful result retains dot and clears pending prompt");
        check(!state.begin(false, 299999), "background request throttled before five minutes");
        check(state.begin(false, 300000), "background request allowed at five minutes");
        check(!state.finish(true), "background result never requests a popup");
        check(state.available(), "background result retains new-version dot");
        check(state.begin(true, 300001), "manual check bypasses five-minute throttle");
        check(state.finish(null), "manual network failure still requests feedback");
        check(state.available(), "network error preserves previously known dot");
        check(!state.begin(false, 300002), "failed manual attempt also throttles automatic retries");
        check(state.begin(true, 300003), "manual retry remains available after failure");
        check(state.finish(false), "manual no-update result requests feedback");
        check(!state.available(), "successful no-update result removes dot");
        check(state.begin(false, 600003), "automatic checks resume after interval");
        check(!state.finish(null), "automatic failure stays silent");
        check(!state.available(), "automatic failure does not create a false dot");

        GitHubUpdateState slow = new GitHubUpdateState();
        check(slow.begin(false, 0), "slow request starts");
        check(!slow.begin(false, 300000), "still coalesces requests even after throttle interval");
        check(!slow.finish(false), "unjoined background completion stays silent");
        check(slow.begin(false, 300001), "next request starts after slow request completes");
        check(!slow.finish(false), "new background completion remains silent");
        System.out.println("PASS: " + checks + " GitHub update scheduling checks");
    }
}
