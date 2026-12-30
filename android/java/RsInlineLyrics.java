package app.local.yandexmusicbld;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Cover-sized mobile RS lyric mode. At most seven wrapped lines are laid
 * out. Large lyrics and artwork never live in an Android state bundle. */
final class RsInlineLyrics {
    private final Main host;
    private FrameLayout stage;
    private LinearLayout group;
    private Track song;
    private int ticket,epoch,last=-2,size;
    private boolean wanted,loading,failed,empty,plain;
    private Lyrics.Sheet sheet;
    private MediaRequest lookup;
    private TextView leaving,spare;
    private final Runnable tick=this::sync;

    RsInlineLyrics(Main main){host=main;}
    private boolean reopen;
    // Keep an immutable list of lines, never an Activity or a View, across
    // configuration changes. Large sheets do not belong in a Binder bundle.
    static final class Memory {
        final String track;
        final boolean inline,plain,full;
        final Lyrics.Sheet lines;
        Memory(Track item,Lyrics.Sheet sheet,boolean usePlain){
            track=item.id;inline=sheet!=null;plain=usePlain;full=false;lines=sheet;
        }
        Memory(Main m){
            track=current()==null?"":current().id;
            inline=m.words.onCover();plain=on("plainLyrics");
            Lyrics.Sheet large=m.lyricsPanel==null?null:m.lyricsPanel.visibleSong();
            full=large!=null;
            lines=full?large:inline?m.words.cached(current()):null;
        }
    }
    void restore(Memory memory){
        if(!memory.inline&&!memory.full){
            wanted=reopen=false;
            return;
        }
        if(!canShow()||!current().id.equals(memory.track)||memory.plain!=on("plainLyrics"))return;
        wanted=memory.inline;plain=memory.plain;song=current();epoch=Net.epoch;
        sheet=memory.lines;reopen=memory.full;
    }
    void resume(){
        if(!reopen)return;
        reopen=false;
        if(same(current())&&canShow()&&host.lyricsPanel==null)host.showLyrics(song,sheet);
    }
    boolean onCover(){return wanted&&canShow()&&"player".equals(host.page);}
    private boolean canShow(){return current()!=null&&Net.signed()&&!on("offline")&&!current().local();}
    boolean unavailable(){return empty&&same(current());}
    private boolean same(Track t){
        return song!=null&&t!=null&&epoch==Net.epoch&&song.id.equals(t.id)&&plain==on("plainLyrics");
    }
    Lyrics.Sheet cached(Track t){return same(t)&&!empty?sheet:null;}
    void destroy(){
        cancel();stop();retire();spare=null;
    }
    private void cancel(){
        if(lookup!=null){lookup.cancel();lookup=null;loading=false;ticket++;}
    }
    void detach(){
        stop();retire();spare=null;
        if(group!=null)group.animate().cancel();
        stage=null;group=null;last=-2;
        if(!onCover()||!same(current()))cancel();
        if(!same(current())){
            ticket++;song=null;failed=empty=loading=false;sheet=null;
            if(epoch!=Net.epoch||current()==null)wanted=false;
        }
    }
    void stop(){host.h.removeCallbacks(tick);}
    void toggle(){
        if(!canShow()||unavailable()||!"player".equals(host.page))return;
        // The first toggle after an account switch must belong to this session.
        // Never re-associate a cached sheet with a different account.
        if(epoch!=Net.epoch){detach();epoch=Net.epoch;}
        wanted=!wanted;
        if(host.deck==null||!host.deck.toggleText())host.draw();
    }
    FrameLayout show(FrameLayout parent,int left,int top,int edge){
        song=current();epoch=Net.epoch;plain=on("plainLyrics");size=edge;
        stage=host.layer(parent,new FrameLayout(host),edge,edge,0,left,top);
        stage.setBackground(rounded(0x10ffffff,dp(Math.max(14,Math.min(26,edge*.075f)))));
        stage.setClipToOutline(true);
        if(sheet!=null)render();
        else if(failed)status(true);
        else request();
        return stage;
    }
    void reveal(){
        if(sheet!=null){
            if(group==null)render();
            else stage.post(this::sync);
        }else if(failed)status(true);
        else if(!loading)request();
    }
    private void status(boolean error){
        if(stage==null)return;
        stage.removeAllViews();
        LinearLayout msg=host.layer(stage,host.col(),F,F,0,0,0);
        msg.setGravity(Gravity.CENTER);
        if(size>=176||!error){
            host.add(msg,new SignalMark(host,ACCENT),25,24);host.spacer(msg,9);
        }
        TextView title=host.add(msg,host.txt(error?"Не удалось загрузить текст":"Загружаем текст…",size<190?13:16,640,0xdfffffff),F,W);
        title.setGravity(Gravity.CENTER);host.inset(title,10,0);
        if(error){
            host.spacer(msg,8);
            TextView retry=host.add(msg,host.one("Повторить",15,760,ON_ACCENT),Math.min(152,size-10),42);
            retry.setGravity(Gravity.CENTER);retry.setBackground(rounded(ACCENT,dp(22)));
            retry.setContentDescription("Повторить загрузку текста");
            retry.setOnClickListener(v->request());Gestures.protect(retry);
        }
    }
    private void request(){
        if(!onCover())return;
        failed=false;status(false);if(loading)return;
        loading=true;
        int n=++ticket,e=epoch;Track track=song;
        MediaRequest read=lookup=new MediaRequest();
        Net.async(e,read,()->{
            Lyrics.Sheet result=null;
            try{result=Net.lyrics(track);}
            catch(Net.Status error){
                if(error.code==404)result=new Lyrics.Sheet();
                else Journal.operation("api_error","lyrics",error.code);
            }catch(Exception error){Journal.operation("api_error","lyrics",-1);}
            if(read.cancelled())return;
            Lyrics.Sheet received=result;
            host.h.post(()->{
                if(ticket!=n||e!=Net.epoch||host.isDestroyed()||lookup!=read)return;
                lookup=null;loading=false;
                if(!same(current()))return;
                sheet=received;empty=sheet!=null&&sheet.lines.isEmpty();failed=sheet==null;
                if(empty){
                    boolean requested=wanted;wanted=false;
                    if(stage!=null&&host.active){
                        if(requested)host.toast("У трека нет текста");
                        if(host.deck==null||!host.deck.toggleText())host.changed();
                    }
                }else if(stage!=null&&onCover()){
                    if(failed)status(true);else render();
                }
            });
        });
    }
    private void render(){
        stage.removeAllViews();last=-2;
        // Measure the short stack to its intrinsic height. Measuring every
        // word against the remaining cover height clips the last visible
        // baseline one line gap too early. The stage owns the rounded clip.
        group=host.layer(stage,new LinearLayout(host){
            @Override protected void onMeasure(int width,int height){
                super.onMeasure(width,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
            }
        },F,W,0,0,0);
        group.setOrientation(LinearLayout.VERTICAL);
        int pad=24;
        group.setPadding(dp(pad),dp(40),dp(pad),0);
        stage.setContentDescription("Развернуть текст песни");
        stage.setOnClickListener(v->{if(onCover()&&same(current())&&sheet!=null)host.showLyrics(current(),sheet);});
        Gestures.protect(stage);
        host.layer(stage,new Expand(host),48,48,Gravity.TOP|Gravity.RIGHT,0,4).setTranslationX(-dp(4));
        stage.post(this::sync);
    }
    private void retire(){
        if(leaving==null)return;
        TextView text=leaving;leaving=null;
        text.animate().cancel();
        if(text.getParent() instanceof ViewGroup)((ViewGroup)text.getParent()).removeView(text);
        text.setTranslationY(0);text.setAlpha(1f);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        spare=text;
    }
    // Move the outgoing line outside the column for the duration of the
    // slide. Existing wrapped lines keep their layouts and accessibility IDs.
    private float slide(int duration){
        TextView first=(TextView)group.getChildAt(0);
        int height=first.getHeight();
        if(height<=0||height>dp(size))return 0;
        float start=Math.min(group.getTranslationY(),dp(size/4f));
        FrameLayout.LayoutParams box=new FrameLayout.LayoutParams(first.getWidth(),height);
        box.leftMargin=first.getLeft();box.topMargin=first.getTop();
        Lyrics.color(first,first.getCurrentTextColor(),false);
        group.removeViewAt(0);stage.addView(first,1,box);leaving=first;
        first.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        first.setTranslationY(start);
        first.animate().translationY(-height).alpha(0).setDuration(duration)
            .setInterpolator(RsMotion.MOVE).withEndAction(()->{if(leaving==first)retire();}).start();
        return height+start;
    }
    void sync(){
        stop();
        if(group==null||!host.active||!same(current())||sheet==null||!onCover()||host.lyricsPanel!=null)return;
        if(!stage.isShown()||host.scroll.getScrollY()>stage.getTop()+stage.getHeight())return;
        int pos=Playback.elapsed(),row=sheet.lineAt(pos);
        if(row!=last){
            int start=Math.max(0,row);
            boolean transition=last>=0&&row==last+1&&RsStrip.effects()&&group.getChildCount()>0;
            int duration=300;
            if(transition&&row+1<sheet.lines.size()){
                int remaining=sheet.lines.get(row+1).ms-pos;
                duration=(int)Math.max(110,Math.min(300,(long)remaining*80/Math.max(1,number("speed",100))));
            }
            group.animate().cancel();retire();
            float offset=transition?slide(duration):0;
            group.setTranslationY(0);
            float font=Math.min(32,Math.max(19,size/11f));
            int gap=20;
            int count=Math.min(7,sheet.lines.size()-start);
            for(int i=0;i<count;i++){
                TextView text;
                if(i<group.getChildCount())text=(TextView)group.getChildAt(i);
                else if(spare!=null){
                    text=host.add(group,spare,F,W);spare=null;
                }else{
                    text=host.add(group,host.txt("",font,740,WHITE),F,W);
                    Typeface display=RsResources.type(700,true);if(display!=null)text.setTypeface(display);
                    text.setPadding(0,0,0,dp(gap));text.setGravity(Gravity.CENTER_HORIZONTAL);
                    text.setMaxLines(5);text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
                String line=sheet.lines.get(start+i).text;
                if(!line.contentEquals(text.getText()))text.setText(line);
                if(i==0&&transition)Lyrics.color(text,0x9effffff,false);
                Lyrics.color(text,row<0?WHITE:i==0?ACCENT:0x9effffff,i==0&&transition);
            }
            if(group.getChildCount()>count)group.removeViews(count,group.getChildCount()-count);
            last=row;
            if(offset>0){
                group.setTranslationY(offset);
                group.animate().translationY(0).setDuration(duration).setInterpolator(RsMotion.MOVE).start();
            }
        }
        if(!sheet.synced()||!Playback.playing())return;
        int upcoming=row+1<sheet.lines.size()?sheet.lines.get(row+1).ms:0;
        String delay=call("lyricDelay","playing",1,"current",1,"buffering",Playback.waiting()?1:0,
            "position",pos,"next",upcoming,"speed",number("speed",100),"eco",get("eco"));
        if(!delay.isEmpty())host.h.postDelayed(tick,Long.parseLong(delay));
    }
    private static final class Expand extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Expand(Main main){
            super(main);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(1.7f));paint.setColor(0xb3ffffff);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas c){
            c.translate(getWidth()*.5f,getHeight()*.5f);
            float a=dp(8),b=dp(3);
            for(int i=0;i<4;i++){
                c.drawLine(-a,-a,-b,-a,paint);c.drawLine(-a,-a,-a,-b,paint);c.rotate(90);
            }
        }
    }
}
