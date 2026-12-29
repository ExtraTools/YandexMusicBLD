package app.local.yandexmusicbld;

import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

/** Android's media library is shared between apps, so mirroring is opt-in.
 * Only new rows created by this operation can ever be rolled back. */
final class PublicAudio {
    static final ExecutorService copies=Executors.newSingleThreadExecutor();
    static String name(Track t,AudioHeader header){
        String base=call("saveName","track",t.title,"artist",t.artist).replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        if(base.isEmpty()||base.startsWith("."))base="Трек";
        return base+"."+header.suffix;
    }
    static String rootName(){return Build.VERSION.SDK_INT>=29?"Music/YandexMusicBLD":"YandexMusicBLD";}
    static void copy(File file,Uri uri,String account)throws IOException{
        copy(file,uri,account,false);
    }
    static void copy(File file,Uri uri,String account,boolean background)throws IOException{
        if(uri==null||!"content".equals(uri.getScheme())||!Store.numeric(account)||!Net.uid().equals(account))throw new IOException();
        long length=file.length();if(length<=0)throw new IOException();
        long copied=0;
        try(InputStream input=new FileInputStream(file);OutputStream out=app.getContentResolver().openOutputStream(uri,"w")){
            if(out==null)throw new IOException();
            byte[] buffer=new byte[65536];int n;
            while((n=input.read(buffer))!=-1){
                if(!Net.uid().equals(account)||background&&!on("saveCopies"))throw new InterruptedIOException();
                out.write(buffer,0,n);copied+=n;
            }
        }
        if(length!=copied)throw new IOException();
    }
    static void automatic(Track track,File file,String user){
        copies.execute(()->{
            if(!on("saveCopies")||!Net.uid().equals(user))return;
            ContentResolver resolver=app.getContentResolver();
            String profile=track.format.startsWith("save:")?track.format.substring(5):"";
            String group=call("saveFolder","quality",profile,"group",track.batch);
            if(group.isEmpty()||!Store.trackKey(track.id))return;
            String key="mediaCopy."+user+"."+track.id+"."+group;
            Uri pending=null;
            try{
                String last=get(key);
                if(!last.isEmpty()){
                    Uri old=Uri.parse(last);
                    if("content".equals(old.getScheme())&&("media".equals(old.getAuthority())||Build.VERSION.SDK_INT<29)){
                        try(android.os.ParcelFileDescriptor fd=resolver.openFileDescriptor(old,"r")){
                            if(fd!=null&&fd.getStatSize()==file.length())return;
                        }catch(FileNotFoundException|SecurityException gone){/* The user removed the copy. */}
                    }
                }
                AudioHeader format=AudioHeader.inspect(file);
                String title=name(track,format);
                if(Build.VERSION.SDK_INT<29){
                    Uri saved=TreeCopies.write(file,user,group,format.mime,title);
                    put(key,saved.toString());Journal.event("media_copy",1);return;
                }
                ContentValues entry=new ContentValues();
                entry.put(MediaStore.Audio.Media.DISPLAY_NAME,title);
                entry.put(MediaStore.Audio.Media.TITLE,track.title);
                entry.put(MediaStore.Audio.Media.ARTIST,track.artist);
                entry.put(MediaStore.Audio.Media.MIME_TYPE,format.mime);
                entry.put(MediaStore.Audio.Media.RELATIVE_PATH,rootName()+"/"+group+"/");
                entry.put(MediaStore.Audio.Media.IS_PENDING,1);
                Uri collection=MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                pending=resolver.insert(collection,entry);
                if(pending==null)throw new IOException();
                copy(file,pending,user,true);
                if(!on("saveCopies")||!Net.uid().equals(user))throw new InterruptedIOException();
                entry.clear();entry.put(MediaStore.Audio.Media.IS_PENDING,0);
                if(resolver.update(pending,entry,null,null)!=1)throw new IOException();
                Uri saved=pending;pending=null;
                put(key,saved.toString());Journal.event("media_copy",1);
            }catch(Exception e){
                if(pending!=null)try{resolver.delete(pending,null,null);}catch(Exception ignored){}
                Journal.event("media_copy",0);
                if(user.equals(Net.uid())&&on("saveCopies")){
                    TreeCopies.disable();
                    Net.ui.post(()->{Toast.makeText(app,"Медиатека недоступна. Загрузки остались в BLD",Toast.LENGTH_LONG).show();update();});
                }
            }
        });
    }
}
