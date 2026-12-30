package app.local.yandexmusicbld;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Listen only while the likes list is on screen. Re-read the default network
 * after handovers so a stale onLost cannot put a working Wi-Fi session offline. */
final class LikesConnection {
    final Main host;
    boolean offline;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback observer;
    LikesConnection(Main host){this.host=host;}
    private final Runnable changed=this::refresh;
    void refresh(){
        if(!host.active||!"likes".equals(host.page))return;
        boolean next=!Net.likesOnline();
        if(next==offline)return;
        offline=next;
        host.positions.remove("likes");host.offsets.remove("likes");
        host.draw();
        if(!next&&!Core.on("offline"))Likes.refresh(false);
    }
    void watch(boolean visible){
        if(!visible){stop();return;}
        if(observer!=null)return;
        offline=!Net.likesOnline();
        manager=host.getSystemService(ConnectivityManager.class);
        if(manager==null)return;
        observer=new ConnectivityManager.NetworkCallback(){
            private void invalidate(){
                if(this!=observer)return;
                host.h.removeCallbacks(changed);
                host.h.postDelayed(changed,180);
            }
            @Override public void onLost(Network n){invalidate();}
            @Override public void onAvailable(Network n){invalidate();}
            @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities caps){invalidate();}
        };
        try{manager.registerDefaultNetworkCallback(observer,host.h);}
        catch(RuntimeException denied){observer=null;}
    }
    void stop(){
        if(observer!=null){
            try{manager.unregisterNetworkCallback(observer);}catch(RuntimeException ignored){}
            observer=null;
        }
        host.h.removeCallbacks(changed);
        offline=false;
    }
}
