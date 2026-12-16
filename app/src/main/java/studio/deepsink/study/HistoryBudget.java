package studio.deepsink.study;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

// ZIP32 reserves all-one size, offset and count fields for ZIP64.
final class HistoryBudget {
    static final long ZIP32 = 0xffff_fffeL;
    static final int ENTRIES = 0xfffe;
    static final long MIB = 1L << 20;
    static final class Space extends IOException {}
    static long usable(long free) {
        long reserve = Math.max(64*MIB, Math.min(512*MIB, free / 20));
        return Math.max(0, free - reserve);
    }
    static long available(File dir) throws Space {
        long n = usable(dir.getUsableSpace());
        if (n == 0) throw new Space();
        return n;
    }
    static void require(File dir, long bytes) throws Space {
        if (bytes > available(dir)) throw new Space();
    }
    static OutputStream guard(File dir, OutputStream out) {
        return new FilterOutputStream(out) {
            long left;
            private void reserve(int n) throws IOException {
                if (n > left) {
                    left = Math.min(4*MIB, available(dir));
                    if (n > left) require(dir,n);
                }
                left -= n;
            }
            @Override public void write(int b) throws IOException { reserve(1); out.write(b); }
            @Override public void write(byte[] b,int off,int len) throws IOException {
                reserve(len);
                out.write(b,off,len);
            }
        };
    }
    static void checkZip(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file,"r")) {
            long size = in.length();
            if (size > ZIP32) throw new HistoryArchive.ArchiveTooLarge();
            int n = (int)Math.min(size,65557);
            ByteBuffer tail = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
            in.seek(size-n);
            in.readFully(tail.array());
            for (int i=n-22;i>=0;i--) {
                if (tail.getInt(i)!=0x06054b50 || i+22+(tail.getShort(i+20)&65535)!=n) continue;
                if ((tail.getShort(i+10)&65535)>ENTRIES || tail.getInt(i+12)==-1 || tail.getInt(i+16)==-1)
                    throw new HistoryArchive.ArchiveTooLarge();
                long end=(tail.getInt(i+16)&0xffff_ffffL)+(tail.getInt(i+12)&0xffff_ffffL);
                if (tail.getInt(i+4)!=0 || tail.getShort(i+8)!=tail.getShort(i+10) || end!=size-n+i)
                    throw new IOException("Invalid central directory");
                return;
            }
            throw new IOException("Missing directory");
        }
    }
    private HistoryBudget() {}
}
