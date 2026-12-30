package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** One allocation for a response of known size. Uncompressed and chunked
 * bodies are both bounded, including when a server omits Content-Length. */
final class BoundedBody {
    private BoundedBody(){}
    static byte[] read(InputStream body,long contentLength,int maximum,BooleanSupplier cancelled)throws IOException{
        if(body==null)throw new IOException("Missing response");
        try(InputStream input=body){
            if(maximum<0||contentLength>maximum)throw new IOException("Response too large");
            boolean exact=contentLength>=0;
            byte[] data=new byte[exact?(int)contentLength:Math.min(4096,maximum)];
            int at=0;
            while(true){
                if(cancelled!=null&&cancelled.getAsBoolean())throw new InterruptedIOException();
                if(at==data.length){
                    if(exact)return data;
                    int extra=input.read();
                    if(extra<0)return data;
                    if(at==maximum)throw new IOException("Response too large");
                    int next=(int)Math.min(maximum,Math.max(1L,at*2L));
                    data=Arrays.copyOf(data,next);data[at++]=(byte)extra;
                    continue;
                }
                int n=input.read(data,at,data.length-at);
                if(n<0){
                    if(exact)throw new EOFException("Incomplete response");
                    return Arrays.copyOf(data,at);
                }
                if(n==0)throw new IOException("No response progress");
                at+=n;
            }
        }
    }
}
