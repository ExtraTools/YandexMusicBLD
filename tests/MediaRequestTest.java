package app.local.yandexmusicbld;

import java.io.InterruptedIOException;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

final class MediaRequestTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static final class Call extends HttpURLConnection {
        final CountDownLatch closed=new CountDownLatch(1);
        volatile Thread closer;
        Call()throws Exception{super(new URL("https://audio.invalid/test"));}
        public void disconnect(){closer=Thread.currentThread();closed.countDown();}
        public void connect(){throw new AssertionError();}
        public boolean usingProxy(){return false;}
    }
    private static void start(Call call){
        try{MediaRequest.watch(call);}catch(InterruptedIOException e){throw new AssertionError(e);}
    }
    public static void main(String[] args)throws Exception{
        Thread main=Thread.currentThread();
        ExecutorService workers=Executors.newSingleThreadExecutor();
        try{
            MediaRequest stale=new MediaRequest();
            stale.cancel();
            stale.run(()->{throw new AssertionError("cancelled job started");});
            MediaRequest first=new MediaRequest(),other=new MediaRequest();
            Call a=new Call(),b=new Call(),done=new Call();
            CountDownLatch started=new CountDownLatch(1);
            AtomicBoolean observed=new AtomicBoolean();
            Future<?> work=workers.submit(()->first.run(()->{
                start(done);MediaRequest.detach(done);start(a);
                other.run(()->start(b));
                started.countDown();
                try{
                    check(a.closed.await(3,TimeUnit.SECONDS));
                    MediaRequest.check();
                }catch(InterruptedIOException expected){observed.set(true);}
                catch(InterruptedException error){throw new AssertionError(error);}
            }));
            check(started.await(3,TimeUnit.SECONDS));
            first.cancel();first.cancel();
            work.get(4,TimeUnit.SECONDS);
            check(observed.get()&&a.closer!=main&&b.closer==null&&done.closer==null);
            workers.submit(()->{MediaRequest.check();return true;}).get(3,TimeUnit.SECONDS);
            // Once a response is handed off, cancelling its owner must not
            // disconnect another operation using the same executor thread.
            other.cancel();
            check(b.closer==null);
            try{
                stale.open(()->{throw new AssertionError("closed stream opened another range");});
                throw new AssertionError("ignored cancelled range");
            }catch(InterruptedIOException expected){}
            MediaRequest range=new MediaRequest();
            Call stalled=new Call();
            CountDownLatch opening=new CountDownLatch(1);
            Future<Boolean> answer=workers.submit(()->range.open(()->{
                start(stalled);opening.countDown();
                check(stalled.closed.await(3,TimeUnit.SECONDS));
                try{MediaRequest.check();return false;}
                catch(InterruptedIOException expected){return true;}
            }));
            check(opening.await(3,TimeUnit.SECONDS));
            range.cancel();
            check(answer.get(4,TimeUnit.SECONDS)&&stalled.closer!=main);
            workers.submit(()->{MediaRequest.check();return true;}).get(3,TimeUnit.SECONDS);
            System.out.println("PASS: queued, active, nested, pending range and already completed media requests");
        }finally{workers.shutdownNow();}
    }
}
