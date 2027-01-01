package app.local.yandexmusicbld;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Layout adapter for the grouped, safe-area settings screens in mobile RS. */
final class RsPreferences {
    private final Main m;
    private LinearLayout group;
    private final int span,gutter,surface;
    private final boolean profile;
    private final String onPage;
    static boolean accepts(String page){
        switch(page){
            case "soundPrefs":case "filePrefs":case "tastePrefs":case "profile":case "profileLinks":case "settings":case "opt":case "storage":case "appearance":
            case "releaseSettings":case "releaseMore":case "journal":case "equalizer":case "playback":
            case "quality":case "about":case "transfers":case "navigation":return true;
            default:return false;
        }
    }
    RsPreferences(Main host){
        m=host;profile=m.page.equals("profile");
        showCredits="about".equals(m.page)&&m.prefPanel!=null&&m.prefPanel.showCredits;
        onPage=host.page;
        boolean same=m.prefPanel!=null&&onPage.equals(m.prefPanel.onPage);
        switches=same?m.prefPanel.switches:new HashMap<>();
        gutter=16+Math.max(0,(m.contentWidth()-680)/2);
        span=m.contentWidth()-gutter*2;
        surface=PANEL;
    }
    void reset(){group=null;}
    // Only the static settings rows travel back from a child page. The
    // account, avatar, live banner, header, navigation and player never do.
    // Wait until the outgoing transition relinquishes the row container.
    static final class Categories extends LinearLayout {
        final String page,palette;
        final int width,account;
        final Typeface medium,bold,heavy,display;
        String plan;
        TextView transfers;
        Categories(Main m,String plan){
            super(m);setOrientation(VERTICAL);
            this.plan=plan;page=m.page;palette=paletteKey();width=m.contentWidth();account=Net.epoch;
            medium=type(500);bold=type(650);heavy=type(730);display=type(810);
        }
        boolean inStack(Main m){
            return account==Net.epoch&&palette.equals(paletteKey())&&width==m.contentWidth()
                &&plan!=null&&(page.equals(m.page)||m.stack.contains(page));
        }
        boolean matches(Main m,String input){
            return page.equals(m.page)&&input.equals(plan)&&getParent()==null&&inStack(m)
                &&medium==type(500)&&bold==type(650)&&heavy==type(730)&&display==type(810);
        }
        @Override protected void onDetachedFromWindow(){
            super.onDetachedFromWindow();
            Main m=(Main)getContext();
            if(!m.active||!m.stack.contains(page))return;
            m.h.post(()->{
                // Removing a child during dispatchDetachedFromWindow can
                // invalidate its parent's iteration. This runs afterwards.
                if(!m.active||m.isDestroyed()||isAttachedToWindow()||!m.stack.contains(page)||!inStack(m))return;
                if(getParent() instanceof ViewGroup)((ViewGroup)getParent()).removeView(this);
                if(getParent()==null)m.idleCategories=this;
            });
        }
    }
    private Categories categories;
    boolean index(String plan){
        if(!profile&&!"settings".equals(onPage))return false;
        int br=plan.indexOf('\n');
        if(br<0||!(profile?plan.startsWith("identity\n"):plan.startsWith("head\t")))return false;
        m.render(plan.substring(0,br).split("\t",-1));
        Categories saved=m.idleCategories;
        m.idleCategories=null;
        if(saved!=null&&saved.matches(m,plan)){
            categories=m.add(m.body,saved,F,W);
            transferSummary=saved.transfers;
            return true;
        }
        categories=m.add(m.body,new Categories(m,plan),F,W);
        for(String line:plan.substring(br+1).split("\n"))if(!line.isEmpty())m.render(line.split("\t",-1));
        categories.transfers=transferSummary;
        return true;
    }
    private <T extends View>T block(T v,int height,int before,int after){
        m.add(categories==null?m.body:categories,v,F,height);
        ((LinearLayout.LayoutParams)v.getLayoutParams()).setMargins(dp(gutter),dp(before),dp(gutter),dp(after));return v;
    }
    private boolean afterFeature,showCredits;
    private LinearLayout card(){
        if(group==null){
            group=block(m.col(),W,afterFeature?4:0,0);afterFeature=false;
            group.setBackground(rounded(surface,dp(18)));
            group.setClipToOutline(true);
        }
        return group;
    }
    private void rule(LinearLayout row,int indent){
        // A divider belongs to the row. Giving it a layout slot, even
        // with a negative margin, changes the section offsets on Android.
        LayerDrawable rule=new LayerDrawable(new Drawable[]{new ColorDrawable(LINE)});
        rule.setLayerGravity(0,Gravity.TOP|Gravity.FILL_HORIZONTAL);
        rule.setLayerHeight(0,Math.max(1,dp(1)));
        rule.setLayerInset(0,dp(indent),0,dp(16),0);
        row.setBackground(rule);
    }
    void header(String[] spec){
        m.inset(m.header,4,0);
        if(!spec[2].isEmpty())m.add(m.header,m.icon(spec[2],spec[2],"Назад",PAPER,22),48,48);
        else m.spacer(m.header,48);
        TextView title=m.add(m.header,m.one(spec[1],Math.min(22,m.contentWidth()/16f),800,PAPER),0,F,1);
        title.setLetterSpacing(0);title.setGravity(Gravity.CENTER);
        title.setAutoSizeTextTypeUniformWithConfiguration(15,Math.min(22,Math.max(16,m.contentWidth()/16)),1,TypedValue.COMPLEX_UNIT_DIP);
        if("raise".equals(spec[3]))m.navigation.raise();
        else if("account".equals(spec[3]))m.add(m.header,m.icon("logout","account","Выйти из аккаунта",PAPER,23),48,48);
        else if(!spec[3].isEmpty())m.add(m.header,m.icon(spec[3],spec[3],"Настройки",PAPER,23),48,48);
        else m.spacer(m.header,48);
    }
    /** Measure both caches and the log with the same scale. The fractional
     * width is evaluated in onDraw, including the first frame after resize. */
    private static final class MeterBar extends View {
        private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int tint=MARK,track=(PAPER&0xffffff)|0x17000000;
        private float fraction;
        MeterBar(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void amount(double value){fraction=(float)Math.max(0,Math.min(1,value));invalidate();}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),r=h*.5f;
            brush.setColor(track);c.drawRoundRect(0,0,w,h,r,r,brush);
            if(fraction>0){brush.setColor(tint);c.drawRoundRect(0,0,w*fraction,h,r,r,brush);}
        }
    }
    private final class Meter {
        final TextView amount,ratio;
        final MeterBar progress;
        Meter(){
            FrameLayout box=m.add(card(),new FrameLayout(m),F,62);
            amount=m.layer(box,m.one("",16,600,PAPER),Math.max(30,span-90),22,Gravity.LEFT|Gravity.TOP,16,6);
            ratio=m.layer(box,m.one("",15,700,MARK),54,22,Gravity.LEFT|Gravity.TOP,span-70,6);
            ratio.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
            progress=m.layer(box,new MeterBar(m),Math.max(1,span-32),8,Gravity.LEFT|Gravity.TOP,16,38);
        }
        void bind(String description,long bytes,int limit){
            double value=Math.min(1,Math.max(0,bytes)/(Math.max(1,limit)*1000000.));
            amount.setText(description);ratio.setText(Math.round(value*100)+"%");
            progress.amount(value);
        }
    }
    private int logTicket;
    private Meter logMeter;
    private TextView logData,crashDetail;
    private LinearLayout crashBox;
    void journal(){
        m.spacer(m.body,12);
        crashBox=block(m.col(),W,0,12);
        crashBox.setBackground(rounded(surface,dp(18)));
        crashBox.setPadding(dp(16),dp(14),dp(16),dp(14));
        m.add(crashBox,m.txt("Последний сбой",18,800,MARK),F,W);
        m.spacer(crashBox,6);
        crashDetail=m.add(crashBox,m.txt("",14,550,STRONG),F,W);
        crashDetail.setLineSpacing(dp(2),1);
        crashDetail.setTextIsSelectable(true);
        crashDetail.setTag("rs-journal-crash");
        bindCrash();
        item("toggle:diagnostics","Записывать события","Задержки плеера, сеть, экраны, загрузки и ошибки","queue");
        logMeter=new Meter();logMeter.amount.setText("Лимит 100 МБ");
        reset();
        TextView help=block(m.txt("В TXT сохраняется весь журнал с устройства и сводка задержек. Фильтры действуют только на экране. Токены, названия треков и поисковые запросы не записываются.",14,500,DIM),W,12,12);
        help.setLineSpacing(dp(1),1);
        LinearLayout actions=block(m.col(),W,0,8);
        journalFiles(actions,false);
        block(new ReportPanel(m),W,0,12);
        section("Последние события");
        block(m.txt("На экране до 100 записей · МСК",14,500,DIM),W,0,12);
        LinearLayout filters=block(m.row(),52,0,12);
        LinearLayout reload=block(m.row(),52,0,12);
        logData=block(m.txt("Читаем журнал…",14,500,STRONG),W,0,12);
        logData.setTextIsSelectable(true);
        logData.setLineSpacing(dp(5),1);
        logData.setFontFeatureSettings("tnum");
        logData.setTag("rs-journal-preview");
        journalButtons(filters,reload);
    }
    private void bindCrash(){
        String row=Journal.latest();
        String description=LogEvent.describe(row);
        crashBox.setVisibility(description.isEmpty()?View.GONE:View.VISIBLE);
        if(!description.contentEquals(crashDetail.getText()))crashDetail.setText(description);
    }
    private void journalRead(){
        int request=++logTicket;
        Journal.preview(m.issuesOnly,m.timingsOnly,m.audioOnly,true,(size,rows)->{
            if(request==logTicket)bindLog(size,rows);
        });
    }
    void bindLog(long size,String rows){
        if(logData==null||m.isDestroyed()||logData.getParent()!=m.body||m.prefPanel!=this)return;
        logTicket++;
        String units=size<1_000_000L?(size==0?"0":Long.toString(Math.max(1,size/1000)))+" КБ":m.mb(size);
        logMeter.bind(units+" из 100 МБ",size,100);
        bindCrash();
        if(!rows.contentEquals(logData.getText()))logData.setText(logRows(rows));
    }
    // A single, selectable view keeps the history cheap to scroll. Separate
    // timestamps visually and line up wrapped descriptions with their first line.
    private CharSequence logRows(String rows){
        if(rows.length()<12||rows.charAt(2)!=':'||rows.charAt(5)!=':')return rows;
        android.text.SpannableString text=new android.text.SpannableString(rows);
        int start=0;
        while(start<rows.length()){
            int end=rows.indexOf('\n',start);
            if(end<0)end=rows.length();
            if(end-start>11&&rows.charAt(start+2)==':'&&rows.charAt(start+5)==':'){
                text.setSpan(new android.text.style.ForegroundColorSpan(DIM),start,start+8,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                int indent=(int)Math.ceil(logData.getPaint().measureText(rows,start,start+11));
                // On an extremely narrow or large-font display let the wrapped
                // text use the whole row instead of a one-word column.
                if(indent*2<dp(span))text.setSpan(new android.text.style.LeadingMarginSpan.Standard(0,indent),
                    start,Math.min(end+1,rows.length()),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if(rows.startsWith(" мс",end-3)){
                    int n=end-3;
                    while(n>start+11&&Character.isDigit(rows.charAt(n-1)))n--;
                    if(n<end-3)text.setSpan(new android.text.style.ForegroundColorSpan(MARK),n,end,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            start=end+1;
        }
        return text;
    }
    private void journalButtons(LinearLayout filters,LinearLayout reload){
        filters.removeAllViews();reload.removeAllViews();
        TextView audio=journalButton(reload,"Звук",m.audioOnly,()->{
            m.audioOnly=!m.audioOnly;m.timingsOnly=m.issuesOnly=false;
            journalButtons(filters,reload);
        });
        audio.setSelected(m.audioOnly);
        ((LinearLayout.LayoutParams)audio.getLayoutParams()).weight=.7f;
        journalButton(reload,"Обновить список",false,this::journalRead);
        // Keep the text at one optical size. A longer label gets a wider
        // target instead of a different font size in each segment.
        TextView[] buttons=new TextView[3];
        float[] weight=span<248?new float[]{.63f,1.03f,1.34f}:new float[]{1.19f,.8f,1.01f};
        float common=dp(16);
        for(int i=0;i<3;i++){
            boolean problems=i==2,timings=i==1;
            boolean selected=!m.audioOnly&&problems==m.issuesOnly&&m.timingsOnly==timings;
            TextView option=journalButton(filters,problems?"Проблемы":timings?"Замеры":"Все события",selected,()->{
                if(!selected){m.audioOnly=false;m.issuesOnly=problems;m.timingsOnly=timings;journalButtons(filters,reload);}
            });
            option.setSelected(selected);
            if(span<248&&i==0)option.setText("Все");
            int pad=dp(span<248?3:6);
            option.setPadding(pad,0,pad,0);
            ((LinearLayout.LayoutParams)option.getLayoutParams()).weight=weight[i];
            option.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            float room=dp(span-16)*weight[i]/3f-2*pad-dp(2);
            common=Math.min(common,room*option.getTextSize()/option.getPaint().measureText(option.getText().toString()));
            buttons[i]=option;
        }
        for(TextView v:buttons)v.setTextSize(TypedValue.COMPLEX_UNIT_PX,Math.max(dp(10),common));
        journalRead();
    }
    private void journalFiles(LinearLayout actions,boolean confirm){
        actions.removeAllViews();
        if(confirm){
            TextView prompt=m.add(actions,m.txt("Удалить все записи с устройства?",15,650,PAPER),F,W);
            prompt.setMinHeight(dp(36));
            prompt.setPadding(0,0,0,dp(6));
        }
        LinearLayout buttons=m.add(actions,m.row(),F,52);
        if(!confirm){
            journalButton(buttons,"Сохранить TXT",true,()->m.act("export"));
            journalButton(buttons,"Очистить",false,()->journalFiles(actions,true));
        }else{
            journalButton(buttons,"Отмена",false,()->journalFiles(actions,false));
            journalButton(buttons,"Удалить",true,()->{
                journalFiles(actions,false);
                ReportPanel.forget();
                Journal.clear(ok->{
                    if(!m.isDestroyed()){
                        m.toast(ok?"Журнал очищен":"Не все события удалось удалить");
                        if(m.page.equals("journal"))m.changed();
                    }
                });
            });
        }
    }
    private TextView journalButton(LinearLayout row,String label,boolean primary,Runnable click){
        if(row.getChildCount()>0)m.spacer(row,8);
        TextView v=m.add(row,m.one(label,16,760,primary?ON_ACCENT:PAPER),0,F,1);
        v.setGravity(Gravity.CENTER);
        v.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,TypedValue.COMPLEX_UNIT_DIP);
        v.setPadding(dp(10),0,dp(10),0);
        v.setBackground(rounded(primary?ACCENT:surface,dp(26)));
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x23000000),null,rounded(-1,dp(26))));
        v.setContentDescription(label);v.setOnClickListener(ignored->click.run());
        return v;
    }
    void source(){
        m.refreshSignal=new RsQuality(m,block(m.col(),W,12,8),null)::refresh;
    }
    void identity(){
        boolean wide=m.contentWidth()>=456&&m.viewport(true)<=464;
        int height=wide?Math.min(184,Math.max(136,m.viewport(true)-m.pageInset()-86)):222;
        FrameLayout surface=m.add(m.body,new FrameLayout(m),F,height);
        int top=m.root.getPaddingTop();
        surface.getLayoutParams().height+=top;
        ProfileBanner.bind(m,surface,top,wide);
    }
    void brand(){
        FrameLayout hero=block(new RsLibrary.Rounded(m),120,8,0);
        hero.setBackground(rounded(light?PANEL:BANNER,dp(18)));hero.setClipToOutline(true);
        int size=span<286?62:80;
        ImageView logo=m.layer(hero,new ImageView(m),size,size,Gravity.CENTER_VERTICAL,span-size-22,0);
        logo.setImageResource(R.drawable.bld_sun);
        LinearLayout info=m.layer(hero,m.col(),span-size-50,F,0,20,0);
        info.setGravity(Gravity.CENTER_VERTICAL);
        TextView word=m.add(info,m.one("Музыка BLD",30,800,light?PAPER:ACCENT),F,40);
        word.setAutoSizeTextTypeUniformWithConfiguration(16,30,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(info,4);
        TextView version=m.add(info,m.one("Версия "+ReleaseDigits.label(Updates.version),16,500,PAPER),F,23);
        version.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,TypedValue.COMPLEX_UNIT_DIP);
        m.hit(hero,"updates","Обновления, версия "+ReleaseDigits.label(Updates.version));
    }
    void feature(String glyph,String text){
        LinearLayout row=block(m.row(),W,0,14);row.setGravity(Gravity.TOP);afterFeature=true;
        row.setPadding(dp(4),0,0,0);
        m.add(row,new Art(m,glyph,MARK,22),22,22);m.spacer(row,12);
        m.add(row,m.txt(text,15,400,PAPER),0,W,1).setLetterSpacing(0);
    }
    void profileHeading(String title,String links){
        LinearLayout row=block(m.row(),54,12,0);
        TextView caption=m.add(row,m.one(title,22,810,PAPER),0,F,1);
        caption.setGravity(Gravity.CENTER_VERTICAL);caption.setLetterSpacing(-.024f);
        if(android.os.Build.VERSION.SDK_INT>=28)caption.setAccessibilityHeading(true);
        TextView link=m.add(row,m.one(links,14,730,PAPER),W,44);
        m.inset(link,16,0);link.setGravity(Gravity.CENTER);
        link.setBackground(rounded(PANEL,dp(22)));m.hit(link,"profileLinks",links);
    }
    void section(String s){section(s,"");}
    void section(String s,String anchor){
        if(profile||"settings".equals(onPage)){
            TextView label=block(m.txt(s,15,730,DIM),W,11,8);
            label.setPadding(dp(6),0,0,0);
            if(android.os.Build.VERSION.SDK_INT>=28)label.setAccessibilityHeading(true);
            return;
        }
        TextView title=block(m.txt(s,19,700,PAPER),W,0,0);
        if(!anchor.isEmpty())title.setTag("section:"+anchor);
        title.setMinHeight(dp(48));title.setPadding(dp(4),dp(17),dp(4),dp(4));title.setGravity(Gravity.TOP);title.setLetterSpacing(0);
        if(android.os.Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
    }
    void text(String s){
        if("navigation".equals(onPage)){
            TextView detail=block(m.txt(s,14,400,DIM),W,10,0);
            detail.setLineSpacing(dp(1),1);return;
        }
        TextView hint=block(m.txt(s,14,500,DIM),W,5,11);
        hint.setLineSpacing(dp(2),1);
    }
    static void checked(View v,boolean yes){
        v.setSelected(yes);
        v.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View view,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName("android.widget.Switch");info.setCheckable(true);info.setChecked(yes);
            }
        });
    }
    private final Map<String,Boolean> switches;
    SwitchFace toggle(String key,boolean next){
        Boolean was=switches.put(key,next);
        return new SwitchFace(m,next,was!=null&&was!=next&&RsStrip.effects());
    }
    /** Keep a pressed row, its accessibility focus and the running scroll
     * in place. Settings that change the layout still use the full Blood
     * policy so dependent rows and their descriptions stay in sync. */
    boolean toggleChanged(String key){
        if(m.prefPanel!=this||!onPage.equals(m.page))return false;
        switch(key){
            case "transitions":case "motion":case "savePrefetch":
            case "addToEnd":case "autowave":case "resume":case "plainLyrics":
            case "private":case "wifi":case "saveLikes":case "fullUpdate":
            case "seamless":case "updateWifi":break;
            default:return false;
        }
        String id="toggle:"+key;
        View item=m.body.findViewWithTag("jump:"+id);
        if(!(item instanceof LinearLayout))return false;
        LinearLayout row=(LinearLayout)item;
        View last=row.getChildAt(row.getChildCount()-1);
        if(!(last instanceof SwitchFace))return false;
        boolean enabled=on(key);
        if(key.equals("motion")&&m.strip!=null)m.strip.animationPolicy();
        switches.put(id,enabled);
        checked(row,enabled);
        TextView state=row.findViewWithTag("switch-value");
        if(state!=null)state.setText(enabled?"Включено":"Выключено");
        ((SwitchFace)last).change(enabled);
        return true;
    }
    static final class SwitchFace extends View{
        private boolean yes;
        final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int active,off;
        private float fraction;
        private boolean play;
        private android.animation.ValueAnimator movement;
        SwitchFace(Context c,boolean enabled){this(c,enabled,false);}
        SwitchFace(Context c,boolean enabled,boolean animate){
            super(c);yes=enabled;active=ACCENT;off=Main.mix(PANEL,PAPER,light?.5f:.22f);
            play=animate;fraction=yes!=play?1f:0f;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            if(play)change(yes);
        }
        void change(boolean enabled){
            yes=enabled;play=false;
            if(movement!=null){movement.cancel();movement=null;}
            float target=yes?1f:0f;
            if(!RsStrip.effects()||!isAttachedToWindow()||fraction==target){
                fraction=target;invalidate();return;
            }
            movement=android.animation.ValueAnimator.ofFloat(fraction,target);
            movement.setDuration(Math.round(112+93*Math.abs(target-fraction)));movement.setInterpolator(RsStrip.EASE);
            movement.addUpdateListener(v->{fraction=(Float)v.getAnimatedValue();invalidate();});
            movement.start();
        }
        @Override protected void onDetachedFromWindow(){
            if(movement!=null){movement.cancel();movement=null;fraction=yes?1f:0f;}
            super.onDetachedFromWindow();
        }
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),r=h*.5f;
            brush.setColor(Main.mix(off,active,fraction));
            c.drawRoundRect(0,0,w,h,r,r,brush);
            brush.setColor(Main.mix(WHITE,0xff171717,fraction));c.drawCircle(r+(w-h)*fraction,r,r-dp(3),brush);
        }
    }
    void navigation(String[] option){
        boolean included="1".equals(option[4]);
        String id=option[1],label=option[2];
        LinearLayout list=card();
        LinearLayout row=m.add(list,m.row(),F,W);row.setMinimumHeight(dp(56));m.inset(row,16,12);
        m.add(row,new Art(m,Navigation.glyph(option[1],option[3]),included?MARK:DIM,24),24,24);m.spacer(row,12);
        m.add(row,m.txt(label,16,560,PAPER),0,W,1);m.spacer(row,12);
        m.add(row,toggle("section:"+id,included),48,28);
        m.hit(row,"",label);checked(row,included);row.setOnClickListener(v->m.navigation.edit(id,"toggle"));
        // Keep fine-grained reordering available on a hold without inserting
        // small arrow targets into every switch row.
        boolean up="1".equals(option[5]),down="1".equals(option[6]);
        if(included&&(up||down))row.setOnLongClickListener(v->{
            ArrayList<String> names=new ArrayList<>(),actions=new ArrayList<>();
            if(up){names.add("Переместить выше");actions.add("up");}
            if(down){names.add("Переместить ниже");actions.add("down");}
            new RsPrompt(m).setTitle(label).setItems(names.toArray(new String[0]),(d,i)->m.navigation.edit(id,actions.get(i))).show();
            return true;
        });
    }
    void action(String id,String caption){
        TextView link=block(m.txt(caption,16,760,MARK),W,8,2);
        link.setPadding(dp(12),dp(10),dp(12),dp(10));link.setMinHeight(dp(52));link.setGravity(Gravity.CENTER);
        m.hit(link,id,caption);
    }
    void files(){
        LinearLayout row=block(m.row(),52,0,0);
        journalButton(row,"Открыть патч",false,()->m.act("manualPatch"));
        journalButton(row,"Открыть APK",false,()->m.act("manualApk"));
    }
    private TextView transferSummary;
    boolean syncTransfers(){
        if(transferSummary==null||!onPage.equals(m.page))return false;
        // Ask Blood for the same row as on initial bind. Only its inputs
        // are needed here. Avoid querying display modes or replacing the
        // profile banner while a download is waiting for the network.
        String plan=call("ui","page",onPage,"saveLabel",call("saveLabel","quality",get("downloadQuality")),
            "left",Transfers.left(),"errors",Transfers.errors(),"total",Transfers.total());
        for(String row:plan.split("\n")){
            if(!row.startsWith("item\tfilePrefs\t"))continue;
            String[] fields=row.split("\t",-1);
            if(fields.length<4||fields[3].isEmpty())return false;
            if(!fields[3].contentEquals(transferSummary.getText())){
                transferSummary.setText(fields[3]);
                if(categories!=null)categories.plan=null;
            }
            return true;
        }
        return false;
    }
    private void category(String id,String name,String value,String symbol){
        LinearLayout list=card();
        LinearLayout line=m.add(list,m.row(),F,W);
        if(list.getChildCount()>1)rule(line,54);
        line.setMinimumHeight(dp(60));m.inset(line,16,9);
        m.hit(line,id,name);line.setTag("jump:"+id);
        int ink=light?0xff414146:0xffdbdbdf;
        m.add(line,new Art(m,symbol,ink,23),24,32);
        m.spacer(line,14);
        boolean below=!value.isEmpty()&&(span<330||id.endsWith("Prefs")||value.length()>12
            ||m.getResources().getConfiguration().fontScale>1.08f);
        LinearLayout labels=m.add(line,m.col(),0,W,1);
        m.add(labels,m.txt(name,16,650,PAPER),F,W);
        if(below){
            m.spacer(labels,2);
            TextView detail=m.add(labels,m.txt(value,13,500,DIM),F,W);
            if(id.equals("filePrefs"))transferSummary=detail;
        }
        else if(!value.isEmpty()){
            m.spacer(line,5);m.add(line,m.one(value,14,550,DIM),W,W);
        }
        m.spacer(line,6);m.add(line,new Art(m,"chevron",DIM,18),18,26);
    }
    void item(String id,String title,String desc,String symbol){
        if(profile||onPage.equals("settings")){category(id,title,desc,symbol);return;}
        if("quality".equals(onPage)&&"downloadQuality".equals(id)){
            TextView button=journalButton(block(m.row(),52,4,0),title,false,()->m.act(id));
            button.setTag("jump:"+id);
            if(!desc.isEmpty())button.setContentDescription(title+". "+desc);
            return;
        }
        boolean url=id.startsWith("site:"),hasIcon=url&&!onPage.equals("about")&&!onPage.equals("settings");
        boolean option=id.startsWith("theme:")||id.startsWith("quality:");
        boolean toggle=id.startsWith("toggle:")||id.equals("fadeSwitch")||id.equals("artStorage");
        boolean danger=id.equals("clearAudio")||id.equals("cancelDownload")||id.equals("clearLog");
        LinearLayout list=card();
        LinearLayout row=m.add(list,m.row(),F,W);
        if(list.getChildCount()>1)rule(row,hasIcon?52:16);
        row.setMinimumHeight(dp(56));m.inset(row,16,12);
        m.hit(row,id,title);row.setTag("jump:"+id);
        if(hasIcon){
            m.add(row,new Art(m,"settings".equals(symbol)?"eqsmall":symbol,DIM,22),24,30);
            m.spacer(row,12);
        }
        LinearLayout text=m.add(row,m.col(),0,W,1);
        TextView caption=m.add(text,m.txt(title,16,560,danger?DANGER:PAPER),F,W);caption.setMinHeight(dp(19));
        if(!desc.isEmpty()){
            // Android rounds both baselines outward. At the stock font size a
            // two-line row is 63 dp, with each wrapped line adding 16 dp.
            // Keep the 3 dp gap at larger accessibility scales.
            int spacing=m.getResources().getConfiguration().fontScale>1.05f?3:2;
            m.spacer(text,spacing);
            TextView detail=m.add(text,m.txt(desc,14,400,DIM),F,W);
            detail.setLineSpacing(dp(1),1);detail.setMinHeight(dp(17));
            if(toggle&&("Включено".equals(desc)||"Выключено".equals(desc)))detail.setTag("switch-value");
            if(id.equals("eqPick"))detail.setTag("tone-preset");
            if(id.equals("artStorage")||id.equals("storage"))artLabel=detail;
            if(id.equals("downloads"))downloadLabel=detail;
            if(id.equals("timer")){
                timerLabel=detail;timerRow=row;
                row.setContentDescription(title+". "+desc);
            }
            if(id.equals("forgetDownloads")){
                int epoch=Net.epoch,left=Transfers.left(),errors=Transfers.errors();
                row.setOnClickListener(v->{
                    if(!m.active||!v.isAttachedToWindow()||epoch!=Net.epoch||Transfers.self!=null||
                        left!=Transfers.left()||errors!=Transfers.errors())return;
                    if(v.isSelected()){v.setEnabled(false);m.act("cancelDownload");return;}
                    v.setSelected(true);
                    caption.setText("Убрать все задания?");
                    detail.setText("Нажми ещё раз для подтверждения");
                    v.setContentDescription(caption.getText()+". "+detail.getText());
                });
            }
        }
        if(id.equals("downloadInfo")||id.equals("stillWave")){
            row.setOnClickListener(null);row.setClickable(false);row.setForeground(null);
            row.setContentDescription(title+". "+desc);
            return;
        }
        if(toggle||id.equals("downloadQuality")||url||option)m.spacer(row,toggle?12:id.equals("downloadQuality")?10:6);
        if(toggle){
            boolean yes=id.equals("fadeSwitch")?number("fade",0)>0:id.equals("artStorage")?artBudget()>0:on(id.substring(7));
            checked(row,yes);
            m.add(row,toggle(id,yes),48,28);
            if(id.equals("fadeSwitch"))row.setOnLongClickListener(v->{m.act("fadeTime");return true;});
        }else if(option){
            boolean active=id.startsWith("theme:")?selectedTheme().equals(id.substring(6)):get("quality").equals(id.substring(8));
            row.setSelected(active);row.setContentDescription(title+(desc.isEmpty()?"":". "+desc)+(active?". Выбрано":""));
            if(active)m.add(row,new Art(m,"check",MARK,21),24,32);
            else m.spacer(row,24);
        }else if(url)m.add(row,new Art(m,"external",DIM,24),24,32);
        else m.add(row,new Art(m,"chevron",DIM,24),24,32).setTranslationX(dp(6));
        if(id.equals("licenses")&&onPage.equals("about")){
            TextView detail=m.add(list,m.txt("Авторы и история изменений указаны в README. Интерфейс и плеер работают на Blood и Android. Нажми, чтобы открыть тексты лицензий.",15,400,DIM),F,W);
            detail.setPadding(dp(16),0,dp(16),dp(16));detail.setLetterSpacing(0);
            m.hit(detail,"licenses","Открыть тексты лицензий");
            detail.setVisibility(showCredits?View.VISIBLE:View.GONE);
            row.setSelected(showCredits);
            row.setOnClickListener(v->{
                showCredits=!showCredits;v.setSelected(showCredits);
                detail.setVisibility(showCredits?View.VISIBLE:View.GONE);
            });
            row.setOnLongClickListener(v->{m.act("licenses");return true;});
        }
    }
    static String selectedTheme(){
        return on("amoled")?"amoled":get("theme").isEmpty()?"dark":get("theme");
    }
    void themes(){
        LinearLayout grid=block(m.col(),152,0,0);
        String[] ids={"system","light","dark","amoled"};
        String[] titles={"Системная","Светлая","Тёмная","AMOLED"};
        String current=selectedTheme();
        for(int y=0;y<2;y++){
            if(y!=0)m.spacer(grid,8);
            LinearLayout row=m.add(grid,m.row(),F,72);
            for(int x=0;x<2;x++){
                int i=y*2+x;
                if(x!=0)m.spacer(row,8);
                boolean chosen=current.equals(ids[i]);
                FrameLayout slot=m.add(row,new FrameLayout(m),0,F,1);
                GradientDrawable bg=rounded(chosen?SELECTED:surface,dp(16));
                bg.setStroke(Math.max(1,dp(chosen?2:1)),chosen?ACCENT:LINE);
                slot.setBackground(bg);
                FrameLayout sample=m.layer(slot,new FrameLayout(m),29,48,Gravity.CENTER_VERTICAL,12,0);
                GradientDrawable edge=rounded(i==3?Color.BLACK:i==1?Color.WHITE:0xff282831,dp(6));
                edge.setStroke(Math.max(1,dp(1)),0xff88888e);
                sample.setBackground(edge);sample.setClipToOutline(true);
                if(i==0)m.layer(sample,new View(m),14,F,0,0,0).setBackgroundColor(Color.WHITE);
                Art play=m.layer(sample,new Art(m,"play",0xff101013,8),18,18,Gravity.CENTER_HORIZONTAL,0,7);
                play.setBackground(rounded(ACCENT,dp(9)));
                for(int line=0;line<2;line++)
                    m.layer(sample,new View(m),line==0?19:13,2,0,5,31+line*6).setBackground(rounded(0xff8c8c99,dp(1)));
                float size=Math.max(12f,Math.min(16f,(span-8)/21f));
                TextView title=m.layer(slot,m.one(titles[i],size,chosen?700:500,PAPER),F,F,0,49,0);
                title.setPadding(0,0,dp(6),0);title.setLetterSpacing(0);
                if(chosen){
                    Art check=m.layer(slot,new Art(m,"check",0xff121214,12),16,16,Gravity.RIGHT,0,6);
                    ((FrameLayout.LayoutParams)check.getLayoutParams()).rightMargin=dp(6);
                    check.setBackground(rounded(ACCENT,dp(8)));
                }
                m.hit(slot,"theme:"+ids[i],titles[i]+" тема"+(chosen?", выбрана":""));
                slot.setSelected(chosen);
            }
        }
    }
    static int artBudget(){return number("budget",128);}
    static int refresh(Main m){
        android.view.Display display=m.getWindowManager().getDefaultDisplay();
        float value=display.getRefreshRate();
        android.view.Display.Mode mode=display.getMode();
        for(android.view.Display.Mode possible:display.getSupportedModes()){
            if(possible.getPhysicalHeight()==mode.getPhysicalHeight()&&possible.getPhysicalWidth()==mode.getPhysicalWidth())
                value=Math.max(value,possible.getRefreshRate());
        }
        return Math.max(15,Math.min(360,Math.round(value)));
    }
    void limit(){
        m.spacer(m.body,12);LinearLayout panel=card();
        boolean enabled=on("limit");
        int max=refresh(m);
        int target=RateControl.effective(number("fps",30),max);
        LinearLayout head=m.add(panel,m.row(),F,74);m.inset(head,span<310?14:20,0);
        m.hit(head,"toggle:limit","Лимит FPS");checked(head,enabled);
        Art check=m.add(head,new Art(m,enabled?"check":"",ON_ACCENT,15),22,22);
        check.setBackground(panel(enabled?ACCENT:surface,7,enabled?ACCENT:DIM));
        m.spacer(head,11);
        LinearLayout labels=m.add(head,m.col(),0,W,1);
        m.add(labels,m.one("Лимит FPS",16,780,PAPER),F,24);
        m.add(labels,m.one("Экран до "+max+" Гц",13,650,DIM),F,21);
        TextView value=m.add(head,m.one(enabled?target+" FPS":"Авто",18,800,enabled?MARK:DIM),W,34);
        m.add(panel,new RateControl(m,value,max,target,span<310?14:20,enabled),F,76);
    }
    static void setCoverLimit(Main host,int value){
        if(value>0)put("lastArtLimit",""+value);
        put("budget",""+value);
        Main.worker.execute(()->{Artwork.reduce();Offline.refresh();});
        if(value<=0||host.prefPanel==null||host.prefPanel.artMeter==null||!host.prefPanel.refreshSizes())
            host.changed();
    }
    /** The row, its accessibility focus and the pressed ripple survive a
     * second tap. Reversals start at the actual on-screen fill. */
    private static final class Choice {
        final TextView label;
        final GradientDrawable tile;
        final String description;
        final int off=(PAPER&0xffffff)|0x17000000,ink=PAPER,active=ACCENT;
        float amount;
        android.animation.ValueAnimator movement;
        Choice(TextView text,String description,boolean chosen){
            label=text;this.description=description;
            tile=rounded(off,dp(12));text.setBackground(tile);
            text.setForeground(new RippleDrawable(ColorStateList.valueOf(0x24ffcf00),null,rounded(-1,dp(12))));
            select(chosen,false);
        }
        void draw(float t){
            amount=t;
            int opacity=Math.round(Color.alpha(off)+(Color.alpha(active)-Color.alpha(off))*t);
            tile.setColor((opacity<<24)|(Main.mix(off,active,t)&0xffffff));
            label.setTextColor(Main.mix(ink,0xff161619,t));
        }
        void select(boolean chosen,boolean animate){
            if(animate&&label.isSelected()==chosen)return;
            label.setSelected(chosen);
            label.setContentDescription(description+(chosen?", выбрано":""));
            if(movement!=null){movement.cancel();movement=null;}
            float target=chosen?1:0;
            if(!animate||!RsStrip.effects()||amount==target){draw(target);return;}
            movement=android.animation.ValueAnimator.ofFloat(amount,target);
            movement.setDuration(170);movement.setInterpolator(RsMotion.MOVE);
            movement.addUpdateListener(v->draw((Float)v.getAnimatedValue()));
            movement.start();
        }
    }
    private void choices(String id,int[] values,int selected,java.util.function.IntConsumer listener){
        LinearLayout row=m.add(card(),m.row(),F,48);m.inset(row,8,0);
        boolean time=id.equals("fade");
        Choice[] options=new Choice[values.length];
        int max=Math.max(10,Math.min(15,(span-12-4*values.length)*10/(32*values.length)));
        for(int i=0;i<values.length;i++){
            if(i!=0)m.spacer(row,4);
            int value=values[i];
            String label=time?value+" с":value>=1024?value/1024+" ГБ":Integer.toString(value);
            TextView control=m.add(row,m.one(label,15,600,PAPER),0,F,1);
            control.setTag("choice:"+id+":"+value);
            control.setGravity(Gravity.CENTER);control.setLetterSpacing(0);
            control.setAutoSizeTextTypeUniformWithConfiguration(9,max,1,TypedValue.COMPLEX_UNIT_DIP);
            Choice choice=options[i]=new Choice(control,label+(!time&&value<1024?" МБ":""),selected==value);
            control.setOnClickListener(v->{
                if(!v.isAttachedToWindow()||m.prefPanel!=this||v.isSelected())return;
                for(Choice option:options)option.select(option==choice,true);
                listener.accept(value);
            });
        }
    }
    void fadeChoices(){
        int time=number("fade",0);
        if(time<=0)return;
        choices("fade",new int[]{2,4,6,8,10},time,value->{
            put("fade",""+value);put("priorFade",""+value);
            if(Playback.self!=null)Playback.self.option("fade");
        });
        m.spacer(card(),10);
    }
    private TextView streamLabel,artLabel,downloadLabel,timerLabel;
    private View timerRow;
    static String timerText(){
        if(Playback.sleepEnd)return "До конца трека";
        long left=Playback.sleepAt-android.os.SystemClock.elapsedRealtime();
        return left<=0?"Выключен":((left+59999)/60000)+" мин";
    }
    void syncTimer(){
        if(timerLabel==null)return;
        String text=timerText();
        if(text.contentEquals(timerLabel.getText()))return;
        timerLabel.setText(text);
        timerRow.setContentDescription(NowPlaying.TIMER_LABEL+". "+text);
    }
    private Meter artMeter,streamMeter;
    private boolean hasArt,hasStreams;
    private static String musicLimit(int value){
        return "Лимит кэша · "+(value>=1024?value/1024+" ГБ":value+" МБ");
    }
    boolean refreshSizes(){
        int art=artBudget();
        if("opt".equals(onPage)){
            if(artLabel==null)return false;
            if(art>0)artLabel.setText(m.mb(Offline.art())+" из "+art+" МБ");
            return true;
        }
        if(!"storage".equals(onPage))return false;
        // A newly available Clear action is a structural change.
        if(hasStreams!=(Offline.stream()>0)||hasArt!=(Offline.art()>0))return false;
        if(artMeter!=null)artMeter.bind(m.mb(Offline.art()),Offline.art(),art);
        if(artLabel!=null&&art>0)artLabel.setText("Лимит "+art+" МБ");
        if(downloadLabel!=null)downloadLabel.setText(m.mb(Offline.audio()));
        if(streamMeter!=null){
            int limit=number("audioMB",256);
            streamMeter.bind(m.mb(Offline.stream()),Offline.stream(),limit);
            streamLabel.setText(musicLimit(limit));
        }
        return true;
    }
    void cache(String type){
        boolean art=type.equals("art");
        int limit=art?artBudget():number("audioMB",256);
        long bytes=art?Offline.art():Offline.stream();
        if(art)hasArt=bytes>0;else hasStreams=bytes>0;
        if(art||on("musicCache")){
            Meter meter=new Meter();
            if(art)artMeter=meter;else streamMeter=meter;
            meter.bind(m.mb(bytes),bytes,limit);
            int[] limits=art?new int[]{64,128,256,512}:new int[]{128,256,512,1024,2048};
            choices(art?"art":"stream",limits,limit,target->{
                if(art)setCoverLimit(m,target);
                else{put("audioMB",""+target);StreamCache.trim();if(!refreshSizes())m.changed();}
            });
            if(art)m.spacer(card(),10);
            else{
                LinearLayout note=m.add(card(),m.col(),F,W);m.inset(note,16,12);
                streamLabel=m.add(note,m.txt(musicLimit(limit),16,500,PAPER),F,W);
                m.spacer(note,3);
                TextView hint=m.add(note,m.txt("Записи удалятся через 7 дней без прослушивания или раньше, если нужно место.",14,500,DIM),F,W);
                hint.setLineSpacing(dp(1),1);
            }
        }
        reset();
        if(bytes>0)action(art?"clearArt":"clearStream",art?"Очистить кэш обложек":"Очистить кэш музыки");
    }
}
