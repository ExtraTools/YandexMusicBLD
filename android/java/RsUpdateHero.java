package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import static app.local.yandexmusicbld.Core.*;

/** The artwork always uses the same aspect ratio, even while the history
 * scrolls under the toolbar. Checking for updates lights the silk once. */
final class RsUpdateHero extends Art implements ReleaseImages.Target {
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private final RectF dst=new RectF();
    private final Runnable redraw=this::invalidate;
    private final Shader glint=new RadialGradient(0,0,1,
        new int[]{0xfffffad3,0x68ffdc37,0x16fc9e00,0x00ff9800},new float[]{0,.12f,.46f,1},Shader.TileMode.CLAMP);
    private final Shader edge=new LinearGradient(0,0,0,1,INK,INK&0xffffff,Shader.TileMode.CLAMP);
    private final Shader paper=light?new LinearGradient(0,0,0,1,
        new int[]{0x00ffefcc,0x0cfff1cd,0x54fff0d6,0xdcfffaeb,0xf5fffcf8,INK},
        new float[]{0,.15f,.34f,.59f,.79f,1},Shader.TileMode.CLAMP):null;
    private final boolean moving;
    private final int delay;
    private int scroll,top;
    private long readyAt;
    private ReleaseImages image;
    private float units;
    private Bitmap[] glyphs;

