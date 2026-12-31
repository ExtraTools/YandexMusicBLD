package app.local.yandexmusicbld;

import android.app.job.*;
import android.net.*;
import static app.local.yandexmusicbld.Core.*;

public final class UpdateJob extends JobService {
    private JobParameters current;
    private boolean eligible(){
        if(!on("checks")||on("offline")||Updates.checking||Updates.staging)return false;
        if(!on("updateWifi"))return true;
        ConnectivityManager manager=getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps=manager.getNetworkCapabilities(manager.getActiveNetwork());
        return caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
    @Override public boolean onStartJob(JobParameters args){
        boot(this);
        if(!eligible())return false;
        current=args;
        if(Updates.restore(args,reserved->restored(args,reserved)))return true;
        current=null;return false;
    }
    private void restored(JobParameters args,boolean reserved){
        if(current!=args)return;
        // The account preferences or Wi-Fi can change during cold I/O.
        if(!reserved||!eligible()){current=null;jobFinished(args,false);return;}
        Updates.check(true,()->{
            if(current!=args)return;
            Updates.background(()->{if(current==args){current=null;jobFinished(args,false);}});
        });
    }
    @Override public boolean onStopJob(JobParameters args){
        // Binder can deliver a new object for stop. The original instance
        // still identifies this run to the queued restore and check callbacks.
        JobParameters started=current;
        if(started==null||started.getJobId()!=args.getJobId())return false;
        current=null;
        Updates.stopRestore(started);
        if(Updates.automaticStage)Updates.cancel();
        return false;
    }
}
