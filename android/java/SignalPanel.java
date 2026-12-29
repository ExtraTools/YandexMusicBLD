package app.local.yandexmusicbld;

import android.app.Dialog;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;

/** The measured source and the quality preference are distinct in both themes. */
final class SignalPanel {
    private final Main host;
    final Dialog dialog;
    private final LinearLayout details;
    private final TextView heading,title,artist,format,tag;
    private final CoverView cover;
    private RsQuality standard;
    private Track song;
    private String previous="";

    SignalPanel(Main m){
        host=m;
        if(!blood){
            RsPanel frame=new RsPanel(m,"Качество звука","Закрыть настройки звука");
            dialog=frame.dialog;details=null;heading=title=artist=format=tag=null;cover=null;
            dialog.setOnDismissListener(d->{if(m.signalPanel==this)m.signalPanel=null;});
            standard=new RsQuality(m,frame.content,frame);frame.present();
            return;
        }
        int width=m.viewport(false),height=m.viewport(true);
        boolean wide=height<470&&width>=500;
        dialog=new Dialog(m);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(m);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout shell=wide?m.row():m.col();
        shell.setGravity(Gravity.CENTER);
        m.inset(shell,wide?14:19,wide?12:18);
        scroll.addView(shell,new ScrollView.LayoutParams(F,W));
        LinearLayout summary=wide?m.add(shell,m.col(),0,W,1):shell;
        LinearLayout top=m.add(summary,m.row(),F,45);
        heading=m.add(top,m.one("",21,800,PAPER),0,F,1);fit(heading,13,21);
        TextView close=m.add(top,m.button("","×"),44,44);
        close.setTextSize(21);close.setBackground(rounded(INK,dp(22)));close.setTextColor(PAPER);
        close.setContentDescription("Закрыть");close.setOnClickListener(v->dialog.dismiss());
        m.spacer(summary,wide?7:13);
        LinearLayout record=m.add(summary,m.row(),F,60);
        cover=m.add(record,new CoverView(m),56,56);
        m.spacer(record,12);
        LinearLayout names=m.add(record,m.col(),0,F,1);
        names.setGravity(Gravity.CENTER_VERTICAL);
        title=m.add(names,m.one("",17,780,PAPER),F,27);
        artist=m.add(names,m.one("",14,560,DIM),F,22);
        m.spacer(summary,wide?10:17);
        LinearLayout codec=m.add(summary,m.row(),F,67);
        codec.setBackground(rounded(SELECTED,dp(21)));m.inset(codec,12,0);
        m.add(codec,new Art(m,"wave",MARK,27),31,42);
        m.spacer(codec,6);
        format=m.add(codec,m.one("",26,800,MARK),0,F,1);
        fit(format,14,26);
        m.spacer(codec,4);
        tag=m.add(codec,m.one("",13,750,MARK),W,32);
        tag.setBackground(rounded(PANEL,dp(17)));m.inset(tag,11,0);tag.setGravity(Gravity.CENTER);
        if(wide)m.spacer(shell,16);
        LinearLayout controls=wide?m.add(shell,m.col(),0,W,1):shell;
        if(!wide)m.spacer(controls,9);
        details=m.add(controls,m.col(),F,W);
        m.spacer(controls,12);
        TextView settings=m.add(controls,m.button("","Настроить качество"),F,52);
        fit(settings,12,16);
        settings.setOnClickListener(v->{dialog.dismiss();m.act("quality");});
        dialog.setOnDismissListener(d->{if(m.signalPanel==this)m.signalPanel=null;});
        dialog.setContentView(scroll);
        Window w=dialog.getWindow();
        w.setBackgroundDrawable(rounded(PANEL,dp(28)));w.setDimAmount(.64f);
        w.setGravity(wide?Gravity.CENTER:Gravity.BOTTOM);
        WindowManager.LayoutParams layout=w.getAttributes();layout.y=wide?0:dp(14);w.setAttributes(layout);
        refresh();RsPanel.motion(dialog.getWindow());dialog.show();
        w.setLayout(dp(Math.min(wide?710:418,Math.max(220,width-24))),W);
    }
    private static void fit(TextView item,int min,int max){
        item.setAutoSizeTextTypeUniformWithConfiguration(min,max,1,TypedValue.COMPLEX_UNIT_SP);
    }
    void refresh(){
        Track track=current();
        if(track==null){dialog.dismiss();return;}
        if(standard!=null){standard.refresh();return;}
        if(song!=track){
            song=track;title.setText(track.title);artist.setText(track.artist);
            host.artwork(cover,track,dp(56));
        }
        String plan=Playback.signal(track,true);
        if(plan.equals(previous))return;
        previous=plan;
        String[] parts=plan.split("\n");
        String[] header=parts[0].split("\t");
        heading.setText(header[0]);format.setText(header[1]);tag.setText(header[2]);
        details.removeAllViews();
        for(int i=1;i<parts.length;i++){
            String[] pair=parts[i].split("\t");
            if(pair.length!=2)continue;
            LinearLayout row=host.add(details,host.row(),F,39);
            host.inset(row,3,0);
            TextView name=host.add(row,host.one(pair[0],14,600,DIM),0,F,1);
            fit(name,11,14);host.spacer(row,5);
            TextView value=host.add(row,host.one(pair[1],15,750,PAPER),0,F,1.12f);
            fit(value,11,15);value.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            if(i<parts.length-1){
                View rule=host.add(details,new View(host),F,1);
                rule.setBackgroundColor(light?0x0f21151b:0x0fefe5e7);
            }
        }
    }
}
