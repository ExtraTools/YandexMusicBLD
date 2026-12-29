package app.local.yandexmusicbld;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.ToneControls.*;

/**
 * Native input and painting for the ten Blood bands. The curve has one
 * control per physical EQ band. Its interpolation never overshoots a
 * setting, and does not claim to measure the response of the headphones.
 */
final class BandEditor {
    private final Main host;
    private Graph plot;
    private TextView frequency,levelText,preText;
    private SeekBar gain,pre;
    private final int[] levels=new int[hz.length];
    private int index;

    BandEditor(Main host){
        this.host=host;
        for(int i=0;i<levels.length;i++)levels[i]=half(i)+24;
        index=host.activeBand;
    }
    void render(){
        int width=host.viewport(false),height=host.viewport(true);
        boolean wide=width>=580&&height*4<width*3;
        LinearLayout wrap=host.add(host.body,wide?host.row():host.col(),F,W);
        host.inset(wrap,14,6);
        int available=height-530-(current()==null?0:68);
        int graphHeight=wide?176:Math.min(247,Math.max(138,available));
        plot=wide?host.add(wrap,new Graph(),0,graphHeight,1):host.add(wrap,new Graph(),F,graphHeight);
        plot.setBackground(rounded(PANEL,dp(22)));
        plot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        plot.setTag("eq-plot");
        if(wide)host.spacer(wrap,12);
        LinearLayout pane=wide?host.add(wrap,host.col(),Math.max(248,Math.min(width*2/5,400)),W):wrap;
        LinearLayout row=host.add(pane,host.row(),F,wide?49:57);
        arrow(row,"previous","Предыдущая частота",180);
        LinearLayout at=host.add(row,host.row(),0,F,1);at.setGravity(Gravity.CENTER);
        frequency=host.add(at,host.one("",16,790,PAPER),W,F);
        host.spacer(at,12);
        levelText=host.add(at,host.one("",15,760,MARK),W,F);
        at.setContentDescription("Сбросить выбранную полосу");
        at.setOnClickListener(v->action("flat"));
        arrow(row,"next","Следующая частота",0);
        LinearLayout slider=host.add(pane,host.row(),F,48);
        nudge(slider,"−","lower","Уменьшить на 0,5 дБ");
        gain=host.add(slider,new SeekBar(host),0,F,1);gain.setMax(48);
        nudge(slider,"+","raise","Увеличить на 0,5 дБ");
        LinearLayout bottom=host.add(pane,host.row(),F,wide?30:37);
        host.inset(bottom,4,0);
        host.add(bottom,host.one("Предусиление",14,700,PAPER),0,F,1);
        preText=host.add(bottom,host.one(amp()+" %",14,730,MARK),W,F);
        pre=host.add(pane,new SeekBar(host),F,48);pre.setMax(100);
        pre.setProgress(amp()-50);pre.setContentDescription("Предусиление");
        listen(gain,false);listen(pre,true);
        action("select");
    }
    private void arrow(LinearLayout row,String cmd,String label,int angle){
        Art button=host.add(row,new Art(host,"right",PAPER,19),48,48);
        button.setContentDescription(label);button.setRotation(angle);
        button.setOnClickListener(v->action(cmd));
    }
    private void nudge(LinearLayout row,String glyph,String cmd,String label){
        TextView view=host.add(row,host.one(glyph,22,650,PAPER),46,46);
        view.setGravity(Gravity.CENTER);view.setBackground(rounded(PANEL,dp(16)));
        view.setOnClickListener(v->action(cmd));view.setContentDescription(label);
        view.setOnLongClickListener(v->{action("flat");return true;});
    }
    private void listen(SeekBar bar,boolean isPre){
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            boolean touch;
            public void onStartTrackingTouch(SeekBar v){touch=true;host.scrubbing=true;}
            public void onProgressChanged(SeekBar v,int value,boolean user){
                if(!user)return;
                if(isPre)preText.setText((value+50)+" %");
                else preview(value);
                if(!touch)commit(isPre);
            }
            public void onStopTrackingTouch(SeekBar v){
                touch=false;commit(isPre);host.endScrub();
            }
        });
    }
    private void action(String command){
        String[] answer=call("eqBand","index",index,"action",command,"level",levels[index]).split("\t");
        index=host.activeBand=Integer.parseInt(answer[0]);
        frequency.setText(answer[1]);gain.setContentDescription(answer[1]);
        boolean edit=command.equals("flat")||command.equals("lower")||command.equals("raise");
        preview(edit?Integer.parseInt(answer[2]):levels[index]);
        if(edit)commit(false);
    }
    private void preview(int position){
        position=Math.min(48,Math.max(0,position));levels[index]=position;
        levelText.setText(level(position-24));
        if(gain.getProgress()!=position)gain.setProgress(position);
        if(android.os.Build.VERSION.SDK_INT>=30)gain.setStateDescription(level(position-24));
        plot.invalidate();
    }
    private void commit(boolean isPre){
        if(isPre?pre.getProgress()+50==amp():levels[index]-24==half(index))return;
        custom(isPre?-1:index,isPre?pre.getProgress()+50:levels[index]-24);
        TextView label=host.body.findViewWithTag("tone-preset");
        if(label!=null)label.setText(ToneControls.label());
    }
    private final class Graph extends View {
        private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path curve=new Path();
        private LinearGradient fill;
        private final String[] axis={"60","","310","","1к","","6к","","","16к"};
        private float top,bottom,start,end,dx;
        private int finger=-1,before;
        private float origin;
        private boolean moved;
        Graph(){super(host);setClickable(true);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            top=dp(18);bottom=h-dp(33);start=dp(20);end=w-dp(20);dx=(end-start)/9f;
            fill=new LinearGradient(0,top,0,bottom,new int[]{0xbaff234b,0x55ff2447,0x00ff1146},null,Shader.TileMode.CLAMP);
        }
        private float x(int i){return start+i*dx;}
        private float y(int i){return bottom-(bottom-top)*levels[i]/48f;}
        @Override protected void onDraw(Canvas c){
            if(dx<=0||bottom<=top)return;
            brush.setShader(null);brush.setStyle(Paint.Style.FILL);brush.setStrokeWidth(dp(1));
            brush.setColor(light?0x140d0611:0x13ffffff);
            for(int i=0;i<10;i++)c.drawLine(x(i),top,x(i),bottom,brush);
            for(int i=0;i<5;i++){
                float level=top+i*(bottom-top)*.25f;
                if(i==2){brush.setColor(light?0x32180911:0x38ffffff);}
                else brush.setColor(light?0x140d0611:0x13ffffff);
                c.drawLine(start,level,end,level,brush);
            }
            curve.rewind();curve.moveTo(start,y(0));
            for(int i=1;i<10;i++){
                float mid=(x(i-1)+x(i))*.5f;
                curve.cubicTo(mid,y(i-1),mid,y(i),x(i),y(i));
            }
            brush.setColor(MARK);brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(dp(2.5f));
            c.drawPath(curve,brush);brush.setStyle(Paint.Style.FILL);
            curve.lineTo(end,bottom);curve.lineTo(start,bottom);curve.close();
            brush.setShader(fill);c.drawPath(curve,brush);brush.setShader(null);
            brush.setTextAlign(Paint.Align.CENTER);brush.setTextSize(dp(11));brush.setTypeface(type(650));
            for(int i=0;i<10;i++){
                if(i==index){
                    brush.setColor(0x55ff3151);c.drawCircle(x(i),y(i),dp(13),brush);
                    brush.setColor(PAPER);c.drawCircle(x(i),y(i),dp(8),brush);
                    brush.setColor(MARK);c.drawCircle(x(i),y(i),dp(5),brush);
                }else {
                    brush.setColor(MARK);c.drawCircle(x(i),y(i),dp(4.5f),brush);
                    brush.setColor(PANEL);c.drawCircle(x(i),y(i),dp(2),brush);
                }
                if(!axis[i].isEmpty()){
                    brush.setColor(i==index?MARK:DIM);c.drawText(axis[i],x(i),getHeight()-dp(11),brush);
                }
            }
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public boolean onTouchEvent(MotionEvent e){
            int what=e.getActionMasked();
            if(what==MotionEvent.ACTION_DOWN){
                if(dx<=0||bottom<=top)return false;
                int at=Math.max(0,Math.min(9,Math.round((e.getX()-start)/dx)));
                // Vertical gestures away from a handle scroll the screen.
                if(Math.abs(e.getY()-y(at))>dp(21))return false;
                index=at;action("select");origin=e.getY();before=levels[index];
                moved=false;finger=e.getPointerId(0);host.scrubbing=true;
                getParent().requestDisallowInterceptTouchEvent(true);return true;
            }
            if(finger<0)return false;
            int pointer=e.findPointerIndex(finger);
            boolean abort=what==MotionEvent.ACTION_CANCEL||what==MotionEvent.ACTION_POINTER_DOWN||pointer<0;
            if(!abort&&(what==MotionEvent.ACTION_MOVE||what==MotionEvent.ACTION_UP)){
                float distance=origin-e.getY(pointer);
                if(Math.abs(distance)>=dp(3))moved=true;
                if(moved)preview(before+Math.round(48*distance/(bottom-top)));
            }
            if(abort||what==MotionEvent.ACTION_UP){
                if(abort)preview(before);
                else if(moved)commit(false);
                else performClick();
                finger=-1;host.endScrub();
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return true;
        }
    }
}
