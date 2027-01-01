package app.local.yandexmusicbld;

import android.util.AtomicFile;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

// Track lists are separate from small settings. I/O is ordered, bounded, and
// atomic so killing the process during a save leaves the previous list intact.
final class Store {
    private static final ExecutorService disk=Workers.pool("state",1);
    private static final class Write {
        List<Track> rows;
        boolean retryOnFailure,started;
        Write(List<Track> rows){this.rows=rows;}
    }
    private static final Map<String,Write> latest=new HashMap<>();
    // Only the writer's ticket survives a successful save. Never retain a
    // second 150k-row array or an old account's tracks just to detect a tap.
    private static Write selected;
    private static String owner;
    private static long revision;
    static boolean reuseSelection(List<Track> items){
        // The main looper owns the queue. An ID match alone would miss new
        // metadata, explicit flags, batches, duplicate positions and ranks.
        if(queue.size()!=items.size()||!queue.equals(items))return false;
        String key=userKey("queue");
        synchronized(latest){
            if(selected==null||revision!=lineupRevision-1||!key.equals(owner))return false;
            // This tap replaces a second save. Keep its chance to persist
            // the queue if the outstanding write fails, without copying it.
            if(selected.rows!=null)selected.retryOnFailure=true;
            revision=lineupRevision;
            return true;
        }
    }
    static void writeSelection(List<Track> rows){
        submit(userKey("queue"),rows,true);
    }
    private static final int SHADED=0x424c4405,MARKED=0x424c4404,ORDERED=0x424c4403,MAGIC=0x424c4402,LEGACY=0x424c4401,MAX_TRACKS=150000;
    private static AtomicFile file(String name){
        if(!name.matches("[a-zA-Z0-9.]+"))throw new IllegalArgumentException();
        return new AtomicFile(new File(app.getFilesDir(),name+".list"));
    }
    static void write(String key,List<Track> data){
        writeSnapshot(key,new ArrayList<>(data));
    }
    // Ownership is transferred to the serial writer. Never pass a live
    // queue, library, sub-list or caller-owned collection to this method.
    static void writeSnapshot(String key,List<Track> snap){
        submit(key,snap,false);
    }
    private static void submit(String key,List<Track> rows,boolean selection){
        if(rows.size()>MAX_TRACKS){
            Journal.event("save_failed",rows.size(),new TraceLine().error(new IOException("track limit")));
            return;
        }
        final Write job;
        boolean queued;
        synchronized(latest){
            Write old=latest.get(key);
            // Reuse a queued ticket instead of building up obsolete executor
            // tasks. A writer that has started owns an immutable snapshot.
            queued=old!=null&&!old.started;
            if(queued){
                job=old;job.rows=rows;job.retryOnFailure=false;
            }else{
                job=new Write(rows);latest.put(key,job);
                if(old!=null)old.rows=null;
            }
            if(selection){
                selected=job;owner=key;revision=lineupRevision;
            }else if(key.equals(owner))selected=null;
        }
        if(queued)return;
        disk.execute(()->{
            List<Track> snap;
            synchronized(latest){job.started=true;snap=job.rows;if(snap==null)return;}
            try{
                for(int attempt=0;;attempt++){
                    try{if(!writeFile(key,job,snap))return;break;}
                    catch(Exception failure){
                        synchronized(latest){
                            if(attempt==0&&job.retryOnFailure&&latest.get(key)==job)continue;
                            if(selected==job)selected=null;
                        }
                        Journal.event("save_failed",snap.size(),new TraceLine().error(failure));
                        return;
                    }
                }
                Journal.event("library_saved",snap.size());
                // The "device" preference is an OAuth device ID, never a legacy track list.
                if(!key.equals("device")&&prefs.contains(key))prefs.edit().remove(key).apply();
            }catch(RuntimeException e){
                Journal.error("save_cleanup_error",e);
            }finally{
                synchronized(latest){
                    if(latest.get(key)==job)latest.remove(key);
                    job.rows=null;
                }
            }
        });
    }
    private static boolean writeFile(String key,Write job,List<Track> snap)throws IOException{
        AtomicFile dest=file(key);
        FileOutputStream stream=dest.startWrite();
        try{
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(stream,snap.size()>=1024?65536:8192));
            boolean saveOrder=key.startsWith("queue.");
            out.writeInt(SHADED);out.writeInt(snap.size());
            int done=0;
            for(Track t:snap){
                // Stop a superseded large write at a block boundary. AtomicFile
                // keeps the last committed version until the replacement lands.
                if(++done%512==0)synchronized(latest){if(latest.get(key)!=job)return false;}
                out.writeUTF(t.id);out.writeUTF(t.title);out.writeUTF(t.artist);
                out.writeUTF(t.source);out.writeUTF(t.cover);out.writeUTF(t.format);
                out.writeInt(t.ms);out.writeUTF(t.albumId);out.writeUTF(t.artistId);out.writeUTF(t.type);out.writeUTF(t.batch);
                out.writeInt(saveOrder?t.queueRank:-1);out.writeBoolean(t.explicit);out.writeUTF(t.style);
            }
            out.flush();dest.finishWrite(stream);stream=null;return true;
        }finally{
            if(stream!=null)dest.failWrite(stream);
        }
    }
    static boolean read(String key,List<Track> data){
        List<Track> memory;
        synchronized(latest){Write job=latest.get(key);memory=job==null?null:job.rows;}
        if(memory!=null){data.addAll(memory);return true;}
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(file(key).openRead()))){
            int version=in.readInt();if(version!=SHADED&&version!=MARKED&&version!=ORDERED&&version!=MAGIC&&version!=LEGACY)throw new IOException();
            int size=in.readInt();if(size<0||size>MAX_TRACKS)throw new IOException();
            List<Track> validated=new ArrayList<>(size);
            for(int i=0;i<size;i++){
                Track t=new Track(in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),
                    in.readUTF(),in.readInt(),in.readUTF(),in.readUTF(),version!=LEGACY?in.readUTF():"",version!=LEGACY?in.readUTF():"",
                    (version==ORDERED||version==MARKED||version==SHADED)?in.readInt():-1,
                    (version==MARKED||version==SHADED)?(in.readBoolean()?1:0):-1,version==SHADED?in.readUTF():"");
                if(t.local()?t.id.equals(t.source):t.source.equals("ym:"+t.id)&&trackKey(t.id))validated.add(t);
            }
            Journal.event("library_rows",validated.size(),new TraceLine().n("removed",size-validated.size()));
            data.addAll(validated);return true;
        }catch(FileNotFoundException absent){return false;}
         catch(IOException corrupt){Journal.error("read_failed",corrupt);return false;}
    }
    static boolean numeric(String id){return TrackKey.numeric(id);}
    static boolean trackKey(String id){return TrackKey.valid(id);}
    static String userKey(String prefix){return prefix+"."+(Net.signed()?Net.uid():"device");}
    static void writeUser(String prefix,List<Track> tracks){write(userKey(prefix),tracks);}
    static void saveLibrary(){
        ArrayList<Track> device=new ArrayList<>(),cloud=new ArrayList<>();
        for(Track t:library)(t.local()?device:cloud).add(t);
        writeSnapshot("device",device);
        if(Net.signed())writeSnapshot(userKey("library"),cloud);
    }
}
