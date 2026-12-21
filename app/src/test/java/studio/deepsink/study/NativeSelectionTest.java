package studio.deepsink.study;

import org.junit.Test;
import static org.junit.Assert.*;
import static studio.deepsink.study.NativeReplySelection.*;

public class NativeSelectionTest {
    @Test public void wordSelectionMatchesWeb() {
        String input = "甲Word_123🙂中文";
        assertEquals(new Range(1,9), wordAt(input,4));
        assertEquals(new Range(9,11), wordAt(input,10));
        assertEquals(new Range(0,1), wordAt(input,0));
        assertEquals(new Range(11,12), wordAt(input,11));
        assertEquals(new Range(12,13), wordAt(input,input.length()));
    }

    @Test public void handlesMatchWebInMiddleAndAtBothEdges() {
        assertEquals(new Handle(59,30,64,30),place(80,10,30,true,240,180,1));
        assertEquals(new Handle(77,30,80,30),place(80,10,30,false,240,180,1));
        assertEquals(new Handle(-3,30,0,30),place(0,10,30,true,240,180,1));
        assertEquals(new Handle(219,30,224,30),place(240,10,30,false,240,180,1));
    }

    @Test public void bottomFlipsAndDensityScales() {
        assertEquals(new Handle(59,120,64,132),place(80,150,170,true,240,180,1));
        assertEquals(new Handle(118,240,128,264),place(160,300,340,true,480,360,2));
    }
}
