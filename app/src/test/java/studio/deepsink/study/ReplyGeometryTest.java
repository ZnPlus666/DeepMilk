package studio.deepsink.study;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class ReplyGeometryTest {
    @Test public void sizesForProseThoughtsAndHeadings() {
        int[] sizes = {16,24,22,20,18,16,16};
        int[] heights = {26,34,32,30,28,28,28};
        for (int level=0; level<sizes.length; level++) {
            assertEquals(sizes[level],NativeReplyText.fontSize(false,level));
            assertEquals(heights[level],NativeReplyText.lineHeight(false,level));
            assertEquals(14,NativeReplyText.fontSize(true,level));
            assertEquals(24,NativeReplyText.lineHeight(true,level));
        }
    }

    // JPEG header with APP0 and a baseline frame. Pixel data is never needed for layout.
    private static byte[] jpeg(int width, int height) {
        byte[] header = {
            -1,-40, -1,-32,0,16,74,70,73,70,0,1,1,0,0,1,0,1,0,0,
            -1,-64,0,17,8,(byte)(height>>8),(byte)height,(byte)(width>>8),(byte)width,
            3,1,34,0,2,17,1,3,17,1, -1,-38
        };
        return Arrays.copyOf(header,2048);
    }

    @Test public void singlePhotoReservesItsFinalHeightFromTheFirstLayout() {
        for (int[] pair : new int[][]{{360,640},{640,360},{400,400},{100,600},{520,317}}) {
            int w=pair[0], h=pair[1];
            byte[] bytes=jpeg(w,h);
            String encoded=java.util.Base64.getEncoder().encodeToString(bytes);
            byte[] prefix=java.util.Base64.getDecoder().decode(encoded.substring(0,Math.min(2048,encoded.length())));
            assertEquals(SentPhotoSize.fit(w,h),SentPhotoSize.jpegHeader(prefix));
        }
        assertEquals(new SentPhotoSize(124,220),SentPhotoSize.fit(360,640));
        assertEquals(new SentPhotoSize(229,129),SentPhotoSize.fit(640,360));
        assertEquals(new SentPhotoSize(220,220),SentPhotoSize.fit(400,400));
        assertEquals(new SentPhotoSize(74,74),SentPhotoSize.TILE);
    }

    @Test public void partialAndMalformedHeadersCanUseAsyncFallback() {
        byte[] original=jpeg(600,320);
        for (int i=0; i<64; i++) {
            var size=SentPhotoSize.jpegHeader(Arrays.copyOf(original,i));
            if (size!=null) assertEquals(SentPhotoSize.fit(600,320),size);
        }
        assertNull(SentPhotoSize.jpegHeader(new byte[]{-1,-40,-1,-32,0,0}));
        assertNull(SentPhotoSize.jpegHeader(new byte[]{-1,-40,-1,-32,-1,-1}));
        assertNull(SentPhotoSize.jpegHeader(new byte[]{-1,-40,-1,-1}));
        assertNull(SentPhotoSize.jpegHeader(new byte[]{1,2,3,4}));
    }
}
