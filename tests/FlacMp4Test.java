package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Host JNI regression. Split physical reads at arbitrary offsets as well as
 * at RangeFile block boundaries, then seek through the logical FLAC stream. */
public final class FlacMp4Test {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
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
