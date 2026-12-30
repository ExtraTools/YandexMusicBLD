package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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
    private static final int CREAM=0xfffffbe6,HERO_END=0xff16151b,TAIL=32;
    private final Main h;
    private final Browse b;
    private final boolean artist,album;
    private final int height,artSize,top,cell,gap;
    private final boolean across;
    private final int artLeft,infoLeft,infoWidth,infoTop;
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
        String count=artist?b.artist.likeCount:b.record.likeCount;
        String caption=count.isEmpty()?(saved?"В коллекции":"Нравится"):count;
        if(!caption.contentEquals(favoriteLabel.getText()))favoriteLabel.setText(caption);
        state(heart,saved,busy,(saved?"Убрать из коллекции":"В коллекцию")+(count.isEmpty()?"":". "+count));
        if(hide!=null){
            boolean muted=RsFavorites.has("muted",id,"");
            hide.reaction("dislike",muted?ACCENT:ink);
            state(hide,muted,busy,muted?"Вернуть в рекомендации":"Не нравится");
        }
    }
    private String listenAction;
    private Track listenTrack;
    private long listenRevision;
    void refresh(){
        refreshMarks();
        if(transport==null||listenLabel==null)return;
        if(listenTrack!=current()||listenRevision!=lineupRevision){
            listenTrack=current();listenRevision=lineupRevision;
            listenAction=h.listAction()[1];
        }
        boolean playing="play".equals(listenAction)&&Playback.playing();
        String text=playing?"Пауза":"Слушать";
        if(text.contentEquals(listenLabel.getText()))return;
        transport.transport(playing);listenLabel.setText(text);
        ((View)transport.getParent()).setContentDescription(text);
    }
    private ImageView image;
    private String boundCover="";
    private View shade;
    private boolean solid,albumTint;
    private int lastPalette;
    private Art back,search;
    private ColorDrawable headerFill;
    private GradientDrawable headerEdge;
    private int headerLevel=-1,paperLevel=-1;
    private final ViewTreeObserver.OnScrollChangedListener trackScroll=this::scroll;

    static boolean accepts(Main m){
        return "listing".equals(m.page)&&(m.browse.hasArtist()||m.browse.hasRecord());
    }
    boolean overlay(){return artist||album;}
    RsEntity(Main m){
        h=m;b=m.browse;artist=b.hasArtist();album=b.entity.equals("album");images=Artwork.visible();
        int inset=Math.round(h.root.getPaddingTop()/h.getResources().getDisplayMetrics().density);
        int room=h.viewport(true)+Math.round((h.root.getPaddingTop()+h.root.getPaddingBottom())/
            h.getResources().getDisplayMetrics().density);
        buttons=call("entityLayout","kind",b.entity,"image",images?1:0,"width",h.contentWidth(),"height",room,
            "viewport",Math.max(1,h.viewport(true)+inset-h.pageInset()),"inset",inset,
            "single",results.size()==1&&b.record!=null&&!b.record.spoken()?1:0).split("\n");
        String[] x=buttons[0].split("\t");
        height=Integer.parseInt(x[0]);artSize=Integer.parseInt(x[1]);top=Integer.parseInt(x[2]);
        cell=Integer.parseInt(x[3]);gap=Integer.parseInt(x[4]);
        across=x.length==9;
        artLeft=across?Integer.parseInt(x[5]):0;
        infoLeft=across?Integer.parseInt(x[6]):0;
        infoWidth=across?Integer.parseInt(x[7]):F;
        infoTop=across?Integer.parseInt(x[8]):0;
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
        if(h.entityHero!=this||title==null||!overlay())return;
        // A restored list can skip measuring an off-screen hero entirely.
        if(h.list!=null&&h.list.getFirstVisiblePosition()>0){header(255,255);return;}
        if(title.getHeight()==0)return;
        int offset=h.scroll.getScrollY();
        if(h.list!=null&&h.list.getChildCount()>0)offset=-h.list.getChildAt(0).getTop();
        // Fold as the actual heading passes under the toolbar. Waiting for
        // the end of the artwork lets the action buttons slide over Back.
        int edge=offset+h.header.getHeight()-banner.getTop();
        // The controls still sit on dark art in light mode. Follow the
        // actual transition to paper below them, rather than flashing a
        // white strip above the action row as the title folds.
        header(fadeLevel(edge-title.getTop(),title.getHeight()),
            light?fadeLevel(edge-banner.getHeight(),dp(TAIL)):0);
    }
    private static int fadeLevel(int pixels,int span){
        float t=Math.max(0,Math.min(1,pixels/(float)span));
        return Math.round(255*t*t*(3-2*t));
    }
    private void header(int level,int paper){
        if(level==headerLevel&&paper==paperLevel)return;
        boolean raised=level>153;
        if(headerFill!=null){
            if(light&&paper!=paperLevel){
                int tone=Main.mix(HERO_END,INK,paper/255f);
                headerFill.setColor(tone);headerEdge.setTint(tone);
                boolean darkIcons=paper>112;
                if(paperLevel<0||darkIcons!=(paperLevel>112)){
                    int tint=darkIcons?PAPER:WHITE;
                    back.tint(tint);search.tint(tint);caption.setTextColor(tint);
                    if(h.entityHero==this&&h.active&&h.root.getPaddingTop()>0)
                        h.systemBarStyle(false,!darkIcons);
                }
            }
            // Share one opacity at the join, including in the light theme.
            // Mutating alpha also avoids rebuilding shaders while scrolling.
            headerFill.setAlpha(level);
            headerEdge.setAlpha(level);
        }
        headerLevel=level;paperLevel=paper;
        float opacity=Math.max(0,(level-153)/102f);
        if(title!=null&&overlay())title.setAlpha(Math.max(0,1-2*opacity));
        caption.setAlpha(opacity);
        caption.setVisibility(raised?View.VISIBLE:View.INVISIBLE);
        if(raised!=solid){
            solid=raised;
            caption.setClickable(solid);caption.setLongClickable(solid);
            caption.setImportantForAccessibility(raised?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
    }
    private void toolbar(boolean raised){
        LinearLayout bar=h.header;
        int ink=raised?PAPER:WHITE;
        if(raised)bar.setBackgroundColor(INK);
        else{
            headerFill=new ColorDrawable(INK);
            bar.setBackground(new LayerDrawable(new Drawable[]{gradient(0xa6000000,0),headerFill}));
            // The hero passes under a floating toolbar. Extend its bottom
            // colour gently over the list once the title has folded.
            FrameLayout host=(FrameLayout)bar.getParent();
            View edge=h.layer(host,new View(h),F,23,Gravity.TOP,0,0);
            ((FrameLayout.LayoutParams)edge.getLayoutParams()).topMargin=bar.getLayoutParams().height;
            int rgb=INK&0xffffff;
            edge.setBackground(headerEdge=gradient(INK,0xc5000000|rgb,0x45000000|rgb,rgb));
            edge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        back=h.add(bar,h.icon("back","back","Назад",ink,22),48,48);
        h.spacer(bar,4);
        String label=overlay()?b.title:"Плейлист";
        caption=h.add(bar,h.one(label,22,800,PAPER),0,F,1);
        caption.setGravity(Gravity.CENTER);caption.setLetterSpacing(0);
        if(caption.getPaint().measureText(label)>dp(h.contentWidth()-112)){
            caption.setSingleLine(false);caption.setMaxLines(2);caption.setTextSize(16);
            caption.setEllipsize(TextUtils.TruncateAt.END);
        }
        if(overlay()){
            search=h.add(bar,h.icon("search","search","Поиск",ink,22),48,48);
            h.spacer(bar,4);
        }else{
            h.add(bar,h.icon("menu","entityDetails","Действия с плейлистом",ink,22),48,48);
            h.spacer(bar,4);
        }
        caption.setContentDescription(b.title+". Действия");
        caption.setOnLongClickListener(v->{h.act("entityDetails");return true;});
        caption.setOnClickListener(v->h.act("entityDetails"));
        header(raised?255:0,0);
    }
    private static GradientDrawable gradient(int... colors){
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors);
    }
    private void palette(int rgb){
        if(rgb==lastPalette)return;
        lastPalette=rgb;
        if(album){
            // A bright cover must not turn the title and controls grey on grey.
            int hi=Math.max(Color.red(rgb),Math.max(Color.green(rgb),Color.blue(rgb)));
            float strength=Math.min(.70f,96f/Math.max(1,hi));
            int sky=Main.mix(0xff101016,rgb,strength*.62f);
            int glow=Main.mix(0xff0f0f15,rgb,strength);
            int base=Main.mix(0xff09090c,rgb,strength*.22f);
            int end=light?HERO_END:INK;
            int[] stops={sky,glow,base,end};
            android.graphics.drawable.ShapeDrawable background=fade(dp(height),stops,new float[]{0f,.31f,.70f,1f});
            backdrop(banner,background,false);
        }
        if(artist){
            int color=Main.mix(0xff100e17,rgb,.53f);
            // The profile can have listeners and albums but no photograph.
            // Use one calm pool of light, never an unrelated album sleeve.
            int accent=Main.mix(rgb,0xffad4359,.38f);
            GradientDrawable field=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Main.mix(0xffcc6065,accent,.65f),Main.mix(color,accent,.59f),color,0xff100f19});
            field.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            field.setGradientCenter(.39f,.29f);
            field.setGradientRadius(dp(Math.max(height*.61f,h.contentWidth()*.77f)));
            field.setDither(true);
            backdrop(banner,field,false);
            if(shade!=null){
                int pixels=dp(Math.max(1,across?height:height*62/100));
                int end=light?HERO_END:INK;
                int tint=color&0x00ffffff;
                // Keep the face bright, darken behind the text, then carry
                // the cover's hue all the way into the page background.
                int[] stops=across?
                    new int[]{tint|0x30000000,tint|0x72000000,tint|0xb0000000,
                        Main.mix(color,end,.49f),Main.mix(color,end,.88f),end}:
                    new int[]{tint,tint|0x59000000,tint|0xdc000000,
                        Main.mix(color,end,.44f),Main.mix(color,end,.88f),end};
                backdrop(shade,fade(pixels,stops,new float[]{0f,.22f,.45f,.68f,.89f,1f}),true);
            }
        }
    }
    private static android.graphics.drawable.ShapeDrawable fade(int pixels,int[] colors,float[] at){
        android.graphics.drawable.ShapeDrawable fill=new android.graphics.drawable.ShapeDrawable(
            new android.graphics.drawable.shapes.RectShape());
        Paint brush=fill.getPaint();brush.setDither(true);
        brush.setShader(new LinearGradient(0,0,0,pixels,colors,at,Shader.TileMode.CLAMP));
        return fill;
    }
    private ImageView photo(){
        return new CoverView(h){
            @Override void pendingImage(){
                // This hero stays bound to one artist. A newer portrait can
                // arrive after a thumbnail or while the summary is loading.
                if(!artist||!(getDrawable() instanceof android.graphics.drawable.BitmapDrawable))super.pendingImage();
            }
            @Override public void setImageDrawable(android.graphics.drawable.Drawable drawable){
                // Failed portraits retain the same backdrop as a missing photo.
                if(artist&&drawable instanceof Sleeve)return;
                super.setImageDrawable(drawable);
            }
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
        }.detail();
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
        if(!artist)palette(base);
        if(artist)artist();else record();
        strip();refreshMarks();
        if(overlay()&&light){
            // Preserve a dark background under the white action labels in
            // light mode. End the fade *below* them on the light surface.
            View tail=h.add(h.body,new View(h),F,TAIL);
            tail.setBackground(gradient(HERO_END,Main.mix(INK,HERO_END,.50f),INK));
        }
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
            if(selected)Gestures.firstLayout(bar,()->{if(h.entityHero==this)bar.scrollTo(Math.max(0,tab.getRight()+dp(16)-bar.getWidth()),0);});
        }
        if(card.showAbout){
            TextView description=h.add(h.body,h.txt(card.about(),16,500,PAPER),F,W);
            description.setPadding(dp(16),dp(12),dp(16),dp(16));
            description.setTextIsSelectable(true);
        }
    }
    private void artist(){
        if(images)image=h.layer(banner,photo(),F,F,0,0,0);
        shade=h.layer(banner,new View(h),F,across?F:height*62/100,Gravity.BOTTOM,0,0);
        palette(0xff3d3743);
        title=h.layer(banner,h.one("",Math.min(40,h.contentWidth()/9f),900,WHITE),
            infoWidth,across?40:50,0,infoLeft,across?infoTop:height-186);
        Typeface face=RsResources.type(900,true);
        if(face!=null)title.setTypeface(face);
        title.setGravity(Gravity.CENTER);title.setLetterSpacing(0);h.inset(title,16,0);
        title.setAutoSizeTextTypeUniformWithConfiguration(19,across?30:Math.max(20,Math.min(40,h.contentWidth()/9)),1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        LinearLayout row=h.layer(banner,h.row(),infoWidth,across?26:20,0,infoLeft,across?infoTop+40:height-136);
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
        if(!data.title.contentEquals(title.getText()))title.setText(data.title);
        String sub="Исполнитель".equals(data.sub)||data.sub.startsWith("В коллекциях")?"":data.sub;
        if(!sub.contentEquals(credit.getText()))credit.setText(sub);
        if(favoriteLabel!=null)refreshMarks();
        ((View)credit.getParent()).setVisibility(credit.getText().length()==0?View.GONE:View.VISIBLE);
        if(!data.title.contentEquals(caption.getText()))caption.setText(data.title);
        caption.setContentDescription(data.title+". Действия");
        if(image!=null){
            if(!data.cover.isEmpty()&&!data.cover.equals(boundCover)){
                boundCover=data.cover;data.bind(image,600);
            }
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setClipToOutline(false);image.setBackgroundColor(Color.TRANSPARENT);
        }
    }
    private void record(){
        RecordCard card=b.record;
        if(!album&&artSize>0){
            int color=(PAPER&0x00ffffff)|0x26000000;
            GradientDrawable glow=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{color,color&0x00ffffff});
            glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            glow.setGradientCenter(across?(artLeft+artSize*.5f)/h.contentWidth():.5f,across?.5f:120f/height);
            glow.setGradientRadius(dp(208));banner.setBackground(glow);
        }
        if(artSize>0){
            image=h.layer(banner,photo(),artSize,artSize,across?Gravity.START:Gravity.CENTER_HORIZONTAL,
                artLeft,across?top+(height-top-artSize)/2:top);
            card.art(h,image,600);
            image.setBackground(rounded(0x15ffffff,dp(album?22:18)));image.setClipToOutline(true);
            if(album){
                image.setElevation(dp(6));
                image.setForeground(panel(0,22,0x24ffffff));
            }
            h.hit(image,"","Обложка и описание");image.setOnClickListener(v->card.details(h));
        }
        title=h.layer(banner,h.one(card.title,album?30:26,800,album?CREAM:PAPER),
            infoWidth,across?36:40,0,infoLeft,across?infoTop:height-(album?188:184));
        title.setGravity(Gravity.CENTER);h.inset(title,16,0);
        title.setAutoSizeTextTypeUniformWithConfiguration(across?16:18,across||!album?26:30,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        title.setOnClickListener(v->card.details(h));
        title.setOnLongClickListener(v->{h.act("entityDetails");return true;});
        LinearLayout row=h.layer(banner,h.row(),infoWidth,across?38:32,0,infoLeft,across?infoTop+36:height-(album?148:144));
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
        credit.setMaxWidth(dp(Math.max(100,(across?infoWidth:h.contentWidth())-(photo.isEmpty()?36:70))));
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
        tile.setOnClickListener(v->{if(h.entityHero==this&&h.active)h.wave(seed,b.title);});
        Gestures.protect(tile);return wrap;
    }
    private void strip(){
        int y=across?infoTop+74:height-(artist?108:album?104:110);
        int rowHeight=across?76:100;
        LinearLayout row=h.layer(banner,h.row(),infoWidth,rowHeight,0,infoLeft,y);row.setGravity(Gravity.CENTER);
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
            int fill=play?ACCENT:album?0x1fffffff:active?0x33ffffff:PANEL;
            LinearLayout holder=h.add(row,h.col(),cell,rowHeight);holder.setGravity(Gravity.CENTER_HORIZONTAL);
            int size=Math.min(across?48:album?58:64,cell-4);
            Art glyph=h.add(holder,new Art(h,icon,play?ON_ACCENT:ink,across?23:28),size,size);
            glyph.setBackground(album&&!play?panel(fill,size/2,0x1cffffff):rounded(fill,dp(size/2f)));
            h.spacer(holder,across?5:Math.max(0,Math.min(70,cell+2)-size));
            TextView word=h.add(holder,h.txt(label,cell<94?12:15,500,active?ink:DIM),F,0,1);
            word.setMaxLines(2);word.setGravity(Gravity.CENTER_HORIZONTAL);word.setEllipsize(TextUtils.TruncateAt.END);
            holder.setTag("entity-"+(play?"listen":action));
            if(action.equals("favorite")){
                favoriteLabel=word;heart=glyph;
                // A fetched count can replace the caption after the first
                // frame. Keep identical metrics on return with a cached count.
                word.setMaxLines(1);
                word.setAutoSizeTextTypeUniformWithConfiguration(11,cell<94?12:15,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            }
            if(across||h.lineBox(14)>14){
                word.setMaxLines(1);
                word.setAutoSizeTextTypeUniformWithConfiguration(10,across?14:16,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            }
            if(action.equals("hide"))hide=glyph;
            if(play){
                transport=glyph;listenLabel=word;listenAction=action;
                listenTrack=current();listenRevision=lineupRevision;
            }
            final String click=action;
            h.hit(holder,"",label.isEmpty()?hint:action.equals("favorite")?hint+". "+label:label);
            holder.setOnClickListener(v->press(play?listenAction:click));
            if(play&&!artist&&h.visible.isEmpty()){holder.setEnabled(false);holder.setAlpha(.45f);}
        }
    }
    private void press(String key){
        if(h.entityHero!=this||!h.active)return;
        switch(key){
            case "favorite":RsFavorites.toggle(h,favType(),b.entityId,ownerKey());break;
            case "artistWave":h.wave("artist:"+b.entityId,b.title);break;
            case "hide":RsFavorites.toggle(h,"muted",b.entityId,"");break;
            case "trailer":h.catalog.trailer();break;
            case "share":h.catalog.share();break;
            case "edit":h.act("listSettings");break;
            case "download":h.act("saveAll");break;
            default:h.act(key);break;
        }
    }
}
