package app.local.yandexmusicbld;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Strict WOFF 1.0 reader for the small TrueType fonts used by mobile RS.
 * This only runs after the caller has checked the exact asset digest. */
final class FontContainer {
    private FontContainer(){}
    static final int MAX_FILE=256*1024,MAX_OUTPUT=1024*1024;
    private static void require(boolean good)throws IOException{
        if(!good)throw new IOException("Invalid font container");
    }
    static byte[] unpack(byte[] src)throws IOException{
        require(src.length>=44&&src.length<=MAX_FILE);
        ByteBuffer w=ByteBuffer.wrap(src);
        require(w.getInt()==0x774f4646&&w.getInt()==0x00010000&&w.getInt()==src.length);
        int n=w.getShort()&0xffff;
        require(n>0&&n<=96&&w.getShort()==0&&44+20*n<=src.length);
        int size=w.getInt(),offset=12+16*n;
        require(size>=offset&&size<=MAX_OUTPUT);
        byte[] raw=new byte[size];
        int pow=Integer.highestOneBit(n);
        ByteBuffer out=ByteBuffer.wrap(raw);
        out.putInt(0x00010000).putShort((short)n).putShort((short)(pow*16));
        out.putShort((short)Integer.numberOfTrailingZeros(pow)).putShort((short)((n-pow)*16));
        int head=-1,last=0;
        w.position(44);
        for(int i=0;i<n;i++){
            int tag=w.getInt(),start=w.getInt(),stored=w.getInt(),length=w.getInt(),sum=w.getInt();
            require(tag>last&&start>=44+20*n&&(start&3)==0&&length>0&&length<=size-offset);
            require(stored>0&&stored<=length&&start<=src.length-stored);
            last=tag;
            if(stored==length)System.arraycopy(src,start,raw,offset,length);
            else{
                Inflater z=new Inflater();
                try{
                    z.setInput(src,start,stored);
                    int count=z.inflate(raw,offset,length);
                    require(count==length&&z.finished()&&z.getRemaining()==0);
                }catch(DataFormatException malformed){throw new IOException(malformed);}
                finally{z.end();}
            }
            if(tag==0x68656164){
                require(length>=54);
                head=offset;out.putInt(head+8,0);
            }
            int next=offset+((length+3)&~3);
            require(next<=size);
            int measured=0;
            for(int j=offset;j<next;j+=4)measured+=out.getInt(j);
            require(sum==measured);
            out.putInt(tag).putInt(sum).putInt(offset).putInt(length);
            offset=next;
        }
        require(offset==size&&head>=0);
        // Recreate checkSumAdjustment after reordering the tables.
        int checksum=0;
        for(int i=0;i<size;i+=4)checksum+=out.getInt(i);
        out.putInt(head+8,0xb1b0afba-checksum);
        return raw;
    }
}
