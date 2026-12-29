package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.PersistableBundle;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Lives for one authorization request. Do not retain Android windows across
 * configuration changes and never serialize the code into saved state. */
final class LoginPanel implements Net.Login {
    private Main host;
    Dialog dialog;
    private String challenge="",failure="";
    private boolean done,ended;
    void start(Main screen){
        host=screen;
        Net.login(this);render();
    }
    void attach(Main screen){
        if(ended)return;
        host=screen;
        if(!done&&dialog!=null)return;
        render();
    }
    void detach(Main screen){
        if(host!=screen)return;
        closeWindow();host=null;
        if(!screen.isChangingConfigurations())cancel();
    }
    private void closeWindow(){
        Dialog visible=dialog;dialog=null;
        if(visible!=null){visible.setOnCancelListener(null);visible.dismiss();}
    }
    private void cancel(){
        if(ended)return;
        if(!done)Net.invalidate();
        ended=true;challenge="";closeWindow();
        if(host!=null)host.signIn=null;
        host=null;
    }
    public void code(String value){
        if(ended)return;
        challenge=value;render();
    }
    public void complete(String message){
        if(ended)return;
        done=true;challenge="";failure=message;
        render();
    }
    boolean ready(){return !ended&&!done&&!challenge.isEmpty()&&dialog!=null;}
    private void copy(){
        if(!ready()||host==null)return;
        ClipData data=ClipData.newPlainText("Код входа в Яндекс",challenge);
        PersistableBundle meta=new PersistableBundle();
        meta.putBoolean("android.content.extra.IS_SENSITIVE",true);
        data.getDescription().setExtras(meta);
        host.getSystemService(ClipboardManager.class).setPrimaryClip(data);
        if(android.os.Build.VERSION.SDK_INT<33)host.toast("Код скопирован");
    }
    private void open(){
        if(!ready()||host==null)return;
        try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://ya.ru/device")));}
        catch(ActivityNotFoundException e){host.toast("Открой ya.ru/device в браузере");}
    }
    private void render(){
        closeWindow();
        Main m=host;
        if(ended||m==null||!m.active||m.isFinishing()||m.isDestroyed())return;
        if(done&&failure.isEmpty()){
            cancel();put("offline","0");Profile.fetchRecommendations();m.changed();m.toast("Вход выполнен");Likes.refresh(true);RsFonts.prepare();return;
        }
        boolean waiting=challenge.isEmpty()&&!done;
        String[] copy=call("signIn","failed",done?1:0,"ready",waiting?0:1).split("\t");
        if(!blood){
            dialog=new RsLogin(m).show(waiting,done,failure,challenge,this::cancel,
                ()->{cancel();m.login();},this::copy,()->{copy();open();});
            return;
        }
        Dialog d=new Dialog(m);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setOnCancelListener(ignored->{if(dialog==d)cancel();});
        ScrollView scroll=new ScrollView(m);
        LinearLayout shell=m.col();shell.setGravity(Gravity.CENTER_HORIZONTAL);
        m.inset(shell,22,22);scroll.addView(shell,new ScrollView.LayoutParams(F,W));
        TextView heading=m.add(shell,m.txt(copy[0],22,800,PAPER),F,W);heading.setGravity(Gravity.CENTER);
        m.spacer(shell,12);
        if(waiting){
            m.add(shell,new ProgressBar(m),32,32);m.spacer(shell,12);
            m.add(shell,m.txt(copy[1],14,600,DIM),F,32).setGravity(Gravity.CENTER);
        }else{
            TextView desc=m.add(shell,m.txt(done?failure:copy[3],15,550,DIM),F,W);
            desc.setGravity(Gravity.CENTER);desc.setLineSpacing(dp(2),1);
            m.spacer(shell,16);
            if(!done){
                TextView code=m.add(shell,m.one(challenge,28,800,MARK),F,66);
                code.setGravity(Gravity.CENTER);code.setLetterSpacing(.08f);code.setBackground(rounded(SELECTED,dp(19)));
                code.setAutoSizeTextTypeUniformWithConfiguration(13,28,1,android.util.TypedValue.COMPLEX_UNIT_SP);
                code.setOnClickListener(v->copy());
                TextView clip=m.add(shell,m.txt(copy[2],14,720,MARK),F,48);
                clip.setGravity(Gravity.CENTER);clip.setOnClickListener(v->copy());
                m.spacer(shell,5);
            }
            TextView go=m.add(shell,m.button("login",copy[1]),F,51);
            go.setOnClickListener(v->{if(done){cancel();m.login();}else open();});
        }
        TextView cancel=m.add(shell,m.txt("Отмена",15,700,DIM),F,48);cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v->cancel());
        dialog=d;d.setContentView(scroll);
        Window window=d.getWindow();
        window.setBackgroundDrawable(rounded(PANEL,dp(27)));
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        window.setLayout(Math.min(dp(422),m.getResources().getDisplayMetrics().widthPixels-dp(34)),W);
    }
}
