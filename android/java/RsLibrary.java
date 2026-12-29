package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Native layout for RS's Android library. Never request the catalog from a recycled row. */
final class RsLibrary {
    private final Main m;
    private static final ExecutorService reads=Executors.newFixedThreadPool(2);
    private final HashMap<String,Preview> warm=new HashMap<>();
    private int owner=-1;
    private LinearLayout tiles;
    private int columns;
    private static final class Preview {
        long time;
        boolean busy;
        List<Browse.Entry> items;
        Runnable bind;
    }
    RsLibrary(Main host){m=host;}
    void begin(){
        tiles=null;
        if(owner!=Net.epoch){owner=Net.epoch;warm.clear();}
        for(Preview p:warm.values())p.bind=null;
    }
    private void preview(String id,java.util.function.Consumer<List<Browse.Entry>> consumer){
        if(!Net.signed()||on("offline"))return;
        Preview row=warm.computeIfAbsent(id,k->new Preview());
        row.bind=()->{
            if(m.active&&m.page.equals("collection")&&!on("offline")&&owner==Net.epoch&&row.items!=null)
                consumer.accept(row.items);
        };
        row.bind.run();
        if(row.busy||on("eco")||row.time!=0&&SystemClock.elapsedRealtime()-row.time<300000L)return;
        row.busy=true;
        int ticket=owner;
        reads.execute(()->{
            ArrayList<Browse.Entry> result=new ArrayList<>();
            if(ticket==Net.epoch&&!on("offline")&&Net.signed()){
                try{
                    List<Browse.Entry> entries=Browse.preview(id);
                    result.addAll(entries.subList(0,Math.min(10,entries.size())));
                }catch(Exception error){Journal.operation("api_error",id,error instanceof Net.Status?((Net.Status)error).code:-1);}
            }
            m.h.post(()->{
                if(Net.epoch!=ticket||owner!=ticket)return;
                row.busy=false;row.time=SystemClock.elapsedRealtime();
                if(!result.isEmpty())row.items=result;
                if(row.bind!=null)row.bind.run();
            });
        });
    }
    static final class Rounded extends FrameLayout {
        final Path outline=new Path();
        Rounded(Context c){super(c);}
        @Override public void draw(Canvas canvas){
            if(canvas.isHardwareAccelerated()||!getClipToOutline()||!(getBackground() instanceof GradientDrawable)){
                super.draw(canvas);return;
            }
            float radius=((GradientDrawable)getBackground()).getCornerRadius();
            outline.rewind();
            outline.addRoundRect(0,0,getWidth(),getHeight(),radius,radius,Path.Direction.CW);
            int save=canvas.save();canvas.clipPath(outline);super.draw(canvas);canvas.restoreToCount(save);
        }
    }
    void title(String name){
        m.inset(m.header,4,0);
        boolean collection=m.page.equals("collection");
        boolean back=!m.stack.isEmpty()&&!m.page.equals(m.tab);
        if(back)m.add(m.header,m.icon("back","back","Назад",PAPER,22),46,48);
        else m.spacer(m.header,12);
        TextView title=m.add(m.header,m.one(name,back?24:29,820,PAPER),0,F,1);
        title.setLetterSpacing(-.026f);
        title.setAutoSizeTextTypeUniformWithConfiguration(16,back?24:29,1,TypedValue.COMPLEX_UNIT_DIP);
        if(collection){
            m.add(m.header,m.icon("profile","profile","Профиль",PAPER,22),44,48);
            m.add(m.header,m.icon("search","search","Поиск",PAPER,23),46,48);
        }else if(!m.savedOnly){
            m.add(m.header,m.icon("search","listFilter","Поиск по лайкам",PAPER,20),40,46);
            m.add(m.header,m.icon("sort","sort","Сортировка",PAPER,21),40,46);
        }
    }
    void liked(String count){
        FrameLayout out=m.add(m.body,new FrameLayout(m),F,120);m.inset(out,16,6);
        FrameLayout tile=m.layer(out,new Rounded(m),F,F,0,0,0);
        tile.setBackground(rounded(0xff121118,dp(18)));tile.setClipToOutline(true);
        m.layer(tile,new RsGlow(m,false),F,F,0,0,0);
        LinearLayout box=m.layer(tile,m.col(),F,W,Gravity.CENTER_VERTICAL,0,0);m.inset(box,18,0);
        int size=Math.min(27,Math.max(21,(m.contentWidth()-68)/12));
        TextView name=m.add(box,m.one("Мне нравится",size,810,WHITE),F,35);
        name.setAutoSizeTextTypeUniformWithConfiguration(16,size,1,TypedValue.COMPLEX_UNIT_DIP);
        LinearLayout summary=m.add(box,m.row(),F,26);
        m.add(summary,m.one(count,15,530,0xdcffffff),W,25);m.spacer(summary,5);
        m.add(summary,new Art(m,"right",0xdcffffff,16),16,16);
        m.hit(tile,"likes","Мне нравится · "+count);
        m.spacer(m.body,4);
    }
    void link(String command,String label){
        LinearLayout row=m.add(m.body,m.row(),F,58);m.inset(row,16,0);
        TextView name=m.add(row,m.one(label,21,780,PAPER),0,F,1);name.setLetterSpacing(-.02f);
        name.setAutoSizeTextTypeUniformWithConfiguration(15,21,1,TypedValue.COMPLEX_UNIT_DIP);
        m.add(row,new Art(m,"right",DIM,19),27,32);m.hit(row,command,label);
        tiles=null;
    }
    void artists(String command,String label){
        link(command,label);
        HorizontalScrollView scroll=m.add(m.body,new HorizontalScrollView(m),F,141);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout faces=m.row();m.inset(faces,12,0);scroll.addView(faces);
        scroll.setVisibility(View.GONE);
        preview(command,cards->{
            if(!scroll.isAttachedToWindow()&&scroll.getParent()!=m.body)return;
            scroll.setVisibility(View.VISIBLE);faces.removeAllViews();
            for(Browse.Entry e:cards){
                LinearLayout slot=m.add(faces,m.col(),116,F);slot.setGravity(Gravity.CENTER_HORIZONTAL);
                CoverView art=m.add(slot,new CoverView(m),100,100);e.bind(art,dp(100));
                TextView name=m.add(slot,m.one(e.title,14,680,PAPER),110,32);name.setGravity(Gravity.CENTER);
                m.hit(slot,"",e.title);slot.setOnClickListener(v->m.browse.openEntry(e));
            }
        });
    }
    void pair(String[] raw){
        int n=m.contentWidth()>=640?3:2;
        for(int i=1;i<raw.length;i+=3){
            if(tiles==null||columns==n){
                columns=0;tiles=m.add(m.body,m.row(),F,88);m.inset(tiles,16,5);
                tiles.setWeightSum(n);
            }
            String id=raw[i],title=raw[i+1],symbol=raw[i+2];
            if(columns++!=0)m.spacer(tiles,10);
            FrameLayout box=m.add(tiles,new FrameLayout(m),0,F,1);
            box.setBackground(rounded(PANEL,dp(18)));m.hit(box,id,title);
            TextView word=m.layer(box,m.one(title,16,690,PAPER),F,26,0,12,41);
            word.setPadding(0,0,dp(9),0);word.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,TypedValue.COMPLEX_UNIT_DIP);
            View icon=m.layer(box,new Art(m,symbol,PAPER,23),27,27,0,11,9);
            if(id.equals("playlists")||id.equals("favoriteAlbums")){
                CoverView thumb=m.layer(box,new CoverView(m),28,28,0,12,9);
                TextView desc=m.layer(box,m.one("",12,530,DIM),F,22,0,48,12);
                desc.setPadding(0,0,dp(9),0);
                preview(id,list->{
                    if(!list.get(0).cover.isEmpty()&&Artwork.visible()){
                        list.get(0).bind(thumb,dp(42));icon.setVisibility(View.INVISIBLE);
                    }
                    StringBuilder names=new StringBuilder();
                    for(Browse.Entry e:list.subList(0,Math.min(3,list.size()))){
                        if(names.length()!=0)names.append(", ");names.append(e.title);
                    }
                    desc.setText(names);
                });
            }
            if(id.equals("bookshelf")||id.equals("shows")||id.equals("kids")){
                String route=id.equals("bookshelf")?"non_music/0":id.equals("shows")?"non_music/1":"kids/0";
                box.setOnClickListener(v->m.landing.visit("landing/"+route,title));
            }else if(id.equals("clips"))box.setOnClickListener(v->m.act("site:clips"));
        }
    }
    void tabs(){
        LinearLayout wrap=m.add(m.body,m.col(),F,60);m.inset(wrap,16,6);
        LinearLayout pair=m.add(wrap,m.row(),F,F);m.inset(pair,4,4);
        pair.setBackground(rounded(PANEL,dp(24)));
        for(int i=0;i<2;i++){
            boolean saved=i==1,picked=m.savedOnly==saved;
            String label=saved?"Скачанные":"Все лайки";
            LinearLayout tab=m.add(pair,m.row(),0,F,1);tab.setGravity(Gravity.CENTER);
            m.add(tab,new Art(m,saved?"download":"liked",picked?MARK:DIM,18),18,18);m.spacer(tab,7);
            TextView title=m.add(tab,m.one(label,m.contentWidth()<362?14:15,700,picked?PAPER:DIM),W,40);
            title.setMaxWidth(dp(Math.max(66,(m.contentWidth()-110)/2)));
            title.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,TypedValue.COMPLEX_UNIT_DIP);
            if(picked)tab.setBackground(rounded(Main.mix(PANEL,PAPER,.11f),dp(20)));
            tab.setContentDescription(label);tab.setSelected(picked);
            tab.setOnClickListener(v->{
                if(m.savedOnly==saved)return;
                m.savedOnly=saved;m.positions.remove("likes");m.offsets.remove("likes");m.draw();
            });
        }
    }
    void tools(String count,String[] action,String filter){
        boolean saved=m.savedOnly;
        int size=saved?48:56;
        LinearLayout box=m.add(m.body,m.col(),F,W);m.inset(box,16,6);
        LinearLayout row=m.add(box,m.row(),F,size);
        Art play=m.add(row,m.icon(action[0],action[1],action[2],ON_ACCENT,saved?24:28),size,size);
        play.setBackground(primaryFill(dp(size/2)));
        m.spacer(row,saved?8:12);
        boolean queued=Net.signed()&&!on("offline")&&!saved&&Transfers.left()>0;
        boolean paused=queued&&Transfers.self==null;
        String label=saved?(filter.isEmpty()?(m.contentWidth()<368?"Поиск":"Поиск по скачанным"):filter):
            !Net.signed()?"Войти через Яндекс":on("offline")?"Загрузки":queued?(paused?"Продолжить":"Пауза"):"Скачать всё";
        String command=saved?"listFilter":!Net.signed()?"login":on("offline")?"transfers":queued?(paused?"resume":"pause"):"saveAll";
        LinearLayout button=m.add(row,m.row(),0,F,1);button.setBackground(rounded(PANEL,dp(size/2)));
        m.inset(button,12,0);button.setGravity(Gravity.CENTER);m.hit(button,command,label);
        if(queued)button.setOnClickListener(v->Transfers.order(paused?"resume":"pause"));
        if(!queued||m.contentWidth()>=332){
            String glyph=saved?"search":queued?(paused?"play":"pause"):"download";
            m.add(button,new Art(m,glyph,saved?DIM:PAPER,20),20,20);m.spacer(button,8);
        }
        TextView title=m.add(button,m.one(label,saved?15:16,saved?500:700,saved?DIM:PAPER),W,F);
        title.setAutoSizeTextTypeUniformWithConfiguration(12,saved?15:16,1,TypedValue.COMPLEX_UNIT_DIP);
        if(saved){
            m.spacer(row,8);
            Art sync=m.add(row,m.icon("refresh","","Обновить список скачанных",PAPER,21),size,size);
            sync.setBackground(rounded(PANEL,dp(size/2)));
            sync.setOnClickListener(v->{Offline.refresh();m.localMusic.mediaLibrary();});
        }else if(queued){
            m.spacer(row,8);
            Art stop=m.add(row,m.icon("stop","transfers","Управление загрузками",PAPER,25),size,size);
            stop.setBackground(rounded(PANEL,dp(size/2)));
        }
        String info=queued?Transfers.status:count;
        if(!filter.isEmpty()&&!saved)info=info+" · "+filter+"  ×";
        TextView line=m.add(box,m.one(info,14,540,DIM),F,31);line.setGravity(Gravity.CENTER);
        if(!filter.isEmpty())m.hit(line,"clearFilter","Сбросить фильтр");
        else if(queued)m.hit(line,"transfers","Управление загрузками");
    }
}
