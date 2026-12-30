package app.local.yandexmusicbld;

import android.app.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

// Home always reserves the same space for stations. Refresh this horizontal
// row without rebuilding the player, losing focus or moving the outer scroll.
final class Wheel {
    private final Main host;
    private String selection="",owner="",filters="";
    private List<String[]> stations=Collections.emptyList();
    private boolean running,incognito;
    private long retryAt;
    private int revision,epoch;
    private float offset=1;
    RsStations carousel;
    private String[] picked,active;
    private MusicMark.Choice pickedMark,activeMark;
    private static final String[][] standard={
        {"user:favorite","Любимые","Твои лайки","","#F32150","heart",""},
        {"","Настроить","Мою волну","","#C11D60","tune",""},
        {"","Новая волна","Слушать","","#9D3264","fresh",""}
    };
    Wheel(Main screen){host=screen;}
    void clear(){
        selection=owner=filters="";running=false;retryAt=0;revision++;stations=Collections.emptyList();
        carousel=null;offset=1;picked=active=null;pickedMark=activeMark=null;
    }
    void leave(){
        if(carousel!=null){offset=carousel.position();carousel=null;}
    }
    void forget(){
        clear();prefs.edit().remove(StationSnapshot.KEY).apply();
    }
    void rs(FrameLayout parent,int left,int top,int width,int height){
        if(!Net.signed()||on("offline"))return;
        if(!owner.equals(Net.uid())||epoch!=Net.epoch||incognito!=on("private")){
            clear();owner=Net.uid();epoch=Net.epoch;incognito=on("private");
        }
        // Decide what to show BEFORE attaching any clickable tiles. A request
        // in flight is different from a completed, genuinely empty response.
        refresh();
        if(height<76)return;
        if(carousel!=null)offset=carousel.position();
        if(carousel!=null&&carousel.reusable(width,height,left>0)){
            if(carousel.getParent() instanceof ViewGroup)((ViewGroup)carousel.getParent()).removeView(carousel);
        }else carousel=new RsStations(host,width,height,left>0,offset,this::bindTap);
        host.layer(parent,carousel,width,height,0,left,top);
        bind();
    }
    private String seed(){
        if(on("private")||on("eco")||!on("wave"))return "";
        String seed=get("station");
        if(Store.trackKey(seed))seed="track:"+seed;
        return seed.equals("favorites")?"user:favorite":seed;
    }
    private void refresh(){
        final String context=seed(),key=StationSnapshot.context(context);
        if(!selection.equals(key)){
            String next=StationSnapshot.context("");
            if(!filters.equals(next)||stations.isEmpty())stations=StationSnapshot.restore(key);
            filters=next;selection=key;retryAt=0;
        }else if(running||SystemClock.elapsedRealtime()<retryAt)return;
        final int request=++revision,e=Net.epoch;
        running=true;
        Net.async(e,()->{
            List<String[]> response;
            try{
                response=StationSnapshot.rows(Net.decode("wheel",Net.bytes("wheel",context,"")));
            }catch(Exception ex){
                Journal.event("wheel_error",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                response=Collections.emptyList();
            }
            final List<String[]> fresh=response;
            Net.ui.post(()->{
                if(request!=revision)return;
                running=false;
                if(e!=Net.epoch||host.isDestroyed()||on("offline")||incognito!=on("private")
                        ||!key.equals(StationSnapshot.context(seed())))return;
                retryAt=SystemClock.elapsedRealtime()+(fresh.isEmpty()?30_000:180_000);
                if(!fresh.isEmpty()){
                    StationSnapshot.save(key,fresh);
                    if(sameStations(stations,fresh))return;
                    stations=fresh;
                }else if(!stations.isEmpty())return;
                if(host.page.equals("home")&&carousel!=null)bind();
            });
        });
    }
    static boolean sameStations(List<String[]> a,List<String[]> b){
        if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++)if(!Arrays.equals(a.get(i),b.get(i)))return false;
        return true;
    }
    private void bind(){
        if(running&&stations.isEmpty()){carousel.loading();return;}
        carousel.bind(stations.isEmpty()?Arrays.asList(standard):stations,stations.isEmpty());
    }
    private void bindTap(View tile,String[] item,boolean fallback){
        String id=item[0],title=item[1],caption=item[2],type=item[5];
        tile.setContentDescription(title+(caption.isEmpty()?"":". "+caption));
        tile.setOnClickListener(v->{
            if(fallback&&"tune".equals(type))host.act("tuner");
            else if(fallback&&"fresh".equals(type))host.act("radio");
            else{
                picked=item;
                pickedMark=carousel==null?null:carousel.choice(id);
                host.wave(id,title);
            }
        });
        tile.setOnLongClickListener(null);tile.setLongClickable(false);
        if(!id.isEmpty()&&!call("waveActions","id",id).isEmpty())tile.setOnLongClickListener(v->{options(id,title,false);return true;});
    }
    /** Use the chosen card, never whichever recommendation is centred now.
     * Keep its artwork reference in memory when the server replaces the rail. */
    View badge(String title){
        String id=get("station");
        if(Store.trackKey(id))id="track:"+id;
        if("favorites".equals(id))id="user:favorite";
        String[] item=null;
        MusicMark.Choice choice=null;
        if(!id.isEmpty()&&owner.equals(Net.uid())&&epoch==Net.epoch&&incognito==on("private")){
            if(picked!=null&&id.equals(picked[0])&&title.equals(picked[1])){item=picked;choice=pickedMark;}
            else if(active!=null&&id.equals(active[0])&&title.equals(active[1])){item=active;choice=activeMark;}
            else for(String[] row:stations)if(id.equals(row[0])&&title.equals(row[1])){
                item=row;
                choice=carousel==null?null:carousel.choice(id);
                if(choice==null)choice=MusicMark.plan(stations).get(id);
                break;
            }
        }
        active=item;activeMark=choice;
        // The rail can return a different title for the same activity
        // after a refresh. The badge still describes the playing queue.
        if(item==null)item=new String[]{id,title,"","","",""};
        if(choice==null&&!id.isEmpty()&&!id.startsWith("user:")&&!MusicMark.entity(item))
            choice=MusicMark.plan(Collections.singletonList(item)).get(id);
        if(choice!=null){
            if(choice.mark!=0)return new MusicMark(host,choice.mark);
            MusicMark.Remote picture=new MusicMark.Remote(host);
            picture.bind(item,choice,Artwork.visible());
            return picture;
        }
        String glyph=id.equals("user:favorite")?"liked":id.startsWith("artist:")?"profile":
            id.startsWith("track:")?"music":id.startsWith("album:")?"album":id.startsWith("playlist:")?"playlist":"burst";
        return new Art(host,glyph,ACCENT,18);
    }
    static LinearLayout artTile(Main h,int width,int height,int color,String title,String cover,String glyph,boolean round){
        LinearLayout tile=h.col();tile.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        int size=Math.min(64,Math.min(width-13,Math.max(32,(height-28)/2)));
        int top=Math.max(0,Math.min(20,(height-size-51)/3));
        StationLight light=new StationLight(h.getResources());
        light.tint(StationLight.palette(color));light.top(dp(top+size/2),0);tile.setBackground(light);
        h.inset(tile,4,0);h.spacer(tile,top);
        if(cover!=null&&Artwork.visible()){
            ImageView image=h.add(tile,new CoverView(h),size,size);
            Artwork.card(image,cover,190,round);
        }else{
            h.add(tile,new Art(h,glyph,glyph.equals("settings")?ACCENT:WHITE,Math.round(size*.71f)),size,size);
        }
        h.spacer(tile,5);
        TextView text=h.add(tile,h.txt(title,width<110?12.5f:14,755,WHITE),F,W);
        text.setGravity(Gravity.CENTER_HORIZONTAL);text.setMaxLines(2);text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.setShadowLayer(dp(4),0,1,0x99000000);
        return tile;
    }
    static String key(String id){
        String[] parts=id.split(",");Arrays.sort(parts);
        return "waveName."+Net.uid()+"."+String.join(",",parts);
    }
    static void rememberName(String id,String label){
        if(!on("private")&&id.length()<850&&label.length()<300&&!label.equals(get(key(id))))put(key(id),label);
    }
    static String name(String id,String def){
        String cached=on("private")?"":get(key(id));
        return cached.isEmpty()?def:cached;
    }
    void options(String id,String name,boolean liked){
        String allowed=call("waveActions","id",id);
        List<String> options=new ArrayList<>();
        List<Runnable> handlers=new ArrayList<>();
        if(allowed.contains("like")){
            options.add(liked?"Убрать из любимых волн":"В любимые волны");
            handlers.add(()->{
                String task=liked?"unlikeWave":"likeWave";
                host.fetch(task,id,()->Net.api(task,id,""),ok->{
                    if(!liked)rememberName(id,name);
                    host.toast(liked?"Убрано из любимых":"Волна сохранена");
                    if(host.page.equals("browse")&&host.browse.section.equals("likedWaves"))host.browse.reload();
                });
            });
        }
        if(allowed.contains("share")){
            options.add("Поделиться волной");
            handlers.add(()->host.fetch("shareWave",id,()->Net.decode("shareWave",Net.bytes("shareWave",id,"")),url->{
                if(!url.isEmpty())host.share(url,name);else host.toast("Не удалось получить ссылку");
            }));
        }
        if(allowed.contains("pin")){
            options.add("Закрепить");handlers.add(()->host.catalog.setPin(true,id,"station"));
            options.add("Открепить");handlers.add(()->host.catalog.setPin(false,id,"station"));
        }
        if(options.isEmpty())return;
        new RsPrompt(host).setTitle(name).setItems(options.toArray(new String[0]),(d,i)->handlers.get(i).run()).show();
    }
}
