package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import app.local.yandexmusicbld.Browse.Entry;

/** RS collection layout. Navigation retains the server's value list and
 * the selected tab, never Views, adapters or an Activity-bound callback. */
final class RsCatalog {
    private final Main m;
    private final Browse browser;
    private final String kind;

    RsCatalog(Main host,Browse b){m=host;browser=b;kind=b.section;}
    static void tools(Main m,String order){
        // Use the slot held for the right-hand action, including in rail mode.
        int last=m.header.getChildCount()-1;
        if(last>=0)m.header.removeViewAt(last);
        Art sort=m.add(m.header,m.icon("sort","playlistSort","Сортировка. "+order,PAPER,22),48,48);
        sort.setTranslationX(-dp(4));
        sort.setTooltipText("Удерживай, чтобы создать плейлист");
        sort.setOnLongClickListener(v->{m.act("newList");return true;});
    }
    static void sort(Main host){
        if(!host.active||host.isFinishing())return;
        if(host.options!=null)host.options.dismiss();
        int epoch=Net.epoch;
        String page=host.page,section=host.browse.section;
        RsPanel p=new RsPanel(host,"Сортировка","Закрыть");
        p.heading();
        android.graphics.Typeface face=RsResources.type(700,true);if(face!=null)p.label.setTypeface(face);
        p.content.setPadding(dp(12),dp(19),dp(12),dp(34));
        LinearLayout rows=host.add(p.content,host.col(),F,W);
        rows.setBackground(rounded((PAPER&0xffffff)|0x0f000000,dp(12)));
        int chosen=number("listSort",0);
        for(String line:call("choices","kind","lists").split("\n")){
            String[] fields=line.split("\t",2);if(fields.length!=2)continue;
            String value=fields[0],name=fields[1];
            if(rows.getChildCount()>0)host.add(rows,new View(host),F,1).setBackgroundColor((PAPER&0xffffff)|0x14000000);
            LinearLayout row=host.add(rows,host.row(),F,W);
            row.setMinimumHeight(dp(56));host.inset(row,16,6);
            host.add(row,host.txt(name,16,400,(PAPER&0xffffff)|0xe6000000),0,W,1);
            boolean on=String.valueOf(chosen).equals(value);
            if(on)host.add(row,new Art(host,"check",MARK,24),24,24);
            host.hit(row,"",name+(on?". Выбрано":""));row.setSelected(on);
            row.setOnClickListener(v->{
                if(host.options!=p.dialog||!p.dialog.isShowing())return;
                p.dialog.dismiss();
                if(!host.active||Net.epoch!=epoch||!host.page.equals(page)||!host.browse.section.equals(section))return;
                put("listSort",value);host.positions.remove(page);host.offsets.remove(page);host.draw();
            });
        }
        host.options=p.dialog;
        p.dialog.setOnDismissListener(d->{if(host.options==p.dialog)host.options=null;});
        p.present();
    }
    private static Entry marker(String value){
        return new Entry("@tab","","",value,"");
    }
    static List<Entry> parse(String text,String fallback){
        List<Entry> result=new ArrayList<>();
        for(String row:text.split("\n")){
            String[] parts=row.split("\t",-1);
            if(parts.length==2&&parts[0].equals("@day")){
                if(!parts[1].isEmpty())result.add(new Entry("@day","","",parts[1],""));
                continue;
            }
            if(parts.length==2&&parts[0].equals("@tab")){
                result.add(marker(parts[1].isEmpty()?fallback:parts[1]));
                continue;
            }
            if(parts.length==7&&parts[0].equals("sharedList")){
                boolean mine=parts[2].equals(Net.uid());
                result.add(new Entry(mine?"playlist":"sharedList",parts[1],mine?"":parts[2],parts[3],
                    parts[4].isEmpty()?"Плейлист":call("recordCount","total",parts[4]),parts[5],parts[6]));
                continue;
            }
            Entry entry=Entry.from(parts);
            if(entry!=null)result.add(entry);
        }
        return result;
    }
    static List<Entry> load(String kind,String q)throws Exception{
        if(kind.equals("timeline"))return RsHistory.read();
        if(kind.equals("dislikes")){
            List<Entry> out=new ArrayList<>();
            out.add(marker("Треки"));
            for(Track t:Net.batch("dislikedTracks","","").tracks)out.add(new Entry(t));
            out.add(marker("Исполнители"));
            out.addAll(Browse.read("dislikedArtists",""));
            return out;
        }
        if(kind.equals("shelf")||kind.equals("shelfRecent")){
            List<Entry> out=new ArrayList<>();
            for(String part:new String[]{"shelfRecent","shelf"}){
                String title=part.equals("shelf")?"Мне нравится":"Слушал недавно";
                try{
                    out.addAll(parse(Net.decode("bookPage",Net.bytes(part,"","")),title));
                }catch(Net.Status failure){
                    if(failure.code==401||failure.code==403)throw failure;
                    // Some older accounts expose just one shelf.
                    if(failure.code!=404)throw failure;
                    out.add(marker(title));
                }
            }
            return out;
        }
        if(kind.equals("playlists")||kind.equals("favoriteAlbums")){
            String request=kind.equals("playlists")?"playlistTabs":"albumTabs";
            byte[] raw;
            try{raw=Net.bytes(request,"","");}
            catch(Net.Status failure){
                if(failure.code!=400&&failure.code!=404&&failure.code!=422)throw failure;
                return Browse.read(kind,q);
            }
            try{
                List<Entry> out=parse(Net.decode(request,raw),"Все");
                if(!out.isEmpty())return out;
            }catch(java.io.IOException unsupported){
                Journal.operation("parse_error",request,-1);
            }
        }
        return Browse.read(kind,q);
    }
    static void empty(Main host,LinearLayout parent,boolean search,String text){
        LinearLayout block=host.add(parent,host.col(),F,W);
        block.setMinimumHeight(dp(196));
        block.setGravity(Gravity.CENTER_HORIZONTAL);host.inset(block,24,0);
        host.spacer(block,32);
        Art icon=host.add(block,new Art(host,search?"search":"collection",DIM,30),68,68);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setBackground(rounded(PANEL,dp(34)));host.spacer(block,16);
        TextView label=host.add(block,host.txt("",16,400,DIM),F,W);
        label.setMinHeight(dp(74));
        label.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        if(search){
            // The editable field already contains the full query. Avoid
            // repeating a long paste before announcing that nothing matched.
            label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            if(label.getPaint().measureText(text)>3f*dp(host.contentWidth()-48))text="Ничего не найдено";
        }
        label.setText(text);
    }
    void rows(LinearLayout parent,List<Entry> items){
        for(Entry item:items)m.add(parent,new Cell(false,56),F,cellHeight(false,56)).bind(item);
    }
    void tagGrid(List<Entry> data){
        if(m.list!=null)return;
        m.asList(false);
        m.list.setAdapter(new Cards(data,true));
    }
    void render(List<Entry> data){
        if(data instanceof AlbumFeed&&!data.isEmpty()){
            Cards grid=new Cards(data,true);
            ((AlbumFeed)data).attach(grid);
            m.asList(false);m.list.setAdapter(grid);return;
        }
        if(kind.equals("artistBio")){
            TextView detail=m.add(m.body,m.txt(browser.term,16,400,PAPER),F,W);
            detail.setPadding(dp(16),0,dp(16),dp(16));detail.setTextIsSelectable(true);
            return;
        }
        // The source is replaced as a whole, not edited under the adapter.
        // Keep only tab boundaries instead of copying every entry on redraw.
        List<String> names=new ArrayList<>();
        List<List<Entry>> sections=new ArrayList<>();
        int at=0,start=0;
        String title="";
        for(Entry entry:data){
            if(entry.type.equals("@tab")){
                if(at>0){names.add(title);sections.add(data.subList(start,at));}
                title=entry.title;start=at+1;
            }
            at++;
        }
        if(at>0){names.add(title);sections.add(start==0?data:data.subList(start,at));}
        browser.catalogTab=Math.max(0,Math.min(browser.catalogTab,sections.size()-1));
        if(!names.isEmpty()&&!names.get(0).isEmpty()){
            chips(m,m.body,names,browser.catalogTab,i->{
                if(!m.page.equals("browse")||!browser.section.equals(kind)||browser.catalogTab==i)return;
                int direction=i>browser.catalogTab?1:-1;
                browser.catalogTab=i;m.positions.remove("browse");m.offsets.remove("browse");m.draw();
                if(m.list!=null)RsMotion.reveal(m.list,dp(9)*direction,0);
            });
            m.spacer(m.body,10);
        }
        List<Entry> cards=sections.isEmpty()?Collections.emptyList():sections.get(browser.catalogTab);
        if(kind.equals("playlists"))cards=browser.playlistRows(cards);
        if(cards.isEmpty()){
            empty(m,m.body,false,"Здесь пока пусто");
            if(kind.equals("playlists")){
                TextView create=m.add(m.body,m.one("Создать плейлист",16,700,MARK),F,56);
                m.hit(create,"newList","Создать плейлист");create.setGravity(Gravity.CENTER);
            }
            return;
        }
        if(kind.equals("shelfCards")&&cards.get(0).type.equals("concert")){
            new RsShelves(m).posters(cards,m.body);return;
        }
        if(kind.equals("dislikes")&&browser.catalogTab==0||kind.equals("shelfCards")&&cards.get(0).track!=null){
            m.visible.clear();
            for(Entry entry:cards)if(entry.track!=null)m.visible.add(entry.track);
            m.tracks();
            return;
        }
        if(kind.equals("pins"))m.note("Удерживай строку, чтобы открепить");
        boolean grid=!kind.equals("dislikes")&&!kind.equals("timeline")&&!kind.equals("playlists")&&!kind.equals("favoriteLists")&&!kind.equals("pins")&&
            !kind.equals("recentSearch")&&!kind.equals("stationDashboard")&&!kind.equals("likedWaves");
        m.asList(false);
        m.list.setAdapter(new Cards(cards,grid));
    }
    static void chips(Main m,LinearLayout parent,List<String> names,int selected,java.util.function.IntConsumer listener){
        HorizontalScrollView bar=m.add(parent,new HorizontalScrollView(m),F,52);
        bar.setHorizontalScrollBarEnabled(false);
        bar.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout row=m.row();m.inset(row,16,2);bar.addView(row,new FrameLayout.LayoutParams(W,F));
        for(int i=0;i<names.size();i++){
            int index=i;
            boolean pick=selected==i;
            String name=names.get(i);
            if(i!=0)m.spacer(row,8);
            TextView tab=m.add(row,m.one(name,15,500,pick?INK:PAPER),W,F);
            m.inset(tab,18,0);tab.setGravity(Gravity.CENTER);tab.setLetterSpacing(0);
            tab.setBackground(rounded(pick?STRONG:PANEL,dp(24)));tab.setSelected(pick);
            m.hit(tab,"",name+(pick?". Выбрано":""));
            tab.setOnClickListener(v->{if(!pick&&tab.isAttachedToWindow())listener.accept(index);});
            if(pick)Gestures.firstLayout(bar,()->{
                if(bar.isAttachedToWindow()&&tab.getRight()>bar.getWidth()-dp(16))
                    bar.scrollTo(Math.max(0,tab.getLeft()-(bar.getWidth()-tab.getWidth())/2),0);
            });
        }
    }

