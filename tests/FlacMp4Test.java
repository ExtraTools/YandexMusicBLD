package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;
import java.nio.file.*;
import java.nio.ByteBuffer;
import java.util.*;

/** Host JNI regression. Split physical reads at arbitrary offsets as well as
 * at RangeFile block boundaries, then seek through the logical FLAC stream. */
public final class FlacMp4Test {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void checkPoints(byte[] data,int count){
        check(count>0&&count<=4096&&data[4]==0&&data[42]==(byte)0x83);
        ByteBuffer b=ByteBuffer.wrap(data);
        check((b.getInt(42)&0xffffff)==count*18);
        long prevSample=-1,prevOffset=-1;
        int start=46+count*18;
        for(int i=0;i<count;i++){
            int at=46+i*18;
            long sample=b.getLong(at),offset=b.getLong(at+8);
            int size=Short.toUnsignedInt(b.getShort(at+16));
            check(i!=0||sample==0&&offset==0);
            check(sample>prevSample&&offset>prevOffset&&size>0);
            check(offset<data.length-start-1);
            check((b.getShort(start+(int)offset)&0xfffe)==0xfff8);
            prevSample=sample;prevOffset=offset;
        }
    }
    private static int find(byte[] data,String box){
        int kind=ByteBuffer.wrap(box.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).getInt();
        ByteBuffer input=ByteBuffer.wrap(data);
        for(int i=4;i<data.length-20;i++)if(input.getInt(i)==kind)return i;
        throw new AssertionError(box);
    }
    private static void fallback(byte[] source,String key,int offset,int value)throws Exception{
        byte[] broken=source.clone();
        ByteBuffer.wrap(broken).putInt(find(broken,key)+offset,value);
        try(FlacMp4 flac=FlacMp4.open(new Source(broken))){
            check(flac!=null&&flac.seekPoints()==0);
            byte[] head=new byte[44];
            check(flac.readAt(0,head,0,44)==44&&head[4]==(byte)0x80);
            check((head[42]&255)==255&&(head[43]&254)==248);
        }
    }
    private static final class Source extends MediaDataSource {
        final byte[] data;
        boolean closed;
        Source(byte[] b){data=b;}
        public long getSize(){return data.length;}
        public int readAt(long pos,byte[] buf,int off,int n)throws IOException{
            if(closed||pos<0)throw new IOException();
            if(pos>=data.length)return -1;
            int at=(int)pos;
            int take=Math.min(Math.min(n,data.length-at),Math.min(1021,65536-at%65536));
            System.arraycopy(data,at,buf,off,take);
            return take;
        }
        public void close(){closed=true;}
    }
    public static void main(String[] args)throws Exception{
        System.load(args[0]);
        Source raw=new Source(Files.readAllBytes(Paths.get(args[1])));
        try(FlacMp4 flac=FlacMp4.open(raw)){
            check(flac!=null);
            int size=Math.toIntExact(flac.getSize());
            byte[] expected=new byte[size],buffer=new byte[9913+16];
            for(int pos=0;pos<size;){
                int n=flac.readAt(pos,buffer,7,9913);
                check(n==Math.min(size-pos,9913));
                System.arraycopy(buffer,7,expected,pos,n);
                pos+=n;
            }
            check(flac.readAt(size,buffer,0,1)==-1 && flac.readAt(size,buffer,0,0)==0);
            Random rng=new Random(31);
            try(FlacMp4 view=flac.view(new Source(raw.data))){
                for(int i=0;i<512;i++){
                    int at=i<48?i:rng.nextInt(size);
                    int n=1+rng.nextInt(9913);
                    int len=Math.min(n,size-at);
                    Arrays.fill(buffer,(byte)3);
                    check(view.readAt(at,buffer,7,n)==len);
                    check(buffer[6]==3 && buffer[len+7]==3);
                    check(Arrays.equals(buffer,7,len+7,expected,at,at+len));
                }
            }
            check(!raw.closed);
            if(args.length>3){
                checkPoints(expected,flac.seekPoints());
                fallback(raw.data,"stts",8,0);
                fallback(raw.data,"stts",12,Integer.MAX_VALUE);
                fallback(raw.data,"stts",16,0);
                fallback(raw.data,"mdhd",16,0);
            }
            Files.write(Paths.get(args[2]),expected);
        }
        check(raw.closed);
        check(FlacMp4.open(new Source(new byte[64]))==null);
        try{
            FlacMp4.open(new Source(Arrays.copyOf(raw.data,raw.data.length/2)));
            throw new AssertionError("truncated MP4");
        }catch(IOException expected){}
    }
}
