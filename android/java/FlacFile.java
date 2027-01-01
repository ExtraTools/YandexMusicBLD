package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.ByteBuffer;

/** A private descriptor stays valid if the cache entry is promoted, removed,
 * or replaced while the player still owns its FLAC view. */
final class FlacFile extends MediaDataSource {
    private final ParcelFileDescriptor.AutoCloseInputStream input;
    private final long base,length;
    private FlacFile(FileDescriptor fd,long start,long size)throws IOException{
        input=new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd));
        base=start;length=size;
    }
    // MediaStore can supply an offset inside a larger file. Positional
    // reads on a duplicate must never consume the player's stream or a pipe.
    static AudioHeader inspect(FileDescriptor fd,long start,long size){
        if(start<0||size<12||start>Long.MAX_VALUE-size)return null;
        try{
            if(!android.system.OsConstants.S_ISREG(android.system.Os.fstat(fd).st_mode))return null;
            try(FlacFile file=new FlacFile(fd,start,size)){
                return AudioHeader.probe(file.block(0),size,file::block);
            }
        }catch(Exception unsupported){return null;}
    }
    private byte[] block(long at)throws IOException{
        if(at<0||at>=length)throw new EOFException();
        byte[] bytes=new byte[(int)Math.min(8192,length-at)];
        int filled=0;
        while(filled<bytes.length){
            int n=readAt(at+filled,bytes,filled,bytes.length-filled);
            if(n<=0)break;
            filled+=n;
        }
        return filled==bytes.length?bytes:java.util.Arrays.copyOf(bytes,filled);
    }
    static boolean bind(MediaPlayer player,FileDescriptor fd,long start,long size)throws IOException{
        if(start<0||size<=0||start>Long.MAX_VALUE-size)return false;
        FlacFile original=new FlacFile(fd,start,size);
        boolean handedOff=false;
        try{
            FlacMp4 view=FlacMp4.open(original);
            if(view==null)return false;
            player.setDataSource(view);
            handedOff=true;
            return true;
        }finally{if(!handedOff)original.close();}
    }
    @Override public long getSize(){return length;}
    @Override public int readAt(long pos,byte[] buf,int off,int n)throws IOException{
        if(pos<0||off<0||n<0||off>buf.length-n)throw new IOException("bounds");
        if(n==0)return 0;
        if(pos>=length)return -1;
        return input.getChannel().read(ByteBuffer.wrap(buf,off,(int)Math.min(n,length-pos)),base+pos);
    }
    @Override public void close()throws IOException{input.close();}
}
