package app.local.yandexmusicbld;
import android.content.*;
import android.view.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.*;
import static app.local.yandexmusicbld.Core.*;

class Art extends View {
    static final int WHITE=0xffffffff,ERROR_ON_DARK=0xffff8e95;
    static int PAPER=0xfffafafa,DIM=0xffb4b4bf,MARK=0xffffeb00,PANEL=0xff17171b,INK=0xff000000,SELECTED=0xff302d19;
    static int ACCENT=0xffffeb00,ON_ACCENT=0xff141419,MINI=0xff232328,RAISED=0xff303037,DANGER=ERROR_ON_DARK;
    static int SHEET=0xff1e1e23,LINE=0x14ffffff,STRONG=0xffe6e6e6;
    static boolean light;
    // Both night palettes use black behind lists. Raised artwork has a
    // graphite background in the dark theme and pure black on AMOLED.
    static int BANNER=0xff141419;
    private static String lastPalette="";
    static String paletteKey(){return lastPalette;}
    static void theme(){
        int mode=app.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        String theme=get("theme"),oled=get("amoled");
        String id=theme+"."+oled+"."+mode;
        if(lastPalette.equals(id))return;
        String[] parts=call("palette","theme",theme,"amoled",oled,
            "day",mode==android.content.res.Configuration.UI_MODE_NIGHT_NO?1:0).split(" ");
        if(parts.length!=15)return;
        int[] c=new int[14];
        for(int i=1;i<parts.length;i++)c[i-1]=Color.parseColor("#"+parts[i]);
        light=parts[0].equals("light");
        BANNER=light?Color.WHITE:"amoled".equals(parts[0])?Color.BLACK:0xff141419;
        PAPER=c[0];DIM=c[1];MARK=c[2];PANEL=c[3];INK=c[4];SELECTED=c[5];
        ACCENT=c[6];ON_ACCENT=c[7];MINI=c[8];RAISED=c[9];DANGER=c[10];
        SHEET=c[11];LINE=c[12];STRONG=c[13];
        lastPalette=id;
    }
    static Drawable panel(int tint,float radius,int line){
        GradientDrawable g=new GradientDrawable();g.setColor(tint);g.setCornerRadius(dp(radius));g.setStroke(Math.max(1,dp(.8f)),line);return g;
    }
    private static final SparseArray<Typeface> fonts=new SparseArray<>();
    static Typeface type(int weight){
        Typeface local=RsResources.type(weight,false);if(local!=null)return local;
        int axis=Math.max(200,Math.min(800,Math.round(weight/50f)*50));
        Typeface cached=fonts.get(axis);if(cached!=null)return cached;
        Typeface font=new Typeface.Builder(app.getAssets(),"Manrope.ttf")
            .setFontVariationSettings("'wght' "+axis).setWeight(axis).build();
        if(font==null)font=android.os.Build.VERSION.SDK_INT>=28?Typeface.create(Typeface.DEFAULT,axis,false):
            Typeface.create(Typeface.DEFAULT,axis>=650?Typeface.BOLD:Typeface.NORMAL);
        fonts.put(axis,font);return font;
    }
    static GradientDrawable rounded(int c,float r){GradientDrawable g=new GradientDrawable();g.setColor(c);g.setCornerRadius(r);return g;}
    /** A late colour sample may arrive after the first frame. Fade only the
     * background layers, leaving the labels and controls fully opaque. */
    static void backdrop(View view,Drawable next,boolean translucent){
        Drawable previous=view.getBackground();
        if(previous==null||!view.isLaidOut()||!view.isShown()||!RsStrip.effects()){
            view.setBackground(next);return;
        }
        if(previous instanceof TransitionDrawable){
            // A thumbnail can be followed by the full image and metadata.
            // Never retain an ever-growing tree of previous backgrounds.
            previous=((TransitionDrawable)previous).getDrawable(1);
        }
        view.setBackground(null);
        TransitionDrawable blend=new TransitionDrawable(new Drawable[]{previous,next});
        blend.setCrossFadeEnabled(translucent);
        view.setBackground(blend);
        blend.startTransition(225);
    }
    static Drawable primaryFill(float r){return rounded(ACCENT,r);}
    static int dp(float d){return Math.round(d*app.getResources().getDisplayMetrics().density);}
    String mode;
    Drawable shape;
    int color,size;
    long start=android.os.SystemClock.uptimeMillis(),check;
    String version=Updates.version,status="Версия Alpha";
    boolean available;
    void badge(String target,String hint,boolean upgrade){
        String number=ReleaseDigits.titleNumber(target);
        version=number.isEmpty()?Updates.version:number;
        status=hint;available=upgrade;check=Updates.lastSpin;
        setContentDescription("BLD Alpha "+version+". "+hint);
    }
    // Resource identifiers are stable for this process. Drawables still
    // come from the current theme and each view owns its mutable tint.
    private static final ArrayMap<String,Integer> localIcons=new ArrayMap<>();
    private static int localId(Context context,String name){
        Integer prior=localIcons.get(name);
        if(prior!=null)return prior;
        android.content.res.Resources r=context.getResources();
        int id=r.getIdentifier("i_"+name,"drawable",r.getResourcePackageName(R.drawable.i_back));
        if(id!=0)localIcons.put(name,id);
        return id;
    }
    Art(Context c,String m,int col,int sz){
        super(c);mode=m;color=col;size=sz;
        shape=RsResources.symbol(m);
        if(shape==null){
            int id=localId(c,m);
            if(id!=0)shape=c.getDrawable(id).mutate();
        }
        if(shape!=null)shape.setTint(col);
    }
    private Drawable previous;
    private android.animation.ValueAnimator swap;
    private float fraction=1f;
    private void replace(Drawable next,String glyph,int tint){
        if(swap!=null){swap.cancel();swap=null;}
        previous=shape;mode=glyph;color=tint;shape=next;
        shape.setTint(tint);
        if(previous==null||getWidth()==0||!isShown()||!RsStrip.effects()){
            previous=null;fraction=1;invalidate();return;
        }
        fraction=0;
        swap=android.animation.ValueAnimator.ofFloat(0,1);
        swap.setInterpolator(RsStrip.EASE);swap.setDuration(185);
        swap.addUpdateListener(a->{
            fraction=a.getAnimatedFraction();
            if(fraction>=1f){previous=null;swap=null;}
            invalidate();
        });
        swap.start();
    }
    @Override public void setPressed(boolean pressed){
        boolean changed=pressed!=isPressed();
        super.setPressed(pressed);
        if(!changed||!isClickable()||!isAttachedToWindow())return;
        if(!RsStrip.effects()){
            animate().cancel();setScaleX(1f);setScaleY(1f);return;
        }
        float scale=pressed?.93f:1f;
        animate().scaleX(scale).scaleY(scale).setDuration(pressed?90:185).setInterpolator(RsStrip.EASE).start();
    }
    @Override protected void onDetachedFromWindow(){
        if(swap!=null){swap.cancel();swap=null;}
        fraction=1;previous=null;
        if(isClickable()){animate().cancel();setScaleX(1f);setScaleY(1f);}
        super.onDetachedFromWindow();
    }
    void tint(int value){
        if(value==color||shape==null)return;
        color=value;shape.setTint(value);invalidate();
    }
    void reaction(String glyph,int tint){
        if(mode.equals(glyph)&&color==tint)return;
        Drawable next=RsResources.symbol(glyph);
        if(next==null)return;
        replace(next,glyph,tint);
    }
    void transport(boolean playing){
        String glyph=playing?"pause":"play";
        if(mode.equals(glyph))return;
        Drawable next=RsResources.symbol(glyph);
        if(next==null)next=getContext().getDrawable(playing?R.drawable.i_pause:R.drawable.i_play).mutate();
        replace(next,glyph,color);
        setContentDescription(playing?"Пауза":"Продолжить");
        invalidate();
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(shape==null)return;
        int w=getWidth(),h=getHeight(),s=Math.min(dp(size),Math.min(w,h));
        if(previous!=null){
            int out=Math.round(s*(1f-.14f*fraction));
            previous.setBounds((w-out)/2,(h-out)/2,(w+out)/2,(h+out)/2);
            previous.setAlpha(Math.round(255*(1f-fraction)));previous.draw(c);
            s=Math.round(s*(.86f+.14f*fraction));
        }
        shape.setBounds((w-s)/2,(h-s)/2,(w+s)/2,(h+s)/2);
        shape.setAlpha(Math.round(255*fraction));shape.draw(c);
    }
}
