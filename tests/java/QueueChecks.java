package app.local.yandexmusicbld;

import java.util.*;
import java.util.concurrent.TimeUnit;
import static app.local.yandexmusicbld.Core.*;

/** Temporary namespaces in the test-only application. No network or player. */
final class QueueChecks {
    static void run() throws Exception {
        String user="8899889123",other="8899889456";
        DownloadStore.cancel(user,"",0);DownloadStore.forget(user,"");
        DownloadStore.cancel(other,"",0);
        ArrayList<Track> tracks=new ArrayList<>();
        for(int i=1;i<=1000;i++){
            tracks.add(new Track(""+i,"Песня "+i,"Дождь","ym:"+i,"","save:lossless",120000+i));
        }
        DownloadStore.append(user,tracks,1000);DownloadStore.append(other,tracks.subList(0,1),1);
        for(int i=0;i<20;i++)DownloadStore.finish(user,tracks.get(i),i==7?"":"FLAC");
        DownloadStore.cancel(user,"75",999);
        DownloadStore.State first=DownloadStore.read(user).get(180,TimeUnit.SECONDS);
        expect(first.pending.size()==979&&first.errors.size()==1&&first.total==999);
        expect(first.errors.containsKey("8")&&!first.pending.containsKey("75"));
        expect(first.pending.keySet().iterator().next().equals("21"));
        expect(first.pending.get("998").title.equals("Песня 998"));
        expect(DownloadStore.label(user,"3").equals("FLAC"));
        expect(DownloadStore.label(other,"3").isEmpty());
        DownloadStore.append(user,new ArrayList<>(first.errors.values()),999);
        DownloadStore.State retry=DownloadStore.read(user).get(180,TimeUnit.SECONDS);
        expect(retry.errors.isEmpty()&&retry.pending.size()==980&&retry.total==999);
        ArrayList<Track> order=new ArrayList<>(retry.pending.values());
        Track retried=order.get(order.size()-1);
        expect(retried.id.equals("8")&&retried.format.equals("save:lossless"));
        DownloadStore.cancel(user,"",0);DownloadStore.forget(user,"");
        expect(DownloadStore.read(user).get(90,TimeUnit.SECONDS).pending.isEmpty());
        expect(DownloadStore.read(other).get(90,TimeUnit.SECONDS).pending.size()==1);
        DownloadStore.cancel(other,"",0);
    }
    private static void expect(boolean pass){if(!pass)throw new AssertionError("queue persistence");}
}
