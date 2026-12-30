package app.local.yandexmusicbld;

import android.graphics.Color;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Mobile catalogue pages. Measured from the available content width, so that
 * the Android rail is never counted as part of the albums or posters. */
final class RsShelves {
    private final Main m;
    RsShelves(Main host){m=host;}
    static void header(Main m,String title,boolean search){
        boolean root=m.stack.isEmpty()&&!m.tab.equals("home");
        m.inset(m.header,4,0);
        if(root)m.spacer(m.header,12);
        else{m.add(m.header,m.icon("back","back","Назад",PAPER,22),48,48);m.spacer(m.header,4);}
        int room=Math.max(80,m.contentWidth()-(root?16:56)-56);
        int size=root?Math.min(28,Math.max(23,m.contentWidth()/12)):22;
        TextView name=m.add(m.header,m.one(title,size,800,PAPER),0,F,1);
        name.setLetterSpacing(-.015f);
        if(!root)name.setGravity(Gravity.CENTER);
        if(name.getPaint().measureText(title)>dp(room)){
            // Reserve room for the action at the trailing edge. Only wrap a
            // title that cannot fit on one line even at a smaller size.
            if(name.getPaint().measureText(title)*dp(17)>dp(room)*name.getTextSize()){
                name.setSingleLine(false);name.setMaxLines(2);
                size=Math.min(size,20);
            }
            name.setAutoSizeTextTypeUniformWithConfiguration(15,size,1,TypedValue.COMPLEX_UNIT_DIP);
        }
        m.spacer(m.header,4);
        if(search)m.add(m.header,m.icon("search","search","Поиск",PAPER,22),48,48);
        else m.spacer(m.header,48);
    }
    void shortcuts(){
        LinearLayout row=m.add(m.body,m.row(),F,96);
        m.inset(row,6,0);
        for(String line:call("shortcuts").split("\n")){
            String[] f=line.split("\t",-1);
            if(f.length!=5)continue;
            FrameLayout box=m.add(row,new FrameLayout(m),0,F,1);
            int mark=MusicMark.section(f[2]);
            if(mark!=0)m.layer(box,new MusicMark(m,mark),58,58,Gravity.CENTER_HORIZONTAL,0,0);
            else m.layer(box,new Art(m,f[2],MARK,38),58,58,Gravity.CENTER_HORIZONTAL,0,0);
            TextView word=m.layer(box,m.one(f[1],16,600,PAPER),F,23,0,0,60);
            word.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);word.setLetterSpacing(0);
            word.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            m.hit(box,"",f[1]);box.setOnClickListener(v->m.landing.visit("landing/"+f[0],f[1]));
            if(f[0].equals("main/1"))box.setOnLongClickListener(v->{m.act("chart");return true;});
        }
    }
    LinearLayout heading(LinearLayout parent,String text,Runnable more){
        if(text.isEmpty())return null;
        LinearLayout title=m.add(parent,m.row(),F,56);
        title.setPadding(dp(16),dp(16),dp(16),dp(8));
        TextView word=m.add(title,m.one(text,m.contentWidth()<360?20:22,800,PAPER),W,F);
        word.setMaxWidth(dp(m.contentWidth()-(more!=null?60:32)));word.setLetterSpacing(0);
        if(android.os.Build.VERSION.SDK_INT>=28)word.setAccessibilityHeading(true);
        if(more!=null){
            m.spacer(title,4);m.add(title,new Art(m,"right",DIM,20),20,20);
            m.hit(title,"","Просмотреть все · "+text);
            title.setOnClickListener(v->more.run());
        }
        return title;
    }
    void shelf(Landing.Def group,LinearLayout slot,boolean concerts){
        if(group.items.isEmpty())return;
        if((group.lanes!=null||group.kind.equals("LIKES_AND_HISTORY")||
            group.kind.equals("SPECIAL")||group.kind.equals("EDITORIAL_PROMOTIONS"))&&
            new RsDiscovery(m,group,slot).render())return;
        boolean posters=concerts||"concert".equals(group.items.get(0).type);
        boolean simple=posters||group.items.size()<2||group.uri.equals("artistComps")||group.uri.equals("searchResults");
        Runnable open=simple?null:()->m.browse.showCards(group.items,group.title);
        if(!group.kind.isEmpty())open=group.expandable()?()->m.landing.expand(group):null;
        if(group.uri.equals("favoriteArtists"))open=()->m.act("favoriteArtists");
        if(m.browse.hasArtist()&&"listing".equals(m.page)){
            if(group.uri.equals("artistPopular"))open=()->m.browse.browse("artistAlbums",m.browse.entityId);
            if(group.uri.equals("artistSimilar"))open=()->m.browse.showCards(group.items,group.title);
        }
        heading(slot,group.title,open);
        if(group.lanes!=null&&!group.lanes.labels.isEmpty()){
            RsCatalog.chips(m,slot,group.lanes.labels,group.pane,index->{
                slot.removeAllViews();group.select(index);shelf(group,slot,concerts);
            });
        }
        if(posters){
            List<Browse.Entry> items=group.items;
            posters(!concerts&&items.size()>4?items.subList(0,4):items,slot);
            return;
        }
        boolean artists="artist".equals(group.items.get(0).type);
        boolean mixes=group.kind.equals("MIXES")||group.kind.equals("MIXES_MUSIC")||group.kind.equals("MIXES_GRID");
        int size=mixes?96:140,stride=size+12;
        int titleBox=m.lineBox(20),subtitleBox=m.lineBox(21);
        int height=size+titleBox+subtitleBox+(artists||mixes?13:17);
        HorizontalScrollView bar=m.add(slot,new HorizontalScrollView(m),F,height);
        bar.setHorizontalScrollBarEnabled(false);
        bar.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout row=m.row();bar.addView(row,new FrameLayout.LayoutParams(W,F));row.setPadding(dp(16),0,dp(4),0);
        ArrayList<ImageView> pictures=new ArrayList<>();
        int limit=group.kind.equals("NON_MUSIC_CATEGORY")?20:group.kind.isEmpty()?10:100;
        for(int i=0;i<Math.min(limit,group.items.size());i++){
            Browse.Entry e=group.items.get(i);
            FrameLayout tile=m.add(row,new FrameLayout(m),size,F);
            m.spacer(row,12);
            tile.setTag(e);m.hit(tile,"",group.uri.equals("artistRelease")?group.title+", "+e.title:e.title+", "+e.sub);tile.setOnClickListener(v->m.browse.openEntry(e));
            CoverView picture=m.layer(tile,new CoverView(m),size,size,0,0,0);pictures.add(picture);
            if(!Artwork.visible())picture.setVisibility(View.INVISIBLE);
            picture.setBackground(rounded(PANEL,dp(artists||e.type.equals("artist")?size/2:18)));picture.setClipToOutline(true);
            TextView title=m.layer(tile,m.one(e.title,15,500,PAPER),F,titleBox,0,0,size+8);
            TextView subtitle=m.layer(tile,m.one(e.type.equals("artist")&&e.sub.equals("Исполнитель")?"":e.sub,13,400,DIM),F,subtitleBox,0,0,size+8+titleBox);
            int anchor=Gravity.TOP|(artists||mixes||"artist".equals(e.type)?Gravity.CENTER_HORIZONTAL:Gravity.LEFT);
            for(TextView word:new TextView[]{title,subtitle}){word.setLetterSpacing(0);word.setGravity(anchor);}
        }
        Runnable refresh=()->{
            if(!bar.isAttachedToWindow()||!Artwork.visible())return;
            int first=Math.max(0,bar.getScrollX()/dp(stride)-1);
            int end=Math.min(pictures.size(),first+bar.getWidth()/dp(stride)+4);
            for(int i=first;i<end;i++){
                ImageView image=pictures.get(i);
                if(image.getTag()!=null)continue;
                Browse.Entry item=group.items.get(i);
                item.bind(image,Math.max(200,dp(size)));
                image.setBackground(rounded(PANEL,dp(artists||item.type.equals("artist")?size/2:18)));
            }
        };
        bar.setOnScrollChangeListener((v,x,y,oldX,oldY)->{group.offset=x;refresh.run();});
        Gestures.firstLayout(bar,()->{bar.scrollTo(group.offset,0);refresh.run();});
    }
    private static final String[] MONTHS="янв фев мар апр май июн июл авг сен окт ноя дек".split(" ");
    private static final String[] DAYS="пн вт ср чт пт сб вс".split(" ");
    static String[] date(String stamp){
        if(stamp==null||stamp.length()<10)return null;
        try{
            LocalDate d=LocalDate.parse(stamp.substring(0,10));
            return new String[]{MONTHS[d.getMonthValue()-1],""+d.getDayOfMonth(),DAYS[d.getDayOfWeek().getValue()-1]};
        }catch(java.time.DateTimeException invalid){return null;}
    }
    private void poster(LinearLayout row,Browse.Entry e,int height,int size){
        int title=m.lineBox(24),detail=m.lineBox(20);
        FrameLayout tile=m.add(row,new FrameLayout(m),0,F,1);
        CoverView cover=m.layer(tile,new CoverView(m),F,height,0,0,0);
        cover.setBackground(rounded(PANEL,dp(18)));cover.setClipToOutline(true);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LazyCover.watch(cover,e,Math.min(700,Math.max(160,dp(size))));
        tile.setTag(e);m.hit(tile,"",e.title+", "+e.sub);
        tile.setOnClickListener(v->m.browse.openEntry(e));
        String[] parts=date(e.scope);
        if(parts!=null){
            LinearLayout sheet=m.layer(tile,m.col(),54,74,0,10,height-84);
            sheet.setBackground(rounded(ACCENT,dp(14)));sheet.setGravity(Gravity.CENTER);
            for(int i=0;i<3;i++){
                TextView word=m.add(sheet,m.one(parts[i],i==1?30:14,i==1?800:400,Color.BLACK),F,i==1?34:17);
                word.setGravity(Gravity.CENTER);
                word.setAutoSizeTextTypeUniformWithConfiguration(i==1?18:10,i==1?30:14,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            }
        }
        String info=e.sub,when=Landing.when(e.scope,"");
        if(!when.isEmpty()&&info.startsWith(when)){
            info=info.substring(when.length());
            if(info.startsWith(" · "))info=info.substring(3);
        }
        int split=info.lastIndexOf(" · ");
        String rating=split>=0?info.substring(split+3):info.matches("[0-9]{1,2}\\+")?info:"";
        String city=split>=0?info.substring(0,split):rating.isEmpty()?info:"";
        m.layer(tile,m.one(e.title,17,500,PAPER),F,title,0,0,height+8).setGravity(Gravity.TOP);
        m.layer(tile,m.one(rating.isEmpty()?"Концерт":"Концерт • "+rating,14,400,DIM),F,detail,0,0,height+8+title).setGravity(Gravity.TOP);
        m.layer(tile,m.one(city,14,400,DIM),F,detail,0,0,height+8+title+detail).setGravity(Gravity.TOP);
    }
    void posters(List<Browse.Entry> items,LinearLayout slot){
        String[] grid=call("coverGrid","width",m.contentWidth(),"concert",1).split("\t");
        int cols=Integer.parseInt(grid[0]),size=Integer.parseInt(grid[1]),h=Integer.parseInt(grid[2]);
        // Keep the first render small even if a concert feed spans the entire year.
        posterRows(items,slot,cols,h,size,0);
    }
    private void posterRows(List<Browse.Entry> items,LinearLayout slot,int cols,int height,int size,int start){
        int end=Math.min(items.size(),start+cols*6);
        for(int i=start;i<end;i+=cols){
            LinearLayout row=m.add(slot,m.row(),F,height+24+m.lineBox(24)+2*m.lineBox(20));row.setPadding(dp(16),0,dp(16),dp(8));
            for(int j=0;j<cols;j++){
                if(j>0)m.spacer(row,12);
                if(i+j<end)poster(row,items.get(i+j),height,size);
                else m.add(row,new Space(m),0,F,1);
            }
        }
        if(end<items.size()){
            TextView more=m.add(slot,m.one("Ещё концерты",16,700,MARK),F,52);
            more.setGravity(Gravity.CENTER);
            more.setOnClickListener(v->{slot.removeView(v);posterRows(items,slot,cols,height,size,end);});
        }
    }
    /** Rebind only as a poster approaches the viewport. Detach listeners
     * on recycling or navigation so they never hold another page alive. */
    private static final class LazyCover implements View.OnAttachStateChangeListener,ViewTreeObserver.OnScrollChangedListener {
        final ImageView view;
        final Browse.Entry entry;
        final int edge;
        final int[] point=new int[2];
        private LazyCover(ImageView v,Browse.Entry value,int size){view=v;entry=value;edge=size;}
        static void watch(ImageView view,Browse.Entry entry,int edge){
            LazyCover load=new LazyCover(view,entry,edge);
            view.addOnAttachStateChangeListener(load);
            if(view.isAttachedToWindow())load.onViewAttachedToWindow(view);
        }
        @Override public void onViewAttachedToWindow(View v){
            v.getViewTreeObserver().addOnScrollChangedListener(this);
            v.post(this::onScrollChanged);
        }
        @Override public void onViewDetachedFromWindow(View v){
            ViewTreeObserver tree=v.getViewTreeObserver();
            if(tree.isAlive())tree.removeOnScrollChangedListener(this);
        }
        @Override public void onScrollChanged(){
            if(!view.isAttachedToWindow()||view.getTag()!=null)return;
            view.getLocationInWindow(point);
            if(point[1]<-view.getHeight()-edge||point[1]>view.getRootView().getHeight()+edge)return;
            onViewDetachedFromWindow(view);view.removeOnAttachStateChangeListener(this);
            entry.bind(view,edge);
        }
    }
}
