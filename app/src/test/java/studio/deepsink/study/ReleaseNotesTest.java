package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ReleaseNotesTest {
    @Test public void releaseTemplateKeepsOnlyUpdateItems() {
        String body = "DeepMilk v1.2.1\r\n\r\n- 修复兼容性问题\r\n- 完善检查更新\r\n\r\n完整源码已开源\r\n版本：v1.2.1\r\n版本代码：25\r\n发布日期：2026.12.08";
        assertEquals("- 修复兼容性问题\n- 完善检查更新", GitHubReleaseFeed.updateNotes(body));
    }

    @Test public void examplesNestedListsAndMetadataAreExcluded() {
        String body = "# 更新\n- 第一个条目  \n- \n  - 嵌套内容\n* 其他格式\n1. 编号列表\n- 版本：v1.2.1\n- Version Code: 25\n- Release date: 2026.12.08\n\u0060\u0060\u0060md\n- 代码示例\n\u0060\u0060\u0060\n~~~text\n- 另一个示例\n~~~\n- 第二个条目";
        assertEquals("- 第一个条目\n- 第二个条目", GitHubReleaseFeed.updateNotes(body));
    }

    @Test public void emptyAndUnfinishedNotesAreSafe() {
        assertEquals("", GitHubReleaseFeed.updateNotes(null));
        assertEquals("", GitHubReleaseFeed.updateNotes("DeepMilk\n版本：v1.2.1\n- "));
        assertEquals("- 有效条目", GitHubReleaseFeed.updateNotes("- 有效条目\n~~~md\n- 未结束示例"));
    }

    @Test public void displayLimitAppliesAfterFiltering() {
        assertEquals("- 有效条目", GitHubReleaseFeed.updateNotes("标题".repeat(4000) + "\n- 有效条目"));
        String notes = GitHubReleaseFeed.updateNotes("- " + "x".repeat(7000) + "\n版本：v1.2.1");
        assertEquals(6001, notes.length());
        assertTrue(notes.startsWith("- "));
        assertTrue(notes.endsWith("…"));
    }
}
