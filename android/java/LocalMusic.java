package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static android.provider.DocumentsContract.Document.*;
import static app.local.yandexmusicbld.Core.*;

final class LocalMusic {
    static final int FILES=8, FOLDER=9, AUDIO=10, MAX=20000;
    private static final ExecutorService scanner=Workers.pool("scan",1);
    private static final String PERMISSION=Build.VERSION.SDK_INT>=33?"android.permission.READ_MEDIA_AUDIO":"android.permission.READ_EXTERNAL_STORAGE";
    private final Main host;
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private android.app.Dialog progress;
    private CancellationSignal signal;
    private long nextProgress;
    private void cancel(){
        cancelled.set(true);
        if(signal!=null)signal.cancel();
    }
    LocalMusic(Main host){this.host=host;}
    void choose(){
        if(progress!=null)return;
        new RsPrompt(host).setTitle("Музыка с устройства")
            .setItems(new String[]{"Выбрать файлы","Добавить папку","Найти музыку на устройстве"},(d,i)->{
                if(i==2){mediaLibrary();return;}
                Intent pick;
                if(i==1)pick=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                else pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try{host.startActivityForResult(pick,i==1?FOLDER:FILES);}
                catch(ActivityNotFoundException e){host.toast("Нет системного файлового менеджера");}
            }).setNegativeButton("Отмена",null).show();
    }
    void mediaLibrary(){
        if(host.checkSelfPermission(PERMISSION)!=0){host.requestPermissions(new String[]{PERMISSION},AUDIO);return;}
        scan(null,null);
    }
    void receive(int request,Intent input){
        if(request==FOLDER){
            if(input.getData()!=null&&"content".equals(input.getData().getScheme()))scan(input.getData(),null);
            return;
        }
        LinkedHashSet<Uri> uris=new LinkedHashSet<>();
        if(input.getClipData()!=null){
            ClipData items=input.getClipData();
            for(int i=0;i<Math.min(items.getItemCount(),MAX);i++)uris.add(items.getItemAt(i).getUri());
        }else if(input.getData()!=null)uris.add(input.getData());
        uris.removeIf(uri->uri==null||!"content".equals(uri.getScheme()));
        if(uris.isEmpty())host.toast("Файлы не выбраны");else scan(null,uris);
    }
    void destroy(){
        cancel();
        if(progress!=null){progress.dismiss();progress=null;}
    }
    // A provider with our own uid requires no grant. A normal SAF selection
    // must keep its read permission after restart. Never store an ephemeral
    // link only because its one-shot grant happened to work during import.
    private void keepReadAccess(Uri uri){
        try{
            app.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }catch(SecurityException unavailable){
            String authority=uri.getAuthority();
            if(authority==null)throw unavailable;
            if(MediaStore.AUTHORITY.equals(authority)&&app.checkSelfPermission(PERMISSION)==0)return;
            android.content.pm.ProviderInfo provider=app.getPackageManager().resolveContentProvider(authority,0);
            if(provider==null||provider.applicationInfo.uid!=app.getApplicationInfo().uid)throw unavailable;
        }
    }
    private void scan(Uri tree,Set<Uri> selection){
        if(progress!=null)return;
        cancelled.set(false);
        signal=new CancellationSignal();
        nextProgress=0;
        progress=new RsPrompt(host).setTitle("Добавление музыки").setMessage("Ищем треки…")
            .setNegativeButton("Отмена",(d,i)->cancel()).setOnCancelListener(d->cancel()).show();
        scanner.execute(()->{
            ArrayList<Track> found=new ArrayList<>();String failure="";
            try{
                if(tree!=null){
                    keepReadAccess(tree);
                    folder(tree,found);
                }else if(selection!=null){
                    for(Uri uri:selection){
                        if(cancelled.get())break;
                        try{
                            keepReadAccess(uri);
                            add(found,metadata(uri,null));
                        }catch(SecurityException e){failure="Файловый менеджер не сохранил доступ. Выбери папку с музыкой";Journal.event("document_unavailable",1);}
                        catch(Exception e){Journal.event("document_unavailable",0);}
                    }
                }else audioStore(found);
            }catch(SecurityException denied){failure="Нет доступа к аудиофайлам";}
            catch(Exception exception){failure="Не удалось прочитать список файлов";}
            String issue=failure;
            Net.ui.post(()->{
                signal=null;
                if(progress!=null){progress.dismiss();progress=null;}
                if(cancelled.get()||host.isDestroyed())return;
                if(found.isEmpty()){host.toast(issue.isEmpty()?"Аудиофайлы не найдены":issue);return;}
                int before=library.size();Core.merge(found,true);saveLibrary();Artwork.invalidate();
                int added=library.size()-before;
                String limit=found.size()>=MAX?"\nДостигнут лимит. Для остальных треков выбери отдельную папку":"";
                Journal.event("imported",added);
                host.toast("Найдено · "+found.size()+"   Новых · "+added+limit+(issue.isEmpty()?"":"\n"+issue));
                if(host.active&&!host.page.equals("local")&&!host.rsSaved.enabled())host.go("local");
                Offline.refresh();update();
            });
        });
    }
    private void add(List<Track> list,Track t){
        if(t==null||cancelled.get())return;
        list.add(t);int count=list.size();
        if(count%25!=0)return;
        long now=SystemClock.uptimeMillis();
        if(now<nextProgress)return;
        nextProgress=now+250;
        Net.ui.post(()->{
            if(progress==null||cancelled.get())return;
            TextView counter=progress.findViewById(android.R.id.message);
            if(counter!=null)counter.setText("Найдено треков · "+count);
        });
    }
    private void audioStore(List<Track> dest){
        Uri audio=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] columns={"_id","title","artist","duration","mime_type","_display_name","_size"};
        HashSet<Long> seen=new HashSet<>();
        try(Cursor row=app.getContentResolver().query(audio,columns,"is_music != 0",null,"date_added DESC",signal)){
            if(row==null)return;
            while(!cancelled.get()&&row.moveToNext()&&dest.size()<MAX){
                long key=row.getLong(0);
                if(key<0||!seen.add(key))continue;
                long bytes=row.getColumnCount()>6&&!row.isNull(6)?row.getLong(6):-1;
                if(bytes==0)continue;
                String uri=ContentUris.withAppendedId(audio,key).toString();
                String title=row.getString(1),artist=row.getString(2),mime=row.getString(4);
                if(title==null||title.isEmpty())title=row.getString(5);
                if(title==null||title.trim().isEmpty())title="Без названия";
                if(artist==null||artist.trim().isEmpty()||artist.equals("<unknown>"))artist="На устройстве";
                String label=call("audioLabel","mime",mime==null?"":mime.toLowerCase(Locale.ROOT));
                if(!label.isEmpty())add(dest,Track.document(uri,title,artist,label,duration(row.getString(3)),bytes));
            }
        }
    }
    private void folder(Uri base,ArrayList<Track> found){
        ArrayDeque<String> pending=new ArrayDeque<>();Set<String> seen=new HashSet<>(),songs=new HashSet<>();
        pending.add(DocumentsContract.getTreeDocumentId(base));
        int inspected=0;
        while(!pending.isEmpty()&&!cancelled.get()&&found.size()<MAX&&inspected<MAX*3){
            String key=pending.removeFirst();
            if(!seen.add(key))continue;
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(base,key);
            try(Cursor c=app.getContentResolver().query(children,new String[]{COLUMN_DOCUMENT_ID,COLUMN_DISPLAY_NAME,COLUMN_MIME_TYPE},null,null,null,signal)){
                if(c==null)continue;
                while(c.moveToNext()&&!cancelled.get()&&found.size()<MAX&&++inspected<=MAX*3){
                    String id=c.getString(0),name=c.getString(1),mime=c.getString(2);
                    if(id==null||mime==null||name==null||name.startsWith("."))continue;
                    mime=mime.toLowerCase(Locale.ROOT);
                    if(MIME_TYPE_DIR.equals(mime)){pending.addLast(id);continue;}
                    if(candidate(mime,name)&&songs.add(id))
                        add(found,metadata(DocumentsContract.buildDocumentUriUsingTree(base,id),name));
                }
            }catch(Exception e){Journal.event("folder_unavailable",0);}
        }
    }
    static boolean candidate(String mime,String name){
        if(mime.startsWith("audio/")||mime.equals("application/ogg")||mime.equals("application/flac"))return true;
        if(!mime.equals("application/octet-stream")&&!mime.isEmpty())return false;
        int dot=name.lastIndexOf('.');
        if(dot<=0)return false;
        switch(name.substring(dot).toLowerCase(Locale.ROOT)){
            case ".flac":case ".mp3":case ".m4a":case ".wav":case ".ogg":case ".oga":case ".opus":case ".aac":return true;
            default:return false;
        }
    }
    static int duration(String raw){
        try{
            long value=Long.parseLong(raw);
            return value>0&&value<=Integer.MAX_VALUE?(int)value:0;
        }catch(NumberFormatException missing){return 0;}
    }
    static Track metadata(Uri uri,String fallback){
        if(!"content".equals(uri.getScheme()))return null;
        MediaMetadataRetriever m=new MediaMetadataRetriever();
        try{
            m.setDataSource(app,uri);
            String name=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String mime=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            String duration=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String rate=Build.VERSION.SDK_INT>=31?m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE):"";
            String bits=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            String label=call("audioLabel","mime",mime,"rate",rate,"bitrate",bits);
            if(label.isEmpty())label=call("audioLabel","mime",app.getContentResolver().getType(uri),"rate",rate,"bitrate",bits);
            if(label.isEmpty())return null;
            if(name==null||name.trim().isEmpty())name=fallback;
            long bytes=0;
            try(Cursor row=app.getContentResolver().query(uri,new String[]{"_display_name","_size"},null,null,null)){
                if(row!=null&&row.moveToFirst()){
                    int title=row.getColumnIndex("_display_name"),size=row.getColumnIndex("_size");
                    if(name==null&&title>=0)name=row.getString(title);
                    if(size>=0&&!row.isNull(size))bytes=row.getLong(size);
                }
            }catch(RuntimeException ignored){/* Not every provider supports _size. */}
            if(name==null)try(Cursor row=app.getContentResolver().query(uri,new String[]{"_display_name"},null,null,null)){
                if(row!=null&&row.moveToFirst())name=row.getString(0);
            }catch(RuntimeException ignored){/* The audio is still playable without a display name. */}
            return Track.document(uri.toString(),name==null||name.trim().isEmpty()?"Без названия":name,
                artist==null||artist.trim().isEmpty()||artist.equals("<unknown>")?"На устройстве":artist,label,
                duration(duration),bytes);
        }catch(Exception unavailable){return null;}
        finally{try{m.release();}catch(Exception ignored){}}
    }
}
