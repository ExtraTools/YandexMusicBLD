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
    private final int ground=BANNER;
    private final Shader edge=new LinearGradient(0,0,0,1,ground,ground&0xffffff,Shader.TileMode.CLAMP);
    // The pre-rendered filaments carry light on a zero background. On
    // paper use the same intensity as a warm gold ink. Preserve the actual
    // RGB channels of the chrome letters and the two-colour version.
    private final ColorFilter silkTone=light?new ColorMatrixColorFilter(new float[]{
        -.22f,.01f,.24f,0,255,
        -.55f,.08f,.30f,0,255,
        -.94f,.03f,.20f,0,255,
        0,0,0,1,0
    }):ground==Color.BLACK?null:new LightingColorFilter(Color.WHITE,ground);
    private final Shader footShade=new LinearGradient(0,0,0,1,
        new int[]{INK&0xffffff,(INK&0xffffff)|0x18000000,INK},
        new float[]{0,.48f,1},Shader.TileMode.CLAMP);
    private final boolean moving;
    private final int delay;
    private int scroll,top;
    private long readyAt,requested;
    private boolean painted;
    private ReleaseImages image;
    // A check can change the version and require new digit tiles. Retain
    // the existing backdrop underneath them until the worker responds.
    private final Bitmap previousSilk=ReleaseImages.cachedSilk();
    private float units,markGap,suffixWidth;
    private final Paint accent=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private String suffix="";
    String displayVersion(){return suffix.isEmpty()?version:version+" "+suffix;}
    private int[] tiles;
    private Bitmap[] glyphs;
    private String wrapped,firstLine,secondLine;

    RsUpdateHero(Context c){
        super(c,"updateArt",0,0);
        moving=RsStrip.animationsAllowed()&&on("motion");
        delay=on("limit")?Math.max(0,1000/Math.max(15,number("fps",30))-7):0;
        brush.setTypeface(type(650));
        accent.setTypeface(type(800));
        accent.setTextSkewX(-.21f);
        accent.setStrokeJoin(Paint.Join.ROUND);
    }
    void topInset(int pixels){top=pixels;}
    void position(int y){
        int limit=getHeight()-top-dp(56);
        int next=limit>0?Math.min(limit,y):y;
        if(scroll!=next){scroll=next;invalidate();}
    }
    @Override void badge(String target,String hint,boolean upgrade){
        super.badge(target,hint,upgrade);
        suffix=ReleaseDigits.suffix(target);
        glyphs=null;readyAt=0;painted=false;
        tiles=Updates.titleTiles(version,upgrade);
        requested=ReleaseDigits.bits(tiles);
        if(requested!=0)ReleaseImages.request(this,requested);
        else invalidate();
    }
    boolean loaded(){return glyphs!=null;}
    @Override public void images(ReleaseImages value){
        // A delayed callback after a trim can report a failed decode.
        // The current badge already has a complete, matching set of tiles.
        if(loaded())return;
        if(value.digits!=null&&tiles.length>0){
            for(int id:tiles)if(value.digits[id]==null)return;
            // BLD Studio keeps each glyph's original transparent margins,
            // including the baseline of the full-height dot.
            // The new 3:2 mark already includes 33 px of transparent
            // left margin. Keep the optical gap of the BLD Studio title.
            markGap=value.logo.getHeight()*.045f;
            // Measure in atlas coordinates so the red italic label, number
            // and Alpha mark shrink as a single unit on narrow screens.
            float size=value.logo.getHeight()*.61f;
            accent.setTextSize(size);
            suffixWidth=suffix.isEmpty()?0:accent.measureText(suffix)+size*.20f;
            units=value.logo.getWidth()+markGap+suffixWidth;
            Bitmap[] ordered=new Bitmap[tiles.length];
            for(int i=0;i<tiles.length;i++){
                ordered[i]=value.digits[tiles[i]];
                units+=ordered[i].getWidth();
            }
            glyphs=ordered;
        }
        image=value;
        if(painted&&isShown()&&moving)readyAt=SystemClock.uptimeMillis();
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
            if(image!=null||tiles==null||tiles.length==0)label(c,displayVersion()+"  α",PAPER,cx-width*.5f,cy,width,height*.8f,opacity);
            return;
        }
        float scale=Math.min(width/units,height/image.logo.getHeight());
        float x=cx-units*scale*.5f;
        brush.setColor(Color.WHITE);
        brush.setAlpha(Math.round(255*opacity));
        for(Bitmap tile:glyphs){
            tile(c,tile,x,cy,scale);
            x+=tile.getWidth()*scale;
        }
        if(!suffix.isEmpty()){
            float size=accent.getTextSize();
            c.save();
            c.translate(x,cy);c.scale(scale,scale);
            // The stroke keeps the slanted edge legible across the gold silk.
            accent.setStyle(Paint.Style.STROKE);
            accent.setStrokeWidth(size*.055f);
            accent.setColor(ground);accent.setAlpha(Math.round(225*opacity));
            float baseline=image.logo.getHeight()*.33f;
            c.drawText(suffix,size*.025f,baseline,accent);
            accent.setStyle(Paint.Style.FILL);
            accent.setColor(suffixColor());accent.setAlpha(Math.round(255*opacity));
            c.drawText(suffix,size*.025f,baseline,accent);
            c.restore();
            x+=suffixWidth*scale;
        }
        tile(c,image.logo,x+markGap*scale,cy+5*scale,scale);
    }
    static int suffixColor(){return light?0xffbe1530:0xffff4658;}
    private void label(Canvas c,String text,int color,float x,float y,float width,float size,float opacity){
        brush.setColor(color);brush.setAlpha(Math.round(255*opacity));
        brush.setTextSize(size);
        float measured=brush.measureText(text);
        if(measured>width)brush.setTextSize(size*width/measured);
        c.drawText(text,x,y-(brush.ascent()+brush.descent())*.5f,brush);
    }
    // On a short landscape display the caption sits beside the metal mark.
    // Give the build number its own line before reducing the type size.
    private void caption(Canvas c,int color,float x,float y,float width,float size,float opacity,boolean wide){
        if(wide){
            brush.setTextSize(size);
            if(brush.measureText(status)>width){
                if(!status.equals(wrapped)){
                    wrapped=status;
                    int split=status.indexOf(" · "),skip=3;
                    if(split<0){
                        int middle=status.length()/2;
                        int before=status.lastIndexOf(' ',middle),after=status.indexOf(' ',middle);
                        split=before<0||after>=0&&after-middle<middle-before?after:before;
                        skip=1;
                    }
                    firstLine=split>0?status.substring(0,split):null;
                    secondLine=split>0?status.substring(split+skip):null;
                }
                if(firstLine!=null){
                    label(c,firstLine,color,x,y-size*.63f,width,size,opacity);
                    label(c,secondLine,color,x,y+size*.63f,width,size,opacity);
                    return;
                }
            }
        }
        label(c,status,color,x,y,width,size,opacity);
    }
    private void gradient(Canvas c,Shader shade,float x,float y,float w,float h,float opacity){
        c.save();c.translate(x,y);c.scale(w,h);
        brush.setColor(Color.WHITE);brush.setShader(shade);brush.setAlpha(Math.round(255*opacity));
        c.drawRect(-1,0,1,1,brush);brush.setShader(null);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),expanded=getHeight()-top;
        if(w<1||expanded<1)return;
        // A decoded header can be ready before its callback runs on the
        // main looper. Show that first frame at full opacity, once.
        if(!painted&&!loaded()&&requested!=0){
            ReleaseImages ready=ReleaseImages.cached(requested);
            if(ready!=null)images(ready);
        }
        painted=true;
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
        c.save();c.clipRect(0,0,w,h);c.drawColor(ground);
        Bitmap silk=image!=null&&image.wave!=null?image.wave:previousSilk;
        if(visible>0&&silk!=null){
            float y=top+dp(32);
            brush.setColor(Color.WHITE);brush.setAlpha(Math.round(220*(previousSilk==null?opacity:visible)));
            brush.setColorFilter(silkTone);
            dst.set(0,y,w,h);c.drawBitmap(silk,null,dst,brush);
            brush.setColorFilter(null);
            if(shine){
                float p=(now-check)/870f;
                float beam=(float)Math.sin(p*Math.PI);
                float x=w*(.11f+.74f*p),cy=y+(h-y)*(.735f-.532f*ease(p));
                c.save();c.translate(x,cy);c.scale(w*.13f,(h-y)*.12f);
                brush.setShader(glint);brush.setAlpha(Math.round(222*beam*opacity));
                c.drawRect(-1,-1,1,1,brush);brush.setShader(null);c.restore();
            }
        }
        float depth=Math.min(dp(wide?35:53),h-top-dp(39));
        if(depth>0&&visible>0)gradient(c,footShade,0,h-depth,w,depth,visible);
        if(opacity>0){
            float box=(width-dp(30))*(wide?.60f:1);
            float cap=expanded-dp(wide?65:94);
            float shrink=1-.28f*ease(collapse);
            chrome(c,wide?left+dp(15)+box*.5f:w*.5f,centre,box*shrink,cap*shrink,opacity);
        }
        float caption=1-ease(collapse/.42f);
        if(caption>0){
            float x=left+(wide?width*.63f:dp(20));
            boolean warning=Updates.failed&&!Updates.ready();
            int color=light?(warning?0xff8a2618:available?0xff00513a:0xff35332f):
                warning?0xffffc5ab:available?0xff8affbd:0xffc7c6ca;
            caption(c,color,x,foot,left+width-x-dp(16),dp(expanded<dp(183)?15:17),caption,wide);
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
