package app.local.yandexmusicbld;
import java.util.*;
import android.os.Bundle;
import static app.local.yandexmusicbld.Core.*;

/** See list-rows.sh. Deterministic identity, ordering and work-count checks. */
public final class ListRowsTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static final Main main=new Main();
    private static void likes(boolean verify){
        for(int i=0;i<12000;i++){
            Track t=new Track(i, "Группа "+(i%151),60000);
            likes.add(t.id);library.add(t);
        }
        main.page="likes";
        main.sort=2;
        library.reads=0;
        for(int i=0;i<5;i++){
            main.listQueries.put("likes",i%2==0?"":"Группа 150");
            main.filter();
            check(main.visible.size()==(i%2==0?12000:79),"like count");
            check(main.totalMinutes==main.visible.size(),"duration");
            if(i%2==1)check(main.visible.get(1)==library.get(301),"stable tie order");
        }
        System.out.println("likes=12000 passes=5 library_lookups="+library.reads+" sorts="+main.visible.sorts+
                " comparisons="+main.visible.comparisons);
        if(verify)check(library.reads==12000&&main.visible.sorts==1,"repeated lookups/sorts");
        current=library.get(9000);
        check(main.listAction()[0].equals("1"),"current liked song");
        likes.remove("0");likes.add("0");
        main.filter();
        check(main.visible.get(0)==library.get(151),"same-size reorder");
        Track fresh=new Track(151,"A",120000);
        library.set(151,fresh);main.filter();
        check(main.visible.get(0)==fresh&&main.totalMinutes==12001,"same-size replacement");
        main.sort=1;main.filter();
        check(main.visible.get(0)==library.get(0),"reverse order");
        Net.epoch++;
        library.reads=0;main.filter();
        check(library.reads==12000,"account switch reused prior rows");
        offline=true;
        Offline.saved.add("3");
        main.filter();
        check(main.visible.equals(Collections.singletonList(library.get(3))),"offline selection");
        check(main.listAction()[0].equals("0"),"current song not available");
        Offline.saved.clear();Offline.saved.add("4");main.filter();
        check(main.visible.equals(Collections.singletonList(library.get(4))),"download changed");
        offline=false;main.filter();check(main.visible.size()==12000,"reconnected");
    }
    private static void listing(){
        main.page="listing";main.listQueries.put("listing","A");
        Track a=new Track(600,"A",30000),b=new Track(600,"A",60000),c=new Track(601,"X",15000);
        Collections.addAll(results,a,c,b,a);
        for(int sort=0;sort<=5;sort++){
            ArrayList<Track> old=new ArrayList<>(results);
            Main.sortRows(old,sort,false);
            old.removeIf(t->!t.title.contains("A"));
            main.sort=sort;main.filter();
            check(main.visible.equals(old)&&main.totalMinutes==2,"occurrence identity for order "+sort);
        }
    }
    private static void search(){
        main.page="search";main.query="Группа 11";
        main.searchPanel.reset();
        Track server=new Track(11,"Группа 11",1000),recent=new Track(110,"Группа 110",2000);
        Collections.addAll(main.matches,server,server);
        Collections.addAll(history,recent,server,recent);
        main.filter();
        check(main.visible.get(0)==server&&main.visible.get(1)==recent,"remote/history/library precedence");
        Set<String> seen=new HashSet<>();
        for(Track t:main.visible)check(seen.add(t.id)&&t.title.contains(main.query),"duplicate or non-match");
        offline=true;Offline.saved.clear();Offline.saved.add("110");main.filter();
        check(main.visible.equals(Collections.singletonList(recent)),"offline search");
        offline=false;
    }
    private static void pages(){
        ListRows.Matches output=new ListRows.Matches();
        for(int page=0;page<20;page++){
            List<Track> chunk=library.subList(200*page,200*page+200);
            check(output.append(chunk),"new page");
            check(!output.append(chunk),"duplicate page");
        }
        check(output.equals(library.subList(0,4000)),"server order");
        output.trimPages();
        check(!output.append(library.subList(100,300)),"restored IDs");
        output.clear();
        check(output.append(library.subList(300,500)),"new query");
        output.set(0,library.get(500));
        check(!output.append(Collections.singletonList(library.get(500))),"set kept old index");
        check(output.append(Collections.singletonList(library.get(300))),"set hid previous ID");
        output.remove(0);output.add(library.get(501));
        check(!output.append(Collections.singletonList(library.get(501))),"remove/add kept old index");
        output.clear();output.addAll(library.subList(600,801));
        ArrayList<Track> visible=new ArrayList<>();
        Set<String> ids=output.publish(visible);
        check(visible.equals(output)&&ids.contains("600")&&!ids.contains("501"),"same-size restored IDs");
    }
    private static Main restored(Bundle state,ScreenMemory memory){
        Main next=new Main();
        ScreenMemory.restore(next,state,memory);next.filter();
        return next;
    }
    private static void rotation(){
        Main first=new Main();
        first.page="search";first.query="unique query";
        Track hit=new Track(30000,"Server result",500);
        first.matches.append(Collections.singletonList(hit));
        first.searchPanel.sections="album";first.searchPanel.next=2;first.searchPanel.pages=6;
        Bundle state=new Bundle();
        ScreenMemory.save(first,state);
        ScreenMemory memory=new ScreenMemory(first);
        Main second=restored(state,memory);
        check(second.query.equals(first.query)&&second.searchPanel.next==2&&second.searchPanel.pages==6
                &&second.searchPanel.sections.equals("album")&&second.visible.equals(first.matches),"rotation");
        check(!second.matches.append(first.matches),"restored page deduplication");
        Net.account="different";
        check(restored(state,memory).matches.isEmpty(),"uid changed");
        Net.account="original";Net.epoch++;
        check(restored(state,memory).matches.isEmpty(),"epoch changed after save");
        Main stale=restored(state,new ScreenMemory(first));
        check(stale.matches.isEmpty()&&stale.visible.isEmpty()&&stale.query.isEmpty()
                &&stale.searchPanel.next==0&&stale.searchPanel.pages==0&&stale.searchPanel.sections.isEmpty(),
                "epoch changed before save");
        first.filter();
        check(first.matches.isEmpty()&&first.visible.isEmpty()&&first.searchPanel.sections.isEmpty()
                &&first.searchPanel.next==0,"old account appeared during filtering");
    }
    private static void playlists(){
        ListRows.Order<Track> order=new ListRows.Order<>();
        List<Track> rows=new ArrayList<>(library.subList(200,1000));
        int[] sorts={0};
        java.util.function.BiFunction<List<Track>,Integer,List<Track>> sort=(items,choice)->{
            sorts[0]++;
            List<Track> copy=new ArrayList<>(items);
            Main.sortRows(copy,choice,false);
            return copy;
        };
        List<Track> initial=order.apply(rows,2,sort);
        check(initial==order.apply(rows.subList(0,rows.size()),2,sort)&&sorts[0]==1,"unchanged tab");
        Collections.swap(rows,1,2);
        check(initial!=order.apply(rows,2,sort),"reordered tab");
        order.apply(rows,1,sort);order.clear();order.apply(rows,1,sort);
        check(sorts[0]==4,"sort change and trim");
    }
    public static void main(String[] args){
        boolean verify="check".equals(args[0]);
        likes(verify);listing();search();
        if(verify){
            pages();playlists();rotation();
            List<Track> rows=new ArrayList<>(library.subList(0,2000));
            String id=rows.get(127).id;
            rows.remove(2);
            check(ListRows.anchor(rows,id,128,1)==127,"shifted favorite with header");
            rows.add(0,library.get(2100));rows.add(0,library.get(2101));
            check(ListRows.anchor(rows,id,127,1)==129,"new likes above anchor");
            check(ListRows.anchor(rows,id,0,1)==0,"keep expanded header");
            check(ListRows.anchor(rows,"missing",9999,1)==2001,"removed anchor clamped");
            check(ListRows.anchor(rows,id,1700,0)==1700,"bound restore work");
        }
        System.out.println("List rows OK");
    }
}

