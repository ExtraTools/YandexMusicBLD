package app.local.yandexmusicbld;

import java.util.ArrayDeque;

/** Single-looper handoff. No waiting, locks or allocation on the usual
 * path, where the deck is attached before the first decoder event. */
final class PendingEvents {
    private ArrayDeque<Runnable> early;
    private boolean attached,discarded;
    void deliver(Runnable event){
        if(discarded)return;
        if(attached){event.run();return;}
        if(early==null)early=new ArrayDeque<>();
        early.addLast(event);
    }
    void attach(){
        if(discarded||attached)return;
        // A callback may synchronously enqueue another event or fail.
        while(early!=null&&!early.isEmpty())early.removeFirst().run();
        early=null;attached=!discarded;
    }
    void discard(){discarded=true;early=null;}
}
