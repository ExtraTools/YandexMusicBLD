package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;

/** A seekable, native FLAC view of a clear MP4. Only the bounded index is
 * materialized. Range validation, disk budget, cancellation and live handoff
 * still operate on the original encoded resource at its original offsets. */
final class FlacMp4 extends MediaDataSource {
    private static native long[] layout(byte[] moov,long first,long end,byte[][] header);
    private final MediaDataSource raw;
    private final byte[] header;
    private final long[] ends;
    private final long length;

    private FlacMp4(MediaDataSource source,byte[] prefix,long[] boundaries){
        raw=source;header=prefix;ends=boundaries;
        length=ends[ends.length-1]>>>32;
    }
    FlacMp4 view(MediaDataSource source){return new FlacMp4(source,header,ends);}
    private static void read(MediaDataSource source,long pos,byte[] out,int n)throws IOException{
        int done=0;
        while(done<n){
            int got=source.readAt(pos+done,out,done,n-done);
            if(got<=0||got>n-done)throw new EOFException("mp4 index");
            done+=got;
        }
    }
    private static int word(byte[] b,int at){
        return ((b[at]&255)<<24)|((b[at+1]&255)<<16)|((b[at+2]&255)<<8)|(b[at+3]&255);
    }
    // A native FLAC or a different media format stays on its normal path.
    static FlacMp4 open(MediaDataSource source)throws IOException{
        long size=source.getSize();
        if(size<16||size>Integer.MAX_VALUE)return null;
        byte[] box=new byte[16];
        byte[] moov=null;
        long pos=0,first=0,end=0;
        for(int i=0;i<128&&pos<=size-8;i++){
            read(source,pos,box,8);
            int kind=word(box,4),skip=8;
            if(i==0&&kind!=0x66747970)return null;
            long len=Integer.toUnsignedLong(word(box,0));
            if(len==1){
                if(pos>size-16)throw new IOException("mp4 extended size");
                read(source,pos+8,box,8);
                if(word(box,0)!=0)throw new IOException("mp4 too large");
                len=Integer.toUnsignedLong(word(box,4));skip=16;
            }else if(len==0)len=size-pos;
            if(len<skip||len>size-pos)throw new IOException("mp4 bounds");
            if(kind==0x6d6f6f76){
                if(moov!=null||len-skip>4*1024*1024)throw new IOException("mp4 index size");
                moov=new byte[(int)len-skip];
                read(source,pos+skip,moov,moov.length);
            }else if(kind==0x6d646174&&first==0){
                first=pos+skip;end=pos+len;
            }
            pos+=len;
            if(moov!=null&&first!=0){
                byte[][] prefix=new byte[1][];
                long[] spans=layout(moov,first,end,prefix);
                if(spans==null||spans.length==0)return null;
                FlacMp4 flac=new FlacMp4(source,prefix[0],spans);
                read(flac,flac.header.length,box,2);
                if((box[0]&255)!=255||(box[1]&254)!=248)throw new IOException("FLAC frame");
                return flac;
            }
        }
        return null;
    }
    @Override public long getSize(){return length;}
    int seekPoints(){return (header.length-42)/18;}
    @Override public int readAt(long at,byte[] buffer,int offset,int size)throws IOException{
        if(at<0||offset<0||size<0||offset>buffer.length-size)throw new IOException("bounds");
        if(size==0)return 0;
        if(at>=length)return -1;
        int n=(int)Math.min(length-at,size),done=0;
        if(at<header.length){
            done=Math.min(header.length-(int)at,n);
            System.arraycopy(header,(int)at,buffer,offset,done);
            at+=done;
            if(done==n)return n;
        }
        int lo=0,hi=ends.length-1;
        while(lo<hi){
            int mid=(lo+hi)>>>1;
            if((ends[mid]>>>32)<=at)lo=mid+1;else hi=mid;
        }
        for(int i=lo;done<n;){
            long left=(ends[i]>>>32)-at;
            long physical=(ends[i]&0xffffffffL)-left;
            int take=(int)Math.min(left,n-done);
            int got=raw.readAt(physical,buffer,offset+done,take);
            if(got<=0){
                if(done>0)return done;
                throw new EOFException("FLAC frame");
            }
            if(got>take)throw new IOException("FLAC read size");
            done+=got;at+=got;
            if(got==left)i++;
        }
        return done;
    }
    @Override public void close()throws IOException{raw.close();}
}
