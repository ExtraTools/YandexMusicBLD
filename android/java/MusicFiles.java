package app.local.yandexmusicbld;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import static android.provider.MediaStore.Audio.Media.*;
import java.io.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

/** Android 10+. Only files created by this installation are indexed. All calls
 * go through the download, library or decoder workers, never the main thread. */
final class MusicFiles {
    private static final String[] FIELDS={_ID,RELATIVE_PATH,DISPLAY_NAME,SIZE,IS_PENDING};
    private static final String[] INDEX={"tid","rowid_audio","path","name","bytes"};
    private static Uri collection(){return MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);}
    private static ContentResolver resolver(){return app.getContentResolver();}
    static final class Entry {
        final String track,path,name;
        final long id,bytes;
        Entry(Cursor c){
            track=c.getString(0);id=c.getLong(1);path=c.getString(2);name=c.getString(3);bytes=c.getLong(4);
        }
        Uri uri(){return ContentUris.withAppendedId(collection(),id);}
        boolean matches(Cursor c){
            return id==c.getLong(0)&&path.startsWith("Music/BLD/")&&path.equals(c.getString(1))
                &&name.equals(c.getString(2))&&bytes>0&&bytes==c.getLong(3)&&c.getInt(4)==0;
        }
    }
    private static Entry lookup(String user,String id){
        try(Cursor c=DownloadStore.music().query("music",INDEX,"owner=? AND tid=?",new String[]{user,id},null,null,null)){
            return c.moveToFirst()?new Entry(c):null;
        }
    }
    static Entry find(String user,String id){
        if(Build.VERSION.SDK_INT<29||user.isEmpty())return null;
        try{
            Entry e=lookup(user,id);
            if(e!=null)try(Cursor c=resolver().query(e.uri(),FIELDS,null,null,null)){
                if(c!=null&&c.moveToFirst()&&e.matches(c))return e;
            }
        }catch(RuntimeException problem){Journal.event("media_read_error",1);}
        return null;
    }
    // Scan in bounded batches rather than performing one Binder call per song.
    static void scan(String user,java.util.function.Consumer<Entry> add){
        if(Build.VERSION.SDK_INT<29)return;
        try(Cursor rows=DownloadStore.music().query("music",INDEX,"owner=?",new String[]{user},null,null,null)){
            Map<Long,Entry> batch=new HashMap<>();
            while(rows.moveToNext()){
                Entry e=new Entry(rows);batch.put(e.id,e);
                if(batch.size()<300&&!rows.isLast())continue;
                StringBuilder where=new StringBuilder("_id IN (");
                for(long id:batch.keySet())where.append(id).append(',');
                where.setCharAt(where.length()-1,')');
                try(Cursor c=resolver().query(collection(),FIELDS,where.toString(),null,null)){
                    if(c!=null)while(c.moveToNext()){
                        Entry hit=batch.get(c.getLong(0));
                        if(hit!=null&&hit.matches(c))add.accept(hit);
                    }
                }
                batch.clear();
            }
        }catch(RuntimeException unavailable){Journal.event("media_scan_error",1);}
    }
    static boolean erase(String user,String id){
        if(Build.VERSION.SDK_INT<29)return true;
        Entry e=lookup(user,id);
        if(e==null)return true;
        if(!user.equals(Net.uid()))return false;
        try(Cursor c=resolver().query(e.uri(),FIELDS,null,null,null)){
            if(c==null)return false;
            // Do not touch files renamed, moved or replaced in a file manager.
            if(c.moveToFirst()&&e.matches(c)){
                String filter=RELATIVE_PATH+"=? AND "+DISPLAY_NAME+"=? AND "+SIZE+"=? AND "+IS_PENDING+"=0";
                if(resolver().delete(e.uri(),filter,new String[]{e.path,e.name,Long.toString(e.bytes)})!=1)return false;
            }
        }
        forget(user,id,e.id);
        return true;
    }
    private static void forget(String user,String id,long row){
        DownloadStore.music().delete("music","owner=? AND tid=? AND rowid_audio=?",new String[]{user,id,Long.toString(row)});
    }
    static int clear(String user){
        if(Build.VERSION.SDK_INT<29)return 0;
        ArrayList<String> ids=new ArrayList<>();
        try(Cursor c=DownloadStore.music().rawQuery("SELECT tid FROM music WHERE owner=?",new String[]{user})){
            while(c.moveToNext())ids.add(c.getString(0));
        }
        int failures=0;
        for(String id:ids){
            if(!user.equals(Net.uid()))return failures+1;
            try{if(!erase(user,id))failures++;}catch(RuntimeException ex){failures++;}
        }
        return failures;
    }
    // A validated private file is the staging area. Keep it until both the
    // external file and its durable account/track mapping have been committed.
    static void publish(Track t,File file,String user,String group)throws IOException{
        if(!Store.trackKey(t.id)||!Store.numeric(user)||!user.equals(Net.uid())||!PublicAudio.shared()
            ||group.isEmpty()||group.contains("..")||!group.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+){1,2}"))throw new IOException();
        AudioHeader format=AudioHeader.inspect(file);
        String path="Music/BLD/"+group+"/",title=PublicAudio.name(t,format);
        long bytes=file.length();
        ContentValues data=new ContentValues();
        data.put(DISPLAY_NAME,title);data.put(TITLE,t.title);data.put(ARTIST,t.artist);
        data.put(MIME_TYPE,format.mime);data.put(RELATIVE_PATH,path);data.put(IS_PENDING,1);
        Uri uri=resolver().insert(collection(),data);
        if(uri==null)throw new IOException();
        boolean registered=false,done=false;
        try{
            long row=ContentUris.parseId(uri);
            if(!ContentUris.withAppendedId(collection(),row).equals(uri))throw new IOException();
            PublicAudio.copy(file,uri,user,true);
            try(ParcelFileDescriptor fd=resolver().openFileDescriptor(uri,"r")){
                if(fd==null||fd.getStatSize()!=bytes)throw new IOException();
            }
            // MediaStore resolves collisions by assigning a new display name.
            try(Cursor c=resolver().query(uri,FIELDS,null,null,null)){
                if(c==null||!c.moveToFirst()||!path.equals(c.getString(1))||c.getInt(4)!=1)throw new IOException();
                title=c.getString(2);
            }
            if(!user.equals(Net.uid())||!PublicAudio.shared())throw new InterruptedIOException();
            SQLiteDatabase db=DownloadStore.music();
            db.execSQL("INSERT OR REPLACE INTO music(owner,tid,rowid_audio,path,name,bytes) VALUES(?,?,?,?,?,?)",
                new Object[]{user,t.id,row,path,title,bytes});
            registered=true;
            data.clear();data.put(IS_PENDING,0);
            if(resolver().update(uri,data,null,null)!=1)throw new IOException();
            if(find(user,t.id)==null)throw new IOException();
            done=true;
            if(!file.delete())Journal.event("media_cleanup_error",1);
        }finally{
            if(!done){
                try{resolver().delete(uri,null,null);}catch(RuntimeException ignored){}
                if(registered)forget(user,t.id,ContentUris.parseId(uri));
            }
        }
    }
}
