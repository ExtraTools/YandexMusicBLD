package app.local.yandexmusicbld;
import java.io.*;
import java.util.*;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.widget.ImageView;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Core.*;

final class Artwork {
    // Two list reads at most. A slow pair of thumbnails must not hold up
    // the current song, its notification, or a full-screen portrait.
    private static final java.util.concurrent.ExecutorService pool=Workers.pool("art",3);
    private static final java.util.concurrent.ExecutorService cancelDocuments=Workers.pool("art-cancel",1,true);
    private static final android.util.LruCache<String,Bitmap> images=new android.util.LruCache<String,Bitmap>(16*1024*1024){
        protected int sizeOf(String k,Bitmap b){return b.getAllocationByteCount();}
    };
    // Two requested sizes can decode to exactly the same pixels. Keep one
    // charged bitmap, with bounded string aliases that never pin evicted art.
    private static final android.util.LruCache<String,String> aliases=new android.util.LruCache<>(512);
    private static final android.util.LruCache<String,Track> cards=new android.util.LruCache<>(128);
    private static Bitmap cached(String key){
        Bitmap exact=images.get(key);
        if(exact!=null)return exact;
        String other=aliases.get(key);
        return other==null?null:images.get(other);
    }
    // Only the main looper reads the subscriptions. Workers receive one
    // concrete decode at a time, never an unbounded queue of old ListView rows.
    private static final class Target extends java.lang.ref.WeakReference<ImageView> {
        String id;
        Target(ImageView view,String id){super(view);this.id=id;}
    }
    private static final class Job {
        final long created=Journal.now();
        long downloadMs;
        int received;
        final String key,source;
        final Track track;
        final int edge,token;
        final List<Target> targets=new ArrayList<>();
        java.util.function.Consumer<Bitmap> notification;
        Track notified;
        boolean detail,deferred,diskOnly;
        volatile boolean abandoned;
        volatile android.os.CancellationSignal document;
        void abandon(){
            if(abandoned)return;
            abandoned=true;
            fetch.cancel();
            android.os.CancellationSignal signal=document;
            if(signal!=null)cancelDocuments.execute(()->{
                try{signal.cancel();}catch(RuntimeException ignored){}
            });
        }
        final MediaRequest fetch=new MediaRequest();
        // Passed directly to a waiting decode of the same URL. Never hold
        // encoded data on the pending list or in the decoded bitmap cache.
        byte[] encoded;
        int originalEdge;
        // Only a cache key and sizes, never a bitmap or a byte array in the
        // waiting queue when a newer playback request takes the free slot.
        String larger;
        int largerEdge,shrink;
        Job(String key,String source,Track track,int edge,int token){
            this.key=key;this.track=track;this.edge=edge;this.token=token;
            this.source=source;
        }
        int priority(){
            if(notification!=null||track==current())return 3;
            if(detail||"avatar:".equals(track.source))return 2;
            return 1;
        }
        private boolean attached(ImageView v,String id){
            if(v==null||!key.equals(v.getTag()))return false;
            if(v.isAttachedToWindow())return true;
            // Only the detached view owns its retry. The static helper
            // keeps the completed job, bytes and other targets out of it.
            if(v instanceof CoverView){
                // A reattached album row needs its own legacy key.
                Track retry=track.id.equals(id)?track:new Track(id,"","","remote:",track.cover,"",0);
                ((CoverView)v).retryOnAttach(binding(v,key,source,token,retry,edge));
            }
            return false;
        }
        boolean live(){
            if(abandoned||epoch!=token||!allowed(track))return false;
            if(notification!=null&&current()!=notified){notification=null;notified=null;}
            targets.removeIf(w->!attached(w.get(),w.id));
            return notification!=null||!targets.isEmpty();
        }
        void deliver(Bitmap bitmap){
            if(notification!=null)notification.accept(bitmap);
            for(Target ref:targets){
                ImageView v=ref.get();
                if(!attached(v,ref.id))continue;
                if(v instanceof CoverView)((CoverView)v).loaded(bitmap);
                else v.setImageBitmap(bitmap);
            }
        }
        // Allocate only on a miss. Snapshot live IDs on the UI looper,
        // never the views themselves. Each ID is checked once per read.
        LinkedHashSet<String> legacy;
        int probed;
        void candidate(String id){
            if(track.id.equals(id)||source.equals(id)||!TrackKey.cover(id))return;
            if(diskMiss(source,id))return;
            if(legacy==null)legacy=new LinkedHashSet<>();
            legacy.add(id);
        }
        boolean moreFiles(){
            probed=legacy==null?0:legacy.size();
            String prefix=token+":"+source+"@";
            for(int size:BUCKETS){
                Job row=jobs.get(prefix+size);
                if(row==null||!row.live())continue;
                for(Target target:row.targets)candidate(target.id);
                if(row.notified!=null)candidate(row.notified.id);
            }
            return legacy!=null&&legacy.size()>probed;
        }
        void unavailable(){
            boolean missing=noPicture(track,source);
            for(Target ref:targets){
                ImageView v=ref.get();
                if(attached(v,ref.id))fallback(v,track,missing);
            }
        }
    }
    private static final LinkedHashMap<String,Job> jobs=new LinkedHashMap<>();
    private static final Map<String,Job> reading=new HashMap<>();
    private static int untilSweep;
    private static final int THUMBNAIL=207;
    private static final int[] BUCKETS={THUMBNAIL,520,800,1100};
    // On a cold play the notification and the page can both request
    // the same remote image before the first audio connection even starts.
    // Let the selected stream establish itself first. Hits in RAM or on
    // disk are always immediate. Never hold an artwork worker waiting on
    // another queue, and never wait indefinitely for an unresponsive URL.
    private static volatile String deferredCover;
    private static Object audioOwner;
    private static final Runnable allowCover=()->audioOpened(audioOwner);
    static void audioStarting(Object owner,Track track){
        if(!visible()||track.cover.isEmpty()||on("offline")||Offline.playable(track))return;
        Net.ui.removeCallbacks(allowCover);
        audioOwner=owner;deferredCover=track.cover;
        Net.ui.postDelayed(allowCover,1500);
        pump(null);
    }
    static void audioOpened(Object owner){
        if(owner==null||owner!=audioOwner)return;
        audioOwner=null;deferredCover=null;
        Net.ui.removeCallbacks(allowCover);
        pump(null);
    }
    // Values are keys, not second references to large bitmaps.
    private static final android.util.LruCache<String,String> previews=new android.util.LruCache<>(256);
    // Tiny covers, notifications and the mini-player share one bitmap.
    private static volatile long reducedUntil;
    static void pressure(int level){
        // UI_HIDDEN is a visibility change, not a RAM warning.
        if(level>=10&&level!=20)reducedUntil=Math.max(reducedUntil,
            android.os.SystemClock.elapsedRealtime()+(level>=15?120000L:60000L));
    }
    private static boolean reduced(){
        return on("eco")||android.os.SystemClock.elapsedRealtime()<reducedUntil;
    }
    private static int bucket(int size){
        if(reduced())size=Math.min(520,size);
        return size<=THUMBNAIL?THUMBNAIL:size<=520?520:size<=800?800:1100;
    }
    static void trim(boolean severe){
        images.trimToSize(severe?0:images.maxSize()/3);
        if(severe){
            retry();localWithoutArt.evictAll();previews.evictAll();aliases.evictAll();cards.evictAll();ArtKey.trim();
        }
    }
    static void retry(){absent.evictAll();diskAbsent.evictAll();}
    static boolean visible(){return on("covers")&&(!on("eco")||on("saveArt"));}
    private static boolean allowed(Track track){
        return "avatar:".equals(track.source)?Net.signed():visible();
    }
    private static final android.util.LruCache<String,Long> absent=new android.util.LruCache<>(600);
    // A hit under one legacy ID can publish the full image for every song
    // on the album. Keep per-ID deadlines, but invalidate by shared source.
    private static final android.util.LruCache<String,HashMap<String,Long>> diskAbsent=
        new android.util.LruCache<String,HashMap<String,Long>>(256){
            protected int sizeOf(String key,HashMap<String,Long> ids){return ids.size();}
        };
    private static boolean diskMiss(String source,String id){
        HashMap<String,Long> ids=diskAbsent.get(source);
        Long until=ids==null?null:ids.get(id);
        return until!=null&&until>android.os.SystemClock.elapsedRealtime();
    }
    private static void rememberMissing(Job job,long until){
        // Remove before changing size so LruCache accounts for all IDs.
        HashMap<String,Long> ids=diskAbsent.remove(job.source);
        if(ids==null)ids=new HashMap<>();
        ids.put(job.track.id,until);
        if(job.legacy!=null)for(String id:job.legacy)ids.put(id,until);
        if(ids.size()<=diskAbsent.maxSize())diskAbsent.put(job.source,ids);
    }
    private static final android.util.LruCache<String,Boolean> localWithoutArt=new android.util.LruCache<>(2048);
    // Match the same document version as the bitmap cache. A replacement
    // with an embedded picture can keep its URI and change its byte count.
    private static boolean noPicture(Track track,String source){
        return track.local()?localWithoutArt.get(source)!=null:track.cover.isEmpty();
    }
    private static boolean blocked(String source){
        Long until=absent.get(source);
        return until!=null&&until>android.os.SystemClock.elapsedRealtime();
    }
    private static boolean retryLater(Track track,String source){
        if(track.local())return blocked(source);
        // A shared URL failure only rules out another network request.
        // Another track can still own an older file indexed by track ID.
        if(!on("offline")&&!blocked(source))return false;
        return diskMiss(source,track.id);
    }
    private static volatile int epoch;
    static int generation(){return epoch;}
    static synchronized void invalidate(){
        epoch++;trim(true);
        // Cache clearing can run on a worker. Subscriptions belong to the UI.
        Net.ui.post(Artwork::discard);
    }
    static File folder(){return new File(app.getCacheDir(),"covers");}
    static long size(File dir){
        File[] files=dir.listFiles();if(files==null)return 0;
        long bytes=0;for(File f:files)if(f.isFile())bytes+=f.length();return bytes;
    }
    private static final CacheFiles.Covers inventory=new CacheFiles.Covers();
    static void clear(File dir){
        invalidate();inventory.clear(dir);images.evictAll();
    }
    static void reduce(){inventory.reduce(folder(),number("budget",128)*1000000L);}
    private static byte[] embedded(Job job)throws Exception{
        Track t=job.track;
        if(localWithoutArt.get(job.source)!=null)return null;
        android.os.CancellationSignal request=new android.os.CancellationSignal();
        job.document=request;
        try{
            if(job.abandoned||job.token!=epoch)return null;
            try(android.content.res.AssetFileDescriptor fd=app.getContentResolver()
                    .openAssetFileDescriptor(Uri.parse(t.source),"r",request)){
                if(fd==null||job.abandoned||job.token!=epoch)return null;
                MediaMetadataRetriever r=new MediaMetadataRetriever();
                try{
                    if(fd.getDeclaredLength()<0)r.setDataSource(fd.getFileDescriptor());
                    else r.setDataSource(fd.getFileDescriptor(),fd.getStartOffset(),fd.getDeclaredLength());
                    byte[] data=r.getEmbeddedPicture();
                    if(data==null||data.length==0){
                        if(job.token==epoch&&!job.abandoned)localWithoutArt.put(job.source,true);
                        return null;
                    }
                    if(data.length>12000000)return null;
                    job.received=data.length;
                    return data;
                }finally{r.release();}
            }
        }finally{job.document=null;}
    }
    private static Bitmap disk(Job job,File file)throws IOException{
        if(!file.isFile())return null;
        long len=file.length();
        if(len<=0||len>4000000)return null;
        try{
            byte[] data=java.nio.file.Files.readAllBytes(file.toPath());
            if(job.abandoned||job.token!=epoch)return null;
            Bitmap result=unpack(job,data);
            if(result!=null){
                long now=System.currentTimeMillis();
                if(now-file.lastModified()>3600000L)file.setLastModified(now);
                return result;
            }
            // Never pin a truncated response in the persistent cache.
            if(!job.abandoned&&job.token==epoch&&file.delete())inventory.reset();
        }catch(FileNotFoundException|java.nio.file.NoSuchFileException reclaimed){inventory.reset();}
        return null;
    }
    // Older versions used the track ID. Migrate a hit without copying.
    private static Bitmap legacy(Job job,File file,String id)throws IOException{
        File old=new File(file.getParentFile(),id);
        Bitmap found=disk(job,old);
        if(found!=null&&!job.abandoned&&job.token==epoch&&!file.exists())old.renameTo(file);
        return found;
    }
    private static Bitmap readPicture(Job job)throws Exception{
        Track t=job.track;
        if(t.local())return unpack(job,embedded(job));
        if(!TrackKey.cover(t.id)||t.cover.isEmpty())return null;
        File folder=folder(),file=new File(folder,job.source);
        boolean checked=job.deferred;
        job.deferred=false;
        Bitmap found=checked?null:disk(job,file);
        if(!checked&&found==null&&!job.abandoned&&job.token==epoch&&!job.source.equals(t.id))
            found=legacy(job,file,t.id);
        if(found!=null||job.abandoned||job.token!=epoch)return found;
        if(on("offline")||blocked(job.source)){job.diskOnly=true;return null;}
        if(t.cover.equals(deferredCover)){job.deferred=true;return null;}
        long transfer=Journal.now();
        byte[] bytes=job.fetch.open(()->download(job));
        job.downloadMs=Journal.elapsed(transfer);job.received=bytes==null?0:bytes.length;
        if(job.abandoned||job.token!=epoch)return null;
        Bitmap bitmap=unpack(job,bytes);
        if(bitmap!=null&&!job.abandoned){
            synchronized(inventory){
                if(job.token==epoch&&!job.abandoned){
                    try{inventory.store(file,bytes,number("budget",128)*1000000L);}
                    catch(IOException issue){Journal.event("cover_error",2);}
                }
            }
        }
        return bitmap;
    }
    private static byte[] download(Job job)throws Exception{
        HttpsURLConnection cn=Net.imageData(job.track.cover);
        try{
            MediaRequest.watch(cn);
            long length=cn.getContentEncoding()==null?cn.getContentLengthLong():-1;
            if(length>4000000)return null;
            return BoundedBody.read(cn.getInputStream(),length,4000000,
                ()->job.abandoned||job.token!=epoch||on("offline"));
        }finally{MediaRequest.detach(cn);MediaRequest.release(cn);}
    }
    static void card(ImageView v,String address,int size,boolean round){
        card(v,address,size,round,false);
    }
    private static final java.util.regex.Pattern AVATAR=
        java.util.regex.Pattern.compile("[0-9a-zA-Z_-]+(?:/[0-9a-zA-Z_-]+)*");
    static void avatar(ImageView v,String id){
        if(id.length()>140||!AVATAR.matcher(id).matches()||!Net.signed()){
            if(v instanceof CoverView)((CoverView)v).resetBinding();
            v.setTag(null);v.setImageBitmap(null);return;
        }
        // Same CDN rendition as the RS client. Both profile and home share
        // one small image and the existing bounded offline artwork cache.
        card(v,"avatars.yandex.net/get-yapic/"+id+"/islands-retina-50",100,true,true);
    }
    private static void card(ImageView v,String address,int size,boolean round,boolean avatar){
        try{
            String url=address;
            if(address.contains("%%")){
                if(reduced())size=Math.min(520,size);
                int tile=size<=200?200:size<=520?400:size<=800?600:1000;
                String shape=address.contains("/get-music-feed-promotion/")?"m1000x1000":tile+"x"+tile;
                url=address.replace("%%",shape);
            }
            if(url.startsWith("//"))url="https:"+url;
            if(!url.startsWith("https://"))url="https://"+url;
            Track card=cards.get(url);
            if(card==null||avatar!="avatar:".equals(card.source)){
                String name=Net.url(url).getHost();
                if(!name.endsWith(".yandex.net")&&!name.endsWith(".yandex.ru")&&!name.endsWith(".yastatic.net")&&!name.endsWith(".yandex.com"))throw new IOException();
                card=new Track(ArtKey.disk(url),"","",avatar?"avatar:":"art:",url,"",0);
                cards.put(url,card);
            }
            show(v,card,size,true);
            background(v,round?100:14,false);
        }catch(Exception invalid){
            if(v instanceof CoverView)((CoverView)v).resetBinding();
            v.setTag(null);
            if(avatar)v.setImageBitmap(null);else v.setImageDrawable(new Sleeve(address));
        }
    }
    private static Bitmap existing(Track t,String source){
        if(!visible())return null;
        String prefix=epoch+":"+source+"@";
        Bitmap b=images.get(prefix+1100);
        if(b==null)b=images.get(prefix+800);
        if(b==null)b=images.get(prefix+520);
        if(b==null)b=images.get(prefix+THUMBNAIL);
        if(b==null&&!t.cover.isEmpty()){
            String related=previews.get(epoch+":"+ArtKey.family(t.cover));
            if(related!=null)b=images.get(related);
        }
        return b;
    }
    // A detail page can reuse a decoded thumbnail while the separate album
    // URL loads. Leave the image request tag alone so the full cover can win.
    static void preview(ImageView target,String address){
        if(!visible()||target.getDrawable()!=null&&!(target.getDrawable() instanceof Sleeve))return;
        String key=previews.get(epoch+":"+ArtKey.family(address));
        if(key==null)return;
        Bitmap image=images.get(key);
        if(image!=null)target.setImageBitmap(image);
    }
    static void preview(ImageView target,Track match){
        if(target.getDrawable()!=null&&!(target.getDrawable() instanceof Sleeve))return;
        Bitmap image=match==null?null:existing(match,ArtKey.source(match));
        if(image!=null)target.setImageBitmap(image);
    }
    // A generated sleeve is the final state for genuinely missing art.
    // Never flash one between a list thumbnail and the album photograph.
    private static void fallback(ImageView v,Track t,boolean missing){
        if(v==null||"avatar:".equals(t.source))return;
        if(v instanceof CoverView)((CoverView)v).retryArtwork=!missing;
        if(v.getDrawable()==null)v.setImageDrawable(new Sleeve(t.id));
    }
    private static void background(ImageView v,int radius,boolean keepCustom){
        if(v instanceof CoverView)((CoverView)v).coverBackground(Art.PANEL,Art.dp(radius),keepCustom);
        else if(!keepCustom)v.setBackground(Art.rounded(Art.PANEL,Art.dp(radius)));
    }
    static void show(ImageView v,Track t,int size){
        show(v,t,size,false);
    }
    private static void show(ImageView v,Track t,int size,boolean card){
        int token=epoch,edge=bucket(size);
        String source=ArtKey.source(t),key=token+":"+source+"@"+edge;
        boolean same=key.equals(v.getTag());
        if(!same&&v instanceof CoverView)((CoverView)v).resetBinding();
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);v.setClipToOutline(true);
        if(!card)background(v,size>200?24:11,same);
        if(!allowed(t)){v.setTag(null);v.setImageResource(R.drawable.i_music);return;}
        v.setTag(key);
        Bitmap prev=cached(key);
        if(prev!=null){
            if(v instanceof CoverView)((CoverView)v).cancelRequest();
            if(!same||!(v.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)||
                ((android.graphics.drawable.BitmapDrawable)v.getDrawable()).getBitmap()!=prev)v.setImageBitmap(prev);
            return;
        }
        boolean missing=noPicture(t,source);
        if(!same){
            if("avatar:".equals(t.source)){
                // A failed refresh must not leave the previous account's face.
                if(v.getDrawable()!=null)v.setImageBitmap(null);
            }else{
                Bitmap tiny=missing?null:existing(t,source);
                if(tiny!=null)v.setImageBitmap(tiny);
                else if(missing)v.setImageDrawable(new Sleeve(t.id));
                else if(v instanceof CoverView)((CoverView)v).pendingImage();
                else v.setImageDrawable(null);
            }
        }
        // A known miss can paint in this traversal. Preserve a thumbnail
        // or a station's own motif when only its larger rendition failed.
        if(missing||retryLater(t,source)){
            if(v instanceof CoverView)((CoverView)v).cancelRequest();
            fallback(v,t,missing);return;
        }
        // The layout pass can rebind a row many times before it is drawn.
        // Skip all obsolete bindings before touching storage or the network.
        Runnable bind=binding(v,key,source,token,t,edge);
        if(v instanceof CoverView)((CoverView)v).schedule(bind);else v.postOnAnimation(bind);
    }
    private static Runnable binding(ImageView v,String key,String source,int token,Track t,int edge){
        return ()->{
            if(token!=epoch||!key.equals(v.getTag())||!v.isAttachedToWindow())return;
            subscribe(key,source,token,t,edge,v,null);
        };
    }
    static void obtain(Track t,int size,java.util.function.Consumer<Bitmap> subscriber){
        int token=epoch,edge=bucket(size);
        String source=ArtKey.source(t);
        subscribe(token+":"+source+"@"+edge,source,token,t,edge,null,subscriber);
    }
    // Let a reparented header and the next frame's row bindings subscribe
    // before cancelling a slow transfer. One sweep for the whole traversal.
    private static boolean sweepPosted;
    static void recycled(Object tag){
        if(tag!=null&&!sweepPosted&&jobs.containsKey(tag)){
            sweepPosted=true;
            Net.ui.postDelayed(()->{sweepPosted=false;discard();},64);
        }
    }
    private static boolean wanted(Job active){
        if(active.live())return true;
        if(active.abandoned||active.token!=epoch||!allowed(active.track))return false;
        // A different resolution on the same source can use these bytes.
        String prefix=active.token+":"+active.source+"@";
        for(int edge:BUCKETS)if(edge!=active.edge){
            Job waiting=jobs.get(prefix+edge);
            if(waiting!=null&&waiting.live())return true;
        }
        return false;
    }
    private static void discard(){
        for(Job active:reading.values())if(!wanted(active)){
            active.abandon();jobs.remove(active.key,active);
        }
        jobs.values().removeIf(x->reading.get(x.source)!=x&&!x.live());
        pump(null);
    }
    private static void subscribe(String key,String source,int token,Track t,int edge,ImageView target,java.util.function.Consumer<Bitmap> listener){
        if(!allowed(t))return;
        Bitmap cached=cached(key);
        if(cached!=null){if(target!=null)target.setImageBitmap(cached);else listener.accept(cached);return;}
        boolean missing=noPicture(t,source);
        if(missing||retryLater(t,source)){fallback(target,t,missing);return;}
        Job job=jobs.computeIfAbsent(key,k->new Job(k,source,t,edge,token));
        if(target!=null){
            for(Target ref:job.targets)if(ref.get()==target){ref.id=t.id;return;}
            job.targets.add(new Target(target,t.id));
            if(target instanceof CoverView&&((CoverView)target).detailArt())job.detail=true;
        }else{job.notification=listener;job.notified=t;}
        // The next selection always checks its subscribers. During a fling
        // prune the rest in batches instead of rescanning every waiting row
        // for each new thumbnail.
        if(jobs.size()<=32)untilSweep=0;
        else if(--untilSweep<=0){
            jobs.values().removeIf(x->reading.get(x.source)!=x&&!x.live());
            untilSweep=16;
        }
        if(reading.size()>=2){
            boolean priority=job.priority()>1;
            for(Job active:reading.values()){
                // A slow document provider must not occupy both thumbnail
                // slots once its rows have scrolled completely out of view.
                if(active!=job&&(priority||active.track.local())&&!wanted(active)){
                    active.abandon();jobs.remove(active.key,active);
                }
            }
            // Only a detail image or the current track can take slot three.
            // Even a cancelled reader owns its slot until its worker exits.
            if(!priority)return;
        }
        pump(null);
    }
    private static void pump(Job prior){
        // Keep a slot for now-playing artwork. Under memory pressure,
        // restrict new list work, without cancelling useful reads or hits.
        final int rows=reduced()?1:2;
        while(reading.size()<=rows){
            Job choice=null;
            int best=0;
            boolean share=false;
            for(Iterator<Job> it=jobs.values().iterator();it.hasNext();){
                Job job=it.next();
                boolean ready=prior!=null&&prior.encoded!=null&&prior.token==job.token&&job.source.equals(prior.source);
                // A continuation decodes the bytes we just fetched. It can
                // finish in the same slot without starting a third list I/O.
                // The current track and notification always take precedence.
                if(!ready&&job.priority()==1&&(reading.size()>=rows||choice!=null))continue;
                if(reading.containsKey(job.source))continue;
                if(!job.live()){it.remove();continue;}
                if(!ready&&job.deferred&&job.track.cover.equals(deferredCover))continue;
                int rank=ready?Math.max(2,job.priority()):job.priority();
                if(rank>best||ready&&!share&&rank==best){
                    choice=job;best=rank;share=ready;
                }
                if(best==3)break;
            }
            if(choice==null||reading.size()>=rows&&best<2)return;
            // A second resolution can use the bytes without another network
            // or disk read, even when persistent cover storage is disabled.
            Job selected=choice;
            if(share){
                selected.encoded=prior.encoded;
                selected.originalEdge=prior.originalEdge;
            }
            reading.put(selected.source,selected);
            pool.execute(()->decode(selected));
        }
    }
    private static int sampleSize(int edge,int size){
        int sample=1;
        while(edge/sample>size*1.6f)sample*=2;
        return sample;
    }
    private static Bitmap unpack(Job job,byte[] data){
        if(data==null||data.length==0||job.abandoned||job.token!=epoch)return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        int edge=job.originalEdge;
        if(edge==0){
            opts.inSampleSize=1;opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,opts);opts.inJustDecodeBounds=false;
            edge=Math.max(opts.outWidth,opts.outHeight);
            if(edge<1||edge>65535||job.abandoned||job.token!=epoch)return null;
        }
        opts.inSampleSize=sampleSize(edge,job.edge);
        Bitmap result=BitmapFactory.decodeByteArray(data,0,data.length,opts);
        if(result!=null){job.encoded=data;job.originalEdge=edge;}
        return result;
    }
    // A worker is exclusive to a source. Its other resolutions are still in
    // the UI queue. Satisfy only identical samples, or a known shared miss.
    private static void siblings(Job job,Bitmap bitmap){
        String prefix=job.token+":"+job.source+"@";
        int sample=sampleSize(job.originalEdge,job.edge);
        for(int edge:BUCKETS){
            if(edge==job.edge)continue;
            String key=prefix+edge;
            Job waiting=jobs.get(key);
            if(bitmap!=null){
                int wanted=sampleSize(job.originalEdge,edge);
                if(sample!=wanted){
                    if(job.key.equals(aliases.get(key)))aliases.remove(key);
                    if(waiting!=null&&wanted>sample){
                        waiting.larger=job.key;waiting.largerEdge=job.originalEdge;waiting.shrink=wanted/sample;
                    }
                    continue;
                }
                aliases.put(key,job.key);
            }else if(waiting==null||!noPicture(waiting.track,job.source)&&!retryLater(waiting.track,job.source))continue;
            if(waiting!=null){
                jobs.remove(key);
                if(waiting.live()){
                    if(bitmap==null)waiting.unavailable();else waiting.deliver(bitmap);
                }
            }
        }
    }
    // A queued notification may have preempted the encoded handoff. If the
    // larger rendition still lives in the LRU, a worker can downscale it.
    // Never upscale a preview and never pin an image while waiting.
    private static Bitmap smaller(Job job){
        if(job.larger==null)return null;
        Bitmap source=images.get(job.larger);
        if(source==null||source.isRecycled())return null;
        int w=Math.max(1,Math.round(source.getWidth()/(float)job.shrink));
        int h=Math.max(1,Math.round(source.getHeight()/(float)job.shrink));
        Bitmap copy=Bitmap.createScaledBitmap(source,w,h,true);
        job.originalEdge=job.largerEdge;
        return copy;
    }
    private static void decode(Job job){
        long began=Journal.now();
        Bitmap bitmap=null;
        try{
            if(job.token!=epoch||job.abandoned)return;
            if(job.legacy!=null){
                int i=0;
                File file=new File(folder(),job.source);
                for(String id:job.legacy){
                    if(job.abandoned||job.token!=epoch)break;
                    if(i++<job.probed)continue;
                    try{bitmap=legacy(job,file,id);}catch(IOException ignored){}
                    if(bitmap!=null)break;
                }
            }else if(job.encoded!=null){job.deferred=false;bitmap=unpack(job,job.encoded);}
            else{
                bitmap=smaller(job);
                if(bitmap==null)bitmap=readPicture(job);
                else job.deferred=false;
            }
        }catch(Exception failure){
            if(!job.abandoned&&job.token==epoch)
                Journal.event("cover_error",1,Journal.span(began).n("local",job.track.local()?1:0)
                    .n("priority",job.detail?2:1).n("edge",job.edge).error(failure));
        }
        catch(OutOfMemoryError insufficient){trim(true);Journal.event("cover_error",3);}
        finally{
            Bitmap done=bitmap;
            long decoded=Journal.now();
            Net.ui.post(()->{
                // Keep the source slot until late subscribers have also
                // exhausted their old files. Never start a second HTTP call.
                if(done==null&&!job.deferred&&!job.abandoned&&job.token==epoch&&!job.track.local()&&job.moreFiles()){
                    pool.execute(()->decode(job));return;
                }
                reading.remove(job.source,job);
                if(job.deferred&&job.token==epoch&&!job.abandoned){
                    // Keep the original subscriptions. In particular this
                    // is not a missing image and must not enter the miss cache.
                    pump(null);return;
                }
                jobs.remove(job.key,job);
                if(job.token==epoch&&!job.abandoned){
                    if(done==null){
                        long until=android.os.SystemClock.elapsedRealtime()+15000;
                        if(!job.track.local())rememberMissing(job,until);
                        // A disk-only probe must not extend the URL backoff.
                        if(!job.diskOnly&&(job.track.local()||!on("offline"))&&!noPicture(job.track,job.source))
                            absent.put(job.source,until);
                        siblings(job,null);
                        if(job.live())job.unavailable();
                    }else{
                        images.put(job.key,done);
                        aliases.remove(job.key);
                        absent.remove(job.source);
                        diskAbsent.remove(job.source);
                        if(!job.track.cover.isEmpty())previews.put(job.token+":"+ArtKey.family(job.track.cover),job.key);
                        siblings(job,done);
                        if(job.live()){
                            long cost=Journal.elapsed(job.created);
                            if(cost>=300||job.priority()>=2)
                                Journal.event("art_ready_ms",cost,new TraceLine().n("queue_ms",began-job.created)
                                    .n("worker_ms",decoded-began).n("net_ms",job.downloadMs).n("bytes",job.received)
                                    .n("dispatch_ms",Journal.elapsed(decoded)).n("edge",job.edge).n("priority",job.priority()));
                            job.deliver(done);
                        }
                    }
                }
                pump(done==null||job.abandoned?null:job);
                job.legacy=null;job.encoded=null;
            });
        }
    }
}

