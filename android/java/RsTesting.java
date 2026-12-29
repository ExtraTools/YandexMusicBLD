package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** RS 2.3.2 alpha.slint, installed state. Body, dock and header remain
 * independently accessible in split screen and with a large system font. */
final class RsTesting {
    static final int BACK=0xff060306,RED=0xffff4258;
    private final Main m;
    private final int page,inner;
    private final boolean compact;
    private final LinearLayout story;
    private static void center(View v){
        ((LinearLayout.LayoutParams)v.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
    }
    private static void fit(TextView title,int lo,int hi){
        title.setAutoSizeTextTypeUniformWithConfiguration(lo,hi,1,TypedValue.COMPLEX_UNIT_DIP);
    }
    private static ImageView image(Main m,int id){
        ImageView v=new ImageView(m);v.setImageResource(id);v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return v;
    }
    static void launch(Main m,LinearLayout row,int width){
        m.spacer(row,10);
        LinearLayout button=m.add(row,m.row(),width,52);button.setGravity(Gravity.CENTER);
        GradientDrawable silk=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff9d0320,0xff810019,0xffdc1336,0xff6b0615,0xff25040c,0xff35030c,0xff8d0d24});
        if(android.os.Build.VERSION.SDK_INT>=29)silk.setColors(new int[]{0xff9d0320,0xff810019,0xffdc1336,0xff6b0615,0xff25040c,0xff35030c,0xff8d0d24},
            new float[]{0,.21f,.22f,.27f,.59f,.78f,1});
        silk.setCornerRadius(dp(26));silk.setStroke(Math.max(1,dp(1)),0xffdf1637);
        button.setBackground(silk);m.hit(button,"testing","Посмотреть RS Alpha");
        int icon=Math.min(31,Math.round(width*.27f));
        m.add(button,image(m,R.drawable.alpha),icon,icon);m.spacer(button,6);
        TextView label=m.add(button,m.one("Alpha",Math.min(16,width/6.4f),800,WHITE),W,42);
        label.setMaxWidth(dp(width-icon-16));Gestures.protect(button);
    }
    RsTesting(Main host,String[] intro){
        m=host;page=Math.min(558,m.contentWidth());inner=page-40;
        int available=m.viewport(true)-m.pageInset();
        compact=available<465;
        m.root.setBackgroundColor(BACK);m.chrome.setBackgroundColor(BACK);
        m.header.getLayoutParams().height=dp(52);
        m.inset(m.header,4,0);
        m.add(m.header,m.icon("back","back","Назад",WHITE,22),48,48);
        TextView title=m.add(m.header,m.one(intro[2],22,800,WHITE),0,56,1);
        title.setGravity(Gravity.CENTER);title.setLetterSpacing(-.024f);fit(title,13,22);
        m.add(m.header,m.icon("gear","releaseSettings","Настройки обновлений",WHITE,22),48,48);
        int height=Math.round(Math.min(Math.min(page*.55f,215),Math.max(146,(available-52-(compact?60:121))*.4f)));
        FrameLayout hero=m.add(m.body,new FrameLayout(m),F,height);
        m.layer(hero,new Backdrop(m,page),F,F,0,0,0);
        FrameLayout brand=m.layer(hero,new FrameLayout(m),page,F,Gravity.CENTER_HORIZONTAL,0,0);
        int edge=Math.round(Math.min(page*.445f,height*.94f));
        int left=Math.round(page*.5225f),span=Math.round(Math.min(page*.434f,(height-70)*2.3f));
        int h=Math.round(Math.min(82,span*.43f)),y=Math.max(8,Math.round(height*.44f-(h+54)/2f));
        ImageView logo=m.layer(brand,image(m,R.drawable.alpha),edge,edge,0,Math.round(page*.047f),Math.max(8,Math.round(height*.44f-edge/2f)));
        m.layer(brand,new Art(m,"alpha0",RED,15),15,15,0,left+1,y+2);
        TextView name=m.layer(brand,m.one(intro[3],12,800,0xffff6376),span-23,19,0,left+23,y);
        name.setLetterSpacing(.125f);fit(name,8,12);
        View number;
        if("0.1.0".equals(intro[1]))number=m.layer(brand,image(m,R.drawable.alpha_version),span,h,0,left,y+24);
        else{
            TextView mark=m.layer(brand,m.one(intro[1],68,800,0xffff8494),span,h,0,left,y+24);
            mark.setGravity(Gravity.CENTER);fit(mark,18,68);number=mark;
        }
        m.layer(brand,new Art(m,"alpha8",RED,17),17,17,0,left,y+h+36);
        fit(m.layer(brand,m.one(intro[4],14,700,0xfffff4f6),span-23,20,0,left+23,y+h+34),8,14);
        brand.setContentDescription("RS Alpha "+intro[1]+", "+intro[4]);
        brand.setOnClickListener(v->{
            if(!on("motion")||on("eco")&&!on("saveMotion")||!ValueAnimator.areAnimatorsEnabled())return;
            logo.animate().scaleX(1.05f).scaleY(1.05f).setStartDelay(0).setDuration(230).setInterpolator(RsStrip.EASE)
                .withEndAction(()->logo.animate().scaleX(1).scaleY(1).setStartDelay(160).setDuration(230).start()).start();
            number.animate().alpha(.7f).setStartDelay(0).setDuration(210)
                .withEndAction(()->number.animate().alpha(1).setStartDelay(180).setDuration(210).start()).start();
        });
        story=m.add(m.body,m.col(),inner,W);center(story);m.spacer(story,4);
    }
    void welcome(String[] row){
        TextView title=m.add(story,m.txt(row[1],Math.min(26,inner/12.5f),800,WHITE),F,W);
        title.setLetterSpacing(-.018f);
        // Keep the 26sp heading on one line where it fits. A larger
        // accessibility scale can still wrap instead of squeezing the text.
        float ratio=dp(inner)/(1+title.getPaint().measureText(row[1]));
        if(ratio<1&&ratio>.94f)title.setTextSize(TypedValue.COMPLEX_UNIT_PX,title.getTextSize()*ratio);
        title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        m.spacer(story,16);
        m.add(story,m.txt(row[2],Math.max(14,Math.min(16,inner/21f)),400,0xffd8cfd5),F,W);
    }
    void hint(String[] row){
        m.spacer(story,16);
        LinearLayout line=m.add(story,m.row(),F,W);line.setGravity(Gravity.TOP);line.setMinimumHeight(dp(42));
        Art ico=m.add(line,new Art(m,"alpha"+row[1],RED,20),38,38);
        GradientDrawable ink=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff450f1c,0xff1d0911});
        ink.setCornerRadius(dp(12));ink.setStroke(dp(1),0xff631125);ico.setBackground(ink);
        m.spacer(line,12);m.add(line,m.txt(row[3],Math.min(16,Math.max(14,inner/22f)),500,0xffe6dfe2),0,W,1);
        m.hit(line,row[2],row[3]);Gestures.protect(line);
    }
    void dock(String[] row){
        m.spacer(story,16);
        LinearLayout block=m.add(m.dock,m.col(),page,W);center(block);
        if(!compact){
            LinearLayout help=m.add(block,m.row(),Math.min(page-44,284),W);
            center(help);help.setMinimumHeight(dp(56));
            m.add(help,new Art(m,"alpha3",RED,20),20,20);m.spacer(help,10);
            m.add(help,m.txt(row[3]+"\n"+row[4],14,500,0xffd1c5cb),0,W,1);
        }else m.spacer(block,5);
        int width=page-32;
        LinearLayout launch=m.add(block,m.row(),width,compact?48:56);center(launch);launch.setGravity(Gravity.CENTER);
        GradientDrawable button=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xffff384a,0xffe00021});
        button.setCornerRadius(dp(28));launch.setBackground(button);m.hit(launch,row[1],row[2]);
        m.add(launch,new Art(m,"alpha5",WHITE,20),20,20);m.spacer(launch,9);
        TextView caption=m.add(launch,m.one(row[2],17,800,WHITE),W,F);
        caption.setMaxWidth(dp(width-50));fit(caption,12,17);
        m.spacer(block,7);
    }
    private static final class Backdrop extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int page;
        Backdrop(Main m,int span){super(m);page=dp(span);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            if(w<1||h<1)return;
            float radius=(float)Math.hypot(page*.705f,h*.91f);
            Shader glow=new RadialGradient(w/2f-page*.155f,h*.34f,radius,
                new int[]{0xffbd001b,0xff610011,0x9a31000b,0x00060306},new float[]{0,.36f,.55f,.77f},Shader.TileMode.CLAMP);
            Shader mask=new LinearGradient(0,0,0,h,new int[]{BACK,0x00060306,0x00060306,BACK},
                new float[]{0,.24f,.61f,.99f},Shader.TileMode.CLAMP);
            p.setShader(new ComposeShader(glow,mask,PorterDuff.Mode.SRC_OVER));
        }
        @Override protected void onDraw(Canvas c){c.drawRect(0,0,getWidth(),getHeight(),p);}
    }
}
