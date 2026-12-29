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
    private static final java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
    private static final android.util.LruCache<String,Bitmap> images=new android.util.LruCache<String,Bitmap>(16*1024*1024){
        protected int sizeOf(String k,Bitmap b){return b.getAllocationByteCount();}
    };
    // Only the main looper reads the subscriptions. Workers receive one
    // concrete decode at a time, never an unbounded queue of old ListView rows.
    private static final class Job {
        final String key;
        final Track track;
        final int edge,token;
        final List<java.lang.ref.WeakReference<ImageView>> targets=new ArrayList<>();
        java.util.function.Consumer<Bitmap> notification;
        Job(String key,Track track,int edge,int token){
            this.key=key;this.track=track;this.edge=edge;this.token=token;
        }
        boolean live(){
            if(epoch!=token||!visible())return false;
            if(notification!=null&&current()!=track)notification=null;
            targets.removeIf(w->{
                ImageView v=w.get();
                return v==null||!key.equals(v.getTag())||!v.isAttachedToWindow();
            });
            return notification!=null||!targets.isEmpty();
        }
        void deliver(Bitmap bitmap){
            if(notification!=null)notification.accept(bitmap);
            for(java.lang.ref.WeakReference<ImageView> ref:targets){
                ImageView v=ref.get();
                if(v!=null&&key.equals(v.getTag()))v.setImageBitmap(bitmap);
            }
        }
    }
    private static final LinkedHashMap<String,Job> jobs=new LinkedHashMap<>();
    private static final Map<String,Job> reading=new HashMap<>();
    private static final int THUMBNAIL=207;
    // Tiny covers, notifications and the mini-player share one bitmap.
    private static int bucket(int size){
        return size<=THUMBNAIL?THUMBNAIL:size<=520?520:size<=800?800:1100;
    }
    static void trim(boolean severe){
        images.trimToSize(severe?0:images.maxSize()/3);
        if(severe){absent.evictAll();localWithoutArt.evictAll();}
    }
    static void retry(){absent.evictAll();}
    static boolean visible(){return on("covers")&&(!on("eco")||on("saveArt"));}
    private static final android.util.LruCache<String,Long> absent=new android.util.LruCache<>(600);
    private static final android.util.LruCache<String,Boolean> localWithoutArt=new android.util.LruCache<>(2048);
    private static volatile int epoch;
    static void invalidate(){epoch++;images.evictAll();absent.evictAll();localWithoutArt.evictAll();}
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
    private static byte[] readPicture(Track t,int token)throws Exception{
        if(t.local()){
            if(localWithoutArt.get(t.id)!=null)return null;
            MediaMetadataRetriever r=new MediaMetadataRetriever();
            try{
                r.setDataSource(app,Uri.parse(t.source));byte[] data=r.getEmbeddedPicture();
                if(data==null||data.length==0){localWithoutArt.put(t.id,true);return null;}
                return data.length>12000000?null:data;
            }finally{r.release();}
        }
        if(!TrackKey.cover(t.id)||t.cover.isEmpty())return null;
        File file=new File(folder(),t.id);
        if(file.isFile()&&file.length()>0&&file.length()<=4000000){
            long now=System.currentTimeMillis();
            if(now-file.lastModified()>3600000L)file.setLastModified(now);
            try{return java.nio.file.Files.readAllBytes(file.toPath());}
            catch(FileNotFoundException|java.nio.file.NoSuchFileException reclaimed){inventory.reset();}
        }
        if(on("offline"))return null;
        HttpsURLConnection cn=Net.publicData(t.cover);
        try(InputStream is=cn.getInputStream();ByteArrayOutputStream buf=new ByteArrayOutputStream()){
            int r;
            byte[] b=new byte[8192];
            while((r=is.read(b))!=-1){if(buf.size()+r>4000000)return null;buf.write(b,0,r);}
            byte[] bytes=buf.toByteArray();
            synchronized(inventory){
                if(token==epoch){
                    try{inventory.store(file,bytes,number("budget",128)*1000000L);}
                    catch(IOException issue){Journal.event("cover_error",2);}
                }
            }
            return bytes;
        }finally{cn.disconnect();}
    }
    static void card(ImageView v,String address,int size,boolean round){
        try{
            int tile=size<=200?200:size<=520?400:size<=800?600:1000;
            String shape=address.contains("/get-music-feed-promotion/")?"m1000x1000":tile+"x"+tile;
            String url=address.replace("%%",shape);
            if(url.startsWith("//"))url="https:"+url;
            if(!url.startsWith("https://"))url="https://"+url;
            String name=Net.url(url).getHost();
            if(!name.endsWith(".yandex.net")&&!name.endsWith(".yandex.ru")&&!name.endsWith(".yastatic.net")&&!name.endsWith(".yandex.com"))throw new IOException();
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder id=new StringBuilder("art-");
            for(int i=0;i<12;i++)id.append(Integer.toHexString((digest[i]&255)|0x100).substring(1));
            show(v,new Track(id.toString(),"","","art:",url,"",0),size);
            v.setBackground(Art.rounded(0xff351018,Art.dp(round?100:14)));
        }catch(Exception invalid){v.setTag(null);v.setImageDrawable(new Sleeve(address));}
    }
    static void show(ImageView v,Track t,int size){
        int token=epoch,edge=bucket(size);
        String key=token+":"+t.id+"@"+edge;
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);v.setClipToOutline(true);
        v.setBackground(Art.rounded(0xff351018,Art.dp(size>200?24:11)));
        if(!visible()){v.setTag(null);v.setImageResource(R.drawable.i_music);return;}
        boolean same=key.equals(v.getTag());v.setTag(key);
        Bitmap prev=images.get(key);
        if(prev!=null){v.setImageBitmap(prev);return;}
        if(!same){
            Bitmap tiny=edge>THUMBNAIL?images.get(token+":"+t.id+"@"+THUMBNAIL):null;
            if(tiny!=null)v.setImageBitmap(tiny);else v.setImageDrawable(new Sleeve(t.id));
        }
        // The layout pass can rebind a row many times before it is drawn.
        // Skip all obsolete bindings before touching storage or the network.
        v.postOnAnimation(()->{
            if(token!=epoch||!key.equals(v.getTag())||!v.isAttachedToWindow())return;
            subscribe(key,token,t,edge,v,null);
        });
    }
    static void obtain(Track t,int size,java.util.function.Consumer<Bitmap> subscriber){
        int token=epoch,edge=bucket(size);
        subscribe(token+":"+t.id+"@"+edge,token,t,edge,null,subscriber);
    }
    private static void subscribe(String key,int token,Track t,int edge,ImageView target,java.util.function.Consumer<Bitmap> listener){
        if(!visible()||t.local()&&localWithoutArt.get(t.id)!=null||!t.local()&&t.cover.isEmpty())return;
        Bitmap cached=images.get(key);
        if(cached!=null){if(target!=null)target.setImageBitmap(cached);else listener.accept(cached);return;}
        Long until=absent.get(key);if(until!=null&&until>android.os.SystemClock.elapsedRealtime())return;
        Job job=jobs.computeIfAbsent(key,k->new Job(k,t,edge,token));
        if(target!=null){
            for(java.lang.ref.WeakReference<ImageView> ref:job.targets)if(ref.get()==target)return;
            job.targets.add(new java.lang.ref.WeakReference<>(target));
        }else job.notification=listener;
        if(jobs.size()>32)jobs.values().removeIf(x->reading.get(x.track.id)!=x&&!x.live());
        pump();
    }
    private static void pump(){
        while(reading.size()<2){
            Job choice=null;
            for(Iterator<Job> it=jobs.values().iterator();it.hasNext();){
                Job job=it.next();
                if(reading.containsKey(job.track.id))continue;
                if(!job.live()){it.remove();continue;}
                if(choice==null)choice=job;
                if(job.track==current()||job.notification!=null){choice=job;break;}
            }
            if(choice==null)return;
            // Decode at most one size per source at a time. A subsequent
            // large cover can reuse the file the thumbnail just downloaded.
            Job selected=choice;
            reading.put(selected.track.id,selected);
            pool.execute(()->decode(selected));
        }
    }
    private static void decode(Job job){
        Bitmap bitmap=null;
        try{
            if(job.token!=epoch)return;
            byte[] data=readPicture(job.track,job.token);
            if(data==null)return;
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=1;opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,opts);opts.inJustDecodeBounds=false;
            int edge=Math.max(opts.outWidth,opts.outHeight);
            if(edge<1||edge>65535)return;
            while(edge/opts.inSampleSize>job.edge*1.6f)opts.inSampleSize*=2;
            bitmap=BitmapFactory.decodeByteArray(data,0,data.length,opts);
        }catch(Exception ignored){Journal.event("cover_error",1);}
        catch(OutOfMemoryError insufficient){trim(true);Journal.event("cover_error",3);}
        finally{
            Bitmap done=bitmap;
            Net.ui.post(()->{
                jobs.remove(job.key,job);reading.remove(job.track.id,job);
                if(job.token==epoch){
                    if(done==null){
                        if(!on("offline"))absent.put(job.key,android.os.SystemClock.elapsedRealtime()+30000);
                    }else{
                        images.put(job.key,done);if(job.live())job.deliver(done);
                    }
                }
                pump();
            });
        }
    }
}

