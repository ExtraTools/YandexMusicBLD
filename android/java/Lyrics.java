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
    Sheet visibleSong(){return isShowing()&&currentTrack()?sheet:null;}
    private final Handler h=new Handler(Looper.getMainLooper());
    private int selected=-1;
    private final boolean immersive;
    private final RsMini.Overlay controls=new RsMini.Overlay();
    private LinearLayout foot,playerRoot;
    private TextView signalText;
    private int headerHeight,signalRevision;
    private int span;
    private final Runnable progress=this::transportProgress;
    private void transportProgress(){
        if(!isShowing()||!host.active||!hasFocus()||foot==null)return;
        if(!currentTrack()){dismiss();return;}
        if(signalText!=null&&signalRevision!=Playback.signalRevision){
            signalRevision=Playback.signalRevision;
            String value=SignalCapsule.caption(current());
            signalText.setText(value);
            ((View)signalText.getParent()).setContentDescription("Качество звука · "+value);
        }
        bindTransport();
        if(Playback.playing())h.postDelayed(progress,on("eco")?980:430);
    }
    private void bindTransport(){
        if(controls.button==null){
            foot.removeAllViews();
            host.add(foot,RsMini.build(host,span,true,this::dismiss,controls),span,64);
        }
        controls.sync();
    }
    private long manualUntil;
    private boolean scrolling,returnToLine;
    private TextView caption;
    private Art control;
    private ListView content;
    // Recycled text views must never receive the end of another line's fade.
    static void color(TextView v,int to,boolean fade){
        Object old=v.getTag();
        if(old instanceof android.animation.ValueAnimator){
            ((android.animation.ValueAnimator)old).cancel();v.setTag(null);
        }
        int from=v.getCurrentTextColor();
        if(from==to)return;
        if(!fade||!v.isAttachedToWindow()||!RsStrip.effects()){v.setTextColor(to);return;}
        android.animation.ValueAnimator a=android.animation.ValueAnimator.ofArgb(from,to);
        a.setDuration(250);a.setInterpolator(RsStrip.EASE);
        a.addUpdateListener(value->{
            if(v.getTag()==a&&v.isAttachedToWindow())v.setTextColor((Integer)value.getAnimatedValue());
            else value.cancel();
        });
        v.setTag(a);a.start();
    }
    private int lineColor(int i){
        return immersive?(selected<0?WHITE:i==selected?ACCENT:0x9effffff):
            i==selected?MARK:sheet.synced()?DIM:PAPER;
    }
    private void updateVisibleLines(boolean animate){
        int first=content.getFirstVisiblePosition()-content.getHeaderViewsCount();
        for(int i=0;i<content.getChildCount();i++){
            int at=first+i;
            View child=content.getChildAt(i);
            if(at>=0&&at<sheet.lines.size()&&child instanceof TextView)
                color((TextView)child,lineColor(at),animate);
        }
    }
    private final BaseAdapter adapter=new BaseAdapter(){
        public int getCount(){return sheet.lines.size();}
        public Cue getItem(int i){return sheet.lines.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View reusable,ViewGroup parent){
            float size=immersive?(sheet.synced()?Math.min(36,Math.max(24,host.viewport(false)/12f)):28):22;
            TextView v=reusable==null?host.txt("",size,740,PAPER):(TextView)reusable;
            v.setText(getItem(i).text);v.setLineSpacing(immersive?0:dp(3),1f);
            host.inset(v,immersive?Math.max(24,(host.viewport(false)-720)/2):24,immersive&&!sheet.synced()?8:12);
            if(immersive){
                v.setGravity(Gravity.CENTER);v.setLetterSpacing(0);
                v.setMinimumHeight(dp((sheet.synced()?24:16)+size*1.2f));
                android.graphics.Typeface display=RsResources.type(700,true);if(display!=null)v.setTypeface(display);
            }
            color(v,lineColor(i),false);
            return v;
        }
    };
    Lyrics(Main activity,Track t,Sheet data){
        super(activity,light&&current()!=t?android.R.style.Theme_Material_Light_NoActionBar:android.R.style.Theme_Material_NoActionBar);host=activity;track=t;sheet=data;immersive=current()==t;
    }
    private boolean currentTrack(){return current()!=null&&current().id.equals(track.id);}
    void positionChanged(){
        h.removeCallbacks(sync);
        if(isShowing()&&host.active&&hasFocus())h.post(sync);
    }
    private void follow(){
        if(selected<0||scrolling)return;
        int row=selected+content.getHeaderViewsCount();
        int offset=immersive?topOffset():Math.max(dp(40),content.getHeight()/3);
        if(immersive?RsStrip.effects():on("motion")&&RsStrip.animationsAllowed())content.smoothScrollToPositionFromTop(row,offset,350);
        else content.setSelectionFromTop(row,offset);
    }
    private int topOffset(){
        boolean wide=host.viewport(false)>=600&&host.viewport(false)>host.viewport(true);
        return dp((wide?36:96)-(sheet.synced()?12:8));
    }
    private View gap(int pixels){
        View space=new View(host);
        space.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        space.setLayoutParams(new AbsListView.LayoutParams(Main.F,pixels));
        return space;
    }
    private final Runnable resumeFollow=this::followNow;
    private void followNow(){
        if(!isShowing()||!host.active||!hasFocus()||scrolling)return;
        manualUntil=0;returnToLine=true;positionChanged();
    }
    private final Runnable sync=new Runnable(){
        public void run(){
            if(!isShowing()||!host.active||!hasFocus())return;
            if(immersive){h.removeCallbacks(progress);transportProgress();}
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
            if(changed){
                boolean fade=immersive&&selected>=0&&row==selected+1&&RsStrip.effects();
                selected=row;updateVisibleLines(fade);
            }
            boolean manual=manualUntil>SystemClock.uptimeMillis()||scrolling;
            if(caption!=null){
                String instruction=!usable?"Сейчас играет другой трек":manual?"К текущей строке":"Нажми на строку для перехода";
                int tint=manual&&usable?MARK:DIM;
                if(!instruction.contentEquals(caption.getText()))caption.setText(instruction);
                if(caption.getCurrentTextColor()!=tint)caption.setTextColor(tint);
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
        super.onWindowFocusChanged(focus);h.removeCallbacks(sync);h.removeCallbacks(progress);
        if(focus){returnToLine=true;h.post(sync);}
    }
    @Override public void onStop(){
        if(playerRoot!=null&&host.capsule!=null&&host.capsule.getParent()==playerRoot.getParent())
            host.capsule.dismiss(false);
        h.removeCallbacksAndMessages(null);
        if(content!=null)updateVisibleLines(false);
        super.onStop();
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);Window w=getWindow();
        w.setBackgroundDrawable(immersive?RsDeck.slope(track,-1):new ColorDrawable(INK));
        LinearLayout root=host.col();root.setFitsSystemWindows(true);setContentView(root);
        if(immersive)playerHeader(root);else{
        LinearLayout bar=host.add(root,host.row(),-1,74);host.inset(bar,10,3);
        Art back=host.add(bar,new Art(host,"back",PAPER,22),46,46);back.setOnClickListener(v->dismiss());back.setContentDescription("Назад");
        LinearLayout labels=host.add(bar,host.col(),0,-2,1);host.inset(labels,10,1);
        host.add(labels,host.one(track.title,17,780,PAPER),-1,27);
        host.add(labels,host.one(track.artist,14,570,DIM),-1,22);
        control=transport(bar,Playback.playing()?"pause":"play");
        }
        content=host.add(root,new Gestures.Songs(host),-1,0,1);content.setDivider(null);
        // Native edge masking keeps the sloping cover colours visible
        // through a partially scrolled lyric instead of cutting the glyphs.
        content.setVerticalFadingEdgeEnabled(true);
        content.setFadingEdgeLength(dp(immersive?26:32));
        content.setVerticalScrollBarEnabled(false);
        if(immersive){
            // Put the lead-in and tail in the scrolling content. Padding causes
            // ListView to push the last line to the bottom on taller phones.
            content.setPadding(0,0,0,0);
            content.addHeaderView(gap(topOffset()),null,false);
            int tail=sheet.synced()?Math.max(dp(32),dp(host.viewport(true)-headerHeight-88)-topOffset()-dp(48)):dp(24);
            content.addFooterView(gap(tail),null,false);
        }else{
            content.setClipToPadding(false);content.setPadding(0,dp(8),0,dp(148));
        }
        content.setAdapter(adapter);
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
                int at=pos-content.getHeaderViewsCount();
                if(at<0||at>=sheet.lines.size())return;
                manualUntil=0;returnToLine=true;h.removeCallbacks(resumeFollow);Playback.seek(sheet.lines.get(at).ms);
            });
            if(!immersive)caption=host.add(root,host.one("Нажми на строку для перехода",13,650,DIM),-1,54);
            if(caption!=null){caption.setGravity(Gravity.CENTER);caption.setOnClickListener(v->{h.removeCallbacks(resumeFollow);resumeFollow.run();});}
        }
        if(immersive){
            span=Math.min(host.viewport(false)-32,680);
            foot=host.add(root,host.col(),-1,88);foot.setGravity(Gravity.CENTER);
            // Materialise the lyric and mini-player together, without a
            // blank frame while the dialog is waiting to receive focus.
            selected=sheet.lineAt(Playback.elapsed());
            if(selected>=0)content.setSelectionFromTop(selected+content.getHeaderViewsCount(),topOffset());
            bindTransport();
        }
    }
    void bindSignal(View target,TextView detail){
        signalText=detail;signalRevision=Playback.signalRevision;
        host.hit(target,"","Качество звука · "+detail.getText());
        target.setOnClickListener(v->{
            if(currentTrack())SignalCapsule.toggle(host,current(),null,playerRoot);
        });
    }
    private void playerHeader(LinearLayout root){
        playerRoot=root;
        int width=host.viewport(false);
        headerHeight=RsDeck.headerHeight(width,host.viewport(true));
        LinearLayout bar=host.add(root,host.row(),-1,headerHeight);
        int side=RsDeck.buttonWidth(width);
        Art back=host.add(bar,new Art(host,"collapse",WHITE,22),side,48);
        back.setOnClickListener(v->dismiss());back.setContentDescription("Свернуть текст");
        host.add(bar,host.icon("share","shareTrack","Поделиться треком",WHITE,20),side,48);
        String title=NowPlaying.origin()[3];
        RsDeck.headerLabels(host,bar,width,side,headerHeight==48,title.isEmpty()?"Сейчас играет":title,false,this);
        host.add(bar,host.icon("devices","devices","Устройства",WHITE,21),side,48);
        Art next=host.add(bar,new Art(host,"queue",WHITE,22),side,48);
        next.setContentDescription("Очередь");
        next.setOnClickListener(v->{dismiss();host.act("queue");});
    }
}
