package app.local.yandexmusicbld;
import android.content.*;
import android.view.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

class Art extends View {
    static final int WHITE=0xffffffff,SCARLET=0xffff314d;
    static int PAPER=0xfffafafa,DIM=0xffb4b4bf,MARK=0xffffeb00,PANEL=0xff17171b,INK=0xff000000,SELECTED=0xff302d19;
    static int ACCENT=0xffffeb00,ON_ACCENT=0xff141419,MINI=0xff232328,RAISED=0xff303037,DANGER=0xffff8e95;
    static int SHEET=0xff1e1e23,LINE=0x14ffffff,STRONG=0xffe6e6e6;
    static boolean light,blood;
    private static String lastPalette="";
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
        light=parts[0].equals("light");blood=parts[0].equals("blood");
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
    static Drawable primaryFill(float r){if(!blood)return rounded(ACCENT,r);GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xffff4359,0xffed082a,0xffd7092b});g.setCornerRadius(r);return g;}
    static int dp(float d){return Math.round(d*app.getResources().getDisplayMetrics().density);}
    final Paint p=new Paint(3);
    String mode;
    Drawable shape;
    int color,size;
    long start=android.os.SystemClock.uptimeMillis(),check;
    private static Bitmap mark;
    private static final float[][] pixels=new float[10][];
    private final Path ribbon=new Path(),silhouette=new Path();
    private final RectF logoBounds=new RectF();
    private Shader rose,crimson,warm,sheen,fold,top,bottom,glint;
    private static final long origin=android.os.SystemClock.uptimeMillis();
    String version=Updates.version,status="Версия Alpha";
    boolean available;
    private final Rect visibleArea=new Rect();
    private final Runnable frame=this::invalidate;
    void badge(String target,String hint,boolean upgrade){
        if(target.matches("0\\.[0-9]{1,4}\\.[0-9]{1,4}"))version=target;
        status=hint;available=upgrade;check=Updates.lastSpin;
        setContentDescription("BLD Alpha "+version+". "+hint);
    }
    private void palette(){
        rose=new RadialGradient(0,0,1,0xffff123a,0x00ff1222,Shader.TileMode.CLAMP);
        crimson=new RadialGradient(0,0,1,0xff92001d,0x00880012,Shader.TileMode.CLAMP);
        warm=new RadialGradient(0,0,1,0xffff584d,0x00ff2014,Shader.TileMode.CLAMP);
        sheen=new LinearGradient(0,95,390,110,new int[]{0x28ff1742,0xa0ff2c48,0x3dea001c,0x00b00922},new float[]{0,.25f,.59f,1},Shader.TileMode.CLAMP);
        fold=new LinearGradient(180,32,220,192,new int[]{0x19ff0d39,0x98a80021,0x1d370011},null,Shader.TileMode.CLAMP);
        glint=new LinearGradient(0,0,410,0,new int[]{0x00ff1937,0xc0ff8987,0x68ff0039,0x00b31136},new float[]{0,.25f,.66f,1},Shader.TileMode.CLAMP);
        top=new LinearGradient(0,0,0,light?37:63,INK,0x00060406,Shader.TileMode.CLAMP);
        bottom=new LinearGradient(0,light?213:155,0,260,0x00060406,INK,Shader.TileMode.CLAMP);
    }
    Art(Context c,String m,int col,int sz){
        super(c);mode=m;color=col;size=sz;
        if(m.equals("hero")||m.equals("tile")||m.equals("alpha")||m.equals("brand"))palette();
        if(m.equals("alpha")||m.equals("brand")){
            if(mark==null){
                BitmapFactory.Options opts=new BitmapFactory.Options();opts.inScaled=false;
                mark=BitmapFactory.decodeResource(getResources(),R.drawable.alpha,opts);
            }
        }else{
            shape=RsResources.symbol(m);
            if(shape==null){
                int id=getResources().getIdentifier("i_"+m,"drawable",getResources().getResourcePackageName(R.drawable.i_back));
                if(id!=0)shape=c.getDrawable(id).mutate();
            }
            if(shape!=null)shape.setTint(col);
        }
    }
    void reaction(String glyph,int tint){
        if(mode.equals(glyph)&&color==tint)return;
        Drawable next=RsResources.symbol(glyph);
        if(next==null)return;
        mode=glyph;color=tint;shape=next;
        shape.setTint(tint);invalidate();
    }
    void transport(boolean playing){
        String glyph=playing?"pause":"play";
        if(mode.equals(glyph))return;
        mode=glyph;
        shape=RsResources.symbol(glyph);
        if(shape==null)shape=getContext().getDrawable(playing?R.drawable.i_pause:R.drawable.i_play).mutate();
        shape.setTint(color);
        setContentDescription(playing?"Пауза":"Продолжить");
        invalidate();
    }
    void glow(Canvas c,float x,float y,float a,float b,Shader ink){
        c.save();c.translate(x,y);c.scale(a,b);p.setShader(ink);
        c.drawCircle(0,0,1,p);p.setShader(null);c.restore();
    }
    void label(Canvas c,String s,float x,float y,float fs,int w,int col,Paint.Align a){
        p.setTextAlign(a);p.setTextSize(fs);p.setTypeface(type(w));p.setColor(col);c.drawText(s,x,y,p);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);int w=getWidth(),h=getHeight();if(w==0||h==0)return;
        long now=android.os.SystemClock.uptimeMillis();
        boolean live=shape==null&&(!on("amoled")||mode.equals("alpha")&&now-check<1050)&&on("motion")&&(!on("eco")||on("saveMotion"))&&android.animation.ValueAnimator.areAnimatorsEnabled()&&isShown()&&getWindowVisibility()==VISIBLE&&hasWindowFocus()&&getLocalVisibleRect(visibleArea);
        float t=live?((now-origin)%3500000L)*.001f:0;
        p.setStyle(Paint.Style.FILL);p.setColor(color);
        if(shape!=null) {
            int s=Math.min(dp(size),Math.min(w,h));
            shape.setBounds((w-s)/2,(h-s)/2,(w+s)/2,(h+s)/2);
            shape.draw(c);return;
        }
        if(rose!=null){
            boolean insetBanner=light&&(mode.equals("alpha")||mode.equals("brand"));
            if(insetBanner||mode.equals("tile")){
                float radius=dp(insetBanner?26:22);
                silhouette.rewind();
                silhouette.addRoundRect(0,0,w,h,radius,radius,Path.Direction.CW);
                c.clipPath(silhouette);
            }
            if(mode.equals("alpha")||mode.equals("brand")){
                float width=Math.min(w,h*2.15f);
                c.translate((w-width)*.5f,0);c.scale(width/390f,h/260f);
                w=Math.round(width);
            }else c.scale(w/390f,h/260f);
            if(on("amoled"))t=0;
            float a=(float)Math.sin(t*.68),b=(float)Math.cos(t*.56);
            c.drawColor(light?(mode.equals("hero")?0xff65081e:0xff150008):INK);
            boolean hero=mode.equals("hero")||mode.equals("tile");
            silk(c,a,b,hero);
            if(!insetBanner&&!mode.equals("tile")){
                p.setShader(top);c.drawRect(0,0,390,63,p);
                p.setShader(bottom);c.drawRect(0,155,390,260,p);p.setShader(null);
            }
            if(!hero&&mark!=null){
                for(int i=1;i<=88;i++){
                    p.setColor((16+(i*49)%86)<<24|0xffffca);
                    c.drawCircle((i*71)%390,30+(i*i*31)%176+i%5*a,.25f+.13f*(i%4),p);
                }
                float sy=260f*w/(390f*h),box=Math.min(175,190/sy),cy=127+3*a;
                p.setColor(WHITE);
                logoBounds.set(102-box/2,cy-box*sy/2,102+box/2,cy+box*sy/2);
                c.drawBitmap(mark,null,logoBounds,p);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.45f);p.setStrokeCap(Paint.Cap.ROUND);p.setColor(0xffff6e82);
                c.drawCircle(210,66,2.1f,p);c.drawCircle(218.5f,58.4f,2.1f,p);
                c.drawLine(210,64,210,56,p);c.drawLine(212,65,218,61,p);
                p.setStyle(Paint.Style.FILL);
                label(c,"B L D   A L P H A",226,67,11.8f,800,0xffff8297,Paint.Align.LEFT);
                if(mode.equals("alpha"))counter(c,now,live);
                else{label(c,"Blood",205,148,45,800,WHITE,Paint.Align.LEFT);label(c,"Версия "+version,208,182,15,650,0xfff9dbe0,Paint.Align.LEFT);}
            }
            if(live&&!mode.equals("tile")&&!mode.equals("brand")){
                int fps=on("limit")?Math.max(15,number("fps",30)):30;
                removeCallbacks(frame);postOnAnimationDelayed(frame,Math.max(0,1000/fps-7));
            }
        }
    }
    private void silk(Canvas c,float a,float b,boolean hero){
        float cx=hero?184:104;
        glow(c,cx+22*a,117,239,153,crimson);
        glow(c,65+12*b,93+17*a,151,111,rose);
        if(hero){
            glow(c,293+27*b,101+20*a,205,127,crimson);
            glow(c,261+42*a,145,154,96,rose);
            glow(c,144+43*b,116+13*a,111,65,warm);
        }
        // Three independent folds, each with a soft back and a thin crest.
        // Control points drift but never swap sides or stretch into a spike.
        for(int i=0;i<3;i++){
            boolean reverse=i==1;
            float y=reverse?38+10*b:i==0?161+18*a:211-19*a;
            float bend1=reverse?15+a*18:i==0?32+27*b:163-16*b;
            float bend2=reverse?206+24*b:i==0?38-17*a:4+25*a;
            float end=reverse?112-12*a:i==0?80-23*b:41+28*b;
            ribbon.rewind();ribbon.moveTo(-20,y);
            ribbon.cubicTo(98,bend1,255,bend2,420,end);
            ribbon.cubicTo(257,bend2+(reverse?7:32),98,bend1+(reverse?86:44),-20,y+48);
            ribbon.close();p.setColor(0xffffffff);p.setStyle(Paint.Style.FILL);p.setShader(reverse?fold:sheen);
            c.drawPath(ribbon,p);
            p.setStyle(Paint.Style.STROKE);p.setShader(glint);p.setStrokeWidth(.48f);
            int steps=on("eco")?4:10;
            for(int j=0;j<steps;j++){
                float h=j*1.12f;
                ribbon.rewind();ribbon.moveTo(-20,y+h*2);
                ribbon.cubicTo(98,bend1+h*1.8f,255,bend2+h*.37f,420,end+h);
                p.setAlpha(j==0?150:Math.max(8,78-j*8));
                c.drawPath(ribbon,p);
            }
            p.setShader(null);
        }
        p.setColor(WHITE);p.setStyle(Paint.Style.FILL);
    }
    private void counter(Canvas c,long now,boolean live){
        long elapsed=now-check;boolean spin=check>0&&elapsed>=0&&elapsed<930&&live;
        int accent=available?0xff74efb9:SCARLET;
        float width=42f*(version.length()-2)+36;
        float ratio=Math.min(1,166f/width);
        c.save();c.clipRect(201,85,388,168);
        c.translate(206,123);c.scale(ratio,Math.max(.62f,ratio));c.translate(0,-32);
        float x=0;
        int part=0;
        for(int i=0;i<version.length();i++){
            char ch=version.charAt(i);
            if(ch=='.'){
                p.setColor(WHITE);
                for(int k=-1;k<=1;k++)for(int j=-1;j<=1;j++)c.drawCircle(x+9+3*j,60.3f+3*k,1.34f,p);
                x+=18;part++;continue;
            }
            int goal=ch-'0',color=part==2?accent:WHITE;
            int stop=578+part*160;
            if(spin&&elapsed<stop){
                float remain=1f-elapsed/(float)stop;
                float turns=remain*remain*(10+i*2);
                int rot=(int)turns;float shift=turns-rot;
                if(remain>.32f)drawDigit(c,(goal+rot)%10,x,shift*84-3,(color&0xffffff)|0x51000000);
                drawDigit(c,(goal+rot)%10,x,shift*84,color);
                drawDigit(c,(goal+rot+1)%10,x,(shift-1)*84,color);
            }else drawDigit(c,goal,x,0,color);
            x+=42;
        }
        c.restore();p.setColor(accent);c.drawCircle(215,195,7.5f,p);
        p.setColor(0xff080407);p.setStrokeWidth(1.7f);
        if(available){
            c.drawLine(215,191,215,198,p);c.drawLine(212,195,215,198,p);c.drawLine(218,195,215,198,p);
        }else{
            c.drawLine(211,195,214,198,p);c.drawLine(214,198,219,192,p);
        }
        label(c,spin?"Проверяем…":status,230,200,14,730,WHITE,Paint.Align.LEFT);
    }
    @Override protected void onVisibilityChanged(View v,int visibility){super.onVisibilityChanged(v,visibility);if(visibility==VISIBLE)invalidate();}
    private void drawDigit(Canvas canvas,int digit,float x,float y,int tint){
        if(pixels[digit]==null){
            Bitmap mask=Bitmap.createBitmap(84,133,Bitmap.Config.ALPHA_8);
            Canvas sample=new Canvas(mask);
            Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
            brush.setColor(Color.WHITE);brush.setTextSize(143);brush.setTypeface(type(800));
            Rect r=new Rect();String s=String.valueOf(digit);
            brush.getTextBounds(s,0,1,r);
            float ratio=Math.min(82f/Math.max(1,r.width()),digit==1?1.12f:1.75f);
            sample.scale(ratio,128f/Math.max(1,r.height()));
            sample.drawText(s,42f/ratio-r.exactCenterX(),-r.top+1,brush);
            float[] dots=new float[640];int n=0;
            for(int yy=4;yy<130;yy+=6)for(int xx=3;xx<84;xx+=6){
                if(Color.alpha(mask.getPixel(xx,yy))>95){
                    dots[n++]=xx*.5f;dots[n++]=yy*.5f;
                }
            }
            pixels[digit]=Arrays.copyOf(dots,n);mask.recycle();
        }
        canvas.save();canvas.translate(x,y);
        p.setColor(tint);p.setStrokeWidth(2.35f);p.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawPoints(pixels[digit],p);canvas.restore();
    }
    @Override protected void onDetachedFromWindow(){removeCallbacks(frame);super.onDetachedFromWindow();}
    public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)invalidate();}
}
