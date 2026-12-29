package app.local.yandexmusicbld;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;

/** Android equivalent of the mobile sheet, shared by playback and settings.
 * Dragging the handle doesn't dispatch clicks into the content behind it. */
final class RsPanel {
    final Main m;
    final Dialog dialog;
    final LinearLayout root,content;
    final ScrollView scroll;
    final int width;
    final View handle,collapse;
    final TextView label;

    RsPanel(Main host,String title,String close){
        m=host;
        dialog=new Dialog(m);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        width=Math.max(210,Math.min(520,m.viewport(false)));
        root=m.col();
        GradientDrawable bg=new GradientDrawable();bg.setColor(SHEET);
        int r=dp(28);bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});root.setBackground(bg);
        FrameLayout top=m.add(root,new FrameLayout(m),F,78);
        handle=m.layer(top,new View(m),40,4,Gravity.CENTER_HORIZONTAL,0,8);
        handle.setBackground(rounded(Main.mix(SHEET,PAPER,.24f),dp(2)));
        label=m.layer(top,m.one(title,19,760,PAPER),width-104,48,Gravity.CENTER_HORIZONTAL,0,18);
        label.setGravity(Gravity.CENTER);
        label.setAutoSizeTextTypeUniformWithConfiguration(13,19,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        collapse=m.layer(top,new Art(m,"collapse",PAPER,22),48,48,Gravity.START,width-54,18);
        collapse.setContentDescription(close);collapse.setOnClickListener(v->dialog.cancel());
        top.setOnTouchListener(new Pull());
        scroll=m.add(root,new ScrollView(m),F,W,1);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        content=m.col();scroll.addView(content,new ScrollView.LayoutParams(F,W));
        content.setPadding(dp(12),0,dp(12),dp(20));
    }
    // The title-only variant is used by SaveSheet, PickSheet and SortSheet.
    void heading(){
        collapse.setVisibility(View.GONE);
        View top=(View)label.getParent();
        top.getLayoutParams().height=dp(65);
        label.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        label.setTypeface(type(700));label.setTextSize(22);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)label.getLayoutParams();
        lp.width=dp(width-32);lp.height=dp(34);lp.topMargin=dp(29);
        label.setLayoutParams(lp);
        handle.setContentDescription("Закрыть");
        handle.setOnClickListener(v->dialog.cancel());
    }
    void headingLeft(){
        heading();
        label.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        android.graphics.Typeface face=RsResources.type(700,true);
        if(face!=null)label.setTypeface(face);
    }
    void present(){
        prepare();dialog.show();size(true);
    }
    void prepare(){
        dialog.setContentView(root);
        Window w=dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setDimAmount(.60f);
        w.setGravity(Gravity.BOTTOM);
        motion(w);size(false);
        w.setLayout(dp(width),WindowManager.LayoutParams.WRAP_CONTENT);
    }
    static void motion(Window w){
        w.setWindowAnimations(RsStrip.effects()?R.style.RsSheetMotion:0);
    }
    void size(boolean attached){
        int height=m.viewport(true);
        int max=dp(Math.max(144,height));
        root.measure(View.MeasureSpec.makeMeasureSpec(dp(width),View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(max,View.MeasureSpec.AT_MOST));
        if(attached)dialog.getWindow().setLayout(dp(width),Math.min(max,root.getMeasuredHeight()));
    }
    private final class Pull implements View.OnTouchListener {
        private float start;
        @Override public boolean onTouch(View v,MotionEvent event){
            float delta=Math.max(0,event.getRawY()-start);
            switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    root.animate().cancel();start=event.getRawY();return true;
                case MotionEvent.ACTION_MOVE:
                    root.setTranslationY(delta);return true;
                case MotionEvent.ACTION_UP:
                    if(delta>=Math.min(dp(120),root.getHeight()*.25f)){dialog.cancel();return true;}
                    if(Math.abs(event.getRawY()-start)<dp(5)&&v.hasOnClickListeners()){v.performClick();return true;}
                    break;
                case MotionEvent.ACTION_CANCEL:break;
                default:return true;
            }
            if(RsStrip.effects())root.animate().translationY(0).setDuration(200).setInterpolator(RsStrip.EASE).start();
            else root.setTranslationY(0);
            return true;
        }
    }
}
