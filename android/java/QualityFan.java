package app.local.yandexmusicbld;

import android.animation.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Temporary radial selector over the deck. This controls the preference,
 * not the format of the file that the decoder is already playing. */
final class QualityFan extends FrameLayout {
    private static final String[] KEYS={"high","lossless","normal","low"};
    private static final String[] LABELS={"AUTO","FLAC","BALANCE","ECONOM"};
    private static final String[] NAMES={"Автоматическое","Превосходное","Оптимальное","Экономичное"};
    private static final int[] WIDTHS={71,72,97,90};
    private final Main host;
    private final FrameLayout layer;
    private final View anchor;
    private final Art hub;
    private final TextView[] chips=new TextView[4];
    private final Path[] branches={new Path(),new Path(),new Path(),new Path()};
    private final Rect button=new Rect();
    private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG),shade=new Paint(Paint.DITHER_FLAG);
    private final Rect content=new Rect();
    private final ViewGroup page;
    private final View insetShade;
    private final int[] importance;
    private int chosen;
    private float cx,cy,amount;
    private boolean leaving;
    private ValueAnimator animator;

    static void show(Main m,FrameLayout layer,View anchor){
        if(layer==null||anchor==null||m.fan!=null||!"player".equals(m.page))return;
        if(m.capsule!=null)m.capsule.dismiss(false);
        QualityFan fan=new QualityFan(m,layer,anchor);
        m.fan=fan;
        layer.addView(fan,Main.F,Main.F);
        fan.move(1);
    }
    private QualityFan(Main m,FrameLayout parent,View source){
        super(m);host=m;layer=parent;anchor=source;page=m.root;
        // The player controls stay within the safe area. Continue the same
        // dimming gradient through the status bar and gesture insets only.
        if(page.getPaddingTop()+page.getPaddingBottom()+page.getPaddingLeft()+page.getPaddingRight()>0){
            insetShade=new View(m){
                @Override protected void onDraw(Canvas canvas){
                    if(amount<=0||content.isEmpty())return;
                    int saved=canvas.save();
                    canvas.clipOutRect(content);
                    canvas.translate(content.left,content.top);
                    dim(canvas);
                    canvas.restoreToCount(saved);
                }
            };
            page.getOverlay().add(insetShade);
        }else insetShade=null;
        setWillNotDraw(false);
        setOnClickListener(v->dismiss(true));
        setContentDescription("Закрыть выбор качества");
        if(Build.VERSION.SDK_INT>=28)setAccessibilityPaneTitle("Качество для следующих треков");
        importance=new int[parent.getChildCount()];
        for(int i=0;i<importance.length;i++){
            View child=parent.getChildAt(i);
            importance[i]=child.getImportantForAccessibility();
            child.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeCap(Paint.Cap.ROUND);
        String setting=get("quality");
        for(int i=0;i<KEYS.length;i++){
            int index=i;
            if(KEYS[i].equals(setting))chosen=i;
            TextView chip=chips[i]=m.one(LABELS[i],13,780,WHITE);
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,13);
            chip.setGravity(Gravity.CENTER);chip.setIncludeFontPadding(false);
            chip.setContentDescription(NAMES[i]+" · "+LABELS[i]);
            chip.setFocusable(true);
            chip.setOnClickListener(v->choose(index));
            chip.setAccessibilityDelegate(new AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View v,AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(v,info);
                    info.setClassName(RadioButton.class.getName());
                    info.setCheckable(true);info.setChecked(v.isSelected());
                }
            });
            addView(chip,dp(WIDTHS[i]),dp(48));
        }
        hub=new Art(m,"quality",ACCENT,24);
        Drawable icon=RsResources.symbol("tool_quality");
        if(icon!=null){hub.shape=icon;icon.setTint(ACCENT);}
        hub.setBackground(new InsetDrawable(panel(0xff3a3941,15,0x24ffffff),dp(3)));
        hub.setContentDescription("Свернуть выбор качества");
        hub.setOnClickListener(v->dismiss(true));
        hub.setOnLongClickListener(v->{dismiss(false);m.now.signal();return true;});
        addView(hub,dp(48),dp(48));style();
    }
    private void style(){
        for(int i=0;i<chips.length;i++){
            boolean active=chosen==i;
            TextView chip=chips[i];
            chip.setSelected(active);
            chip.setTextColor(active?ON_ACCENT:WHITE);
            Drawable fill=panel(active?ACCENT:0xff302f37,17,active?0x00ffffff:0x36ffffff);
            Drawable pressed=new RippleDrawable(ColorStateList.valueOf(active?0x25131314:0x2dffffff),fill,null);
            chip.setBackground(new InsetDrawable(pressed,0,dp(8),0,dp(8)));
        }
        invalidate();
    }
    private void choose(int index){
        if(leaving||host.fan!=this)return;
        if(!KEYS[index].equals(get("quality"))){
            chosen=index;style();
            host.act("quality:"+KEYS[index]);
            if(host.fan!=this)return;
            announceForAccessibility("Для следующих треков · "+NAMES[index]);
        }
        dismiss(true);
    }
    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        super.onLayout(changed,left,top,right,bottom);
        anchor.getDrawingRect(button);layer.offsetDescendantRectToMyCoords(anchor,button);
        int w=right-left,h=bottom-top;
        int x=button.centerX(),y=button.centerY();
        // Keep the arc inside the viewport if the tools were scrolled all
        // the way up. Never scroll the user's queue to fit a popup.
        // Pill widths and touch heights remain fixed. On narrow windows
        // shrinking the entire arc made adjacent touch rectangles overlap.
        // Let branch() clamp the outer ends to the available width instead.
        float spread=Math.max(.86f,Math.min(1f,w/(float)dp(305)));
        float scale=Math.min(spread,(h-dp(53))/(float)dp(178));
        scale=Math.max(.68f,scale);
        cx=Math.max(dp(30),Math.min(w-dp(30),x));
        cy=Math.min(h-dp(25),Math.max(dp(25)+dp(178)*scale,y));
        place(hub,cx,cy);
        // Place the neighbours first so AUTO can use the space between them.
        branch(3,77,91,scale);
        branch(2,-104,125,scale);
        branch(1,-155,59,scale);
        branch(0,0,178,scale);
        float extent=dp(262)*scale;
        shade.setShader(new RadialGradient(cx-dp(44),cy-dp(89)*scale,extent,
            new int[]{0xe509080e,0xd809080e,0x9309080e,0x6609080e},
            new float[]{0,.39f,.75f,1},Shader.TileMode.CLAMP));
        if(insetShade!=null){
            getDrawingRect(content);
            page.offsetDescendantRectToMyCoords(this,content);
            insetShade.layout(0,0,page.getWidth(),page.getHeight());
        }
        reveal(amount);
    }
    private static void place(View chip,float x,float y){
        int w=chip.getMeasuredWidth(),h=chip.getMeasuredHeight();
        int l=Math.round(x-w*.5f),t=Math.round(y-h*.5f);
        chip.layout(l,t,l+w,t+h);
    }
    private void branch(int i,int dx,int dy,float scale){
        TextView chip=chips[i];
        float pad=chip.getMeasuredWidth()*.5f+dp(8);
        float x=Math.max(pad,Math.min(getWidth()-pad,cx+dp(dx)*scale));
        boolean narrow=i!=3&&chips[3].getLeft()<cx+dp(4);
        // Keep BALANCE halfway between its neighbours as AUTO moves left,
        // leaving all three 48 dp hit targets clear of one another.
        if(narrow&&i==2)dy=119;
        if(narrow&&i==0){
            int right=chips[3].getLeft();
            x=Math.max((chips[2].getRight()+right)*.5f,right-dp(8));
        }
        float y=cy-dp(dy)*scale;
        place(chip,x,y);
        float delta=x-cx;
        Path line=branches[i];line.rewind();
        // Fan out tangentially from separate points and finish normal to
        // the bottom of each pill. The labels cover the line end caps.
        float exit=cx+delta*.105f;
        float start=cy-dp(14);
        line.moveTo(exit,start);
        if(narrow&&i==0){
            // A vertical stem through the hub would disappear behind ECONOM.
            float bend=chips[3].getBottom()-dp(5);
            line.cubicTo(exit,start-dp(12),x,bend+dp(16),x,bend);
            line.lineTo(x,y+dp(13));
        }else{
            boolean wider=narrow&&i==2;
            line.cubicTo(cx+delta*(wider?.45f:.23f),cy-dp(dy*(wider?.47f:.56f))*scale,
                x,y+dp(37)*scale,x,y+dp(13));
        }
    }
    private void dim(Canvas c){
        shade.setAlpha((int)(amount*255));c.drawPaint(shade);
    }
    @Override protected void onDraw(Canvas c){
        if(amount<=0)return;
        dim(c);
        c.save();c.scale(amount,amount,cx,cy);
        for(int i=0;i<branches.length;i++){
            boolean selected=i==chosen;
            stroke.setColor(selected?ACCENT:0xffbab9c2);
            stroke.setStrokeWidth(getResources().getDisplayMetrics().density*(selected?1.9f:1.15f));
            stroke.setAlpha((int)((selected?255:174)*amount));
            c.drawPath(branches[i],stroke);
        }
        c.restore();
    }
    private void reveal(float fraction){
        amount=fraction;
        for(TextView chip:chips){
            chip.setTranslationX((cx-chip.getLeft()-chip.getWidth()*.5f)*(1-amount));
            chip.setTranslationY((cy-chip.getTop()-chip.getHeight()*.5f)*(1-amount));
            chip.setScaleX(.55f+.45f*amount);chip.setScaleY(.55f+.45f*amount);
            chip.setAlpha(Math.max(0,Math.min(1,(amount-.25f)*1.6f)));
        }
        hub.setAlpha(amount);
        hub.setTranslationY((button.centerY()-cy)*(1-amount));
        if(insetShade!=null)insetShade.invalidate();
        invalidate();
    }
    private void move(float to){
        if(animator!=null){animator.removeAllListeners();animator.cancel();animator=null;}
        if(!RsStrip.effects()||amount==to){
            reveal(to);
            if(to==0)remove();
            return;
        }
        animator=ValueAnimator.ofFloat(amount,to);
        animator.setDuration(to==0?158:245);
        animator.setInterpolator(to==0?RsMotion.RETURN:RsMotion.MOVE);
        animator.addUpdateListener(v->reveal((float)v.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(Animator a){animator=null;if(to==0)remove();}
        });
        animator.start();
    }
    void dismiss(boolean animate){
        if(host.fan!=this||leaving&&animate)return;
        leaving=true;
        if(!animate)amount=0;
        move(0);
    }
    private void remove(){
        if(host.fan!=this)return;
        host.fan=null;
        if(insetShade!=null)page.getOverlay().remove(insetShade);
        for(int i=0;i<importance.length&&i<layer.getChildCount();i++)
            layer.getChildAt(i).setImportantForAccessibility(importance[i]);
        layer.removeView(this);
    }
}
