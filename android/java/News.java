package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.text.*;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import android.text.style.*;
import android.text.method.LinkMovementMethod;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class News {
    private static final String FEED="https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/main/announcement-v2.json";
    private static final String WINDOWS="https://github.com/ExtraTools/YandexMusicBLD/releases";
    private static final ExecutorService serial=Workers.pool("news",1);
    private static final ExecutorService live=Workers.pool("news-watch",1);
    private static final ExecutorService closer=Workers.pool("news-close",1);
    private static final long MAX_AGE=7L*24*60*60*1000;
    private static final long REFRESH=20*60_000L,RETRY=3*60_000L;
    private final Main host;
    private final Runnable poll=()->check(false),transition=this::recheck;
    private final UpdateMirror.WatchDelay cooldown=new UpdateMirror.WatchDelay();
    private UpdateMirror.Watch watch;
    private String revision=UpdateMirror.UNKNOWN;
    private boolean fetching,manualPending;
    private String manualPage="";
    private volatile int generation;
    private long next;
    private Snapshot latest;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback observer;
    private Network network;
    private Dialog pop;
    private boolean scheduled,fromUpdates,touching,needsDraw;
    private final Set<String> offered=new HashSet<>();
    private List<Entry> items=Collections.emptyList(),deferred;
    private int pending=-1,index;
    private String restore="";
    private final Runnable delayed=this::offer;
    News(Main h){host=h;}
    static final class Entry {
        final String id,title,text,html,action,caption,kind,alt;
        final long until;
        final Bitmap poster;
        Entry(JSONObject obj,String decision)throws Exception{
            String[] d=decision.split("\t");
            id=obj.getString("id");title=obj.getString("title");kind=obj.optString("kind","info");
            until=date(obj,"expires_at",Long.MAX_VALUE);
            String altText=obj.optString("poster_description");
            alt=!altText.isEmpty()&&altText.length()<=1000&&plain(altText,true)?altText:title;
            text=obj.optString("body");String rich=obj.optString("html");
            html=markup(rich);
            action=d[0];caption=d[1];
            if(text.codePointCount(0,text.length())>480||title.codePointCount(0,title.length())>64||
                !plain(title,false)||!plain(text,true)||(!rich.isEmpty()&&html.isEmpty()))throw new IOException();
            String encoded=obj.optString("poster");
            if(encoded.isEmpty()){poster=null;return;}
            if(encoded.length()>700000)throw new IOException();
            byte[] binary=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT);
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(binary,0,binary.length,opts);
            if(!"image/webp".equals(opts.outMimeType)||opts.outWidth<1||opts.outHeight<1||opts.outWidth>1600||opts.outHeight>1600)throw new IOException();
            opts.inJustDecodeBounds=false;opts.inSampleSize=1;
            while(opts.outWidth/opts.inSampleSize>850||opts.outHeight/opts.inSampleSize>1080)opts.inSampleSize*=2;
            poster=BitmapFactory.decodeByteArray(binary,0,binary.length,opts);
            if(poster==null)throw new IOException();
        }
    }
    static boolean plain(String text,boolean multiline){
        for(int i=0;i<text.length();i++){
            int c=text.charAt(i);
            if(multiline&&(c=='\n'||c=='\r'||c=='\t'))continue;
            if(Character.isISOControl(c)||c>=0x2028&&c<=0x202e||c>=0x2066&&c<=0x2069)return false;
        }
        return true;
    }
    static String markup(String html){
        if(html.isEmpty()||html.length()>16000||!plain(html,true))return "";
        return call("newsMarkup","html",html);
    }
    static boolean allowed(String html){return html.isEmpty()||!markup(html).isEmpty();}
    static SpannableString styled(String html,Runnable updates){return styled(html,updates,updates);}
    static SpannableString styled(String html,Runnable updates,Runnable history){
        SpannableString result=new SpannableString(Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT));
        for(URLSpan target:result.getSpans(0,result.length(),URLSpan.class)){
            int a=result.getSpanStart(target),b=result.getSpanEnd(target);
            result.removeSpan(target);
            if(a>=0&&b>a&&("#updates".equals(target.getURL())||"#history".equals(target.getURL()))){
                result.setSpan(new ClickableSpan(){
                    @Override public void onClick(View v){("#history".equals(target.getURL())?history:updates).run();}
                },a,b,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return result;
    }
    private static long date(JSONObject obj,String key,long fallback){
        if(obj.isNull(key))return fallback;
        return OffsetDateTime.parse(obj.optString(key)).toEpochSecond();
    }
    // Do not let optString/optLong/optBoolean turn malformed targeting
    // into an unconditional announcement or a successful empty response.
    private static final String[] STRINGS={"id","title","body","html","kind","action","platform",
        "min_version","max_version","poster","poster_description"};
    private static int limit(JSONObject item,String key,int fallback)throws IOException{
        if(!item.has(key))return fallback;
        Object v=item.opt(key);
        if(!(v instanceof Integer)||((Integer)v)<1)throw new IOException();
        return (Integer)v;
    }
    private static void validate(JSONObject item)throws Exception{
        for(String key:STRINGS)if(item.has(key)&&!(item.opt(key) instanceof String))throw new IOException();
        if(!item.getString("id").matches("[A-Za-z0-9._-]{1,80}")||item.getString("title").trim().isEmpty()
            ||item.has("enabled")&&!(item.opt("enabled") instanceof Boolean)
            ||limit(item,"min_build",1)>limit(item,"max_build",Integer.MAX_VALUE)
            ||!item.optString("platform").matches("|android|all|desktop|pc|windows|linux")
            ||!item.optString("kind","info").matches("info|news|important")
            ||!item.optString("action").matches("|history|updates|windows"))throw new IOException();
    }
    private static final class Snapshot {
        String raw;
        final List<Entry> rows;
        final String revision;
        long boundary=Long.MAX_VALUE;
        Snapshot(String raw,boolean paired)throws Exception{
            this.raw=raw;
            revision=paired?UpdateMirror.revision(raw):UpdateMirror.UNKNOWN;
            rows=parse(raw,true,this);
        }
        void at(long time,long now){if(time>now)boundary=Math.min(boundary,time);}
    }
    static List<Entry> parse(String json,boolean manual)throws Exception{return parse(json,manual,null);}
    private static List<Entry> parse(String json,boolean manual,Snapshot clock)throws Exception{
        UpdateMirror.document(json,'{');
        JSONObject feed=new JSONObject(json);
        if(!(feed.opt("enabled") instanceof Boolean)||feed.has("items")&&!(feed.opt("items") instanceof JSONArray))
            throw new IOException();
        ArrayList<Entry> list=new ArrayList<>();
        if(!feed.getBoolean("enabled"))return list;
        JSONArray items=feed.has("items")?feed.getJSONArray("items"):new JSONArray().put(feed);
        if(items.length()>16)throw new IOException();
        long now=System.currentTimeMillis()/1000;
        List<String> hidden=Arrays.asList(get("readNews").split(","));
        Set<String> seen=new HashSet<>();
        int build=Updates.build();String version=Updates.name();
        for(int i=0;i<items.length();i++){
            JSONObject obj=items.getJSONObject(i);
            validate(obj);
            String key=obj.getString("id");
            if(!seen.add(key))throw new IOException();
            long begin=date(obj,"starts_at",0),end=date(obj,"expires_at",Long.MAX_VALUE);
            if(clock!=null){clock.at(begin,now);clock.at(end,now);}
            if(list.size()==6)continue;
            String decision=call("notice","id",key,"enabled",obj.optBoolean("enabled",true)?1:0,
                "kind",obj.optString("kind","info"),"action",obj.optString("action"),"title",obj.optString("title"),
                "minVersion",obj.optString("min_version"),"maxVersion",obj.optString("max_version"),
                "minBuild",obj.optLong("min_build",1),"maxBuild",obj.optLong("max_build",Integer.MAX_VALUE),
                "begin",begin,"end",end,"now",now,
                "build",build,"version",version,"platform",obj.optString("platform"),"hidden",!manual&&hidden.contains(key)?1:0);
            if(!decision.isEmpty())list.add(new Entry(obj,decision));
        }
        return list;
    }
    private static void write(AtomicFile cache,String raw)throws IOException{
        FileOutputStream out=cache.startWrite();
        try{out.write(raw.getBytes(StandardCharsets.UTF_8));cache.finishWrite(out);}
        catch(IOException e){cache.failWrite(out);throw e;}
    }
    private static AtomicFile cache(){return new AtomicFile(new File(app.getCacheDir(),"news.json"));}
    private static void store(String raw){
        serial.execute(()->{
            long began=Journal.now();
            try{write(cache(),raw);}catch(IOException e){Journal.error("news_error","cache",e,began);}
        });
    }
    private boolean foreground(){return host.active&&!host.isDestroyed()&&!host.isFinishing();}
    private boolean automatic(){return foreground()&&on("announcements");}
    private void stopWatch(){
        if(watch!=null){watch.cancel(closer);watch=null;}
    }
    private void listen(){
        if(observer!=null)return;
        manager=host.getSystemService(ConnectivityManager.class);
        if(manager==null)return;
        observer=new ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(Network n){
                if(observer!=this||n.equals(network))return;
                network=n;stopWatch();cooldown.networkChanged();next=0;
                host.h.removeCallbacks(poll);host.h.postDelayed(poll,350);
            }
            @Override public void onLost(Network n){
                if(observer!=this||!n.equals(network))return;
                network=null;stopWatch();
                host.h.removeCallbacks(poll);host.h.postDelayed(poll,RETRY);
            }
        };
        try{
            network=manager.getActiveNetwork();
            manager.registerDefaultNetworkCallback(observer,host.h);
        }catch(RuntimeException denied){observer=null;}
    }
    void pause(){
        cancelDelay();stopWatch();touching=false;
        generation++;fetching=false;manualPending=false;
        host.h.removeCallbacks(transition);
        if(observer!=null){
            try{manager.unregisterNetworkCallback(observer);}catch(RuntimeException ignored){}
            observer=null;network=null;
        }
    }
    void preferencesChanged(){
        pause();next=0;
        if(automatic())entered();
    }
    // Only one outstanding feed request per activity. The normal fetch is a
    // separate lane and can preempt a long poll for a manual refresh.
    void check(boolean manual){
        if(!foreground()||!manual&&!automatic()||
            host.checkSelfPermission("android.permission.INTERNET")!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        host.h.removeCallbacks(poll);
        if(manual){
            if(!manualPending){manualPending=true;manualPage=host.page;host.toast("Проверяем новости…");}
            stopWatch();
        }
        if(fetching||watch!=null)return;
        boolean offline=on("offline");
        UpdateMirror mirror=offline?null:Updates.mirror();
        long now=android.os.SystemClock.elapsedRealtime();
        if(!manual){
            long delay=Long.MAX_VALUE;
            if(mirror!=null){
                listen();
                delay=cooldown.remaining(now);
                if(delay==0){startWatch(mirror,now);return;}
            }
            if(!host.page.equals("home")||pop!=null||now<next){
                if(host.page.equals("home")&&pop==null)delay=Math.min(delay,Math.max(1,next-now));
                if(delay!=Long.MAX_VALUE)host.h.postDelayed(poll,delay);
                return;
            }
        }
        fetching=true;
        int ticket=generation;
        boolean cached=latest!=null;
        serial.execute(()->refresh(ticket,mirror,cached));
    }
    private void refresh(int ticket,UpdateMirror mirror,boolean cached){
        if(ticket!=generation)return;
        long began=Journal.now();
        Snapshot result=null;
        boolean fresh=false;
        java.util.function.BooleanSupplier stopped=()->ticket!=generation||on("offline");
        try{
            UpdateMirror.Feed<Snapshot> feed=UpdateMirror.prefer(mirror,stopped,site->{
                Net.guard();
                HttpsURLConnection cn=site==null?Net.publicData(FEED):site.open(UpdateMirror.NEWS);
                return UpdateMirror.feed(cn,UpdateMirror.NEWS_LIMIT,stopped,raw->new Snapshot(raw,site!=null));
            },unused->false);
            result=feed.value;fresh=true;
        }catch(Exception e){
            if(ticket!=generation)return;
            if(!on("offline"))Journal.error("news_error","feed",e,began);
            if(!cached){
                AtomicFile file=cache();
                long age=System.currentTimeMillis()-file.getBaseFile().lastModified();
                if(age>=0&&age<MAX_AGE)try{
                    result=new Snapshot(Net.read(file.openRead(),UpdateMirror.NEWS_LIMIT),false);
                }catch(Exception ignored){}
            }
        }
        Snapshot data=result;boolean ok=fresh;
        Journal.operation("news_result",ok?"online":"cached",data==null?0:data.rows.size(),Journal.span(began));
        Net.ui.post(()->{
            if(ticket!=generation)return;
            fetching=false;next=android.os.SystemClock.elapsedRealtime()+(ok?REFRESH:RETRY);
            boolean show=manualPending&&manualPage.equals(host.page);manualPending=false;
            if(!foreground())return;
            if(data!=null)receive(data,ok);
            if(show&&pop==null){
                if(!available())host.toast(ok?"Новых объявлений нет":"Лента BLD пока недоступна");
                else if(idle())reveal(true);
            }
            check(false);
        });
    }
    private void startWatch(UpdateMirror mirror,long start){
        UpdateMirror.Watch request=new UpdateMirror.Watch();
        watch=request;
        String previous=revision;
        live.execute(()->{
            try{
                UpdateMirror.Feed<Snapshot> feed=request.read(mirror,previous,raw->new Snapshot(raw,true));
                Net.ui.post(()->{
                    if(watch!=request)return;
                    watch=null;
                    if(!automatic()||on("offline"))return;
                    long now=android.os.SystemClock.elapsedRealtime();
                    boolean changed=feed!=null&&!previous.equals(feed.value.revision);
                    cooldown.success(start,now,changed);
                    next=now+REFRESH;
                    if(changed)receive(feed.value,true);
                    check(false);
                });
            }catch(Exception e){
                Net.ui.post(()->{
                    if(watch!=request)return;
                    watch=null;
                    cooldown.failure(android.os.SystemClock.elapsedRealtime(),e);
                    check(false);
                });
            }
        });
    }

    // Only accepted UI-thread results can enqueue a cache write. A cancelled
    // or superseded response can never undo a later manual refresh.
    private void receive(Snapshot data,boolean fresh){
        revision=data.revision;
        if(fresh)store(data.raw);
        latest=data;
        if(data.boundary==Long.MAX_VALUE)data.raw=null;
        scheduleBoundary();
        if(pop!=null||!restore.isEmpty()){deferred=data.rows;return;}
        boolean oldAvailable=available(),oldUnread=unread();
        String oldName=name();
        accept(data.rows);
        if(host.page.equals("home")&&(oldAvailable!=available()||oldUnread!=unread())||
            host.page.equals("updates")&&!oldName.equals(name()))needsDraw=true;
        scheduleOffer();
    }
    // A scheduled item may become eligible with no change in HTTP bytes.
    // Re-evaluate only at real timestamp boundaries, never on every 204.
    private void scheduleBoundary(){
        host.h.removeCallbacks(transition);
        if(automatic()&&latest!=null&&latest.raw!=null){
            long delay=latest.boundary*1000-System.currentTimeMillis();
            host.h.postDelayed(transition,Math.max(0,delay));
        }
    }
    private void recheck(){
        Snapshot before=latest;
        if(!automatic()||before==null||before.raw==null)return;
        int ticket=generation;
        serial.execute(()->{
            try{
                Snapshot after=new Snapshot(before.raw,!before.revision.equals(UpdateMirror.UNKNOWN));
                Net.ui.post(()->{
                    if(ticket==generation&&latest==before&&automatic())receive(after,false);
                });
            }catch(Exception ignored){}
        });
    }
    /** Unread and hidden are separate. A normal dismissal must leave an
     * article in the archive. Keep ids only, never status or URLs. */
    private static void remember(String key,String id){
        ArrayList<String> ids=new ArrayList<>(Arrays.asList(get(key).split(",")));
        ids.remove("");ids.remove(id);ids.add(id);
        while(ids.size()>64)ids.remove(0);
        put(key,String.join(",",ids));
    }
    void accept(List<Entry> feed){
        long now=System.currentTimeMillis()/1000;
        LinkedHashMap<String,Entry> candidates=new LinkedHashMap<>();
        for(Entry x:feed)if(now<x.until)candidates.put(x.id,x);
        String[] result=call("noticeOrder","items",String.join(",",candidates.keySet()),
            "shown",get("readNews"),"hidden",get("hideNews")).split("\t",-1);
        ArrayList<Entry> batch=new ArrayList<>();
        pending=-1;
        if(result.length==2)for(String id:result[1].split(",")){
            Entry x=candidates.get(id);
            if(x==null)continue;
            if(id.equals(result[0]))pending=batch.size();
            batch.add(x);
        }
        items=Collections.unmodifiableList(batch);
        offered.retainAll(candidates.keySet());
    }
    boolean available(){return !items.isEmpty();}
    boolean unread(){return pending>=0;}
    int count(){return items.size();}
    String name(){return count()==1?items.get(0).title:"Новости BLD · "+count();}
    void hideOnly(){if(count()==1)hide(items.get(0));}
    void hide(Entry story){
        remember("hideNews",story.id);accept(items);
        if(pop!=null)pop.dismiss();
        if(host.active)host.changed();
    }
    private boolean idle(){
        return foreground()&&host.hasWindowFocus()&&host.signIn==null&&pop==null&&host.options==null&&
            !touching&&!host.scrubbing&&host.fan==null&&host.capsule==null&&
            !(host.getCurrentFocus() instanceof EditText);
    }
    private int candidate(){
        if(pending<0)return -1;
        List<String> read=Arrays.asList(get("readNews").split(","));
        for(int i=pending;i<items.size();i++){
            Entry entry=items.get(i);
            if(!read.contains(entry.id)&&!offered.contains(entry.id))return i;
        }
        return -1;
    }
    private boolean canOffer(){
        return automatic()&&host.page.equals("home")&&pop==null&&candidate()>=0;
    }
    // Never intercept the gesture that brought the user here. Keep the
    // pending ID through a permission prompt, a sheet or active text input.
    void entered(){
        if(!foreground())return;
        if(!restore.isEmpty()){
            String id=restore;restore="";
            for(int i=0;i<items.size();i++)if(items.get(i).id.equals(id)){
                index=i;
                host.h.post(()->{
                    if(foreground()&&host.signIn==null&&pop==null&&index<count()&&items.get(index).id.equals(id))show();
                });
                break;
            }
        }
        if(!host.page.equals("home")&&!host.page.equals("updates"))needsDraw=false;
        scheduleBoundary();scheduleOffer();check(false);
    }
    void touch(int action){
        if(action==MotionEvent.ACTION_DOWN){
            touching=true;unschedule();
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            touching=false;scheduleOffer();
        }
    }
    void focus(boolean hasFocus){
        if(!hasFocus){touching=false;unschedule();}
        else scheduleOffer();
    }
    private void scheduleOffer(){
        if(!foreground()||touching||pop!=null||(!needsDraw&&!canOffer())){unschedule();return;}
        if(!scheduled){scheduled=true;host.h.postDelayed(delayed,400);}
    }
    private void offer(){
        scheduled=false;
        if(!foreground()||pop!=null||!host.hasWindowFocus())return;
        if(!idle()){
            if(!touching&&(needsDraw||canOffer())){
                scheduled=true;host.h.postDelayed(delayed,900);
            }
            return;
        }
        if(needsDraw){
            needsDraw=false;
            if(host.page.equals("home")||host.page.equals("updates"))host.changed();
        }
        if(canOffer())reveal(false,true);
    }
    private void unschedule(){host.h.removeCallbacks(delayed);scheduled=false;}
    void cancelDelay(){unschedule();host.h.removeCallbacks(poll);}
    void destroy(){pause();if(pop!=null){pop.setOnDismissListener(null);pop.dismiss();pop=null;}}
    void reveal(boolean archive){reveal(archive,false);}
    private void reveal(boolean archive,boolean automatic){
        if(pop!=null||!foreground())return;
        accept(items);
        if(!available()){host.changed();return;}
        index=automatic?candidate():Math.max(0,pending);
        if(index<0)return;
        // A single popup covers its whole pager. Only a genuinely new ID
        // should interrupt again after dismissal, even if a copy was cached.
        for(Entry item:items)offered.add(item.id);
        fromUpdates=archive;unschedule();show();
    }
    void step(int direction){
        if(pop==null||items.size()<2)return;
        index=(index+direction+items.size())%items.size();
        RsMotion.reveal(bind(),dp(direction*12),0);
    }
    void follow(String action){
        if(pop!=null)pop.dismiss();
        if("updates".equals(action)||"history".equals(action)){
            if(!host.page.equals("updates"))host.go("updates");
            if(host.releases!=null&&"history".equals(action))host.releases.revealHistory();
        }else if("windows".equals(action)){
            try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(WINDOWS)));}
            catch(ActivityNotFoundException e){host.toast("Браузер недоступен");}
        }
    }
    private void show(){
        Dialog d=new Dialog(host,android.R.style.Theme_Material_Dialog_NoActionBar);pop=d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);
        d.setOnDismissListener(x->{
            if(pop!=d)return;
            pop=null;accept(deferred==null?items:deferred);deferred=null;
            if(foreground()&&(host.page.equals("home")||host.page.equals("updates")))host.changed();
            scheduleOffer();check(false);
        });
        d.setOnKeyListener((dialog,key,event)->{
            if(event.getAction()!=KeyEvent.ACTION_UP)return false;
            if(key==KeyEvent.KEYCODE_DPAD_LEFT)step(-1);
            else if(key==KeyEvent.KEYCODE_DPAD_RIGHT)step(1);
            else return false;
            return true;
        });
        Window w=d.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(.659f);w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setWindowAnimations(RsStrip.effects()?R.style.RsModalMotion:0);
        bind();d.show();
    }
    private RsNews.Card bind(){
        Entry entry=items.get(index);
        remember("readNews",entry.id);
        int width=host.viewport(false),height=host.viewport(true);
        RsNews.Card page=new RsNews.Card(host,entry,index,count(),fromUpdates,width,height,()->{if(pop!=null)pop.dismiss();});
        pop.setContentView(page);
        pop.getWindow().setLayout(dp(page.width),W);
        return page;
    }
    Dialog dialog(){return pop;}
    static final class Memory {
        final List<Entry> entries;
        final boolean archive;
        final Set<String> offered;
        final List<Entry> deferred;
        final Snapshot latest;
        final String selected;
        final long next;
        Memory(News source){
            entries=source.items;offered=new HashSet<>(source.offered);archive=source.fromUpdates;
            deferred=source.deferred;latest=source.latest;
            next=source.deferred==null?source.next:0;
            selected=source.pop!=null&&source.index<entries.size()?entries.get(source.index).id:"";
        }
    }
    void restore(Memory state){
        accept(state.entries);next=state.next;offered.clear();offered.addAll(state.offered);
        fromUpdates=state.archive;restore=state.selected;
        latest=state.latest;deferred=state.deferred;
        revision=latest==null?UpdateMirror.UNKNOWN:latest.revision;
    }
}
