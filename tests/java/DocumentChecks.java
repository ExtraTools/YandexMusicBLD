package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.graphics.drawable.Drawable;
import android.view.ViewGroup;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

final class DocumentChecks {
    private static void ui(Instrumentation runner,Runnable work)throws Exception{
        FutureTask<Void> action=new FutureTask<>(work,null);
        runner.runOnMainSync(action);
        action.get();
    }
    private static Track cover(Tones.CoverProbe probe,String name){
        String uri="content://app.local.yandexmusicbld.qa"+probe.path+name;
        return Track.document(uri,name,"QA","WAV",1000,0);
    }
    private static void detach(CoverView row){
        if(row!=null&&row.getParent() instanceof ViewGroup)((ViewGroup)row.getParent()).removeView(row);
    }
    static void staleCovers(Instrumentation runner,Main main)throws Exception{
        String before=get("covers");
        Tones.CoverProbe probe=new Tones.CoverProbe();
        CoverView[] rows=new CoverView[2];
        CountDownLatch fallback=new CountDownLatch(1);
        Tones.coverProbe=probe;
        try{
            ui(runner,()->{
                put("covers","1");
                rows[0]=main.add(main.body,new CoverView(main){
                    @Override public void setImageDrawable(Drawable image){
                        super.setImageDrawable(image);
                        if(image instanceof Sleeve)fallback.countDown();
                    }
                },36,36);
                rows[1]=main.add(main.body,new CoverView(main),36,36);
                Artwork.show(rows[0],cover(probe,"first"),135);
                Artwork.show(rows[1],cover(probe,"second"),135);
            });
            if(!probe.opened.await(2,TimeUnit.SECONDS))throw new AssertionError("both cover reads must be active");
            // Recycle one row and detach the other. The new request must be
            // an ordinary list thumbnail, with no player or detail priority.
            ui(runner,()->{
                detach(rows[1]);
                Artwork.show(rows[0],cover(probe,"fresh"),135);
            });
            if(!probe.cancelled.await(2,TimeUnit.SECONDS))throw new AssertionError("stale cover reads not cancelled");
            if(!probe.fresh.await(2,TimeUnit.SECONDS)||!fallback.await(2,TimeUnit.SECONDS))
                throw new AssertionError("replacement thumbnail stalled");
            // The QA provider generates an untagged PCM file for this URI.
            // A second resolution knows the same file has no picture, but
            // a new file at that URI must be checked again.
            String uri="content://app.local.yandexmusicbld.qa/untagged-"+android.os.SystemClock.elapsedRealtimeNanos();
            Track plain=Track.document(uri,"plain","QA","WAV",150000,4800044);
            CountDownLatch missing=new CountDownLatch(1);
            ui(runner,()->{
                rows[1]=main.add(main.body,new CoverView(main){
                    @Override public void setImageDrawable(Drawable image){
                        super.setImageDrawable(image);
                        if(image instanceof Sleeve)missing.countDown();
                    }
                },36,36);
                Artwork.show(rows[1],plain,135);
            });
            if(!missing.await(10,TimeUnit.SECONDS))throw new AssertionError("missing local sleeve");
            ui(runner,()->{
                CoverView recycled=new CoverView(main);
                Artwork.show(recycled,plain,600);
                if(!(recycled.getDrawable() instanceof Sleeve))throw new AssertionError("blank cached local sleeve");
                Artwork.show(recycled,Track.document(uri,"updated","QA","WAV",150000,4810000),600);
                if(recycled.getDrawable()!=null)throw new AssertionError("old missing art hid a replacement");
                recycled.cancelRequest();
            });
        }finally{
            probe.first.countDown();probe.second.countDown();
            Tones.coverProbe=null;
            ui(runner,()->{detach(rows[0]);detach(rows[1]);put("covers",before);});
        }
    }
}
