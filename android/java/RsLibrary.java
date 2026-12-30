package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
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
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Native layout for RS's Android library. Never request the catalog from a recycled row. */
final class RsLibrary {
    private final Main m;
    private static final ExecutorService reads=Workers.pool("library",2);
    private final HashMap<String,Preview> warm=new HashMap<>();
    private int owner=-1;
    private Landing.Def artistsRail;
    void invalidate(String type){
        String key=type.equals("list")?"playlists":type.equals("album")?"favoriteAlbums":"topArtists";
        Preview preview=warm.get(key);
        if(preview!=null){
            preview.time=0;preview.revision++;preview.busy=false;
        }
    }
    private LinearLayout tiles;
    private int columns;
    private static final class Preview {
        long time;
        int revision;
        boolean busy;
        List<Browse.Entry> items;
        Runnable bind;
    }
    RsLibrary(Main host){m=host;}
    private Art transport;
    private TextView transportLabel;
    private Track listening;
    private String playCommand;
    private long playSource,playOrder;
    private void rememberPlayback(String action){
        listening=current();playSource=playRevision;playOrder=lineupRevision;
        playCommand=action;
    }
    void playback(){
        if(transport==null)return;
        // The source determines whether the button resumes this queue or
        // starts the whole list. Pause and buffering keep the same source.
        if(listening!=current()||playSource!=playRevision||playOrder!=lineupRevision)
            rememberPlayback(m.listAction()[1]);
        boolean playing="play".equals(playCommand)&&Playback.playing();
        String caption=playing?"Пауза":"Слушать";
        if(caption.contentEquals(transportLabel.getText()))return;
        transport.transport(playing);
        transportLabel.setText(caption);
        ((View)transport.getParent()).setContentDescription(caption);
    }
    void begin(){
        transport=null;transportLabel=null;listening=null;playCommand=null;
        tiles=null;
        if(owner!=Net.epoch){owner=Net.epoch;warm.clear();artistsRail=null;}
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
        int ticket=owner,revision=++row.revision;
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
                    if(Net.epoch!=ticket||owner!=ticket||row.revision!=revision)return;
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
        if(!collection){
            if(m.visible.isEmpty()){
                m.add(m.header,m.icon("back","back","Назад",PAPER,22),46,48);
                m.add(m.header,m.one(name,21,800,PAPER),0,F,1);
                m.add(m.header,m.icon("search","listFilter","Поиск по лайкам",PAPER,22),46,48);
                return;
            }
            m.header.setBackgroundColor(0xff740e10);
            m.add(m.header,m.icon("back","back","Назад",WHITE,22),46,48);
            TextView folded=m.add(m.header,m.one(name,18,800,WHITE),0,F,1);
            folded.setGravity(Gravity.CENTER);folded.setAlpha(0f);folded.setPadding(dp(40),0,0,0);
            m.add(m.header,m.icon("search","listFilter","Поиск по лайкам",WHITE,22),44,48);
            Art more=m.add(m.header,m.icon("menu","sort","Ещё · Мне нравится",WHITE,22),44,48);
            more.setOnClickListener(v->ChoiceSheet.showRows(m,name,"sort\tСортировка\nrandom\tПеремешать\n"+
                (Net.signed()&&!m.likesOffline()?"syncLikes\tОбновить лайки\n":"")+"transfers\tЗагрузки\n","",m::act));
            folded.setTag("liked-title");
            return;
        }
        boolean back=!m.stack.isEmpty()&&!m.page.equals(m.tab);
        if(back)m.add(m.header,m.icon("back","back","Назад",PAPER,22),46,48);
        else m.spacer(m.header,12);
        TextView title=m.add(m.header,m.one(name,back?22:24,820,PAPER),0,F,1);
        title.setLetterSpacing(-.026f);
        title.setAutoSizeTextTypeUniformWithConfiguration(16,24,1,TypedValue.COMPLEX_UNIT_DIP);
        m.add(m.header,m.icon("profile","profile","Профиль",PAPER,22),44,48);
        m.add(m.header,m.icon("search","search","Поиск",PAPER,23),46,48);
    }
    void liked(String count){
        LinearLayout tile=m.add(m.body,m.row(),F,87);m.inset(tile,10,6);
        m.add(tile,new LikesHeart(m,false),70,68);m.spacer(tile,8);
        LinearLayout labels=m.add(tile,m.col(),0,W,1);
        LinearLayout line=m.add(labels,m.row(),F,32);
        TextView title=m.add(line,m.one("Мне нравится",23,850,PAPER),W,F);
        title.setMaxWidth(dp(Math.max(100,m.contentWidth()-136)));
        title.setAutoSizeTextTypeUniformWithConfiguration(15,23,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(line,6);m.add(line,new Art(m,"right",PAPER,16),16,24);
        m.add(labels,m.one(count,14,520,DIM),F,23);
        m.hit(tile,"likes","Мне нравится · "+count);
        m.spacer(m.body,4);
    }
    void link(String command,String label){
        new RsShelves(m).heading(m.body,label,()->m.act(command));tiles=null;
    }
    void artists(String command,String label){
        LinearLayout slot=m.add(m.body,m.col(),F,W);
        Gestures.PageScroll scroll=(Gestures.PageScroll)m.scroll;
        RsMotion.watchSection(m.body,slot,scroll);
        preview("topArtists",cards->scroll.sectionWhenIdle(()->{
            if(slot.getParent()!=m.body||scroll!=m.scroll||!m.active||owner!=Net.epoch)return;
            if(cards.isEmpty()){slot.removeAllViews();artistsRail=null;return;}
            Landing.Def prior=artistsRail;
            boolean same=prior!=null&&cards.size()==prior.items.size();
            for(int i=0;same&&i<cards.size();i++){
                Browse.Entry a=cards.get(i),b=prior.items.get(i);
                same=a.id.equals(b.id)&&a.title.equals(b.title)&&a.sub.equals(b.sub)&&a.cover.equals(b.cover);
            }
            if(same&&slot.getChildCount()!=0)return;
            slot.removeAllViews();
            Landing.Def g=new Landing.Def(label,command);g.items.addAll(cards);
            if(same)g.offset=prior.offset;
            artistsRail=g;
            new RsShelves(m).shelf(g,slot,false);
        }));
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
    // Keep the tile's native icon through empty, loading and failed states.
    // Allocate preview children only for a real result. Their fixed parent
    // bounds keep the rest of the collection and its scroll position stable.
    private final class TilePreview implements java.util.function.Consumer<List<Browse.Entry>> {
        final FrameLayout box;
        final View icon;
        CoverView thumb;
        TextView desc;
        TilePreview(FrameLayout box,View icon){this.box=box;this.icon=icon;}
        @Override public void accept(List<Browse.Entry> list){
            Browse.Entry first=list.isEmpty()?null:list.get(0);
            if(first!=null&&!first.cover.isEmpty()&&Artwork.visible()){
                if(thumb==null)thumb=m.layer(box,new CoverView(m){
                    @Override public void setImageDrawable(android.graphics.drawable.Drawable drawable){
                        boolean ready=drawable instanceof android.graphics.drawable.BitmapDrawable;
                        boolean wasReady=getDrawable() instanceof android.graphics.drawable.BitmapDrawable;
                        super.setImageDrawable(ready?drawable:null);
                        setVisibility(ready?VISIBLE:INVISIBLE);
                        icon.setVisibility(ready?INVISIBLE:VISIBLE);
                        if(ready&&!wasReady&&isShown()&&getWidth()>0)RsMotion.reveal(this,0,0);
                    }
                },28,28,0,12,9);
                first.bind(thumb,dp(42));
                thumb.setBackground(rounded(PANEL,dp(8)));
            }else if(thumb!=null){
                thumb.resetBinding();thumb.setTag(null);
                box.removeView(thumb);thumb=null;icon.setVisibility(View.VISIBLE);
            }
            if(first==null){
                if(desc!=null){box.removeView(desc);desc=null;}
                return;
            }
            StringBuilder names=new StringBuilder();
            for(int i=0;i<Math.min(3,list.size());i++){
                if(names.length()!=0)names.append(", ");
                names.append(list.get(i).title);
            }
            if(desc==null){
                desc=m.layer(box,m.one(names.toString(),12,400,DIM),F,17,0,48,13);
                desc.setPadding(0,0,dp(12),0);
            }else if(!android.text.TextUtils.equals(names,desc.getText()))desc.setText(names.toString());
        }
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
            if(id.equals("playlists")||id.equals("favoriteAlbums"))
                preview(id,new TilePreview(box,icon));
            if(id.equals("bookshelf")||id.equals("shows")||id.equals("kids")){
                String route=id.equals("bookshelf")?"non_music/0":id.equals("shows")?"non_music/1":"kids/0";
                box.setOnClickListener(v->m.landing.visit("landing/"+route,title));
            }else if(id.equals("clips"))box.setOnClickListener(v->m.act("site:clips"));
        }
    }
    void tools(String count,String[] action,String filter){
        boolean offline=m.likesOffline();
        boolean queued=Net.signed()&&!offline&&Transfers.left()>0;
        boolean paused=queued&&Transfers.self==null;
        boolean compact=m.viewport(true)-m.pageInset()<480;
        int heart=compact?88:Math.min(246,Math.max(136,Math.round(m.viewport(true)*.295f)));
        LinearLayout box=m.add(m.body,m.col(),F,W);box.setGravity(Gravity.CENTER_HORIZONTAL);
        long minutes=m.totalMinutes;
        String time=minutes<1?"":minutes<60?" · "+minutes+" мин":" · "+minutes/60+" ч"+(minutes%60==0?"":" "+minutes%60+" мин");
        String desc=queued?Transfers.status:count+(offline?" · Без сети":time);
        final int blush=0xff84332f;
        TextView title,stat;
        LinearLayout controls;
        boolean across=m.contentWidth()>=456&&m.viewport(true)-m.pageInset()<340;
        if(across){
            box.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff740e10,blush,0xff622220,light?0xff1a1011:INK}));
            LinearLayout row=m.add(box,m.row(),Math.min(m.contentWidth(),710),112);
            row.setPadding(dp(16),dp(2),dp(12),dp(6));
            m.add(row,new LikesHeart(m,false),76,76);m.spacer(row,8);
            LinearLayout info=m.add(row,m.col(),0,W,1);
            title=m.add(info,m.one("Мне нравится",23,850,WHITE),F,36);
            title.setAutoSizeTextTypeUniformWithConfiguration(14,24,1,TypedValue.COMPLEX_UNIT_DIP);
            stat=m.add(info,m.one(desc,15,570,0xefffffff),F,queued?44:32);
            controls=m.add(row,m.row(),W,W);
        }else{
            FrameLayout top=m.add(box,new FrameLayout(m),F,heart);
            top.setBackgroundColor(0xff740e10);
            m.layer(top,new LikesHeart(m,true),F,F,0,0,0);
            View veil=m.layer(top,new View(m),F,F,0,0,0);
            // Meet the toolbar with exactly its colour. The top of the
            // silhouette must not be cut by a straight line on short screens.
            veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff740e10,0x16740e10,0x22740e10,0x9284332f,blush}));
            title=m.layer(top,m.one("Мне нравится",compact?23:28,850,WHITE),F,40,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,0);
            title.setGravity(Gravity.CENTER);
            // Continue from the exact last colour of the veil, regardless of
            // text scaling, the optional filter row or a shorter landscape hero.
            box=m.add(box,m.col(),F,W);box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{blush,0xff622220,light?0xff1a1011:INK}));
            stat=m.add(box,m.one(desc,15,570,0xefffffff),F,queued?44:24);
            stat.setGravity(Gravity.CENTER);m.inset(stat,14,0);
            m.spacer(box,compact?9:17);
            controls=m.add(box,m.row(),W,W);
        }
        title.setTag("liked-hero-title");
        title.setLetterSpacing(-.025f);
        if(android.os.Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
        stat.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,TypedValue.COMPLEX_UNIT_DIP);
        if(queued)m.hit(stat,"transfers","Управление загрузками");
        String label=offline?"Перемешать":!Net.signed()?"Войти":queued?(paused?"Докачать":"Пауза загрузки"):"Скачать";
        String command=offline?"random":!Net.signed()?"login":queued?(paused?"resume":"pause"):"saveAll";
        String glyph=offline?"shuffle":queued&&!paused?"pause":"download";
        LinearLayout save=roundAction(controls,glyph,label,command,false,compact);
        if(command.equals("saveAll"))save.setContentDescription("Скачать всё");
        if(queued){
            save.setContentDescription(paused?"Продолжить загрузку":"Приостановить загрузку");
            save.setOnClickListener(v->Transfers.order(paused?"resume":"pause"));
        }
        roundAction(controls,action[0],"pause".equals(action[0])?"Пауза":"Слушать",action[1],true,compact);
        if(!filter.isEmpty()){
            TextView reset=m.add(box,m.one(filter+"   ×",14,700,WHITE),W,42);
            reset.setMaxWidth(dp(m.contentWidth()-32));m.inset(reset,18,0);reset.setGravity(Gravity.CENTER);
            reset.setBackground(rounded(0x20ffffff,dp(22)));m.hit(reset,"clearFilter","Сбросить фильтр");
        }
        m.spacer(box,across?4:compact?13:24);
        if(light)m.add(m.body,new View(m),F,32).setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xff1a1011,INK}));
    }
    private LinearLayout roundAction(LinearLayout parent,String icon,String name,String command,boolean play,boolean compact){
        int size=compact?48:62;
        LinearLayout slot=m.add(parent,m.col(),Math.min(108,m.contentWidth()/3),W);
        slot.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean activeDownload=!play&&command.equals("pause");
        Art symbol=activeDownload?new DownloadProgress(m):new Art(m,icon,play?ON_ACCENT:WHITE,compact?23:28);
        Art glyph=m.add(slot,symbol,size,size);

        glyph.setBackground(rounded(play?ACCENT:0x32ffffff,dp(size/2)));
        TextView label=m.add(slot,m.one(name,14,680,WHITE),F,32);label.setGravity(Gravity.CENTER);
        label.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_DIP);
        m.hit(slot,command,name);
        if(play){
            transport=glyph;transportLabel=label;
            rememberPlayback(command);
            slot.setOnClickListener(v->{if(transport==glyph)m.act(playCommand);});
        }
        return slot;
    }
    private static final class DownloadProgress extends Art {
        private final Paint line=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float progress;
        DownloadProgress(Main context){
            super(context,"pause",WHITE,16);
            line.setStyle(Paint.Style.STROKE);line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeWidth(dp(2));
            int total=Math.max(1,Transfers.total());
            progress=Math.max(.02f,Math.min(1f,(total-Transfers.left())/(float)total));
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float x=getWidth()*.5f,y=getHeight()*.5f,r=Math.min(x,y)*.59f;
            line.setColor(0x52ffffff);c.drawCircle(x,y,r,line);
            line.setColor(WHITE);c.drawArc(x-r,y-r,x+r,y+r,-90,360*progress,false,line);
        }
    }
    void followLikes(ListView rows){
        View label=m.header.findViewWithTag("liked-title");
        if(label==null)return;
        LinearLayout header=m.header,body=m.body;
        View title=body.findViewWithTag("liked-hero-title");
        int folded=light?0xff532427:INK;
        ScrollShade edge=new ScrollShade(rows,INK,0xff740e10);
        rows.setForeground(edge);
        rows.setOnScrollListener(new AbsListView.OnScrollListener(){
            private int previous=-1;
            private final Rect heading=new Rect();
            @Override public void onScrollStateChanged(AbsListView v,int state){((Gestures.Songs)v).scrolling(state);}
            @Override public void onScroll(AbsListView v,int start,int count,int total){
                if(rows!=m.list)return;
                // Tie the toolbar copy to the title, not to the total height
                // of a hero that may also include a download or filter row.
                if(start==0&&title!=null){
                    title.getDrawingRect(heading);
                    body.offsetDescendantRectToMyCoords(title,heading);
                    float t=Math.max(0,Math.min(1,(dp(28)-body.getTop()-heading.bottom)/(float)dp(28)));
                    label.setAlpha(count>0?t*t*(3-2*t):0);
                }else label.setAlpha(1f);
                float r=rows.getFirstVisiblePosition()>0?1:Math.min(1,-body.getTop()/(float)Math.max(dp(48),body.getHeight()-dp(115)));
                r=Math.max(0,r);
                r=r*r*(3-2*r);
                int step=Math.round(r*255);
                if(step==previous)return;
                previous=step;
                int color=Main.mix(0xff740e10,folded,step/255f);
                header.setBackgroundColor(color);edge.tint(color);
            }
        });
    }
}
