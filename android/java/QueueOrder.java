package app.local.yandexmusicbld;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import static app.local.yandexmusicbld.Core.*;

/** Android owns the track references and a persistent queue. Blood chooses
 * each slot once, so the preview, previous/next and crossfade use one order. */
final class QueueOrder {
    // Never edit the user's queue when an item is temporarily unavailable.
    // Once the filter is off, the same IDs and positions are usable again.
    static boolean canJump(int target){
        if(target<0||target>=queue.size())return false;
        Track t=queue.get(target);
        return (!on("family")||!t.explicit)&&(!on("offline")||Offline.playable(t));
    }
    static int playable(List<Track> items,int from,int direction,boolean wrap,boolean family,boolean offline){
        int n=items.size(),at=from;
        for(int visited=0;visited<n;visited++,at+=direction){
            if(at<0||at>=n){
                if(!wrap)return -1;
                at=direction<0?n-1:0;
            }
            Track song=items.get(at);
            if((!family||!song.explicit)&&(!offline||Offline.playable(song)))return at;
        }
        return -1;
    }
    static List<Track> permute(List<Track> input,int first){
        int total=input.size();
        if(total<2)return new ArrayList<>(input);
        if(total>150000){
            // Same bound as the file store. Do not lose rows if a provider
            // hands us an oversized transient list.
            List<Track> copy=new ArrayList<>(input);
            if(first<total)Collections.swap(copy,first,0);
            return copy;
        }
        long[] slots=order(total,first,ThreadLocalRandom.current().nextLong());
        ArrayList<Track> result=new ArrayList<>(total);
        for(long slot:slots){
            int index=(int)slot;
            result.add(input.get(index).atRank(index));
        }
        return result;
    }
    static void change(List<Track> items,int pos,boolean enabled){
        if(pos<0||pos>=items.size()-1)return;
        List<Track> rest=items.subList(pos+1,items.size());
        if(enabled){
            List<Track> ordered=permute(rest,rest.size());
            for(int i=0;i<ordered.size();i++)rest.set(i,ordered.get(i));
        }else{
            // Java's stable sort leaves duplicate and manual insertions in
            // their original relative order, including after process death.
            rest.sort(Comparator.comparingInt(t->t.queueRank<0?Integer.MAX_VALUE:t.queueRank));
        }
    }
    static void toggle(){
        if(on("wave")||index<0||index>=queue.size()-1)return;
        change(queue,index,on("shuffle"));saveQueue();
    }
}
