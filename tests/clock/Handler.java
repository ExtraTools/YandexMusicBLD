package android.os;

import java.util.ArrayList;

/** Single virtual service looper. Tasks with equal deadlines run in FIFO order. */
public final class Handler {
    private static final class Task {
        final Runnable callback;
        final long at;
        Task(Runnable callback,long at){this.callback=callback;this.at=at;}
    }

    private final ArrayList<Task> tasks=new ArrayList<>();
    public long now=1000;

    public boolean postDelayed(Runnable callback,long delay){
        int i=0;
        while(i<tasks.size()&&tasks.get(i).at<=now+delay)i++;
        tasks.add(i,new Task(callback,now+delay));
        return true;
    }
    public void removeCallbacks(Runnable callback){tasks.removeIf(t->t.callback==callback);}
    public int queued(){return tasks.size();}

    public void tick(long ms){
        long end=now+ms;
        while(!tasks.isEmpty()&&tasks.get(0).at<=end){
            Task task=tasks.remove(0);
            now=Math.max(now,task.at);
            task.callback.run();
        }
        // A synchronous position read can block past the target time.
        now=Math.max(now,end);
    }
}
