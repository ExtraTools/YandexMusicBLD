package app.local.yandexmusicbld;

import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/** One cancellable media operation, from lookup through the response.
 * A skip, new query or back gesture must free the worker before the socket
 * timeout. Never disconnect on the UI thread or interrupt account refresh. */
final class MediaRequest {
    private static final ThreadLocal<MediaRequest> owner=new ThreadLocal<>();
    private static final Executor cleanup=Workers.pool("disconnect",1,true);
    private volatile boolean cancelled;
    private HttpURLConnection connection;

    void run(Runnable task){
        if(cancelled)return;
        MediaRequest outer=owner.get();
        owner.set(this);
        try{task.run();}
        finally{restore(outer);}
    }
    // MediaDataSource requests new ranges on the platform's decoder
    // thread, long after the worker that opened the first URL returned.
    <T> T open(Callable<T> task)throws Exception{
        MediaRequest outer=owner.get();
        owner.set(this);
        try{check();return task.call();}
        finally{restore(outer);}
    }
    private void restore(MediaRequest outer){
        synchronized(this){connection=null;}
        if(outer==null)owner.remove();else owner.set(outer);
    }
    static void check()throws InterruptedIOException{
        MediaRequest request=owner.get();
        if(request!=null&&request.cancelled)throw new InterruptedIOException();
    }
    static void watch(HttpURLConnection http)throws InterruptedIOException{
        MediaRequest request=owner.get();
        if(request==null)return;
        synchronized(request){
            if(request.cancelled)throw new InterruptedIOException();
            request.connection=http;
        }
    }
    static void detach(HttpURLConnection http){
        MediaRequest request=owner.get();
        if(request!=null)synchronized(request){
            if(request.connection==http)request.connection=null;
        }
    }
    boolean cancelled(){return cancelled;}
    void cancel(){
        HttpURLConnection previous;
        synchronized(this){
            cancelled=true;
            previous=connection;
            connection=null;
        }
        disconnect(previous);
    }
    static void disconnect(HttpURLConnection previous){
        if(previous!=null)cleanup.execute(()->release(previous));
    }
    static void release(HttpURLConnection previous){
        // Android's HTTP implementation may already have torn down the
        // response following a concurrent cancellation on the decoder.
        try{previous.disconnect();}catch(RuntimeException ignored){}
    }
}
