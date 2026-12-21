package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReplyScrollGestureTest {
    private final ReplyScrollGesture gesture = new ReplyScrollGesture(8);

    @Test public void verticalSwipesAndDiagonalsGoToChatInBothDirections() {
        for (int sign : new int[] {-1,1}) {
            assertFalse(gesture.down(100,100,true,false,false));
            assertTrue(gesture.deferToChild(105,105));
            assertFalse(gesture.deferToChild(111,100+sign*10));
            assertFalse(gesture.deferToChild(148,100+sign*16));
        }
    }

    @Test public void sidewaysDragsStayInTheTableUntilClearlyVertical() {
        assertFalse(gesture.down(20,70,true,false,false));
        assertTrue(gesture.deferToChild(36,74));
        assertTrue(gesture.deferToChild(38,88));
        assertFalse(gesture.deferToChild(38,110));
        assertFalse(gesture.decidingTableDrag());
        assertFalse(gesture.deferToChild(110,110));
    }

    @Test public void downOnTableCanStopFling() {
        assertTrue(gesture.down(40,12,true,false,true));
        assertFalse(gesture.deferToChild(40,30));
        assertFalse(gesture.decidingTableDrag());
    }

    @Test public void handlesAndOrdinaryTextKeepTheirOriginalRoutes() {
        assertFalse(gesture.down(20,70,true,true,true));
        assertTrue(gesture.deferToChild(20,200));
        assertFalse(gesture.decidingTableDrag());
        assertFalse(gesture.down(20,70,false,false,false));
        assertFalse(gesture.deferToChild(20,71));
    }

    @Test public void smallMotionDoesNotScrollTheTableAndCancelResetsIt() {
        assertFalse(ReplyScrollGesture.horizontalIntent(8,0,8));
        assertFalse(ReplyScrollGesture.horizontalIntent(-10,8,8));
        assertTrue(ReplyScrollGesture.horizontalIntent(-20,8,8));
        gesture.down(10,50,true,false,false);
        assertTrue(gesture.deferToChild(4,50));
        assertTrue(gesture.decidingTableDrag());
        gesture.clear();
        assertFalse(gesture.decidingTableDrag());
        assertFalse(gesture.deferToChild(1,50));
    }
}
