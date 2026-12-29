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

/** The fixed search bar on the second tab of "Мне нравится". Filtering only
 * updates the existing adapter. Neither the keyboard nor the IME composing
 * region should be torn down while the user is typing. */
final class RsSaved {
    private final Main m;
    private BaseAdapter rows;
    private final ArrayList<Track> unfiltered=new ArrayList<>();
    private Offline.Totals totals;
    private EditText input;
    private TextView summary;
    private View clear;
    private LinearLayout play;
    private final Runnable apply=()->filter(true);
    RsSaved(Main main){m=main;}
    boolean enabled(){return !blood&&"likes".equals(m.page)&&m.savedOnly;}
    boolean focused(){return enabled()&&input!=null&&input.hasFocus();}
    void detach(){
        m.h.removeCallbacks(apply);
        if(input!=null&&input.hasFocus())hide();
        unfiltered.clear();totals=null;input=null;rows=null;summary=null;play=null;clear=null;
    }
    void hide(){
        if(input==null)return;
        m.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(),0);
        input.clearFocus();
    }
    void snapshot(Offline.Totals totals){
        this.totals=totals;unfiltered.clear();unfiltered.addAll(m.visible);
    }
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
        if(parts!=null)for(Track item:unfiltered)if(item.matches(parts))m.visible.add(item);
        paint();rows.notifyDataSetChanged();
        if(reset&&m.list!=null){
            m.positions.remove("likes");m.offsets.remove("likes");m.list.setSelection(0);
        }
    }
    private void paint(){
        if(play==null)return;
        boolean any=!m.visible.isEmpty();
        if(summary!=null&&totals!=null)summary.setText(totals.label(m.visible.size()));
        String[] action=m.listAction();
        play.removeAllViews();
        m.add(play,new Art(m,action[0],ON_ACCENT,24),48,48);
        play.setContentDescription(any?action[2]:"Слушать скачанные");
        play.setEnabled(any);play.setAlpha(any?1f:.46f);
        play.setOnClickListener(v->{if(!m.visible.isEmpty()){hide();m.act(action[1]);}});
    }
    TextView empty(View old){
        TextView message=old instanceof TextView?(TextView)old:m.txt("",16,520,DIM);
        message.setLayoutParams(new AbsListView.LayoutParams(F,W));
        message.setPadding(dp(24),dp(24),dp(24),dp(24));message.setGravity(Gravity.CENTER);
        message.setText(unfiltered.isEmpty()?"Здесь появятся скачанные треки и файлы с телефона.":"Ничего не найдено");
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
                // Small libraries stay synchronous, large ones merge IME bursts.
                if(unfiltered.size()>1200)m.h.postDelayed(apply,85);else filter(true);
            }
        });
        if(!compact||wide){
            if(wide)m.spacer(row,6);else m.spacer(box,5);
            summary=m.add(wide?row:box,m.one("",14,530,DIM),wide?reserve-12:F,wide?48:24);
            summary.setGravity(Gravity.CENTER);
            if(wide)m.spacer(row,6);
        }
        m.spacer(row,8);
        Art scan=m.add(row,m.icon("refresh","local","Проверить файлы на устройстве",PAPER,24),48,48);
        scan.setBackground(rounded(PANEL,dp(24)));
        scan.setOnClickListener(v->{hide();Offline.refresh();m.localMusic.mediaLibrary();});
    }
}
