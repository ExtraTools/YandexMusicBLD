package app.local.yandexmusicbld;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.ImageView;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

/** See art-pipeline.sh. Real queue, disk lookup, request keys, LRU weights and
 * row binding. The decoder counts square ARGB_8888 pixel bytes, not RSS. */
public final class ArtPipelineTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Track track(int id){
        return new Track(""+id,"","","remote:","https://art.invalid/"+id,"",0);
    }
    private static CoverView bind(Track t,int size){
        CoverView v=new CoverView(null);Artwork.show(v,t,size);return v;
    }
    private static void fixture(String name,int edge)throws Exception{
        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(new File(Artwork.folder(),name)))){
            out.writeInt(edge);
        }
    }
    private static Bitmap bitmap(CoverView row){
        return ((BitmapDrawable)row.getDrawable()).getBitmap();
    }
    private static void drain(){
        ImageView.nextFrame();
        int remaining=100;
        while(!Net.ui.ready.isEmpty()||!Workers.ready.isEmpty()){
            check(--remaining>0,"pipeline not idle");
            (Net.ui.ready.isEmpty()?Workers.ready:Net.ui.ready).remove().run();
        }
    }
    private static void load(boolean verify)throws Exception{
        int[] sizes={207,520,800,1100};
        for(int pass=0;pass<2;pass++){
            int before=BitmapFactory.decodes;
            for(int i=1;i<=12;i++){
                Track t=track(i);
                if(pass==0)fixture(ArtKey.source(t),480);
                CoverView[] rows=new CoverView[sizes.length];
                for(int j=0;j<sizes.length;j++)rows[j]=bind(t,sizes[j]);
                drain();
                check(bitmap(rows[0]).getWidth()==240,"wrong thumbnail");
                for(int j=1;j<sizes.length;j++){
                    check(bitmap(rows[j]).getWidth()==480,"wrong detail");
                    if(verify)check(bitmap(rows[j])==bitmap(rows[1]),"duplicate detail bitmap");
                }
            }
            System.out.printf("pass=%d decodes=%d%n",pass+1,BitmapFactory.decodes-before);
            if(verify)check(BitmapFactory.decodes-before==(pass==0?24:0),"working set did not fit");
        }
        check(Net.attempts==0,"disk hit tried network");
        if(verify)check(BitmapFactory.headers==12&&BitmapFactory.allocated==13824000,"extra decode work");
        List<CoverView> misses=new ArrayList<>();
        for(int size:sizes)misses.add(bind(track(100),size));
        drain();
        for(CoverView row:misses)check(row.getDrawable() instanceof Sleeve,"missing fallback");
        System.out.printf("headers=%d decodes=%d modeled_argb_bytes=%d failed_url_attempts=%d%n",
                BitmapFactory.headers,BitmapFactory.decodes,BitmapFactory.allocated,Net.attempts);
        if(verify)check(Net.attempts==1,"same failed URL retried at every size");
    }
    private static void offline()throws Exception{
        Track missing=track(100);
        check(bind(missing,400).getDrawable() instanceof Sleeve,"miss must bind immediately");
        android.os.SystemClock.now+=15001;
        bind(missing,800);drain();
        check(Net.attempts==2,"failed request did not expire");
        offline=true;
        bind(missing,200);drain();
        check(bind(missing,800).getDrawable() instanceof Sleeve,"offline miss not reused");
        Track other=new Track("101","","","remote:",missing.cover,"",0);
        fixture(other.id,160);
        CoverView legacy=bind(other,800);drain();
        check(bitmap(legacy).getWidth()==160&&Net.attempts==2,"shared URL hid another legacy entry");
        check(new File(Artwork.folder(),ArtKey.source(missing)).exists(),"legacy hit not migrated");
        // A small request for another song migrates its full-size file.
        // A miss recorded earlier for this album must no longer hide it.
        Track first=track(102),second=new Track("103","","","remote:",first.cover,"",0);
        fixture(second.id,480);
        CoverView detail=bind(first,800);drain();
        check(detail.getDrawable() instanceof Sleeve,"unexpected full-size art");
        CoverView small=bind(second,200);drain();
        check(bitmap(small).getWidth()==240,"wrong migrated thumbnail");
        detail=bind(first,800);drain();
        check(bitmap(detail).getWidth()==480&&Net.attempts==2,"stale negative entry after album migration");
        offline=false;Artwork.retry();
    }
    private static void sharedLegacy()throws Exception{
        // The app is online but the CDN fails. A different song from the
        // same album can still have a legacy file under its individual ID.
        int id=8000;
        for(boolean together:new boolean[]{false,true})for(int size:new int[]{200,800}){
            Track first=track(++id),other=new Track(""+(++id),"","","remote:",first.cover,"",0);
            fixture(other.id,480);
            int before=Net.attempts;
            CoverView missing=bind(first,size);
            if(!together)drain();
            CoverView cached=bind(other,size==200?800:200);drain();
            check((together?missing.getDrawable() instanceof BitmapDrawable:missing.getDrawable() instanceof Sleeve)
                    &&cached.getDrawable() instanceof BitmapDrawable,
                    "URL failure hid another track's legacy file");
            check(bitmap(cached).getWidth()==(size==200?480:240)&&Net.attempts==before+1,
                    "incorrect legacy size or repeated HTTP attempt");
            check(!new File(Artwork.folder(),other.id).exists()&&new File(Artwork.folder(),ArtKey.source(first)).isFile(),
                    "shared legacy cover not migrated");
        }
        Track first=track(++id),second=new Track(""+(++id),"","","remote:",first.cover,"",0);
        int before=Net.attempts;
        CoverView missing=bind(first,200);drain();
        android.os.SystemClock.now+=14999;
        CoverView other=bind(second,800);drain();
        check(missing.getDrawable() instanceof Sleeve&&other.getDrawable() instanceof Sleeve&&Net.attempts==before+1,
                "second disk miss bypassed URL backoff");
        android.os.SystemClock.now++;
        Artwork.show(other,second,800);drain();
        check(Net.attempts==before+2,"second disk miss extended URL backoff");
    }
    private static void sharedRows()throws Exception{
        int id=9000;
        for(boolean disconnected:new boolean[]{false,true})for(boolean ownFirst:new boolean[]{false,true}){
            offline=disconnected;
            Track first=track(++id),second=new Track(""+(++id),"","","remote:",first.cover,"",0);
            String owner=ownFirst?first.id:second.id;
            fixture(owner,480);
            int before=Net.attempts;
            CoverView a=bind(first,200),b=bind(second,200);drain();
            check(a.getDrawable() instanceof BitmapDrawable&&bitmap(a)==bitmap(b)&&bitmap(a).getWidth()==240,
                    "same-size album rows lost the shared legacy cover");
            check(Net.attempts==before+(ownFirst||offline?0:1),"same-size HTTP retries");
            check(!new File(Artwork.folder(),owner).exists()&&new File(Artwork.folder(),ArtKey.source(first)).isFile(),
                    "same-size migration");
        }
        offline=false;
        Track first=track(++id),second=new Track(""+(++id),"","","remote:",first.cover,"",0);
        Track song=new Track(""+(++id),"","","remote:",first.cover,"",0);
        int before=Net.attempts;
        fixture(song.id,480);
        CoverView a=bind(first,200),b=bind(second,200);
        ImageView.nextFrame();Workers.ready.remove().run();Net.ui.ready.remove().run();
        // The notification arrives during the first disk-only pass.
        Bitmap[] icon=new Bitmap[1];
        Core.playing=song;
        Artwork.obtain(song,200,bitmap->icon[0]=bitmap);drain();
        Core.playing=null;
        check(icon[0]!=null&&bitmap(a)==icon[0]&&bitmap(b)==icon[0]&&Net.attempts==before+1,
                "late notification lost the file or reopened HTTP");

        first=track(++id);second=new Track(""+(++id),"","","remote:",first.cover,"",0);
        fixture(second.id,480);
        a=bind(first,200);b=bind(second,200);
        ImageView.nextFrame();Workers.ready.remove().run();Net.ui.ready.remove().run();
        a.onDetachedFromWindow();b.onDetachedFromWindow();Net.ui.timers();drain();
        check(new File(Artwork.folder(),second.id).isFile()&&a.getDrawable()==null&&b.getDrawable()==null,
                "cancelled scan consumed a stale file");
        b.onAttachedToWindow();drain();
        check(bitmap(b).getWidth()==240&&!new File(Artwork.folder(),second.id).exists(),
                "reattached row retried another song's ID");

        first=track(++id);
        Track invalid=new Track("invalid.file","","","remote:",first.cover,"",0);
        fixture(invalid.id,480);
        a=bind(first,200);b=bind(invalid,200);drain();
        check(a.getDrawable() instanceof Sleeve&&b.getDrawable() instanceof Sleeve
                &&new File(Artwork.folder(),invalid.id).isFile(),"invalid legacy name accepted");
    }
    private static void cards(boolean verify)throws Exception{
        CoverView row=new CoverView(null);
        int backgrounds=ImageView.backgrounds,parses=Net.parses;
        for(int pass=0;pass<12;pass++)for(int i=1;i<=8;i++)
            Artwork.card(row,"avatars.yandex.net/get-music-content/"+i+"/%%",180,false);
        backgrounds=ImageView.backgrounds-backgrounds;
        parses=Net.parses-parses;
        System.out.printf("card_binds=96 url_parses=%d background_sets=%d%n",parses,backgrounds);
        if(verify){
            check(parses==8&&backgrounds==1,"card rebound from scratch");
            Drawable dark=row.getBackground();
            Art.PANEL++;
            Artwork.card(row,"avatars.yandex.net/get-music-content/8/%%",180,false);
            check(row.getBackground()!=dark,"wrong theme");
        }
        row.cancelRequest();
        for(String suffix:new String[]{"orig","%%","200x200","96x1000"})
            check(ArtKey.family("https://cdn.invalid/path/"+suffix).equals("cdn.invalid/path"),"wrong family");
        String distinct="cdn.invalid/path/200x200?a=1";
        check(ArtKey.family("//"+distinct).equals(distinct),"separate address collapsed");
        check(ArtKey.family("https://cdn.invalid/path/5x5").endsWith("/5x5"),"unrecognized size stripped");
    }
    private static void detached()throws Exception{
        Track t=track(150);
        CoverView row=bind(t,200),copy=bind(t,200);
        ImageView.nextFrame();
        row.onDetachedFromWindow();Net.ui.timers();
        fixture(ArtKey.source(t),200);
        drain();
        check(row.getDrawable()==null&&bitmap(copy).getWidth()==200,"shared reader cancelled");
        row.onAttachedToWindow();
        check(bitmap(row)==bitmap(copy),"reattached header missed RAM");
        // Recycling before dispatch cancels the last subscriber without
        // suppressing a later real request for this URL.
        int reads=Net.attempts;
        Artwork.show(row,track(151),200);ImageView.nextFrame();
        Artwork.show(row,t,200);Net.ui.timers();drain();
        check(Net.attempts==reads&&bitmap(row)==bitmap(copy),"obsolete request ran");
        fixture(ArtKey.source(track(151)),160);
        CoverView retry=bind(track(151),200);drain();
        check(bitmap(retry).getWidth()==160,"cancelled source entered backoff");
        // Removing the original size leaves a second subscribed size.
        Track both=track(152);
        fixture(ArtKey.source(both),480);
        int headers=BitmapFactory.headers;
        CoverView first=bind(both,200),detail=bind(both,800);
        ImageView.nextFrame();first.onDetachedFromWindow();Net.ui.timers();drain();
        check(bitmap(detail).getWidth()==480&&BitmapFactory.headers==headers+1,"lost dependent resolution");
    }
    private static void scrolling()throws Exception{
        int reads=Net.attempts;
        CoverView[] rows={new CoverView(null),new CoverView(null),new CoverView(null)};
        for(int frame=0;frame<50;frame++){
            for(int i=0;i<rows.length;i++){
                Track t=track(200+3*frame+i);
                if(frame==49)fixture(ArtKey.source(t),120+i);
                Artwork.show(rows[i],t,200);
            }
            ImageView.nextFrame();Net.ui.timers();
            check(Workers.ready.size()<=2,"stale worker queue");
        }
        drain();
        for(int i=0;i<rows.length;i++)check(bitmap(rows[i]).getWidth()==120+i,"obsolete row delivered");
        check(Net.attempts==reads,"recycled row issued network work");
        Track song=track(400);
        fixture(ArtKey.source(song),300);
        Core.playing=song;
        CoverView view=bind(song,200);
        ImageView.nextFrame();
        Bitmap[] result={null};
        Artwork.obtain(song,200,b->result[0]=b);
        view.onDetachedFromWindow();Net.ui.timers();drain();
        check(result[0]!=null&&result[0].getWidth()==300,"notification lost its reader");
        Core.playing=null;
    }
    private static void identity()throws Exception{
        CoverView row=new CoverView(null);
        String url="https://avatars.yandex.net/get-yapic/test/islands-retina-50";
        fixture(ArtKey.disk(url),100);
        Artwork.avatar(row,"test");drain();
        check(bitmap(row).getWidth()==100,"avatar not displayed");
        Artwork.avatar(row,"other");
        check(row.getDrawable()==null,"stale avatar");
        Artwork.avatar(row,"../invalid");drain();
        check(row.getDrawable()==null&&row.getTag()==null,"bad avatar kept old subscription");
        Track t=track(170);
        fixture(ArtKey.source(t),300);
        Artwork.show(row,t,200);ImageView.nextFrame();
        Workers.ready.remove().run(); // result waiting for UI dispatch
        Artwork.invalidate();drain();
        check(row.getDrawable()==null,"old account callback");
        Artwork.show(row,t,200);drain();
        check(bitmap(row).getWidth()==300,"stale job blocked new account");
        Artwork.trim(true);
        int count=BitmapFactory.decodes;
        bind(t,1100);drain();
        check(BitmapFactory.decodes==count+1,"alias pinned evicted bitmap");
    }
    private static void saturated(boolean verify,boolean preempt)throws Exception{
        // Keep both list workers occupied. Finish a detail request first,
        // with a smaller, different decode of that URL still waiting.
        Artwork.trim(true);
        Track a=track(501),b=track(502),photo=track(503),playing=track(504);
        fixture(ArtKey.source(a),160);fixture(ArtKey.source(b),180);
        CoverView first=bind(a,200),second=bind(b,200);
        CoverView detail=new CoverView(null).detail();
        Artwork.show(detail,photo,800);
        CoverView small=bind(photo,200);
        Net.fixture=photo.cover;
        int before=Net.attempts,scales=Bitmap.scales;
        ImageView.nextFrame();
        check(Workers.ready.size()==3,"expected two occupied list slots plus one detail");
        Workers.ready.removeLast().run();
        Bitmap[] notification={null};
        if(preempt){
            fixture(ArtKey.source(playing),180);
            Core.playing=playing;
            Artwork.obtain(playing,207,bitmap->notification[0]=bitmap);
        }
        Net.ui.ready.remove().run();
        check(bitmap(detail).getWidth()==480,"detail did not bypass thumbnails");
        check(!new File(Artwork.folder(),ArtKey.source(photo)).exists(),"disk cache was enabled");
        if(preempt){
            Workers.ready.removeLast().run();Net.ui.ready.remove().run();
            check(notification[0]!=null,"thumbnail displaced current track");
            Core.playing=null;
        }
        drain();
        check(bitmap(first).getWidth()==160&&bitmap(second).getWidth()==180,"lost earlier thumbnails");
        check(bitmap(small).getWidth()==240,"invalid thumbnail size");
        System.out.printf("occupied_slots=2 disk_budget=0 notification=%s same_url_fetches=%d%n",
                preempt,Net.attempts-before);
        if(verify){
            check(Net.attempts-before==1,"second network read after detail");
            check(Bitmap.scales-scales==(preempt?1:0),"expected handoff or cached downscale");
        }
        Net.fixture=null;
    }
    private static void resumeDetail(boolean preview)throws Exception{
        // A failed full decode must not erase a good preview, or suppress
        // retries forever after the player starts surviving backgrounding.
        Artwork.trim(true);
        Track song=track(preview?601:602);
        int before=Net.attempts;
        if(preview){
            Net.fixture=song.cover;
            CoverView row=bind(song,200);drain();
            check(bitmap(row).getWidth()==240,"missing initial thumbnail");
        }
        Net.fixture=null;Core.playing=song;
        CoverView image=new CoverView(null).detail();
        ArtResume player=new ArtResume(image,song);
        Artwork.show(image,song,800);drain();
        check(preview?bitmap(image).getWidth()==240:image.getDrawable() instanceof Sleeve,"wrong fallback");
        int failed=Net.attempts;
        check(failed-before==(preview?2:1),"missing detail failure");
        Net.fixture=song.cover;
        player.resumeArtwork();drain();
        check(Net.attempts==failed,"ignored failure backoff");
        android.os.SystemClock.now+=15001;
        player.resumeArtwork();drain();
        check(Net.attempts==failed+1&&bitmap(image).getWidth()==480,"detail never recovered on resume");
        Artwork.trim(true);
        player.resumeArtwork();drain();
        check(Net.attempts==failed+1,"reloaded an already displayed full-size cover");
        Core.playing=null;Net.fixture=null;
    }
    private static void resumePortrait()throws Exception{
        Artwork.trim(true);
        Track song=track(603);
        fixture(ArtKey.source(song),480);
        CoverView image=new CoverView(null).detail(),photo=new CoverView(null);
        ArtResume player=new ArtResume(image,song);
        player.credit.photo=photo;
        song.portrait="https://avatars.yandex.net/get-music-content/603/200x200";
        int before=Net.attempts;
        Artwork.show(image,song,800);
        Artwork.card(photo,song.portrait,35,true);drain();
        check(Net.attempts==before+1&&photo.getDrawable() instanceof Sleeve,"portrait failure");
        Net.fixture=song.portrait;
        player.resumeArtwork();drain();
        check(Net.attempts==before+1,"ignored portrait backoff");
        android.os.SystemClock.now+=15001;
        offline=true;player.resumeArtwork();drain();offline=false;
        check(Net.attempts==before+1,"offline portrait retried");
        player.resumeArtwork();drain();
        check(Net.attempts==before+2&&bitmap(photo).getWidth()==240,"portrait never recovered");
        Artwork.trim(true);player.resumeArtwork();drain();
        check(Net.attempts==before+2,"reloaded successful portrait");
        Net.fixture=null;
        Track blank=new Track("604","","","remote:","","",0);
        ArtResume missing=new ArtResume(image,blank);
        Artwork.show(image,blank,800);drain();
        missing.resumeArtwork();drain();
        check(missing.retries==0&&Net.attempts==before+2&&image.getDrawable() instanceof Sleeve,"requested absent artwork");
    }
    public static void main(String[] args)throws Exception{
        boolean verify=args[0].equals("check");
        load(verify);
        cards(verify);
        if(verify){offline();detached();scrolling();identity();}
        saturated(verify,false);saturated(verify,true);
        if(verify){resumeDetail(true);resumeDetail(false);resumePortrait();sharedLegacy();sharedRows();}
        if(verify){
            Artwork.trim(true);
            Artwork.pressure(10);
            Track a=track(8091),b=track(8092);
            fixture(ArtKey.source(a),1600);fixture(ArtKey.source(b),1600);
            CoverView one=bind(a,1100),two=bind(b,1100);
            ImageView.nextFrame();
            check(Workers.ready.size()==1,"reduced thumbnail concurrency");
            drain();
            check(bitmap(one).getWidth()<=832&&bitmap(two).getWidth()<=832,"memory warning decode budget");
            android.os.SystemClock.now+=61000;
            Artwork.pressure(20);
            CoverView recovered=bind(a,1100);drain();
            check(bitmap(recovered).getWidth()>832,"recover after pressure, ignore UI hidden");
            System.out.println("Artwork pipeline OK");
        }
    }
}