    RsUpdateHero(Context c){
        super(c,"updateArt",0,0);
        moving=RsStrip.animationsAllowed()&&on("motion");
        delay=on("limit")?Math.max(0,1000/Math.max(15,number("fps",30))-7):0;
        brush.setTypeface(type(650));
    }
    void topInset(int pixels){top=pixels;}
    void position(int y){
        int limit=getHeight()-top-dp(56);
        int next=limit>0?Math.min(limit,y):y;
        if(scroll!=next){scroll=next;invalidate();}
    }
    @Override void badge(String target,String hint,boolean upgrade){
        super.badge(target,hint,upgrade);
        ReleaseImages.request(this,version);
    }
    boolean loaded(){return glyphs!=null;}
    @Override public void images(ReleaseImages value){
        image=value;
        if(value.digits!=null){
            units=value.logo.getWidth()+64;
            glyphs=new Bitmap[version.length()];
            for(int i=0;i<glyphs.length;i++){
                char ch=version.charAt(i);
                glyphs[i]=value.digits[ch=='.'?10:ch-'0'];
                units+=glyphs[i].getWidth()+3;
            }
        }
        if(isLaidOut()&&isShown()&&moving)readyAt=SystemClock.uptimeMillis();
        invalidate();
    }
    private static float unit(float x){return Math.max(0,Math.min(x,1));}
    private static float ease(float x){x=unit(x);return x*x*(3-2*x);}
    private void tile(Canvas c,Bitmap item,float x,float cy,float scale){
        float height=item.getHeight()*scale;
        dst.set(x,cy-height*.5f,x+item.getWidth()*scale,cy+height*.5f);
        c.drawBitmap(item,null,dst,brush);
    }
    private void chrome(Canvas c,float cx,float cy,float width,float height,float opacity){
        if(!loaded()){
            // A plain label is needed only if decoding failed. Never flash
            // placeholder numerals while the worker is preparing the art.
            if(image!=null)label(c,version+"  α",WHITE,cx-width*.5f,cy,width,height*.8f,opacity);
            return;
        }
        float scale=Math.min(width/units,height/image.logo.getHeight());
        float x=cx-units*scale*.5f;
        brush.setColor(Color.WHITE);
        brush.setAlpha(Math.round(255*opacity));
        for(int i=0;i<glyphs.length;i++){
            Bitmap tile=glyphs[i];
            tile(c,tile,x,cy+(version.charAt(i)=='.'?102*scale:0),scale);
            x+=(tile.getWidth()+3)*scale;
        }
        tile(c,image.logo,x+64*scale,cy+2*scale,scale);
    }
    private void label(Canvas c,String text,int color,float x,float y,float width,float size,float opacity){
        brush.setColor(color);brush.setAlpha(Math.round(255*opacity));
        brush.setTextSize(size);
        float measured=brush.measureText(text);
        if(measured>width)brush.setTextSize(size*width/measured);
        c.drawText(text,x,y-(brush.ascent()+brush.descent())*.5f,brush);
    }
    private void gradient(Canvas c,Shader shade,float x,float y,float w,float h,float opacity){
        c.save();c.translate(x,y);c.scale(w,h);
        brush.setColor(Color.WHITE);brush.setShader(shade);brush.setAlpha(Math.round(255*opacity));
        c.drawRect(-1,0,1,1,brush);brush.setShader(null);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),expanded=getHeight()-top;
        if(w<1||expanded<1)return;
        long now=SystemClock.uptimeMillis();
        boolean animate=moving&&hasWindowFocus()&&isShown()&&getWindowVisibility()==VISIBLE&&ValueAnimator.areAnimatorsEnabled();
        float collapse=unit((float)scroll/Math.max(1,expanded-dp(56)));
        float h=top+expanded+(dp(56)-expanded)*collapse;
        float fade=readyAt==0||!animate?1:ease((now-readyAt)/178f);
        float visible=1-ease((collapse-.12f)/.72f);
        float opacity=visible*fade;
        boolean shine=animate&&check>0&&now>=check&&now-check<870&&opacity>0;
        float width=Math.min(w,dp(600));
        boolean wide=width>expanded*2.9f;
        float left=(w-width)*.5f;
        float rise=top+dp(56);
        float centre=rise+(expanded-dp(wide?56:97))*(wide?.48f:.54f);
        centre+=(rise-centre)*collapse;
        float foot=wide?centre:h-dp(expanded<dp(200)?24:30);
        c.save();c.clipRect(0,0,w,h);c.drawColor(Color.BLACK);
        if(opacity>0&&image!=null&&image.wave!=null){
            float y=top+dp(32);
            brush.setColor(Color.WHITE);brush.setAlpha(Math.round(255*opacity));
            dst.set(0,y,w,h);c.drawBitmap(image.wave,null,dst,brush);
            if(shine){
                float p=(now-check)/870f;
                float beam=(float)Math.sin(p*Math.PI);
                float x=w*(.11f+.74f*p),cy=y+(h-y)*(.735f-.532f*ease(p));
                c.save();c.translate(x,cy);c.scale(w*.13f,(h-y)*.12f);
                brush.setShader(glint);brush.setAlpha(Math.round(222*beam*opacity));
                c.drawRect(-1,-1,1,1,brush);brush.setShader(null);c.restore();
            }
        }
        if(paper!=null){
            float depth=Math.min(dp(wide?39:98),h-top-dp(39));
            gradient(c,paper,0,h-depth,w,depth,1);
        }
        if(opacity>0){
            float box=(width-dp(30))*(wide?.60f:1);
            float cap=expanded-dp(wide?65:94);
            float shrink=1-.28f*ease(collapse);
            chrome(c,wide?left+dp(15)+box*.5f:w*.5f,centre,box*shrink,cap*shrink,opacity);
        }
        float caption=1-ease(collapse/.42f);
        if(caption>0){
            float x=left+(wide?width*.63f:dp(20));
            int color=light&&!wide?(Updates.failed?0xff8a2618:available?0xff00513a:0xff35332f):
                Updates.failed?0xffffc5ab:available?0xff8affbd:0xffc7c6ca;
            label(c,status,color,x,foot,left+width-x-dp(16),dp(expanded<dp(183)?15:17),caption);
        }
        c.restore();
        if(collapse>0)gradient(c,edge,0,h,w,dp(16),ease(collapse/.62f));
        if((shine||fade<1)&&visible>0&&animate){
            removeCallbacks(redraw);postOnAnimationDelayed(redraw,delay);
        }
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)invalidate();else removeCallbacks(redraw);}
    @Override protected void onDetachedFromWindow(){removeCallbacks(redraw);super.onDetachedFromWindow();}
}
