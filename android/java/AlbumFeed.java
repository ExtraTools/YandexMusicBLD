package app.local.yandexmusicbld;

import android.widget.BaseAdapter;
import android.widget.ListAdapter;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import static app.local.yandexmusicbld.Browse.Entry;

/** Categories can contain many thousands of episode series. Keep IDs and
 * the already opened part of the grid in the back stack, never a screen. */
final class AlbumFeed extends ArrayList<Entry> {
    private final List<String> keys;
    private static final int BATCH=100;
    int offset;
    private int loading=-1;
    private boolean failed;
    private WeakReference<BaseAdapter> bound=new WeakReference<>(null);
    void attach(BaseAdapter adapter){
        bound=new WeakReference<>(adapter);
        failed=false;
    }
    AlbumFeed(String ids){
        keys=new ArrayList<>(new LinkedHashSet<>(Arrays.asList(ids.split(","))));
        keys.remove("");
    }
    boolean more(){return offset<keys.size();}
    List<Entry> load(int from)throws Exception{
        String payload=String.join(",",keys.subList(from,Math.min(keys.size(),from+BATCH)));
        return Landing.parse(Net.decode("albumBatch",Net.bytes("albumBatch",payload,"")));
    }
    void accept(List<Entry> part){
        offset=Math.min(keys.size(),offset+BATCH);addAll(part);failed=false;
    }
    void nearEnd(Main host,BaseAdapter adapter){
        if(!more()||loading>=0||failed||Core.on("offline"))return;
        int from=offset,epoch=Net.epoch;
        loading=from;
        Net.async(epoch,()->{
            try{
                Net.guard();List<Entry> part=load(from);
                Net.ui.post(()->{
                    loading=-1;
                    if(Net.epoch!=epoch||offset!=from)return;
                    accept(part);
                    // A rotation or back navigation may have rebound the same feed.
                    BaseAdapter displayed=bound.get();
                    if(displayed!=null)displayed.notifyDataSetChanged();
                });
            }catch(Exception unavailable){
                Net.ui.post(()->{
                    loading=-1;
                    if(epoch!=Net.epoch||!current(host,adapter))return;
                    failed=true;
                    new RsPrompt(host).setTitle("Остальные подкасты не загрузились")
                        .setMessage(Net.explain(unavailable))
                        .setNegativeButton("Позже",(d,i)->failed=false)
                        .setPositiveButton("Повторить",(d,i)->{
                            failed=false;
                            if(current(host,adapter))nearEnd(host,adapter);
                        }).show().setOnCancelListener(d->failed=false);
                });
            }
        });
    }
    private static boolean current(Main host,BaseAdapter adapter){
        if(!host.active||host.isDestroyed()||host.list==null)return false;
        ListAdapter attached=host.list.getAdapter();
        if(attached instanceof android.widget.HeaderViewListAdapter)
            attached=((android.widget.HeaderViewListAdapter)attached).getWrappedAdapter();
        return attached==adapter;
    }
}
