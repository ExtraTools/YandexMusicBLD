package app.local.yandexmusicbld;

import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

final class Lyrics extends Dialog {
    static final class Cue {
        final String text;
        final int ms;
        Cue(String value,int time){text=value;ms=time;}
    }
    static final class Sheet {
        final ArrayList<Cue> lines=new ArrayList<>();
        boolean synced(){return !lines.isEmpty()&&lines.get(0).ms>=0;}
        static Sheet parse(String input){
            Sheet sheet=new Sheet();
            String timed=timedText(input.replace("\ufeff",""));
            if(!timed.isEmpty()){
                for(String row:timed.split("\n")){
                    int sep=row.indexOf('\t');
                    if(sep>0)sheet.lines.add(new Cue(row.substring(sep+1),Integer.parseInt(row.substring(0,sep))));
                }
                sheet.lines.sort(Comparator.comparingInt(c->c.ms));
            }else{
                for(String words:input.split("\r?\n")){
                    String text=words.trim();
                    if(!text.isEmpty())sheet.lines.add(new Cue(text,-1));
                }
            }
            return sheet;
        }
        // Run only when the position changes. Don't parse the song for each frame.
        int lineAt(int pos){
            if(!synced())return -1;
            int lo=0, hi=lines.size();
            while(lo<hi){
                int mid=(lo+hi)>>>1;
                if(lines.get(mid).ms<=pos)lo=mid+1;else hi=mid;
            }
            return lo-1;
        }
    }

