package app.local.yandexmusicbld;

import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.lang.ref.WeakReference;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The first page of tracks can play while the optional sections load.
 * Data survives activity recreation but never holds an Activity strongly. */
final class ArtistPage {
    static final class Data {
        final String id;
        final int epoch=Net.epoch;
        final List<Landing.Def> blocks=new ArrayList<>();
        Browse.Entry profile;
        WeakReference<ArtistPage> shown=new WeakReference<>(null);
        boolean fetching;
        String error="",bio="",likeCount="";
        Data(String key,String label,List<Track> songs){
            id=key;
            String name=label;
            if(label.isEmpty()||"Исполнитель".equals(label)){
                for(Track song:songs)if(song.artistId.equals(id)&&!song.artist.isEmpty()){name=song.artist;break;}
            }
            profile=new Browse.Entry("artist",id,"",name,"Исполнитель");
            blocks.add(new Landing.Def("","artistSummary"));
            for(String line:call("artistModules","theme",blood?"blood":"dark").split("\n")){
                String[] row=line.split("\t",-1);
                if(row.length==2)blocks.add(new Landing.Def(row[1],row[0]));
            }
        }
    }
    private final Main host;
    private final Data data;
    private final LinearLayout body;
    private LinearLayout surface;
    private TextView name,info,state;
    private CoverView photo;
    private int shown=1;
    ArtistPage(Main h,Data d){host=h;data=d;body=h.body;}
    private boolean attached(){
        return host.active&&!host.isDestroyed()&&host.page.equals("listing")&&host.body==body
            &&host.browse.artist==data&&data.epoch==Net.epoch&&data.shown.get()==this;
    }
    void draw(int rows){
        data.shown=new WeakReference<>(this);
        if(host.entityHero!=null)host.entityHero.render();else compact();
        if(rows>0){
            if(!blood){
                LinearLayout list=new RsShelves(host).heading(body,"Популярные треки",host.browse::allTracks);
                list.setContentDescription("Все треки исполнителя");
            }else{
            LinearLayout popular=host.add(body,host.row(),F,W);host.inset(popular,18,8);
            TextView label=host.add(popular,host.txt("Популярные треки",20,810,PAPER),0,W,1);
            label.setMaxLines(2);label.setMinHeight(dp(38));
            host.add(popular,new Art(host,"right",DIM,19),34,40);
            host.hit(popular,"","Все треки исполнителя");popular.setOnClickListener(v->host.browse.allTracks());
            }
            for(int i=0;i<Math.min(rows,host.visible.size());i++){
                final int at=i;
                LinearLayout track=host.add(body,host.trackRow(i,null),F,Art.blood?66:76);
                track.setOnClickListener(v->host.now.choose(host.visible,at));
            }
        }
        if(host.entityHero!=null){
            LinearLayout wave=host.entityHero.waveCard();
            if(wave!=null)host.add(body,wave,F,W);
        }
        surface=host.add(body,host.col(),F,W);
        state=host.add(body,host.txt("",14,630,DIM),F,W);host.inset(state,18,16);
        state.setOnClickListener(v->{
            if(!attached())return;
            if(on("offline")){host.toast("Включён офлайн-режим");return;}
            data.error="";fill(true);
        });
        host.scroll.setOnScrollChangeListener((v,x,y,prev,old)->fill(false));
        body.post(()->fill(false));
    }
    private void compact(){
        FrameLayout top=host.add(body,new FrameLayout(host),F,134);host.inset(top,16,5);
        FrameLayout banner=host.layer(top,new FrameLayout(host),F,F,0,0,0);
        banner.setBackground(rounded(0xff24020a,dp(22)));banner.setClipToOutline(true);
        host.layer(banner,new Art(host,"tile",MARK,0),F,F,0,0,0);
        LinearLayout inner=host.layer(banner,host.row(),F,F,0,0,0);host.inset(inner,16,10);
        LinearLayout words=host.add(inner,host.col(),0,W,1);
        name=host.add(words,host.txt("",27,840,WHITE),F,W);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);
        host.spacer(words,5);
        info=host.add(words,host.txt("",13,620,WHITE),F,W);info.setMaxLines(2);info.setEllipsize(TextUtils.TruncateAt.END);
        host.spacer(inner,10);
        int size=host.getResources().getConfiguration().screenWidthDp>=360?84:70;
        photo=host.add(inner,new CoverView(host),size,size);bindPhoto();
        host.hit(banner,"","Об исполнителе");banner.setOnClickListener(v->host.catalog.biography());
        LinearLayout controls=host.add(body,host.row(),F,62);host.inset(controls,16,6);
        TextView wave=host.add(controls,host.button("","Моя волна"),0,46,1);
        wave.setTextSize(14);wave.setOnClickListener(v->host.wave("artist:"+data.id));
        host.spacer(controls,8);
        TextView follow=host.add(controls,host.button("","Коллекция"),0,46,1);
        follow.setTextSize(14);follow.setTextColor(PAPER);follow.setBackground(rounded(PANEL,dp(23)));
        follow.setOnClickListener(v->host.browse.favorite(true));
        host.spacer(controls,6);
        host.add(controls,host.icon("menu","entityDetails","Действия с исполнителем",PAPER,20),46,46);
    }
    private void bindPhoto(){
        if(host.entityHero!=null){
            host.entityHero.bindArtist();
            if(!"Исполнитель".equals(data.profile.title))host.browse.title=host.heading=data.profile.title;
            return;
        }
        name.setText(data.profile.title);info.setText(data.profile.sub);
        data.profile.bind(photo,200);
        if(!"Исполнитель".equals(name.getText().toString()))host.browse.title=host.heading=data.profile.title;
    }
    private void playlists(Landing.Def def){
        FrameLayout row=host.add(surface,new FrameLayout(host),F,96);
        Art icon=host.layer(row,new Art(host,"landing",WHITE,28),64,64,0,16,16);
        icon.setBackground(rounded(0xfffc3f1d,dp(32)));
        int width=host.contentWidth()-150;
        host.layer(row,host.one(def.title,17,500,PAPER),width,22,0,96,26).setGravity(Gravity.TOP);
        host.layer(row,host.one(data.profile.title,15,400,DIM),width,22,0,96,50).setGravity(Gravity.TOP);
        host.layer(row,new Art(host,"right",DIM,24),24,24,0,host.contentWidth()-44,36);
        host.hit(row,"",def.title+". "+data.profile.title);
        row.setOnClickListener(v->{if(attached())host.browse.showCards(def.items,"Плейлисты");});
    }
    private void biography(){
        int width=host.contentWidth()>560?320:host.contentWidth()-32;
        int height=Math.round(width*.9f);
        FrameLayout row=host.add(surface,new FrameLayout(host),F,height+32);
        FrameLayout tile=host.layer(row,new FrameLayout(host),width,height,0,16,16);
        tile.setBackground(rounded(0xff333333,dp(16)));tile.setClipToOutline(true);
        if(Artwork.visible()&&!data.profile.cover.isEmpty()){
            CoverView face=host.layer(tile,new CoverView(host),F,F,0,0,0);
            data.profile.bind(face,600);face.setScaleType(ImageView.ScaleType.CENTER_CROP);
            face.setClipToOutline(false);
        }
        View tint=host.layer(tile,new View(host),F,Math.round(height*.4f),Gravity.BOTTOM,0,0);
        tint.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0,0xb3000000}));
        host.layer(tile,host.one("Об исполнителе",22,700,WHITE),width-32,32,0,20,height-72).setGravity(Gravity.TOP);
        host.layer(tile,host.one("Ещё",15,400,0x99ffffff),width-32,24,0,20,height-40).setGravity(Gravity.TOP);
        host.hit(tile,"","Об исполнителе. Ещё");
        tile.setOnClickListener(v->{if(attached())host.browse.biography(data.bio);});
    }
    private void release(Landing.Def def){
        Browse.Entry item=def.items.get(0);
        LinearLayout row=host.add(surface,host.row(),F,W);host.inset(row,18,13);
        CoverView icon=host.add(row,new CoverView(host),74,74);item.bind(icon,200);host.spacer(row,14);
        LinearLayout words=host.add(row,host.col(),0,W,1);
        host.add(words,host.one(def.title,13,735,MARK),F,22);
        host.add(words,host.one(item.title,17,820,PAPER),F,26);
        host.add(words,host.one(item.sub,13,530,DIM),F,22);
        host.add(row,new Art(host,"right",DIM,18),29,37);
        host.hit(row,"",def.title+", "+item.title);row.setOnClickListener(v->host.browse.openEntry(item));
    }
    private void fill(boolean force){
        if(!attached())return;
        while(shown<data.blocks.size()){
            Landing.Def def=data.blocks.get(shown);
            if(!def.complete)break;
            shown++;
            if(!blood&&"artistMixes".equals(def.uri)){
                if(!def.items.isEmpty())playlists(def);
                if(!data.bio.isEmpty())biography();
                continue;
            }
            if(def.items.isEmpty())continue;
            if(blood&&"artistRelease".equals(def.uri))release(def);
            else host.landing.shelf(def,surface,false);
        }
        if(shown>=data.blocks.size()){state.setVisibility(View.GONE);return;}
        if(!data.error.isEmpty()){
            state.setText(data.error+"\nПовторить");state.setTextColor(MARK);return;
        }
        if(on("offline")){state.setText("Включён офлайн-режим");return;}
        state.setTextColor(DIM);
        if(data.fetching){state.setText("Загружаем разделы…");return;}
        if(!force&&shown>=3&&(on("eco")||state.getTop()>host.scroll.getScrollY()+host.scroll.getHeight()+dp(190))){
            state.setText("Больше об исполнителе");return;
        }
        Landing.Def next=data.blocks.get(0).complete?data.blocks.get(shown):data.blocks.get(0);
        data.fetching=true;state.setText("Загружаем разделы…");
        fetch(data,next);
    }
    private static String read(Data d,String kind)throws Exception{
        byte[] raw=Net.bytes(kind,d.id,"");
        return Net.decode(kind,raw);
    }
    private static List<Browse.Entry> readEntries(Data d,Landing.Def part)throws Exception{
        String raw;
        try{raw=read(d,part.uri);}
        catch(Net.Status s){if(s.code!=404&&s.code!=410)throw s;raw="";}
        if(part.uri.equals("artistPopular")&&raw.isEmpty())raw=read(d,"artistStudio");
        Set<String> seen=new HashSet<>();
        List<Browse.Entry> out=new ArrayList<>();
        for(String line:raw.split("\n")){
            Browse.Entry e=Browse.Entry.from(line.split("\t",-1));
            if(e!=null&&seen.add(e.type+"/"+e.scope+"/"+e.id))out.add(e);
        }
        return out;
    }
    private static void fetch(Data d,Landing.Def part){
        Net.async(d.epoch,()->{
            List<Browse.Entry> items=Collections.emptyList();
            String failure="";
            String[] brief=null;
            try{items=readEntries(d,part);}
            catch(Net.Status s){if(s.code!=404&&s.code!=410)failure=s.hint;}
            catch(Exception e){failure=Net.explain(e);}
            if("artistSummary".equals(part.uri)&&failure.isEmpty()&&d.epoch==Net.epoch){
                try{brief=Net.decode("artistBrief",Net.bytes("artistInfo",d.id,"")).split("\t",-1);}
                catch(Exception unavailable){Journal.operation("optional_data_unavailable","artistBrief",0);}
            }
            final String[] metadata=brief;
            final String message=failure;
            final List<Browse.Entry> found=items;
            Net.ui.post(()->{
                if(Net.epoch!=d.epoch)return;
                d.fetching=false;d.error=message;
                boolean header=part==d.blocks.get(0);
                if(message.isEmpty()){
                    if(header&&!found.isEmpty()&&found.get(0).id.equals(d.id))d.profile=found.get(0);
                    if(header&&metadata!=null&&metadata.length==2){
                        d.likeCount=metadata[0];d.bio=metadata[1];
                    }
                    part.items.addAll(found);part.complete=true;
                }
                ArtistPage page=d.shown.get();
                if(page==null||!page.attached())return;
                if(header)page.bindPhoto();
                page.body.post(()->page.fill(false));
            });
        });
    }
}
