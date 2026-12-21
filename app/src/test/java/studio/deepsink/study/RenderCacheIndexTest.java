package studio.deepsink.study;

import java.io.File;
import java.io.FileOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class RenderCacheIndexTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File write(String name, int bytes) throws Exception {
        File file = new File(temp.getRoot(),name);
        try (var out = new FileOutputStream(file)) { out.write(new byte[bytes]); }
        return file;
    }

    @Test public void respectsLastReadAndNeverPrunesUnrelatedFiles() throws Exception {
        var index = new RenderCacheIndex(2,20);
        File other = write("other.txt",100);
        File first = write("first.json",6);
        index.written(first);
        File second = write("second.json",6);
        index.written(second);
        index.touched(first);
        index.written(write("third.json",6));
        assertTrue(first.exists());
        assertFalse(second.exists());
        assertTrue(other.exists());
    }

    @Test public void overwritesAndCacheClearRespectByteLimit() throws Exception {
        var index = new RenderCacheIndex(10,10);
        File a = write("a.json",8);
        index.written(a);
        index.written(write("a.json",3));
        File b = write("b.json",7);
        index.written(b);
        assertTrue(a.exists());
        index.written(write("b.json",8));
        assertFalse(a.exists());
        assertTrue(b.delete());
        index.reset();
        File c = write("c.json",7);
        index.written(write("d.json",6));
        assertFalse(c.exists());
    }
}
