package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.function.Consumer;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class TrackSheet {
    private static void heading(Main h,ChoiceSheet.Frame frame,Track song){
        LinearLayout row=h.add(frame.list,h.row(),F,82);
        h.inset(row,7,7);
        h.artwork(h.add(row,new CoverView(h),64,64),song,180);
        h.spacer(row,14);
        LinearLayout title=h.add(row,h.col(),0,W,1);
        TrackName name=h.add(title,new TrackName(h,17,820,PAPER,false),F,27);
        name.song(song,song.title);
        h.add(title,h.one(song.artist,14,570,DIM),F,22);
        if(song.ms>0){h.spacer(row,5);h.add(row,h.one(clock(song.ms),12,580,DIM),W,W);}
    }
    static void open(Main h,Track song,String data,Consumer<String> pick){
        if(!h.active||h.isFinishing()||data.isEmpty())return;
        new RsTrackSheet(h,song,pick).show(data);
    }
    static void about(Main h,Track song){
        if(!song.local()&&!on("offline")&&Net.signed()){
            RsInfoSheets.about(h,song);return;
        }
        metadata(h,song);
    }
    static void metadata(Main h,Track song){
        if(current()!=null&&current().id.equals(song.id)){h.now.signal();return;}
        ChoiceSheet.Frame frame=new ChoiceSheet.Frame(h,"Сведения о треке");
        heading(h,frame,song);
        String lead=song.local()?"Файл на устройстве":Offline.saved(song)?"Скачано в BLD":"Яндекс Музыка";
        if(song.explicit)lead+=" · Explicit";
        TextView source=h.add(frame.list,h.txt(lead,15,610,DIM),F,W);h.inset(source,9,12);
        boolean saved=Offline.saved(song);
        String fmt=saved?"":song.format;
        TextView quality=h.add(frame.list,h.txt(fmt,16,750,MARK),F,W);h.inset(quality,9,8);
        if(fmt.isEmpty())quality.setVisibility(View.GONE);
        frame.present(null);
        if(saved){
            String owner=Net.uid();
            Net.io.execute(()->{
                String label=DownloadStore.label(owner,song.id);
                if(label.isEmpty())return;
                Net.ui.post(()->{
                    if(frame.current()&&frame.dialog.isShowing()&&owner.equals(Net.uid())){
                        quality.setText(label);quality.setVisibility(View.VISIBLE);
                    }
                });
            });
        }
    }
}
