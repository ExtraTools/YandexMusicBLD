package app.local.yandexmusicbld;

import android.content.*;
import android.content.pm.PackageInstaller;
import java.io.File;
import static app.local.yandexmusicbld.Core.*;

public final class InstallResult extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent event){
        if(!c.getPackageName().concat(".STATUS").equals(event.getAction()))return;
        boot(c);
        int status=event.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);
        Journal.event("update_install",status);
        if(status==PackageInstaller.STATUS_PENDING_USER_ACTION){
            Intent next=event.getParcelableExtra(Intent.EXTRA_INTENT);
            Main activity=Updates.host.get();
            if(activity!=null&&activity.active&&next!=null){
                try{activity.startActivity(next);return;}catch(RuntimeException ignored){}
            }
            Updates.message="Повтори установку в разделе обновлений";
        }else if(status==PackageInstaller.STATUS_SUCCESS){
            new File(app.getCacheDir(),"verified.apk").delete();Updates.resetPrepared();Updates.message="Обновление установлено";
        }else if(status==PackageInstaller.STATUS_FAILURE_ABORTED)Updates.message="Установка отменена";
        else Updates.message="Android не установил обновление";
        update();
    }
}
