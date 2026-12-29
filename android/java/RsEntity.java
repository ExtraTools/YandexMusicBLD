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
    private TextView title,credit,caption,listenLabel,favoriteLabel;
    private Art transport,heart,hide;
    private String favType(){return artist?"artist":album?"album":"list";}
    private String ownerKey(){return artist||album?"":b.ownList()?Net.uid():b.owner;}
    void loadMarks(){
        if(h.entityHero!=this||!h.active)return;
        RsFavorites.refresh(favType());
        if(artist)RsFavorites.refresh("muted");
    }
    private void state(Art glyph,boolean active,boolean busy,String description){
        View holder=(View)glyph.getParent();
        holder.setSelected(active);holder.setEnabled(!busy);
        if(!description.contentEquals(holder.getContentDescription()==null?"":holder.getContentDescription()))
            holder.setContentDescription(description);
    }
    void refreshMarks(){
        if(h.entityHero!=this||heart==null)return;
        String type=favType(),id=b.entityId,owner=ownerKey();
        boolean saved=RsFavorites.has(type,id,owner),busy=RsFavorites.busy(type,id,owner);
        int ink=overlay()?(artist?WHITE:CREAM):PAPER;
        heart.reaction(saved?"liked":"like",saved?(overlay()?ACCENT:MARK):ink);
        String count=favoriteLabel.getText().toString();
        state(heart,saved,busy,(saved?"Убрать из коллекции":"В коллекцию")+(count.isEmpty()?"":". "+count));
        if(hide!=null){
            boolean muted=RsFavorites.has("muted",id,"");
            hide.reaction("dislike",muted?ACCENT:ink);
            state(hide,muted,busy,muted?"Вернуть в рекомендации":"Не нравится");
        }
    }
    void refresh(){
        refreshMarks();
        if(transport==null||listenLabel==null)return;
        boolean playing=Playback.playing();
        transport.transport(playing);listenLabel.setText(playing?"Пауза":"Слушать");
        ((View)transport.getParent()).setContentDescription(listenLabel.getText());
    }
    private ImageView image;
    private View shade;
    private boolean solid,albumTint;
    private final ViewTreeObserver.OnScrollChangedListener trackScroll=this::scroll;

    static boolean accepts(Main m){
        return !blood&&"listing".equals(m.page)&&(m.browse.hasArtist()||m.browse.hasRecord());
    }
    boolean overlay(){return artist||album;}
    RsEntity(Main m){
        h=m;b=m.browse;artist=b.hasArtist();album=b.entity.equals("album");images=Artwork.visible();
        // RS measures the hero against the entire PageView. The dock
        // shortens the scrolling viewport but not the artist photograph.
        int room=h.viewport(true)+Math.round((h.root.getPaddingTop()+h.root.getPaddingBottom())/
            h.getResources().getDisplayMetrics().density);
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
        toolbar(offset>dp(height-96)-h.root.getPaddingTop());
    }
    private void toolbar(boolean raised){
        if(raised==solid)return;
        solid=raised;
        LinearLayout bar=h.header;
        int ink=solid?PAPER:WHITE;bar.removeAllViews();
        if(solid)bar.setBackgroundColor(INK);
        else bar.setBackground(gradient(0xa6000000,0x00000000));
        h.add(bar,h.icon("back","back","Назад",ink,22),48,48);
        // PageView reserves equal slots on both sides of nested titles,
        // even on playlists with no search action at the trailing edge.
        h.spacer(bar,4);
        caption=h.add(bar,h.one(raised?b.title:"",22,800,ink),0,F,1);
        caption.setGravity(Gravity.CENTER);caption.setLetterSpacing(0);
        if(raised&&caption.getPaint().measureText(b.title)>dp(h.contentWidth()-112)){
            caption.setSingleLine(false);caption.setMaxLines(2);caption.setTextSize(16);
            caption.setEllipsize(TextUtils.TruncateAt.END);
        }
        if(overlay()){
            h.add(bar,h.icon("search","search","Поиск",ink,22),48,48);
            h.spacer(bar,4);
        }else h.spacer(bar,52);
        caption.setOnLongClickListener(v->{h.act("entityDetails");return true;});
        if(raised){
            caption.setContentDescription(b.title+". Действия");
            caption.setOnClickListener(v->h.act("entityDetails"));
        }
    }
    private static GradientDrawable gradient(int... colors){
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors);
    }
    private void palette(int rgb){
        // Slint's factor is the share of the receiver, Main.mix weights
        // the second argument. Keep the brighter end below the title.
        if(album)banner.setBackground(gradient(Main.mix(0xff121118,rgb,.38f),Main.mix(0xff121118,rgb,.75f)));
        if(artist){
            int color=Main.mix(0xff100e17,rgb,.53f);
            banner.setBackgroundColor(color);
            if(shade!=null){
                int width=dp(Math.max(1,height*55/100));
                int[] stops={color&0x00ffffff,(color&0x00ffffff)|0xd9000000,color};
                android.graphics.drawable.ShapeDrawable mask=new android.graphics.drawable.ShapeDrawable(
                    new android.graphics.drawable.shapes.RectShape());
                mask.getPaint().setShader(new LinearGradient(0,0,0,width,stops,new float[]{0f,.45f,1f},Shader.TileMode.CLAMP));
                shade.setBackground(mask);
            }
        }
    }
    private ImageView photo(){
        return new CoverView(h){
            @Override public void setImageBitmap(Bitmap bitmap){
                super.setImageBitmap(bitmap);
                if(albumTint||(!album&&!artist)||bitmap==null||bitmap.isRecycled()||bitmap.getConfig()==Bitmap.Config.HARDWARE)return;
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
        int base=0xff3d3743;
        if(album)for(Track entry:results){
            String shade=entry.look(0);
            if(shade.length()!=6)continue;
            try{base=Color.parseColor("#"+shade);albumTint=true;break;}
            catch(IllegalArgumentException invalid){/* try the next track, then the cover */}
        }
        palette(base);
        if(artist)artist();else record();
        strip();refreshMarks();
        if(album&&b.record!=null&&b.record.spoken())spokenSections(b.record);
    }
    private void spokenSections(RecordCard card){
        String[] tabs=call("spokenTabs","count",results.size(),"label",card.label).split("\t",-1);
        if(tabs.length!=2)return;
        HorizontalScrollView bar=h.add(h.body,new HorizontalScrollView(h),F,52);
        bar.setHorizontalScrollBarEnabled(false);
        bar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout row=h.row();h.inset(row,16,2);
        bar.addView(row,new FrameLayout.LayoutParams(W,F));
        for(int i=0;i<tabs.length;i++){
            boolean about=i==1,selected=card.showAbout==about;
            if(about)h.spacer(row,8);
            TextView tab=h.add(row,h.one(tabs[i],15,500,selected?INK:PAPER),W,48);
            h.inset(tab,18,0);tab.setGravity(Gravity.CENTER);
            tab.setBackground(rounded(selected?STRONG:PANEL,dp(24)));
            tab.setSelected(selected);
            h.hit(tab,"",tabs[i]);tab.setTag(about?"series-about":"series-content");
            tab.setOnClickListener(v->{
                if(card.showAbout==about||b.record!=card||h.entityHero!=this||!h.active)return;
                int y=h.list==null?h.scroll.getScrollY():h.list.getChildCount()==0?0:
                    h.list.getFirstVisiblePosition()==0?-h.list.getChildAt(0).getTop():dp(height);
                y=Math.max(0,Math.min(y,dp(height-56)));
                card.showAbout=about;
                // The first item of the virtual list is the hero. About uses
                // a ScrollView. Keep the same pixel offset in both directions.
                h.positions.put(h.page,about?y:0);
                h.offsets.put(h.page,about?0:-y);
                h.draw();
            });
            if(selected)bar.post(()->{if(h.entityHero==this)bar.scrollTo(Math.max(0,tab.getRight()+dp(16)-bar.getWidth()),0);});
        }
        if(card.showAbout){
            TextView description=h.add(h.body,h.txt(card.about(),16,500,PAPER),F,W);
            description.setPadding(dp(16),0,dp(16),dp(16));
            description.setTextIsSelectable(true);
        }
    }
    private void artist(){
        if(images)image=h.layer(banner,photo(),F,F,0,0,0);
        shade=h.layer(banner,new View(h),F,height*55/100,Gravity.BOTTOM,0,0);
        palette(0xff3d3743);
        title=h.layer(banner,h.one("",Math.min(40,h.contentWidth()/9f),900,WHITE),F,50,0,0,height-186);
        Typeface face=RsResources.type(900,true);
        if(face!=null)title.setTypeface(face);
        title.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);title.setLetterSpacing(0);h.inset(title,16,0);
        LinearLayout row=h.layer(banner,h.row(),F,20,0,0,height-136);
        row.setGravity(Gravity.CENTER);h.inset(row,16,0);
        h.add(row,new Art(h,"listeners",WHITE,16),16,16);h.spacer(row,6);
        credit=h.add(row,h.one("",15,500,WHITE),W,20);credit.setMaxWidth(dp(h.contentWidth()-60));
        h.hit(title,"","Об исполнителе");title.setOnClickListener(v->h.catalog.biography());
        bindArtist();
    }
    void bindArtist(){
        Browse.Entry data=b.artist.profile;
        if(data.scope.length()==6){
            try{palette(Color.parseColor("#"+data.scope));albumTint=true;}
            catch(IllegalArgumentException none){/* fall back to the cover */}
        }
        title.setText(data.title);credit.setText("Исполнитель".equals(data.sub)||data.sub.startsWith("В коллекциях")?"":data.sub);
        if(favoriteLabel!=null)favoriteLabel.setText(b.artist.likeCount);
        ((View)credit.getParent()).setVisibility(credit.getText().length()==0?View.GONE:View.VISIBLE);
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
        title.setOnLongClickListener(v->{h.act("entityDetails");return true;});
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
        if(!album){
            String count=call("recordCount","total",results.size());
            if(!count.isEmpty())text=card.credit.isEmpty()?count:card.credit+" · "+count;
        }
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
            String hint=label;
            if(action.equals("favorite"))label=artist?b.artist.likeCount:b.record.likeCount;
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
            holder.setTag("entity-"+(play?"listen":action));
            if(action.equals("favorite")){favoriteLabel=word;heart=glyph;}
            if(action.equals("hide"))hide=glyph;
            if(play&&action.equals("play")){transport=glyph;listenLabel=word;}
            final String click=action;
            h.hit(holder,"",label.isEmpty()?hint:action.equals("favorite")?hint+". "+label:label);holder.setOnClickListener(v->press(click));
            if(play&&!artist&&h.visible.isEmpty()){holder.setEnabled(false);holder.setAlpha(.45f);}
        }
    }
    private void press(String key){
        if(h.entityHero!=this||!h.active)return;
        switch(key){
            case "favorite":RsFavorites.toggle(h,favType(),b.entityId,ownerKey());break;
            case "artistWave":h.wave("artist:"+b.entityId);break;
            case "hide":RsFavorites.toggle(h,"muted",b.entityId,"");break;
            case "trailer":h.catalog.trailer();break;
            case "share":h.catalog.share();break;
            case "edit":h.act("listSettings");break;
            case "download":h.act("saveAll");break;
            default:h.act(key);break;
        }
    }
}
