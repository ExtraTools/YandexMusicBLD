package app.local.yandexmusicbld;

import android.util.TypedValue;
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
        if(!blood){new RsTrackSheet(h,song,pick).show(data);return;}
        ChoiceSheet.Frame frame=new ChoiceSheet.Frame(h,"Действия с треком");
        heading(h,frame,song);
        LinearLayout strip=h.add(frame.list,h.row(),F,90);h.inset(strip,1,7);
        boolean destructive=false;
        for(String row:data.split("\n")){
            String[] fields=row.split("\t",-1);
            if(fields.length<3)continue;
            String id=fields[0],caption=fields[1],glyph=fields[2];
            boolean danger="delete".equals(glyph);
            int tint=danger||"liked".equals(glyph)?MARK:PAPER;
            LinearLayout button;
            if(fields.length==4){
                if(strip.getChildCount()>0)h.spacer(strip,5);
                button=h.add(strip,h.col(),0,F,1);button.setGravity(Gravity.CENTER);
                button.setBackground(rounded(tint==MARK?SELECTED:INK,dp(16)));
                h.add(button,new Art(h,glyph,tint,23),37,36);
                TextView text=h.add(button,h.one(fields[3],12,740,tint),F,22);
                text.setGravity(Gravity.CENTER);h.inset(text,2,0);
                text.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,TypedValue.COMPLEX_UNIT_SP);
            }else{
                if(danger&&!destructive){
                    h.spacer(frame.list,7);
                    View rule=h.add(frame.list,new View(h),F,1);rule.setBackgroundColor(light?0x16000000:0x18ffffff);
                    destructive=true;h.spacer(frame.list,5);
                }
                button=h.add(frame.list,h.row(),F,W);button.setMinimumHeight(dp(50));h.inset(button,9,7);
                h.add(button,new Art(h,glyph,danger?MARK:DIM,20),30,30);h.spacer(button,12);
                h.add(button,h.txt(caption,15,640,tint),0,W,1);
            }
            button.setFocusable(true);
            for(int i=0;i<button.getChildCount();i++)
                button.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            h.hit(button,"",caption);
            button.setOnClickListener(v->{
                if(!frame.current()||!frame.dialog.isShowing())return;
                frame.dialog.dismiss();pick.accept(id);
            });
        }
        frame.present(null);
    }
    static void about(Main h,Track song){
        if(!blood&&!song.local()&&!on("offline")&&Net.signed()){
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
