package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class SearchPanel {
    private final Main host;
    private LinearLayout intro,tail,groups,trackTitle;
    private Art clear;
    String sections="";
    private String painted;
    private int owner=Net.epoch;
    void reset(){sections="";next=pages=0;expanded=false;owner=Net.epoch;error=loading=false;}
    EditText bar(){
        host.inset(host.header,12,2);
        LinearLayout box=host.add(host.header,host.row(),F,52);
        box.setFocusableInTouchMode(true);box.setGravity(Gravity.CENTER_VERTICAL);host.inset(box,2,0);
        host.add(box,host.icon("prevPage","back","Назад",PAPER,24),48,48);
        EditText text=host.add(box,new EditText(host),0,F,1);
        text.setBackground(null);text.setPadding(0,0,dp(8),0);text.setTypeface(type(400));
        text.setTextColor(PAPER);text.setHintTextColor(DIM);
        text.setHint("Трек, артист или альбом");text.setContentDescription("Поиск по музыке");
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.setHighlightColor(SELECTED);
        clear=host.add(box,host.icon("clear","","Очистить поиск",DIM,24),48,48);
        clear.setVisibility(host.query.isEmpty()?View.GONE:View.VISIBLE);
        clear.setOnClickListener(v->{
            text.setText("");text.requestFocus();
            host.getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(text,0);
        });
        text.setOnFocusChangeListener((v,focus)->{
            text.setCursorVisible(focus);
            android.graphics.drawable.GradientDrawable fill=rounded(PANEL,dp(26));
            if(focus)fill.setStroke(dp(1.5f),MARK);
            box.setBackground(fill);
        });
        box.setBackground(rounded(PANEL,dp(26)));
        if(host.query.isEmpty())text.requestFocus();
        return text;
    }
    private BaseAdapter songs;
    private boolean error,loading,expanded;
    int trackCount(){
        int count=host.visible.size();
        return !blood&&!expanded&&Net.signed()&&!on("offline")&&next>0?Math.min(10,count):count;
    }
    int next,pages;
    SearchPanel(Main h){host=h;}
    private String intent(){
        return call("searchIntent","q",host.query,"offline",get("offline"),"signed",Net.signed()?1:0);
    }
    void attach(BaseAdapter adapter){
        if(owner!=Net.epoch)reset();
        // ListView measures fixed header views even when GONE. A normal layout
        // inside the header collapses the entire discovery feed after typing.
        LinearLayout header=host.col();
        intro=host.add(header,host.col(),F,W);
        trackTitle=host.add(header,host.col(),F,W);
        tail=host.col();groups=host.col();songs=adapter;
        host.list.addHeaderView(header,null,false);
        // A combined query shows the ten top tracks, then the artist and
        // album shelves. Extra pages remain reachable after the shelves.
        host.list.addFooterView(blood?tail:groups,null,false);
        host.list.addFooterView(blood?groups:tail,null,false);
        if(!loading&&next==0&&intent().equals("both")&&!error){
            loading=true;host.h.removeCallbacks(host.searchRequest);host.h.postDelayed(host.searchRequest,300);
        }
        hints();
    }
    void detach(){
        host.catalog.detachSuggestions();
        intro=tail=groups=trackTitle=null;songs=null;painted=null;clear=null;
        if(!host.page.equals("search"))loading=false;
    }
    void edited(){
        host.matches.clear();next=pages=0;error=expanded=false;host.lookup++;sections="";
        if(clear!=null)clear.setVisibility(host.query.isEmpty()?View.GONE:View.VISIBLE);
        host.h.removeCallbacks(host.searchRequest);
        loading=intent().equals("both");
        if(loading||host.query.trim().isEmpty())host.h.postDelayed(host.searchRequest,blood?400:450);
        refresh(true);
    }
    void request(int n){
        String term=host.query.trim();
        int request=++host.lookup;
        if(!host.page.equals("search"))return;
        if(n==0)host.catalog.suggest(term);
        if(n>0)expanded=true;
        String plan=intent();
        if(!plan.equals("both")){
            loading=error=false;hints();return;
        }
        int e=Net.epoch;
        loading=true;error=false;hints();
        Net.async(e,()->{
            try{
                Net.Batch batch=Net.batch("tracksPage",String.valueOf(n),term);
                Net.ui.post(()->{
                    if(!relevant(request,e,term))return;
                    loading=false;
                    if(n==0){host.matches.clear();sections=batch.sections;}
                    HashSet<String> seen=new HashSet<>();
                    for(Track t:host.matches)seen.add(t.id);
                    int prev=seen.size();
                    for(Track t:batch.tracks)if(seen.add(t.id))host.matches.add(t);
                    next=n+1;pages=prev==seen.size()?next:batch.pages;
                    refresh(n==0);
                });
            }catch(Exception ex){
                Journal.operation("api_error","search",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{
                    if(!relevant(request,e,term))return;
                    loading=false;error=true;hints();
                });
            }
        });
    }
    private boolean relevant(int request,int e,String term){
        return !host.isDestroyed()&&host.page.equals("search")&&host.lookup==request&&Net.epoch==e&&term.equals(host.query.trim());
    }
    void refresh(boolean reset){
        if(!host.page.equals("search"))return;
        host.filter();hints();
        if(songs!=null)songs.notifyDataSetChanged();
        if(reset&&host.list!=null)host.list.setSelection(0);
    }
    private void drawSections(){
        String available=Net.signed()&&!on("offline")&&owner==Net.epoch?sections:"";
        boolean title=!blood&&!host.visible.isEmpty()&&!host.query.trim().isEmpty();
        if(title&&trackTitle.getChildCount()==0){
            new RsShelves(host).heading(trackTitle,"Треки",null);
        }
        trackTitle.setVisibility(title?View.VISIBLE:View.GONE);
        if(available.equals(painted))return;
        painted=available;groups.removeAllViews();
        if(painted.isEmpty())return;
        Landing.Def group=null;
        List<Track> episodes=new ArrayList<>();
        for(String row:painted.split("\n")){
            String[] v=row.split("\t",-1);
            if(v.length==2&&"@section".equals(v[0])){
                if(group!=null&&!group.items.isEmpty())host.landing.shelf(group,groups,false);
                group=new Landing.Def(v[1],"searchResults");
            }else if(v.length>=8&&v.length<=10&&Store.trackKey(v[0])&&episodes.size()<10){
                episodes.add(Net.readTrack(v,""));
            }else if(group!=null&&group.items.size()<30){
                Browse.Entry entry=Browse.Entry.from(v);
                if(entry!=null)group.items.add(entry);
            }
        }
        if(group!=null&&!group.items.isEmpty())host.landing.shelf(group,groups,false);
        if(!episodes.isEmpty()){
            if(!blood)new RsShelves(host).heading(groups,"Выпуски",null);
            else{
                TextView word=host.add(groups,host.one("Выпуски",21,800,PAPER),F,54);
                host.inset(word,16,0);
            }
            for(int i=0;i<episodes.size();i++){
                final int at=i;
                LinearLayout item=host.add(groups,host.trackRow(episodes.get(i),null),F,blood?66:76);
                item.setOnClickListener(v->host.now.choose(episodes,at));
            }
        }
    }
    private void hints(){
        if(intro==null||tail==null||!host.page.equals("search"))return;
        drawSections();
        String[] parts=call("searchHint","sections",sections.isEmpty()?0:1,"q",host.query,"signed",Net.signed()?1:0,"offline",get("offline"),
            "next",next,"pages",pages,"loading",loading?1:0,"error",error?1:0,"visible",host.visible.size(),
            "rs",blood?0:1,"more",trackCount()<host.visible.size()?1:0).split("\t",-1);
        boolean explore=parts[0].equals("explore");
        intro.setVisibility(explore?View.VISIBLE:View.GONE);tail.removeAllViews();
        if(explore){
            if(intro.getChildCount()==0){
                if(!blood&&!on("private")){
                    HorizontalScrollView suggestions=host.add(intro,new HorizontalScrollView(host),F,72);
                    suggestions.setTag("search-suggestions");suggestions.setHorizontalScrollBarEnabled(false);
                    LinearLayout chips=host.row();chips.setPadding(dp(16),0,0,0);
                    suggestions.addView(chips);host.catalog.suggestionList(chips);
                }
                host.landing.render(intro);
            }
            return;
        }
        if(parts.length<2)return;
        if(parts[0].equals("empty")){
            RsCatalog.empty(host,tail,true,parts[1]);
            return;
        }
        LinearLayout wrap=host.add(tail,host.row(),F,W);host.inset(wrap,16,10);
        if(parts[0].equals("text")){
            TextView word=host.add(wrap,host.txt(parts[1],14,640,DIM),F,48);
            word.setGravity(Gravity.CENTER);return;
        }
        TextView more=host.add(wrap,host.button("",parts[1]),F,48);
        more.setTextColor(PAPER);more.setBackground(rounded(PANEL,dp(24)));
        more.setOnClickListener(v->{
            switch(parts[0]){
                case "open":
                    String route=call("link","link",host.query.trim());
                    if(!route.isEmpty()){host.hideKeyboard();host.openMusicLink(route);}
                    break;
                case "import":host.act("import");break;
                case "expand":
                    int prior=trackCount();expanded=true;refresh(false);
                    if(host.list!=null)host.list.setSelection(host.list.getHeaderViewsCount()+prior);
                    break;
                case "retry":case "next":if(!loading)request(next);break;
            }
        });
    }
}
