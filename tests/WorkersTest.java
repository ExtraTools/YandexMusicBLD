package app.local.yandexmusicbld;

import java.util.concurrent.*;
import java.util.*;

final class WorkersTest {
    private static void require(boolean valid,String message){if(!valid)throw new AssertionError(message);}
    private static void delivery(){
        StringBuilder order=new StringBuilder();
        PendingEvents normal=new PendingEvents();
        normal.deliver(()->{order.append('a');normal.deliver(()->order.append('c'));});
        normal.deliver(()->order.append('b'));
        require(order.length()==0,"Premature callback");
        normal.attach();normal.attach();normal.deliver(()->order.append('d'));
        require(order.toString().equals("abcd"),"Out of order early callbacks");
        PendingEvents stale=new PendingEvents();
        stale.deliver(()->order.append('x'));stale.discard();stale.attach();stale.deliver(()->order.append('y'));
        PendingEvents failed=new PendingEvents();
        failed.deliver(failed::discard);failed.deliver(()->order.append('z'));
        failed.attach();failed.deliver(()->order.append('!'));
        require(order.toString().equals("abcd"),"Stale player event crossed handoff");
        System.out.println("media OK: early, late, nested, discarded and failed decoder handoff");
    }
    public static void main(String[] args)throws Exception{
        delivery();
        ThreadPoolExecutor serial=(ThreadPoolExecutor)Workers.pool("state",1);
        ThreadPoolExecutor pair=(ThreadPoolExecutor)Workers.pool("open",2);
        CountDownLatch occupied=new CountDownLatch(2),release=new CountDownLatch(1);
        try{
            require(serial.allowsCoreThreadTimeOut()&&serial.getKeepAliveTime(TimeUnit.SECONDS)==45,
                "Idle threads would be retained");
            serial.setKeepAliveTime(80,TimeUnit.MILLISECONDS);
            List<Integer> order=new ArrayList<>();
            for(int i=0;i<2;i++)pair.submit(()->{occupied.countDown();return release.await(10,TimeUnit.SECONDS);});
            require(occupied.await(4,TimeUnit.SECONDS),"Two deck slots required");
            Future<String> next=pair.submit(()->Thread.currentThread().getName());
            for(int i=0;i<400;i++){int index=i;serial.execute(()->order.add(index));}
            Thread used=serial.submit(Thread::currentThread).get(4,TimeUnit.SECONDS);
            require(order.size()==400&&used.getName().startsWith("bld-state-"),"Lost storage writes");
            for(int i=0;i<order.size();i++)require(order.get(i)==i,"Storage writes out of order");
            require(!next.isDone()&&pair.getLargestPoolSize()==2,"Queue exceeded concurrency limit");
            release.countDown();
            require(next.get(4,TimeUnit.SECONDS).startsWith("bld-open-"),"Wrong executor");
            used.join(4000);
            require(!used.isAlive(),"Idle worker still alive");
            Thread replacement=serial.submit(Thread::currentThread).get(4,TimeUnit.SECONDS);
            require(replacement!=used&&!replacement.isDaemon(),"Worker did not resume");
            System.out.println("workers OK: 400 ordered writes, 2 isolated deck slots, idle retirement and restart");
        }finally{
            release.countDown();pair.shutdownNow();serial.shutdownNow();
        }
    }
}
