package app.local.yandexmusicbld;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Locale;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The non-square rows on the mobile overview page. The two scroll
 * positions belong to the shelf, not to the activity or its current tab. */
final class RsDiscovery {
    private final Main m;
    private final Landing.Def g;
    private final LinearLayout slot;
    private final ArrayList<Runnable> pictures=new ArrayList<>();
    private final ArrayList<TextView> chips=new ArrayList<>();
    RsDiscovery(Main host,Landing.Def group,LinearLayout parent){
        m=host;g=group;slot=parent;
    }
    boolean render(){
        if(g.kind.equals("LIKES_AND_HISTORY")){pair();return true;}
        if(g.kind.equals("SPECIAL")||g.kind.equals("EDITORIAL_PROMOTIONS")){promotions(false);return true;}
        if(g.lanes==null)return false;
        switch(g.kind){
            case "WAVES":case "SETS_BY_WAVES":vibeTabs();return true;
            case "NEW_RELEASES":case "EDITORIAL_NEW_RELEASES":releases();return true;
            case "ALBUM_PROMO":case "SIMPLE_ALBUM_PROMO":promotions(true);return true;
            default:return false;
        }
    }
    private void pair(){
        // A 320 dp phone leaves just 144 dp per shortcut. Give the
        // title enough room for both "История" and a two-line "Мне нравится".
        boolean narrow=m.contentWidth()<380;
        boolean stack=m.contentWidth()<m.lineBox(310);
        int cover=narrow?44:56,step=narrow?6:8,indent=cover+step+(narrow?9:12);
        LinearLayout row=m.add(slot,stack?m.col():m.row(),F,W);m.inset(row,16,0);
        for(int i=0;i<Math.min(2,g.items.size());i++){
            Browse.Entry e=g.items.get(i);
            FrameLayout box=m.add(row,new FrameLayout(m),stack?F:0,W,stack?0:1);
            box.setMinimumHeight(dp(84));
            int y=(84-cover)/2;
            m.layer(box,new View(m),cover,cover,0,step,y-3).setBackground(rounded(PANEL,dp(6)));
            if(Artwork.visible()&&!e.cover.isEmpty()){
                CoverView image=m.layer(box,new CoverView(m),cover,cover,0,0,y+3);
                bind(image,e.cover,112,6,PANEL);
            }else{
                Art icon=m.layer(box,new Art(m,e.id.equals("likes")?"like":"history",PAPER,22),cover,cover,0,0,y+3);
                icon.setBackground(rounded(RAISED,dp(6)));
            }
            LinearLayout words=m.layer(box,m.col(),F,W,Gravity.CENTER_VERTICAL,indent,0);
            words.setPadding(0,dp(3),dp(4),dp(3));
            boolean split=e.title.trim().contains(" ");
            TextView title=m.add(words,m.txt(e.title,17,600,PAPER),F,m.lineBox(split?40:23));
            title.setMaxLines(split?2:1);title.setEllipsize(TextUtils.TruncateAt.END);
            title.setLetterSpacing(0);
            title.setAutoSizeTextTypeUniformWithConfiguration(13,m.lineBox(17),1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            if(!e.sub.isEmpty()){
                TextView note=m.add(words,m.txt(e.sub,narrow?13:14,400,DIM),F,W);
                note.setMaxLines(2);note.setLetterSpacing(0);note.setEllipsize(TextUtils.TruncateAt.END);
            }
            m.hit(box,e.id,e.title+(e.sub.isEmpty()?"":". "+e.sub));
        }
        if(!stack&&g.items.size()==1)m.add(row,new View(m),0,1,1);
    }
    private HorizontalScrollView bar(LinearLayout parent,int height){
        HorizontalScrollView scroller=m.add(parent,new HorizontalScrollView(m),F,height);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);return scroller;
    }
    private LinearLayout lane(HorizontalScrollView bar,int left,int top,int right,int bottom){
        LinearLayout row=m.row();bar.addView(row,new FrameLayout.LayoutParams(W,F));
        row.setPadding(dp(left),dp(top),dp(right),dp(bottom));return row;
    }
    private static void bind(CoverView v,String source,int target,int radius,int placeholder){
        if(!source.isEmpty())Artwork.card(v,source,target,false);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(rounded(placeholder,dp(radius)));v.setClipToOutline(true);
    }
    // A wide screen can expose more than one release. Keep one neighbour
    // warm on each side and never start requests for detached shelves.
    private void watch(HorizontalScrollView bar,int stride){
        boolean[] bound=new boolean[pictures.size()];
        Runnable refresh=()->{
            if(!bar.isAttachedToWindow()||bar.getWidth()==0)return;
            int first=Math.max(0,bar.getScrollX()/dp(stride)-1);
            int end=Math.min(pictures.size(),(bar.getScrollX()+bar.getWidth())/dp(stride)+2);
            for(int i=first;i<end;i++)if(!bound[i]){bound[i]=true;pictures.get(i).run();}
        };
        bar.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            if(!bar.isAttachedToWindow())return;
            g.offset=x;refresh.run();
        });
        Runnable restore=()->{bar.scrollTo(g.offset,0);refresh.run();};
        bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){Gestures.firstLayout(v,restore);}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        if(bar.isAttachedToWindow())Gestures.firstLayout(bar,restore);
    }
    private void paintTabs(){
        for(int i=0;i<chips.size();i++){
            TextView chip=chips.get(i);boolean active=g.pane==i;
            if(chip.getBackground()!=null&&chip.isSelected()==active)continue;
            chip.setSelected(active);chip.setTextColor(active?PAPER:DIM);
            backdrop(chip,rounded(active?PANEL:Color.TRANSPARENT,dp(20)),true);
        }
    }
    private void vibeTabs(){
        HorizontalScrollView top=bar(slot,56);
        LinearLayout tabs=lane(top,16,12,16,4);
        if(!g.title.isEmpty()){
            TextView label=m.add(tabs,m.one(g.title,24,800,PAPER),W,F);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,Math.min(label.getTextSize(),dp(30)));
            label.setLetterSpacing(0);m.spacer(tabs,8);
            if(android.os.Build.VERSION.SDK_INT>=28)label.setAccessibilityHeading(true);
        }
        LinearLayout page=m.add(slot,m.col(),F,88);
        for(int i=0;i<g.lanes.labels.size();i++){
            int index=i;
            if(i>0)m.spacer(tabs,2);
            String name=g.lanes.labels.get(i);
            TextView chip=m.add(tabs,m.one(name,16,500,PAPER),W,F);chips.add(chip);
            chip.setLetterSpacing(0);m.inset(chip,16,0);m.hit(chip,"",name);
            chip.setOnClickListener(v->{
                if(!v.isAttachedToWindow()||index==g.pane)return;
                int direction=index>g.pane?1:-1;
                page.removeAllViews();g.select(index);paintTabs();
                new RsDiscovery(m,g,page).vibes();
                RsMotion.reveal(page,dp(12)*direction,0);
                if(v.getRight()>top.getScrollX()+top.getWidth()-dp(16))
                    top.smoothScrollTo(v.getRight()-top.getWidth()+dp(16),0);
                else if(v.getLeft()<top.getScrollX()+dp(16))top.smoothScrollTo(v.getLeft()-dp(16),0);
            });
        }
        top.setOnScrollChangeListener((v,x,y,oldX,oldY)->g.chipOffset=x);
        Gestures.firstLayout(top,()->top.scrollTo(g.chipOffset,0));paintTabs();
        new RsDiscovery(m,g,page).vibes();
    }
    private void vibes(){
        HorizontalScrollView strip=bar(slot,88);LinearLayout row=lane(strip,16,12,16,12);
        int width=Math.max(112,m.contentWidth()-32);
        for(Browse.Entry e:g.items){
            FeedPanes.Style style=g.lanes.styles.get(e);
            if(style==null)continue;
            if(row.getChildCount()>0)m.spacer(row,8);
            FrameLayout box=m.add(row,new FrameLayout(m),width,64);
            box.setBackground(rounded(style.bg,dp(16)));box.setClipToOutline(true);
            CoverView image=m.layer(box,new CoverView(m),F,F,0,0,0);
            image.setBackground(rounded(Color.TRANSPARENT,dp(16)));image.setClipToOutline(true);
            pictures.add(()->{
                if(Artwork.visible()&&!e.cover.isEmpty())bind(image,e.cover,400,16,style.bg);
            });
            // The suggested text colour is for the flat fill. Actual artwork
            // can be white at the centre, or black even on a pale card.
            boolean dark=Color.luminance(style.fg)<.18f;
            int ink=dark?0xff0a090e:WHITE;
            int edge=dark?0x2dffffff:0x23000000,centre=dark?0xbbffffff:0xad000000;
            LinearLayout words=m.layer(box,m.col(),F,F,0,0,0);words.setGravity(Gravity.CENTER);m.inset(words,16,0);
            GradientDrawable veil=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{edge,centre,centre,centre,edge});
            veil.setCornerRadius(dp(16));words.setBackground(veil);
            if(!e.sub.isEmpty()){
                TextView caption=m.add(words,m.one(e.sub,15,500,(ink&0xffffff)|0xec000000),F,24);
                caption.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
                caption.setGravity(Gravity.CENTER);caption.setLetterSpacing(0);
            }
            LinearLayout title=m.add(words,m.row(),F,e.sub.isEmpty()?48:32);title.setGravity(Gravity.CENTER);
            m.add(title,new Art(m,"play",ink,16),16,16);m.spacer(title,6);
            TextView label=m.add(title,m.one(e.title,20,700,ink),W,F);label.setLetterSpacing(0);
            label.setMaxWidth(dp(width-54));
            box.setTag(e);m.hit(box,"",e.sub.isEmpty()?e.title:e.sub+" · "+e.title);
            box.setOnClickListener(v->m.wave(e.id,e.title));
        }
        watch(strip,width+8);
    }
    private static final DateTimeFormatter RUSSIAN_DAY=DateTimeFormatter.ofPattern("d MMMM",Locale.forLanguageTag("ru-RU"));
    static String releaseDay(String stamp){
        if(stamp.length()<10)return "";
        try{
            LocalDate day=LocalDate.parse(stamp.substring(0,10));
            // Service release times are UTC. The mobile feed shows Moscow time.
            if(stamp.length()>=13&&stamp.charAt(10)=='T'&&Integer.parseInt(stamp.substring(11,13))>=21)day=day.plusDays(1);
            return day.format(RUSSIAN_DAY);
        }catch(RuntimeException malformed){return "";}
    }
    private void promotions(boolean album){
        new RsShelves(m).heading(slot,g.title,g.more?()->m.landing.expand(g):null);
        int width=Math.max(100,m.contentWidth()-32);
        int gap=album?12:8,height=Math.round(width*(album?.56f:.613f));
        HorizontalScrollView strip=bar(slot,height+64);
        LinearLayout row=lane(strip,16,0,16,0);
        for(Browse.Entry e:g.items){
            if(row.getChildCount()>0)m.spacer(row,gap);
            FeedPanes.Style style=album?g.lanes.styles.get(e):null;
            FrameLayout box=m.add(row,new FrameLayout(m),width,F);
            FrameLayout banner=m.layer(box,new FrameLayout(m),width,height,0,0,0);
            if(!album)banner.setTag(e);
            int bg=style==null?PANEL:style.bg;
            banner.setBackground(rounded(bg,dp(12)));banner.setClipToOutline(true);
            CoverView picture=m.layer(banner,new CoverView(m),F,F,0,0,0);
            picture.setBackground(rounded(Color.TRANSPARENT,dp(12)));picture.setClipToOutline(true);
            CoverView cover=album?m.layer(banner,new CoverView(m),104,104,0,16,height-120):null;
            if(cover!=null){
                cover.setBackground(rounded(Color.TRANSPARENT,dp(6)));cover.setClipToOutline(true);
                LinearLayout play=m.layer(banner,m.row(),124,48,0,width-140,height-64);
                play.setGravity(Gravity.CENTER);play.setBackground(rounded(WHITE,dp(24)));
                m.add(play,new Art(m,"play",Color.BLACK,20),20,20);m.spacer(play,6);
                m.add(play,m.one("Слушать",17,500,Color.BLACK),W,F);
            }
            pictures.add(()->{
                if(!Artwork.visible())return;
                if(style!=null){
                    bind(picture,style.portrait,600,12,bg);
                    bind(cover,e.cover,200,6,PANEL);
                }else bind(picture,e.cover,1000,12,bg);
            });
            TextView title=m.layer(box,m.one(e.title,album?18:16,500,PAPER),F,24,0,0,height+(album?10:8));
            TextView note=m.layer(box,m.one(e.sub,album?15:16,400,DIM),F,23,0,0,height+(album?34:32));
            for(TextView v:new TextView[]{title,note}){v.setLetterSpacing(0);v.setGravity(Gravity.TOP);}
            m.hit(box,"",e.title+", "+e.sub);box.setTag(e);box.setOnClickListener(v->m.browse.openEntry(e));
        }
        watch(strip,width+gap);
    }
    private void releases(){
        LinearLayout title=new RsShelves(m).heading(slot,g.title,g.more?()->m.landing.expand(g):null);
        if(title!=null)title.setGravity(Gravity.CENTER);
        int w=m.contentWidth()>560?320:Math.max(212,m.contentWidth()-24),d=w-16;
        HorizontalScrollView strip=bar(slot,d+52);LinearLayout row=lane(strip,12,0,12,0);
        for(Browse.Entry e:g.items){
            FeedPanes.Style style=g.lanes.styles.get(e);if(style==null)continue;
            if(row.getChildCount()>0)m.spacer(row,8);
            FrameLayout box=m.add(row,new FrameLayout(m),w,F);
            CoverView portrait=m.layer(box,new CoverView(m),d,d,0,8,0);
            portrait.setBackground(rounded(Artwork.visible()?PANEL:Color.TRANSPARENT,dp(d)));portrait.setClipToOutline(true);
            GradientDrawable shadow=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0,0,0x88000000,0xd9000000,0xd9000000});
            shadow.setCornerRadius(dp(d));portrait.setForeground(shadow);
            TextView artist=m.layer(box,m.one(e.sub,30,900,WHITE),d,40,0,8,d-136);
            Typeface face=RsResources.type(900,true);if(face!=null)artist.setTypeface(face);
            artist.setLetterSpacing(0);artist.setGravity(Gravity.CENTER);
            m.inset(artist,12,0);
            artist.setAutoSizeTextTypeUniformWithConfiguration(16,30,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            FrameLayout card=m.layer(box,new FrameLayout(m),w,102,0,0,d-80);
            card.setBackground(rounded(style.bg,dp(14)));
            CoverView image=m.layer(card,new CoverView(m),82,82,0,12,10);
            image.setBackground(rounded(Color.TRANSPARENT,dp(6)));image.setClipToOutline(true);
            pictures.add(()->{
                if(!Artwork.visible())return;
                bind(portrait,style.portrait,400,d,PANEL);
                bind(image,e.cover,200,6,PANEL);
            });
            int ink=Color.luminance(style.bg)>.18f?Color.BLACK:WHITE;
            TextView name=m.layer(card,m.one(e.title,17,700,ink),w-170,24,0,108,28);
            String date=releaseDay(style.date),hint=style.format+(date.isEmpty()?"":" • "+date);
            TextView caption=m.layer(card,m.one(hint,15,400,ink&0xefffffff),w-170,22,0,108,52);
            for(TextView v:new TextView[]{name,caption}){v.setLetterSpacing(0);v.setGravity(Gravity.TOP);}
            Art action=m.layer(card,new Art(m,"play",0xff17171b,22),40,40,0,w-56,31);
            action.setBackground(rounded(0xd9ffffff,dp(20)));
            box.setTag(e);m.hit(box,"",e.sub+", "+e.title+", "+hint);box.setOnClickListener(v->m.browse.openEntry(e));
        }
        watch(strip,w+8);
    }
}
