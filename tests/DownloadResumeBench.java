package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;
import java.nio.file.*;

/** Repeat the same interrupted download without network and account access.
 * Count payload reads independently of requested offsets and verify the result. */
final class DownloadResumeBench {
    private static int bytes;
    private static final class Reply extends DownloadTest.Reply {
        Reply(byte[] data,long at)throws Exception{super(data,at,"\"same\"");}
        @Override public InputStream getInputStream(){
            return new ByteArrayInputStream(data,begin,available){
                @Override public int read(byte[] b,int at,int len){
                    int n=super.read(b,at,len);
                    if(n>0)bytes+=n;
                    return n;
                }
            };
        }
    }
    private static void run(Path root,byte[] expected,boolean limited,boolean baseline)throws Exception{
        Path path=root.resolve("target.audio");
        DownloadFile file=new DownloadFile(path.toFile());
        bytes=0;
        Reply cut=new Reply(expected,-1);
        cut.available=231111;
        try{
            file.transfer("q",pos->cut,c->{},()->true);
            throw new AssertionError("short body was accepted");
        }catch(EOFException ok){}
        if(bytes!=cut.available)throw new AssertionError("cut position");
        List<Long> requests=new ArrayList<>();
        if(limited){
            try{
                file.transfer("q",pos->{requests.add(pos);throw new IOException("HTTP 429");},c->{},()->true);
                throw new AssertionError("expected rate limit");
            }catch(IOException ok){}
        }
        file.transfer("q",pos->{requests.add(pos);return new Reply(expected,limited?pos:-1);},c->{},()->true);
        if(!Arrays.equals(expected,Files.readAllBytes(path)))throw new AssertionError("file mismatch");
        if(!baseline){
            List<Long> wanted=limited?Arrays.asList(231111L,231111L):Collections.singletonList(231111L);
            if(!requests.equals(wanted)||bytes!=expected.length+(limited?0:cut.available))
                throw new AssertionError("unnecessary work: "+requests+", "+bytes+" bytes");
        }
        System.out.printf("resume HTTP %d offsets=%s payload=%d file=identical%n",limited?429:200,requests,bytes);
        Files.delete(path);
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("download-bench-");
        try{
            byte[] expected=DownloadTest.flac();
            boolean baseline=args.length>0&&"baseline".equals(args[0]);
            run(root,expected,true,baseline);
            run(root,expected,false,baseline);
        }finally{Files.delete(root);}
    }
}
