package app.local.yandexmusicbld;

import android.media.MediaDescription;
import android.media.session.MediaSession;
import java.util.ArrayList;
import static app.local.yandexmusicbld.Core.*;

// Only a bounded slice goes through Binder. No URIs, local paths, private
// storage IDs or access credentials are exposed to media controllers.
final class SessionQueue {
    private long revision=-1L,base=1L,limit=1L;
    private int first,end;
    private ArrayList<MediaSession.QueueItem> published;
    private static String label(String s){
        if(s.length()<=256)return s;
        int n=Character.isHighSurrogate(s.charAt(254))?254:255;
        return s.substring(0,n)+"…";
    }
    long publish(MediaSession session){
        // Binder already has these immutable items. Move the active id in
        // PlaybackState and slide the window only as a boundary approaches.
        // Keep four previous and eight following songs where they exist.
        boolean same=revision==lineupRevision&&published!=null;
        if(same&&index>=first&&index<end&&(first==0||index-first>=4)
                &&(end==queue.size()||end-index>8))return base+index;
        String[] bounds=call("mediaWindow","at",index,"count",queue.size()).split("\t");
        if(bounds.length!=2)return MediaSession.QueueItem.UNKNOWN_ID;
        int from=Integer.parseInt(bounds[0]),to=Integer.parseInt(bounds[1]);
        if(same&&from==first&&to==end)return base+index;
        if(!same){
            base=limit;
            limit+=queue.size()+1L;
        }
        ArrayList<MediaSession.QueueItem> items=new ArrayList<>(to-from);
        for(int i=from;i<to;i++){
            if(same&&i>=first&&i<end){
                items.add(published.get(i-first));
                continue;
            }
            Track t=queue.get(i);
            long id=base+i;
            MediaDescription description=new MediaDescription.Builder().setMediaId(Long.toString(id))
                .setTitle(label(t.title)).setSubtitle(label(t.artist)).build();
            items.add(new MediaSession.QueueItem(description,id));
        }
        session.setQueue(items);
        first=from;end=to;revision=lineupRevision;published=items;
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
