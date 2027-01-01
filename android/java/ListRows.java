package app.local.yandexmusicbld;

import java.util.*;
import java.util.function.BiFunction;
import static app.local.yandexmusicbld.Core.Track;

/** UI-owned indexes only. Never copy models, change server order, or hold
 * views and callbacks while a list is off screen. */
final class ListRows {
    private ListRows(){}

    // Resolve the visible song, not a row number that shifted when a sync
    // inserted or removed likes. Stay local on very large collections.
    static int anchor(List<Track> rows,String id,int position,int headers){
        if(rows.isEmpty()||position<headers||id==null||id.isEmpty())return position;
        int n=rows.size(),at=Math.min(n-1,position-headers);
        if(id.equals(rows.get(at).id))return headers+at;
        for(int d=1;d<=512&&(at>=d||at+d<n);d++){
            if(at>=d&&id.equals(rows.get(at-d).id))return headers+at-d;
            if(at+d<n&&id.equals(rows.get(at+d).id))return headers+at+d;
        }
        return headers+at;
    }

    static void filter(ArrayList<Track> rows,String[] terms){
        if(terms==null)rows.clear();
        else if(terms.length!=0)rows.removeIf(t->!t.matches(terms));
    }

    /** One unfiltered online order. The account library has a revision,
     * but the set of likes can be mutated in place, even at the same size. */
    static final class Likes {
        static final int LIMIT=32768;
        private final long revision,minutes;
        private final int sort;
        private final String[] ids;
        private final Track[] rows;
        Likes(long revision,int sort,Set<String> likes,List<Track> ordered,long minutes){
            this.revision=revision;this.sort=sort;this.minutes=minutes;
            ids=likes.toArray(new String[likes.size()]);
            rows=ordered.toArray(new Track[ordered.size()]);
        }
        boolean current(long version,int order,Set<String> likes){
            if(revision!=version||sort!=order||ids.length!=likes.size())return false;
            int at=0;
            for(String id:likes)if(!ids[at++].equals(id))return false;
            return true;
        }
        long restore(ArrayList<Track> out,String[] terms){
            out.clear();
            if(terms==null)return 0;
            if(terms.length==0){
                out.ensureCapacity(rows.length);
                Collections.addAll(out,rows);
                return minutes;
            }
            long duration=0;
            for(Track t:rows)if(t.matches(terms)){
                out.add(t);
                duration+=Math.max(0,t.ms);
            }
            return duration/60000;
        }
    }

    /** Remote search results and their ID index share one lifetime. Like
     * IndexedLibrary, use modCount for structural changes (including a
     * same-size clear/addAll restore), and handle replacement separately. */
    static final class Matches extends ArrayList<Track> {
        private Set<String> ids;
        private int indexed;
        void trimPages(){ids=null;}
        @Override public void clear(){super.clear();trimPages();}
        @Override public Track set(int slot,Track item){
            Track before=super.set(slot,item);trimPages();return before;
        }
        private Set<String> index(){
            if(ids==null||modCount!=indexed){
                ids=new HashSet<>();
                for(Track t:this)ids.add(t.id);
                indexed=modCount;
            }
            return ids;
        }
        boolean append(List<Track> page){
            Set<String> seen=index();
            int before=size();
            for(Track t:page)if(seen.add(t.id))add(t);
            indexed=modCount;
            return size()!=before;
        }
        Set<String> publish(ArrayList<Track> target){
            if(isEmpty())return Collections.emptySet();
            Set<String> seen=index();
            if(seen.size()==size())target.addAll(this);
            else{
                // Older restored lists may contain duplicate IDs.
                Set<String> added=new HashSet<>();
                for(Track t:this)if(added.add(t.id))target.add(t);
            }
            return seen;
        }
    }

    /** Keep one sorted tab only while its catalogue is displayed. Entries
     * are immutable. Compare by identity so an edited title is never stale. */
    static final class Order<T> {
        private Object[] input;
        private List<T> result;
        private int choice;
        void clear(){input=null;result=null;}
        private boolean same(List<T> items){
            if(input==null||input.length!=items.size())return false;
            int i=0;
            for(T item:items)if(input[i++]!=item)return false;
            return true;
        }
        List<T> apply(List<T> items,int order,BiFunction<List<T>,Integer,List<T>> sort){
            if(items.size()<2||items.size()>8192||order!=1&&order!=2){
                clear();return sort.apply(items,order);
            }
            if(order!=choice||!same(items)){
                result=sort.apply(items,order);
                input=items.toArray();
                choice=order;
            }
            return result;
        }
    }
}
