package app.local.yandexmusicbld;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Separate bounded concurrency lanes: slow artwork or a download must
 * never occupy a deck slot. Preserve FIFO on each single-writer queue but
 * retire its stack when a screen or feature has gone idle. */
final class Workers {
    private Workers(){}
    static ExecutorService pool(String role,int slots){return pool(role,slots,false);}
    static ExecutorService pool(String role,int slots,boolean daemon){
        AtomicInteger sequence=new AtomicInteger();
        ThreadFactory factory=Executors.defaultThreadFactory();
        ThreadPoolExecutor executor=new ThreadPoolExecutor(slots,slots,45L,TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),command->{
                Thread t=factory.newThread(command);
                t.setName("bld-"+role+"-"+sequence.incrementAndGet());
                t.setDaemon(daemon);
                return t;
            });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
