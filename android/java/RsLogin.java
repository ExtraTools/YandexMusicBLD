package app.local.yandexmusicbld;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Mobile code handoff. This window does not receive passwords; the service
 * authorises the app in the user's own browser. Never persist its view tree. */
final class RsLogin {
    private final Main m;
    RsLogin(Main main){m=main;}
    private TextView centered(LinearLayout parent,String text,int height,int size,int weight,int color){
        TextView v=m.add(parent,height>0?m.one(text,size,weight,color):m.txt(text,size,weight,color),F,height);
        v.setGravity(Gravity.CENTER);v.setSaveEnabled(false);return v;
    }
    private FrameLayout live;
    Dialog show(Dialog existing,boolean waiting,boolean failed,String error,String challenge,Runnable close,Runnable retry,Runnable copy,Runnable open){
        // The waiting state, challenge and retry share one secure window.
        // Keep the existing wave, insets and focus while replacing the form.
        if(existing!=null&&existing.isShowing()&&live!=null){
            live.removeViewAt(1);
            View form=bind(live,waiting,failed,error,challenge,close,retry,copy,open);
            RsMotion.reveal(form,0,dp(8));
            return existing;
        }
        Dialog d=new Dialog(m,android.R.style.Theme_Material_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setOnCancelListener(ignored->close.run());
        FrameLayout root=live=content(waiting,failed,error,challenge,close,retry,copy,open);
        d.setContentView(root);
        Window window=d.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setWindowAnimations(RsStrip.effects()?R.style.RsModalMotion:0);
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setStatusBarColor(Color.BLACK);window.setNavigationBarColor(Color.BLACK);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left,a.top,a.right,a.bottom);return i;
        });
        window.setLayout(F,F);d.show();
        return d;
    }
    FrameLayout content(boolean waiting,boolean failed,String error,String challenge,Runnable close,Runnable retry,Runnable copy,Runnable open){
        // The input and action buttons respect the system bars. Only the
        // decorative layer is allowed behind a cutout or status bar.
        FrameLayout root=new FrameLayout(m){
            @Override protected void onMeasure(int width,int height){
                super.onMeasure(width,height);
                getChildAt(0).measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(),MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(getMeasuredHeight(),MeasureSpec.EXACTLY));
            }
            @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
                super.onLayout(changed,left,top,right,bottom);
                getChildAt(0).layout(0,0,right-left,bottom-top);
            }
        };
        root.setSaveFromParentEnabled(false);root.setClipToPadding(false);
        m.layer(root,new WaveSurface(m,true,false),F,F,0,0,0);
        bind(root,waiting,failed,error,challenge,close,retry,copy,open);
        return root;
    }
    private ScrollView bind(FrameLayout root,boolean waiting,boolean failed,String error,String challenge,Runnable close,Runnable retry,Runnable copy,Runnable open){
        ScrollView scroll=m.layer(root,new ScrollView(m),F,F,0,0,0);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout shell=m.col();shell.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(shell,new ScrollView.LayoutParams(F,W));
        int w=m.viewport(false),h=m.viewport(true);
        boolean wide=h<460&&w>=510;
        int side=Math.min(wide?664:460,w);
        int top=Math.round(m.root.getPaddingTop()/m.getResources().getDisplayMetrics().density);
        int start=Math.max(8,Math.min(36,Math.round((h+top)*.04f)));
        if(waiting){
            m.spacer(shell,Math.max(20,(h-top-144)/2));
            m.add(shell,new Art(m,"burst",ACCENT,52),52,52);
            m.spacer(shell,14);
            centered(shell,"Музыка BLD",44,32,820,ACCENT);
            m.spacer(shell,14);centered(shell,"Получаем код…",20,14,500,0xcfffffff);
        }else{
            m.spacer(shell,start);
            int logoH=wide?32:44;
            TextView brand=centered(shell,"Музыка BLD",logoH,wide?24:32,830,ACCENT);
            brand.setLetterSpacing(-.022f);
            View gap=m.add(shell,new View(m),1,24);
            LinearLayout form=m.add(shell,m.col(),side,W);m.inset(form,wide?16:24,0);
            TextView heading=centered(form,"Вход в Яндекс",wide?32:38,wide?24:30,700,WHITE);
            heading.setLetterSpacing(-.023f);
            heading.setAutoSizeTextTypeUniformWithConfiguration(17,wide?24:30,1,TypedValue.COMPLEX_UNIT_DIP);
            m.spacer(form,wide?10:16);
            LinearLayout line=wide?m.add(form,m.row(),F,W):form;
            LinearLayout card=wide?m.add(line,m.col(),0,W,1.08f):m.add(line,m.col(),F,W);
            card.setBackground(panel(0xd9111115,24,0x24ffffff));
            m.inset(card,wide?12:16,wide?12:16);
            card.setMinimumHeight(dp(96));card.setGravity(Gravity.CENTER);
            if(failed){
                centered(card,"Код недоступен",W,20,700,ACCENT);
                m.spacer(card,8);
                TextView hint=centered(card,error,W,15,540,0xd6ffffff);
                hint.setLineSpacing(dp(2),1);
            }else{
                int size=Math.max(15,Math.min(wide?34:44,Math.round((wide?side*.5f-54:side-88)/Math.max(6,challenge.length()*.84f))));
                TextView token=centered(card,challenge,Math.round(size*1.25f),size,700,ACCENT);
                token.setSingleLine();token.setHorizontallyScrolling(false);token.setLetterSpacing(3f/size);token.setTextIsSelectable(false);
                token.setAutoSizeTextTypeUniformWithConfiguration(14,size,1,TypedValue.COMPLEX_UNIT_DIP);
                token.setOnClickListener(v->copy.run());
                token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
                m.spacer(card,8);
                centered(card,"Введите код на ya.ru/device. При открытии страницы код скопируется.",W,wide?14:16,500,0xccffffff);
            }
            m.spacer(line,wide?12:16);
            LinearLayout actions=wide?m.add(line,m.col(),0,W,1f):form;
            TextView go=centered(actions,failed?"Попробовать снова":"Открыть ya.ru/device",wide?50:56,wide?15:17,500,Color.BLACK);
            go.setBackground(rounded(ACCENT,dp(28)));go.setOnClickListener(v->{if(failed)retry.run();else open.run();});
            m.spacer(actions,wide?10:16);
            TextView clip=centered(actions,failed?"Продолжить без входа":"Скопировать код",wide?50:56,wide?15:17,500,WHITE);
            clip.setBackground(rounded(0x1affffff,dp(28)));
            clip.setOnClickListener(v->{if(failed){close.run();return;}copy.run();clip.setText("Код скопирован");});
            form.measure(View.MeasureSpec.makeMeasureSpec(dp(side),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            int y=Math.round((dp(h+top)-form.getMeasuredHeight())*.72f)-dp(top);
            gap.getLayoutParams().height=wide?Math.max(dp(6),(dp(h-start-logoH)-form.getMeasuredHeight())/2):
                Math.max(dp(24),y-dp(start+logoH));
            m.spacer(shell,wide?8:24);
        }
        // Back is handled by the dialog's cancel listener. A failed
        // request also leaves the explicit offline button in the form.
        return scroll;
    }
}
