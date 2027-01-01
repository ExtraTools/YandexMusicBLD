package app.local.yandexmusicbld;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;

/** Temporary listening adjustments. The media session is changed only on Apply.
 * The values, their labels, supported range and warnings come from Blood. */
final class MixPanel {
    final Dialog dialog;
    final SeekBar slider;
    private final Main host;
    private final boolean speed;
    private final String key;
    private final TextView label,heading,hint,minus,plus;
    private final TextView[] chips=new TextView[5];
    private final Trace trace;
    int value;

    MixPanel(Main main,boolean tempo){
        host=main;speed=tempo;key=speed?"speed":"fade";
        value=number(key,speed?100:0);
        int width=main.viewport(false),height=main.viewport(true);
        boolean wide=height<420&&width>=485;
        dialog=new Dialog(main);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(main);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout shell=wide?main.row():main.col();
        shell.setGravity(Gravity.CENTER);main.inset(shell,wide?12:18,wide?11:16);
        scroll.addView(shell,new ScrollView.LayoutParams(F,W));
        LinearLayout info=wide?main.add(shell,main.col(),0,W,1):shell;
        LinearLayout title=main.add(info,main.row(),F,45);
        heading=main.add(title,main.one("",21,800,PAPER),0,F,1);
        fit(heading,13,21);
        TextView close=main.add(title,main.button("","×"),44,44);
        close.setTextSize(21);close.setBackground(rounded(INK,dp(22)));close.setTextColor(PAPER);
        close.setContentDescription("Закрыть без изменений");close.setOnClickListener(v->dialog.dismiss());
        LinearLayout adjustment=main.add(info,main.row(),F,wide?65:82);
        minus=step(adjustment,false);
        label=main.add(adjustment,main.one("",44,800,PAPER),0,F,1);
        label.setGravity(Gravity.CENTER);fit(label,19,44);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        plus=step(adjustment,true);
        trace=main.add(info,new Trace(),F,wide?44:57);
        trace.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        slider=main.add(info,new SeekBar(main),F,48);
        slider.setProgressTintList(ColorStateList.valueOf(MARK));
        slider.setThumbTintList(ColorStateList.valueOf(MARK));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(light?0xffddd6dc:0xff484249));
        slider.setSplitTrack(false);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user)show("slider",progress);}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        if(wide)main.spacer(shell,16);
        LinearLayout tools=wide?main.add(shell,main.col(),0,W,1.05f):shell;
        LinearLayout picks=main.add(tools,main.row(),F,46);
        for(int i=0;i<chips.length;i++){
            if(i!=0)main.spacer(picks,4);
            TextView pick=chips[i]=main.add(picks,main.button("",""),0,F,1);
            fit(pick,10,14);
            pick.setOnClickListener(v->{value=(Integer)v.getTag();show("show",0);});
        }
        hint=main.add(tools,main.txt("",14,600,DIM),F,W);hint.setGravity(Gravity.CENTER);
        main.inset(hint,3,11);hint.setMinHeight(dp(68));hint.setLineSpacing(dp(2),1);
        TextView apply=main.add(tools,main.button("","Применить"),F,52);
        fit(apply,13,16);
        apply.setOnClickListener(v->{
            if(value!=number(key,speed?100:0)){
                put(key,Integer.toString(value));
                if(Playback.self!=null)Playback.self.option(key);
                host.changed();
            }
            dialog.dismiss();
        });
        dialog.setOnDismissListener(d->{if(host.mix==this)host.mix=null;});
        dialog.setContentView(scroll);
        Window win=dialog.getWindow();
        win.setBackgroundDrawable(rounded(PANEL,dp(28)));win.setDimAmount(.64f);
        win.setGravity(wide?Gravity.CENTER:Gravity.BOTTOM);
        WindowManager.LayoutParams layout=win.getAttributes();layout.y=wide?0:dp(14);win.setAttributes(layout);
        show("show",0);
        RsPanel.motion(dialog.getWindow());dialog.show();
        win.setLayout(dp(Math.min(wide?710:418,Math.max(220,width-24))),W);
    }
    private static void fit(TextView item,int min,int max){
        item.setAutoSizeTextTypeUniformWithConfiguration(min,max,1,TypedValue.COMPLEX_UNIT_SP);
    }
    private TextView step(LinearLayout row,boolean up){
        TextView button=host.add(row,host.button("",up?"+":"−"),48,48);
        button.setTextColor(PAPER);button.setBackground(rounded(INK,dp(24)));button.setTextSize(23);
        button.setContentDescription(speed?(up?"Увеличить скорость":"Уменьшить скорость"):
            (up?"Удлинить переход":"Укоротить переход"));
        button.setOnClickListener(v->show(up?"up":"down",0));
        return button;
    }
    private void show(String cmd,int tick){
        String[] result=call("mixing","kind",key,"cmd",cmd,"value",value,"tick",tick,
            "speed",number("speed",100),"autonext",get("autonext"),"fade",get("fade"),"offline",get("offline"),
            "eco",get("eco"),"preload",get("preload"),"savePrefetch",get("savePrefetch"),"wifi",get("wifi"),
            "remaining",Math.max(0,Playback.duration()-Playback.elapsed())).split("\n");
        String[] model=result[0].split("\t");
        value=Integer.parseInt(model[0]);
        int selected=Integer.parseInt(model[1]),last=Integer.parseInt(model[2]);
        slider.setMax(last);slider.setProgress(selected);
        label.setText(model[3]);heading.setText(model[4]);
        slider.setContentDescription(model[4]+", "+model[3]);
        if(android.os.Build.VERSION.SDK_INT>=30)slider.setStateDescription(model[3]);
        hint.setText(model[5]);
        minus.setEnabled(selected>0);plus.setEnabled(selected<last);
        minus.setAlpha(selected>0?1:.32f);plus.setAlpha(selected<last?1:.32f);
        for(int i=0;i<chips.length;i++){
            TextView pick=chips[i];
            String[] fields=result[i+1].split("\t");
            int preset=Integer.parseInt(fields[0]);
            boolean active=value==preset;
            if(pick.getTag()==null){
                pick.setTag(preset);pick.setText(fields[1]);pick.setContentDescription(fields[1]);
            }else if(active==pick.isSelected())continue;
            pick.setSelected(active);pick.setTextColor(active?ON_ACCENT:PAPER);
            pick.setBackground(active?primaryFill(dp(15)):rounded(INK,dp(15)));
        }
        trace.invalidate();
    }

    /** Static preview. There is no frame loop when the dial is at rest. */
    private final class Trace extends View {
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wave=new Path();
        Trace(){super(host);}
        protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),mid=h*.5f;
            ink.setStyle(Paint.Style.STROKE);ink.setStrokeCap(Paint.Cap.ROUND);
            if(speed){
                int half=Math.max(9,Math.min(56,Math.round(w*value/dp(1550))));
                float pitch=(w-dp(10))/(half*2);
                ink.setStrokeWidth(Math.max(1.2f,pitch*.52f));
                for(int i=-half;i<=half;i++){
                    float x=w*.5f+i*pitch;
                    float peak=(float)Math.abs(Math.cos(i*.47)*.42+Math.sin(i*.87)*.37+Math.cos(i*.21)*.21);
                    float radius=h*(.066f+.415f*peak);
                    ink.setColor(i<=0?MARK:DIM);ink.setAlpha(255-Math.round(160f*Math.abs(i)/half));
                    c.drawLine(x,mid-radius,x,mid+radius,ink);
                }
            }else{
                float overlap=value==0?0:w*(.10f+value*.057f);
                float from=(w-overlap)*.5f,to=w-from,top=h*.13f,bottom=h*.87f;
                ink.setStrokeWidth(dp(3));
                for(int i=0;i<2;i++){
                    ink.setColor(i==0?DIM:MARK);
                    float begin=i==0?top:bottom,end=i==0?bottom:top;
                    wave.reset();wave.moveTo(dp(3),begin);wave.lineTo(from,begin);
                    if(value==0){
                        wave.lineTo(from,mid);
                        wave.moveTo(to,mid);wave.lineTo(to,end);
                    }else wave.cubicTo(from+overlap*.44f,begin,to-overlap*.44f,end,to,end);
                    wave.lineTo(w-dp(3),end);c.drawPath(wave,ink);
                }
                ink.setColor(PAPER);ink.setStyle(Paint.Style.FILL);c.drawCircle(w*.5f,mid,dp(4),ink);
            }
        }
    }
}
