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
    private static final String FIRST="Моя волна, поиск, коллекция и лайки. • Скачанные треки можно слушать без сети. • В профиле можно сменить баннер и настроить приложение.";
    RsReleases(Main host,FrameLayout layer){
        m=host;canvas=layer;
        page=Math.min(600,m.contentWidth());
        gutter=(m.contentWidth()-page)/2+16;
        animate=RsStrip.effects();
    }
    void header(){
        m.inset(m.header,4,0);
        m.add(m.header,m.icon("back","back","Назад",WHITE,22),48,48);
        TextView title=m.add(m.header,m.one("Обновления",22,800,WHITE),0,52,1);
        title.setGravity(Gravity.CENTER);title.setLetterSpacing(0);
        title.setAutoSizeTextTypeUniformWithConfiguration(13,22,1,TypedValue.COMPLEX_UNIT_DIP);
        if(Updates.next!=null&&!Updates.checking&&!Updates.staging){
            int side=page<342?37:48;
            m.spacer(m.header,0);
            m.header.addView(new View(m),1,new LinearLayout.LayoutParams(dp(side),dp(1)));
            m.add(m.header,m.icon("refresh","check","Проверить ещё раз",WHITE,20),side,48);
        }
        m.add(m.header,m.icon("gear","releaseSettings","Настройки обновлений",WHITE,22),48,48);
    }
    void hero(String[] plan){
        int space=m.viewport(true)-56-m.pageInset();
        int height=Math.round(Math.min(page*.61f,Math.max(160,Math.min(246,space*.415f))));
        RsUpdateHero art=m.layer(canvas,new RsUpdateHero(m),F,height,0,0,0);
        int top=m.root.getPaddingTop();
        art.topInset(top);
        art.getLayoutParams().height+=top;
        boolean available="new".equals(plan[3]);
        String state=Updates.checking?"Проверяем обновления…":Updates.staging?(Updates.cancellable?"Загрузка · "+Updates.percent+"%":"Проверяем файл…"):
            Updates.ready()?"Можно установить":available?"Доступно для Android":
            Updates.checked?"На Android всё актуально":"На устройстве";
        art.badge(plan[1],state,available);
        m.alpha=art;
        m.layer(canvas,m.header,F,56,0,0,0);
        ((FrameLayout.LayoutParams)m.header.getLayoutParams()).topMargin=top;
        m.spacer(m.body,height-56);
        m.scroll.setOnScrollChangeListener((v,x,y,prev,old)->art.position(y));
    }
    private ProgressBar bar;
    private TextView percent;
    void progress(int value){
        if(bar==null)return;
        bar.setProgress(value);
        percent.setText(value+"%");
        if(m.alpha!=null){m.alpha.status="Загрузка · "+value+"%";m.alpha.invalidate();}
    }
    private LinearLayout foot(int height,int before){
        LinearLayout row=m.add(m.dock,m.row(),page,height);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)row.getLayoutParams();
        lp.gravity=Gravity.CENTER_HORIZONTAL;
        row.setPadding(dp(16),dp(before),dp(16),0);
        return row;
    }
    String dock(String command,String label){
        if("busy".equals(command))return Updates.checking?"Ищем новую версию…":"Проверяем файл…";
        if("cancelUpdate".equals(command)){
            LinearLayout row=foot(26,2);
            bar=m.add(row,new ProgressBar(m,null,android.R.attr.progressBarStyleHorizontal),0,8,1);
            bar.setIndeterminate(false);bar.setMax(100);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(MARK));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(RAISED));
            m.spacer(row,10);
            percent=m.add(row,m.one("",14,660,PAPER),W,F);
            progress(Updates.percent);
            return label;
        }
        Updates.Release release=Updates.next;
        if(!"install".equals(command)||release==null)return label;
        if(!release.choice())return "Скачать APK · "+m.mb(release.bytes);
        LinearLayout base=foot(62,5);
        LinearLayout group=m.add(base,m.row(),F,54);
        group.setBackground(rounded(light?0xffebebef:0xff17171b,dp(27)));
        m.inset(group,3,3);
        boolean patch=release.usePatch(true);
        choose(group,true,release,patch);
        choose(group,false,release,!patch);
        return "Скачать обновление";
    }
    private void choose(LinearLayout parent,boolean patch,Updates.Release r,boolean selected){
        String label=(patch?"Патч · ":"APK · ")+m.mb(patch?r.delta:r.bytes);
        LinearLayout cell=m.add(parent,m.row(),0,F,1);cell.setGravity(Gravity.CENTER);
        cell.setContentDescription(label);cell.setSelected(selected);m.inset(cell,7,0);
        cell.setTag(patch?"release-patch":"release-apk");
        if(selected){
            cell.setBackground(rounded(light?WHITE:RAISED,dp(24)));
            m.add(cell,new Art(m,"check",MARK,18),19,F);m.spacer(cell,3);
        }
        TextView t=m.add(cell,m.one(label,16,700,selected?PAPER:DIM),W,F);
        int limit=(page-38)/2-14-(selected?22:0);
        t.setMaxWidth(dp(Math.max(66,limit)));
        t.setAutoSizeTextTypeUniformWithConfiguration(9,16,1,TypedValue.COMPLEX_UNIT_DIP);
        cell.setOnClickListener(v->{
            if(selected||Updates.next!=r||Updates.staging||Updates.checking||m.releases!=this)return;
            r.pick(patch);
            parent.removeAllViews();
            choose(parent,true,r,patch);choose(parent,false,r,!patch);
        });
    }
    private TextView heading;
    void revealHistory(){
        android.widget.ScrollView view=m.scroll;
        view.post(()->{if(heading!=null&&m.releases==this&&m.scroll==view){
                int y=Math.max(0,heading.getTop()-dp(8));
                if(animate)view.smoothScrollTo(0,y);else view.scrollTo(0,y);
            }});
    }
    void title(){
        if(on("announcements")&&m.news.available())RsNews.row(m,gutter);
        heading=m.add(m.body,m.one("История версий",Math.min(22,Math.max(19,page/20f)),800,PAPER),F,W);
        heading.setPadding(dp(gutter+4),dp(6),dp(gutter),dp(9));heading.setLetterSpacing(0);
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
        String caption="Все выпуски на GitHub";
        TextView link=m.add(m.body,m.one(caption,16,700,MARK),F,52);
        m.inset(link,gutter+8,0);link.setGravity(Gravity.CENTER);
        m.hit(link,"site:release",caption);
        m.spacer(m.body,12);
    }
    private void add(String version,String message,boolean newer,boolean top,boolean last){
        int span=m.contentWidth()-2*gutter,margin=span<330?25:31;
        LinearLayout shell=m.add(m.body,m.col(),F,W);m.inset(shell,gutter,0);
        boolean compact=span<330;
        float textSize=Math.max(top?22:18,Math.min(top?26:22,span/(top?14f:17f)));
        TextView id=m.one(version,textSize,800,!top&&!light?0xffe4e3e7:PAPER);
        id.setLetterSpacing(0);
        int color=light?0xff006f43:0xff66f3ae;
        LinearLayout platform=m.row();m.inset(platform,compact?8:10,0);
        platform.setBackground(rounded(light?0xffd5f8e7:0x1b59eba9,dp(14)));
        int icon=compact?15:17,bh=compact?25:28;
        m.add(platform,new Art(m,"android",color,icon),icon,F);m.spacer(platform,5);
        TextView label=m.add(platform,m.one("Только Android",compact?12:13,700,color),W,F);
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,
            Math.min(compact?15f:17f,label.getTextSize()/m.getResources().getDisplayMetrics().density));
        label.setGravity(Gravity.CENTER);
        platform.measure(View.MeasureSpec.makeMeasureSpec(dp(span-margin),View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dp(bh),View.MeasureSpec.EXACTLY));
        int preferred=(int)Math.ceil(id.getPaint().measureText(version));
        boolean stack=dp(span-margin-43)<preferred+platform.getMeasuredWidth();
        int centre=stack?22:28;
        Axis group=new Axis(m,newer,top,Updates.version.equals(version),last,centre);
        m.add(shell,group,F,W);
        FrameLayout row=m.add(group,new FrameLayout(m),F,stack?78:56);
        int room=dp(span-margin-32)-(stack?0:platform.getMeasuredWidth()+dp(11));
        int width=Math.min(Math.max(1,room),preferred+dp(1));
        FrameLayout.LayoutParams slot=new FrameLayout.LayoutParams(width,dp(44),Gravity.LEFT|Gravity.TOP);
        slot.leftMargin=dp(margin);slot.topMargin=dp(centre-22);row.addView(id,slot);
        if(width<preferred)id.setAutoSizeTextTypeUniformWithConfiguration(13,Math.round(textSize),1,TypedValue.COMPLEX_UNIT_DIP);
        FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(platform.getMeasuredWidth(),dp(bh),Gravity.LEFT|Gravity.TOP);
        badge.leftMargin=dp(margin)+(stack?0:width+dp(11));
        badge.topMargin=stack?dp(41):dp(centre)-dp(bh)/2;row.addView(platform,badge);
        Art arrow=m.layer(row,new Art(m,"up",light?0xff5c5c67:0xffaaaab5,19),19,20,Gravity.LEFT|Gravity.TOP,span-23,centre-10);
        row.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x17a0a0a0),null,rounded(-1,dp(12))));
        LinearLayout lines=m.add(group,m.col(),F,W);
        lines.setPadding(dp(margin),dp(2),0,dp(14));
        int count=0;
        for(String paragraph:message.split("\\s*•\\s*")){
            String value=paragraph.trim().replaceFirst("^(?:[-*#]+\\s*)+","").replace("**","");
            if(value.isEmpty()||value.startsWith("<!--"))continue;
            if(count++>0)m.spacer(lines,8);
            LinearLayout point=m.add(lines,m.row(),F,W);point.setGravity(Gravity.TOP);
            FrameLayout dot=m.add(point,new FrameLayout(m),15,16);
            m.layer(dot,new View(m),5,5,Gravity.LEFT|Gravity.TOP,0,Math.round(.48f*Math.max(14,Math.min(16,span/23f))))
                .setBackground(rounded(light?0xff676873:0xffc9c8d0,dp(2.5f)));
            TextView content=m.add(point,m.txt(value,Math.max(14,Math.min(16,span/23f)),510,
                light?0xff2c2d35:0xffd9d9df),0,W,1);
            content.setLetterSpacing(-.01125f);
        }
        lines.setVisibility(top?View.VISIBLE:View.GONE);
        arrow.setRotation(top?0:180);
        row.setSelected(top);
        row.setContentDescription("Версия "+version+", только Android"+(newer?", доступна":Updates.version.equals(version)?", установлена":""));
        row.setOnClickListener(v->group.toggle(row,lines,arrow,animate));
    }
    private static final class Axis extends LinearLayout{
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int base,accent,marker,axisY;
        private final boolean initial,tail;
        private ValueAnimator progress;
        private Shader fade;
        Axis(Context c,boolean newer,boolean top,boolean installed,boolean last,int centre){
            super(c);setOrientation(VERTICAL);setWillNotDraw(false);
            initial=top;tail=last;axisY=dp(centre);
            base=light?0xffd2d3db:0xff303138;
            accent=newer?(light?0xff087e49:0xff64f5ac):(light?0xff976900:0xffffe600);
            marker=top||installed?accent:light?0xff7c7d88:0xff84848d;
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            if(initial&&!tail&&h>axisY)fade=new LinearGradient(0,axisY,0,h,
                new int[]{accent,base},new float[]{0,.94f},Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float x=dp(8),y=axisY,s=Math.max(1f,dp(2)*.5f);
            p.setColor(base);
            if(!initial)c.drawRect(x-s,0,x+s,y,p);
            if(!tail){
                p.setShader(fade);c.drawRect(x-s,y,x+s,getHeight(),p);p.setShader(null);
            }
            p.setColor(marker);c.drawCircle(x,y,dp(initial?13:9)*.5f,p);
        }
        void toggle(View row,View notes,View arrow,boolean animate){
            if(progress!=null)progress.cancel();
            boolean open=!row.isSelected();row.setSelected(open);
            arrow.animate().cancel();
            if(animate)arrow.animate().rotation(open?0:180).setDuration(190).setInterpolator(RsMotion.MOVE).start();
            else arrow.setRotation(open?0:180);
            ViewGroup.LayoutParams lp=notes.getLayoutParams();
            int start=notes.getVisibility()==GONE?0:notes.getHeight();
            if(animate&&getWidth()>0){
                lp.height=W;notes.setVisibility(VISIBLE);
                notes.measure(MeasureSpec.makeMeasureSpec(getWidth(),MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                int end=open?notes.getMeasuredHeight():0;
                lp.height=start;notes.setLayoutParams(lp);
                progress=ValueAnimator.ofInt(start,end);
                progress.setDuration(210);progress.setInterpolator(RsStrip.EASE);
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
