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
        final String title,uri;
        final List<Browse.Entry> items=new ArrayList<>();
        boolean complete,failed,queued;
        int offset;
        Def(String label,String src){title=label;uri=src;}
    }
    static final class Page {
        final String key;
        final int epoch;
        final long created=SystemClock.elapsedRealtime();
        final List<Def> groups=new ArrayList<>();
        final List<String> tabs=new ArrayList<>();
        int count=6,tab;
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
            case "concert":
                try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://music.yandex.ru/concert/"+Uri.encode(e.id))));}
                catch(ActivityNotFoundException missing){host.toast("Браузер недоступен");}
                return true;
            default:return false;
        }
    }
    void shortcuts(){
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
    private static List<Browse.Entry> parse(String data){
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
    private void start(Page p,String name){
        String key=p.key;
        if(key.equals("concerts")||key.startsWith("tag/")){
            p.groups.add(new Def(key.equals("concerts")?"Концерты для тебя":name,key));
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
                    else if(f.length==4){
                        String caption=f[2].isEmpty()?name:f[2];
                        defs.computeIfAbsent(f[0],x->new ArrayList<>()).add(new Def(caption,f[3]));
                    }
                }
                Net.ui.post(()->{
                    if(p.epoch!=Net.epoch||host.isDestroyed())return;
                    p.tabs.addAll(labels);
                    p.groups.addAll(defs.getOrDefault("head",Collections.emptyList()));
                    p.groups.addAll(defs.getOrDefault(String.valueOf(p.tab),defs.getOrDefault("0",Collections.emptyList())));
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
        reads.execute(()->Net.run(p.epoch,()->{
            List<Browse.Entry> items=new ArrayList<>();boolean bad=false;
            try{
                if(group.uri.startsWith("tag/"))items.addAll(tagged(group.uri.substring(4)));
                else{
                    String op=group.uri.equals("concerts")?"concerts":"block";
                    items.addAll(parse(Net.decode(op,Net.bytes(op,group.uri,""))));
                }
            }catch(Exception invalid){bad=true;Journal.operation("api_error","landingBlock",-1);}
            boolean failed=bad;
            Net.ui.post(()->{
                if(p.epoch!=Net.epoch||host.isDestroyed())return;
                group.items.addAll(items);group.complete=true;group.failed=failed;
                if(current(p))fill(p);
            });
        }));
    }
    private void addLabel(LinearLayout to,String message){
        TextView t=host.add(to,host.txt(message,14,610,DIM),F,W);host.inset(t,19,14);
    }
    private void paint(Page p){
        if(!current(p))return;
        surface.removeAllViews();
        if(p.tabs.size()>1){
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
        int loaded=0;boolean failed=p.failed,found=false;
        for(int i=0;i<Math.min(p.count,p.groups.size());i++){
            Def def=p.groups.get(i);
            if(!def.queued)read(p,def);
            if(groups.getChildCount()<=i)host.add(groups,host.col(),F,W);
            LinearLayout slot=(LinearLayout)groups.getChildAt(i);
            if(!def.complete)continue;
            loaded++;failed|=def.failed;
            if(def.items.isEmpty())continue;
            found=true;
            if(slot.getChildCount()==0)block(p,def,slot);
        }
        boolean more=p.count<p.groups.size();
        if(!p.loaded||loaded<Math.min(p.count,p.groups.size())){
            addLabel(tail,found?"Загружаем подборки…":"Загрузка…");return;
        }
        if(!found&&!failed&&!more)addLabel(tail,p.key.equals("concerts")?"Пока нет концертов по твоим интересам":"Здесь пока нет подборок");
        if(failed){
            TextView retry=host.add(tail,host.one(found?"Повторить загрузку пропущенных разделов":"Повторить загрузку",14,720,MARK),F,55);
            host.inset(retry,18,0);host.hit(retry,"",retry.getText().toString());
            retry.setOnClickListener(v->{
                if(p.failed){pages.remove(p.key);host.changed();return;}
                for(Def def:p.groups)if(def.failed){def.queued=false;def.complete=false;def.failed=false;}
                fill(p);
            });
        }
        if(more){
            LinearLayout box=host.add(tail,host.row(),F,68);host.inset(box,17,10);
            TextView next=host.add(box,host.button("","Больше подборок"),F,F);
            next.setTextColor(PAPER);next.setBackground(rounded(PANEL,dp(24)));next.setOnClickListener(v->{p.count+=5;fill(p);});
        }
    }
    private void block(Page p,Def g,LinearLayout slot){shelf(g,slot,p.key.equals("concerts"));}
    void shelf(Def g,LinearLayout slot,boolean tall){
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