    private final Main host;
    private final Track track;
    private final Sheet sheet;
    private final Handler h=new Handler(Looper.getMainLooper());
    private int selected=-1;
    private long manualUntil;
    private boolean scrolling,returnToLine;
    private TextView caption;
    private Art control;
    private ListView content;
    private final BaseAdapter adapter=new BaseAdapter(){
        public int getCount(){return sheet.lines.size();}
        public Cue getItem(int i){return sheet.lines.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View reusable,ViewGroup parent){
            TextView v=reusable==null?host.txt("",22,780,PAPER):(TextView)reusable;
            v.setText(getItem(i).text);v.setLineSpacing(dp(3),1f);host.inset(v,24,12);
            v.setTextColor(i==selected?MARK:sheet.synced()?DIM:PAPER);
            return v;
        }
    };
    Lyrics(Main activity,Track t,Sheet data){
        super(activity,light?android.R.style.Theme_Material_Light_NoActionBar:android.R.style.Theme_Material_NoActionBar);host=activity;track=t;sheet=data;
    }
    private boolean currentTrack(){return current()!=null&&current().id.equals(track.id);}
    void positionChanged(){
        h.removeCallbacks(sync);
        if(isShowing()&&host.active&&hasFocus())h.post(sync);
    }
    private void follow(){
        if(selected<0||scrolling)return;
        int offset=Math.max(dp(40),content.getHeight()/3);
        if(on("motion")&&!on("eco"))content.smoothScrollToPositionFromTop(selected,offset,300);
        else content.setSelectionFromTop(selected,offset);
    }
    private final Runnable resumeFollow=this::followNow;
    private void followNow(){
        if(!isShowing()||!host.active||!hasFocus()||scrolling)return;
        manualUntil=0;returnToLine=true;positionChanged();
    }
    private final Runnable sync=new Runnable(){
        public void run(){
            if(!isShowing()||!host.active||!hasFocus())return;
            boolean usable=currentTrack();
            boolean playing=usable&&Playback.playing();
            if(control!=null){
                control.transport(playing);
                control.setVisibility(usable?View.VISIBLE:View.GONE);
            }
            if(!sheet.synced())return;
            int pos=usable?Playback.elapsed():0;
            int row=usable?sheet.lineAt(pos):-1;
            boolean changed=row!=selected;
            if(changed){selected=row;adapter.notifyDataSetChanged();}
            boolean manual=manualUntil>SystemClock.uptimeMillis()||scrolling;
            if(caption!=null){
                caption.setText(!usable?"Сейчас играет другой трек":manual?"К текущей строке":"Нажми на строку для перехода");
                caption.setTextColor(manual&&usable?MARK:DIM);
            }
            if((changed||returnToLine)&&!manual&&usable){returnToLine=false;follow();}
            int upcoming=row+1<sheet.lines.size()?sheet.lines.get(row+1).ms:0;
            String delay=call("lyricDelay","playing",playing?1:0,"current",usable?1:0,"buffering",Playback.waiting()?1:0,
                "position",pos,"next",upcoming,"speed",number("speed",100),"eco",get("eco"));
            if(!delay.isEmpty())h.postDelayed(this,Long.parseLong(delay));
        }
    };
    private Art transport(LinearLayout row,String mode){
        Art button=host.add(row,host.hit(new Art(host,mode,ON_ACCENT,22),"play",mode.equals("pause")?"Пауза":"Играть"),46,46);
        button.setBackground(primaryFill(dp(23)));
        button.setOnClickListener(v->{if(currentTrack())host.act("play");});
        return button;
    }
    boolean hasFocus(){return getWindow()!=null&&getWindow().getDecorView().hasWindowFocus();}
    public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);h.removeCallbacks(sync);
        if(focus){returnToLine=true;h.post(sync);}
    }
    @Override public void onStop(){h.removeCallbacksAndMessages(null);super.onStop();}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);Window w=getWindow();
        w.setBackgroundDrawable(new ColorDrawable(INK));
        LinearLayout root=host.col();root.setFitsSystemWindows(true);setContentView(root);
        LinearLayout bar=host.add(root,host.row(),-1,74);host.inset(bar,10,3);
        Art back=host.add(bar,new Art(host,"back",PAPER,22),46,46);back.setOnClickListener(v->dismiss());back.setContentDescription("Назад");
        LinearLayout labels=host.add(bar,host.col(),0,-2,1);host.inset(labels,10,1);
        host.add(labels,host.one(track.title,17,780,PAPER),-1,27);
        host.add(labels,host.one(track.artist,14,570,DIM),-1,22);
        control=transport(bar,Playback.playing()?"pause":"play");
        content=host.add(root,new Gestures.Songs(host),-1,0,1);content.setDivider(null);
        content.setVerticalFadingEdgeEnabled(true);content.setFadingEdgeLength(dp(32));
        content.setVerticalScrollBarEnabled(false);content.setAdapter(adapter);content.setClipToPadding(false);
        content.setPadding(0,dp(8),0,dp(148));
        content.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScroll(AbsListView v,int a,int b,int c){}
            public void onScrollStateChanged(AbsListView v,int st){
                ((Gestures.Songs)v).scrolling(st);
                if(st==SCROLL_STATE_TOUCH_SCROLL){
                    scrolling=true;manualUntil=SystemClock.uptimeMillis()+6000;
                    h.removeCallbacks(resumeFollow);positionChanged();
                }
                if(st==SCROLL_STATE_IDLE&&scrolling){
                    scrolling=false;manualUntil=SystemClock.uptimeMillis()+6000;
                    h.removeCallbacks(resumeFollow);h.postDelayed(resumeFollow,6000);
                }
            }
        });
        if(sheet.synced()){
            content.setOnItemClickListener((p,v,pos,id)->{
                if(!currentTrack()){host.toast("Включи этот трек для перехода по тексту");return;}
                manualUntil=0;returnToLine=true;h.removeCallbacks(resumeFollow);Playback.seek(sheet.lines.get(pos).ms);
            });
            caption=host.add(root,host.one("Нажми на строку для перехода",13,650,DIM),-1,54);
            caption.setGravity(Gravity.CENTER);caption.setOnClickListener(v->{h.removeCallbacks(resumeFollow);resumeFollow.run();});
        }
    }
}
