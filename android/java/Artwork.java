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
    // Only the main looper reads the subscriptions. Workers receive one
    // concrete decode at a time, never an unbounded queue of old ListView rows.
    private static final class Job {
        final long created=Journal.now();
        long downloadMs;
        int received;
        final String key,source;
        final Track track;
        final int edge,token;
        final List<java.lang.ref.WeakReference<ImageView>> targets=new ArrayList<>();
        java.util.function.Consumer<Bitmap> notification;
        Track notified;
        boolean detail,deferred;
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
        Job(String key,String source,Track track,int edge,int token){
            this.key=key;this.track=track;this.edge=edge;this.token=token;
            this.source=source;
        }
        int priority(){
            if(notification!=null||track==current())return 3;
            if(detail||"avatar:".equals(track.source))return 2;
            return 1;
        }
        private boolean attached(ImageView v){
            if(v==null||!key.equals(v.getTag()))return false;
            if(v.isAttachedToWindow())return true;
            // Only the detached view owns its retry. The static helper
            // keeps the completed job, bytes and other targets out of it.
            if(v instanceof CoverView)((CoverView)v).retryOnAttach(binding(v,key,source,token,track,edge));
            return false;
        }
        boolean live(){
            if(abandoned||epoch!=token||!allowed(track))return false;
            if(notification!=null&&current()!=notified){notification=null;notified=null;}
            targets.removeIf(w->!attached(w.get()));
            return notification!=null||!targets.isEmpty();
        }
        void deliver(Bitmap bitmap){
            if(notification!=null)notification.accept(bitmap);
            for(java.lang.ref.WeakReference<ImageView> ref:targets){
                ImageView v=ref.get();
                if(!attached(v))continue;
                if(v instanceof CoverView)((CoverView)v).loaded(bitmap);
                else v.setImageBitmap(bitmap);
            }
        }
        void unavailable(){
            for(java.lang.ref.WeakReference<ImageView> ref:targets){
                ImageView v=ref.get();
                if(attached(v))fallback(v,track);
            }
        }
    }
    private static final LinkedHashMap<String,Job> jobs=new LinkedHashMap<>();
    private static final Map<String,Job> reading=new HashMap<>();
    private static int untilSweep;
    private static final int THUMBNAIL=207;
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
    private static int bucket(int size){
        return size<=THUMBNAIL?THUMBNAIL:size<=520?520:size<=800?800:1100;
    }
    static void trim(boolean severe){
        images.trimToSize(severe?0:images.maxSize()/3);
        if(severe){absent.evictAll();localWithoutArt.evictAll();previews.evictAll();ArtKey.trim();}
    }
    static void retry(){absent.evictAll();}
    static boolean visible(){return on("covers")&&(!on("eco")||on("saveArt"));}
    private static boolean allowed(Track track){
        return "avatar:".equals(track.source)?Net.signed():visible();
    }
    private static final android.util.LruCache<String,Long> absent=new android.util.LruCache<>(600);
    private static final android.util.LruCache<String,Boolean> localWithoutArt=new android.util.LruCache<>(2048);
    // Match the same document version as the bitmap cache. A replacement
    // with an embedded picture can keep its URI and change its byte count.
    private static boolean noPicture(Track track,String source){
        return track.local()?localWithoutArt.get(source)!=null:track.cover.isEmpty();
    }
    private static boolean retryLater(Track track,String source,String key){
        // All resolutions of a local track read the same document. A missing
        // provider must not be reopened on every recycled row while offline.
        Long until=absent.get(track.local()?source:key);
        return until!=null&&until>android.os.SystemClock.elapsedRealtime();
    }
    private static volatile int epoch;
    static int generation(){return epoch;}
    static void invalidate(){epoch++;trim(true);}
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
                    job.encoded=data; // Share one provider read across icon and detail sizes.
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
            Bitmap result=unpack(data,job.edge);
            if(result!=null){
                job.encoded=data;
                long now=System.currentTimeMillis();
                if(now-file.lastModified()>3600000L)file.setLastModified(now);
                return result;
            }
            // Never pin a truncated response in the persistent cache.
            if(file.delete())inventory.reset();
        }catch(FileNotFoundException|java.nio.file.NoSuchFileException reclaimed){inventory.reset();}
        return null;
    }
    private static Bitmap readPicture(Job job)throws Exception{
        Track t=job.track;
        if(t.local())return unpack(embedded(job),job.edge);
        if(!TrackKey.cover(t.id)||t.cover.isEmpty())return null;
        File folder=folder(),file=new File(folder,job.source);
        boolean checked=job.deferred;
        job.deferred=false;
        Bitmap found=checked?null:disk(job,file);
        if(!checked&&found==null&&!job.source.equals(t.id)){
            // Older versions used the track ID. Keep those entries usable
            // offline, and migrate a hit without copying or double charging.
            File legacy=new File(folder,t.id);
            found=disk(job,legacy);
            if(found!=null&&job.token==epoch&&!file.exists())legacy.renameTo(file);
        }
        if(found!=null||job.abandoned||job.token!=epoch||on("offline"))return found;
        if(t.cover.equals(deferredCover)){job.deferred=true;return null;}
        long transfer=Journal.now();
        byte[] bytes=job.fetch.open(()->download(job));
        job.downloadMs=Journal.elapsed(transfer);job.received=bytes==null?0:bytes.length;
        if(job.abandoned||job.token!=epoch)return null;
        Bitmap bitmap=unpack(bytes,job.edge);
        if(bitmap!=null){
            job.encoded=bytes;
            synchronized(inventory){
                if(job.token==epoch){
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
    static void avatar(ImageView v,String id){
        if(id.length()>140||!id.matches("[0-9a-zA-Z_-]+(?:/[0-9a-zA-Z_-]+)*"))return;
        // Same CDN rendition as the RS client. Both profile and home share
        // one small image and the existing bounded offline artwork cache.
        card(v,"avatars.yandex.net/get-yapic/"+id+"/islands-retina-50",100,true,true);
    }
    private static void card(ImageView v,String address,int size,boolean round,boolean avatar){
        try{
            int tile=size<=200?200:size<=520?400:size<=800?600:1000;
            String shape=address.contains("/get-music-feed-promotion/")?"m1000x1000":tile+"x"+tile;
            String url=address.replace("%%",shape);
            if(url.startsWith("//"))url="https:"+url;
            if(!url.startsWith("https://"))url="https://"+url;
            String name=Net.url(url).getHost();
            if(!name.endsWith(".yandex.net")&&!name.endsWith(".yandex.ru")&&!name.endsWith(".yastatic.net")&&!name.endsWith(".yandex.com"))throw new IOException();
            show(v,new Track(ArtKey.disk(url),"","",avatar?"avatar:":"art:",url,"",0),size);
            v.setBackground(Art.rounded(Art.PANEL,Art.dp(round?100:14)));
        }catch(Exception invalid){v.setTag(null);v.setImageDrawable(new Sleeve(address));}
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
    private static void fallback(ImageView v,Track t){
        if(v!=null&&v.getDrawable()==null&&!"avatar:".equals(t.source))v.setImageDrawable(new Sleeve(t.id));
    }
    static void show(ImageView v,Track t,int size){
        int token=epoch,edge=bucket(size);
        String source=ArtKey.source(t),key=token+":"+source+"@"+edge;
        boolean same=key.equals(v.getTag());
        if(!same&&v instanceof CoverView)((CoverView)v).resetBinding();
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);v.setClipToOutline(true);
        if(!same)v.setBackground(Art.rounded(Art.PANEL,Art.dp(size>200?24:11)));
        if(!allowed(t)){v.setTag(null);v.setImageResource(R.drawable.i_music);return;}
        v.setTag(key);
        Bitmap prev=images.get(key);
        if(prev!=null){
            if(v instanceof CoverView)((CoverView)v).cancelRequest();
            if(!same||!(v.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)||
                ((android.graphics.drawable.BitmapDrawable)v.getDrawable()).getBitmap()!=prev)v.setImageBitmap(prev);
            return;
        }
        boolean missing=noPicture(t,source);
        if(!same&&!"avatar:".equals(t.source)){
            Bitmap tiny=missing?null:existing(t,source);
            if(tiny!=null)v.setImageBitmap(tiny);
            else if(missing)v.setImageDrawable(new Sleeve(t.id));
            else if(v instanceof CoverView)((CoverView)v).pendingImage();
            else v.setImageDrawable(null);
        }
        // A known miss can paint in this traversal. Preserve a thumbnail
        // or a station's own motif when only its larger rendition failed.
        if(missing||retryLater(t,source,key)){
            if(v instanceof CoverView)((CoverView)v).cancelRequest();
            fallback(v,t);return;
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
    private static void subscribe(String key,String source,int token,Track t,int edge,ImageView target,java.util.function.Consumer<Bitmap> listener){
        if(!allowed(t))return;
        Bitmap cached=images.get(key);
        if(cached!=null){if(target!=null)target.setImageBitmap(cached);else listener.accept(cached);return;}
        if(noPicture(t,source)||retryLater(t,source,key)){fallback(target,t);return;}
        Job job=jobs.computeIfAbsent(key,k->new Job(k,source,t,edge,token));
        if(target!=null){
            for(java.lang.ref.WeakReference<ImageView> ref:job.targets)if(ref.get()==target)return;
            job.targets.add(new java.lang.ref.WeakReference<>(target));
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
                if(active!=job&&(priority||active.track.local())&&!active.live()){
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
        while(reading.size()<3){
            Job choice=null;
            for(Iterator<Job> it=jobs.values().iterator();it.hasNext();){
                Job job=it.next();
                // FIFO thumbnails cannot displace an earlier candidate.
                // A second resolution sharing fresh bytes is the exception.
                if(job.priority()==1&&(reading.size()>=2||
                        choice!=null&&(prior==null||!job.source.equals(prior.source))))continue;
                if(reading.containsKey(job.source))continue;
                if(!job.live()){it.remove();continue;}
                if(job.deferred&&job.track.cover.equals(deferredCover))continue;
                if(choice==null||job.priority()>choice.priority()||
                   (prior!=null&&job.priority()==choice.priority()&&job.source.equals(prior.source)))choice=job;
                if(choice.priority()==3)break;
            }
            if(choice==null||reading.size()>=2&&choice.priority()<2)return;
            // A second resolution can use the bytes without another network
            // or disk read, even when persistent cover storage is disabled.
            Job selected=choice;
            if(prior!=null&&prior.token==selected.token&&selected.source.equals(prior.source))
                selected.encoded=prior.encoded;
            reading.put(selected.source,selected);
            pool.execute(()->decode(selected));
        }
    }
    private static Bitmap unpack(byte[] data,int size){
        if(data==null||data.length==0)return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inSampleSize=1;opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(data,0,data.length,opts);opts.inJustDecodeBounds=false;
        int edge=Math.max(opts.outWidth,opts.outHeight);
        if(edge<1||edge>65535)return null;
        while(edge/opts.inSampleSize>size*1.6f)opts.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(data,0,data.length,opts);
    }
    private static void decode(Job job){
        long began=Journal.now();
        Bitmap bitmap=null;
        try{
            if(job.token!=epoch||job.abandoned)return;
            if(job.encoded!=null){job.deferred=false;bitmap=unpack(job.encoded,job.edge);}
            else bitmap=readPicture(job);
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
                reading.remove(job.source,job);
                if(job.deferred&&job.token==epoch&&!job.abandoned){
                    // Keep the original subscriptions. In particular this
                    // is not a missing image and must not enter the miss cache.
                    pump(null);return;
                }
                jobs.remove(job.key,job);
                if(job.token==epoch){
                    if(done==null){
                        if(!job.abandoned&&(job.track.local()||!on("offline"))&&!noPicture(job.track,job.source))
                            absent.put(job.track.local()?job.source:job.key,android.os.SystemClock.elapsedRealtime()+15000);
                        if(job.live())job.unavailable();
                    }else{
                        images.put(job.key,done);
                        if(!job.track.cover.isEmpty())previews.put(epoch+":"+ArtKey.family(job.track.cover),job.key);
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
                pump(done==null?null:job);
                job.encoded=null;
            });
        }
    }
}

