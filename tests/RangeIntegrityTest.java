package app.local.yandexmusicbld;
import java.io.*;
import java.util.*;
import java.nio.file.*;

/** Random access across warm short prefixes, unaligned index probes,
 * sequential audio, interrupted transfers and spectrum peeks. Each run
 * must play the exact reference bytes and leave a complete file on disk.
 * Fixed seed so a failing operation can be replayed on the host. */
final class RangeIntegrityTest {
    private static final int RUNS=320,OPERATIONS=800;
    private static final Random r=new Random(710244);
    private static final byte[] out=new byte[128*1024+64],ref=new byte[1048579];
    private static int limit,streamOpens,cut,total,peeks,disconnects,matches;
    private static long bytes;
    private static boolean allowEof;
    private static InputStream open(long pos){
        streamOpens++;
        return new ByteArrayInputStream(ref,(int)pos,(int)(limit-pos)){
            @Override public int read(byte[] b,int at,int len){
                if(allowEof&&cut<=0)return -1;
                int n=super.read(b,at,Math.min(len,cut));
                if(n>0){if(allowEof)cut-=n;bytes+=n;}
                return n;
            }
        };
    }
    private static int check(RangeFile f,int at,int len,boolean peek)throws IOException{
        int off=r.nextInt(32);
        long old=bytes;int req=streamOpens;
        out[off+len]=(byte)234;int returned;
        if(peek){
            peeks++;returned=f.peek(at,out,off,len);
            if(old!=bytes||req!=streamOpens)throw new AssertionError("peek read data");
        }
        else {total++;returned=f.readAt(at,out,off,len);}
        if(out[off+len]!=(byte)234||returned==0||returned>len||returned>0&&returned+at>limit||returned<0&&at<limit&&!peek)
            throw new AssertionError("bad bounds "+at+"+"+len+" = "+returned+" for "+limit);
        if(returned>0&&!Arrays.equals(out,off,off+returned,ref,at,at+returned))
            throw new AssertionError("incorrect data "+at+"+"+returned+" for "+limit+" peek="+peek);
        return returned;
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("bld-ranges");
        try{verify(dir);}
        finally{
            Files.deleteIfExists(dir.resolve("probe.part"));
            Files.deleteIfExists(dir.resolve("probe.audio"));
            Files.delete(dir);
        }
    }
    private static void verify(Path dir)throws Exception{
        File temp=dir.resolve("probe.part").toFile(),finalFile=dir.resolve("probe.audio").toFile();
        int[] lengths={1,4095,8191,8192,8193,65535,65536,65537,131071,131072,131073,262144,655350,1048579};
        for(int i=0;i<RUNS;i++){
            boolean disk=i%2==1;
            limit=i<lengths.length*2?lengths[i/2]:r.nextInt(ref.length)+1;
            r.nextBytes(ref);
            cut=Integer.MAX_VALUE;allowEof=false;
            try(RangeFile f=disk?new RangeFile(temp,finalFile,limit,RangeIntegrityTest::open)
                    :new RangeFile(limit,RangeIntegrityTest::open,1000+r.nextInt(215000))){
                if(i%3!=0){
                    int[] pages={r.nextInt(16)};
                    f.warm(65536*(1+r.nextInt(2)),()->pages[0]--<=0);
                }
                int at=0;
                for(int j=0;j<OPERATIONS;j++){
                    int mode=r.nextInt(8);
                    if(mode<3||at>=limit)at=r.nextInt(limit);
                    else if(mode==3)at=limit-1;
                    else if(mode==4)at=0;
                    else if(mode==5)at=Math.min(limit-1,((at+8191)/8192)*8192);
                    int n=r.nextBoolean()?r.nextInt(130000)+1:(1<<r.nextInt(14));
                    if(r.nextInt(36)==0)f.park();
                    cut=r.nextInt(31)==0?r.nextInt(16000):Integer.MAX_VALUE;
                    allowEof=true;
                    try{
                        int got=check(f,at,n,r.nextInt(4)==0);
                        if(got>0&&mode!=4)at+=got;
                    }catch(EOFException e){if(cut!=0)throw e;disconnects++;}
                }
                cut=Integer.MAX_VALUE;allowEof=false;
                for(at=0;at<limit;)at+=check(f,at,65536,false);
                if(disk){
                    byte[] data=Files.readAllBytes(finalFile.toPath());
                    if(!f.published()||data.length!=limit||!Arrays.equals(ref,0,limit,data,0,data.length))
                        throw new AssertionError("publish");
                    matches++;
                }
            }
            Files.deleteIfExists(temp.toPath());
            Files.deleteIfExists(finalFile.toPath());
        }
        if(disconnects==0||peeks==0||matches!=RUNS/2)throw new AssertionError("insufficient coverage");
        System.out.printf("PASS range integrity reads=%d peeks=%d interrupted=%d exact-files=%d%n",total,peeks,disconnects,matches);
    }
}