final class Core {
    static boolean offline;
    static final class Track {
        final String id,source,cover;
        String portrait="";
        String look(int field){return field==2?portrait:"";}
        final long localBytes=0;
        Track(String i,String t,String a,String s,String c,String f,int ms){id=i;source=s;cover=c;}
        boolean local(){return source.startsWith("content:");}
    }
    static Track playing;
    static Track current(){return playing;}
    static boolean on(String key){return "covers".equals(key)||"offline".equals(key)&&offline;}
    static int number(String key,int fallback){return key.equals("budget")?0:fallback;}
    static final Core app=new Core();
    File getCacheDir(){return new File(System.getProperty("java.io.tmpdir"));}
    android.content.ContentResolver getContentResolver(){throw new AssertionError("document access");}
}
final class Net {
    static int attempts,parses;
    static String fixture;
    static final Net ui=new Net();
    final ArrayDeque<Runnable> ready=new ArrayDeque<>(),delayed=new ArrayDeque<>();
    void post(Runnable r){ready.add(r);}
    void postDelayed(Runnable r,long ms){delayed.add(r);}
    void removeCallbacks(Runnable r){delayed.remove(r);}
    void timers(){while(!delayed.isEmpty())delayed.remove().run();}
    static boolean signed(){return true;}
    static java.net.URL url(String address)throws Exception{parses++;return new java.net.URL(address);}
    static javax.net.ssl.HttpsURLConnection imageData(String url)throws Exception{
        attempts++;
        if(!url.equals(fixture))throw new IOException("synthetic failure");
        return new javax.net.ssl.HttpsURLConnection(new java.net.URL(url)){
            public void connect(){throw new AssertionError("network not allowed");}
            public void disconnect(){}
            public boolean usingProxy(){return false;}
            public String getCipherSuite(){return "";}
            public java.security.cert.Certificate[] getLocalCertificates(){return null;}
            public java.security.cert.Certificate[] getServerCertificates(){return null;}
            public String getContentEncoding(){return null;}
            public long getContentLengthLong(){return 4;}
            public InputStream getInputStream(){
                return new ByteArrayInputStream(java.nio.ByteBuffer.allocate(4).putInt(480).array());
            }
        };
    }
}
final class Workers extends AbstractExecutorService {
    static final ArrayDeque<Runnable> ready=new ArrayDeque<>();
    static ExecutorService pool(String role,int slots,boolean... daemon){return new Workers();}
    public void execute(Runnable r){ready.add(r);}
    public void shutdown(){}
    public boolean isShutdown(){return false;}
    public boolean isTerminated(){return false;}
    public boolean awaitTermination(long timeout,TimeUnit unit){return false;}
    public List<Runnable> shutdownNow(){return Collections.emptyList();}
}
final class Offline {static boolean playable(Track t){return false;}}
final class RsStrip {static boolean effects(){return false;}}
final class RsMotion {static final android.animation.TimeInterpolator MOVE=null;}
final class R {static final class drawable {static final int i_music=1;}}
final class Art {
    static int PANEL=123;
    static int dp(int size){return size;}
    static GradientDrawable rounded(int tint,int radius){return new GradientDrawable();}
}
final class Sleeve extends Drawable {Sleeve(String id){}}
final class TraceLine {
    TraceLine n(String key,long value){return this;}
    TraceLine error(Exception e){return this;}
}
final class Journal {
    static void event(String name,long value,TraceLine... fields){}
    static long now(){return 0;}
    static long elapsed(long t){return 0;}
    static TraceLine span(long t){return new TraceLine();}
}
