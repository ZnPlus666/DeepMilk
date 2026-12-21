package studio.deepsink.study;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;

// Owned by ReplyRenderCache's serial disk executor. No message bodies are retained.
final class RenderCacheIndex {
    private record Existing(File file, long modified) {}
    private final LinkedHashMap<File,Long> sizes = new LinkedHashMap<>(32, .75f, true);
    private final int countLimit;
    private final long byteLimit;
    private long bytes;
    private boolean ready;

    RenderCacheIndex(int countLimit, long byteLimit) {
        this.countLimit = countLimit;
        this.byteLimit = byteLimit;
    }

    void reset() {
        sizes.clear();
        bytes = 0;
        ready = false;
    }

    void touched(File file) { sizes.get(file); }

    private void track(File file, long size) {
        Long old = sizes.put(file,size);
        bytes += size - (old == null ? 0 : old);
    }

    void written(File file) {
        if (!ready) {
            File[] files = file.getParentFile().listFiles((dir,name) -> name.endsWith(".json"));
            if (files == null) return;
            var existing = new ArrayList<Existing>(files.length);
            for (File item : files) existing.add(new Existing(item,item.lastModified()));
            existing.sort(Comparator.comparingLong(Existing::modified));
            for (Existing item : existing) track(item.file(),item.file().length());
            ready = true;
        }
        track(file,file.length());
        var iterator = sizes.entrySet().iterator();
        while ((sizes.size() > countLimit || bytes > byteLimit) && iterator.hasNext()) {
            var oldest = iterator.next();
            File victim = oldest.getKey();
            if (victim.delete() || !victim.exists()) {
                bytes -= oldest.getValue();
                iterator.remove();
            }
        }
    }
}
