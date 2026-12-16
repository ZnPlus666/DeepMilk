package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;

public class UsageSheetDragTest {
    private final UsageSheetDrag drag = new UsageSheetDrag(8,700);

    @Test public void followsFingerOneToOneAfterTouchSlop() {
        drag.begin(60,100,0,false);
        assertEquals(0,drag.move(60,107,0),0);
        assertFalse(drag.dragging);
        assertEquals(35,drag.move(60,143,0),0);
        assertEquals(95,drag.move(60,203,0),0);
        assertEquals(0,drag.move(60,70,0),0);
        assertEquals(10,drag.move(60,80,0),0);
    }

    @Test public void scrollHandsOffWithinSameGesture() {
        drag.begin(40,200,0,false);
        drag.move(40,230,90);
        drag.move(40,300,60);
        drag.move(40,365,0);
        assertFalse(drag.dragging);
        assertEquals(12,drag.move(40,380,0),0);
        assertTrue(drag.dragging);
    }

    @Test public void handleCanCloseEvenWhenContentScrolled() {
        drag.begin(20,20,0,true);
        float offset = drag.move(20,208,90);
        assertEquals(180,offset,0);
        assertTrue(drag.shouldClose(offset,600,0));
        assertFalse(drag.shouldClose(offset,600,-900));
    }

    @Test public void velocityAndDistanceDecideRelease() {
        drag.begin(10,20,0,false);
        float offset = drag.move(10,50,0);
        assertFalse(drag.shouldClose(offset,600,120));
        assertTrue(drag.shouldClose(offset,600,1000));
        assertFalse(drag.shouldClose(0,600,1000));
    }

    @Test public void ignoreHorizontalAndUpwardMotion() {
        drag.begin(10,70,0,false);
        drag.move(30,72,0);
        drag.move(30,350,0);
        assertFalse(drag.dragging);
        drag.begin(10,70,0,false);
        drag.move(10,15,0);
        assertFalse(drag.dragging);
    }

    @Test public void newFingerAndInterruptedReturnHaveNoJump() {
        drag.begin(10,10,55,false);
        assertEquals(65,drag.move(10,28,0),0);
        drag.rebase(90,180,65);
        assertEquals(66,drag.move(90,181,0),0);
    }
}
