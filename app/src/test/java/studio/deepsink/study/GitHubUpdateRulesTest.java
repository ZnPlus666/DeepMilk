package studio.deepsink.study;
import org.junit.Test;
public final class GitHubUpdateRulesTest {
    @Test public void releaseSelectionAndCancellation() throws Exception { GitHubUpdateCheck.main(new String[0]); }
    @Test public void updateScheduling() { GitHubUpdateStateCheck.main(new String[0]); }
}
