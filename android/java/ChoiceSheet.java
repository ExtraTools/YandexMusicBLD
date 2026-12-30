package app.local.yandexmusicbld;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Scrolling radio menu for a Blood-provided choice list. Commit once on
 * selection. Back, rotation, account change and tapping outside just close. */
final class ChoiceSheet {
    static void show(Main host,String title,String kind,String current,Consumer<String> apply){
        showRows(host,title,call("choices","kind",kind),current,apply);
    }
    static void showRows(Main host,String title,String data,String current,Consumer<String> apply){
        if(!host.active||host.isFinishing()||data.isEmpty())return;
        Frame frame=new Frame(host,title);
        Dialog dialog=frame.dialog;
        LinearLayout list=frame.list;
        View selected=null;
        for(String row:data.split("\n")){
            String[] pair=row.split("\t",2);if(pair.length!=2||pair[1].isEmpty())continue;
            boolean chosen=pair[0].equals(current);
            LinearLayout button=host.add(list,host.row(),F,W);
            host.inset(button,15,12);button.setMinimumHeight(dp(52));
            TextView word=host.add(button,host.txt(pair[1],15,chosen?790:610,chosen?MARK:PAPER),0,W,1);
            word.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if(chosen){
                selected=button;
                button.setBackground(rounded(SELECTED,dp(16)));
                host.add(button,new Art(host,"check",MARK,21),28,26);
            }
            button.setSelected(chosen);button.setFocusable(true);
            button.setContentDescription(pair[1]+(chosen?", выбрано":""));
            button.setForeground(new RippleDrawable(ColorStateList.valueOf(light?0x16000000:0x26ffffff),null,rounded(-1,dp(16))));
            button.setOnClickListener(v->{
                if(host.options!=dialog||!dialog.isShowing())return;
                dialog.dismiss();
                if(!chosen&&frame.current())apply.accept(pair[0]);
            });
        }
        frame.present(selected);
    }

    /** Header and footer stay reachable even on a short, wide viewport. */
    static final class Frame {
        final Main host;
        final int epoch;
        final String page;
        final Dialog dialog;
        final LinearLayout shell,list;
        final ScrollView scroll;
        Frame(Main host,String title){
            this.host=host;
            if(host.options!=null)host.options.dismiss();
            epoch=Net.epoch;
            page=host.page;
            dialog=new Dialog(host);host.options=dialog;
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            shell=host.col();
            host.inset(shell,14,14);
            LinearLayout top=host.add(shell,host.row(),F,48);
            host.spacer(top,7);
            TextView heading=host.add(top,host.one(title,20,800,PAPER),0,F,1);
            heading.setAutoSizeTextTypeUniformWithConfiguration(12,21,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            TextView close=host.add(top,host.button("","×"),44,44);
            close.setTextSize(21);close.setBackground(rounded(INK,dp(22)));close.setTextColor(PAPER);
            close.setContentDescription("Закрыть без изменений");close.setOnClickListener(v->dialog.dismiss());
            host.spacer(shell,9);
            scroll=host.add(shell,new ScrollView(host),F,W,1);scroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
            scroll.setForeground(new ScrollShade(scroll,PANEL,true));
            list=host.col();scroll.addView(list,new ScrollView.LayoutParams(F,W));
        }
        boolean current(){
            return host.active&&!host.isFinishing()&&epoch==Net.epoch&&page.equals(host.page);
        }
        void present(View selected){
            dialog.setOnDismissListener(d->{if(host.options==dialog)host.options=null;});
            dialog.setContentView(shell);
            Window w=dialog.getWindow();
            w.setBackgroundDrawable(rounded(PANEL,dp(28)));w.setDimAmount(.65f);
            boolean wide=host.viewport(false)>540&&host.viewport(true)<540;
            w.setGravity(wide?Gravity.CENTER:Gravity.BOTTOM);
            WindowManager.LayoutParams layout=w.getAttributes();layout.y=wide?0:dp(12);w.setAttributes(layout);
            int height=Math.max(182,Math.min(host.viewport(true)-42,696));
            int width=dp(Math.min(430,Math.max(230,host.viewport(false)-24)));
            shell.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(height),View.MeasureSpec.AT_MOST));
            RsPanel.motion(w);w.setLayout(width,Math.min(dp(height),shell.getMeasuredHeight()));dialog.show();
            View mark=selected;
            if(mark!=null)scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
                @Override public void onLayoutChange(View view,int l,int t,int r,int b,int ol,int ot,int or,int ob){
                    if(b<=t||mark.getHeight()==0)return;
                    view.removeOnLayoutChangeListener(this);
                    if(mark.getBottom()<=scroll.getHeight())return;
                    int target=mark.getTop()-(scroll.getHeight()-mark.getHeight())/2;
                    // Align the leading edge to a complete row. A partially
                    // visible row looks clipped under the fixed title.
                    for(int i=0;i<list.getChildCount();i++){
                        View row=list.getChildAt(i);
                        if(row.getTop()>=target){scroll.scrollTo(0,row.getTop());return;}
                    }
                }
            });
        }
    }
}
