package app.local.yandexmusicbld;

import android.content.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Section requests are independent of playback, scoped to one login, and
 * capped at two concurrent reads. A failing block never hides other rows. */
final class Landing {
    final Main host;
    private static final ExecutorService reads=Executors.newFixedThreadPool(2);
    private final Map<String,String> labels=new HashMap<>();
    private final Map<String,Page> pages=new LinkedHashMap<String,Page>(20,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,Page> e){return size()>12;}
    };
    private int generation=-1;
    private String attached="";
    private LinearLayout surface;
    static final class Def {
        final String title,uri,kind;
        final boolean more;
        final Browse.Entry target;
        boolean chart(){return kind.equals("CHART_TRACKS");}
        boolean openList(){return kind.equals("OPEN_PLAYLIST")||kind.equals("SMART_OPEN_PLAYLIST")||
            kind.equals("NON_MUSIC_OPEN_PLAYLIST");}
        boolean expandable(){return more||chart()||openList()||items.size()>10;}
        final List<Browse.Entry> items=new ArrayList<>();
        boolean complete,failed,queued;
        int offset,pane,chipOffset;
        FeedPanes lanes;
        void select(int index){
            if(lanes==null||index<0||index>=lanes.pages.size()||index==pane)return;
            items.clear();items.addAll(lanes.pages.get(index));pane=index;offset=0;
        }
        Def(String label,String src){this(label,src,"",false,null);}
        Def(String label,String src,String type,boolean full,Browse.Entry go){
            title=label;uri=src;kind=type;more=full;target=go;
        }
        Browse.Entry playlist;
    }
    static final class Page {
        final String key;
        final int epoch;
        final long created=SystemClock.elapsedRealtime();
        final List<Def> groups=new ArrayList<>();
        final List<String> tabs=new ArrayList<>();
        final Map<String,List<Def>> recipes=new LinkedHashMap<>();
        int count=6,tab;
        void select(int selected){
            tab=selected;count=6;groups.clear();
            groups.addAll(recipes.getOrDefault("head",Collections.emptyList()));
            groups.addAll(recipes.getOrDefault(String.valueOf(tab),recipes.getOrDefault("0",Collections.emptyList())));
        }
        boolean loaded,failed;
        Page(String name){key=name;epoch=Net.epoch;}
    }
    Landing(Main h){host=h;}
    static final class Memory {
        final Map<String,String> labels;
        final Map<String,Page> pages=new LinkedHashMap<>();
        Memory(Landing landing){
            labels=new HashMap<>(landing.labels);
            for(Page page:landing.pages.values()){
                if(!page.loaded||page.failed)continue;
                boolean busy=false;
                for(Def g:page.groups)if(g.queued&&!g.complete){busy=true;break;}
                for(List<Def> tab:page.recipes.values())for(Def g:tab)if(g.queued&&!g.complete){busy=true;break;}
                if(!busy)pages.put(page.key,page);
            }
        }
    }
    void restore(Memory memory){
        validate();labels.putAll(memory.labels);pages.putAll(memory.pages);
    }
    void detach(){surface=null;attached="";}
    private void validate(){
        if(generation==Net.epoch)return;
        generation=Net.epoch;labels.clear();pages.clear();attached="";surface=null;
    }
    String title(String key){validate();return labels.getOrDefault(key,"Обзор");}
    static String when(String stamp,String extra){
        if(stamp.isEmpty())return extra;
        try{
            boolean time=stamp.length()>=16&&stamp.charAt(10)=='T';
            Locale locale=Locale.forLanguageTag("ru-RU");
            String date=LocalDate.parse(stamp.substring(0,10)).format(DateTimeFormatter.ofPattern("d MMM",locale));
            if(time)date+=" · "+LocalTime.parse(stamp.substring(11,16));
            return extra.isEmpty()?date:date+" · "+extra;
        }catch(Exception invalid){return extra;}
    }
    void visit(String key,String label){
        validate();labels.put(key,label);host.go(key);
    }
    boolean open(Browse.Entry e){
        switch(e.type){
            case "jump":host.act(e.id);return true;
            case "landing":visit("landing/"+e.id+"/"+e.scope,e.title);return true;
            case "tag":visit("tag/"+e.id,e.title);return true;
            case "category":category(e);return true;
            case "musicWeb":
                if(!e.id.startsWith("/")||e.id.startsWith("//")||e.id.contains("\\"))return false;
                try{
                    Uri link=Uri.parse("https://music.yandex.ru"+e.id);
                    if(!"music.yandex.ru".equals(link.getHost()))return false;
                    host.startActivity(new Intent(Intent.ACTION_VIEW,link));
                }catch(ActivityNotFoundException missing){host.toast("Браузер недоступен");}
                return true;
            case "concert":
                try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://music.yandex.ru/concert/"+Uri.encode(e.id))));}
                catch(ActivityNotFoundException missing){host.toast("Браузер недоступен");}
                return true;
            default:return false;
        }
    }
    boolean page(){
        String key=host.page;
        return key.equals("overview")||key.equals("concerts")||key.startsWith("landing/")||key.startsWith("tag/");
    }
    void shortcuts(){
        if(!blood){new RsShelves(host).shortcuts();return;}
        String[] ids={"main/1","non_music/0","kids/0","non_music/1"};
        String[] text={"Тренды","Книги","Детям","Подкасты"};
        String[] icons={"wave","folder","like","radio"};
        int[] colors={0xffa20836,0xff7c1d47,0xff943534,0xff5d2b63};
        for(int i=0;i<4;i+=2){
            LinearLayout row=host.add(host.body,host.row(),F,82);host.inset(row,16,5);
            for(int j=i;j<i+2;j++){
                int k=j;
                if(j>i)host.spacer(row,10);
                LinearLayout tile=host.add(row,host.row(),0,F,1);host.inset(tile,10,0);
                GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.BL_TR,new int[]{0xff24121c,colors[k]});
                g.setCornerRadius(dp(18));tile.setBackground(g);
                host.add(tile,host.one(text[k],15,810,WHITE),0,F,1);host.add(tile,new Art(host,icons[k],0xffffcfd8,24),32,48);
                host.hit(tile,"",text[k]);tile.setOnClickListener(v->visit("landing/"+ids[k],text[k]));
            }
        }
        LinearLayout row=host.add(host.body,host.row(),F,61);host.inset(row,16,7);
        TextView chart=host.add(row,host.button("chart","Чарт"),0,F,1);
        chart.setTextColor(PAPER);chart.setBackground(rounded(PANEL,dp(22)));host.spacer(row,9);
        TextView shows=host.add(row,host.button("concerts","Концерты"),0,F,1);
        shows.setTextColor(PAPER);shows.setBackground(rounded(PANEL,dp(22)));
    }
    static List<Browse.Entry> parse(String data){
        List<Browse.Entry> out=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(String line:data.split("\n")){
            Browse.Entry e=Browse.Entry.from(line.split("\t",-1));
            if(e!=null&&seen.add(e.type+"/"+e.id+"/"+e.scope))out.add(e);
        }
        return out;
    }
    private static List<Browse.Entry> tagged(String key)throws Exception{
        List<Browse.Entry> out=new ArrayList<>();
        String ids=Net.decode("tagKeys",Net.bytes("tagKeys",key,""));
        if(ids.isEmpty())return out;
        List<String> keys=Arrays.asList(ids.split(","));
        for(int i=0;i<keys.size();i+=50){
            String batch=String.join(",",keys.subList(i,Math.min(i+50,keys.size())));
            out.addAll(parse(Net.decode("playlistsByKey",Net.bytes("playlistsByKey",batch,""))));
        }
        return out;
    }
    void render(){render(host.body);}
    void render(LinearLayout parent){
        validate();attached=host.page;surface=host.add(parent,host.col(),F,W);
        Page page=pages.get(attached);
        if(page==null||page.created+900000L<SystemClock.elapsedRealtime()){
            page=new Page(attached);pages.put(attached,page);start(page,title(attached));
        }
        paint(page);
    }
    private boolean current(Page p){
        return p.epoch==Net.epoch&&host.active&&!host.isDestroyed()&&pages.get(p.key)==p&&attached.equals(p.key)&&host.page.equals(p.key)&&!on("offline");
    }
    private static boolean skip(String kind){
        switch(kind){
            case "CLIPS":case "EDITORIAL_CLIPS":case "DYNAMIC_BANNER":
            case "STATIC_DIV":case "NON_MUSIC_BANNER":case "KIDS_EASY_LOGIN_PROMO":return true;
            default:return false;
        }
    }
    private void start(Page p,String name){
        String key=p.key;
        if(key.equals("concerts")||key.startsWith("tag/")){
            p.groups.add(new Def(key.equals("concerts")?(blood?"Концерты для тебя":"Концерты для вас"):name,key));
            p.loaded=true;
            return;
        }
        String[] path=key.split("/");
        String skeleton=key.equals("search")?"Search":path.length==3?path[1]:"main";
        p.tab=path.length==3?Integer.parseInt(path[2]):0;
        reads.execute(()->Net.run(p.epoch,()->{
            List<String> labels=new ArrayList<>();
            Map<String,List<Def>> defs=new LinkedHashMap<>();
            try{
                String data=Net.decode("skeleton",Net.bytes("skeleton",skeleton,""));
                for(String line:data.split("\n")){
                    String[] f=line.split("\t",-1);
                    if(f.length==3&&f[0].equals("tab"))labels.add(f[2]);
                    else if(f.length>=4){
                        if(!blood&&skip(f[1]))continue;
                        String caption=f[2].isEmpty()?(blood?name:f[1].startsWith("MIXES")?"Подборки музыки":""):f[2];
                        boolean more=f.length>=5&&f[4].equals("more");
                        Browse.Entry target=more&&f.length==8&&!f[5].isEmpty()?
                            new Browse.Entry(f[5],f[6],f[7],caption,""):null;
                        defs.computeIfAbsent(f[0],x->new ArrayList<>()).add(new Def(caption,f[3],f[1],more,target));
                    }
                }
                Net.ui.post(()->{
                    if(p.epoch!=Net.epoch||host.isDestroyed())return;
                    p.tabs.addAll(labels);
                    p.recipes.putAll(defs);p.select(p.tab);
                    p.loaded=true;
                    if(current(p))paint(p);
                });
            }catch(Exception failed){
                Net.ui.post(()->{p.loaded=p.failed=true;if(current(p))paint(p);});
                Journal.operation("api_error","skeleton",-1);
            }
        }));
    }
    private void read(Page p,Def group){
        group.queued=true;
        boolean rs=!blood;
        boolean usePanes=FeedPanes.supported(group.kind);
        boolean promo=group.kind.equals("ALBUM_PROMO")||group.kind.equals("SIMPLE_ALBUM_PROMO");
        reads.execute(()->Net.run(p.epoch,()->{
            List<Browse.Entry> items=new ArrayList<>();boolean bad=false;
            Songs songs=new Songs();FeedPanes panes=null;
            try{
                if(group.uri.startsWith("tag/"))items.addAll(tagged(group.uri.substring(4)));
                else{
                    String op=group.uri.equals("concerts")?"concerts":"block";
                    byte[] bytes=Net.bytes(op,group.uri,"");
                    if(usePanes||promo){
                        panes=FeedPanes.read(Net.decode(promo?"promoAlbums":"panes",bytes));
                        if(panes!=null)items.addAll(panes.pages.get(0));
                    }else if(group.kind.equals("SPECIAL")){
                        items.addAll(parse(Net.decode("editorial",bytes)));
                    }else if(group.kind.equals("LIKES_AND_HISTORY")){
                        items.addAll(parse(Net.decode("pair",bytes)));
                    }else if(rs&&(group.chart()||group.openList())){
                        songs.decode(bytes,group.chart());
                        items.addAll(songs.entries);
                    }
                    if(items.isEmpty()&&!group.kind.equals("SPECIAL"))items.addAll(parse(Net.decode(op,bytes)));
                }
            }catch(Exception invalid){bad=true;Journal.operation("api_error","landingBlock",-1);}
            boolean failed=bad;
            FeedPanes decoded=panes;
            Net.ui.post(()->{
                if(p.epoch!=Net.epoch||host.isDestroyed())return;
                group.lanes=decoded;group.playlist=songs.playlist;group.items.addAll(items);group.complete=true;group.failed=failed;
                if(current(p)&&p.groups.contains(group))fill(p);
            });
        }));
    }
    private void addLabel(LinearLayout to,String message){
        TextView t=host.add(to,host.txt(message,14,610,DIM),F,W);host.inset(t,19,14);
    }
    private void busy(LinearLayout to){
        int space=host.viewport(true)-56-host.pageInset();
        LinearLayout center=host.add(to,host.col(),F,W);
        center.setMinimumHeight(dp(Math.max(120,space)));
        center.setGravity(Gravity.CENTER);
        host.add(center,new Art(host,"burst",DIM,52),52,52);host.spacer(center,16);
        TextView state=host.add(center,host.txt("Загружаем…",20,700,PAPER),F,W);
        state.setGravity(Gravity.CENTER);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }
    private void paint(Page p){
        if(!current(p))return;
        surface.removeAllViews();
        if(!blood&&p.tabs.size()>1&&(p.key.equals("search")||p.key.startsWith("landing/Search/"))){
            RsCatalog.chips(host,surface,p.tabs,p.tab,k->{
                if(!current(p)||p.tab==k)return;
                if(p.key.equals("search")){
                    p.select(k);paint(p);
                    if(host.list!=null)host.list.setSelection(0);
                }else visit("landing/Search/"+k,p.tabs.get(k));
            });
        }else if(p.tabs.size()>1&&blood){
            HorizontalScrollView bar=host.add(surface,new HorizontalScrollView(host),F,59);
            bar.setHorizontalScrollBarEnabled(false);
            LinearLayout lane=host.row();bar.addView(lane,new FrameLayout.LayoutParams(W,F));host.inset(lane,16,7);
            for(int i=0;i<p.tabs.size();i++){
                final int k=i;String label=p.tabs.get(i);
                if(label.isEmpty())continue;
                TextView t=host.add(lane,host.one(label,14,750,PAPER),W,F);
                host.inset(t,17,0);host.spacer(lane,7);host.hit(t,"",label);
                boolean sel=i==p.tab;t.setTextColor(sel?ON_ACCENT:PAPER);t.setBackground(sel?primaryFill(dp(22)):rounded(PANEL,dp(22)));t.setSelected(sel);
                if(sel)t.post(()->bar.scrollTo(Math.max(0,t.getLeft()-dp(20)),0));
                t.setOnClickListener(v->{
                    if(sel)return;
                    String[] path=p.key.split("/");
                    visit("landing/"+(p.key.equals("search")?"Search":path.length==3?path[1]:"main")+"/"+k,label);
                });
            }
        }
        LinearLayout groups=host.add(surface,host.col(),F,W);groups.setTag("shelves");
        host.add(surface,host.col(),F,W).setTag("bottom");
        fill(p);
    }
    private void fill(Page p){
        LinearLayout groups=surface.findViewWithTag("shelves"),tail=surface.findViewWithTag("bottom");
        tail.removeAllViews();
        int loaded=0;boolean failed=p.failed,found=false,ordered=true;
        for(int i=0;i<Math.min(p.count,p.groups.size());i++){
            Def def=p.groups.get(i);
            if(!def.queued)read(p,def);
            if(groups.getChildCount()<=i)host.add(groups,host.col(),F,W);
            LinearLayout slot=(LinearLayout)groups.getChildAt(i);
            if(!def.complete){ordered=false;continue;}
            loaded++;failed|=def.failed;
            // Do not insert a slow first row above an already visible album.
            // Failed shelves still count as resolved and do not block later ones.
            if(def.items.isEmpty()||!blood&&!ordered)continue;
            found=true;
            if(slot.getChildCount()==0)block(p,def,slot);
        }
        boolean more=p.count<p.groups.size();
        if(!p.loaded||loaded<Math.min(p.count,p.groups.size())){
            if(!blood&&!found&&p.tabs.size()<2)busy(tail);
            else addLabel(tail,found?"Загружаем подборки…":"Загрузка…");
            return;
        }
        if(!found&&!failed&&!more){
            String empty=p.key.equals("concerts")?"Пока нет концертов по твоим интересам":"Здесь пока пусто";
            if(blood)addLabel(tail,empty);else RsCatalog.empty(host,tail,p.key.equals("search"),empty);
        }
        if(failed){
            TextView retry=host.add(tail,host.one(found?"Повторить загрузку пропущенных разделов":"Повторить загрузку",14,720,MARK),F,55);
            host.inset(retry,18,0);host.hit(retry,"",retry.getText().toString());
            retry.setOnClickListener(v->{
                if(p.failed){pages.remove(p.key);host.changed();return;}
                for(Def def:p.groups)if(def.failed){def.queued=false;def.complete=false;def.failed=false;}
                fill(p);
            });
        }
        if(more&&!blood){
            host.add(tail,new NextBatch(p),F,1);
        }else if(more){
            LinearLayout box=host.add(tail,host.row(),F,68);host.inset(box,17,10);
            TextView next=host.add(box,host.button("","Больше подборок"),F,F);
            next.setTextColor(PAPER);next.setBackground(rounded(PANEL,dp(24)));next.setOnClickListener(v->{p.count+=5;fill(p);});
        }
    }
    /** Request the next shelves just before their space comes into view.
     * Register only for the lifetime of this footer. A hidden search header
     * or a previous tab must never append a batch into a newer page. */
    private final class NextBatch extends View implements ViewTreeObserver.OnScrollChangedListener,Runnable {
        private final Page page;
        private final int tab,count;
        private final int[] point=new int[2];
        private boolean scheduled;
        NextBatch(Page source){super(host);page=source;tab=source.tab;count=source.count;}
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(this);onScrollChanged();
        }
        @Override protected void onDetachedFromWindow(){
            ViewTreeObserver tree=getViewTreeObserver();
            if(tree.isAlive())tree.removeOnScrollChangedListener(this);
            removeCallbacks(this);scheduled=false;super.onDetachedFromWindow();
        }
        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
            if(changed)onScrollChanged();
        }
        @Override public void onScrollChanged(){
            if(!scheduled){scheduled=true;postOnAnimation(this);}
        }
        @Override public void run(){
            scheduled=false;
            if(!isAttachedToWindow()||!isShown()||getWidth()==0||page.tab!=tab||
                page.count!=count||!current(page)||page.groups.size()<=count)return;
            getLocationInWindow(point);
            if(point[1]>host.root.getHeight()+dp(420))return;
            page.count=Math.min(page.groups.size(),count+5);fill(page);
        }
    }
    static final class Songs {
        final List<Browse.Entry> entries=new ArrayList<>();
        Browse.Entry playlist;
        void decode(byte[] raw,boolean chart)throws Exception{
            for(String line:Net.decode("blockSongs",raw).split("\n")){
                String[] f=line.split("\t",-1);
                if(f.length==3&&f[0].equals("@playlist")){
                    playlist=new Browse.Entry("sharedList",f[2],f[1],"Плейлист","");continue;
                }
                if(f.length<9||f.length>11)continue;
                Track track=Net.readTrack(Arrays.copyOfRange(f,1,f.length),"");
                int rank=0;
                if(chart){
                    try{rank=Integer.parseInt(f[0]);}catch(NumberFormatException ignored){}
                    if(rank<=0||rank>9999)rank=entries.size()+1;
                }
                entries.add(new Browse.Entry(track,rank));
            }
        }
    }
    private void category(Browse.Entry e){
        int request=++expansion;
        String before=host.page;
        LinearLayout owner=surface;
        host.fetch("categoryKeys",e.id,()->{
            String ids=Net.decode("categoryKeys",Net.bytes("categoryKeys",e.id,""));
            AlbumFeed page=new AlbumFeed(ids);
            while(page.more()&&page.isEmpty()){
                Net.guard();page.accept(page.load(page.offset));
            }
            return page;
        },page->{
            if(host.active&&request==expansion&&owner==surface&&before.equals(host.page))
                host.browse.showCards(page,e.title);
        });
    }
    private int expansion;
    void expand(Def g){
        if(!host.active||g.items.isEmpty())return;
        if(g.playlist!=null&&g.openList()){
            host.browse.openEntry(new Browse.Entry("sharedList",g.playlist.id,g.playlist.scope,g.title,""));return;
        }
        if(!g.chart()&&g.target!=null){
            host.browse.openEntry(g.target);return;
        }
        String op=g.chart()?"allChart":g.kind.equals("PODCASTS_CHART_ALBUMS")?"allPodcasts":
            g.uri.startsWith("/landing/block/")?"blockEntities":"";
        if(op.isEmpty()||on("offline")){host.browse.showCards(g.items,g.title);return;}
        int request=++expansion;
        String before=host.page;
        LinearLayout owner=surface;
        host.fetch(op,g.uri,()->{
            try{
                byte[] raw=Net.bytes(op,g.uri,"");
                if(g.chart()){
                    Songs songs=new Songs();songs.decode(raw,true);return songs.entries;
                }
                return parse(Net.decode(op,raw));
            }catch(Net.Status failure){
                if(failure.code!=400&&failure.code!=404&&failure.code!=422)throw failure;
                // Older feeds have a block without an entities counterpart.
                return Collections.<Browse.Entry>emptyList();
            }
        },items->{
            if(host.active&&request==expansion&&owner==surface&&before.equals(host.page))
                host.browse.showCards(items.isEmpty()?g.items:items,g.title);
        });
    }
    private void block(Page p,Def g,LinearLayout slot){
        if(!blood&&p.key.startsWith("tag/")){
            new RsCatalog(host,host.browse).tagGrid(g.items);return;
        }
        if(!blood&&g.kind.equals("HISTORY")){
            new RsShelves(host).heading(slot,g.title,g.more?()->expand(g):null);
            new RsCatalog(host,host.browse).rows(slot,g.items);return;
        }
        if(blood||g.items.get(0).track==null){shelf(g,slot,p.key.equals("concerts"));return;}
        new RsShelves(host).heading(slot,g.title,g.expandable()?()->expand(g):null);
        List<Track> songs=new ArrayList<>();
        for(Browse.Entry e:g.items)songs.add(e.track);
        for(int i=0;i<Math.min(5,songs.size());i++){
            int index=i;
            Browse.Entry e=g.items.get(i);
            LinearLayout row=host.add(slot,host.rankedRow(e.track,e.scope.isEmpty()?0:Integer.parseInt(e.scope)),F,76);
            host.hit(row,"",e.title+", "+e.sub);row.setTag(e);
            row.setOnClickListener(v->{
                if(!current(p))return;
                if(Core.current()!=null&&Core.current().id.equals(e.id)){host.act("play");return;}
                if(g.chart())select(songs,index,false,0,"chart\t\t\tЧарт");
                else if(g.playlist!=null)select(songs,index,false,0,
                    "sharedList\t"+g.playlist.id+"\t"+g.playlist.scope+"\t"+g.title);
                else host.now.choose(songs,index);
            });
        }
    }
    void shelf(Def g,LinearLayout slot,boolean tall){
        if(!blood){new RsShelves(host).shelf(g,slot,tall);return;}
        LinearLayout title=host.add(slot,host.row(),F,W);host.inset(title,18,8);
        TextView name=host.add(title,host.txt(g.title,19,800,PAPER),0,W,1);
        name.setMaxLines(2);name.setMinHeight(dp(39));name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if(g.items.size()>1){
            host.add(title,new Art(host,"right",DIM,19),34,40);host.hit(title,"",g.title+", открыть все");
            title.setOnClickListener(v->host.browse.showCards(g.items,g.title));
        }
        int width=Math.min(tall?202:146,host.getResources().getConfiguration().screenWidthDp*42/100);
        HorizontalScrollView box=host.add(slot,new HorizontalScrollView(host),F,W);box.setHorizontalScrollBarEnabled(false);
        LinearLayout row=host.row();box.addView(row,new FrameLayout.LayoutParams(W,W));host.inset(row,12,0);
        ArrayList<ImageView> pictures=new ArrayList<>();
        for(int i=0;i<Math.min(10,g.items.size());i++){
            Browse.Entry e=g.items.get(i);
            LinearLayout tile=host.add(row,host.col(),width+10,W);
            tile.setPadding(dp(5),0,dp(5),dp(10));host.hit(tile,"",e.title+", "+e.sub);
            tile.setOnClickListener(v->host.browse.openEntry(e));
            ImageView image=host.add(tile,new CoverView(host),width,width);pictures.add(image);
            image.setBackground(rounded(PANEL,dp(14)));host.spacer(tile,7);
            TextView t=host.add(tile,host.txt(e.title,14,740,PAPER),F,W);t.setLines(tall?2:1);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView h=host.add(tile,host.txt(e.sub,12,580,DIM),F,W);h.setLines(tall?2:1);h.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        Runnable refresh=()->{
            int from=Math.max(0,box.getScrollX()/dp(width+10)-1);
            int until=Math.min(pictures.size(),from+box.getWidth()/dp(width+10)+4);
            for(int i=from;i<until;i++){
                ImageView image=pictures.get(i);if(image.getTag()==null)g.items.get(i).bind(image,200);
            }
        };
        box.setOnScrollChangeListener((v,x,y,oldX,oldY)->{g.offset=x;refresh.run();});
        box.post(()->{box.scrollTo(g.offset,0);refresh.run();});
    }
}

