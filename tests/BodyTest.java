package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

final class BodyTest {
    private static final class Source extends ByteArrayInputStream {
        boolean closed;
        Source(byte[] bytes){super(bytes);}
        @Override public int read(byte[] b,int at,int len){return super.read(b,at,Math.min(711,len));}
        @Override public void close(){closed=true;}
    }
    private static void read(byte[] data,long hint,int max,BooleanSupplier stop,Class<? extends IOException> error)throws Exception{
        Source source=new Source(data);
        try{
            byte[] bytes=BoundedBody.read(source,hint,max,stop);
            if(error!=null||!Arrays.equals(data,bytes))throw new AssertionError("Wrong result");
        }catch(IOException e){
            if(error==null||!error.isInstance(e))throw e;
        }finally{
            if(!source.closed)throw new AssertionError("Open response");
        }
    }
    public static void main(String[] args)throws Exception{
        Random fill=new Random(774);
        for(int size:new int[]{0,1,7,4095,4096,4097,8192,128731}){
            byte[] data=new byte[size];fill.nextBytes(data);
            read(data,-1,size,null,null);
            read(data,-1,size+123,null,null);
            read(data,size,size,null,null);
            read(data,size+1,size+1,null,EOFException.class);
            read(data,Long.MAX_VALUE,size,null,IOException.class);
            if(size>0)read(data,-1,size-1,null,IOException.class);
        }
        AtomicInteger calls=new AtomicInteger();
        read(new byte[16128],16128,16128,()->calls.incrementAndGet()==3,InterruptedIOException.class);
        System.out.println("responses OK: known, chunked, empty, threshold, too large, truncated, cancelled");
    }
}
