package app.local.yandexmusicbld;

import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** File management, reached through Storage and Downloads. Filtering only
 * updates the existing adapter. Neither the keyboard nor the IME composing
 * region should be torn down while the user is typing. */
final class RsSaved {
    private final Main m;
    private BaseAdapter rows;
    private List<Track> unfiltered=Collections.emptyList();
    private final LibrarySearch matches=new LibrarySearch();
    private volatile List<Track> sorting;
    private boolean restore;
    private String paintedIcon;
    private Track shown;
    private boolean playing;
    private Offline.Totals totals;
    private EditText input;
    private TextView summary;
    private View clear;
    private LinearLayout play;
    private final Runnable apply=()->filter(true);
    RsSaved(Main main){m=main;}
    boolean enabled(){return "downloads".equals(m.page);}
    boolean focused(){return enabled()&&input!=null&&input.hasFocus();}
    void cancel(){
        sorting=null;matches.clear();
        m.h.removeCallbacks(apply);
    }
    void detach(){
        cancel();
        if(input!=null&&input.hasFocus())hide();
        unfiltered=Collections.emptyList();restore=false;paintedIcon=null;shown=null;totals=null;input=null;rows=null;summary=null;play=null;clear=null;
    }
    void hide(){
        if(input==null)return;
        m.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(),0);
        input.clearFocus();
    }
    void snapshot(List<Track> data){unfiltered=new ArrayList<>(data);}
    boolean prepare(Offline.Totals totals,int sort){
        cancel();
        this.totals=totals;restore=false;
        if(m.visible.size()<LibrarySearch.ASYNC_AT)return false;
        int owner=Net.epoch;
        List<Track> copy=new ArrayList<>(m.visible);
        m.visible.clear();unfiltered=Collections.emptyList();sorting=copy;
        restore=m.positions.containsKey("downloads");
        LibrarySearch.schedule(()->{
            if(sorting!=copy)return;
            Main.sortRows(copy,sort,true);
            if(sorting!=copy)return;
            Net.ui.post(()->{
                if(sorting!=copy)return;
                sorting=null;
                if(owner!=Net.epoch||m.isDestroyed()||!enabled()||rows==null)return;
                unfiltered=copy;filter(false);
            });
        });
        return true;
    }
    private boolean busy(){return sorting!=null||matches.busy();}
    void attach(BaseAdapter adapter){rows=adapter;paint();}
    void refresh(){
        if(!enabled()||rows==null)return;
        m.filter();
        paint();rows.notifyDataSetChanged();
    }
    private void filter(boolean reset){
        if(!enabled()||rows==null)return;
        String[] parts=Track.terms(m.listQueries.getOrDefault("saved",""));
        m.visible.clear();
        if(parts!=null&&parts.length>0&&unfiltered.size()>=LibrarySearch.ASYNC_AT){
            m.visible.addAll(matches.select(unfiltered,parts,()->filter(false)));
        }else{
            matches.clear();
            if(parts!=null){
                if(parts.length==0)m.visible.addAll(unfiltered);
                else for(Track item:unfiltered)if(item.matches(parts))m.visible.add(item);
            }
        }
        paint();rows.notifyDataSetChanged();
        if(reset&&m.list!=null){
            restore=false;m.positions.remove("downloads");m.offsets.remove("downloads");m.list.setSelection(0);
        }else if(restore&&!busy()&&m.list!=null){
            restore=false;
            m.list.setSelectionFromTop(m.positions.getOrDefault("downloads",0),m.offsets.getOrDefault("downloads",0));
        }
    }
    void playback(){
        if(shown!=current()||playing!=Playback.playing())paint();
    }
    private String summaryText(){
        if(busy())return "";
        // The size and copy count belong to the entire device snapshot.
        String all=totals.label(unfiltered.size());
        if(m.listQueries.getOrDefault("saved","").trim().isEmpty())return all;
        return "Найдено "+m.visible.size()+(summary.getMaxLines()==2?"\n":" · ")+"Всего "+all;
    }
    private void paint(){
        if(play==null)return;
        shown=current();playing=Playback.playing();
        boolean any=!m.visible.isEmpty();
        if(summary!=null&&totals!=null)summary.setText(summaryText());
        String[] action=m.listAction();
        if(!action[0].equals(paintedIcon)){
            play.removeAllViews();
            m.add(play,new Art(m,action[0],ON_ACCENT,24),48,48);
            paintedIcon=action[0];
        }
        play.setContentDescription(any?action[2]:"Слушать скачанные");
        play.setEnabled(any);play.setAlpha(any?1f:.46f);
        play.setOnClickListener(v->{if(!m.visible.isEmpty()){hide();m.act(action[1]);}});
    }
    TextView empty(View old){
        TextView message=old instanceof TextView?(TextView)old:m.txt("",16,520,DIM);
        message.setLayoutParams(new AbsListView.LayoutParams(F,W));
        message.setPadding(dp(24),dp(24),dp(24),dp(24));message.setGravity(Gravity.CENTER);
        message.setText(busy()?(sorting!=null?"Собираем список…":"Ищем треки…"):unfiltered.isEmpty()?"Здесь появятся скачанные треки и файлы с телефона.":"Ничего не найдено");
        return message;
    }
    void show(String query,boolean wide){
        int width=m.contentWidth(),inner=Math.min(1088,width-32);
        boolean compact=m.viewport(true)-m.pageInset()-56<220;
        LinearLayout box=m.add(m.body,m.col(),inner,wide?64:compact?60:88);
        ((LinearLayout.LayoutParams)box.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
        m.spacer(box,7);LinearLayout row=m.add(box,m.row(),F,48);
        play=m.add(row,m.row(),48,48);play.setBackground(primaryFill(dp(24)));m.spacer(row,8);
        int reserve=wide?Math.min(296,Math.round(inner*.39f)):0;
        int available=inner-112-reserve;
        LinearLayout frame=m.add(row,m.row(),0,48,1);
        GradientDrawable fill=rounded(PANEL,dp(24));
        frame.setBackground(fill);m.spacer(frame,14);
        m.add(frame,new Art(m,"search",DIM,19),19,19);m.spacer(frame,8);
        input=m.add(frame,new EditText(m),0,F,1);
        input.setSingleLine();input.setBackground(null);input.setPadding(0,0,0,0);
        input.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        input.setTypeface(type(500));input.setTextSize(15);input.setIncludeFontPadding(false);
        input.setTextColor(PAPER);input.setHintTextColor(DIM);input.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint(available<222?"Поиск":"Поиск по скачанным");input.setContentDescription("Поиск по скачанным");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
        input.setText(query);input.setSelection(input.length());
        input.setOnFocusChangeListener((v,focus)->fill.setStroke(focus?Math.max(1,dp(1.5f)):0,MARK));
        input.setOnEditorActionListener((v,code,event)->{
            if(code!=EditorInfo.IME_ACTION_SEARCH)return false;
            m.h.removeCallbacks(apply);filter(true);hide();return true;
        });
        frame.setOnClickListener(v->{
            if(input!=null){input.requestFocus();m.getSystemService(InputMethodManager.class).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);}
        });
        TextView cross=m.add(frame,m.one("×",24,520,DIM),48,48);clear=cross;
        cross.setGravity(Gravity.CENTER);cross.setContentDescription("Очистить поиск");
        cross.setOnClickListener(v->{if(input!=null){input.setText("");input.requestFocus();}});
        cross.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);
        input.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
            @Override public void afterTextChanged(Editable s){
                if(input==null||s!=input.getText()||!enabled())return;
                m.listQueries.put("saved",s.toString());
                clear.setVisibility(s.length()==0?View.GONE:View.VISIBLE);
                m.h.removeCallbacks(apply);
                // Merge edits delivered in one frame. The scan itself
                // is cancellable and off the UI thread for large lists.
                if(unfiltered.size()>=LibrarySearch.ASYNC_AT&&s.length()>0)m.h.post(apply);
                else filter(true);
            }
        });
        if(!compact||wide){
            if(wide)m.spacer(row,6);else m.spacer(box,5);
            summary=m.add(wide?row:box,m.txt("",14,530,DIM),wide?reserve-12:F,wide?48:24);
            summary.setMaxLines(wide?2:1);
            summary.setEllipsize(TextUtils.TruncateAt.END);
            summary.setAutoSizeTextTypeUniformWithConfiguration(dp(11),Math.max(dp(12),Math.round(summary.getTextSize())),1,android.util.TypedValue.COMPLEX_UNIT_PX);
            summary.setGravity(Gravity.CENTER);
            if(wide)m.spacer(row,6);
        }
        m.spacer(row,8);
        Art scan=m.add(row,m.icon("refresh","local","Проверить файлы на устройстве",PAPER,24),48,48);
        scan.setBackground(rounded(PANEL,dp(24)));
        scan.setOnClickListener(v->{hide();Offline.refresh();m.localMusic.mediaLibrary();});
    }
}
