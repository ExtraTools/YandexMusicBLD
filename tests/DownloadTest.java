package app.local.yandexmusicbld;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

public final class DownloadTest {
    static final Random random=new Random(27);
    static class Reply extends HttpURLConnection {
        final String etag;
        final boolean ranged;
        final int begin;
        final byte[] data;
        int available;
        boolean disconnected;
        Reply(byte[] data,long from,String id)throws Exception{
            super(new URL("https://example.invalid/fixture"));
            this.data=data;this.etag=id;this.begin=(int)Math.max(0,from);
            this.ranged=from>=0;available=data.length-begin;
        }
        public void disconnect(){disconnected=true;}
        public boolean usingProxy(){return false;}
        public void connect(){}
        public String getContentType(){return "audio/flac";}
        public long getContentLengthLong(){return data.length-begin;}
        public int getResponseCode(){return ranged?206:200;}
        public String getHeaderField(String key){
            if("ETag".equals(key))return etag;
            if("Content-Range".equals(key))return "bytes "+begin+"-"+(data.length-1)+"/"+data.length;
            return null;
        }
        public InputStream getInputStream(){return new ByteArrayInputStream(data,begin,available);}
    }
    static void expect(boolean good){if(!good)throw new AssertionError();}
    static byte[] flac(){
        byte[] file=new byte[357000];
        random.nextBytes(file);
        file[0]='f';file[1]='L';file[2]='a';file[3]='C';file[4]=0;file[5]=0;file[6]=0;file[7]=34;
        file[18]=10;file[19]=(byte)196;file[20]=64;
        return file;
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("bld-download");
        try{
            byte[] data=flac();String first="\"first\"";
            expect(AudioHeader.read(data,96).hz==44100);
            expect(AudioHeader.rate(44100).equals("44,1 кГц"));
            expect(AudioHeader.rate(48000).equals("48 кГц"));
            byte[] mp3=new byte[96];mp3[0]='I';mp3[1]='D';mp3[2]='3';
            expect(AudioHeader.read(mp3,96).suffix.equals("mp3"));
            byte[] aac=new byte[96];aac[0]=(byte)0xff;aac[1]=(byte)0xf1;
            expect(AudioHeader.read(aac,96).suffix.equals("aac"));
            byte[] m4a=new byte[96];m4a[4]='f';m4a[5]='t';m4a[6]='y';m4a[7]='p';
            expect(AudioHeader.read(m4a,96).suffix.equals("m4a"));
            for(int i=0;i<50;i++){
                File target=new File(dir.toFile(),i+".file");
                DownloadFile task=new DownloadFile(target);
                String validator=i%5==1?"W/\"weak\"":first;
                Reply broken=new Reply(data,-1,validator);broken.available=10+random.nextInt(300000);
                try{task.transfer("lossless",pos->broken,c->{},()->true);throw new AssertionError();}
                catch(EOFException expected){}
                expect(broken.disconnected&&!target.exists());
                int mode=i%5;
                byte[] correct=mode==0?data:flac();
                ArrayList<Long> offsets=new ArrayList<>();
                AudioHeader h=task.transfer(mode==2?"normal":"lossless",pos->{
                    offsets.add(pos);
                    if(mode==3&&pos>0)return new Reply(correct,pos-1,first);
                    return new Reply(correct,pos,mode==4?"\"new\"":first);
                },c->{},()->true);
                expect(h.hz==44100&&Arrays.equals(correct,Files.readAllBytes(target.toPath())));
                if(mode==0)expect(offsets.equals(Arrays.asList((long)broken.available)));
                if(mode==1||mode==2)expect(offsets.equals(Arrays.asList(-1L)));
                if(mode==3||mode==4)expect(offsets.equals(Arrays.asList((long)broken.available,-1L)));
                expect(!new File(target+".part").exists()&&!new File(target+".meta").exists());
            }
            File target=new File(dir.toFile(),"rejected");
            try{new DownloadFile(target).transfer("a",x->new Reply(new byte[50],x,""),c->{},()->true);throw new AssertionError();}
            catch(IOException expected){}
            expect(!target.exists());
            try{new DownloadFile(target).transfer("a",x->new Reply(data,x,""),c->{},()->false);throw new AssertionError();}
            catch(InterruptedIOException expected){}
            expect(!target.exists());
            // Even a well-formed file must match the user's chosen
            // profile before the atomic publish, including on replacement.
            byte[] previous={1,2,3,4};
            Files.write(target.toPath(),previous);
            try{
                new DownloadFile(target).transfer("a",x->new Reply(data,x,""),c->{},()->true,h->false);
                throw new AssertionError("unexpected codec accepted");
            }catch(IOException expected){expect("unexpected audio profile".equals(expected.getMessage()));}
            expect(Arrays.equals(previous,Files.readAllBytes(target.toPath())));
            expect(!new File(target+".part").exists()&&!new File(target+".meta").exists());
            System.out.println("PASS download resume, 50 interruptions and validator / range / quality changes, type and sample rate, cancellation, codec rejection before publish");
        }finally{
            File[] files=dir.toFile().listFiles();if(files!=null)for(File file:files)Files.deleteIfExists(file.toPath());
            Files.delete(dir);
        }
    }
}
