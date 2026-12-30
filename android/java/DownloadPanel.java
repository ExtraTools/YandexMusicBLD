package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import java.io.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

final class DownloadPanel {
    static final int COPY=173,TREE=174;
    private final Main host;
    private String destinationUser="",sourceId="";
    DownloadPanel(Main h){host=h;}
    void save(Bundle b){b.putString("copy.user",destinationUser);b.putString("copy.track",sourceId);}
    void restore(Bundle b){destinationUser=b.getString("copy.user","");sourceId=b.getString("copy.track","");}
    private String size(long bytes){
        return bytes>0?android.text.format.Formatter.formatShortFileSize(host,bytes):"Нет скачанных треков";
    }
    String savedSize(){return size(Offline.audio());}
    void confirmRemoval(Track track){
        String user=Net.uid();
        int epoch=Net.epoch;
        if(!Net.signed()||user.isEmpty()||track!=null&&track.local())return;
        boolean all=track==null;
        long bytes=all?Offline.audio():Offline.bytes(track);
        if(bytes<=0){host.toast(all?"Нет скачанных треков":"Загрузка уже удалена");return;}
        if(all&&Transfers.self!=null){host.toast("Сначала приостанови скачивание");return;}
        String what=all?"Скачанная музыка":"«"+track.title+"»";
        String note=all?"Лайки, файлы из других папок и незавершённые загрузки останутся.":
            "Лайки и копии в других папках останутся.";
        Dialog prompt=new RsPrompt(host).setTitle(all?"Удалить все загрузки?":"Удалить с устройства?")
            .setMessage(what+" · "+size(bytes)+"\n\n"+note)
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Удалить",(dialog,which)->{
                if(Net.epoch!=epoch||!user.equals(Net.uid()))return;
                if(!all){Transfers.erase(track,user);return;}
                if(Transfers.self!=null){host.toast("Сначала приостанови скачивание");return;}
                // Do not remove any downloads that appeared after confirmation
                // was requested. Offer a fresh total in that case.
                if(Offline.audio()!=bytes){confirmRemoval(null);return;}
                Transfers.clearSaved(user);
            }).show();
        host.options=prompt;
        prompt.setOnDismissListener(d->{if(host.options==prompt)host.options=null;});
    }
    void request(List<Track> all,boolean showQueue){
        if(!Net.signed()){host.login();return;}
        Set<String> seen=new HashSet<>();
        for(Track t:Transfers.queueSnapshot(false))seen.add(t.id);
        ArrayList<Track> incoming=new ArrayList<>();long seconds=0;
        for(Track t:all){
            if(t.local()||!seen.add(t.id)||Offline.saved(t))continue;
            incoming.add(t);seconds+=t.ms>0?(t.ms+999L)/1000:210;
        }
        if(incoming.isEmpty()){host.toast("Всё уже на устройстве или в очереди");return;}
        SaveSheet.open(host,incoming,seconds,showQueue);
    }
    void review(boolean failed){
        List<Track> saved=Transfers.queueSnapshot(failed);
        if(saved.isEmpty()){host.changed();return;}
        String[] labels=new String[saved.size()];
        for(int i=0;i<saved.size();i++){
            Track t=saved.get(i);
            labels[i]=t.title+" · "+t.artist;
        }
        String owner=Net.uid();
        new RsPrompt(host).setTitle(failed?"Ошибки загрузки":"Очередь загрузок")
            .setItems(labels,(d,i)->{
                if(!Net.uid().equals(owner))return;
                Track item=saved.get(i);
                RsPrompt actions=new RsPrompt(host).setTitle(item.title)
                    .setMessage(failed?"Не удалось скачать этот трек.":"Убрать трек из очереди загрузок?")
                    .setNeutralButton("Назад",null)
                    .setNegativeButton("Убрать",(x,t)->{
                        if(Net.uid().equals(owner)&&!Transfers.remove(item,failed))host.toast("Список уже изменился");
                    });
                if(failed)actions.setPositiveButton("Повторить",(x,t)->{
                    if(Net.uid().equals(owner))Transfers.enqueue(Collections.singletonList(item));
                });
                actions.show();
            }).setNegativeButton("Закрыть",null).show();
    }
    void copies(){
        if(on("saveCopies")){TreeCopies.disable();host.changed();return;}
        if(!Net.signed()){host.login();return;}
        boolean tree=android.os.Build.VERSION.SDK_INT<29;
        String where=tree?"в выбранной папке":"в папке «Музыка»";
        String account=Net.uid();
        new RsPrompt(host).setTitle("Оставлять копии "+where+"?")
            .setMessage("Каждая новая загрузка займёт вдвое больше места. Копии в "+PublicAudio.rootName()+" смогут открыть другие плееры. Они останутся после выхода из аккаунта или удаления BLD.")
            .setPositiveButton(tree?"Выбрать папку":"Включить",(d,i)->{
                if(!Net.uid().equals(account))return;
                if(!tree){put("saveCopies","1");host.changed();return;}
                destinationUser=account;
                Intent select=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                try{host.startActivityForResult(select,TREE);}
                catch(ActivityNotFoundException missing){destinationUser="";host.toast("Нет системного файлового менеджера");}
            }).setNegativeButton("Отмена",null).show();
    }
    void treeResult(int code,Intent result){
        String user=destinationUser;destinationUser="";
        if(code!=Activity.RESULT_OK||result==null||!Net.signed()||!user.equals(Net.uid()))return;
        try{TreeCopies.enable(result);host.changed();}
        catch(RuntimeException denied){host.toast("Нужен доступ к выбранной папке");}
    }
    void export(Track track){
        String user=Net.uid();
        if(track.local()||user.isEmpty())return;
        PublicAudio.copies.execute(()->{
            if(!user.equals(Net.uid()))return;
            try{
                File file=Transfers.file(track,user);
                if(file.length()<=0){
                    Net.ui.post(()->{
                        if(host.active&&user.equals(Net.uid()))host.toast("Трек уже удалён");
                        Offline.refresh();
                    });
                    return;
                }
                AudioHeader format=AudioHeader.inspect(file);
                Intent create=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(format.mime).putExtra(Intent.EXTRA_TITLE,PublicAudio.name(track,format));
                Net.ui.post(()->{
                    if(!host.active||host.isDestroyed()||!user.equals(Net.uid()))return;
                    sourceId=track.id;destinationUser=user;
                    try{host.startActivityForResult(create,COPY);}
                    catch(ActivityNotFoundException missing){sourceId="";host.toast("Нет системного файлового менеджера");}
                });
            }catch(Exception e){Net.ui.post(()->host.toast("Не удалось открыть скачанный трек"));}
        });
    }
    void result(int code,Intent result){
        String user=destinationUser,key=sourceId;
        sourceId=destinationUser="";
        if(code!=Activity.RESULT_OK||result==null||!Net.uid().equals(user)||!Store.trackKey(key))return;
        PublicAudio.copies.execute(()->{
            if(!user.equals(Net.uid()))return;
            File file=new File(Transfers.folder(user),key+".data");
            try{PublicAudio.copy(file,result.getData(),user);Net.ui.post(()->host.toast("Копия сохранена"));}
            catch(Exception e){Net.ui.post(()->host.toast("Не удалось сохранить копию"));}
        });
    }
}
