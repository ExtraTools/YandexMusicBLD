package app.local.yandexmusicbld;

import android.content.*;
import android.net.Uri;
import android.os.Build;

import android.widget.Toast;
import java.io.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

/** Android 10+ uses a single public download. Legacy folders require a user grant.
 * Only new rows created by this operation can ever be rolled back. */
final class PublicAudio {
    static final ExecutorService copies=Workers.pool("export",1);
    static String name(Track t,AudioHeader header){
        String base=call("saveName","track",t.title,"artist",t.artist).replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        if(base.isEmpty()||base.startsWith("."))base="Трек";
        return base+"."+header.suffix;
    }
    static boolean enabled(){return Build.VERSION.SDK_INT>=29?!"0".equals(get("saveCopies")):on("saveCopies");}
    static boolean shared(){return Build.VERSION.SDK_INT>=29&&enabled();}
    static boolean legacyCopies(){return Build.VERSION.SDK_INT<29&&enabled();}
    static String rootName(){return Build.VERSION.SDK_INT>=29?"Music/BLD":"BLD";}
    static void copy(File file,Uri uri,String account)throws IOException{
        copy(file,uri,account,false);
    }
    static void copy(File file,Uri uri,String account,boolean background)throws IOException{
        if(uri==null||!"content".equals(uri.getScheme())||!Store.numeric(account)||!Net.uid().equals(account))throw new IOException();
        long length=file.length();if(length<=0)throw new IOException();
        write(new FileInputStream(file),length,uri,account,background);
    }
    static void export(MusicFiles.Entry song,Uri uri,String account)throws IOException{
        if(song==null||uri==null||!"content".equals(uri.getScheme())||uri.equals(song.uri())||!account.equals(Net.uid()))throw new IOException();
        InputStream input=app.getContentResolver().openInputStream(song.uri());
        if(input==null)throw new IOException();
        write(input,song.bytes,uri,account,false);
    }
    private static void write(InputStream in,long length,Uri uri,String account,boolean background)throws IOException{
        long copied=0;
        try(InputStream input=in;OutputStream out=app.getContentResolver().openOutputStream(uri,"w")){
            if(out==null)throw new IOException();
            byte[] buffer=new byte[65536];int n;
            while((n=input.read(buffer))!=-1){
                if(!Net.uid().equals(account)||background&&!enabled())throw new InterruptedIOException();
                out.write(buffer,0,n);copied+=n;
            }
        }
        if(length!=copied)throw new IOException();
    }
    static void publish(Track track,File file,String user){
        if(!shared()||!user.equals(Net.uid())||!track.batch.startsWith("public:"))return;
        try{
            String group=call("saveFolder","quality",track.format.substring(5),"group",track.batch.substring(7));
            MusicFiles.publish(track,file,user,group);
            Journal.event("media_copy",1);
        }catch(Exception e){
            Journal.event("media_copy",0);
            Net.ui.post(()->{
                if(user.equals(Net.uid())&&shared())Toast.makeText(app,
                    "Не удалось записать в Music/BLD. Трек сохранён внутри BLD",Toast.LENGTH_LONG).show();
            });
        }
    }
    static void automatic(Track track,File file,String user){
        copies.execute(()->{
            if(!on("saveCopies")||!Net.uid().equals(user))return;
            ContentResolver resolver=app.getContentResolver();
            String profile=track.format.startsWith("save:")?track.format.substring(5):"";
            String group=call("saveFolder","quality",profile,"group",track.batch);
            if(group.isEmpty()||!Store.trackKey(track.id))return;
            String key="mediaCopy."+user+"."+track.id+"."+group;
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
                Uri saved=TreeCopies.write(file,user,group,format.mime,title);
                put(key,saved.toString());Journal.event("media_copy",1);
            }catch(Exception e){
                Journal.event("media_copy",0);
                if(user.equals(Net.uid())&&on("saveCopies")){
                    TreeCopies.disable();
                    Net.ui.post(()->{Toast.makeText(app,"Медиатека недоступна. Загрузки остались в BLD",Toast.LENGTH_LONG).show();update();});
                }
            }
        });
    }
}
