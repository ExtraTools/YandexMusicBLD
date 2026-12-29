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
        TextView v=m.add(parent,m.txt(text,size,weight,color),F,height);
        v.setGravity(Gravity.CENTER);v.setSaveEnabled(false);return v;
    }
    Dialog show(boolean waiting,boolean failed,String error,String challenge,Runnable close,Runnable retry,Runnable copy,Runnable open){
        Dialog d=new Dialog(m,android.R.style.Theme_Material_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setOnCancelListener(ignored->close.run());
        FrameLayout root=new FrameLayout(m);root.setSaveFromParentEnabled(false);
        m.layer(root,new WaveSurface(m,true,false),F,F,0,0,0);
        ScrollView scroll=m.layer(root,new ScrollView(m),F,F,0,0,0);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout shell=m.col();shell.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(shell,new ScrollView.LayoutParams(F,W));
        int w=m.viewport(false),h=m.viewport(true),side=Math.min(460,w);
        int start=Math.max(8,Math.min(36,Math.round(h*.04f)));
        if(waiting){
            m.spacer(shell,Math.max(20,(h-150)/2));
            m.add(shell,new Art(m,"burst",ACCENT,52),52,52);
            m.spacer(shell,14);
            centered(shell,"Музыка BLD",44,32,820,ACCENT);
            m.spacer(shell,14);centered(shell,"Получаем код…",24,15,530,0xd1ffffff);
        }else{
            m.spacer(shell,start);
            TextView brand=centered(shell,"Музыка BLD",44,32,830,ACCENT);
            brand.setLetterSpacing(-.022f);
            int y=Math.round((h-(failed?253:315))*.72f);
            m.spacer(shell,Math.max(24,y-start-44));
            LinearLayout form=m.add(shell,m.col(),side,W);m.inset(form,24,0);
            TextView heading=centered(form,"Вход в Яндекс",40,30,800,WHITE);
            heading.setLetterSpacing(-.023f);
            heading.setAutoSizeTextTypeUniformWithConfiguration(17,30,1,TypedValue.COMPLEX_UNIT_DIP);
            m.spacer(form,16);
            LinearLayout card=m.add(form,m.col(),F,W);
            card.setBackground(panel(0xd9111115,24,0x24ffffff));
            m.inset(card,16,16);
            card.setMinimumHeight(dp(116));card.setGravity(Gravity.CENTER);
            if(failed){
                centered(card,"Не удалось войти",W,20,780,ACCENT);
                m.spacer(card,8);
                TextView hint=centered(card,error,W,15,540,0xd6ffffff);
                hint.setLineSpacing(dp(2),1);
            }else{
                TextView token=centered(card,challenge,54,42,780,ACCENT);
                token.setSingleLine();token.setHorizontallyScrolling(false);token.setLetterSpacing(.076f);token.setTextIsSelectable(false);
                token.setAutoSizeTextTypeUniformWithConfiguration(14,42,1,TypedValue.COMPLEX_UNIT_DIP);
                token.setOnClickListener(v->copy.run());
                token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
                m.spacer(card,5);
                TextView hint=centered(card,"Введи код на ya.ru/device",24,15,550,0xccffffff);
                hint.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,TypedValue.COMPLEX_UNIT_DIP);
            }
            m.spacer(form,16);
            TextView go=centered(form,failed?"Попробовать снова":"Открыть ya.ru/device",56,16,720,ON_ACCENT);
            go.setBackground(rounded(ACCENT,dp(28)));go.setOnClickListener(v->{if(failed)retry.run();else open.run();});
            m.spacer(form,16);
            TextView clip=centered(form,failed?"Продолжить без входа":"Скопировать код",56,16,670,WHITE);
            clip.setBackground(rounded(0x20ffffff,dp(28)));
            clip.setOnClickListener(v->{if(failed){close.run();return;}copy.run();clip.setText("Код скопирован");});
            m.spacer(shell,30);
        }
        // Keep local files accessible even if the device code is unavailable.
        Art back=m.layer(root,new Art(m,"back",WHITE,21),46,46,0,4,5);
        back.setOnClickListener(v->close.run());back.setContentDescription("Продолжить без входа");
        d.setContentView(root);
        Window window=d.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setStatusBarColor(Color.BLACK);window.setNavigationBarColor(Color.BLACK);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left,a.top,a.right,a.bottom);return i;
        });
        d.show();window.setLayout(F,F);
        return d;
    }
}