    /** Each adapter position represents one whole row. Only the visible
     * cards and the framework's small scrap pool keep decoded bitmaps. */
    private final class Cards extends BaseAdapter {
        final List<Entry> entries;
        final boolean grid;
        final int columns,edge;
        final java.util.Map<String,String> dates;
        final java.time.LocalDate today;
        Cards(List<Entry> list,boolean layout){
            dates=kind.equals("timeline")?new java.util.HashMap<>():null;
            today=dates==null?null:java.time.LocalDate.now();
            entries=list;grid=layout;
            String[] size=call("coverGrid","width",m.contentWidth()).split("\t");
            columns=grid?Integer.parseInt(size[0]):1;edge=grid?Integer.parseInt(size[1]):56;
        }
        @Override public int getCount(){return (entries.size()+columns-1)/columns;}
        @Override public Object getItem(int i){return entries.get(i*columns);}
        @Override public long getItemId(int i){return i;}
        @Override public int getViewTypeCount(){return kind.equals("timeline")?2:1;}
        @Override public int getItemViewType(int i){return entries.get(i*columns).type.equals("@day")?1:0;}
        @Override public View getView(int i,View recycled,ViewGroup parent){
            if(entries instanceof AlbumFeed&&i>=getCount()-5)
                ((AlbumFeed)entries).nearEnd(m,this);
            LinearLayout row=(LinearLayout)recycled;
            if(getItemViewType(i)==1){
                String raw=entries.get(i).title;
                String label=dates.computeIfAbsent(raw,value->{
                    String day=Track.episodeDay(value,today,java.time.ZoneId.systemDefault());
                    return day.isEmpty()?value:day;
                });
                if(row==null){
                    row=m.col();
                    LinearLayout heading=new RsShelves(m).heading(row,label,null);
                    row.setTag(heading.getChildAt(0));
                }else ((TextView)row.getTag()).setText(label);
                return row;
            }
            if(row==null){
                row=m.row();
                if(grid)row.setPadding(dp(16),0,dp(16),dp(8));
                for(int j=0;j<columns;j++){
                    if(j!=0)m.spacer(row,12);
                    m.add(row,new Cell(grid,edge),0,cellHeight(grid,edge),1);
                }
            }
            for(int j=0;j<columns;j++){
                int k=i*columns+j;
                Cell cell=(Cell)row.getChildAt(j*2);
                cell.bind(k<entries.size()?entries.get(k):null);
            }
            return row;
        }
    }
    private int cellHeight(boolean grid,int edge){
        return grid?edge+16+2*m.lineBox(20):Math.max(76,20+m.lineBox(24)+m.lineBox(20));
    }
    private final class Cell extends FrameLayout {
        final CoverView art;
        final TextView label,detail;
        final int edge;
        final boolean grid;
        Entry entry;
        Cell(boolean large,int size){
            super(m);grid=large;edge=size;
            boolean show=Artwork.visible();
            int height=cellHeight(large,size),main=m.lineBox(large?20:24),sub=m.lineBox(20);
            int start=large?size+8:(height-main-sub)/2;
            art=m.layer(this,new CoverView(m),large?F:56,size,0,large?0:16,large?0:(height-size)/2);
            art.setVisibility(show?VISIBLE:INVISIBLE);
            int left=large?0:show?84:16;
            label=m.layer(this,m.one("",large?15:17,500,PAPER),F,main,0,left,start);
            detail=m.layer(this,m.one("",large?13:14,400,DIM),F,sub,0,left,start+main);
            for(TextView v:new TextView[]{label,detail}){
                v.setLetterSpacing(0);
                if(!large)v.setPadding(0,0,dp(16),0);
            }
            m.hit(this,"","");
            setOnClickListener(v->{if(isAttachedToWindow()&&entry!=null)browser.openEntry(entry);});
            setOnLongClickListener(v->entry!=null&&isAttachedToWindow()&&browser.extra(entry));
        }
        void bind(Entry value){
            boolean changed=entry!=value;
            setTag(value);entry=value;
            setVisibility(value==null?INVISIBLE:VISIBLE);
            if(value==null){art.resetBinding();art.setTag(null);art.setImageDrawable(null);return;}
            boolean round=value.type.equals("artist");
            if(changed){
                label.setText(value.title);detail.setText(kind.equals("dislikes")&&round?"":value.sub);
                label.setGravity(Gravity.TOP|(round&&grid?Gravity.CENTER_HORIZONTAL:Gravity.LEFT));
                detail.setGravity(Gravity.TOP);detail.setVisibility(round&&grid?GONE:VISIBLE);
                setContentDescription(value.title+(value.sub.isEmpty()||round&&grid?"":", "+value.sub));
            }
            if(Artwork.visible()){
                value.bind(art,Math.max(100,Math.min(600,dp(edge))));
                art.setClipToOutline(true);
                art.setBackground(rounded(PANEL,dp(round?edge/2f:grid?8:6)));
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            }
        }
    }
}
