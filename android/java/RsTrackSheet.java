package app.local.yandexmusicbld;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Layout in android/ui/sheets.slint: header, wave, round actions, rows.
 * Device entries keep their short panel. Extra file and queue actions remain
 * available from the title row. The player has a separate artist row. */
final class RsTrackSheet {
    private final Main m;
    private final Track song;
    private final Consumer<String> callback;
    private final int ticket=Net.epoch;
    private final String page;
    private final Dialog dialog;
    private final LinearLayout list,root;
    private final ScrollView scroll;
    private final int width;
    private boolean playerMenu;
    private final List<String[]> extra=new ArrayList<>();

    RsTrackSheet(Main host,Track track,Consumer<String> command){
        m=host;song=track;callback=command;page=m.page;
        if(m.options!=null)m.options.dismiss();
        dialog=new Dialog(m);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setOnDismissListener(d->{if(m.options==dialog)m.options=null;});
        dialog.setCanceledOnTouchOutside(true);
        m.options=dialog;
        width=Math.max(220,Math.min(520,m.viewport(false)));
        root=m.col();
        GradientDrawable bg=new GradientDrawable();bg.setColor(SHEET);
        int r=dp(28);
        bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});root.setBackground(bg);
        View handle=m.add(root,new FrameLayout(m),F,28);
        View bar=m.layer((FrameLayout)handle,new View(m),40,4,Gravity.CENTER_HORIZONTAL,0,8);
        bar.setBackground(rounded(Main.mix(SHEET,PAPER,.24f),dp(2)));
        handle.setContentDescription("Закрыть меню трека");
        handle.setOnClickListener(v->dialog.dismiss());
        handle.setOnTouchListener(new Pull());
        scroll=m.add(root,new ScrollView(m),F,W,1);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        list=m.col();scroll.addView(list,new ScrollView.LayoutParams(F,W));
    }

    private final class Pull implements View.OnTouchListener {
        private float start;
        @Override public boolean onTouch(View v,MotionEvent event){
            float delta=Math.max(0,event.getRawY()-start);
            switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    root.animate().cancel();start=event.getRawY();return true;
                case MotionEvent.ACTION_MOVE:
                    root.setTranslationY(delta);return true;
                case MotionEvent.ACTION_UP:
                    if(delta>=Math.min(dp(64),root.getHeight()*.25f)||delta<dp(5)){v.performClick();return true;}
                    break;
                case MotionEvent.ACTION_CANCEL:break;
                default:return true;
            }
            root.animate().translationY(0).setDuration(on("motion")?145:0).start();return true;
        }
    }

    private boolean currentScreen(){
        return ticket==Net.epoch&&m.active&&!m.isDestroyed()&&!m.isFinishing()&&m.page.equals(page)&&(!playerMenu||current()==song);
    }
    private void pick(String id){
        if(!dialog.isShowing()||!currentScreen())return;
        dialog.dismiss();callback.accept(id);
    }
    private void button(View item,String[] line){
        m.hit(item,"",line[4]);item.setFocusable(true);
        item.setOnClickListener(v->pick(line[0]));
    }

    private void more(){
        if(!currentScreen())return;
        dialog.dismiss();
        StringBuilder rows=new StringBuilder();
        for(String[] entry:extra)rows.append(entry[0]).append('\t').append(entry[1]).append('\n');
        ChoiceSheet.showRows(m,song.title,rows.toString(),"",id->{if(currentScreen())callback.accept(id);});
    }
    private void track(){
        m.spacer(list,10);
        LinearLayout row=m.add(list,m.row(),F,80);m.inset(row,16,0);
        if(Artwork.visible()){
            CoverView art=m.add(row,new CoverView(m),80,80);m.artwork(art,song,200);
            art.setBackground(rounded(PANEL,dp(8)));art.setClipToOutline(true);
            m.spacer(row,12);
        }
        LinearLayout words=m.add(row,m.col(),0,W,1);
        m.add(words,m.one((song.local()||Offline.saved(song)?"✓  ":"")+song.title,22,700,PAPER),F,29);
        m.add(words,m.one(playerMenu?(song.ms>0?clock(song.ms):""):song.artist,15,400,DIM),F,23);
        if(!extra.isEmpty()){
            row.setContentDescription("Другие действия с треком");
            row.setOnClickListener(v->more());
            row.setOnLongClickListener(v->{more();return true;});
        }
        if(playerMenu)artistLine();
    }
    private void artistLine(){
        m.spacer(list,16);
        LinearLayout row=m.add(list,m.row(),F,36);m.inset(row,16,0);
        if(Artwork.visible()){
            CoverView face=m.add(row,new CoverView(m),36,36);
            Artwork.card(face,song.look(2),dp(54),true);
            m.spacer(row,8);
        }
        m.add(row,m.one(song.artist,17,400,STRONG),0,F,1);
        if(!song.artistId.isEmpty()&&!on("offline")){
            m.hit(row,"","Перейти к исполнителю");
            row.setOnClickListener(v->pick("artist"));
        }
    }
    private void radio(String[] line){
        m.spacer(list,playerMenu?24:18);
        LinearLayout box=m.add(list,m.row(),F,72);m.inset(box,16,0);
        LinearLayout wave=m.add(box,m.row(),F,F);
        wave.setBackground(rounded(PANEL,dp(20)));m.inset(wave,12,0);
        Art mark=m.add(wave,new Art(m,"burst",ON_ACCENT,24),44,44);
        mark.setBackground(rounded(ACCENT,dp(22)));m.spacer(wave,12);
        LinearLayout words=m.add(wave,m.col(),0,W,1);
        m.add(words,m.one(line[1],13,540,DIM),F,20);
        m.add(words,m.one(song.title,18,800,PAPER),F,26);
        button(wave,line);Gestures.protect(wave);
    }
    private void row(String[] line){
        String id=line[0];
        boolean negative=id.equals("dislike")||id.equals("undislike")||id.equals("erase");
        if(negative){
            m.spacer(list,playerMenu?17:12);
            View bar=m.add(list,new View(m),F,1);bar.setBackgroundColor(LINE);
            ((LinearLayout.LayoutParams)bar.getLayoutParams()).setMargins(dp(16),0,dp(16),0);
            m.spacer(list,7);
        }
        int ink=negative?DIM:STRONG;
        LinearLayout row=m.add(list,m.row(),F,48);m.inset(row,16,0);m.spacer(row,6);
        m.add(row,new Art(m,line[2],ink,24),24,24);m.spacer(row,14);
        m.add(row,m.one(line[1],17,520,ink),0,F,1);button(row,line);
    }
    void show(String data){
        List<String[]> actions=new ArrayList<>(),rows=new ArrayList<>();
        String[] station=null;
        for(String raw:data.split("\n")){
            String[] line=raw.split("\t",-1);
            if(line.length!=5)continue;
            switch(line[3]){
                case "byline":playerMenu=true;break;
                case "wave":station=line;break;
                case "round":actions.add(line);break;
                case "row":rows.add(line);break;
                case "other":extra.add(line);break;
            }
        }
        track();
        if(station!=null)radio(station);
        if(!actions.isEmpty()){
            m.spacer(list,station==null?28:playerMenu?41:24);
            roundActions(actions);
            if(!rows.isEmpty())m.spacer(list,playerMenu?4:20);
        }else if(!rows.isEmpty())m.spacer(list,22);
        for(String[] row:rows)row(row);
        m.spacer(list,rows.isEmpty()?28:20);
        present();
    }
    private void roundActions(List<String[]> actions){
        LinearLayout strip=m.add(list,m.row(),F,100);strip.setGravity(Gravity.CENTER_HORIZONTAL);
        int span=Math.min(96,width/Math.max(1,actions.size()));
        for(String[] line:actions){
            LinearLayout col=m.add(strip,m.col(),span,F);col.setGravity(Gravity.CENTER_HORIZONTAL);
            int tint="liked".equals(line[2])?MARK:STRONG;
            Art action=m.add(col,new Art(m,line[2],tint,28),64,64);
            action.setBackground(rounded(Main.mix(SHEET,PAPER,.07f),dp(32)));
            m.spacer(col,12);
            TextView word=m.add(col,m.one(line[1],14,500,STRONG),F,24);
            word.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            word.setGravity(Gravity.CENTER);
            button(col,line);
        }
    }
    private void present(){
        dialog.setContentView(root);
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setDimAmount(.60f);
        window.setGravity(Gravity.BOTTOM);
        int maximum=dp(Math.max(177,m.viewport(true)));
        root.measure(View.MeasureSpec.makeMeasureSpec(dp(width),View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maximum,View.MeasureSpec.AT_MOST));
        RsPanel.motion(dialog.getWindow());dialog.show();window.setLayout(dp(width),Math.min(maximum,root.getMeasuredHeight()));
    }
}
