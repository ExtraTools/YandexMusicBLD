package app.local.yandexmusicbld;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Android hosts for the home bell, update entry and in-app article. The
 * pager, card dimensions and action labels come from blood/news.blood. */
final class RsNews {
    private static void press(View view,String label,Runnable command){
        view.setContentDescription(label);view.setFocusable(true);
        view.setOnClickListener(v->command.run());
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x29b0b0ba),null,rounded(-1,dp(22))));
    }
    private static ImageView bell(Main m,FrameLayout layer,int color,int x,int y,int size){
        ImageView icon=m.layer(layer,new ImageView(m),size,size,Gravity.LEFT|Gravity.TOP,x,y);
        icon.setImageResource(R.drawable.rs_notice);icon.setColorFilter(color);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }
    static void home(Main m,FrameLayout parent,int width){
        FrameLayout button=m.layer(parent,new FrameLayout(m),46,46,Gravity.LEFT|Gravity.TOP,width-98,4);
        button.setTag("news-bell");
        bell(m,button,WHITE,12,12,23);
        if(m.news.unread()){
            GradientDrawable dot=rounded(0xffffe600,dp(5));dot.setStroke(dp(1),0xff111116);
            m.layer(button,new View(m),9,9,0,27,10).setBackground(dot);
        }
        press(button,"Новости BLD",()->m.news.reveal(false));
    }
    static void row(Main m,int gutter){
        m.spacer(m.body,12);
        LinearLayout inset=m.add(m.body,m.col(),F,48);m.inset(inset,gutter,0);
        FrameLayout row=m.add(inset,new FrameLayout(m),F,F);row.setTag("news-row");
        row.setBackground(rounded(light?0x0c11111f:0x12ffffff,dp(14)));
        FrameLayout hit=m.layer(row,new FrameLayout(m),F,F,0,0,0);
        ((FrameLayout.LayoutParams)hit.getLayoutParams()).rightMargin=dp(46);
        bell(m,hit,PAPER,13,14,20);
        TextView title=m.layer(hit,m.one(m.news.name(),15,650,PAPER),F,F,0,44,0);
        press(hit,m.news.name(),()->m.news.reveal(true));
        boolean single=m.news.count()==1;
        View action=m.layer(row,new Mark(m,single?0:1,PAPER,0),46,46,Gravity.RIGHT|Gravity.CENTER_VERTICAL,0,0);
        press(action,single?"Больше не показывать":"Открыть новости",()->{
            if(single)m.news.hideOnly();else m.news.reveal(true);
        });
        m.spacer(m.body,2);
    }
    private static final class Mark extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path glyph=new Path();
        final int ink,fill;
        Mark(Context c,int arrow,int tint,int base){
            super(c);ink=tint;fill=base;
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            if(arrow==0){
                glyph.moveTo(4,4);glyph.lineTo(16,16);glyph.moveTo(4,16);glyph.lineTo(16,4);
            }else{
                glyph.moveTo(10-3*arrow,3.8f);glyph.lineTo(10+3.2f*arrow,10);glyph.lineTo(10-3*arrow,16.2f);
            }
        }
        protected void onDraw(Canvas c){
            float scale=dp(18)/20f;c.save();c.translate(getWidth()*.5f,getHeight()*.5f);
            if(fill!=0){p.setColor(fill);p.setStyle(Paint.Style.FILL);c.drawCircle(0,0,dp(17),p);}
            c.scale(scale,scale);c.translate(-10,-10);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.1f);p.setColor(ink);c.drawPath(glyph,p);c.restore();
        }
    }
    private static final class Banner extends View implements ReleaseImages.Target {
        private Bitmap wave;
        private long readyAt;
        @Override public void images(ReleaseImages value){
            wave=value.wave;
            if(isLaidOut()&&isShown()&&RsStrip.effects())readyAt=android.os.SystemClock.uptimeMillis();
            invalidate();
        }
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
        final RectF area=new RectF();
        final int paper,accent,pad;
        final int[] bars={7,15,23,12,6};
        final Shader left,fade;
        Banner(Main m,int w,int h,int base,int color,int edge){
            super(m);paper=base;accent=color;pad=dp(edge);
            ReleaseImages.requestNews(this);
            left=new LinearGradient(0,0,dp(w)*.62f,0,0x9918050f,0x00100913,Shader.TileMode.CLAMP);
            fade=new LinearGradient(0,0,0,dp(h),new int[]{0x35000000,0,base&0xffffff,base},
                new float[]{0,.43f,.65f,1},Shader.TileMode.CLAMP);
        }
        protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),mid=h*.47f;
            c.drawColor(0xff120b18);
            if(wave!=null){
                float opacity=readyAt==0?1:Math.min(1,(android.os.SystemClock.uptimeMillis()-readyAt)/205f);
                p.setAlpha(Math.round(255*opacity));
                float x=-w*.06f;area.set(x,-h*.24f,x+w*1.24f,h*1.32f);c.drawBitmap(wave,null,area,p);
                p.setAlpha(255);if(opacity<1)postInvalidateOnAnimation();
            }
            p.setShader(left);c.drawRect(0,0,w,h,p);
            p.setShader(fade);c.drawRect(0,0,w,h,p);p.setShader(null);p.setColor(accent);
            for(int i=0;i<bars.length;i++){
                float half=dp(bars[i])*.5f,x=pad+dp(i*5);
                c.drawRoundRect(x,mid-half,x+dp(3),mid+half,dp(1.5f),dp(1.5f),p);
            }
        }
    }
    static final class Card extends FrameLayout {
        final int width,room;
        Card(Main m,News.Entry entry,int index,int count,boolean archive,int w,int h,Runnable close){
            super(m);
            boolean poster=entry.poster!=null;
            String[] layout=call("newsCard","width",w,"height",h,"poster",poster?1:0,
                "many",count>1?1:0,"archive",archive?1:0,"kind",entry.kind,"action",entry.action).split("\t");
            width=Integer.parseInt(layout[0]);room=Integer.parseInt(layout[1]);
            int pad=Integer.parseInt(layout[2]),art=Integer.parseInt(layout[3]),footer=Integer.parseInt(layout[4]);
            int height=Integer.parseInt(layout[5]),steps=Integer.parseInt(layout[6]),titleSize=Integer.parseInt(layout[7]);
            boolean dark=poster||!light;
            int base=poster?0xff100915:on("amoled")?0xff08080b:dark?0xff18181e:WHITE;
            int ink=dark?WHITE:0xff141419;
            float radius=dp(room<380?22:28);
            setTag("news-card");setBackground(rounded(base,radius));setClipToOutline(true);
            GradientDrawable line=rounded(0,radius);line.setStroke(dp(1),dark?0x20ffffff:0x0c000000);setForeground(line);
            LinearLayout content=m.layer(this,m.col(),F,W,0,0,0);
            if(!poster){
                int accent="important".equals(entry.kind)?0xffff986f:"info".equals(entry.kind)?0xff82dbff:0xffffe600;
                FrameLayout head=m.add(content,new FrameLayout(m),F,art);
                m.layer(head,new Banner(m,width,art,base,accent,pad),F,F,0,0,0);
                m.layer(head,m.one(layout[9],16,790,WHITE),Math.max(1,width-pad-84),28,
                    Gravity.LEFT|Gravity.TOP,pad+32,Math.round(art*.47f)-14);
            }
            ScrollView scroll=m.add(content,new ScrollView(m),F,W,1);
            scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);scroll.setScrollBarSize(dp(3));
            scroll.setTag("news-body");scroll.setSaveEnabled(false);
            LinearLayout article=m.col();scroll.addView(article,new ScrollView.LayoutParams(F,W));
            if(poster){
                int imageHeight=Math.round(width*(float)entry.poster.getHeight()/entry.poster.getWidth());
                ImageView image=m.add(article,new ImageView(m),F,Math.max(1,imageHeight));
                image.setImageBitmap(entry.poster);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setContentDescription(entry.alt);
            }else{
                LinearLayout words=m.add(article,m.col(),F,W);
                words.setPadding(dp(pad),dp(4),dp(pad),dp(6));
                TextView title=m.add(words,m.txt(entry.title,titleSize,850,ink),F,W);
                title.setLetterSpacing(-.65f/titleSize);title.setTag("news-title");
                if(!entry.text.isEmpty()||!entry.html.isEmpty()){
                    m.spacer(words,11);
                    TextView text=m.add(words,m.txt(entry.text,16,450,dark?0xffdedee4:0xff37373f),F,W);
                    if(!entry.html.isEmpty()){
                        text.setLinkTextColor(dark?0xffffe600:0xff755000);
                        text.setText(News.styled(entry.html,()->m.news.follow("updates"),()->m.news.follow("history")));
                        text.setMovementMethod(LinkMovementMethod.getInstance());
                    }
                }
            }
            if(archive){
                TextView remove=m.add(article,m.txt("Скрыть эту новость",14,550,dark?0xffb7b7c1:0xff585860),F,W);
                remove.setMinHeight(dp(48));
                remove.setGravity(Gravity.CENTER);remove.setTag("news-hide");
                press(remove,"Скрыть эту новость",()->m.news.hide(entry));
            }
            LinearLayout actions=m.add(content,m.row(),F,footer);
            actions.setGravity(Gravity.CENTER_VERTICAL);actions.setPadding(dp(pad),0,dp(pad),poster&&room>=380?dp(pad):0);
            if(steps>0){
                int cell=Math.max(24,Math.min(46,(steps-32)/2)),fill=dark?0x11ffffff:0x0b111111;
                View prev=m.add(actions,new Mark(m,-1,ink,fill),cell,46);
                prev.setTag("news-prev");press(prev,"Предыдущая новость",()->m.news.step(-1));
                TextView page=m.add(actions,m.one((index+1)+"/"+count,13,700,ink),Math.max(1,steps-2*cell-4),46);
                page.setGravity(Gravity.CENTER);
                View next=m.add(actions,new Mark(m,1,ink,fill),cell,46);
                next.setTag("news-next");press(next,"Следующая новость",()->m.news.step(1));
                m.spacer(actions,4);
            }
            int available=width-2*pad-steps;
            LinearLayout cta=m.add(actions,m.row(),0,height,1);
            cta.setTag("news-open");cta.setGravity(Gravity.CENTER);
            cta.setBackground(rounded(0xffffe600,dp(height*.5f)));cta.setClipToOutline(true);
            if(entry.action.equals("windows")&&available>=228){
                FrameLayout logo=m.add(cta,new FrameLayout(m),18,18);
                for(int i=0;i<4;i++)m.layer(logo,new View(m),8,8,0,(i%2)*10,(i/2)*10).setBackgroundColor(0xff101013);
                m.spacer(cta,10);
            }
            int size=available<166?15:16;
            TextView label=m.add(cta,m.one(layout[8],size,800,0xff141414),W,F);
            label.setGravity(Gravity.CENTER);
            label.setAutoSizeTextTypeUniformWithConfiguration(9,size,1,TypedValue.COMPLEX_UNIT_DIP);
            press(cta,layout[8],()->m.news.follow(entry.action));
            Mark end=m.layer(this,new Mark(m,0,WHITE,0x9c0c0815),46,46,Gravity.RIGHT|Gravity.TOP,0,6);
            ((FrameLayout.LayoutParams)end.getLayoutParams()).rightMargin=dp(6);
            end.setTag("news-close");press(end,"Закрыть",close);
        }
        @Override protected void onMeasure(int ws,int hs){
            int max=dp(room),bound=MeasureSpec.getSize(hs);
            if(MeasureSpec.getMode(hs)!=MeasureSpec.UNSPECIFIED)max=Math.min(max,bound);
            super.onMeasure(ws,MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST));
        }
    }
}
