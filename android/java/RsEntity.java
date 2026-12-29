package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The layout of the RS artist, album and playlist headers comes from
 * Blood. The view owns its toolbar and the image request dies with the page. */
final class RsEntity {
    private static final int CREAM=0xfffffbe6;
    private final Main h;
    private final Browse b;
    private final boolean artist,album;
    private final int height,artSize,top,cell,gap;
    private final String[] buttons;
    private final boolean images;
    private FrameLayout banner;
    private TextView title,credit,caption,listenLabel;
    private Art transport;
    void refresh(){
        if(transport==null||listenLabel==null)return;
        boolean playing=Playback.playing();
        transport.transport(playing);listenLabel.setText(playing?"Пауза":"Слушать");
        ((View)transport.getParent()).setContentDescription(listenLabel.getText());
    }
    private ImageView image;
    private View shade;
    private boolean solid;
    private final ViewTreeObserver.OnScrollChangedListener trackScroll=this::scroll;

    static boolean accepts(Main m){
        return !blood&&"listing".equals(m.page)&&(m.browse.hasArtist()||m.browse.hasRecord());
    }
    boolean overlay(){return artist||album;}
    RsEntity(Main m){
        h=m;b=m.browse;artist=b.hasArtist();album=b.entity.equals("album");images=Artwork.visible();
        int room=h.viewport(true)-(h.sideNav()?0:64)-(h.showMini()?64:0);
        buttons=call("entityLayout","kind",b.entity,"image",images?1:0,"width",h.contentWidth(),"height",room).split("\n");
        String[] x=buttons[0].split("\t");
        height=Integer.parseInt(x[0]);artSize=Integer.parseInt(x[1]);top=Integer.parseInt(x[2]);
        cell=Integer.parseInt(x[3]);gap=Integer.parseInt(x[4]);
    }
    void install(){
        solid=overlay();toolbar(!solid);
        if(!overlay())return;
        LinearLayout bar=h.header;
        bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){v.getViewTreeObserver().addOnScrollChangedListener(trackScroll);}
            public void onViewDetachedFromWindow(View v){
                ViewTreeObserver tree=v.getViewTreeObserver();
                if(tree.isAlive())tree.removeOnScrollChangedListener(trackScroll);
            }
        });
        if(bar.isAttachedToWindow())bar.getViewTreeObserver().addOnScrollChangedListener(trackScroll);
    }
    private void scroll(){
        if(h.entityHero!=this||banner==null)return;
        int offset=h.scroll.getScrollY();
        if(h.list!=null){
            if(h.list.getFirstVisiblePosition()!=0)offset=dp(height);
            else if(h.list.getChildCount()>0)offset=-h.list.getChildAt(0).getTop();
        }
        toolbar(offset>dp(height-96));
    }
    private void toolbar(boolean raised){
        if(raised==solid)return;
        solid=raised;
        LinearLayout bar=h.header;
        int ink=solid?PAPER:WHITE;bar.removeAllViews();
        if(solid)bar.setBackgroundColor(INK);
        else bar.setBackground(gradient(0xa6000000,0x00000000));
        h.add(bar,h.icon("back","back","Назад",ink,22),48,48);
        caption=h.add(bar,h.txt(raised?b.title:"",18,800,ink),0,F,1);
        caption.setGravity(Gravity.CENTER);caption.setMaxLines(2);caption.setEllipsize(TextUtils.TruncateAt.END);
        if(!artist)h.add(bar,h.icon("search","listFilter","Поиск по списку",ink,21),46,48);
        h.add(bar,h.icon("menu","entityDetails","Ещё",ink,22),48,48);
    }
    private static GradientDrawable gradient(int... colors){
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors);
    }
    private void palette(int rgb){
        if(album)banner.setBackground(gradient(Main.mix(rgb,0xff121118,.38f),Main.mix(rgb,0xff121118,.75f)));
        if(artist){
            int color=Main.mix(rgb,0xff100e17,.53f);
            banner.setBackgroundColor(color);
            if(shade!=null)shade.setBackground(gradient(color&0x00ffffff,(color&0x00ffffff)|0xd9000000,color));
        }
    }
    private ImageView photo(){
        return new CoverView(h){
            @Override public void setImageBitmap(Bitmap bitmap){
                super.setImageBitmap(bitmap);
                if((!album&&!artist)||bitmap==null||bitmap.isRecycled()||bitmap.getConfig()==Bitmap.Config.HARDWARE)return;
                int r=0,g=0,b=0;
                for(int y=1;y<10;y+=2)for(int x=1;x<10;x+=2){
                    int value=bitmap.getPixel(bitmap.getWidth()*x/10,bitmap.getHeight()*y/10);
                    r+=Color.red(value);g+=Color.green(value);b+=Color.blue(value);
                }
                palette(Color.rgb(r/25,g/25,b/25));
            }
        };
    }
    void render(){
        banner=h.add(h.body,new FrameLayout(h),F,height);
        palette(0xff3d3743);
        if(artist)artist();else record();
        strip();
    }
    private void artist(){
        if(images)image=h.layer(banner,photo(),F,F,0,0,0);
        shade=h.layer(banner,new View(h),F,height*55/100,Gravity.BOTTOM,0,0);
        palette(0xff3d3743);
        title=h.layer(banner,h.one("",Math.min(40,h.contentWidth()/9f),900,WHITE),F,50,0,0,height-186);
        title.setGravity(Gravity.CENTER);h.inset(title,16,0);
        LinearLayout row=h.layer(banner,h.row(),F,22,0,0,height-136);
        row.setGravity(Gravity.CENTER);h.inset(row,16,0);
        h.add(row,new Art(h,"listeners",WHITE,16),21,20);h.spacer(row,5);
        credit=h.add(row,h.one("",15,500,WHITE),W,22);
        h.hit(title,"","Об исполнителе");title.setOnClickListener(v->h.catalog.biography());
        bindArtist();
    }
    void bindArtist(){
        Browse.Entry data=b.artist.profile;
        title.setText(data.title);credit.setText(data.sub);
        ((View)credit.getParent()).setVisibility(data.sub.isEmpty()?View.GONE:View.VISIBLE);
        if(solid)caption.setText(data.title);
        if(image!=null){
            data.bind(image,600);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setClipToOutline(false);image.setBackgroundColor(Color.TRANSPARENT);
        }
    }
    private void record(){
        RecordCard card=b.record;
        if(!album&&artSize>0){
            int color=(PAPER&0x00ffffff)|0x26000000;
            GradientDrawable glow=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{color,color&0x00ffffff});
            glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);glow.setGradientCenter(.5f,120f/height);
            glow.setGradientRadius(dp(208));banner.setBackground(glow);
        }
        if(artSize>0){
            image=h.layer(banner,photo(),artSize,artSize,Gravity.CENTER_HORIZONTAL,0,top);
            card.art(h,image,600);image.setBackground(rounded(0x20ffffff,dp(18)));image.setClipToOutline(true);
            h.hit(image,"","Обложка и описание");image.setOnClickListener(v->card.details(h));
        }
        title=h.layer(banner,h.one(card.title,album?30:26,800,album?CREAM:PAPER),F,album?40:32,0,0,height-(album?188:172));
        title.setGravity(Gravity.CENTER);h.inset(title,16,0);
        title.setOnClickListener(v->card.details(h));
        LinearLayout row=h.layer(banner,h.row(),F,32,0,0,height-(album?148:144));
        row.setGravity(Gravity.CENTER);h.inset(row,16,0);
        String photo="";
        if(album&&images&&!card.artist.isEmpty())for(Track t:results){
            if(card.artist.equals(t.artistId)&&!t.look(2).isEmpty()){photo=t.look(2);break;}
        }
        if(!photo.isEmpty()){
            CoverView face=h.add(row,new CoverView(h),24,24);Artwork.card(face,photo,100,true);h.spacer(row,8);
        }
        String text=card.credit.isEmpty()?card.line:card.credit;
        if(!card.credit.isEmpty()&&album&&card.line.contains(" · "))text+=card.line.substring(card.line.lastIndexOf(" · "));
        credit=h.add(row,h.one(text,album?16:15,500,album?CREAM:DIM),W,F);
        if(!card.artist.isEmpty()){
            h.hit(row,"","Исполнитель, "+text);
            row.setOnClickListener(v->b.listing("artist",card.artist,"",card.credit));
        }
    }
    LinearLayout waveCard(){
        if(!artist&&!album&&!Store.numeric(b.ownList()?Net.uid():b.owner))return null;
        final String caption="Моя волна по "+(artist?"артисту":album?"альбому":"плейлисту");
        final String seed=(artist?"artist:":album?"album:":"playlist:"+(b.ownList()?Net.uid():b.owner)+":")+b.entityId;
        LinearLayout wrap=h.col();h.inset(wrap,16,16);
        LinearLayout tile=h.add(wrap,h.row(),F,72);h.inset(tile,12,0);
        tile.setBackground(rounded(PANEL,dp(20)));
        Art badge=h.add(tile,new Art(h,"burst",ON_ACCENT,24),44,44);
        badge.setBackground(rounded(ACCENT,dp(22)));h.spacer(tile,12);
        LinearLayout words=h.add(tile,h.col(),0,W,1);
        h.add(words,h.one(caption,13,500,DIM),F,20);
        h.add(words,h.one(b.title,19,750,PAPER),F,26);
        if(h.contentWidth()>=340&&images&&!artist&&b.record!=null){
            h.spacer(tile,10);CoverView cover=h.add(tile,new CoverView(h),48,48);
            b.record.art(h,cover,100);
        }
        h.hit(tile,"",caption+". "+b.title);
        tile.setOnClickListener(v->{if(h.entityHero==this&&h.active)h.wave(seed);});
        Gestures.protect(tile);return wrap;
    }
    private void strip(){
        int y=height-(artist?108:album?104:110);
        LinearLayout row=h.layer(banner,h.row(),F,100,0,0,y);row.setGravity(Gravity.CENTER);
        for(int i=1;i<buttons.length;i++){
            String[] parts=buttons[i].split("\t");
            if(i!=1)h.spacer(row,gap);
            String action=parts[0],icon=parts[1],label=parts[2];
            boolean play=action.equals("listen"),active=overlay();
            if(play){
                String[] button=h.listAction();
                icon=button[0];action=button[1];label=icon.equals("pause")?"Пауза":"Слушать";
            }
            int ink=active?(artist?WHITE:CREAM):PAPER;
            int fill=play?ACCENT:active?0x33ffffff:PANEL;
            LinearLayout holder=h.add(row,h.col(),cell,100);holder.setGravity(Gravity.CENTER_HORIZONTAL);
            int size=Math.min(64,cell-4);
            Art glyph=h.add(holder,new Art(h,icon,play?ON_ACCENT:ink,28),size,size);
            glyph.setBackground(rounded(fill,dp(size/2f)));
            h.spacer(holder,Math.max(0,Math.min(70,cell+2)-size));
            TextView word=h.add(holder,h.txt(label,cell<94?12:15,500,active?ink:DIM),F,0,1);
            word.setMaxLines(2);word.setGravity(Gravity.CENTER_HORIZONTAL);word.setEllipsize(TextUtils.TruncateAt.END);
            if(play&&action.equals("play")){transport=glyph;listenLabel=word;}
            final String click=action;
            h.hit(holder,"",label);holder.setOnClickListener(v->press(click));
            if(play&&h.visible.isEmpty()){holder.setEnabled(false);holder.setAlpha(.45f);}
        }
    }
    private void press(String key){
        if(h.entityHero!=this||!h.active)return;
        switch(key){
            case "favorite":if(artist)b.favorite(true);else b.record.listFavorite(h);break;
            case "hide":h.catalog.hideArtist(b.entityId);break;
            case "trailer":h.catalog.trailer();break;
            case "share":h.catalog.share();break;
            case "edit":h.act("listSettings");break;
            case "download":h.act("saveAll");break;
            default:h.act(key);break;
        }
    }
}
