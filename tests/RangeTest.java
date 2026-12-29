package app.local.yandexmusicbld;

import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;

final class RangeTest {
    static void expect(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        byte[] reference=new byte[RangeFile.BLOCK*11+529];
        new Random(247).nextBytes(reference);
        Path dir=Files.createTempDirectory("bld-cache-");
        File target=dir.resolve("full").toFile(),working=dir.resolve("temp").toFile();
        AtomicInteger opens=new AtomicInteger();
        RangeFile.Source valid=pos->{
            opens.incrementAndGet();
            return new ByteArrayInputStream(reference,(int)pos,reference.length-(int)pos);
        };
        byte[] result=new byte[reference.length];Arrays.fill(result,(byte)88);
        try(RangeFile reader=new RangeFile(working,target,reference.length,valid)){
            expect(reader.readAt(reference.length-2,result,1,6)==2);
            expect(result[1]==reference[reference.length-2]);
            expect(reader.readAt(reference.length,result,0,9)==-1);
            expect(reader.readAt(0,result,0,0)==0);
            expect(!target.exists());
            int at=0;
            while(at<reference.length){
                int n=reader.readAt(at,result,at,Math.min(4901,reference.length-at));
                expect(n>0);at+=n;
            }
            expect(Arrays.equals(result,reference));expect(reader.published());
            expect(opens.get()==2);
            for(int i=1;i<200;i++){
                int pos=(i*37691)%reference.length;
                int n=reader.readAt(pos,result,0,6481);
                for(int off=0;off<n;off++)expect(result[off]==reference[pos+off]);
            }
            expect(opens.get()==2);
        }
        expect(Arrays.equals(Files.readAllBytes(target.toPath()),reference));target.delete();
        try(RangeFile broken=new RangeFile(working,target,reference.length,p->new ByteArrayInputStream(new byte[11]))){
            try{broken.readAt(0,result,0,7);throw new AssertionError("short block");}catch(EOFException ok){}
            expect(!broken.published());
        }
        expect(!working.exists()&&!target.exists());
        try(RangeFile partial=new RangeFile(working,target,reference.length,valid)){
            partial.readAt(33333,result,30,85);partial.cancel();
            try{partial.readAt(21,result,0,15);throw new AssertionError("cancelled");}catch(IOException ok){}
        }
        expect(!working.exists()&&!target.exists());
        Files.delete(dir);
        System.out.println("PASS range cache: end-index seek, sequential read, 199 random seeks, short response, cancellation");
    }
}
