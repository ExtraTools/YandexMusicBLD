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
    static boolean accepts(String page){
        switch(page){
            case "profile":case "settings":case "opt":case "storage":case "appearance":
            case "releaseSettings":case "journal":case "equalizer":case "playback":
            case "quality":case "about":case "transfers":case "navigation":return true;
            default:return false;
        }
    }
    RsPreferences(Main host){
        m=host;profile=m.page.equals("profile");
        gutter=16+Math.max(0,(m.contentWidth()-600)/2);
        span=m.contentWidth()-gutter*2;
        surface=m.page.equals("settings")||m.page.equals("storage")||m.page.equals("journal")?
            (light?0xffffffff:on("amoled")?0xff101014:0xff0d0d10):PANEL;
    }
    void reset(){group=null;}
    private <T extends View>T block(T v,int height,int before,int after){
        m.add(m.body,v,F,height);
        ((LinearLayout.LayoutParams)v.getLayoutParams()).setMargins(dp(gutter),dp(before),dp(gutter),dp(after));return v;
    }
    private LinearLayout card(){
        if(group==null){
            group=block(m.col(),W,0,0);
            group.setBackground(rounded(surface,dp(18)));
            group.setClipToOutline(true);
        }
        return group;
    }
    private void rule(LinearLayout panel,int indent){
        View line=m.add(panel,new View(m),F,1);line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)line.getLayoutParams();
        lp.height=Math.max(1,dp(.65f));lp.setMargins(dp(indent),0,dp(16),0);
    }
    void header(String[] spec){
        m.inset(m.header,4,0);
        if(!spec[2].isEmpty())m.add(m.header,m.icon(spec[2],spec[2],"Назад",PAPER,22),46,46);
        else m.spacer(m.header,46);
        TextView title=m.add(m.header,m.one(spec[1],24,800,PAPER),0,F,1);
        title.setLetterSpacing(-.024f);title.setGravity(Gravity.CENTER);
        title.setAutoSizeTextTypeUniformWithConfiguration(15,24,1,TypedValue.COMPLEX_UNIT_DIP);
        if("raise".equals(spec[3]))m.navigation.raise();
        else if("account".equals(spec[3]))m.add(m.header,m.icon("logout","account","Выйти из аккаунта",PAPER,23),46,46);
        else if(!spec[3].isEmpty())m.add(m.header,m.icon(spec[3],spec[3],"Настройки",PAPER,23),46,46);
        else m.spacer(m.header,46);
    }
    void journal(){
        m.spacer(m.body,12);
        item("toggle:diagnostics","Записывать события","Запуск, экраны, плеер, сеть, загрузки, кэш, обновления и ошибки","queue");
        LinearLayout store=m.add(card(),m.col(),F,W);
        store.setPadding(dp(16),dp(6),dp(16),dp(16));
        LinearLayout title=m.add(store,m.row(),F,26);
        TextView amount=m.add(title,m.one("Лимит 100 МБ",16,800,PAPER),0,F,1);
        TextView ratio=m.add(title,m.one("",14,800,MARK),W,F);
        m.spacer(store,8);
        FrameLayout progress=m.add(store,new FrameLayout(m),F,8);
        progress.setBackground(rounded(light?0xffe6e6ea:0xff232327,dp(4)));
        View fill=m.layer(progress,new View(m),8,8,Gravity.LEFT,0,0);
        fill.setBackground(rounded(ACCENT,dp(4)));fill.setVisibility(View.INVISIBLE);
        reset();
        TextView help=block(m.txt("Старые записи заменяются новыми. Журнал хранится на устройстве. Токены, названия треков и поисковые запросы не записываются.",14,520,DIM),W,12,12);
        help.setLineSpacing(dp(1),1);
        LinearLayout actions=block(m.col(),W,0,12);
        journalFiles(actions,false);
        section("Последние события");
        block(m.txt("До 100 записей · время UTC · экспорт в TXT",14,520,DIM),W,0,12);
        LinearLayout filters=block(m.row(),52,0,12);
        LinearLayout reload=block(m.row(),52,0,12);
        TextView data=block(m.txt("Читаем журнал…",13,560,PAPER),W,0,10);
        data.setLineSpacing(dp(1),1);data.setTextIsSelectable(true);
        data.setTag("rs-journal-preview");
        journalButtons(filters,amount,ratio,progress,fill,data);
        journalButton(reload,"Обновить список",false,()->journalRead(amount,ratio,progress,fill,data));
    }
    private int logTicket;
    private void journalRead(TextView amount,TextView ratio,FrameLayout progress,View fill,TextView data){
        int request=++logTicket;
        Journal.preview(m.issuesOnly,true,(size,rows)->{
            if(request!=logTicket||m.isDestroyed()||data.getParent()!=m.body)return;
            int percent=(int)Math.min(100L,size/1_000_000L);
            String units=size<1_000_000L?(size==0?"0":Long.toString(Math.max(1,size/1000)))+" КБ":
                String.format(Locale.ROOT,"%.1f",size/1_000_000.0).replace('.',',')+" МБ";
            amount.setText(units+" из 100 МБ");
            ratio.setText(percent+"%");
            progress.setContentDescription(amount.getText());
            fill.setVisibility(size>0?View.VISIBLE:View.INVISIBLE);
            progress.post(()->{
                if(request!=logTicket||data.getParent()!=m.body)return;
                ViewGroup.LayoutParams lp=fill.getLayoutParams();
                lp.width=Math.max(dp(8),progress.getWidth()*percent/100);fill.setLayoutParams(lp);
            });
            data.setText(rows);
        });
    }
    private void journalButtons(LinearLayout filters,TextView amount,TextView ratio,FrameLayout progress,View fill,TextView data){
        filters.removeAllViews();
        for(int i=0;i<2;i++){
            boolean problems=i==1;
            TextView option=journalButton(filters,problems?"Проблемы":"Все события",problems==m.issuesOnly,()->{
                if(m.issuesOnly!=problems){m.issuesOnly=problems;journalButtons(filters,amount,ratio,progress,fill,data);}
            });
            option.setSelected(problems==m.issuesOnly);
        }
        journalRead(amount,ratio,progress,fill,data);
    }
    private void journalFiles(LinearLayout actions,boolean confirm){
        actions.removeAllViews();
        if(confirm)m.add(actions,m.txt("Удалить все записи с устройства?",15,650,PAPER),F,36);
        LinearLayout buttons=m.add(actions,m.row(),F,52);
        if(!confirm){
            journalButton(buttons,"Весь журнал",true,()->m.act("export"));
            journalButton(buttons,"Очистить",false,()->journalFiles(actions,true));
        }else{
            journalButton(buttons,"Отмена",false,()->journalFiles(actions,false));
            journalButton(buttons,"Удалить",true,()->{
                journalFiles(actions,false);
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
        new RsQuality(m,block(m.col(),W,12,8),null);
    }
    void identity(){
        FrameLayout surface=block(new RsLibrary.Rounded(m),120,8,12);
        surface.setBackground(rounded(0xff121118,dp(18)));surface.setClipToOutline(true);
        m.layer(surface,new RsGlow(m,true),F,F,0,0,0);
        boolean member=Net.signed();String who=get("profileName"),user=get("login"),pic=get("profileIcon");
        if(who.isEmpty()){who=user;user="Яндекс ID";}
        if(who.isEmpty())who="Яндекс Музыка";
        LinearLayout content=m.layer(surface,m.row(),F,F,0,0,0);
        m.inset(content,16,0);
        int size=span>=302?68:54;
        if(!pic.isEmpty()&&member&&Artwork.visible()){
            CoverView face=m.add(content,new CoverView(m),size,size);
            Artwork.card(face,"avatars.yandex.net/get-yapic/"+pic+"/islands-200",dp(size),true);
        }else{
            Art face=m.add(content,new Art(m,"profile",WHITE,29),size,size);
            face.setBackground(panel(0x16ffffff,size/2,0x47ffffff));
        }
        m.spacer(content,16);
        LinearLayout details=m.add(content,m.col(),0,W,1);
        TextView heading=m.add(details,m.one(member?who:span>=376?"Войти через Яндекс":"Войти",22,820,WHITE),F,32);
        heading.setAutoSizeTextTypeUniformWithConfiguration(14,22,1,TypedValue.COMPLEX_UNIT_DIP);
        TextView account=m.add(details,m.one(member?user:"Моя волна и лайки",14,580,0xdfffffff),F,25);
        account.setShadowLayer(dp(4),0,dp(1),0xaa000000);
        m.hit(surface,member?"site:account":"login",member?"Яндекс ID · "+who:"Войти через Яндекс");
    }
    void brand(){
        FrameLayout hero=block(new FrameLayout(m),153,9,3);
        hero.setBackground(rounded(0xff121118,dp(20)));hero.setClipToOutline(true);
        m.layer(hero,new RsGlow(m,true),F,F,0,0,0);
        LinearLayout info=m.layer(hero,m.col(),F,F,0,18,0);info.setGravity(Gravity.CENTER_VERTICAL);
        m.add(info,new Art(m,"burst",ACCENT,44),46,46);
        m.add(info,m.one("Яндекс Музыка BLD",22,800,WHITE),F,37);
        m.add(info,m.one("Версия "+Updates.version,16,600,0xdfffffff),F,24);
    }
    void shortcuts(){
        LinearLayout bar=block(m.row(),80,12,12);
        String[] glyph={"eqsmall","disk","download"},id={"equalizer","storage","updates"},title={"Эквалайзер","Память","Обновления"};
        for(int i=0;i<3;i++){
            if(i!=0)m.spacer(bar,8);
            LinearLayout tile=m.add(bar,m.col(),0,F,1);
            tile.setGravity(Gravity.CENTER);tile.setBackground(rounded(PANEL,dp(18)));m.hit(tile,id[i],title[i]);
            m.add(tile,new Art(m,glyph[i],PAPER,24),40,33);
            TextView word=m.add(tile,m.one(title[i],14,780,PAPER),F,26);
            m.inset(word,4,0);word.setGravity(Gravity.CENTER);
            word.setAutoSizeTextTypeUniformWithConfiguration(9,14,1,TypedValue.COMPLEX_UNIT_DIP);
        }
    }
    void section(String s){
        TextView title=block(m.txt(s,19,800,PAPER),W,0,0);
        title.setMinHeight(dp(48));title.setPadding(dp(4),dp(15),dp(4),dp(6));title.setLetterSpacing(-.018f);
        if(android.os.Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
    }
    void text(String s){
        TextView hint=block(m.txt(s,13,520,DIM),W,5,11);
        hint.setLineSpacing(dp(2),1);
    }
    private static void checked(View v,boolean yes){
        v.setSelected(yes);
        v.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View view,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName("android.widget.Switch");info.setCheckable(true);info.setChecked(yes);
            }
        });
    }
    static final class SwitchFace extends View{
        final boolean yes;final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        SwitchFace(Context c,boolean enabled){super(c);yes=enabled;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),r=h*.5f;
            brush.setColor(yes?ACCENT:light?0xffc7c7cc:0xff414143);
            c.drawRoundRect(0,0,w,h,r,r,brush);
            brush.setColor(yes?0xff18181b:WHITE);c.drawCircle(yes?w-r:r,r,r-dp(3),brush);
        }
    }
    void item(String id,String title,String desc,String symbol){
        boolean url=id.startsWith("site:"),hasIcon=profile||url;
        boolean option=id.startsWith("theme:")||id.startsWith("quality:");
        boolean toggle=id.startsWith("toggle:")||id.equals("fadeSwitch")||id.equals("artStorage");
        boolean danger=id.equals("clearAudio")||id.equals("cancelDownload")||id.equals("clearLog");
        LinearLayout list=card();
        if(list.getChildCount()>0)rule(list,hasIcon?52:16);
        LinearLayout row=m.add(list,m.row(),F,W);row.setMinimumHeight(dp(56));m.inset(row,16,12);
        m.hit(row,id,title);row.setTag("jump:"+id);
        if(hasIcon){
            m.add(row,new Art(m,"settings".equals(symbol)?"eqsmall":symbol,DIM,23),24,30);
            m.spacer(row,12);
        }
        LinearLayout text=m.add(row,m.col(),0,W,1);
        TextView caption=m.add(text,m.txt(title,16,560,danger?DANGER:PAPER),F,W);caption.setMinHeight(dp(22));
        if(!desc.isEmpty()){
            m.spacer(text,3);
            TextView detail=m.add(text,m.txt(desc,14,500,DIM),F,W);
            detail.setLineSpacing(dp(1),1);detail.setMinHeight(dp(19));
            if(id.equals("eqPick"))detail.setTag("tone-preset");
        }
        m.spacer(row,toggle?12:6);
        if(toggle){
            boolean yes=id.equals("fadeSwitch")?number("fade",0)>0:id.equals("artStorage")?artBudget()>0:on(id.substring(7));
            checked(row,yes);
            SwitchFace sw=m.add(row,new SwitchFace(m,yes),48,28);
            if(id.equals("fadeSwitch")&&yes){
                row.setOnClickListener(v->m.act("fadeTime"));
                sw.setOnClickListener(v->m.act("fadeSwitch"));
                sw.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                sw.setContentDescription("Выключить плавный переход");
            }
        }else if(option){
            boolean active=id.startsWith("theme:")?selectedTheme().equals(id.substring(6)):get("quality").equals(id.substring(8));
            row.setSelected(active);row.setContentDescription(title+(desc.isEmpty()?"":". "+desc)+(active?". Выбрано":""));
            if(active)m.add(row,new Art(m,"check",MARK,21),24,32);
            else m.spacer(row,24);
        }else if(id.equals("downloadQuality")){
            Art action=m.add(row,new Art(m,"download",ON_ACCENT,20),38,38);
            action.setBackground(rounded(ACCENT,dp(19)));
        }else m.add(row,new Art(m,url?"external":"right",DIM,url?22:18),url?24:18,32);
    }
    static String selectedTheme(){
        return on("amoled")?"amoled":get("theme").isEmpty()?"dark":get("theme");
    }
    void themes(){
        HorizontalScrollView bar=block(new HorizontalScrollView(m),102,0,12);
        bar.setHorizontalScrollBarEnabled(false);
        LinearLayout row=m.row();bar.addView(row,new FrameLayout.LayoutParams(W,F));
        int width=Math.max(75,Math.min(105,(span-24)/4)),i=0;
        String[] titles={"Системная","Светлая","Тёмная","AMOLED","Blood"};
        for(String id:new String[]{"system","light","dark","amoled","blood"}){
            String action="theme:"+id;
            if(i>0)m.spacer(row,8);
            boolean selected=selectedTheme().equals(id),isBlood=id.equals("blood");
            LinearLayout slot=m.add(row,m.col(),width,F);
            slot.setGravity(Gravity.CENTER);
            slot.setBackground(panel(surface,16,selected?MARK:LINE));
            FrameLayout sample=m.add(slot,new FrameLayout(m),width-18,54);
            int tint=id.equals("light")?0xfff1f1f5:id.equals("amoled")?Color.BLACK:isBlood?0xff28060f:0xff232328;
            sample.setBackground(rounded(tint,dp(10)));sample.setClipToOutline(true);
            if(id.equals("system")){
                View half=m.layer(sample,new View(m),(width-18)/2,F,0,0,0);half.setBackgroundColor(0xffeeeeef);
            }
            int accent=isBlood?SCARLET:ACCENT;
            Art play=m.layer(sample,new Art(m,"play",isBlood?WHITE:0xff141419,15),26,26,Gravity.CENTER,0,0);
            play.setBackground(rounded(accent,dp(13)));
            m.spacer(slot,4);
            TextView label=m.add(slot,m.one(titles[i],13,700,selected?MARK:PAPER),F,23);
            label.setGravity(Gravity.CENTER);m.inset(label,4,0);
            label.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_DIP);
            m.hit(slot,action,titles[i]);slot.setSelected(selected);
            if(selected)bar.post(()->bar.scrollTo(Math.max(0,slot.getLeft()-dp(20)),0));
            i++;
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
        int max=refresh(m),count=(max+14)/15;
        int target=Math.max(15,Math.min(max,number("fps",30)));
        LinearLayout head=m.add(panel,m.row(),F,74);m.inset(head,20,0);
        m.hit(head,"toggle:limit","Лимит FPS");checked(head,enabled);
        Art check=m.add(head,new Art(m,enabled?"check":"",ON_ACCENT,15),22,22);
        check.setBackground(panel(enabled?ACCENT:surface,7,enabled?ACCENT:DIM));
        m.spacer(head,11);
        LinearLayout labels=m.add(head,m.col(),0,W,1);
        m.add(labels,m.one("Лимит FPS",16,780,PAPER),F,24);
        m.add(labels,m.one("Экран до "+max+" Гц",13,650,DIM),F,21);
        TextView value=m.add(head,m.one(enabled?target+" FPS":"Авто",18,800,enabled?MARK:DIM),W,34);
        if(!enabled)return;
        SeekBar slider=m.add(panel,new SeekBar(m),F,40);
        slider.setContentDescription("Частота кадров");
        m.inset(slider,30,0);slider.setSplitTrack(false);
        slider.setThumbTintList(ColorStateList.valueOf(ACCENT));
        slider.setProgressTintList(ColorStateList.valueOf(ACCENT));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(light?0xffd0d0d6:0xff414144));
        slider.setMax(Math.max(0,count-1));slider.setProgress((target+14)/15-1);
        int labelsCount=Math.min(count,Math.max(2,(span-36)/34));
        FrameLayout ruler=m.add(panel,new FrameLayout(m),F,36);
        for(int i=0;i<labelsCount;i++){
            int index=labelsCount<2?0:Math.round((float)i*(count-1)/(labelsCount-1));
            int speed=Math.min(max,(index+1)*15);
            TextView label=m.layer(ruler,m.one(Integer.toString(speed),12,780,speed==target?MARK:DIM),
                34,24,0,13+Math.round(index*(span-60f)/Math.max(1,count-1)),0);
            label.setGravity(Gravity.CENTER);label.setTag(speed);
            label.setOnClickListener(v->slider.setProgress(index));
        }
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar s,int i,boolean user){
                int speed=Math.min(max,(i+1)*15);put("fps",Integer.toString(speed));
                value.setText(speed+" FPS");
                for(int n=0;n<ruler.getChildCount();n++){
                    TextView tick=(TextView)ruler.getChildAt(n);tick.setTextColor((int)tick.getTag()==speed?MARK:DIM);
                }
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
    }
    static void setCoverLimit(Main host,int value){
        if(value>0)put("lastArtLimit",""+value);
        put("budget",""+value);
        Main.worker.execute(()->{Artwork.reduce();Offline.refresh();});
        host.changed();
    }
    void cache(String type){
        boolean art=type.equals("art");
        int limit=art?artBudget():number("audioMB",256);
        long bytes=art?Offline.art():Offline.stream();
        LinearLayout pane=card();
        LinearLayout info=m.add(pane,m.row(),F,40);m.inset(info,16,0);
        m.add(info,m.one(m.mb(bytes),16,750,PAPER),0,F,1);
        if(bytes>0){
            String id=art?"clearArt":"clearStream";
            TextView clear=m.add(info,m.one("Очистить",14,730,MARK),W,36);
            m.hit(clear,id,art?"Очистить кэш обложек":"Очистить кэш музыки");
        }
        ProgressBar amount=m.add(pane,new ProgressBar(m,null,android.R.attr.progressBarStyleHorizontal),F,9);
        m.inset(amount,16,0);
        amount.setProgressTintList(ColorStateList.valueOf(ACCENT));
        amount.setProgressBackgroundTintList(ColorStateList.valueOf(light?0xffdddddf:0xff2b2b30));
        amount.setMax(1000);amount.setProgress((int)Math.min(1000,bytes/(Math.max(1,limit)*1000L)));
        LinearLayout controls=m.add(pane,m.row(),F,74);m.inset(controls,8,10);
        int[] limits=art?new int[]{64,128,256,512}:new int[]{128,256,512,1024,2048};
        for(int i=0;i<limits.length;i++){
            if(i>0)m.spacer(controls,4);
            int target=limits[i];boolean chosen=target==limit;
            TextView option=m.add(controls,m.one(Integer.toString(target),14,760,chosen?ON_ACCENT:PAPER),0,48,1);
            option.setBackground(rounded(chosen?ACCENT:MINI,dp(13)));option.setSelected(chosen);
            option.setGravity(Gravity.CENTER);option.setContentDescription(target+" МБ");
            option.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_DIP);
            option.setOnClickListener(v->{
                if(art)setCoverLimit(m,target);
                else{put("audioMB",""+target);StreamCache.trim();m.changed();}
            });
        }
    }
}
