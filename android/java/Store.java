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
    private static final Map<String,List<Track>> latest=new HashMap<>();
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
        synchronized(latest){latest.put(key,snap);}
        disk.execute(()->{
            synchronized(latest){if(latest.get(key)!=snap)return;}
            AtomicFile dest=file(key);FileOutputStream stream=null;
            try{
                stream=dest.startWrite();
                DataOutputStream out=new DataOutputStream(new BufferedOutputStream(stream));
                boolean saveOrder=key.startsWith("queue.");
                out.writeInt(SHADED);out.writeInt(snap.size());
                for(Track t:snap){
                    out.writeUTF(t.id);out.writeUTF(t.title);out.writeUTF(t.artist);
                    out.writeUTF(t.source);out.writeUTF(t.cover);out.writeUTF(t.format);
                    out.writeInt(t.ms);out.writeUTF(t.albumId);out.writeUTF(t.artistId);out.writeUTF(t.type);out.writeUTF(t.batch);
                    out.writeInt(saveOrder?t.queueRank:-1);out.writeBoolean(t.explicit);out.writeUTF(t.style);
                }
                out.flush();dest.finishWrite(stream);stream=null;
                Journal.event("library_saved",snap.size());
                // The "device" preference is an OAuth device ID, never a legacy track list.
                if(!key.equals("device")&&prefs.contains(key))prefs.edit().remove(key).apply();
            }catch(Exception e){
                if(stream!=null)dest.failWrite(stream);
                Journal.event("save_failed",snap.size(),new TraceLine().error(e));
            }finally{
                synchronized(latest){if(latest.get(key)==snap)latest.remove(key);}
            }
        });
    }
    static boolean read(String key,List<Track> data){
        synchronized(latest){
            List<Track> memory=latest.get(key);
            if(memory!=null){data.addAll(memory);return true;}
        }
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
