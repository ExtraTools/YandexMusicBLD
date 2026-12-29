package app.local.yandexmusicbld;

import android.app.job.*;
import android.net.*;
import static app.local.yandexmusicbld.Core.*;

public final class UpdateJob extends JobService {
    private JobParameters current;
    @Override public boolean onStartJob(JobParameters args){
        boot(this);if(!on("checks")||on("offline"))return false;
        ConnectivityManager manager=getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps=manager.getNetworkCapabilities(manager.getActiveNetwork());
        if(on("updateWifi")&&(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)))return false;
        if(Updates.checking||Updates.staging)return false;
        Updates.restore();
        current=args;
        Updates.check(true,()->{
            if(current!=args)return;
            Updates.background(()->{if(current==args){current=null;jobFinished(args,false);}});
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters args){
        if(current==args&&Updates.automaticStage)Updates.cancel();
        current=null;return false;
    }
}
