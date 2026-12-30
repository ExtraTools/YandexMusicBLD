package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;

/** Optional metadata only. Never opens a decoder, creates cache files or
 * blocks preparation. The playback source and the app's cache setting stay
 * untouched. Direct streams are queried only when track format is incomplete. */
final class SignalProbe {
    private final String url;
    private final StreamCache buffered;
    private final BooleanSupplier active;
    long size=-1;
    private String etag;
    SignalProbe(String url,StreamCache buffered,BooleanSupplier active){
        this.url=url;this.buffered=buffered;this.active=active;
        if(buffered!=null)size=buffered.getSize();
    }
    AudioHeader read()throws Exception{
        byte[] head=block(0);
        return AudioHeader.probe(head,size,this::block);
    }
    private void check()throws IOException{
        if(!active.getAsBoolean())throw new InterruptedIOException();
        Net.guard();
    }
    private byte[] block(long offset)throws Exception{
        check();
        int limit=offset==0?4096:8192;
        // The player has already fetched an ID3 header or trailing MP4
        // index. A metadata probe must not open another HTTP stream for it.
        if(buffered!=null)return buffered.header(offset,limit);
        long end=offset+limit-1;
        HttpsURLConnection conn=Net.range(url,offset,end);
        try{
            MediaRequest.watch(conn);
            check();
            long count;
            if(conn.getResponseCode()==206){
                String range=conn.getHeaderField("Content-Range");
                if(range==null||!range.startsWith("bytes "+offset+"-")||range.length()>80)
                    throw new IOException("audio header offset");
                int slash=range.indexOf('/');
                if(slash<0)throw new IOException("audio header length");
                count=Long.parseLong(range.substring(slash+1));
                long last=Long.parseLong(range.substring(range.indexOf('-')+1,slash));
                if(last<offset||last>=count)throw new IOException("audio header end");
                if(last<end)limit=(int)(last-offset+1);
            }else{
                if(offset!=0||conn.getResponseCode()!=200)throw new IOException("range unavailable");
                count=conn.getContentLengthLong();
            }
            if(offset==0){size=count;etag=conn.getHeaderField("ETag");}
            else if(count!=size||etag!=null&&!etag.equals(conn.getHeaderField("ETag")))throw new IOException("source changed");
            byte[] buf=new byte[limit];
            int pos=0;
            try(InputStream input=conn.getInputStream()){
                while(pos<limit){
                    check();
                    int n=input.read(buf,pos,limit-pos);
                    if(n<=0)break;
                    pos+=n;
                }
            }
            return pos==limit?buf:Arrays.copyOf(buf,pos);
        }finally{MediaRequest.detach(conn);MediaRequest.release(conn);}
    }
}