class Core {
    static boolean offline;
    static Track current;
    static Track current(){return current;}
    static final class Track {
        final String id,title,artist;
        final int ms;
        Track(int id,String name,int ms){this.id=""+id;this.title=name;this.artist=name;this.ms=ms;}
        static String[] terms(String text){return text.isEmpty()?new String[0]:new String[]{text};}
        boolean matches(String[] terms){return terms.length==0||title.contains(terms[0]);}
        boolean local(){return false;}
    }
    static final class Library extends ArrayList<Track> {
        int reads;
        long replacements;
        Track lookup(String id){reads++;return get(Integer.parseInt(id));}
        public Track set(int i,Track t){replacements++;return super.set(i,t);}
        long revision(){return ((long)modCount<<32)+replacements;}
    }
    static final Library library=new Library();
    static final Set<String> likes=new LinkedHashSet<>();
    static final List<Track> queue=new ArrayList<>(),results=new ArrayList<>(),history=new ArrayList<>();
}
class Screen extends Core {
    String page="",query="";
    int index,queueFrom,sort;
    long totalMinutes;
    static final class Visible extends ArrayList<Track> {
        int sorts,comparisons;
        public void sort(Comparator<? super Track> comparator){
            sorts++;
            super.sort((a,b)->{comparisons++;return comparator.compare(a,b);});
        }
    }
    final Visible visible=new Visible();
    final ListRows.Matches matches=new ListRows.Matches();
    final Map<String,String> listQueries=new HashMap<>(),anchors=new HashMap<>();
    final Screen rsSaved=this,browse=this,news=this,words=this,landing=this,downloads=this;
    final SearchStub searchPanel=new SearchStub(this);
    String tab="";
    int activeBand;
    boolean issuesOnly,audioOnly,timingsOnly;
    LoginPanel signIn;
    final Map<String,Integer> positions=new HashMap<>(),offsets=new HashMap<>();
    final Deque<String> stack=new ArrayDeque<>();
    void remember(){}
    void save(Bundle state){}
    void restore(Object memory){}
    String section="",entity="",entityId="",owner="";
    String get(String key){return "";}
    boolean on(String key){return "offline".equals(key)&&offline;}
    int number(String key,int fallback){return sort;}
    boolean likesOffline(){return offline;}
    boolean immersiveQueue(){return false;}
    boolean enabled(){return false;}
    boolean hasArtist(){return false;}
    void trimOrder(){}
    boolean prepare(Offline.Totals totals,int sort){throw new AssertionError();}
    void snapshot(List<Track> rows){throw new AssertionError();}
    String call(String op,Object... args){
        if(op.equals("listControl"))return String.valueOf(args[7]);
        if(!op.equals("filter"))throw new AssertionError();
        switch(page){
            case "likes":return offline?"localLikes":"likes";
            case "listing":return "remote";
            case "search":return "search";
            default:return "none";
        }
    }
}
class SearchFields extends Core {
    final Screen host;
    int owner=Net.epoch,next,pages;
    boolean expanded,error,loading;
    String sections="";
    SearchFields(Screen screen){host=screen;}
    void stop(){}
    void clearLocal(){}
    List<Track> local(String[] terms){
        List<Track> out=new ArrayList<>();
        for(Track t:library)if(t.matches(terms))out.add(t);
        return out;
    }
}
class Browse {static class Memory {Memory(Screen screen){}}}
class Landing extends Browse {}
class News extends Browse {}
class RsInlineLyrics extends Browse {}
class LoginPanel {}
final class Net {
    static int epoch;
    static String account="original";
    static String uid(){return account;}
    static boolean signed(){return true;}
}
final class NowPlaying {static String[] origin(){return new String[]{"","",""};}}
final class Playback {static boolean playing(){return true;}}
final class LibrarySearch {static final int ASYNC_AT=512;}
final class Offline {
    static class Totals {}
    static final Set<String> saved=new HashSet<>();
    static Totals deviceRows(ArrayList<Track> rows){throw new AssertionError();}
    static boolean saved(Track t){return saved.contains(t.id);}
    static boolean playable(Track t){return saved(t);}
}
