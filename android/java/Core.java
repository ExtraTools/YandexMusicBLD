package app.local.yandexmusicbld;

import android.content.*;
import android.net.Uri;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class Core {
    static { System.loadLibrary("gate"); }
    private static native byte[] dispatch(byte[] request);
    static native byte[] catalog(byte[] kind,byte[] input);
    static native long[] order(int count,int first,long seed);
    static String clean(String s) { return s==null ? "" : s.replace('\n',' ').replace('\t',' ').replace('\r',' ').replace('\0',' '); }
    static String call(String op, Object... args) {
        StringBuilder q=new StringBuilder("op\t").append(op).append('\n');
        for(int i=0;i<args.length;i+=2)
            q.append(args[i]).append('\t').append(clean(String.valueOf(args[i+1]))).append('\n');
        return new String(dispatch(q.toString().getBytes(StandardCharsets.UTF_8)),StandardCharsets.UTF_8);
    }
    static String journalLabels(String text){
        return new String(dispatch(("op\tlogLabels\n"+text).getBytes(StandardCharsets.US_ASCII)),StandardCharsets.UTF_8);
    }
    static String filterJournal(String text){
        return new String(dispatch(("op\tissues\n"+text).getBytes(StandardCharsets.US_ASCII)),StandardCharsets.US_ASCII);
    }
    static String timedText(String text) {
        if(text==null||text.length()>524288)return "";
        return new String(dispatch(("op\tlrc\n"+text).getBytes(StandardCharsets.UTF_8)),StandardCharsets.UTF_8);
    }
    static final class Track {
        final String id,title,artist,source,cover,format,albumId,artistId;
        final int ms;
        final long localBytes;
        private String searchable;
        private String published;
        private long relativeDay=Long.MIN_VALUE;
        String episodeDate(){
            java.time.LocalDate today=java.time.LocalDate.now();
            if(relativeDay!=today.toEpochDay()){
                published=episodeDay(look(5),today,java.time.ZoneId.systemDefault());
                relativeDay=today.toEpochDay();
            }
            return published;
        }
        static String episodeDay(String raw,java.time.LocalDate today,java.time.ZoneId zone){
            if(raw==null||raw.length()<10||raw.length()>40)return "";
            try{
                java.time.LocalDate date=raw.length()==10?java.time.LocalDate.parse(raw):
                    java.time.OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalDate();
                if(date.equals(today))return "Сегодня";
                if(date.equals(today.minusDays(1)))return "Вчера";
                return date.format(java.time.format.DateTimeFormatter.ofPattern(
                    date.getYear()==today.getYear()?"d MMMM":"d MMMM uuuu 'г.'",Locale.forLanguageTag("ru")));
            }catch(java.time.DateTimeException bad){return "";}
        }
        static String normalize(String text){
            return text.trim().toLowerCase(Locale.ROOT).replace('ё','е');
        }
        private static final String[] SHOW_ALL={};
        static String[] terms(String text){
            if(text==null||text.length()==0)return SHOW_ALL;
            if(text.length()>500)return null;
            String plan=call("searchTerms","q",normalize(text));
            if(plan.isEmpty())return SHOW_ALL;
            return plan.startsWith("+\t")?plan.substring(2).split("\t"):null;
        }
        boolean matches(String[] terms){
            if(terms==null)return false;
            if(terms.length==0)return true;
            if(searchable==null)searchable=normalize(artist+" "+title);
            for(String term:terms)if(!searchable.contains(term))return false;
            return true;
        }
        final String type,batch,style;
        final int queueRank;
        final boolean explicit;
        private static final String OLD_TAG="  🅴";
        Track atRank(int rank){
            return new Track(id,title,artist,source,cover,format,ms,albumId,artistId,type,batch,rank,explicit?1:0,style);
        }
        String look(int field){
            if(style.length()==0)return "";
            int start=0;
            while(field-->0){int end=style.indexOf('|',start);if(end<0)return "";start=end+1;}
            int next=style.indexOf('|',start);return style.substring(start,next<0?style.length():next);
        }
        boolean spoken(){return "podcast-episode".equals(type)||"audiobook".equals(type)||"fairy-tale".equals(type);}
        Track(String id,String t,String a,String src,String c,String f,int d){
            this(id,t,a,src,c,f,d,"","");
        }
        Track(String id,String t,String a,String src,String c,String f,int d,String album,String artistKey){
            this(id,t,a,src,c,f,d,album,artistKey,"","");
        }
        Track(String id,String t,String a,String src,String c,String f,int d,String album,String artistKey,String type,String batch){
            this(id,t,a,src,c,f,d,album,artistKey,type,batch,-1,0);
        }
        Track(String id,String t,String a,String src,String c,String f,int d,String album,String artistKey,String type,String batch,int rank,int warning){
            this(id,t,a,src,c,f,d,album,artistKey,type,batch,rank,warning,"");
        }
        Track(String id,String t,String a,String src,String c,String f,int d,String album,String artistKey,String type,String batch,int rank,int warning,String style){
            this.style=style;
            long fileLength=0;
            if(src.startsWith("content:")&&style.startsWith("||||")){
                try{fileLength=Long.parseLong(look(4));}catch(NumberFormatException ignored){}
            }
            this.localBytes=Math.max(0,fileLength);
            this.queueRank=rank;
            boolean legacy=warning<0&&src.startsWith("ym:")&&t.endsWith(OLD_TAG);
            this.explicit=warning==1||legacy;
            if(legacy)t=t.substring(0,t.length()-OLD_TAG.length());
            this.type=type;this.batch=batch;
            this.albumId=album;this.artistId=artistKey;
            this.id=id; title=clean(t); artist=clean(a); source=src; cover=c;format=f;ms=d;
        }
        static Track document(String uri,String title,String artist,String label,int duration,long bytes){
            // Preserve the on-disk row layout and read older document entries unchanged.
            return new Track(uri,title,artist,uri,"",label,duration,"","","","",-1,0,bytes>0?"||||"+bytes:"");
        }
        boolean local(){return source.startsWith("content:");}
        boolean sameSong(Track t){
            return t==this||t!=null&&ms==t.ms&&explicit==t.explicit&&id.equals(t.id)&&source.equals(t.source)
                &&title.equals(t.title)&&artist.equals(t.artist)&&cover.equals(t.cover)&&format.equals(t.format)
                &&albumId.equals(t.albumId)&&artistId.equals(t.artistId)&&type.equals(t.type)&&style.equals(t.style);
        }
        JSONArray json(){return new JSONArray().put(id).put(title).put(artist).put(source).put(cover).put(format).put(ms).put(albumId).put(artistId).put(type).put(batch).put(explicit?1:0).put(style);}
        Track(JSONArray a){ this(a.optString(0),a.optString(1),a.optString(2),a.optString(3),a.optString(4),a.optString(5),a.optInt(6),a.optString(7),a.optString(8),a.optString(9),a.optString(10),-1,a.optInt(11,-1),a.optString(12)); }
    }
    // A worker can construct a snapshot before handing it to the UI thread.
    // Once published, an index is immutable. A mutation invalidates only
    // this list, even if a different snapshot still shares the index.
    static final class IndexedLibrary extends ArrayList<Track>{
        private Map<String,Track> byId;
        private int indexedAt,local;
        @Override public Track set(int slot,Track item){
            Track before=super.set(slot,item);forgetIndex();return before;
        }
        void forgetIndex(){byId=null;}
        private void ensureIndex(){
            if(byId!=null&&indexedAt==modCount)return;
            byId=new HashMap<>((int)(size()/0.75)+1);local=0;
            for(Track t:this){byId.put(t.id,t);if(t.local())local++;}
            indexedAt=modCount;
        }
        void prepareIndex(){ensureIndex();}
        void adopt(IndexedLibrary from){
            if(from==this)return;
            from.ensureIndex();
            clear();addAll(from);
            byId=from.byId;local=from.local;indexedAt=modCount;
        }
        Track lookup(String id){ensureIndex();return byId.get(id);}
        int deviceCount(){ensureIndex();return local;}
    }
    static final IndexedLibrary library=new IndexedLibrary();
    static final List<Track> history=new ArrayList<>(), queue=new ArrayList<>(), results=new ArrayList<>();
    static final Set<String> likes=new LinkedHashSet<>();
    static SharedPreferences prefs;
    static Context app;
    static int index=-1;
    static Track current(){return index>=0&&index<queue.size()?queue.get(index):null;}
    static String get(String k){return prefs.getString(k,"");}
    static boolean on(String key){return get(key).equals("1");}
    static void put(String k,String v){prefs.edit().putString(k,v).apply();}
    static int number(String k,int d){try{return Integer.parseInt(get(k));} catch(Exception e){return d;}}
    static String dump(List<Track> items) {
        JSONArray array=new JSONArray();
        for(Track t:items) array.put(t.json());
        return array.toString();
    }
    static void load(List<Track> items,String name){
        if(Store.read(name,items))return;
        try {
            JSONArray a=new JSONArray(get(name));
            for(int i=0;i<a.length();i++)items.add(new Track(a.getJSONArray(i)));
        } catch(JSONException ignored){}
    }
    static void init(Context c){boot(c);Startup.finish();}
    static void boot(Context c){
        if(prefs!=null)return;
        app=c.getApplicationContext();
        prefs=app.getSharedPreferences("bld",0);
        Journal.install();
        for(String k:new String[]{"motion","transitions","covers","autonext","autowave","resume","diagnostics","seamless"})if(!prefs.contains(k))put(k,"1");
        Journal.booted();
    }
    static void saveLibrary(){Store.saveLibrary();}
    static long lineupRevision;
    static void saveQueue(){
        lineupRevision++;
        Journal.event("queue_changed",queue.size(),new TraceLine().n("index",index).n("revision",lineupRevision));
        Store.writeUser("queue",queue);
        put("index",""+index);
        if(Playback.self!=null)Playback.self.editedQueue();
    }
    static void persistLikes(){
        prefs.edit().putString("likedOrder",new JSONArray(likes).toString()).remove("likes").apply();
        UserLibrary.rememberLikes();
    }
    static int localCount(){return library.deviceCount();}
    static void heard(Track t){
        if(t==null)return;
        if(!history.isEmpty()&&history.get(0).id.equals(t.id))return;
        history.removeIf(x->x.id.equals(t.id));history.add(0,t);
        if(history.size()>160)history.subList(160,history.size()).clear();
        Store.writeUser("history",history);update();
    }
    static void enqueue(Track t,boolean next){
        if(queue.isEmpty()||index<0){select(Collections.singletonList(t),0,false);return;}
        queue.add(next?index+1:queue.size(),new Track(t.json()));
        saveQueue();
    }
    static void removeQueued(Track t,int at){
        if(at<0||at==index||at>=queue.size()||queue.get(at)!=t)return;
        queue.remove(at);if(at<index)index--;
        saveQueue();
    }
    static void merge(Collection<Track> items,boolean first){
        LinkedHashMap<String,Track> indexMap=new LinkedHashMap<>();
        if(first)for(Track t:items)indexMap.put(t.id,t);
        for(Track t:library)indexMap.putIfAbsent(t.id,t);
        if(!first)for(Track t:items)indexMap.put(t.id,t);
        library.clear();library.addAll(indexMap.values());
    }
    static void add(Track t){library.removeIf(x->x.id.equals(t.id));library.add(0,t);}
    static void mergeCloud(Collection<Track> items){
        if(!Net.signed())return;
        for(Track t:items){
            if(t.sameSong(library.lookup(t.id)))continue;
            merge(items,false);
            List<Track> saved=new ArrayList<>(Math.max(0,library.size()-localCount()));
            for(Track song:library)if(!song.local())saved.add(song);
            Store.writeUser("library",saved);
            return;
        }
    }
    static void select(List<Track> items,int pos,boolean radio){
        select(items,pos,radio,0);
    }
    static long playRevision;
    // In-memory only. Editing or replacing the queue ends preview mode.
    static long previewRevision=-1;
    static boolean previewing(){return previewRevision==lineupRevision;}
    static void selectPreview(List<Track> songs,String from){
        if(songs.isEmpty())return;
        selectOrdered(songs,0,false,0,from,true);
        previewRevision=lineupRevision;
    }
    static void select(List<Track> items,int pos,boolean radio,int seek){
        select(items,pos,radio,seek,call("origin","radio",radio?1:0));
    }
    static void select(List<Track> items,int pos,boolean radio,int seek,String source){
        selectOrdered(items,pos,radio,seek,source,false);
    }
    static void selectOrdered(List<Track> items,int pos,boolean radio,int seek,String source,boolean ordered){
        selectQueue(items,pos,radio,seek,source,ordered,true);
    }
    static void selectQueue(List<Track> items,int pos,boolean radio,int seek,String source,boolean ordered,boolean autoplay){
        if(pos<0||pos>=items.size())return;
        boolean shuffle=!ordered&&!radio&&!source.equals("keep")&&on("shuffle")&&items.size()>1;
        List<Track> snapshot=shuffle?QueueOrder.permute(items,pos):new ArrayList<>(items);
        if(shuffle)pos=0;
        Playback.discardSeek();playRevision++;lineupRevision++;queue.clear();queue.addAll(snapshot);index=pos;
        Store.writeUser("queue",queue);
        SharedPreferences.Editor state=prefs.edit();
        if(!"keep".equals(source))state.putString("origin",source);
        state.putString("index",String.valueOf(pos)).putString("elapsed",Integer.toString(Math.max(0,seek))).putString("wave",radio?"1":"0").apply();
        if(autoplay)send("start");
    }
    // Do not reshuffle, rebuild the queue or replace the source when tapping
    // a specific occurrence of a song (there may be duplicate IDs).
    static void jumpTo(int at){
        if(at<0||at>=queue.size())return;
        if(index==at&&Playback.self!=null&&Playback.self.ready()){
            Playback.seek(0);
            if(!Playback.playing())send("toggle");
            return;
        }
        Playback.discardSeek();index=at;playRevision++;
        prefs.edit().putString("index",Integer.toString(index)).putString("elapsed","0").apply();
        send("start");
    }
    static void send(String action){
        Intent i=new Intent(app,Playback.class).setAction(action);
        if(current()==null)return;
        // A skip at the end of a dormant queue can be a no-op. It is
        // initiated by a visible activity and must not promise a new FGS.
        boolean skip="next".equals(action)||"prev".equals(action)||"dislike".equals(action);
        if(Playback.self!=null||skip)app.startService(i);else app.startForegroundService(i);
    }
    interface ScreenUpdates { void refresh(boolean rebuild); }
    static ScreenUpdates listener;
    private static boolean due,layoutDirty;
    static void update(){requestFrame(true);}
    static void updateTransport(){requestFrame(false);}
    private static void requestFrame(boolean rebuild){
        if(listener==null)return;
        // A queue, library or screen change always wins over a simultaneous seek.
        layoutDirty|=rebuild;
        if(due)return;
        due=true;android.view.Choreographer.getInstance().postFrameCallback(when->{
            boolean full=layoutDirty;layoutDirty=false;due=false;
            if(listener!=null)listener.refresh(full);
        });
    }
    static void moveQueued(int from,int to){
        String newIndex=call("queueEdit","count",queue.size(),"from",from,"to",to,"at",index);
        if("ignore".equals(newIndex))return;
        Track moved=queue.remove(from);queue.add(to,moved);index=Integer.parseInt(newIndex);saveQueue();update();
    }
    static String clock(int ms){int s=Math.max(0,ms)/1000;return String.format(Locale.ROOT,"%d:%02d",s/60,s%60);}
}
