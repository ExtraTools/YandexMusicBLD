package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Related music is requested only after the user scrolls below the player.
 * Short-lived collection snapshots can follow a song change, never a login. */
final class RsPlayerCards {
    private final Main m;
    private final Runnable changed;
    private final Set<String> saved=new HashSet<>(),busy=new HashSet<>(),pending=new HashSet<>();
    private final Map<String,Browse.Entry> summaries=new LinkedHashMap<>();
    private final Map<String,Artist> showing=new HashMap<>();
    private final Map<String,Boolean> override=new HashMap<>();
    private int epoch=-1;
    private long checkedLists,checkedLikes;
    private boolean loadingLists,loadingLikes,likesComplete;
    private List<Browse.Entry> playlists=Collections.emptyList(),ordered=Collections.emptyList();
    private Track song;
    private HorizontalScrollView rail;
    private int savedOffset;
    private boolean enabled;
    private LinearLayout body;
    private int side,width;

    RsPlayerCards(Main main,Runnable refresh){m=main;changed=refresh;}
    void detach(){
        if(rail!=null)savedOffset=rail.getScrollX();
        rail=null;showing.clear();body=null;
        if(song!=current()||epoch!=Net.epoch){
            savedOffset=0;song=null;enabled=false;
        }
        if(epoch!=Net.epoch){
            saved.clear();busy.clear();override.clear();pending.clear();summaries.clear();
            playlists=ordered=Collections.emptyList();sortedSource=null;
            loadingLists=loadingLikes=likesComplete=false;
            checkedLists=checkedLikes=0;epoch=Net.epoch;
        }
    }
    private List<Browse.Entry> sortedSource;
    private int sort;
    boolean display(LinearLayout view,Track track){
        if(body!=view||song!=track){
            detach();body=view;song=track;
            width=m.deck.bodyWidth();side=m.deck.side();
        }
        int order=number("listSort",0);
        if(playlists==sortedSource&&sort==order)return false;
        sortedSource=playlists;sort=order;
        ordered=Browse.ordered(playlists,order);
        return true;
    }
    private boolean currentScreen(){
        return body!=null&&m.active&&song==current()&&epoch==Net.epoch&&m.deck!=null&&
            "player".equals(m.page)&&!on("offline")&&Net.signed();
    }
    int count(){return ordered.size();}
    List<Browse.Entry> recentLists(){
        return epoch==Net.epoch&&checkedLists>0&&SystemClock.elapsedRealtime()-checkedLists<180000&&!playlists.isEmpty()
            ?playlists:null;
    }
    void load(){
        if(!currentScreen())return;
        enabled=true;
        int e=epoch;
        long time=SystemClock.elapsedRealtime();
        if(!loadingLists&&(checkedLists==0||time-checkedLists>180000)){
            loadingLists=true;checkedLists=time;
            Net.async(e,()->{
                try{
                    List<Browse.Entry> data=Browse.preview("playlists");
                    Net.ui.post(()->{
                        if(e!=Net.epoch)return;
                        loadingLists=false;playlists=data;
                        if(currentScreen()&&enabled)changed.run();
                    });
                }catch(Exception ex){
                    Journal.operation("api_error","playlists",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                    Net.ui.post(()->{if(e==Net.epoch)loadingLists=false;});
                }
            });
        }
        if(!loadingLikes&&(checkedLikes==0||time-checkedLikes>300000)){
            loadingLikes=true;checkedLikes=time;
            Net.async(e,()->{
                try{
                    List<Browse.Entry> rows=Browse.read("favoriteArtists","");
                    Set<String> ids=new HashSet<>();
                    for(Browse.Entry row:rows)ids.add(row.id);
                    Net.ui.post(()->{
                        if(e!=Net.epoch)return;
                        RsFavorites.fromCollection("favoriteArtists",rows);
                        loadingLikes=false;likesComplete=rows.size()<1000;saved.clear();saved.addAll(ids);
                        for(Artist card:showing.values())card.button();
                    });
                }catch(Exception ex){
                    Journal.operation("api_error","favoriteArtists",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                    Net.ui.post(()->{if(e==Net.epoch)loadingLikes=false;});
                }
            });
        }
        showNearby();
    }
    void invalidateLists(){checkedLists=0;}
    void favoriteChanged(String id,boolean yes){
        if(epoch!=Net.epoch)return;
        RsFavorites.remember("artist",id,"",yes);
        override.put(id,yes);Artist view=showing.get(id);if(view!=null)view.button();
    }
    private void select(Browse.Entry artist){
        if(!currentScreen()||busy.contains(artist.id))return;
        if(!likesComplete&&!saved.contains(artist.id)&&!override.containsKey(artist.id)){
            ChoiceSheet.showRows(m,artist.title,"like\tВ коллекцию\nunlike\tУбрать из коллекции\n","",a->update(artist,"like".equals(a)));
        }else update(artist,!override.getOrDefault(artist.id,saved.contains(artist.id)));
    }
    private void update(Browse.Entry artist,boolean yes){
        if(!currentScreen()||!busy.add(artist.id))return;
        String action=yes?"likeArtist":"unlikeArtist";int e=epoch;
        Net.async(e,()->{
            try{
                Net.api(action,artist.id,"");
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    busy.remove(artist.id);favoriteChanged(artist.id,yes);
                    if(currentScreen())m.toast(yes?"В коллекции":"Убрано из коллекции");
                });
            }catch(Exception ex){
                Journal.operation("api_error",action,ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    busy.remove(artist.id);if(currentScreen())m.toast(Net.explain(ex));
                });
            }
        });
    }
    void heading(String name,Runnable job){
        LinearLayout row=m.add(body,m.row(),F,48);m.inset(row,side,0);
        TextView title=m.add(row,m.one(name,width<336?21:24,790,WHITE),W,F);
        title.setMaxWidth(dp(width-2*side-27));title.setTypeface(headline(750));
        m.spacer(row,6);m.add(row,new Art(m,"right",WHITE,20),20,20);
        row.setContentDescription(name);row.setOnClickListener(v->{if(currentScreen())job.run();});
        Gestures.protect(row);m.spacer(body,4);
    }
    void quick(int index){
        Browse.Entry list=ordered.get(index);Track t=song;
        int step=m.deck.playlistStep(ordered.size());
        int gap=step/6,art=step-gap;
        LinearLayout row=m.add(body,m.row(),F,art);
        row.setPadding(dp(side),0,dp(14),0);
        if(Artwork.visible()){
            CoverView picture=m.add(row,new CoverView(m),art,art);
            list.bind(picture,dp(96));m.spacer(row,12);
        }
        LinearLayout copy=m.add(row,m.col(),0,W,1);
        m.add(copy,m.one(list.title,17,550,WHITE),F,23);
        m.add(copy,m.one(list.sub,14,500,0x88ffffff),F,20);
        Art add=m.add(row,new Art(m,"plus",0xe6ffffff,24),48,48);
        add.setContentDescription("Добавить в "+list.title);
        add.setOnClickListener(v->{if(currentScreen()&&t==current())m.browse.edit(t,list.id,false);});
        row.setOnClickListener(v->{if(currentScreen())m.browse.openEntry(list);});
        Gestures.protect(add);Gestures.protect(row);m.spacer(body,gap);
    }
    private Typeface headline(int weight){
        Typeface t=RsResources.type(weight,true);
        return t!=null?t:type(weight);
    }
    void people(List<Browse.Entry> people){
        List<Browse.Entry> artists=new ArrayList<>();
        for(Browse.Entry e:people)if("artist".equals(e.type)&&artists.size()<24)artists.add(e);
        if(artists.isEmpty())return;
        int w=m.deck.split()?320:width-side*2,h=m.deck.split()?340:422;
        HorizontalScrollView bar=m.add(body,new HorizontalScrollView(m),F,h);
        rail=bar;bar.setHorizontalScrollBarEnabled(false);bar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout row=m.row();m.inset(row,side,0);bar.addView(row);
        for(Browse.Entry e:artists){
            if(row.getChildCount()>0)m.spacer(row,8);
            Artist card=new Artist(e,w,h);
            showing.put(e.id,card);
            m.add(row,card,w,h);
        }
        m.spacer(body,32);
        bar.setOnScrollChangeListener((v,x,y,prev,py)->{savedOffset=x;showNearby();});
        Gestures.firstLayout(bar,()->{if(rail==bar){bar.scrollTo(savedOffset,0);showNearby();}});
    }
    private void showNearby(){
        if(!currentScreen()||!enabled||rail==null||rail.getWidth()==0)return;
        int l=rail.getScrollX()-dp(20),r=rail.getScrollX()+rail.getWidth()+dp(20);
        for(Artist card:showing.values())if(card.getRight()>l&&card.getLeft()<r)card.load();
    }

    private final class Artist extends FrameLayout {
        final Browse.Entry original;
        final CoverView photo;
        final TextView subtitle;
        final FrameLayout heart;
        final Paint fade=new Paint();
        final Path path=new Path();
        final int edge,tall;
        final LinearLayout listeners;
        boolean loaded;
        String uri="";
        Artist(Browse.Entry artist,int w,int h){
            super(m);original=artist;edge=w;tall=h;
            setClipToOutline(true);
            color(RsMini.average(song));
            photo=m.layer(this,new CoverView(m){
                @Override public void setImageBitmap(Bitmap bmp){
                    super.setImageBitmap(bmp);
                    if(bmp==null||bmp.isRecycled()||bmp.getConfig()==Bitmap.Config.HARDWARE)return;
                    int r=0,g=0,b=0;
                    for(int i=1;i<=5;i++)for(int j=1;j<=4;j++){
                        int px=bmp.getPixel(i*bmp.getWidth()/6,j*bmp.getHeight()/5);
                        r+=Color.red(px);g+=Color.green(px);b+=Color.blue(px);
                    }
                    color(Color.rgb(r/20,g/20,b/20));
                }
            },w,w,0,0,0);
            m.layer(this,new View(m){
                @Override protected void onDraw(Canvas c){
                    c.drawRect(0,0,getWidth(),getHeight(),fade);
                }
            },w,h,0,0,0);
            TextView title=m.layer(this,m.one(artist.title,w<252?24:31,760,WHITE),Math.max(92,w-96),42,0,16,h-77);
            title.setTypeface(headline(760));
            listeners=m.layer(this,m.row(),w-84,20,0,16,h-34);
            m.add(listeners,new Art(m,"listeners",WHITE,16),16,16);m.spacer(listeners,6);
            subtitle=m.add(listeners,m.one("",15,500,WHITE),0,20,1);
            listeners.setVisibility(GONE);
            heart=m.layer(this,new FrameLayout(m),48,48,0,w-64,h-69);
            heart.setBackground(rounded(0x26ffffff,dp(24)));button();
            heart.setOnClickListener(v->select(artist));Gestures.protect(heart);
            setContentDescription("Исполнитель · "+artist.title);
            setOnClickListener(v->{if(currentScreen())m.browse.openEntry(artist);});
            setOnLongClickListener(v->{if(currentScreen())m.catalog.peopleMenu(artist);return true;});
            Gestures.protect(this);
        }
        private void color(int tint){
            int base=Main.mix(0xff131019,tint,.50f);
            setBackground(rounded(base,dp(16)));
            fade.setShader(new LinearGradient(0,dp(Math.min(tall-120,edge*.4f)),0,dp(Math.min(tall-16,edge)),
                base&0x00ffffff,base,Shader.TileMode.CLAMP));
            if(getChildCount()>1)getChildAt(1).invalidate();
        }
        @Override protected void dispatchDraw(Canvas canvas){
            if(canvas.isHardwareAccelerated()){super.dispatchDraw(canvas);return;}
            int state=canvas.save();path.rewind();path.addRoundRect(0,0,getWidth(),getHeight(),dp(16),dp(16),Path.Direction.CW);
            canvas.clipPath(path);super.dispatchDraw(canvas);canvas.restoreToCount(state);
        }
        void button(){
            boolean yes=override.getOrDefault(original.id,saved.contains(original.id));
            heart.removeAllViews();heart.setSelected(yes);
            m.layer(heart,new Art(m,yes?"liked":"like",yes?ACCENT:WHITE,24),F,F,0,0,0);
            heart.setContentDescription((yes?"Убрать из коллекции · ":"В коллекцию · ")+original.title);
        }
        private void bind(Browse.Entry data){
            if(data.sub.endsWith("за месяц")){
                subtitle.setText(data.sub);listeners.setVisibility(VISIBLE);
            }
            String art=data.cover.isEmpty()&&original.id.equals(song.artistId)?song.look(2):data.cover;
            if(Artwork.visible()&&!art.isEmpty()&&!uri.equals(art)){
                uri=art;Artwork.card(photo,art,Math.min(860,dp(edge)),false);
                photo.setClipToOutline(false);photo.setBackgroundColor(Color.TRANSPARENT);
            }
        }
        void load(){
            if(loaded)return;
            loaded=true;
            String id=original.id;
            bind(summaries.getOrDefault(id,original));
            if(summaries.containsKey(id)||!pending.add(id))return;
            int e=epoch;
            Net.async(e,()->{
                Browse.Entry row=null;
                try{
                    String decoded=Net.decode("artistSummary",Net.bytes("artistSummary",id,""));
                    row=Browse.Entry.from(decoded.trim().split("\t",-1));
                }catch(Exception ex){
                    Journal.operation("api_error","artistSummary",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                }
                Browse.Entry result=row!=null&&row.id.equals(id)?row:original;
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    pending.remove(id);
                    if(summaries.size()>=48)summaries.remove(summaries.keySet().iterator().next());
                    summaries.put(id,result);
                    Artist card=showing.get(id);
                    if(card!=null&&currentScreen())card.bind(result);
                });
            });
        }
    }
}
