package studio.deepsink.study;
import java.util.zip.*;
import java.io.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class HistoryBudgetTest {
    @Test public void messageOffsetsIgnoreQuotedBracketsAndNestedBranches() throws Exception {
        String first = "{\"text\":\"中文🥛\\\"[]{}" + "a".repeat(80000) + "\",\"branches\":[null,{\"following\":[{\"text\":\"x\"}]}]}";
        String second = "{\"text\":\"second\"}";
        String prefix = "{\"title\":\"[{}]\",\"contextCompaction\":{\"summary\":\"中\"},\"messages\":";
        byte[] data = (prefix+"["+first+","+second+"]}").getBytes("UTF-8");
        var result = new java.util.ArrayList<String>();
        HistoryPages.scan(new ByteArrayInputStream(data),(i,at,n)-> {
            if (i==0) {
                assertEquals(data.length,at);
                assertEquals(prefix,new String(data,0,(int)n,"UTF-8"));
            } else result.add(new String(data,(int)at,(int)n,"UTF-8"));
        });
        assertEquals(java.util.List.of(first,second),result);
        assertThrows(IOException.class,()->HistoryPages.scan(
                new ByteArrayInputStream(data,0,data.length-2),(i,at,n)->{}));
    }

    @Test public void deepBranchSnapshotDoesNotRecurse() {
        var chat=new ChatStore.Session("deep");
        var msg=new ChatStore.Message(true,"q");
        chat.messages.add(msg);
        for (int i=0;i<1500;i++) {
            var next=new ChatStore.Message(true,Integer.toString(i));
            msg.branches.add(new ChatStore.UserBranch("alt",1,java.util.List.of(),java.util.List.of(next)));
            msg=next;
        }
        var copy=chat.snapshotForWrite().messages.get(0);
        for (int i=0;i<1500;i++) copy=copy.branches.get(0).following().get(0);
        assertEquals("1499",copy.text);
    }

    @Test public void spaceScalesAndLeavesReserve() {
        long m=HistoryBudget.MIB;
        assertEquals(0,HistoryBudget.usable(50*m));
        assertEquals(960*m,HistoryBudget.usable(1024*m));
        assertTrue(HistoryBudget.usable(5000*m)>4096*m);
        assertEquals(65534,HistoryBudget.ENTRIES);
        assertEquals(4294967294L,HistoryBudget.ZIP32);
    }
    @Test public void ordinaryZipAndTruncatedDirectory() throws Exception {
        File f=File.createTempFile("history",".zip");
        try {
            try (var out=new ZipOutputStream(new FileOutputStream(f))) {
                out.putNextEntry(new ZipEntry("manifest.json"));
                out.write(1);
            }
            HistoryBudget.checkZip(f);
            try (var file=new RandomAccessFile(f,"rw")) { file.setLength(f.length()-1); }
            assertThrows(IOException.class,()->HistoryBudget.checkZip(f));
        } finally { f.delete(); }
    }
    @Test public void largeEntryCountAndReservedMarker() throws Exception {
        File f=File.createTempFile("history",".zip");
        try {
            try(var out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(f)))) {
                for(int i=0;i<24001;i++) out.putNextEntry(new ZipEntry("s"+i));
            }
            HistoryBudget.checkZip(f);
            try(var file=new RandomAccessFile(f,"rw")) {
                file.seek(file.length()-14);
                file.writeInt(-1);
            }
            assertThrows(HistoryArchive.ArchiveTooLarge.class,()->HistoryBudget.checkZip(f));
        } finally { f.delete(); }
    }
}
