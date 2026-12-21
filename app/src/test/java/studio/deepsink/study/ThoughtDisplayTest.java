package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;

public class ThoughtDisplayTest {
    @Test public void defaultAndSavedSelections() {
        assertEquals(ThoughtDisplay.AUTO, ThoughtDisplay.fromName(null));
        assertEquals(ThoughtDisplay.AUTO, ThoughtDisplay.fromName("unknown"));
        for (var mode : ThoughtDisplay.values()) assertSame(mode, ThoughtDisplay.fromName(mode.name()));
        assertArrayEquals(new String[]{"自动折叠","始终折叠","始终展开"},
                java.util.Arrays.stream(ThoughtDisplay.values()).map(mode -> mode.label).toArray(String[]::new));
    }

    @Test public void automaticCollapsesOnceAtFirstAnswer() {
        var mode = ThoughtDisplay.AUTO;
        assertTrue(mode.initiallyExpanded(true,false));
        assertFalse(mode.initiallyExpanded(true,true));
        assertFalse(mode.collapseOnAnswer(false,false));
        assertTrue(mode.collapseOnAnswer(true,false));
        assertFalse(mode.collapseOnAnswer(true,true));
    }

    @Test public void collapsedCoversInterruptedAndRestoredReasoning() {
        var mode = ThoughtDisplay.COLLAPSED;
        assertFalse(mode.initiallyExpanded(true,false));
        assertFalse(mode.initiallyExpanded(true,true));
        assertFalse(mode.collapseOnAnswer(true,false));
    }

    @Test public void expandedSurvivesTheFirstAnswerAndHistoryReload() {
        var mode = ThoughtDisplay.EXPANDED;
        assertTrue(mode.initiallyExpanded(true,false));
        assertTrue(mode.initiallyExpanded(true,true));
        assertFalse(mode.collapseOnAnswer(true,false));
        assertFalse(mode.collapseOnAnswer(true,true));
    }

    @Test public void neverHideSearchOnlyRows() {
        for (var mode : ThoughtDisplay.values()) {
            assertTrue(mode.initiallyExpanded(false,false));
            assertTrue(mode.initiallyExpanded(false,true));
        }
    }
}
