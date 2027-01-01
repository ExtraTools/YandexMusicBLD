#!/usr/bin/env bash
# Run the production selectQueue, Store and SessionQueue against a counted
# file sink and a local stand-in for the Android controller. No emulator.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-queue.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
source=android/java
mode=current
if [[ ${1:-} == --baseline ]];then source=$2/android/java;mode=baseline;fi
cat > "$dest/AtomicFile.java" <<'JAVA'
package android.util;
import java.io.*;
import java.util.concurrent.*;
public final class AtomicFile{
    public static boolean fail;
    public static int writes,attempts,aborted;
    public static long bytes;
    public static final class Gate {
        public final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final boolean once;
        public Gate(boolean once){this.once=once;next=this;}
    }
    static volatile Gate next;
    final File f;
    public AtomicFile(File f){this.f=f;}
    public FileInputStream openRead()throws IOException{return new FileInputStream(f);}
    public FileOutputStream startWrite()throws IOException{
        attempts++;
        Gate gate=next;
        if(gate!=null){
            next=null;gate.entered.countDown();
            try{if(!gate.release.await(5,TimeUnit.SECONDS))throw new AssertionError();}
            catch(InterruptedException e){throw new AssertionError(e);}
            if(gate.once)throw new IOException();
        }
        if(fail)throw new IOException();
        return new FileOutputStream(f.getPath()+".new");
    }
    public void finishWrite(FileOutputStream s)throws IOException{
        s.close();java.nio.file.Files.move(new File(f.getPath()+".new").toPath(),f.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        writes++;bytes+=f.length();
    }
    public void failWrite(FileOutputStream s){
        try{s.close();java.nio.file.Files.deleteIfExists(new File(f.getPath()+".new").toPath());aborted++;}
        catch(IOException e){throw new AssertionError(e);}
    }
}
JAVA
cat > "$dest/MediaDescription.java" <<'JAVA'
package android.media;
public class MediaDescription{
    public static int builds;
    public static class Builder{
        public Builder setMediaId(String s){return this;}
        public Builder setTitle(String s){if(s.length()>256)throw new AssertionError();return this;}
        public Builder setSubtitle(String s){return setTitle(s);}
        public MediaDescription build(){builds++;return new MediaDescription();}
    }
}
JAVA
cat > "$dest/MediaSession.java" <<'JAVA'
package android.media.session;
import java.util.*;
public class MediaSession{
    public int updates;
    public List<QueueItem> last;
    public void setQueue(List<QueueItem> items){updates++;last=items;}
    public static class QueueItem{
        public static final long UNKNOWN_ID=-1;
        public final long id;
        public QueueItem(android.media.MediaDescription description,long id){this.id=id;}
    }
}
JAVA
cat > "$dest/Core.java" <<'JAVA'
package app.local.yandexmusicbld;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import android.util.AtomicFile;
import android.media.MediaDescription;
import android.media.session.MediaSession;
class Core{
    static final class Track{
        final String id,title,artist,source,cover,format,albumId,artistId,type,batch,style;
        final int ms,queueRank;
        final boolean explicit;
        Track(String i,String t,String a,String s,String c,String f,int d,String al,String ar,String ty,String b,int r,int e,String st){
            id=i;title=t;artist=a;source=s;cover=c;format=f;ms=d;albumId=al;artistId=ar;type=ty;batch=b;queueRank=r;explicit=e==1;style=st;
        }
        boolean local(){return false;}
    }
    static Track song(int n){return new Track(""+n,"Песня "+n,"Тест","ym:"+n,"","FLAC",150000,"","","","",n,0,"");}
    static List<Track> queue=new ArrayList<>(),library=new ArrayList<>();
    static int index;
    static long playRevision,lineupRevision;
    static class SharedPreferences{
        boolean failCleanup;
        boolean contains(String s){if(failCleanup)throw new IllegalStateException();return false;}
        Editor edit(){return new Editor();}
        static class Editor{
            Editor putString(String k,String v){return this;}
            Editor remove(String key){return this;}
            void apply(){}
        }
    }
    static final SharedPreferences prefs=new SharedPreferences();
    static final Core app=new Core();
    static File root;
    File getFilesDir(){return root;}
    static int calls;
    static String call(String op,Object... args){
        if(op.equals("mediaCommand"))return ""+((int)args[5]+(int)args[7]);
        if(!op.equals("mediaWindow"))throw new AssertionError();
        calls++;
        int n=queue.size(),size=Math.min(25,n),first=Math.min(Math.max(0,index-8),n-size);
        return first+"\t"+(first+size);
    }
    static boolean on(String key){return false;}
    static void send(String what,long time){throw new AssertionError();}
    static int localCount(){return 0;}
JAVA
sed -n '/^    static void selectQueue(.*long issued){$/,/^    }$/p' "$source/Core.java" >> "$dest/Core.java"
cat >> "$dest/Core.java" <<'JAVA'
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void tap(List<Track> tracks,int pos){
        selectQueue(tracks,pos,false,0,"keep",false,false,0L);
        check(queue.get(index)==tracks.get(pos));
    }
    static void drain()throws Exception{Workers.disk.submit(()->{}).get(5,TimeUnit.SECONDS);}
    static void pick(List<Track> tracks,int pos)throws Exception{tap(tracks,pos);drain();}
    static AtomicFile.Gate overlap(List<Track> tracks,boolean failOnce)throws Exception{
        AtomicFile.Gate gate=new AtomicFile.Gate(failOnce);
        tap(tracks,0);check(gate.entered.await(5,TimeUnit.SECONDS));
        tap(tracks,1);
        return gate;
    }
    static void saved(String first,String second){
        List<Track> rows=new ArrayList<>();
        check(Store.read("queue.22",rows)&&rows.size()==2&&rows.get(0).id.equals(first)&&rows.get(1).id.equals(second));
    }
    static void retries(boolean current)throws Exception{
        int tries=AtomicFile.attempts,writes=AtomicFile.writes;
        List<Track> first=List.of(song(11),song(12)),second=List.of(song(21),song(22));
        // A second tap must survive a transient failure of the first write.
        overlap(first,true).release.countDown();drain();
        check(AtomicFile.attempts==tries+2&&AtomicFile.writes==writes+1);saved("11","12");
        // A full disk must stop after the retry, even if a tap arrives
        // during that retry. The next fresh tap must still save successfully.
        AtomicFile.fail=true;
        AtomicFile.Gate blocked=overlap(second,false),retry=new AtomicFile.Gate(false);
        blocked.release.countDown();check(retry.entered.await(5,TimeUnit.SECONDS));
        if(current)tap(second,0);
        retry.release.countDown();drain();AtomicFile.fail=false;
        check(AtomicFile.attempts==tries+4&&AtomicFile.writes==writes+1);saved("11","12");
        pick(second,1);saved("21","22");
        // Superseding a blocked write invalidates its retry, not the new job.
        blocked=overlap(first,true);tap(second,1);
        blocked.release.countDown();drain();
        check(AtomicFile.attempts==tries+7&&AtomicFile.writes==writes+3);saved("21","22");
        if(!current)return;
        // A cleanup error after finishWrite must neither retry nor invalidate
        // a committed selection. Exercise both cleanup calls independently.
        for(boolean journal:new boolean[]{true,false}){
            List<Track> songs=journal?first:second;
            Journal.failCleanup=journal;prefs.failCleanup=!journal;
            int before=AtomicFile.attempts;
            overlap(songs,false).release.countDown();drain();
            Journal.failCleanup=false;prefs.failCleanup=false;
            pick(songs,0);check(AtomicFile.attempts==before+1);
            saved(songs.get(0).id,songs.get(1).id);
        }
        System.out.println("queue retries OK: transient, persistent, superseded and committed writes");
    }
    public static void main(String[] args)throws Exception{
        root=new File(args[0]);
        boolean current=args[1].equals("current");
        List<Track> songs=new ArrayList<>();
        for(int i=1;i<=10000;i++)songs.add(song(i));
        for(int i=0;i<20;i++)pick(songs,i);
        System.out.println("10000 rows, 20 selections. Queue saves="+AtomicFile.writes+" bytes="+AtomicFile.bytes);
        if(current)check(AtomicFile.writes==1);
        // Same identifier, different queue occurrence, edits and account.
        int writes=AtomicFile.writes;
        songs.set(17,song(18));pick(songs,17);
        Collections.swap(songs,0,1);pick(songs,17);
        Net.account="22";pick(songs,17);
        check(AtomicFile.writes==writes+3);
        AtomicFile.fail=true;songs.add(song(5));pick(songs,10000);
        AtomicFile.fail=false;pick(songs,10000);
        check(AtomicFile.writes==writes+4);
        List<Track> loaded=new ArrayList<>();
        check(Store.read("queue.22",loaded)&&loaded.size()==10001&&loaded.get(0).id.equals("2")&&loaded.get(10000).id.equals("5"));
        // Force many superseded jobs behind a blocked writer.
        CountDownLatch gate=new CountDownLatch(1);
        Workers.disk.submit(()->{gate.await(5,TimeUnit.SECONDS);return null;});
        for(int i=1;i<=200;i++)Store.write("history.22",Collections.singletonList(song(i)));
        loaded.clear();check(Store.read("history.22",loaded)&&loaded.get(0).id.equals("200"));
        gate.countDown();Workers.disk.submit(()->{}).get(5,TimeUnit.SECONDS);
        loaded.clear();check(Store.read("history.22",loaded)&&loaded.get(0).id.equals("200"));
        check(AtomicFile.writes==writes+5);
        if(current){
            AtomicFile.Gate large=new AtomicFile.Gate(false);
            Store.write("history.22",songs);
            check(large.entered.await(5,TimeUnit.SECONDS));
            for(int i=1;i<=200;i++)Store.write("history.22",Collections.singletonList(song(200+i)));
            loaded.clear();check(Store.read("history.22",loaded)&&loaded.get(0).id.equals("400"));
            large.release.countDown();drain();
            check(AtomicFile.aborted==1&&AtomicFile.writes==writes+6);
            loaded.clear();check(Store.read("history.22",loaded)&&loaded.get(0).id.equals("400"));
            Store.writeSnapshot("history.22",Collections.nCopies(150001,song(500)));drain();
            loaded.clear();check(Store.read("history.22",loaded)&&loaded.get(0).id.equals("400"));
            System.out.println("superseded large snapshot rolled back, latest edit kept, oversized write rejected");
        }
        // Check every move, even in the middle of the two sticky regions.
        SessionQueue window=new SessionQueue();MediaSession session=new MediaSession();
        long stale=-1;
        for(int i=0;i<1000;i++){
            index=i;long active=window.publish(session);
            check(window.resolve(active)==index&&session.last.size()==25);
            long offset=active-session.last.get(0).id;
            check(offset>=Math.min(4,i)&&offset<=16&&session.last.get((int)offset).id==active);
            if(i==0)stale=active;
        }
        check(window.resolve(stale)==-1);
        System.out.println("1000 sequential positions. Window calls="+calls+" setQueue="+session.updates+" descriptions="+MediaDescription.builds);
        if(current)check(session.updates<=112&&MediaDescription.builds<=1025);
        Random random=new Random(13);
        for(int n:new int[]{1,4,24,25,26,27,45,999,10001}){
            queue=new ArrayList<>(songs.subList(0,n));lineupRevision++;
            for(int i=0;i<500;i++){
                index=i==0?n-1:i==1?0:random.nextInt(n);
                long active=window.publish(session);
                check(window.resolve(active)==index&&session.last.size()==Math.min(25,n));
                int position=(int)(active-session.last.get(0).id);
                check(position>=Math.min(4,index)&&session.last.size()-position-1>=Math.min(8,n-1-index));
                check(session.last.get(position).id==active);
                if(i==499){lineupRevision++;check(window.resolve(active)==-1);check(window.publish(session)!=active);}
            }
        }
        retries(current);
        Workers.disk.shutdown();
        System.out.println("queue pipeline OK");
    }
}
class Workers{
    static final ExecutorService disk=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r);t.setDaemon(true);return t;});
    static ExecutorService pool(String role,int n){return disk;}
}
class QueueOrder extends Core{
JAVA
sed -n '/^    static boolean canJump(/,/^    }$/p' "$source/QueueOrder.java" >> "$dest/Core.java"
cat >> "$dest/Core.java" <<'JAVA'
    static List<Core.Track> permute(List<Core.Track> rows,int pos){throw new AssertionError();}
}
class Net{static String account="11";static String uid(){return account;}static boolean signed(){return true;}}
class TraceLine{TraceLine n(String tag,int n){return this;}TraceLine error(Exception e){return this;}}
class Journal{
    static boolean failCleanup;
    static void event(Object... args){if(failCleanup&&"library_saved".equals(args[0]))throw new IllegalStateException();}
    static void error(Object... args){}
}
class Playback{static void discardSeek(){}}
class Offline{static boolean playable(Core.Track t){return true;}}
JAVA
javac --release 11 -d "$dest" "$dest"/*.java "$source"/{Store,TrackKey,SessionQueue}.java
java -cp "$dest" app.local.yandexmusicbld.Core "$dest" "$mode"
