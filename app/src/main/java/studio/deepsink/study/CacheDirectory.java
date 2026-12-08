package studio.deepsink.study;

import java.io.File;
import java.io.IOException;

final class CacheDirectory {
    private CacheDirectory() {}

    static long bytes(File directory) throws IOException {
        File root = directory.getCanonicalFile();
        long total = 0;
        for (File item : children(root)) {
            if (!item.equals(item.getCanonicalFile())) continue;
            total += item.isDirectory() ? bytes(item) : item.length();
        }
        return total;
    }

    static boolean clear(File directory) throws IOException {
        File root = directory.getCanonicalFile();
        boolean complete = true;
        for (File item : children(root)) {
            if (item.equals(item.getCanonicalFile()) && item.isDirectory() && !clear(item)) complete = false;
            if (!item.delete() && item.exists()) complete = false;
        }
        return complete;
    }

    private static File[] children(File directory) throws IOException {
        File[] files = directory.listFiles();
        if (files != null) return files;
        if (!directory.exists()) return new File[0];
        throw new IOException("Could not read cache directory");
    }
}
