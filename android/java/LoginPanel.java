package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.PersistableBundle;
import android.os.SystemClock;
import static app.local.yandexmusicbld.Core.*;

/** Lives for one authorization request. Do not retain Android windows across
 * configuration changes and never serialize the code into saved state. */
final class LoginPanel implements Net.Login {
    private Main host;
    Dialog dialog;
    private String challenge="",failure="";
    private boolean done,ended,dirty;
    private long validUntil;
    private final Runnable expiry=()->{
        if(!ended&&!done&&!challenge.isEmpty()&&SystemClock.elapsedRealtime()>=validUntil)code("",0);
    };
    private RsLogin screenView;
    void start(Main screen){
        host=screen;
        Net.login(this);render();
    }
    void attach(Main screen){
        if(ended)return;
        host=screen;
        // elapsedRealtime also advances while Android suspends the UI timer.
        if(!challenge.isEmpty()&&SystemClock.elapsedRealtime()>=validUntil){code("",0);return;}
        if(!dirty&&dialog!=null)return;
        render();
    }
    void detach(Main screen){
        if(host!=screen)return;
        closeWindow();host=null;
        if(!screen.isChangingConfigurations())cancel();
    }
    private void closeWindow(){
        Dialog visible=dialog;dialog=null;screenView=null;
        if(visible!=null){visible.setOnCancelListener(null);visible.dismiss();}
    }
    private void cancel(){
        if(ended)return;
        if(!done)Net.invalidate();
        Net.ui.removeCallbacks(expiry);
        ended=true;challenge="";closeWindow();
        if(host!=null)host.signIn=null;
        host=null;
    }
    public void code(String value,long deadline){
        if(ended||done)return;
        Net.ui.removeCallbacks(expiry);
        validUntil=deadline;
        long left=deadline-SystemClock.elapsedRealtime();
        challenge=left>0?value:"";
        if(!challenge.isEmpty())Net.ui.postDelayed(expiry,left);
        render();
    }
    public void complete(String message){
        if(ended)return;
        Net.ui.removeCallbacks(expiry);
        done=true;challenge="";failure=message;
        render();
    }
    boolean ready(){return !ended&&!done&&!challenge.isEmpty()&&dialog!=null&&SystemClock.elapsedRealtime()<validUntil;}
    private void copy(){
        if(!ready()||host==null)return;
        ClipData data=ClipData.newPlainText("Код входа в Яндекс",challenge);
        PersistableBundle meta=new PersistableBundle();
        meta.putBoolean("android.content.extra.IS_SENSITIVE",true);
        data.getDescription().setExtras(meta);
        try{
            host.getSystemService(ClipboardManager.class).setPrimaryClip(data);
            if(android.os.Build.VERSION.SDK_INT<33)host.toast("Код скопирован");
        }catch(SecurityException denied){host.toast("Буфер обмена недоступен. Введи код вручную");}
    }
    private void open(){
        if(!ready()||host==null)return;
        try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://ya.ru/device")));}
        catch(ActivityNotFoundException e){host.toast("Открой ya.ru/device в браузере");}
    }
    private void retry(){
        if(ended||!done||host==null||!host.active)return;
        done=false;failure="";challenge="";
        Net.login(this);render();
    }
    private void render(){
        dirty=true;
        Main m=host;
        if(ended||m==null||!m.active||m.isFinishing()||m.isDestroyed())return;
        if(done&&failure.isEmpty()){
            cancel();put("offline","0");Profile.fetchRecommendations();m.changed();m.toast("Вход выполнен");Likes.refresh(true);RsFonts.prepare();return;
        }
        dirty=false;
        if(screenView==null)screenView=new RsLogin(m);
        dialog=screenView.show(dialog,challenge.isEmpty()&&!done,done,failure,challenge,
            this::cancel,this::retry,this::copy,()->{copy();open();});
    }
}
