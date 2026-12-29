package app.local.yandexmusicbld;

import android.media.MediaDescription;
import android.media.session.MediaSession;
import java.util.ArrayList;
import static app.local.yandexmusicbld.Core.*;

// Only a bounded slice goes through Binder. No URIs, local paths, private
// storage IDs or access credentials are exposed to media controllers.
final class SessionQueue {
    private long revision=-1L,base=1L,limit=1L;
    private int first,end,selected=-1;
    private static String label(String s){
        if(s.length()<=256)return s;
        int n=Character.isHighSurrogate(s.charAt(254))?254:255;
        return s.substring(0,n)+"…";
    }
    long publish(MediaSession session){
        if(selected==index&&revision==lineupRevision)return base+index;
        String[] bounds=call("mediaWindow","at",index,"count",queue.size()).split("\t");
        if(bounds.length!=2)return MediaSession.QueueItem.UNKNOWN_ID;
        int from=Integer.parseInt(bounds[0]),to=Integer.parseInt(bounds[1]);
        selected=index;
        if(from==first&&to==end&&revision==lineupRevision)return base+index;
        if(revision!=lineupRevision){
            base=limit;
            limit+=queue.size()+1L;
        }
        ArrayList<MediaSession.QueueItem> items=new ArrayList<>(to-from);
        for(int i=from;i<to;i++){
            Track t=queue.get(i);
            long id=base+i;
            MediaDescription description=new MediaDescription.Builder().setMediaId(Long.toString(id))
                .setTitle(label(t.title)).setSubtitle(label(t.artist)).build();
            items.add(new MediaSession.QueueItem(description,id));
        }
        session.setQueue(items);
        first=from;end=to;revision=lineupRevision;
        return base+index;
    }
    int resolve(long id){
        if(revision!=lineupRevision||id<base+first||id>=base+end)return -1;
        int target=(int)(id-base);
        if(target<0||target>=queue.size())return -1;
        boolean offline=on("offline");
        String picked=call("mediaCommand","action","jump","current",1,"offset",target-first,"first",first,
            "size",end-first,"count",queue.size(),"offline",offline?1:0,
            "playable",!offline||Offline.playable(queue.get(target))?1:0);
        return picked.isEmpty()?-1:Integer.parseInt(picked);
    }
}
