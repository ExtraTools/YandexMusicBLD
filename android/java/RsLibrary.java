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
    void invalidate(String type){
        String key=type.equals("list")?"playlists":type.equals("album")?"favoriteAlbums":"topArtists";
        Preview preview=warm.get(key);
        if(preview!=null)preview.time=0;
    }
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
            if(ticket!=Net.epoch)return;
            Net.run(ticket,()->{
                List<Browse.Entry> result=null;
                try{
                    Net.guard();
                    List<Browse.Entry> entries=previewItems(id);
                    result=new ArrayList<>(entries.subList(0,Math.min(10,entries.size())));
                }catch(Exception error){Journal.operation("api_error",id,error instanceof Net.Status?((Net.Status)error).code:-1);}
                List<Browse.Entry> ready=result;
                m.h.post(()->{
                    if(Net.epoch!=ticket||owner!=ticket)return;
                    row.busy=false;
                    if(ready==null){
                        row.time=SystemClock.elapsedRealtime()-270000L;return;
                    }
                    remember(id,ready);
                });
            });
        });
    }
    void remember(String id,List<Browse.Entry> items){
        if(owner!=Net.epoch)return;
        Preview row=warm.computeIfAbsent(id,k->new Preview());
        row.time=SystemClock.elapsedRealtime();row.items=items;
        if(row.bind!=null)row.bind.run();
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
            // Preserve BLD's optional tools without adding two controls in
            // the space reserved for the inline library tabs on RS tablets.
            title.setContentDescription(name+". Поиск и сортировка");
            title.setOnClickListener(v->ChoiceSheet.showRows(m,name,
                "listFilter\tПоиск по лайкам\nsort\tСортировка\n","",m::act));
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
        m.spacer(m.body,2);
    }
    void link(String command,String label){
        new RsShelves(m).heading(m.body,label,()->m.act(command));tiles=null;
    }
    void artists(String command,String label){
        LinearLayout slot=m.add(m.body,m.col(),F,W);
        preview("topArtists",cards->{
            if(slot.getParent()!=m.body)return;
            slot.removeAllViews();
            if(cards.isEmpty())return;
            Landing.Def g=new Landing.Def(label,command);g.items.addAll(cards);
            new RsShelves(m).shelf(g,slot,false);
        });
    }
    // A tile is based on the first *tab* of the collection service.
    // These are not necessarily the user's legacy playlist/album ordering.
    private static List<Browse.Entry> previewItems(String id)throws Exception{
        if(!id.equals("playlists")&&!id.equals("favoriteAlbums"))return Browse.preview(id);
        boolean albums=id.equals("favoriteAlbums");
        try{
            byte[] raw=Net.bytes(albums?"albumPreview":"listPreview","","");
            String data=Net.decode(albums?"albumTabs":"playlistTabs",raw);
            List<Browse.Entry> cards=new ArrayList<>();
            boolean first=true;
            for(Browse.Entry e:RsCatalog.parse(data,"Все")){
                if(e.type.equals("@tab")){
                    if(!first)break;
                    first=false;continue;
                }
                cards.add(e);
                if(cards.size()==3)break;
            }
            return cards;
        }catch(Net.Status failure){
            if(failure.code!=400&&failure.code!=404&&failure.code!=422)throw failure;
            return Browse.preview(id);
        }
    }
    void group(String title){
        LinearLayout row=new RsShelves(m).heading(m.body,title,null);
        if(row==null)return;
        // The extra BLD tools are also reachable from the section heading.
        m.hit(row,"",title+". Все разделы");
        row.setOnClickListener(v->ChoiceSheet.showRows(m,title,call("libraryMore","signed",Net.signed()?1:0,"offline",get("offline")),"",m::act));
    }
    void pair(String[] raw){
        int n=m.contentWidth()>=640?3:2;
        for(int i=1;i<raw.length;i+=3){
            if(tiles==null||columns==n){
                columns=0;tiles=m.add(m.body,m.row(),F,88);tiles.setPadding(dp(16),0,dp(16),dp(10));
                tiles.setWeightSum(n);
            }
            String id=raw[i],title=raw[i+1],symbol=raw[i+2];
            if(columns++!=0)m.spacer(tiles,10);
            FrameLayout box=m.add(tiles,new FrameLayout(m),0,F,1);
            box.setBackground(rounded(PANEL,dp(16)));m.hit(box,id,title);
            TextView word=m.layer(box,m.one(title,16,650,PAPER),F,23,0,12,43);
            word.setPadding(0,0,dp(12),0);word.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,TypedValue.COMPLEX_UNIT_DIP);
            View icon=m.layer(box,new Art(m,symbol,PAPER,23),23,23,0,13,12);
            if(id.equals("playlists")||id.equals("favoriteAlbums")){
                CoverView thumb=m.layer(box,new CoverView(m),28,28,0,12,9);
                TextView desc=m.layer(box,m.one("",12,400,DIM),F,17,0,48,13);
                desc.setPadding(0,0,dp(12),0);
                preview(id,list->{
                    boolean image=!list.isEmpty()&&!list.get(0).cover.isEmpty()&&Artwork.visible();
                    thumb.setVisibility(image?View.VISIBLE:View.INVISIBLE);
                    icon.setVisibility(image?View.INVISIBLE:View.VISIBLE);
                    if(image){
                        list.get(0).bind(thumb,dp(42));
                        thumb.setBackground(rounded(PANEL,dp(8)));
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
    private boolean inline(){
        boolean root=m.stack.isEmpty()||m.page.equals(m.tab);
        return m.contentWidth()>=(root?512:552);
    }
    void tabs(){
        boolean wide=inline();
        int width=wide?Math.min(360,Math.round(m.contentWidth()*.53f)):Math.min(m.contentWidth(),672);
        LinearLayout wrap=m.add(wide?m.header:m.body,m.col(),width,56);
        if(wide){wrap.setPadding(0,dp(4),0,dp(4));
            ((LinearLayout.LayoutParams)wrap.getLayoutParams()).rightMargin=dp(Math.max(12,(m.contentWidth()-1088)/2-4));}
        else m.inset(wrap,16,4);
        ((LinearLayout.LayoutParams)wrap.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL|Gravity.CENTER_VERTICAL;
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
                m.rsSaved.hide();m.savedOnly=saved;m.positions.remove("likes");m.offsets.remove("likes");m.draw();
            });
        }
    }
    void tools(String count,String[] action,String filter){
        if(m.savedOnly){m.rsSaved.show(filter,inline());return;}
        int size=56;
        LinearLayout box=m.add(m.body,m.col(),F,W);box.setPadding(dp(16),dp(6),dp(16),dp(7));
        LinearLayout row=m.add(box,m.row(),F,size);
        Art play=m.add(row,m.icon(action[0],action[1],action[2],ON_ACCENT,28),size,size);
        play.setBackground(primaryFill(dp(size/2)));
        m.spacer(row,12);
        boolean queued=Net.signed()&&!on("offline")&&Transfers.left()>0;
        boolean paused=queued&&Transfers.self==null;
        String label=!Net.signed()?"Войти через Яндекс":on("offline")?"Загрузки":queued?(paused?"Продолжить":"Пауза"):"Скачать всё";
        String command=!Net.signed()?"login":on("offline")?"transfers":queued?(paused?"resume":"pause"):"saveAll";
        LinearLayout button=m.add(row,m.row(),0,F,1);button.setBackground(rounded(PANEL,dp(size/2)));
        m.inset(button,12,0);button.setGravity(Gravity.CENTER);m.hit(button,command,label);
        if(queued)button.setOnClickListener(v->Transfers.order(paused?"resume":"pause"));
        if(!queued||m.contentWidth()>=332){
            String glyph=queued?(paused?"play":"pause"):"download";
            m.add(button,new Art(m,glyph,PAPER,20),20,20);m.spacer(button,8);
        }
        TextView title=m.add(button,m.one(label,16,700,PAPER),W,F);
        title.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,TypedValue.COMPLEX_UNIT_DIP);
        if(queued){
            m.spacer(row,8);
            Art stop=m.add(row,m.icon("stop","transfers","Управление загрузками",PAPER,25),size,size);
            stop.setBackground(rounded(PANEL,dp(size/2)));
        }
        String info=queued?Transfers.status:count;
        if(!filter.isEmpty())info=info+" · "+filter+"  ×";
        TextView line=m.add(box,m.one(info,14,540,DIM),F,31);line.setGravity(Gravity.CENTER);
        if(!filter.isEmpty())m.hit(line,"clearFilter","Сбросить фильтр");
        else if(queued)m.hit(line,"transfers","Управление загрузками");
    }
}
