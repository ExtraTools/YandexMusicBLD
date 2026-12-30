package app.local.yandexmusicbld;

import android.app.Dialog;
import static app.local.yandexmusicbld.Core.current;

final class SignalPanel {
    final Dialog dialog;
    private final RsQuality quality;

    SignalPanel(Main m){
        RsPanel frame=new RsPanel(m,"Качество звука","Закрыть настройки звука");
        dialog=frame.dialog;
        dialog.setOnDismissListener(d->{if(m.signalPanel==this)m.signalPanel=null;});
        quality=new RsQuality(m,frame.content,frame);
        frame.present();
    }
    void refresh(){
        if(current()==null){dialog.dismiss();return;}
        quality.refresh();
    }
}
