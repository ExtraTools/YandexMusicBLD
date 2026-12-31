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
    static final int PREFIX=231111;
    static final String VALID="\"same\"";
    static void partial(DownloadFile task,byte[] bytes)throws Exception{
        Reply reply=new Reply(bytes,-1,VALID);
        reply.available=PREFIX;
        try{
            task.transfer("lossless",pos->reply,c->{},()->true);
            throw new AssertionError("short body accepted");
        }catch(EOFException expected){expect(reply.disconnected);}
    }
    static void resumeFailures(Path dir)throws Exception{
        File target=dir.resolve("saved.data").toFile();
        Path part=Path.of(target+".part"),meta=Path.of(target+".meta");
        DownloadFile task=new DownloadFile(target);
        byte[] source=flac(),replacement=flac();
        List<Long> requests=new ArrayList<>();
        partial(task,source);
        byte[] sidecar=Files.readAllBytes(meta);
        for(IOException failure:new IOException[]{new SocketTimeoutException(),new IOException("HTTP 429"),
                new IOException("HTTP 451"),new IOException("HTTP 503"),new InterruptedIOException()}){
            requests.clear();
            try{
                task.transfer("lossless",at->{requests.add(at);throw failure;},c->{},()->true);
                throw new AssertionError("refusal ignored");
            }catch(IOException expected){expect(expected==failure);}
            expect(requests.equals(List.of((long)PREFIX)));
            expect(Arrays.equals(Arrays.copyOf(source,PREFIX),Files.readAllBytes(part)));
            expect(Arrays.equals(sidecar,Files.readAllBytes(meta)));
        }
        // A bodyless replacement, a cancellation before restart and a malformed
        // full response must leave the old validator paired with its own bytes.
        for(int mode=0;mode<7;mode++){
            final int test=mode;
            requests.clear();
            Reply refused=new Reply(replacement,-1,"\"other\""){
                @Override public int getResponseCode(){return test==0?429:test==1?451:200;}
                @Override public String getHeaderField(String key){
                    if(!key.equals("Content-Range"))return super.getHeaderField(key);
                    return test==3?"bytes 128-356999/357000":null;
                }
                @Override public long getContentLengthLong(){
                    return test==4?1073741825L:super.getContentLengthLong();
                }
                @Override public InputStream getInputStream(){
                    if(test!=2)throw new AssertionError("invalid response opened");
                    return new ByteArrayInputStream(new byte[0]);
                }
            };
            boolean[] active={true};
            try{
                task.transfer("lossless",at->{
                    requests.add(at);
                    if(test==5)active[0]=false;
                    return refused;
                },c->{if(c!=null&&test==6)active[0]=false;},()->active[0]);
                throw new AssertionError("rejected body published");
            }catch(IOException expected){expect(refused.disconnected);}
            expect(requests.equals(List.of((long)PREFIX)));
            expect(Arrays.equals(Arrays.copyOf(source,PREFIX),Files.readAllBytes(part)));
            expect(Arrays.equals(sidecar,Files.readAllBytes(meta)));
            expect(!target.exists());
        }
        requests.clear();
        task.transfer("lossless",at->{requests.add(at);return new Reply(source,at,VALID);},c->{},()->true);
        expect(Arrays.equals(source,Files.readAllBytes(target.toPath()))&&requests.equals(List.of((long)PREFIX)));
        expect(task.completed().matches(VALID,"https://example.invalid/fixture"));
        // A redirect to a different resource can reuse an ETag and length.
        // Old sidecars without a fingerprint also need a safe full response.
        for(boolean legacy:new boolean[]{false,true}){
            partial(task,source);
            if(legacy){
                byte[] fullMeta=Files.readAllBytes(meta);
                Files.write(meta,Arrays.copyOf(fullMeta,fullMeta.length-32));
            }
            expect(task.completed()==null);
            requests.clear();
            task.transfer("lossless",at->{
                requests.add(at);
                return new Reply(replacement,at,VALID){
                    {url=new URL("https://example.invalid/another");}
                };
            },c->{},()->true);
            expect(requests.equals(legacy?List.of(-1L):List.of((long)PREFIX,-1L)));
            expect(Arrays.equals(replacement,Files.readAllBytes(target.toPath())));
            expect(task.completed().matches(VALID,"https://example.invalid/another"));
        }
        // A server ignoring Range may already have returned the entire
        // new representation. Don't fetch it twice or append to old data.
        partial(task,source);
        requests.clear();
        Reply full=new Reply(replacement,-1,"\"new\""){
            @Override public String getHeaderField(String name){
                return name.equals("Content-Range")?null:super.getHeaderField(name);
            }
        };
        task.transfer("lossless",at->{requests.add(at);return full;},c->{},()->true);
        expect(task.completed().matches("\"new\"","https://example.invalid/fixture"));
        expect(requests.equals(List.of((long)PREFIX))&&full.disconnected);
        expect(Arrays.equals(replacement,Files.readAllBytes(target.toPath())));
        // Test an actual HTTP reply and the exception used by the Net adapter.
        for(boolean adapter:new boolean[]{false,true}){
            partial(task,source);
            requests.clear();
            task.transfer("lossless",at->{
                requests.add(at);
                if(at<0)return new Reply(replacement,at,VALID);
                if(adapter)throw new DownloadFile.RangeUnavailable();
                return new Reply(source,at,VALID){public int getResponseCode(){return 416;}};
            },c->{},()->true);
            expect(requests.equals(List.of((long)PREFIX,-1L)));
            expect(Arrays.equals(replacement,Files.readAllBytes(target.toPath())));
        }
        partial(task,source);
        // The replacement failed too. Do not lose the old accepted partial
        // or touch the already-published file during the fallback.
        requests.clear();
        try{
            task.transfer("lossless",at->{
                requests.add(at);
                if(at<0)throw new SocketTimeoutException();
                return new Reply(replacement,at,"\"other\"");
            },c->{},()->true);
            throw new AssertionError("failed restart accepted");
        }catch(SocketTimeoutException expected){}
        expect(requests.equals(List.of((long)PREFIX,-1L)));
        expect(Arrays.equals(Arrays.copyOf(source,PREFIX),Files.readAllBytes(part)));
        expect(Arrays.equals(sidecar,Files.readAllBytes(meta)));
        // The same ETag alone cannot validate a shifted, incomplete or
        // differently-sized range. No unverified body may be appended.
        for(String slice:new String[]{"bytes 231110-356999/357000","bytes 231111-356998/357000",
                "bytes 231111-357000/357001","bytes 231111-356999/*","bytes 231111-356999/357000"}){
            requests.clear();
            try{
                task.transfer("lossless",at->{
                    requests.add(at);
                    if(at<0)throw new SocketTimeoutException();
                    return new Reply(replacement,at,VALID){
                        public String getHeaderField(String key){
                            return key.equals("Content-Range")?slice:super.getHeaderField(key);
                        }
                        public long getContentLengthLong(){
                            return slice.equals("bytes 231111-356999/357000")?1:-1;
                        }
                        public InputStream getInputStream(){throw new AssertionError("invalid range opened");}
                    };
                },c->{},()->true);
                throw new AssertionError("invalid range accepted");
            }catch(SocketTimeoutException expected){}
            expect(requests.equals(List.of((long)PREFIX,-1L)));
            expect(Arrays.equals(Arrays.copyOf(source,PREFIX),Files.readAllBytes(part)));
            expect(Arrays.equals(sidecar,Files.readAllBytes(meta)));
        }
        // A local file change during the handshake invalidates the offset.
        try{
            task.transfer("lossless",at->{
                Files.write(part,new byte[]{1,2});
                return new Reply(source,at,VALID);
            },c->{},()->true);
            throw new AssertionError("changed partial accepted");
        }catch(IOException expected){}
        expect(Arrays.equals(replacement,Files.readAllBytes(target.toPath())));
        expect(!Files.exists(part)&&!Files.exists(meta));
        System.out.println("PASS: verified prefix retained on 429/451, timeout, cancellation and limit; single GET on 200, one restart on 416");
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("bld-download");
        try{
            resumeFailures(dir);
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
