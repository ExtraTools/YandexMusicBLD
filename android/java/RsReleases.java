package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.util.TypedValue;
import android.view.*;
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
    private final boolean animate,shortPage;
    private LinearLayout sideActions;
    private static final String NO_NOTES="Описание выпуска недоступно.";
    RsReleases(Main host,FrameLayout layer){
        m=host;canvas=layer;
        page=Math.min(600,m.contentWidth());
        gutter=(m.contentWidth()-page)/2+16;
        animate=RsStrip.effects();
        shortPage=m.viewport(true)-m.pageInset()<424;
    }
    void header(){
        m.inset(m.header,4,0);
        int ink=light?PAPER:WHITE;
        m.add(m.header,m.icon("back","back","Назад",ink,22),48,48);
        TextView title=m.add(m.header,m.one("Обновления",24,800,ink),0,52,1);
        title.setGravity(Gravity.CENTER);title.setLetterSpacing(0);
        title.setAutoSizeTextTypeUniformWithConfiguration(13,24,1,TypedValue.COMPLEX_UNIT_DIP);
        if(Updates.next!=null&&!Updates.checking&&!Updates.staging){
            int side=page<342?44:48;
            m.header.addView(new View(m),1,new LinearLayout.LayoutParams(dp(side),dp(1)));
            m.add(m.header,m.icon("refresh","check","Проверить ещё раз",ink,20),side,48);
        }
        m.add(m.header,m.icon("gear","releaseSettings","Настройки обновлений",ink,22),48,48);
    }
    void hero(String[] plan){
        int space=m.viewport(true)-56-m.pageInset();
        int height=shortPage?Math.min(171,Math.max(122,Math.round(space*.52f))):
            Math.round(Math.min(page*.586f,Math.max(176,Math.min(254,space*.415f))));
        RsUpdateHero art=m.layer(canvas,new RsUpdateHero(m),F,height,0,0,0);
        int top=m.root.getPaddingTop();
        art.topInset(top);
        art.getLayoutParams().height+=top;
        boolean available="new".equals(plan[3]),ready=Updates.ready();
        String state=Updates.releaseLabel(available);
        String version=ready?Updates.verifiedVersion.split("cbt",2)[0]:plan[1];
        String full=ready?Updates.verifiedVersion:available?version:Updates.version;
        art.badge(version,state,available||ready);
        art.setContentDescription("BLD Alpha "+ReleaseDigits.label(full)+". "+state);
        m.alpha=art;
        m.layer(canvas,m.header,F,56,0,0,0);
        ((FrameLayout.LayoutParams)m.header.getLayoutParams()).topMargin=top;
        m.spacer(m.body,height-56);
        m.scroll.setForeground(new ScrollShade(m.scroll,INK));
        m.scroll.setOnScrollChangeListener((v,x,y,prev,old)->art.position(y));
    }
    private ProgressBar bar;
    private TextView percent;
    void progress(int value){
        if(bar==null)return;
        bar.setProgress(value);
        percent.setText(value+"%");
        if(m.alpha!=null){
            m.alpha.status="Загрузка · "+value+"%";
            m.alpha.setContentDescription("BLD Alpha "+m.alpha.displayVersion()+". "+m.alpha.status);
            m.alpha.invalidate();
        }
    }
    private LinearLayout foot(int height,int before){
        LinearLayout row=m.add(m.dock,m.row(),page,height);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)row.getLayoutParams();
        lp.gravity=Gravity.CENTER_HORIZONTAL;
        row.setPadding(dp(16),dp(before),dp(16),0);
        return row;
    }
    String dock(String command,String label){
        if("busy".equals(command))return Updates.checking?"Ищем новую версию…":Updates.transferLabel();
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
        // Preserve room for history in landscape, even with both download
        // choices and the main action visible.
        boolean beside=shortPage&&page>=478;
        LinearLayout base=foot(beside?64:62,5);
        if(beside)sideActions=base;
        LinearLayout group=m.add(base,m.row(),beside?Math.round((page-32)*.59f):F,54);
        group.setBackground(rounded(light?0xffebebef:0xff17171b,dp(27)));
        m.inset(group,3,3);
        boolean patch=release.usePatch(true);
        choose(group,true,release,patch);
        choose(group,false,release,!patch);
        return "Скачать обновление";
    }
    LinearLayout actionRow(){
        if(sideActions!=null){m.spacer(sideActions,9);return sideActions;}
        LinearLayout row=foot(shortPage?60:72,shortPage?6:10);
        row.setPadding(row.getPaddingLeft(),row.getPaddingTop(),row.getPaddingRight(),dp(6));
        return row;
    }
    int actionHeight(){return sideActions!=null?54:shortPage?48:56;}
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
        int limit=((sideActions==null?page-32:Math.round((page-32)*.59f))-6)/2-14-(selected?22:0);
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
        heading=m.add(m.body,m.one("История версий",Math.min(24,Math.max(21,page/16f)),800,PAPER),F,W);
        heading.setPadding(dp(gutter+4),dp(4),dp(gutter),dp(5));heading.setLetterSpacing(0);
    }
    void history(){
        LinkedHashMap<String,Updates.Release> rows=new LinkedHashMap<>();
        for(Updates.Release r:Updates.entries){
            if(!r.available&&!rows.containsKey(Updates.version))rows.put(Updates.version,null);
            rows.put(r.version,r);
        }
        if(!rows.containsKey(Updates.version))rows.put(Updates.version,null);
        int i=0;
        for(Map.Entry<String,Updates.Release> e:rows.entrySet()){
            String version=e.getKey();
            Updates.Release r=e.getValue();
            boolean newer=Updates.next!=null&&Updates.next.version.equals(version);
            String message=r!=null&&!r.notes.isEmpty()?r.notes:
                Updates.version.equals(version)?NO_NOTES:"Обновление Яндекс Музыки BLD";
            add(version,message,r==null?"android":r.platform,newer,i==0,++i==rows.size());
        }
        String caption="Все выпуски на GitHub";
        LinearLayout line=m.add(m.body,m.row(),F,50);
        line.setGravity(Gravity.CENTER);
        LinearLayout link=m.add(line,m.row(),W,48);
        m.inset(link,14,0);link.setGravity(Gravity.CENTER);
        TextView title=m.add(link,m.one(caption,18,800,MARK),W,F);
        title.setMaxWidth(dp(Math.max(120,page-68)));
        title.setAutoSizeTextTypeUniformWithConfiguration(12,18,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(link,6);m.add(link,new LinkArrow(m),18,18);
        m.hit(link,"site:release",caption);
        m.spacer(m.body,4);
    }
    private static final class LinkArrow extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow=new Path();
        LinkArrow(Context context){
            super(context);
            p.setColor(MARK);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.2f);
            arrow.moveTo(3,15);arrow.lineTo(15,3);arrow.moveTo(4,3);arrow.lineTo(15,3);arrow.lineTo(15,14);
        }
        @Override protected void onDraw(Canvas c){
            c.save();c.scale(getWidth()/18f,getHeight()/18f);c.drawPath(arrow,p);c.restore();
        }
    }
    private void add(String version,String message,String scope,boolean newer,boolean top,boolean last){
        int span=m.contentWidth()-2*gutter,margin=span<330?28:39;
        LinearLayout shell=m.add(m.body,m.col(),F,W);m.inset(shell,gutter,0);
        boolean compact=span<330;
        float textSize=Math.max(top?20:18,Math.min(top?25:23,span/(top?14f:15f)));
        String suffix=ReleaseDigits.suffix(version);
        String display=suffix.isEmpty()?version:ReleaseDigits.titleNumber(version)+" "+suffix;
        TextView id=m.one(display,textSize,800,!top&&!light?0xffe4e3e7:PAPER);
        if(!suffix.isEmpty()){
            android.text.SpannableString styled=new android.text.SpannableString(display);
            int start=display.length()-suffix.length();
            styled.setSpan(new android.text.style.ForegroundColorSpan(RsUpdateHero.suffixColor()),start,display.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new android.text.style.StyleSpan(Typeface.ITALIC),start,display.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            id.setText(styled);
        }
        id.setLetterSpacing(0);
        boolean pc="pc".equals(scope),common="all".equals(scope);
        String caption=pc?"Только ПК":common?"Общее":"Только Android";
        int color=pc?(light?0xff184eab:0xff94bfff):common?(light?0xff785400:0xffffdf62):
            (light?0xff006f43:0xff66f3ae);
        int fill=pc?(light?0xffe1edff:0x2088b9ff):common?(light?0xfffff2bd:0x1affde52):
            (light?0xffd5f8e7:0x2459eba9);
        LinearLayout platform=m.row();m.inset(platform,compact?8:10,0);
        platform.setBackground(rounded(fill,dp(14)));
        int icon=compact?16:18,bh=compact?24:26;
        m.add(platform,new Art(m,pc?"release_pc":common?"devices":"android",color,icon),icon,F);m.spacer(platform,5);
        TextView label=m.add(platform,m.one(caption,compact?12:13,700,color),W,F);
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,
            Math.min(compact?15f:17f,label.getTextSize()/m.getResources().getDisplayMetrics().density));
        label.setGravity(Gravity.CENTER);
        platform.measure(View.MeasureSpec.makeMeasureSpec(dp(span-margin),View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dp(bh),View.MeasureSpec.EXACTLY));
        int preferred=(int)Math.ceil(android.text.Layout.getDesiredWidth(id.getText(),id.getPaint())+
            (suffix.isEmpty()?0:id.getTextSize()*.18f));
        boolean stack=dp(span-margin-43)<preferred+platform.getMeasuredWidth();
        int centre=stack?22:24;
        Axis group=new Axis(m,newer,top,Updates.version.equals(version),last,centre);
        m.add(shell,group,F,W);
        FrameLayout row=m.add(group,new FrameLayout(m),F,stack?73:48);
        int room=dp(span-margin-32)-(stack?0:platform.getMeasuredWidth()+dp(11));
        int width=Math.min(Math.max(1,room),preferred+dp(1));
        FrameLayout.LayoutParams slot=new FrameLayout.LayoutParams(width,dp(44),Gravity.LEFT|Gravity.TOP);
        slot.leftMargin=dp(margin);slot.topMargin=dp(centre-22);row.addView(id,slot);
        if(width<preferred||id.getLineHeight()>dp(44))id.setAutoSizeTextTypeUniformWithConfiguration(13,Math.round(textSize),1,TypedValue.COMPLEX_UNIT_DIP);
        FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(platform.getMeasuredWidth(),dp(bh),Gravity.LEFT|Gravity.TOP);
        badge.leftMargin=dp(margin)+(stack?0:width+dp(11));
        badge.topMargin=stack?dp(41):dp(centre)-dp(bh)/2;row.addView(platform,badge);
        Art arrow=m.layer(row,new Art(m,"up",light?0xff5c5c67:0xffececef,19),19,20,Gravity.LEFT|Gravity.TOP,span-23,centre-10);
        row.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x17a0a0a0),null,rounded(-1,dp(12))));
        LinearLayout lines=m.add(group,m.col(),F,W);
        lines.setPadding(dp(margin),0,0,dp(8));
        if(top)notes(lines,message,span);
        lines.setVisibility(top?View.VISIBLE:View.GONE);
        arrow.setRotation(top?0:180);
        row.setSelected(top);
        String details=newer?", доступна сборка "+Updates.next.code:
            Updates.version.equals(version)?", установлена сборка "+Updates.build():"";
        row.setContentDescription("Версия "+ReleaseDigits.label(version)+", "+caption+details);
        row.setOnClickListener(v->{
            // A feed can have 100 entries with 25 notes each. Only bind
            // the note views for releases the reader actually expands.
            if(lines.getChildCount()==0)notes(lines,message,span);
            group.toggle(row,lines,arrow,animate);
        });
    }
    private void notes(LinearLayout lines,String message,int span){
        float font=Math.max(14,Math.min(16,span/24f));
        for(String paragraph:message.split("\\s*•\\s*")){
            String value=paragraph.trim().replaceFirst("^(?:[-*#]+\\s*)+","").replace("**","");
            if(value.isEmpty()||value.startsWith("<!--"))continue;
            if(lines.getChildCount()>0)m.spacer(lines,4);
            LinearLayout point=m.add(lines,m.row(),F,W);point.setGravity(Gravity.TOP);
            m.add(point,m.one("•",font,800,PAPER),14,W);
            TextView content=m.add(point,m.txt(value,font,630,light?0xff26272e:0xfff0eff3),0,W,1);
            content.setLetterSpacing(-.012f);
        }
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
            base=light?0xffbfc0c8:0xff62626b;
            accent=newer?(light?0xff087e49:0xff64f5ac):(light?0xff976900:0xffffe600);
            marker=top||installed?accent:light?0xff7c7d88:0xff84848d;
            if(initial&&!tail)fade=new LinearGradient(0,0,0,1,
                new int[]{accent,base},new float[]{.08f,.96f},Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float x=dp(10),y=axisY,s=Math.max(1f,dp(2.3f)*.5f);
            p.setColor(base);
            if(!initial)c.drawRect(x-s,0,x+s,y,p);
            if(!tail){
                c.save();c.translate(0,y);c.scale(1,getHeight()-y);
                p.setShader(fade);c.drawRect(x-s,0,x+s,1,p);p.setShader(null);
                c.restore();
            }
            p.setColor(marker);c.drawCircle(x,y,dp(initial?15:11)*.5f,p);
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
        @Override protected void onDetachedFromWindow(){
            if(progress!=null&&progress.isStarted())progress.end();
            super.onDetachedFromWindow();
        }
    }
}
