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
    // These Blood policies have no state beyond the supplied viewport and
    // options. Keep their answers across redraws and returns. Network data,
    // page contents, playback decisions and user input never go in this LRU.
    private static final android.util.LruCache<String,String> layouts=new android.util.LruCache<>(64);
    static void trimLayouts(){layouts.evictAll();}
    private static boolean layoutPolicy(String op){
        switch(op){
            case "rsChrome":case "rsWave":case "motion":case "entityLayout":
            case "filter":case "saveLabel":return true;
            default:return false;
        }
    }
    static String call(String op, Object... args) {
        StringBuilder q=new StringBuilder(24+args.length*9).append("op\t").append(op).append('\n');
        for(int i=0;i<args.length;i+=2)
            q.append(args[i]).append('\t').append(clean(String.valueOf(args[i+1]))).append('\n');
        String input=q.toString();
        boolean keep=layoutPolicy(op)&&input.length()<=384&&input.indexOf('/')<0;
        if(keep){
            String saved=layouts.get(input);
            if(saved!=null)return saved;
        }
        String result=new String(dispatch(input.getBytes(StandardCharsets.UTF_8)),StandardCharsets.UTF_8);
        if(keep&&result.length()<=512)layouts.put(input,result);
        return result;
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
        private volatile String searchable;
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
        // Initialise the locale data only on screens that use calendar dates.
        private static final class Dates {
            static final Locale RU=Locale.forLanguageTag("ru");
            static final java.time.format.DateTimeFormatter MONTH=java.time.format.DateTimeFormatter.ofPattern("d MMMM",RU);
            static final java.time.format.DateTimeFormatter YEAR=java.time.format.DateTimeFormatter.ofPattern("d MMMM uuuu 'г.'",RU);
        }
        static String episodeDay(String raw,java.time.LocalDate today,java.time.ZoneId zone){
            if(raw==null||raw.length()<10||raw.length()>40)return "";
            try{
                java.time.LocalDate date=raw.length()==10?java.time.LocalDate.parse(raw):
                    java.time.OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalDate();
                if(date.equals(today))return "Сегодня";
                if(date.equals(today.minusDays(1)))return "Вчера";
                return date.format(date.getYear()==today.getYear()?Dates.MONTH:Dates.YEAR);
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
            String text=searchable;
            if(text==null)searchable=text=normalize(artist+" "+title);
            for(String term:terms)if(!text.contains(term))return false;
            return true;
        }
        final String type,batch,style;
        final int queueRank;
        final boolean explicit;
        private static final String OLD_TAG="  🅴";
        // A queue occurrence has independent identity and shuffle rank.
        // Text, local file size and other immutable metadata are already
        // validated. No JSON round trip or URI parsing is needed here.
        private Track(Track t,int rank){
            id=t.id;title=t.title;artist=t.artist;source=t.source;cover=t.cover;
            format=t.format;ms=t.ms;albumId=t.albumId;artistId=t.artistId;
            type=t.type;batch=t.batch;style=t.style;localBytes=t.localBytes;
            explicit=t.explicit;queueRank=rank;searchable=t.searchable;
        }
        Track atRank(int rank){
            return new Track(this,rank);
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
        private int replacements;
        long revision(){return ((long)modCount<<32)|(replacements&0xffffffffL);}
        void forgetIndex(){byId=null;replacements++;}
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
    // The main looper owns this set. Startup and sync can hand over a complete
    // ordered set once their worker has finished with it. Never retain this
    // reference across callbacks or pass the live collection to a worker.
    static Set<String> likes=new LinkedHashSet<>();
    static SharedPreferences prefs;
    static Context app;
    static int index=-1;
    static Track current(){return index>=0&&index<queue.size()?queue.get(index):null;}
    static String get(String k){return prefs.getString(k,"");}
    static boolean on(String key){return get(key).equals("1");}
    static void put(String k,String v){prefs.edit().putString(k,v).apply();}
    static int number(String k,int d){
        String value=get(k);if(value.isEmpty())return d;
        try{return Integer.parseInt(value);}catch(NumberFormatException e){return d;}
    }
    static String dump(List<Track> items) {
        JSONArray array=new JSONArray();
        for(Track t:items) array.put(t.json());
        return array.toString();
    }
    static void load(List<Track> items,String name){
        if(Store.read(name,items))return;
        String old=get(name);
        if(old.isEmpty())return;
        try {
            JSONArray a=new JSONArray(old);
            for(int i=0;i<a.length();i++)items.add(new Track(a.getJSONArray(i)));
        } catch(JSONException ignored){}
    }
    static void boot(Context c){
        if(prefs!=null)return;
        app=c.getApplicationContext();
        prefs=app.getSharedPreferences("bld",0);
        // A retired palette must not select a different screen layout after an upgrade.
        if("blood".equals(get("theme")))put("theme",on("amoled")?"amoled":"dark");
        Journal.install(app);
        SharedPreferences.Editor defaults=null;
        for(String k:new String[]{"motion","transitions","covers","autonext","autowave","resume","diagnostics","seamless","preload"}){
            if(prefs.contains(k))continue;
            if(defaults==null)defaults=prefs.edit();
            defaults.putString(k,"1");
        }
        if(defaults!=null)defaults.apply();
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
        new UserLibrary.Favorites(likes).save();
    }
    static int localCount(){return library.deviceCount();}
    static long historyRevision;
    static void heard(Track t){
        if(t==null)return;
        if(!history.isEmpty()&&history.get(0).id.equals(t.id))return;
        history.removeIf(x->x.id.equals(t.id));history.add(0,t);
        if(history.size()>160)history.subList(160,history.size()).clear();
        Store.writeUser("history",history);historyRevision++;updateTransport();
    }
    static void enqueue(Track t,boolean next){
        if(queue.isEmpty()||index<0){select(Collections.singletonList(t),0,false);return;}
        queue.add(next?index+1:queue.size(),t.atRank(-1));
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
    static boolean mergeCloud(Collection<Track> items){
        if(!Net.signed())return false;
        for(Track t:items){
            if(t.sameSong(library.lookup(t.id)))continue;
            merge(items,false);
            List<Track> saved=new ArrayList<>(Math.max(0,library.size()-localCount()));
            for(Track song:library)if(!song.local())saved.add(song);
            Store.writeUser("library",saved);
            return true;
        }
        return false;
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
        selectQueue(items,pos,radio,seek,source,ordered,autoplay,Journal.now());
    }
    static void selectQueue(List<Track> items,int pos,boolean radio,int seek,String source,boolean ordered,boolean autoplay,long issued){
        if(pos<0||pos>=items.size())return;
        boolean shuffle=!ordered&&!radio&&!source.equals("keep")&&on("shuffle")&&items.size()>1;
        Playback.discardSeek();playRevision++;lineupRevision++;
        if(shuffle||!Store.reuseSelection(items)){
            List<Track> snapshot=shuffle?QueueOrder.permute(items,pos):new ArrayList<>(items);
            if(shuffle)pos=0;
            queue.clear();queue.addAll(snapshot);
            Store.writeSelection(snapshot);
        }
        index=pos;
        SharedPreferences.Editor state=prefs.edit();
        if(!"keep".equals(source))state.putString("origin",source);
        state.putString("index",String.valueOf(pos)).putString("elapsed",Integer.toString(Math.max(0,seek))).putString("wave",radio?"1":"0").apply();
        if(autoplay)send("start",issued);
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
    static void send(String action){send(action,Journal.now());}
    static void send(String action,long issued){
        Intent i=new Intent(app,Playback.class).setAction(action).putExtra(Playback.ISSUED,issued)
            .putExtra(Playback.SELECTION,playRevision);
        if(current()==null)return;
        if("start".equals(action)){
            FirstWave.selected(current());
        }
        // Skips and stops can be no-ops. Only a cold play request promises
        // Android a foreground service, even if its selection later changes.
        boolean launch=Playback.self==null&&("start".equals(action)||"toggle".equals(action));
        try{
            if(launch)app.startForegroundService(i.putExtra(Playback.FOREGROUND_START,true));
            else app.startService(i);
        }catch(IllegalStateException|SecurityException denied){
            Journal.error("service_start_failed",denied);
            Playback.error="Android ограничил запуск плеера. Нажми «Играть» в приложении";
            update();
        }
    }
    // Independent signals can arrive in the same frame during startup.
    // Keep them all. A full invalidation always wins over selective binding.
    static final int UI_SIZES=1,UI_LIKES_SYNC=2,UI_RECOMMENDATIONS=4,
        UI_AVATAR=8,UI_RELEASES=16,UI_LIKED=32,UI_TRANSPORT=64,UI_FULL=128;
    // Queue status only. A committed or removed audio file still changes
    // playable rows and offline filters, so Offline requests UI_FULL.
    static final int UI_TRANSFERS=256;
    interface ScreenUpdates { void refresh(int changes); }
    static ScreenUpdates listener;
    private static int pendingUi;
    static long layoutRevision;
    static void updateSizes(){updatePart(UI_SIZES);}
    static void update(){layoutRevision++;updatePart(UI_FULL);}
    static void updateTransport(){updatePart(UI_TRANSPORT);}
    static void updateTransfers(){updatePart(UI_TRANSFERS);}
    static void updatePart(int changes){
        if(listener==null){
            // No foreground target. Rebind the next time it becomes visible.
            if((changes&~(UI_FULL|UI_SIZES|UI_TRANSPORT))!=0)layoutRevision++;
            return;
        }
        boolean scheduled=pendingUi!=0;
        pendingUi|=changes;
        if(scheduled)return;
        android.view.Choreographer.getInstance().postFrameCallback(when->{
            int flags=pendingUi;
            pendingUi=0;
            if(listener!=null)listener.refresh(flags);
            else if((flags&~(UI_FULL|UI_SIZES|UI_TRANSPORT))!=0)layoutRevision++;
        });
    }
    static void moveQueued(int from,int to){
        String newIndex=call("queueEdit","count",queue.size(),"from",from,"to",to,"at",index);
        if("ignore".equals(newIndex))return;
        Track moved=queue.remove(from);queue.add(to,moved);index=Integer.parseInt(newIndex);saveQueue();update();
    }
    static String clock(int ms){
        int s=Math.max(0,ms)/1000,seconds=s%60;
        return (s/60)+(seconds<10?":0":":")+seconds;
    }
}
