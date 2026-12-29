package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The update art is an overlay, like in RS. Its scroll offset never changes
 * the height of the list. Each timeline node and line share one origin. */
final class RsReleases {
    private final Main m;
    private final FrameLayout canvas;
    private final int page,gutter;
    private final boolean animate;
    private static final String FIRST="Моя волна, поиск, коллекция и лайки. • Скачанные треки можно слушать без сети. • В оформлении появилась тема Blood.";
    RsReleases(Main host,FrameLayout layer){
        m=host;canvas=layer;
        page=Math.min(600,m.contentWidth());
        gutter=(m.contentWidth()-page)/2+Math.min(20,Math.max(14,Math.round(page*.05f)));
        animate=on("motion")&&(!on("eco")||on("saveMotion"))&&ValueAnimator.areAnimatorsEnabled();
    }
    void header(){
        m.inset(m.header,4,0);
        m.add(m.header,m.icon("back","back","Назад",WHITE,22),48,48);
        TextView title=m.add(m.header,m.one("Обновления",20,800,WHITE),0,52,1);
        title.setGravity(Gravity.CENTER);title.setLetterSpacing(-.022f);
        title.setAutoSizeTextTypeUniformWithConfiguration(13,20,1,TypedValue.COMPLEX_UNIT_DIP);
        if(Updates.next!=null&&!Updates.checking&&!Updates.staging){
            int side=page<342?37:48;
            m.spacer(m.header,0);
            m.header.addView(new View(m),1,new LinearLayout.LayoutParams(dp(side),dp(1)));
            m.add(m.header,m.icon("refresh","check","Проверить ещё раз",WHITE,20),side,48);
        }
        m.add(m.header,m.icon("gear","releaseSettings","Настройки обновлений",WHITE,22),48,48);
    }
    void hero(String[] plan){
        int space=m.viewport(true)-56-(m.sideNav()?0:64)-(m.showMini()?76:0);
        int height=Math.round(Math.min(page*.61f,Math.max(160,Math.min(246,space*.415f))));
        RsUpdateHero art=m.layer(canvas,new RsUpdateHero(m),F,height,0,0,0);
        boolean available="new".equals(plan[3]);
        String state=Updates.checking?"Проверяем обновления…":Updates.staging?"Подготовка обновления…":
            Updates.ready()?"Можно установить":available?"Доступно для Android":
            Updates.checked?"На Android всё актуально":"На устройстве";
        art.badge(plan[1],state,available);
        m.alpha=art;
        m.layer(canvas,m.header,F,56,0,0,0);
        m.spacer(m.body,height-56);
        m.scroll.setOnScrollChangeListener((v,x,y,prev,old)->art.position(y));
    }
    void title(){
        TextView heading=m.add(m.body,m.one("История версий",Math.min(22,Math.max(19,page/20f)),800,PAPER),F,56);
        m.inset(heading,gutter,0);heading.setLetterSpacing(-.02f);
    }
    void history(){
        LinkedHashMap<String,String> notes=new LinkedHashMap<>();
        boolean installed=false;
        for(Updates.Release r:Updates.entries){
            if(!installed&&!r.available){
                notes.put(Updates.version,r.version.equals(Updates.version)&&!r.notes.isEmpty()?r.notes:FIRST);installed=true;
            }
            if(r.version.equals(Updates.version))continue;
            notes.put(r.version,r.notes.isEmpty()?"Обновление Яндекс Музыки BLD":r.notes);
        }
        if(!installed)notes.put(Updates.version,FIRST);
        int i=0;
        for(Map.Entry<String,String> e:notes.entrySet()){
            boolean newer=Updates.next!=null&&Updates.next.version.equals(e.getKey());
            add(e.getKey(),e.getValue(),newer,i==0,++i==notes.size());
        }
        m.spacer(m.body,12);
    }
    private void add(String version,String message,boolean newer,boolean top,boolean last){
        int span=m.contentWidth()-2*gutter,margin=span<330?25:31;
        LinearLayout shell=m.add(m.body,m.col(),F,W);m.inset(shell,gutter,0);
        Axis group=new Axis(m,newer,top,Updates.version.equals(version),last);
        m.add(shell,group,F,W);
        LinearLayout row=m.add(group,m.row(),F,56);
        m.spacer(row,margin);
        int textSize=Math.max(top?22:18,Math.min(top?26:22,span/(top?14:17)));
        TextView id=m.add(row,m.one(version,textSize,800,PAPER),W,F);
        id.setLetterSpacing(-.025f);id.setMaxWidth(dp(Math.max(66,span-margin-161)));
        id.setAutoSizeTextTypeUniformWithConfiguration(14,textSize,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(row,Math.min(13,Math.max(7,span/32)));
        LinearLayout platform=m.add(row,m.row(),W,27);m.inset(platform,9,0);
        int color=light?0xff087e49:0xff59eba9;
        platform.setBackground(rounded(light?0xffd5f8e7:0x1b59eba9,dp(14)));
        m.add(platform,new Art(m,"android",color,15),15,F);
        m.spacer(platform,5);
        TextView label=m.add(platform,m.one(span<300?"Android":"Только Android",12,730,color),W,F);
        label.setGravity(Gravity.CENTER);
        m.add(row,new View(m),0,1,1);
        Art arrow=m.add(row,new Art(m,"up",DIM,16),21,36);
        LinearLayout lines=m.add(group,m.col(),F,W);
        lines.setPadding(dp(margin),dp(2),dp(4),dp(14));
        int count=0;
        for(String paragraph:message.split("\\s*•\\s*")){
            String value=paragraph.trim().replaceFirst("^(?:[-*#]+\\s*)+","").replace("**","");
            if(value.isEmpty()||value.startsWith("<!--"))continue;
            if(count++>0)m.spacer(lines,8);
            LinearLayout point=m.add(lines,m.row(),F,W);point.setGravity(Gravity.TOP);
            TextView mark=m.add(point,m.one("•",15,730,light?0xff676873:0xffc9c8d0),15,21);
            mark.setGravity(Gravity.CENTER_VERTICAL);
            TextView content=m.add(point,m.txt(value,Math.max(14,Math.min(16,span/23f)),510,
                light?0xff2c2d35:0xffd9d9df),0,W,1);
            content.setLineSpacing(dp(2),1);
        }
        if(newer&&Updates.next!=null){
            TextView size=m.add(lines,m.one("APK · "+m.mb(Updates.next.bytes),13,670,DIM),F,34);
            size.setGravity(Gravity.CENTER_VERTICAL);
        }
        lines.setVisibility(top?View.VISIBLE:View.GONE);
        arrow.setRotation(top?0:180);
        row.setSelected(top);
        row.setContentDescription("Версия "+version+", только Android"+(newer?", доступна":Updates.version.equals(version)?", установлена":""));
        row.setOnClickListener(v->group.toggle(row,lines,arrow,animate));
    }
    private static final class Axis extends LinearLayout{
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int base,accent,marker;
        private final boolean initial,tail;
        private ValueAnimator progress;
        private Shader fade;
        Axis(Context c,boolean newer,boolean top,boolean installed,boolean last){
            super(c);setOrientation(VERTICAL);setWillNotDraw(false);
            initial=top;tail=last;
            base=light?0xffd2d3db:0xff303138;
            accent=newer?(light?0xff087e49:0xff64f5ac):MARK;
            marker=top||installed?accent:light?0xff7c7d88:0xff84848d;
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            if(initial&&h>dp(28))fade=new LinearGradient(0,dp(28),0,h,
                new int[]{accent,base,tail?(base&0x00ffffff):base},new float[]{0,.86f,1},Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float x=dp(8),y=dp(28),s=Math.max(1f,dp(2)*.5f);
            p.setColor(base);
            if(!initial)c.drawRect(x-s,0,x+s,y,p);
            if(!tail||getHeight()>dp(56)){
                p.setShader(fade);c.drawRect(x-s,y,x+s,getHeight(),p);p.setShader(null);
            }
            p.setColor(marker);c.drawCircle(x,y,dp(initial?13:9)*.5f,p);
        }
        void toggle(View row,View notes,View arrow,boolean animate){
            if(progress!=null)progress.cancel();
            boolean open=!row.isSelected();row.setSelected(open);
            arrow.animate().cancel();arrow.animate().rotation(open?0:180).setDuration(animate?180:0).start();
            ViewGroup.LayoutParams lp=notes.getLayoutParams();
            int start=notes.getVisibility()==GONE?0:notes.getHeight();
            if(animate&&getWidth()>0){
                lp.height=W;notes.setVisibility(VISIBLE);
                notes.measure(MeasureSpec.makeMeasureSpec(getWidth(),MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                int end=open?notes.getMeasuredHeight():0;
                lp.height=start;notes.setLayoutParams(lp);
                progress=ValueAnimator.ofInt(start,end);
                progress.setDuration(210);progress.setInterpolator(new DecelerateInterpolator());
                progress.addUpdateListener(a->{
                    int h=(int)a.getAnimatedValue();
                    if(h==end){
                        lp.height=W;notes.setVisibility(open?VISIBLE:GONE);
                    }else lp.height=h;
                    notes.setLayoutParams(lp);
                });
                progress.start();
            }else{
                lp.height=W;notes.setLayoutParams(lp);notes.setVisibility(open?VISIBLE:GONE);
            }
        }
        @Override protected void onDetachedFromWindow(){if(progress!=null)progress.cancel();super.onDetachedFromWindow();}
    }
}
