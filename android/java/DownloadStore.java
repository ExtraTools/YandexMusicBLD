package app.local.yandexmusicbld;

import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static app.local.yandexmusicbld.Core.*;

/** Durable, per-account queue. Operations are serialized off the UI thread.
 * A completed song costs one row deletion and an optional format record.
 * Newly enqueued batches are visible either in full or not at all. */
final class DownloadStore extends SQLiteOpenHelper {
    private static final ExecutorService io=Workers.pool("index",1);
    private static DownloadStore helper;
    private static synchronized DownloadStore helper(){
        if(helper==null)helper=new DownloadStore();
        return helper;
    }
    private DownloadStore(){super(app,"downloads.db",null,2);setWriteAheadLoggingEnabled(true);}
    static SQLiteDatabase music(){return helper().getWritableDatabase();}
    private static void createMusic(SQLiteDatabase db){
        db.execSQL("CREATE TABLE music(owner TEXT NOT NULL,tid TEXT NOT NULL,rowid_audio INTEGER NOT NULL UNIQUE,path TEXT NOT NULL,name TEXT NOT NULL,bytes INTEGER NOT NULL,PRIMARY KEY(owner,tid))");
    }
    @Override public void onCreate(SQLiteDatabase db){
        createMusic(db);
        db.execSQL("CREATE TABLE queue(seq INTEGER PRIMARY KEY AUTOINCREMENT,owner TEXT NOT NULL,tid TEXT NOT NULL,failed INTEGER NOT NULL,metadata TEXT NOT NULL,UNIQUE(owner,tid))");
        db.execSQL("CREATE TABLE progress(owner TEXT PRIMARY KEY NOT NULL,total INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE formats(owner TEXT NOT NULL,tid TEXT NOT NULL,label TEXT NOT NULL,PRIMARY KEY(owner,tid))");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int before,int after){
        if(before==1&&after==2)createMusic(db);else throw new SQLiteException("Unknown version");
    }
    static final class State {
        final LinkedHashMap<String,Track> pending=new LinkedHashMap<>(),errors=new LinkedHashMap<>();
        int total;
        void add(Track t,boolean error){
            if(!Store.trackKey(t.id)||!t.source.equals("ym:"+t.id)||!t.format.startsWith("save:"))return;
            (error?errors:pending).put(t.id,t);
        }
    }
    private static void items(SQLiteDatabase db,String owner,Collection<Track> rows,boolean error){
        if(rows.isEmpty())return;
        try(SQLiteStatement insert=db.compileStatement("INSERT OR REPLACE INTO queue(owner,tid,failed,metadata) VALUES(?,?,?,?)")){
            insert.bindString(1,owner);insert.bindLong(3,error?1:0);
            for(Track t:rows){
                insert.bindString(2,t.id);
                insert.bindString(4,t.json().toString());
                insert.executeInsert();
            }
        }
    }
    private static void count(SQLiteDatabase db,String owner,int total){
        db.execSQL("INSERT OR REPLACE INTO progress(owner,total) VALUES(?,?)",new Object[]{owner,total});
    }
    static Future<State> read(String owner){
        if(!Store.numeric(owner))return CompletableFuture.completedFuture(new State());
        return io.submit(()->{
            State s=new State();
            SQLiteDatabase db=helper().getWritableDatabase();
            try(Cursor c=db.rawQuery("SELECT total FROM progress WHERE owner=?",new String[]{owner})){
                if(!c.moveToFirst()){
                    // Import only on the first opening of this account.
                    ArrayList<Track> rows=new ArrayList<>();
                    load(rows,"pending."+owner);for(Track t:rows)s.add(t,false);
                    rows.clear();load(rows,"failed."+owner);
                    for(Track t:rows)if(!s.pending.containsKey(t.id))s.add(t,true);
                    s.total=Math.max(s.pending.size()+s.errors.size(),number("total."+owner,0));
                    db.beginTransaction();
                    try{
                        items(db,owner,s.pending.values(),false);items(db,owner,s.errors.values(),true);
                        count(db,owner,s.total);db.setTransactionSuccessful();
                    }finally{db.endTransaction();}
                    return s;
                }
                s.total=c.getInt(0);
            }
            try(Cursor c=db.rawQuery("SELECT tid,failed,metadata FROM queue WHERE owner=? ORDER BY seq",new String[]{owner})){
                while(c.moveToNext()){
                    try{
                        Track t=new Track(new JSONArray(c.getString(2)));
                        if(t.id.equals(c.getString(0)))s.add(t,c.getInt(1)!=0);
                    }catch(JSONException bad){Journal.event("queue_row_error",1);}
                }
            }
            s.total=Math.max(s.total,s.pending.size()+s.errors.size());
            return s;
        });
    }
    interface Change { void write(SQLiteDatabase db); }
    private static void commit(String owner,Change mutation){
        if(!Store.numeric(owner))return;
        io.execute(()->{
            try{
                SQLiteDatabase db=helper().getWritableDatabase();
                db.beginTransaction();
                try{mutation.write(db);db.setTransactionSuccessful();}finally{db.endTransaction();}
            }catch(RuntimeException problem){
                Journal.event("queue_save_error",1);
                Net.ui.post(()->{if(owner.equals(Net.uid())){Transfers.persistenceError=true;updateTransfers();}});
            }
        });
    }
    static void append(String owner,List<Track> added,int total){
        if(added.isEmpty())return;
        ArrayList<Track> snapshot=new ArrayList<>(added);
        commit(owner,db->{items(db,owner,snapshot,false);count(db,owner,total);});
    }
    // Change at most two sequence numbers, even in a very large queue.
    // The automatic allocator continues to append after the existing tail.
    static void promote(String owner,String id,String active){
        commit(owner,db->{
            String first="UPDATE queue SET seq=(SELECT MIN(seq)-1 FROM queue) WHERE owner=? AND tid=? AND failed=0";
            db.execSQL(first,new String[]{owner,id});
            if(!active.isEmpty())db.execSQL(first,new String[]{owner,active});
        });
    }
    static void finish(String owner,Track t,String label){
        commit(owner,db->{
            if(label.isEmpty())items(db,owner,Collections.singletonList(t),true);
            else{
                db.delete("queue","owner=? AND tid=?",new String[]{owner,t.id});
                if(!label.equals("existing"))db.execSQL("INSERT OR REPLACE INTO formats(owner,tid,label) VALUES(?,?,?)",
                    new String[]{owner,t.id,label});
            }
        });
    }
    static void cancel(String owner,String id,int total){
        commit(owner,db->{
            if(id.isEmpty())db.delete("queue","owner=?",new String[]{owner});
            else db.delete("queue","owner=? AND tid=?",new String[]{owner,id});
            count(db,owner,total);
        });
    }
    static void forget(String owner,String id){
        commit(owner,db->{
            if(id.isEmpty())db.delete("formats","owner=?",new String[]{owner});
            else db.delete("formats","owner=? AND tid=?",new String[]{owner,id});
        });
    }
    // Called from Deck's background preparation, never a UI callback.
    static String label(String owner,String id){
        try{
            return io.submit(()->{
                try(Cursor c=helper().getReadableDatabase().rawQuery("SELECT label FROM formats WHERE owner=? AND tid=?",new String[]{owner,id})){
                    if(c.moveToFirst())return c.getString(0);
                }
                return get("fmt."+owner+"."+id);
            }).get(500,TimeUnit.MILLISECONDS);
        }catch(Exception unavailable){return "";}
    }
}
