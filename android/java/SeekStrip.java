package app.local.yandexmusicbld;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Home capsule and dock share a progress clock, with distinct contours. */
final class SeekStrip extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress;
    private Path fill,outline;
    private ProgressClock clock;
    private PaintTick repaint;
    private int duration;
    private float level,lip;
    private boolean moves,running,dock;
    private int delay,accent,base=0x38ffffff;
    SeekStrip(Context c){super(c);p.setColor(ACCENT);}
    void mini(int color,int ink){
        dock=true;
        base=(ink&0xffffff)|0x2a000000;
        wave();accent=color;
    }
    void animationPolicy(){
        moves=on("motion")&&RsStrip.animationsAllowed();
        delay=on("limit")&&number("fps",30)<=15?66:dock?55:42;
        if(!moves){
            if(repaint!=null)repaint.cancel();
            if(running){running=false;invalidate();}
        }
    }
    void wave(){
        fill=new Path();outline=new Path();accent=ACCENT;clock=new ProgressClock();
        animationPolicy();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void pulse(){if(running&&duration>0)invalidate();}
    boolean interpolates(){return running&&duration>0;}
    int playhead(long now){return clock!=null&&running&&duration>0?clock.position(now):-1;}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        // The user can change Android's animation scale without recreating
        // the page. A stopped wave must not start a separate strip timer.
        if(focused){
            if(fill!=null)animationPolicy();
            pulse();
        }else if(repaint!=null)repaint.cancel();
    }
    void set(int elapsed,int length){set(elapsed,length,0);}
    void set(int elapsed,int length,int speed){
        float next=length>0?Math.min(1,Math.max(0,(float)elapsed/length)):0;
        boolean active=fill!=null&&moves&&speed>0&&android.animation.ValueAnimator.areAnimatorsEnabled();
        duration=length;
        if(clock!=null)clock.sample(elapsed,length,active?speed:0,android.os.SystemClock.uptimeMillis());
        if(active!=running||Math.round(progress*getWidth())!=Math.round(next*getWidth()))invalidate();
        running=active;progress=next;
    }
    @Override protected void onSizeChanged(int w,int h,int priorW,int priorH){
        if(fill==null||w<1)return;
        // The parent masks the strip on hardware. Reproduce its lower edge
        // for software drawing, which ignores clipToOutline.
        float radius=dp(dock?20:28);
        outline.rewind();outline.addRoundRect(0,h-2*radius,w,h,radius,radius,Path.Direction.CW);
        float depth=h*(dock?.42f:.48f);
        level=h-depth;
        lip=radius-(float)Math.sqrt(Math.max(0,depth*(2*radius-depth)));
    }
    @Override protected void onDraw(Canvas c){
        float w=getWidth(),h=getHeight();
        if(fill==null){c.drawRoundRect(0,0,w*progress,h,dp(2),dp(2),p);return;}
        Main main=(Main)getContext();
        boolean active=running&&getWindowVisibility()==VISIBLE&&isShown()&&hasWindowFocus()&&main.active;
        float played=active&&duration>0?(float)clock.position(getDrawingTime())/duration:progress;
        int save=c.save();
        if(!c.isHardwareAccelerated())c.clipPath(outline);
        p.setColor(base);c.drawRect(-1,level,w+1,h+1,p);
        if(dock&&played>0){
            // A broad swell travels with the head, tapering into the rail
            // at both ends. The parent clips the fill at its rounded edge.
            float end=played>=1?w+1:lip+(w-2*lip)*played;
            float drift=active?(float)Math.sin((getDrawingTime()%3800)*Math.PI/1900):0;
            float span=Math.min(dp(88),Math.max(0,end-lip));
            float peak=end-span*(.29f+.045f*drift);
            float lift=h*(.24f+.055f*drift)*Math.min(1,span/Math.max(1,dp(42)));
            fill.rewind();fill.moveTo(-1,h+1);fill.lineTo(-1,level);fill.lineTo(end-span,level);
            fill.cubicTo(end-span*.61f,level,peak-span*.19f,level-lift,peak,level-lift);
            fill.cubicTo(peak+span*.17f,level-lift,end-span*.08f,level,end,level);
            fill.lineTo(end,h+1);fill.close();
            p.setColor(accent);c.drawPath(fill,p);
        }else if(played>0){
            float end=played>=1?w+1:lip+(w-2*lip)*played;
            // Flat bottom and one shallow crest on the played part. No
            // repeating sine or rounded stroke caps at either end.
            float drift=active?(float)Math.sin((getDrawingTime()%4800)*Math.PI/2400):0;
            float span=Math.max(0,end-lip);
            float peak=lip+span*(.57f+.14f*drift);
            float width=Math.min(dp(30),span*.28f);
            float height=h*(.20f+.036f*drift)*Math.min(1,span/Math.max(1,dp(30)));
            fill.rewind();fill.moveTo(-1,h+1);fill.lineTo(-1,level);
            fill.lineTo(peak-width,level);
            fill.cubicTo(peak-width*.53f,level,peak-width*.40f,level-height,peak,level-height);
            fill.cubicTo(peak+width*.24f,level-height,peak+width*.45f,level,peak+width,level);
            fill.lineTo(end,level);fill.lineTo(end,h+1);fill.close();
            p.setColor(accent);c.drawPath(fill,p);
        }
        c.restoreToCount(save);
        // The large wave is already paced against vsync. Avoid an independent
        // animation timer and a second whole-window submission for this strip.
        if(active&&duration>0&&(dock||main.waveSurface==null||!main.waveSurface.drivesProgress())){
            if(repaint==null)repaint=new PaintTick(this);
            repaint.request(delay);
        }else if(repaint!=null)repaint.cancel();
    }
}
