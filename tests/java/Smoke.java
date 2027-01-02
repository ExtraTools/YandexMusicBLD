package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.util.Log;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.io.*;
import static app.local.yandexmusicbld.Core.*;

public final class Smoke extends Instrumentation {
    Main main;
    private final StringBuilder seen=new StringBuilder();
    private void note(String stage){
        seen.append(stage).append(" ");Log.i("BldSmoke",stage);
        try(FileOutputStream s=getTargetContext().openFileOutput("qa-results",Context.MODE_APPEND)){
            s.write((stage+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }catch(IOException e){throw new AssertionError(e);}
    }
    private static void expect(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private void ui(Runnable callback){
        AtomicReference<Throwable> cause=new AtomicReference<>();
        runOnMainSync(()->{try{callback.run();}catch(Throwable e){cause.set(e);}});
        if(cause.get()!=null)throw new AssertionError(cause.get());
    }
    private void await(String stage,BooleanSupplier criterion){
        long end=SystemClock.uptimeMillis()+(catalogCheck?62000:210000);
        AtomicBoolean ok=new AtomicBoolean();
        do{
            ui(()->ok.set(criterion.getAsBoolean()));
            if(ok.get()){note(stage);return;}
            SystemClock.sleep(350);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError(stage+" failed: "+Playback.error);
    }
    static View described(View node,String start){
        CharSequence label=node.getContentDescription();
        if(label!=null&&label.toString().startsWith(start))return node;
        if(node instanceof ViewGroup){
            ViewGroup group=(ViewGroup)node;
            for(int i=0;i<group.getChildCount();i++){
                View found=described(group.getChildAt(i),start);if(found!=null)return found;
            }
        }
        return null;
    }
    private void visibleTransport(boolean horizontal){
        ui(()->{
            Rect area=new Rect();
            View cover=main.albumArt;
            int[] art=new int[2];cover.getLocationInWindow(art);
            for(String label:new String[]{"Предыдущий","Дальше","Таймер сна","Качество звука","Повтор","Текст песни","Перемешать"}){
                // The header has a second shortcut with the same accessible name.
                View item=described(main.body,label);
                expect(item instanceof Art&&item.getGlobalVisibleRect(area)&&area.height()>=item.getHeight()-1
                    &&area.width()>=item.getWidth()-1,label+" clipped at "+area+" in "+main.root.getWidth()+"x"+main.root.getHeight());
                int[] point=new int[2];item.getLocationInWindow(point);
                expect(horizontal?point[0]>=art[0]+cover.getWidth():point[1]>=art[1]+cover.getHeight(),label+" misplaced");
            }
        });
        note(horizontal?"controls-landscape":"controls-portrait");
    }
    private void shot(String label){
        AtomicReference<Bitmap> frame=new AtomicReference<>();
        // Check and draw in the same main-loop turn. An IME resize or a search
        // response can replace a measured list between two separate callbacks.
        await("layout-"+label,()->{
            View root=main.root;
            if(!main.active||!root.isAttachedToWindow()||root.isLayoutRequested()
                ||root.getHeight()<=50||root.getWidth()<=1||main.body.getWidth()<=1)return false;
            if(label.equals("cloud-search")&&(main.list==null||main.list.isLayoutRequested()
                ||main.list.getHeight()<=1||main.list.getChildCount()==0))return false;
            Bitmap bitmap=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(bitmap);root.draw(canvas);
            if(main.lyricsPanel!=null&&main.lyricsPanel.isShowing()){
                View popup=main.lyricsPanel.getWindow().getDecorView();
                int[] base=new int[2],pt=new int[2];
                root.getLocationOnScreen(base);popup.getLocationOnScreen(pt);
                canvas.translate(pt[0]-base[0],pt[1]-base[1]);popup.draw(canvas);
            }else if(label.startsWith("login-")&&Fixtures.holdLogin&&main.signIn!=null&&main.signIn.ready()){
                View popup=main.signIn.dialog.getWindow().getDecorView();
                int[] base=new int[2],pt=new int[2];
                root.getLocationOnScreen(base);popup.getLocationOnScreen(pt);
                canvas.translate(pt[0]-base[0],pt[1]-base[1]);popup.draw(canvas);
            }else if((main.sleep!=null&&main.sleep.dialog.isShowing())||(main.mix!=null&&main.mix.dialog.isShowing())||
                (main.signalPanel!=null&&main.signalPanel.dialog.isShowing())||
                (main.options!=null&&main.options.isShowing())){
                View popup=main.options!=null?main.options.getWindow().getDecorView():main.signalPanel!=null?signalDecor():main.mix!=null?mixDecor():timerDecor();
                int[] base=new int[2],pt=new int[2];
                root.getLocationOnScreen(base);popup.getLocationOnScreen(pt);
                canvas.drawColor(0xa3000000);
                canvas.translate(pt[0]-base[0],pt[1]-base[1]);popup.draw(canvas);
            }
            frame.set(bitmap);
            return true;
        });
        try(FileOutputStream stream=main.openFileOutput("qa-"+label+".png",0)){
            frame.get().compress(Bitmap.CompressFormat.PNG,90,stream);
        }catch(IOException e){throw new AssertionError(e);}
        frame.get().recycle();note("shot-"+label);
    }
    private static boolean painted(CoverView target,int size){
        if(!(target.getDrawable() instanceof android.graphics.drawable.BitmapDrawable))return false;
        Bitmap image=((android.graphics.drawable.BitmapDrawable)target.getDrawable()).getBitmap();
        return image.getWidth()==size&&image.getPixel(0,0)==0xff12ad78;
    }
    private void covers(){
        String previous=get("covers");
        long seed=System.currentTimeMillis()*100;
        AtomicReference<CoverView> row=new AtomicReference<>(),player=new AtomicReference<>(),copy=new AtomicReference<>();
        Fixtures.artReads.set(0);
        ui(()->{
            put("covers","1");
            row.set(main.add(main.body,new CoverView(main),36,36));
            player.set(main.add(main.body,new CoverView(main),36,36));
            copy.set(main.add(main.body,new CoverView(main),36,36));
            for(int i=1;i<=80;i++){
                String id=Long.toString(seed+i);
                Track t=new Track(id,"Тест","BLD","remote:","https://art.invalid/"+id,"",0);
                Artwork.show(row.get(),t,135);
                if(i==80){
                    Artwork.show(copy.get(),t,207);
                    Artwork.show(player.get(),t,680);
                }
            }
        });
        await("art-thumbnail-and-player",()->painted(row.get(),240)&&painted(copy.get(),240)&&painted(player.get(),480));
        expect(Fixtures.artReads.get()==1,"rebound image performed "+Fixtures.artReads.get()+" reads");
        ui(()->{
            String id=Long.toString(seed+80);
            Track t=new Track(id,"Тест","BLD","remote:","https://art.invalid/"+id,"",0);
            Artwork.show(row.get(),t,135);
            expect(painted(row.get(),240),"memory cache");
            Artwork.trim(true);
            put("offline","1");
            copy.get().setImageDrawable(null);copy.get().setTag(null);Artwork.show(copy.get(),t,135);
        });
        await("art-offline-after-trim",()->painted(copy.get(),240));
        expect(Fixtures.artReads.get()==1,"offline art issued a request");
        String uri="content://app.local.yandexmusicbld.qa/absent-art";
        Track unavailable=Track.document(uri,"Нет файла","BLD","AAC",30000,1200);
        ui(()->Artwork.show(row.get(),unavailable,135));
        await("art-local-miss",()->row.get().getDrawable() instanceof Sleeve);
        ui(()->{
            Artwork.show(player.get(),unavailable,680);
            expect(player.get().getDrawable() instanceof Sleeve,"retried absent document at detail size");
            Track replacement=Track.document(uri,"Файл обновлён","BLD","AAC",30000,1600);
            Artwork.show(player.get(),replacement,680);
            expect(player.get().getDrawable()==null,"negative cache leaked to replacement file");
            put("offline","0");put("covers",previous);
            for(CoverView v:new CoverView[]{row.get(),copy.get(),player.get()})((ViewGroup)v.getParent()).removeView(v);
        });
        note("art-rebind-80-single-fetch");
    }
    private void checkGestures(){
        AtomicReference<View> button=new AtomicReference<>();
        AtomicInteger clicks=new AtomicInteger();
        // A service stop can refresh the settings body on the following frame.
        // Mount the gesture probe on the activity content for its full lifetime.
        ui(()->{
            View v=main.button("trackwave","Моя волна по треку");
            v.setOnClickListener(x->clicks.incrementAndGet());Gestures.protect(v);
            main.addContentView(v,new android.widget.FrameLayout.LayoutParams(
                Art.dp(250),Art.dp(86),Gravity.CENTER));
            button.set(v);
        });
        View wave=button.get();
        await("wave-button-visible",()->wave.isAttachedToWindow()&&wave.getHeight()>=70&&wave.getGlobalVisibleRect(new Rect()));
        long now=SystemClock.uptimeMillis();
        for(int i=0;i<5;i++){
            int y=i==1?-150:45;
            MotionEvent start=MotionEvent.obtain(now,now,0,36,45,0);
            MotionEvent move=MotionEvent.obtain(now,now+25,2,36,y,0);
            MotionEvent end=MotionEvent.obtain(now,now+(i==2?700:50),i==3?3:1,36,45,0);
            ui(()->{wave.dispatchTouchEvent(start);wave.dispatchTouchEvent(move);wave.dispatchTouchEvent(end);});
            ui(()->{});
            Gestures g=new Gestures(main);g.start(start,true);
            expect("ignore".equals(g.end(end,"row")),"fling stop");
            start.recycle();move.recycle();end.recycle();
            expect(clicks.get()==(i<4?1:2),"tap/upward/hold/cancel "+i+" clicks="+clicks.get());
        }
        ui(()->((ViewGroup)wave.getParent()).removeView(wave));
        note("android-motion-events");
    }
    private void stopGesture(){
        AtomicInteger clicks=new AtomicInteger();
        AtomicReference<Gestures.Songs> surface=new AtomicReference<>();
        ui(()->{
            Gestures.Songs list=(Gestures.Songs)main.list;
            list.setOnItemLongClickListener((v,row,i,id)->{clicks.incrementAndGet();return true;});
            list.setOnItemClickListener((v,row,i,id)->clicks.incrementAndGet());
            surface.set(list);
        });
        Gestures.Songs list=surface.get();
        await("row-visible",()->list.getChildCount()>=2&&list.getChildAt(1).getHeight()>0);
        ui(()->{
            int from=list.getChildAt(1).getTop();
            int y=from+Math.min(list.getChildAt(1).getHeight()/2,60);
            expect(y>0&&y<list.getHeight(),"song in viewport");
            for(int delay:new int[]{50,700}){
                long time=SystemClock.uptimeMillis();
                MotionEvent down=MotionEvent.obtain(time,time,MotionEvent.ACTION_DOWN,72,y,0);
                MotionEvent release=MotionEvent.obtain(time,time+delay,MotionEvent.ACTION_UP,72,y,0);
                list.scrolling(android.widget.AbsListView.OnScrollListener.SCROLL_STATE_FLING);
                list.dispatchTouchEvent(down);list.dispatchTouchEvent(release);
                list.scrolling(android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE);
                down.recycle();release.recycle();
            }
        });
        ui(()->expect(clicks.get()==0,"no long click or playback while stopping a fling"));
        note("fling-stop-no-activation");
    }
    private void codecs(String prefix){
        // A previous instrumentation run can leave private mode enabled.
        // Exercise both history policies explicitly, independent of suite order.
        ui(()->{put("private","1");put("repeat","off");put("shuffle","0");});
        for(String ext:new String[]{"mp3","m4a","flac"}){
            Track test=new Track(prefix+ext,ext,"Тест кодека",prefix+ext,"",ext,45000);
            ui(()->select(Collections.singletonList(test),0,false));
            await("decode-"+ext,()->current()==test&&Playback.playing()&&Playback.elapsed()>0&&Playback.duration()>=44000);
            ui(()->Playback.self.pause());
            await("stop-"+ext,()->!Playback.playing());
        }
        ui(()->{
            expect(history.isEmpty(),"private listening must not enter history");
            put("private","0");queue.clear();index=-1;main.stopService(new Intent(main,Playback.class));
        });
        note("private-history-empty");
        await("service-release",()->Playback.self==null);
    }
    private void controllers(){
        // Repeated media sources still need distinct, short-lived controller IDs.
        ArrayList<Track> group=new ArrayList<>();
        String prefix="content://app.local.yandexmusicbld.qa/";
        for(int i=1;i<=53;i++){
            String url=prefix+(1+(i%2));
            group.add(new Track(url,"Часть "+i,"Дорога",url,"","WAV",150000,"","","","",-1,i==28?1:0));
        }
        ui(()->{
            Core.add(group.get(0));Core.add(group.get(1));saveLibrary();
            put("family","0");put("resume","1");put("shuffle","0");put("preload","0");Core.select(group,24,false);
        });
        await("controller-start",()->Playback.playing()&&Playback.self.ready()&&index==24);
        AtomicReference<android.media.session.MediaSession.Token> ref=new AtomicReference<>();
        ui(()->ref.set(Playback.self.controllerToken()));
        android.media.session.MediaController remotePlayer=new android.media.session.MediaController(main,ref.get());
        android.media.session.MediaController.TransportControls controls=remotePlayer.getTransportControls();
        List<android.media.session.MediaSession.QueueItem> list=remotePlayer.getQueue();
        expect(list!=null&&list.size()==25,"bounded media window");
        expect(list.get(8).getQueueId()==remotePlayer.getPlaybackState().getActiveQueueItemId(),"active id");
        Set<Long> identifiers=new HashSet<>();
        for(android.media.session.MediaSession.QueueItem row:list){
            expect(row.getDescription().getMediaUri()==null&&row.getDescription().getIconUri()==null,"no external files");
            identifiers.add(row.getQueueId());
        }
        expect(identifiers.size()==25,"distinct ids for duplicates");
        controls.pause();
        await("controller-pause",()->!Playback.playing());
        expect(remotePlayer.getMetadata().getLong(android.media.MediaMetadata.METADATA_KEY_TRACK_NUMBER)==25&&
            remotePlayer.getMetadata().getLong(android.media.MediaMetadata.METADATA_KEY_NUM_TRACKS)==53,"controller position and queue size");
        ui(()->{put("family","1");Core.jumpTo(27);expect(index==24,"restricted in-app occurrence");});
        controls.skipToQueueItem(list.get(11).getQueueId());
        controls.playFromMediaId(list.get(11).getDescription().getMediaId(),null);
        controls.playFromMediaId("https://example.invalid/audio",null);
        controls.seekTo(24000L);
        await("controller-seek",()->index==24&&!Playback.playing()&&!Playback.waiting()&&Math.abs(Playback.elapsed()-24000)<2500);
        ui(()->{
            put("family","0");put("elapsed","0");
            Playback.self.onTaskRemoved(new Intent());
            expect(number("index",0)==24&&Math.abs(number("elapsed",0)-24000)<2500,"task removal position");
        });
        if(Build.VERSION.SDK_INT>=29){
            controls.setPlaybackSpeed(1.25f);
            await("controller-rate",()->number("speed",100)==125&&!Playback.playing());
            controls.setPlaybackSpeed(1f);
            await("controller-reset-rate",()->number("speed",0)==100&&!Playback.playing());
        }
        controls.playFromMediaId(list.get(12).getDescription().getMediaId(),null);
        await("controller-selected",()->index==28&&Playback.playing()&&Playback.self.ready()&&current()==group.get(28));
        controls.pause();await("controller-paused-again",()->!Playback.playing());
        long old=remotePlayer.getPlaybackState().getActiveQueueItemId();
        ui(()->{put("shuffle","1");QueueOrder.toggle();});
        await("controller-shuffle",()->index==28&&current()==group.get(28)
            &&remotePlayer.getPlaybackState().getActiveQueueItemId()!=old);
        // The stale jump and the valid seek travel over the same binder.
        // On receipt of the seek the first action must already be ignored.
        controls.skipToQueueItem(list.get(8).getQueueId());controls.seekTo(17000);
        await("controller-rejected-stale-id",()->index==28&&current()==group.get(28)&&!Playback.playing()&&!Playback.waiting()&&Math.abs(Playback.elapsed()-17000)<2500);
        ui(()->{put("shuffle","0");QueueOrder.toggle();});
        await("controller-original-order",()->index==28&&current()==group.get(28)&&queue.get(29).title.equals(group.get(29).title));
        controls.play();
        await("controller-resume",Playback::playing);
        controls.stop();
        await("controller-stop",()->Playback.self==null);

        // Timed excerpts ignore global queue order, crossfade and repeat.
        // Using actual playback positions catches alarms that advance during pause.
        List<Track> demo=Arrays.asList(group.get(0),group.get(1));
        ui(()->{
            put("speed","100");put("repeat","all");put("shuffle","1");
            selectPreview(demo,"album\t202\t\tТрейлер");
        });
        // Pause inside the observing callback. On TCG, a frame or the fsync of a
        // checkpoint can take longer than a full timed excerpt.
        await("preview-first",()->{
            if(!excerpt(demo,0))return false;
            Playback.self.pause();
            return true;
        });
        await("preview-paused",()->!Playback.playing()&&index==0&&previewing());
        ui(()->Playback.self.resume());
        await("preview-second",()->excerpt(demo,1));
        await("preview-ended",()->!Playback.playing()&&index==1&&!previewing());
        AtomicReference<String> previewLog=new AtomicReference<>();
        Journal.recent(previewLog::set);
        await("preview-timing",()->previewLog.get()!=null);
        expect(previewLog.get().contains("play_request auto "),"timed preview marked as selection");
        String oldFamily=get("family");
        Track blocked=new Track("8081","Трейлер","Тест","ym:8081","","",45000,"","","","",-1,1);
        List<Track> filtered=Arrays.asList(demo.get(0),blocked);
        ui(()->{
            put("family","1");put("repeat","off");
            selectPreview(filtered,"album\t202\t\tТрейлер");
        });
        await("preview-before-filter",()->{
            if(!excerpt(filtered,0))return false;
            Playback.self.step("next");
            expect(current()==blocked&&!Playback.playing()&&Playback.error.contains("18+"),
                "explicit final excerpt not blocked");
            expect(number("index",-1)==1&&number("elapsed",-1)==0,"stale excerpt after restart");
            return true;
        });
        note("filtered-trailer-keeps-index-and-offset");
        ui(()->{
            put("family",oldFamily);
            put("speed","100");put("repeat","off");put("shuffle","0");
            selectPreview(demo,"album\t202\t\tТрейлер");
        });
        await("preview-resume",()->{
            if(!excerpt(demo,0))return false;
            Playback.seek(3500);return true;
        });
        await("preview-scrub-full",()->!previewing()&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()<25000);
        ui(()->main.stopService(new Intent(main,Playback.class)));
        await("preview-release",()->Playback.self==null);
    }
    private String progress="";
    private boolean excerpt(List<Track> group,int slot){
        int at=Playback.elapsed(),duration=Playback.duration();
        String state="item="+index+" active="+previewing()+" playing="+Playback.playing()+
            " waiting="+Playback.waiting()+" time="+at/5000+"*5s";
        if(!state.equals(progress)){progress=state;Log.i("BldTrailer",state);}
        if(index>slot||!previewing())throw new AssertionError("missed excerpt "+slot+" · "+state);
        return current()==group.get(slot)&&Playback.playing()&&!Playback.waiting()&&duration>=149000&&
            at>=duration*32/100&&at<duration*33/100+13000;
    }
    private void coldFamilyRejection(){
        String family=get("family"),wave=get("wave");
        Track blocked=new Track("8081","Тест","BLD","ym:8081","","",45000,"","","","",-1,1);
        try{
            ui(()->{
                expect(Playback.self==null,"cold family test requires a stopped service");
                put("family","1");put("wave","0");
                queue.clear();queue.add(blocked);index=0;
                send("toggle");
            });
            await("cold-family-rejected",()->Playback.self!=null&&Playback.error.contains("18+"));
            // A plain notification also appears to work until Android's
            // foreground-service deadline expires. Keep the main looper free.
            SystemClock.sleep(12000);
            ui(()->{
                expect(current()==blocked&&!Playback.playing()&&Playback.error.contains("18+"),"filtered queue resumed");
                expect(!ScreenOffChecks.foreground(Playback.self),"blocked foreground player");
            });
        }finally{
            ui(()->{
                main.stopService(new Intent(main,Playback.class));
                put("family",family);put("wave",wave);
            });
            await("cold-family-stop",()->Playback.self==null);
            ui(()->{queue.clear();index=-1;});
        }
    }
    private PendingIntent oldDismissal;
    private int oldNotice;
    private void restoredScrub(Track a,Track b){
        ui(()->{
            expect(Playback.self==null,"restore without a service");
            queue.clear();queue.add(a);queue.add(b);index=0;
            put("resume","0");put("elapsed","0");
            Playback.seek(27000);
            expect(Playback.self==null&&!Playback.playing()&&Playback.elapsed()==27000,"stage while silent");
            expect(number("elapsed",-1)==0,"memory only when disabled");
            index=1;expect(Playback.elapsed()==0,"no carry to another song");
            index=0;Playback.seek(35000);
            send("toggle");
        });
        await("restored-scrub-start",()->current()==a&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>=34000);
        ui(()->{
            expect(Playback.elapsed()<90000,"restored point");
            expect(number("elapsed",-1)==0,"memory-only seek leaked into saved position");
            oldDismissal=Playback.self.command("stop",4);
            expect(oldDismissal==Playback.self.command("stop",4),"action reused within one notification");
            oldNotice=number("playbackNotice",0);
            Playback.self.pause();put("resume","1");
            Playback.seek(51000);
            expect(number("elapsed",-1)==51000,"ready paused seek missed checkpoint");
            main.stopService(new Intent(main,Playback.class));
        });
        await("restored-scrub-stop",()->Playback.self==null);
        ui(()->{
            Playback.seek(47000);
            expect(!Playback.playing()&&number("elapsed",-1)==47000,"store paused seek");
            send("prev");
        });
        await("restored-scrub-restart",()->{
            if(!Playback.playing()||Playback.waiting()||Playback.elapsed()<=0)return false;
            expect(current()==a&&Playback.elapsed()<25000&&number("elapsed",-1)<25000,"previous restored staged seek");
            Playback.self.pause();main.stopService(new Intent(main,Playback.class));
            return true;
        });
        await("restored-restart-stop",()->Playback.self==null);
        ui(()->{put("elapsed","0");Playback.discardSeek();});
        note("restored-scrub");
    }
    private void recovery(Track a,int code,boolean interrupt)throws Exception{
        String tag=interrupt?"route-paused":code==-19?"route":"decoder";
        java.lang.reflect.Field field=Playback.class.getDeclaredField("front");
        field.setAccessible(true);
        ui(()->select(Collections.singletonList(a),0,false));
        await(tag+"-ready",()->current()==a&&Playback.playing()&&Playback.elapsed()>0);
        if(oldDismissal!=null){
            Playback player=Playback.self;
            ui(()->{
                expect(oldNotice!=0&&number("playbackNotice",0)!=oldNotice,"notification id must change with the service");
                expect(!oldDismissal.equals(player.command("stop",4)),"dismissal must belong to one card");
            });
            // Deliver the previous card's dismissal after the new session
            // has started. A subsequent current action is a delivery fence.
            oldDismissal.send();oldDismissal=null;
            player.command("toggle",2).send();
            await("old-card-ignored",()->{
                expect(Playback.self==player,"obsolete dismissal killed new session");
                return !Playback.playing()&&player.ready();
            });
            ui(player::resume);
            await("new-card-active",()->Playback.self==player&&Playback.playing()&&player.ready());
        }
        ui(()->Playback.seek(35000));
        await(tag+"-seek",()->Playback.elapsed()>=34000);
        AtomicReference<Deck> old=new AtomicReference<>();
        ui(()->{
            try{
                Deck before=(Deck)field.get(Playback.self);
                old.set(before);
                Playback.self.decoderError(before,1,code);
                if(interrupt)Playback.self.pause();
            }catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        if(interrupt){
            long paused=SystemClock.uptimeMillis();
            await("route-wait-cancelled",()->SystemClock.uptimeMillis()-paused>=2900);
            ui(()->{
                try{
                    Deck pending=(Deck)field.get(Playback.self);
                    expect(!Playback.playing()&&pending!=null&&pending.media==null&&!pending.ready&&Playback.elapsed()>=34000,
                        "paused output retry must not fetch, prepare, play or lose position");
                    Playback.self.resume();
                }catch(IllegalAccessException e){throw new AssertionError(e);}
            });
        }
        await(tag+"-recovered",()->{
            try{return current()==a&&Playback.playing()&&Playback.self.ready()&&field.get(Playback.self)!=old.get()&&Playback.elapsed()>=34000;}
            catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        if(!interrupt&&code==-19){
            ui(()->{
                try{
                    Deck before=(Deck)field.get(Playback.self);
                    old.set(before);
                    expect(before.routeAttempts==1,"first output retry");
                    Playback.self.decoderError(before,1,-32);
                }catch(IllegalAccessException e){throw new AssertionError(e);}
            });
            await("route-long-recovered",()->{
                try{
                    Deck rebound=(Deck)field.get(Playback.self);
                    return current()==a&&Playback.playing()&&Playback.self.ready()&&rebound!=old.get()
                        &&rebound.routeAttempts==2&&Playback.elapsed()>=34000;
                }catch(IllegalAccessException e){throw new AssertionError(e);}
            });
            ui(()->{
                try{Playback.self.decoderError((Deck)field.get(Playback.self),1,-19);}
                catch(IllegalAccessException e){throw new AssertionError(e);}
            });
            await("route-bounded",()->!Playback.playing()&&!Playback.self.ready()&&Playback.error.contains("аудиовыходу"));
            return;
        }
        ui(()->{Playback.self.pause();});
        await("pause-after-recovery",()->!Playback.playing());
    }
    private void changeDuringRetry(Track a,Track b)throws Exception{
        java.lang.reflect.Field field=Playback.class.getDeclaredField("front");
        field.setAccessible(true);
        AtomicReference<Deck> abandoned=new AtomicReference<>();
        ui(()->{
            try{
                expect(current()==a&&Playback.self.ready(),"requires recovered track");
                Playback.self.resume();
                Playback.self.decoderError((Deck)field.get(Playback.self),1,-19);
                abandoned.set((Deck)field.get(Playback.self));
                select(Collections.singletonList(b),0,false);
            }catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        long since=SystemClock.uptimeMillis();
        await("route-other-track",()->current()==b&&Playback.self.ready()&&Playback.playing()
            &&Playback.elapsed()>0&&SystemClock.uptimeMillis()-since>=3000);
        ui(()->{
            expect(abandoned.get().media==null,"stale deck must stay closed");
            Playback.self.pause();
        });
    }
    private void transitions(Track a,Track b){
        ui(()->{
            put("fade","12");put("autonext","1");put("shuffle","0");put("repeat","off");
            put("speed","100");put("preload","0");select(Arrays.asList(a,b),0,false);
        });
        await("transition-start",()->current()==a&&Playback.playing()&&Playback.elapsed()>0);
        ui(()->{Playback.timer(-1);expect(Playback.sleepEnd,"sleep-end");Playback.timer(0);Playback.seek(133000);});
        await("transition-seek",()->current()==a&&Playback.elapsed()>125000);
        await("automatic-next",()->current()==b&&Playback.playing()&&Playback.elapsed()>0);
        ui(()->{expect(Playback.self.lastOverlapMs>0,"crossfade must overlap");note("overlap-ms-"+Playback.self.lastOverlapMs);Playback.self.pause();put("fade","0");main.act("profile");main.act("settings");main.act("playback");});
        shot("playback");
        ui(()->{
            main.go("downloads");expect(main.visible.size()==2,"saved includes unliked local");
            main.switchTab("likes");expect(main.visible.size()==1,"only favorites");main.switchTab("home");
        });
        note("downloaded-tab");
    }
    private boolean quick,fixture,searchOnly,visual,panels,remote,logs,libraryCheck;
    private static final class Observer implements Application.ActivityLifecycleCallbacks {
        volatile Main last;
        public void onActivityResumed(Activity a){if(a instanceof Main)last=(Main)a;}
        public void onActivityCreated(Activity a,Bundle b){}
        public void onActivityPaused(Activity a){}
        public void onActivityStarted(Activity a){}
        public void onActivityStopped(Activity a){}
        public void onActivitySaveInstanceState(Activity a,Bundle b){}
        public void onActivityDestroyed(Activity a){}
    }
    private void palette(String option){
        Main current=main;
        int depth=main.stack.size();
        ui(()->main.act("theme:"+option));
        await("palette-"+option,()->main==current&&!main.isDestroyed()&&!main.isFinishing()&&main.active&&
            main.page.equals("appearance")&&main.stack.size()==depth&&get("theme").equals(option)&&
            main.root.isLaidOut()&&!main.root.isLayoutRequested()&&((ViewGroup)main.root.getParent()).getChildCount()==1);
    }
    private void recreate(Observer observer,String tag,Runnable change){
        Main before=main;
        ui(change);
        await("recreated-"+tag,()->observer.last!=null&&observer.last!=before&&observer.last.active);
        main=observer.last;
    }
    private void curveEditor(){
        await("eq-chart",()->{
            View graph=main.body.findViewWithTag("eq-plot");
            return graph!=null&&graph.getWidth()>100&&!graph.isLayoutRequested();
        });
        ui(()->{
            View graph=main.body.findViewWithTag("eq-plot");
            float x=Art.dp(20)+(graph.getWidth()-2*Art.dp(20))*2f/9f;
            float y=(Art.dp(18)+graph.getHeight()-Art.dp(33))*.5f;
            for(boolean cancel:new boolean[]{true,false}){
                long clock=SystemClock.uptimeMillis();
                for(int i=0;i<3;i++){
                    int action=i==0?MotionEvent.ACTION_DOWN:i==1?MotionEvent.ACTION_MOVE:
                        cancel?MotionEvent.ACTION_CANCEL:MotionEvent.ACTION_UP;
                    MotionEvent e=MotionEvent.obtain(clock,clock+i*35,action,x,i==0?y:y-Art.dp(16),0);
                    expect(graph.dispatchTouchEvent(e),"graph touch");e.recycle();
                }
                expect(!main.scrubbing&&main.activeBand==2,"graph release");
                expect(cancel?ToneControls.half(2)==0:ToneControls.half(2)>0,"graph saved a cancelled gesture");
            }
            int value=ToneControls.half(2);
            described(main.root,"Увеличить на 0,5").performClick();
            expect(ToneControls.half(2)==value+1,"step");
            described(main.root,"Следующая частота").performClick();
            expect(main.activeBand==3,"band next");
            {
                View slider=((ViewGroup)graph).getChildAt(2);
                expect(slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,null)
                       &&ToneControls.half(2)==value+2,"accessible gain");
                slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,null);
            }
            ToneControls.select(main,5);ToneControls.select(main,0);
            expect(ToneControls.half(2)==value+1&&ToneControls.half(5)==0,"custom EQ retained");
            ToneControls.select(main,6);
        });
        note("eq-touch-cancel-step-restore");
    }
    private void launchIcon(){
        Bitmap frame=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
        ui(()->{
            android.graphics.drawable.Drawable icon=main.getDrawable(R.mipmap.launcher);
            expect(icon instanceof android.graphics.drawable.AdaptiveIconDrawable,"adaptive launcher");
            icon.setBounds(0,0,256,256);icon.draw(new Canvas(frame));
            int silver=0,blue=0,high=256,low=-1;
            for(int y=0;y<256;y+=2)for(int x=0;x<256;x+=2){
                int pixel=frame.getPixel(x,y);
                if(Color.alpha(pixel)>200&&Color.green(pixel)>85){
                    high=Math.min(high,y);low=Math.max(low,y);
                }
                if(Color.alpha(pixel)>200&&Color.green(pixel)>184)++silver;
                if(Color.alpha(pixel)>200&&Color.blue(pixel)>109&&Color.blue(pixel)>Color.red(pixel)+42)++blue;
            }
            expect(silver>55&&blue>350,"Blue Pulse logo: silver="+silver+" blue="+blue);
            expect(low-high>=225&&high>0&&low<255,"adaptive star size "+high+".."+low);
            if(Build.VERSION.SDK_INT>=33){
                android.graphics.drawable.Drawable mono=((android.graphics.drawable.AdaptiveIconDrawable)icon).getMonochrome();
                expect(mono!=null,"tonal icon");
                Bitmap mask=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);
                mono.setBounds(0,0,128,128);mono.draw(new Canvas(mask));
                expect(Color.alpha(mask.getPixel(64,64))>180&&Color.alpha(mask.getPixel(24,24))<30,
                    "monochrome logo must use a transparent silhouette");
                mask.recycle();
            }
        });
        try(FileOutputStream stream=main.openFileOutput("qa-launcher.png",0)){
            frame.compress(Bitmap.CompressFormat.PNG,90,stream);
        }catch(IOException e){throw new AssertionError(e);}
        frame.recycle();note("adaptive-launcher");
    }
    private boolean betaHistory;
    private View releaseRow(String version){
        return described(main.body,"Версия "+ReleaseDigits.label(version)+",");
    }
    private void betaHistory()throws IOException{
        Updates.Release first=new Updates.Release("0.2.1.1",22,"FIX");
        Updates.Release second=new Updates.Release("0.2.1.2",23,"FIX2");
        first.available=second.available=true;
        UpdateMirror.Feed<List<Updates.Release>> a=new UpdateMirror.Feed<>("vps",Collections.singletonList(first),1);
        UpdateMirror.Feed<List<Updates.Release>> b=new UpdateMirror.Feed<>("github",Collections.singletonList(second),1);
        expect(!Updates.keepMirror(a,b)&&Updates.keepMirror(b,a)&&Updates.keepMirror(a,a),"latest valid whole release feed");
        second.available=false;
        expect(Updates.keepMirror(a,b),"keep available mirror ahead of ineligible channel");
        note("manual-check-newest-compatible");
        ui(()->{main.act("profile");main.act("updates");});
        await("history-hero",()->main.alpha!=null&&main.alpha.loaded()&&releaseRow(Updates.name())!=null);
        List<String> versions=Arrays.asList("0.2.1.2","0.2.1.1","0.2.1","0.2.0.2","0.2.0.1","0.2.0","0.1.3","0.1.2f1","0.1.2","0.1.1","0.1.0");
        ui(()->{
            expect(Updates.next==null&&Updates.entries.size()==versions.size(),"offline release count");
            expect(Updates.name().equals("0.2.1.2")&&Updates.build()==23,"technical version and build");
            expect(main.alpha.displayVersion().equals("0.2.1")&&main.alpha.version.equals("0.2.1")&&
                main.alpha.getContentDescription().toString().contains("0.2.1"),"numeric header and accessible label");
            int previous=Integer.MAX_VALUE;
            for(int i=0;i<versions.size();i++){
                Updates.Release item=Updates.entries.get(i);
                expect(item.version.equals(versions.get(i))&&item.code<previous&&item.code!=7&&!item.available,"release order");
                previous=item.code;
                View row=releaseRow(item.version);
                expect(row!=null&&row.isSelected()==(i==0),"row for "+item.version);
                String label=i==2||i==4?"Общее":i==5?"Только ПК":"Только Android";
                expect(item.platform.equals(i==2||i==4?"all":i==5?"pc":"android")&&includes(row,label)&&
                    row.getContentDescription().toString().contains(label),"platform badge for "+item.version);
            }
            expect(releaseRow("0.1.1cbt5")==null,"unpublished build");
        });
        platformHistoryCheck();
        preparedVersionCheck();
        shot("history-installed");
        ui(()->releaseRow(Updates.name()).performClick());
        await("history-fold",()->!releaseRow(Updates.name()).isSelected()&&!main.body.isLayoutRequested());
        shot("history-all");
        for(int n:new int[]{1,0}){
            String name="0.1."+n;
            ui(()->releaseRow(name).performClick());
            await("history-open-"+n,()->releaseRow(name).isSelected()&&
                includes(main.body,n==1?"при возврате в «Мне нравится»":"главную, поиск, коллекцию и настройки"));
            ui(()->{
                int[] anchor=new int[2],edge=new int[2];
                releaseRow(name).getLocationInWindow(anchor);
                main.scroll.getLocationInWindow(edge);
                main.scroll.scrollBy(0,anchor[1]-edge[1]-Art.dp(18));
            });
            await("history-row-visible-"+n,()->releaseRow(name).getGlobalVisibleRect(new Rect()));
            shot("history-stable"+n);
            ui(()->releaseRow(name).performClick());
        }
        note("offline-stable-releases-in-order-no-false-update");
    }
    private void platformHistoryCheck()throws IOException {
        String tag="v0.2.2F2-build24";
        String digest=String.format(Locale.ROOT,"%064d",0);
        String feed="[{\"draft\":false,\"tag_name\":\""+tag+"\",\"html_url\":\"https://github.com/ExtraTools/YandexMusicBLD/releases/tag/"+tag+
            "\",\"body\":\"<!-- bld:pc -->\\n- Первый запуск\\n<!-- /bld:pc -->\",\"assets\":[{\"name\":\"YandexMusicBLD-0.2.2F2-arm64-v8a.apk\","+
            "\"size\":12345,\"digest\":\"sha256:"+digest+"\"}]}]";
        for(String scope:new String[]{"pc","android","all"}){
            List<Updates.Release> rows=Updates.parse(feed.replace("bld:pc","bld:"+scope));
            expect(rows.size()==1,"release with Android package");
            Updates.Release r=rows.get(0);
            expect(scope.equals(r.platform)&&r.notes.equals("Первый запуск")&&r.tag.equals(tag)&&
                r.apkDigest.equals(digest)&&r.bytes==12345&&r.available,"platform independent of APK channel");
        }
        expect(Updates.parse(feed.replace("arm64-v8a.apk","Windows-x64-Setup.exe")).isEmpty(),
            "a desktop installer must never be treated as an APK");
    }
    private void preparedVersionCheck()throws IOException {
        File file=new File(app.getCacheDir(),"verified.apk");
        expect(!Updates.ready()&&Updates.next==null&&get("verifiedDigest").isEmpty()&&file.createNewFile(),
            "need an empty test package cache");
        try{
            int installed=Updates.build();
            String name=Updates.name(),base=ReleaseDigits.base(name);
            String header=ReleaseDigits.titleNumber(name);
            for(String value:new String[]{"0.1.0",base+"cbt9",name}){
                if(value.endsWith("cbt9")&&!name.equals(base))continue;
                prefs.edit().putString("verifiedDigest",String.format(Locale.ROOT,"%064d",0))
                    .putString("verifiedCode",String.valueOf(installed+1)).putString("verifiedVersion",value).apply();
                Updates.restorePrepared();
                if(value.equals(name)){
                    expect(Updates.ready()&&name.equals(Updates.verifiedVersion),"newer build restored");
                    expect(!header.isEmpty()&&Arrays.equals(Updates.titleTiles(header,true),Updates.titleTiles(header,false)),
                        "a newer build of the same version keeps its chrome");
                    put("verifiedCode",String.valueOf(installed));
                    Updates.restorePrepared();
                }
                expect(!Updates.ready()&&get("verifiedCode").isEmpty()&&get("verifiedVersion").isEmpty()&&
                    get("verifiedDigest").isEmpty(),"old or already installed version cannot be restored");
            }
        }finally{
            Updates.resetPrepared();
            expect(file.delete(),"remove fixture APK");
        }
        note("cached-version-order");
    }
    private void appearance()throws IOException{
        launchIcon();
        if(Build.VERSION.SDK_INT>=33){
            ui(()->expect(WaveSurface.testGpu(main),"RS wave shader rejected"));
            note("wave-agsl");
        }
        Application app=main.getApplication();
        Observer observer=new Observer();
        app.registerActivityLifecycleCallbacks(observer);
        try{
            Fixtures.holdLogin=true;
            ui(()->main.login());
            await("challenge-shown",()->main.signIn!=null&&main.signIn.ready());
            LoginPanel pending=main.signIn;
            int request=Net.epoch;
            await("login-painted",()->main.signIn.dialog.getWindow().getDecorView().getHeight()>0);
            shot("login-tall");
            recreate(observer,"challenge",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await("challenge-horizontal",()->main.signIn==pending&&main.signIn.ready()&&request==Net.epoch&&
                main.signIn.dialog.getWindow().getDecorView().getHeight()>0);
            shot("login-wide");
            recreate(observer,"challenge-return",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            await("challenge-restored",()->main.signIn==pending&&main.signIn.ready()&&request==Net.epoch);
            ui(()->{
                expect((pending.dialog.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0,"secure login window");
                pending.code("LOCAL-QA",SystemClock.elapsedRealtime()-1);
                expect(!pending.ready(),"do not copy expired challenge");
                main.signIn.dialog.cancel();
            });
            await("challenge-cancelled",()->main.signIn==null&&request!=Net.epoch&&!Net.signed());
            Fixtures.holdLogin=false;
            ui(()->{main.act("profile");expect(main.page.equals("profile"),"profile");});
            await("profile-poster",()->PulseChrome.current()!=null);
            // The cold path reveals a newly decoded still over 185 ms.
            long shown=SystemClock.uptimeMillis();
            await("profile-revealed",()->SystemClock.uptimeMillis()-shown>=185);
            shot("profile");
            ui(()->main.act("settings"));
            shot("settings");
            ui(()->main.body.findViewWithTag("jump:filePrefs").performClick());
            await("settings-downloads",()->main.page.equals("filePrefs")&&main.body.findViewWithTag("jump:toggle:wifi")!=null);
            ui(()->main.onBackPressed());
            await("settings-top",()->main.page.equals("settings")&&main.scroll.getScrollY()==0);
            ui(()->{main.act("opt");expect(main.page.equals("opt"),"settings → optimization");});
            ui(()->{if(!on("limit"))main.act("toggle:limit");});
            await("fps-shown",()->on("limit")&&described(main.body,"Лимит FPS")!=null);
            shot("fps-enabled");
            ui(()->{main.act("toggle:limit");main.onBackPressed();main.act("storage");});
            shot("storage");
            ui(()->{main.onBackPressed();main.act("updates");});
            await("rs-update",()->main.alpha instanceof RsUpdateHero&&main.alpha.loaded()&&releaseRow(Updates.name())!=null);
            ui(()->{
                // Only the expanded release has notes bound. Check the actual bundled
                // build rather than a sentence from the previous FIX changelog.
                expect(Updates.entries.stream().filter(r->r.version.equals(Updates.version)).count()==1&&
                    Updates.entries.stream().anyMatch(r->r.version.equals("0.1.0")&&r.code==2)&&
                    !includes(main.body,"тема Blood")&&Updates.next==null,"bundled release");
                Updates.Release current=Updates.entries.get(0);
                expect(current.version.equals(Updates.name())&&current.code==Updates.build()&&
                    releaseRow(current.version).isSelected(),"installed release expanded");
                int noteCount=0;
                for(String part:current.notes.split("•")){
                    String line=part.trim();
                    if(!line.isEmpty()){
                        expect(includes(main.body,line),"visible note of bundled release "+current.version);
                        noteCount++;
                    }
                }
                expect(noteCount>0,"installed release has notes");
            });
            note("offline-version-history");
            preparedVersionCheck();
            shot("updates-dark");
            ui(()->{releaseRow(Updates.name()).performClick();});
            await("rs-update-fold",()->!main.body.isLayoutRequested()&&releaseRow(Updates.name())!=null);
            ui(()->{releaseRow(Updates.name()).performClick();main.onBackPressed();});
            ui(()->{main.act("appearance");expect(main.page.equals("appearance"),"appearance");});
            palette("light");
            ui(()->expect(Art.light&&main.page.equals("appearance")&&contains(main.body,"Светлая"),"light theme restored"));
            shot("appearance-light");
            ui(()->{main.onBackPressed();expect(main.page.equals("settings"),"restore settings stack");main.act("updates");});
            shot("updates-light");
            ui(()->main.switchTab("home"));shot("home-light");
            ui(()->{main.switchTab("collection");main.act("settings");main.act("appearance");});
            palette("amoled");
            ui(()->expect(!Art.light&&Art.INK==Color.BLACK&&main.page.equals("appearance"),"AMOLED"));
            shot("appearance-black");
            ui(()->expect(!includes(main.body,"Blood")&&!includes(main.body,"Оптимизация"),"four themes, no duplicate optimization"));
            palette("dark");
            ui(()->{
                expect(!Art.light&&!on("amoled"),"dark");
                main.onBackPressed();main.act("navigation");
            });
            shot("navigation");
            ui(()->{
                main.onBackPressed();
                main.act("updates");main.act("releaseSettings");
                expect(contains(main.body,"Открыть патч")&&contains(main.body,"Открыть APK"),"update file choices");
                expect(!Updates.expectedFile(Updates.PICK_APK,0x594d5031)&&!Updates.expectedFile(Updates.PICK_PATCH,0x504b0304),"do not mix patch and APK");
                expect(Updates.expectedFile(Updates.PICK_PATCH,0x594d5031)&&Updates.expectedFile(Updates.PICK_APK,0x504b0304),"recognize both packages");
                expect(!Updates.expectedFile(Updates.PICK_ANY,0x12345678),"reject unrelated inputs");
                main.act("releaseMore");expect(contains(main.body,"Упрощённая установка"),"advanced options");
                main.onBackPressed();main.onBackPressed();main.onBackPressed();
                put("equalizer","0");main.act("equalizer");
                ViewGroup graph=main.body.findViewWithTag("eq-plot");
                expect(graph!=null&&graph.getChildCount()==10&&!graph.getChildAt(4).isEnabled(),"inactive bands");
                main.act("toggle:equalizer");ToneControls.select(main,1);
            });
            curveEditor();
            shot("equalizer");
            ui(()->main.act("eqPick"));
            await("eq-menu",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
            shot("presets");
            ui(()->described(main.options.getWindow().getDecorView(),"Закрыть без изменений").performClick());
            await("eq-cancel",()->main.options==null&&ToneControls.preset()==6);
            ui(()->{
                ToneControls.select(main,1);put("equalizer","0");main.switchTab("home");
                String base="content://app.local.yandexmusicbld.qa/";
                Track t=new Track(base+"1","Это очень длинное название в два десятка слов и ещё один куплет","Исполнитель, второй исполнитель и друзья",base+"1","","FLAC · 44,1 кГц",150000);
                queue.clear();queue.add(t);index=0;main.act("player");
            });
            shot("player-long");visibleTransport(false);
            recreate(observer,"landscape",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            ui(()->expect(main.page.equals("player")&&current()!=null,"rotation restores player"));
            shot("player-landscape");visibleTransport(true);
            ui(()->{main.onBackPressed();main.act("settings");});
            shot("settings-landscape");
            recreate(observer,"portrait",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            ui(()->expect(main.page.equals("settings"),"return to portrait"));
        }finally{Fixtures.holdLogin=false;app.unregisterActivityLifecycleCallbacks(observer);}
    }
    private void likesScreen(){
        shot("cloud-likes");
        ui(()->{
            expect(!contains(main.body,"Все лайки")&&!contains(main.body,"Скачанные"),"no split tabs");
            expect(main.visible.stream().allMatch(t->likes.contains(t.id)),"only liked tracks");
        });
        note("one-likes-list");
    }
    private void searchResults(){
        ui(()->{main.switchTab("home");put("tabs","");main.act("search");});
        await("explore-search",()->contains(main.root,"Сейчас слушают"));
        await("trending-query",()->{
            View suggestions=main.list==null?null:main.list.findViewWithTag("search-suggestions");
            return suggestions!=null&&suggestions.isShown()&&contains(suggestions,"Море волн");
        });
        ui(()->{
            expect(described(main.root,"Тренды")!=null,"search tabs");
            described(main.root,"Тренды").performClick();
        });
        await("inline-tab",()->main.page.equals("search")&&described(main.root,"Тренды. Выбрано")!=null&&contains(main.root,"Сейчас слушают"));
        ui(()->{
            described(main.root,"Музыка").performClick();
            main.search.setText("Зеркала");
        });
        await("track-search",()->main.matches.size()==2&&main.searchPanel.pages==2);
        ui(()->{
            expect(main.searchPanel.sections.contains("Выпуски")&&main.searchPanel.sections.contains("Плейлисты")
                &&main.searchPanel.sections.contains("Чистый свет"),"combined search");
            expect(described(main.root,"Очистить поиск")!=null,"search clear action");
            main.hideKeyboard();
        });
        await("first-result-in-view",()->{
            android.widget.ListView list=main.list;
            if(list==null||list.isLayoutRequested()||main.visible.isEmpty())return false;
            int first=list.getHeaderViewsCount()-list.getFirstVisiblePosition();
            View row=list.getChildAt(first);
            Rect clip=new Rect();
            return row!=null&&row.getHeight()>0&&row.getGlobalVisibleRect(clip)
                &&clip.height()>=row.getHeight()-1&&row.getTop()<=Art.dp(56);
        });
        shot("cloud-search");
        ui(()->{
            View intro=main.list.findViewWithTag("search-suggestions");
            expect(intro==null||!intro.isShown(),"suggestions scrolled off results");
            main.searchPanel.request(1);
        });
        await("more-search",()->main.matches.size()==4&&main.searchPanel.next==2);
        int count=Collections.frequency(Fixtures.events,"/search");
        ui(()->{main.search.setText("https://music.yandex.ru/artist/91");main.searchRequest.run();});
        expect(Collections.frequency(Fixtures.events,"/search")==count,"never send link to search");
        note("link-not-searched");
        ui(()->{
            described(main.root,"Очистить поиск").performClick();
            expect(main.query.isEmpty()&&main.searchPanel.sections.isEmpty(),"clear all search sections");
            main.hideKeyboard();
            expect(!main.search.hasFocus()&&!main.search.isCursorVisible(),"no cursor after search closes");
        });
        ui(()->main.onBackPressed());
    }
    private void accountRegression()throws Exception{
        await("avatar-from-account-about",()->get("profileIcon").equals("42/offline-avatar"));
        String oldCovers=get("covers"),oldEco=get("eco"),oldSaveArt=get("saveArt");
        AtomicReference<android.widget.FrameLayout> badge=new AtomicReference<>();
        ui(()->{
            put("covers","0");put("eco","1");put("saveArt","0");
            android.widget.FrameLayout content=main.findViewById(android.R.id.content);
            badge.set(main.layer(content,new android.widget.FrameLayout(main),48,48,0,0,0));
            Profile.avatar(main,badge.get(),32);
        });
        await("avatar-with-covers-disabled",()->badge.get().getChildCount()==1&&
            badge.get().getChildAt(0).getVisibility()==View.VISIBLE&&painted((CoverView)badge.get().getChildAt(0),240));
        ui(()->{
            View portrait=badge.get().getChildAt(0);
            expect(portrait.getClipToOutline()&&portrait.getBackground() instanceof android.graphics.drawable.GradientDrawable
                &&((android.graphics.drawable.GradientDrawable)portrait.getBackground()).getCornerRadius()>=portrait.getWidth()/2f,
                "avatar must retain circular crop");
            ((ViewGroup)badge.get().getParent()).removeView(badge.get());
            put("covers",oldCovers);put("eco",oldEco);put("saveArt",oldSaveArt);
        });
        // Exercise the real Java -> JNI -> Blood path around the 32 KiB boundary.
        // Payload lengths, not account values, are taken from the bug report.
        StringBuilder body=new StringBuilder("{\"result\":{\"library\":{\"tracks\":[");
        for(int i=0;i<409;i++){
            if(i!=0)body.append(',');
            body.append("{\"id\":\"").append(i==107?"i-unavailable":i==207?"1234:56":Integer.toString(10000000+i))
                .append("\",\"albumId\":\"12345678\",\"timestamp\":\"2026-01-30T12:23:46+00:00\"}");
        }
        body.append("]}}}");
        expect(body.length()<32895,"response size");
        while(body.length()<32895)body.append(' ');
        for(int len:new int[]{32895,32896}){
            Likes.Snapshot ref=Likes.references(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            expect(ref.order.size()==408&&ref.skipped==1&&ref.order.contains("1234")&&ref.order.contains("10000408"),"partial snapshot");
            String[] groups=call("likesBatches","order",String.join(",",ref.order),"known","").split("\n");
            expect(groups.length==5&&groups[4].split(",").length==8,"like batches");
            for(String ids:groups)expect(call("request","kind","tracks","id",ids).startsWith("POST\t/tracks\ttrack-ids\t"),"tracks plan");
            note("references-"+len);body.append(' ');
        }
        String before=String.join(",",likes);
        expect(before.equals("4,1,6,3,5,2"),"initial likes order");
        String opaque=Fixtures.opaque;
        expect(Store.trackKey(opaque)&&!Store.numeric(opaque)&&!Store.trackKey("i-file")&&
            !Store.trackKey("bad/../path123456789"),"track-only key grammar");
        List<Track> privateSong=Likes.resolve(opaque),survivor=Likes.resolve("2,"+opaque);
        expect(privateSong.size()==1&&privateSong.get(0).id.equals(opaque),"opaque track model");
        expect(survivor.size()==1&&survivor.get(0).id.equals("2"),"mixed batch fallback");
        note("private-track-reference");
        // Change both tables before the worker can post the result on the
        // main looper. No extra network fetch or real account is involved.
        String path="/users/"+Fixtures.user+"/likes/tracks";
        int fetches=Collections.frequency(Fixtures.events,path);
        String document="content://fixture/a,\"b%20c";
        Track file=Track.document(document,"Документ","Тест","FLAC",1905,3176);
        ui(()->{
            main.syncLikes();
            expect(Likes.updating(),"likes request in flight");
            library.add(file);library.add(privateSong.get(0));
            likes.remove("1");likes.add(opaque);likes.add(document);persistLikes();
        });
        await("likes-merged-on-change",()->!Likes.updating());
        String saved=opaque+",4,6,3,5,2";
        expect(Collections.frequency(Fixtures.events,path)==fetches+1,"unexpected likes refetch");
        expect(String.join(",",likes).equals(document+","+saved)&&library.lookup(document)==file
            &&library.lookup(opaque)==privateSong.get(0),"new local and remote choices retained");
        org.json.JSONArray persisted=new org.json.JSONArray(UserLibrary.favorites().getString("likedOrder",""));
        expect(persisted.length()==7&&document.equals(persisted.getString(0))
            &&UserLibrary.favorites().getString(Store.userKey("savedLikes"),"").equals(saved)
            &&!prefs.contains(Store.userKey("savedLikes")),"account order, preferences split or URI escaping");
        Track duplicate=file.atRank(3);
        expect(duplicate!=file&&duplicate.sameSong(file)&&duplicate.localBytes==3176&&duplicate.queueRank==3,
            "independent queue rank keeps local size");
        ui(()->{
            library.remove(file);library.remove(privateSong.get(0));
            likes.clear();Collections.addAll(likes,before.split(","));persistLikes();
        });
        note("likes-sync-retains-late-actions-and-device-files");
        Fixtures.customLikes="{\"result\":{\"library\":{\"tracks\":[{\"id\":\"1:33\"},{\"track\":{\"id\":4}},null,{\"id\":\"i-file\"},2]}}}";
        int requests=Collections.frequency(Fixtures.events,"/tracks");
        ui(main::syncLikes);
        await("likes-keep-cache",()->!Likes.updating()&&String.join(",",likes).equals("1,4,2,6,3,5"));
        expect(Collections.frequency(Fixtures.events,"/tracks")==requests,"cached models reused");
        Fixtures.customLikes="{\"result\":{\"library\":{\"tracks\":[{}]}}}";
        ui(main::syncLikes);
        await("likes-invalid-keeps-cache",()->!Likes.updating()&&likes.size()==6&&library.lookup("3")!=null);
        Fixtures.customLikes="";
        ui(main::syncLikes);
        await("likes-retry-complete",()->!Likes.updating()&&before.equals(String.join(",",likes)));
        DeviceReply.validate(new org.json.JSONObject("{\"devices\":[],\"error\":{}}"),DeviceReply.STATE);
        DeviceReply.validate(new org.json.JSONObject("{\"player_state\":{},\"error\":{\"code\":\"OK\",\"message\":\"\"}}"),DeviceReply.STATE);
        DeviceReply.validate(new org.json.JSONObject("{\"devices\":[],\"error\":false}"),DeviceReply.STATE);
        for(String bad:new String[]{"{\"error\":{}}","{\"devices\":[],\"error\":{\"code\":7}}","{\"devices\":[],\"error\":{\"message\":\"x\"}}","{\"error\":\"x\"}","{}"}){
            try{DeviceReply.validate(new org.json.JSONObject(bad),DeviceReply.STATE);throw new AssertionError("expected rejection");}
            catch(DeviceReply.Refusal ok){expect(ok.code!=0,"non-success status");}
        }
        try{DeviceReply.validate(new org.json.JSONObject("{\"error\":{}}"),DeviceReply.COMMAND);throw new AssertionError("ambiguous response");}
        catch(DeviceReply.Refusal ok){}
        note("device-reply-contract");
        String handset="0123456789abcdef0123456789abcdef";
        String hello=call("device","action","hello","observer",1,"own",handset,"version",Updates.name());
        org.json.JSONObject state=new org.json.JSONObject(hello).getJSONObject("update_full_state");
        org.json.JSONObject device=state.getJSONObject("device");
        expect(!state.getBoolean("is_currently_active")&&device.getBoolean("is_shadow")&&device.getJSONObject("info").getString("device_id").equals(handset),"passive session identity");
        expect(!device.getJSONObject("capabilities").getBoolean("can_be_remote_controller")&&device.getJSONObject("volume_info").getDouble("volume")==0,"read-only session");
        note("device-read-only");
    }
    // Real Android views, isolated account, duplicate song, no audio output required.
    private void devicesCheck(){
        String body="{\"active_device_id_optional\":\"desktop-1\",\"devices\":["+
            "{\"info\":{\"device_id\":\"desktop-1\",\"title\":\"Студия\",\"type\":\"WEB_DESKTOP\"}},"+
            "{\"info\":{\"device_id\":\"head-unit\",\"title\":\"Магнитола\",\"type\":\"ANDROID\"}},"+
            "{\"is_offline\":true,\"info\":{\"device_id\":\"hidden\",\"title\":\"Недоступно\"}}]}";
        RsDevices[] panel=new RsDevices[1];
        ui(()->{
            main.devices=new Devices(main);
            Devices.State state=main.devices.parse(body);
            expect(state.remote()&&state.options.size()==2,"reachable devices");
            panel[0]=new RsDevices(main,main.devices);
            panel[0].show(false);panel[0].ready(state);
        });
        String local="Этот телефон. Перенести воспроизведение",pc="Студия. Компьютер";
        await("passive-device-selector",()->main.options!=null&&main.options.isShowing()&&
            described(main.options.getWindow().getDecorView(),local)!=null&&
            described(main.options.getWindow().getDecorView(),pc).isSelected()&&
            !main.options.getWindow().getDecorView().isLayoutRequested());
        shot("focus-devices");
        ui(()->{
            View popup=main.options.getWindow().getDecorView();
            expect(!described(popup,local).isSelected()&&!contains(popup,"Недоступно"),"wrong device");
            panel[0].ready(null);
            expect(contains(popup,"Не удалось получить список устройств. Повторить"),"retry not offered");
            panel[0].ready(new Devices.State());
            View phone=described(popup,"Этот телефон. Текущее устройство");
            expect(phone.isSelected(),"local selection");
            if(Build.VERSION.SDK_INT<28){
                expect(Devices.route(null)&&!Devices.override(),"system audio routing on Android 8");
                expect(phone.performClick(),"explain system output on Android 8");
                note("oreo-system-audio");
            }else main.options.dismiss();
            panel[0].ready(main.devices.parse(body));
        });
        await("device-dismiss",()->main.options==null);
        note("device-stale-reply");
    }
    private void pullPlayer(int peak,int release,boolean cancel){
        ui(()->{
            int[] p=new int[2];main.header.getLocationInWindow(p);
            float x=p[0]+main.header.getWidth()/2f,y=p[1]+main.header.getHeight()/2f;
            long time=SystemClock.uptimeMillis();
            int[] travel={0,peak,release};
            for(int i=0;i<3;i++){
                int kind=i==0?MotionEvent.ACTION_DOWN:i==1?MotionEvent.ACTION_MOVE:
                    cancel?MotionEvent.ACTION_CANCEL:MotionEvent.ACTION_UP;
                MotionEvent e=MotionEvent.obtain(time,time+i*40,kind,x,y+Art.dp(travel[i]),0);
                try{main.dispatchTouchEvent(e);}finally{e.recycle();}
            }
        });
    }
    private void focusCheck(){
        ui(()->{
            put("theme","dark");put("amoled","0");put("offline","0");put("family","0");
            put("resume","1");put("elapsed","14000");put("plainLyrics","0");put("motion","0");
            put("origin","queue\t\t\tСейчас играет");
            Track song=library.lookup("2");
            queue.clear();queue.add(song);queue.add(library.lookup("3"));queue.add(song);index=0;
            main.switchTab("home");
            main.menu(song);
        });
        await("focus-list-options",()->main.options!=null&&main.options.isShowing()&&
            described(main.options.getWindow().getDecorView(),"Слушать следующим")!=null&&
            described(main.options.getWindow().getDecorView(),"Скачать")!=null&&
            described(main.options.getWindow().getDecorView(),"Трейлер альбома")==null);
        ui(()->main.options.dismiss());
        await("focus-list-closed",()->main.options==null);
        ui(()->main.act("player"));
        await("focus-player",()->main.page.equals("player")&&described(main.header,"Очередь")!=null);
        await("player-layout",()->main.header.getWidth()>0&&main.root.getTranslationY()==0);
        ui(()->expect(described(main.header,"Качество звука · О треке")!=null&&
            !contains(main.header,"Определяем…"),"a paused selection cannot stay busy"));
        pullPlayer(146,24,false);
        await("player-pull-reversed",()->main.page.equals("player")&&main.root.getTranslationY()==0);
        pullPlayer(155,155,true);
        await("player-pull-cancelled",()->main.page.equals("player")&&main.root.getTranslationY()==0);
        pullPlayer(97,97,false);
        await("player-pull-short",()->main.page.equals("player")&&main.root.getTranslationY()==0);
        pullPlayer(145,145,false);
        await("player-pull-close",()->main.page.equals("home")&&index==0);
        ui(()->main.switchTab("likes"));
        await("list-before-pull",()->main.list!=null&&main.list.getChildCount()>1);
        ui(()->main.act("player"));
        await("list-player-layout",()->main.header.getWidth()>0&&main.root.getTranslationY()==0);
        pullPlayer(155,155,false);
        await("player-pull-to-list",()->main.page.equals("likes")&&main.list!=null&&main.list.getChildCount()>1&&index==0);
        ui(()->{main.switchTab("home");main.act("player");});
        await("player-reopen",()->main.page.equals("player")&&main.root.getTranslationY()==0);
        devicesCheck();
        ui(()->described(main.header,"Очередь").performClick());
        await("focus-queued",()->main.immersiveQueue()&&main.visible.size()==2&&
            described(main.header,"Свернуть очередь")!=null&&contains(main.body,"Сейчас играет"));
        shot("focus-queue");
        ui(()->{
            expect(contains(main.header,"Очередь")&&described(main.header,"Открыть источник")==null,
                "queue links to itself");
            expect(main.visible.get(0)==queue.get(1)&&main.visible.get(1)==current()&&index==0,"queue duplicate identity");
            expect(main.visible.get(0)!=current(),"now playing is before the upcoming window");
            main.onBackPressed();
        });
        await("focus-back",()->main.page.equals("player")&&described(main.body,"Текст песни")!=null);
        ui(()->described(main.body,"Текст песни").performClick());
        await("focus-words",()->main.words.onCover()&&contains(main.body,"Глава 2")&&
            described(main.body,"Развернуть текст песни")!=null);
        ui(()->{
            RsDeck deck=main.deck;View seek=main.seek;
            View lyrics=described(main.body,"Показать обложку");
            expect(lyrics.performClick()&&main.albumArt!=null,"toggle to cover");
            View cover=main.albumArt;
            for(int i=0;i<3;i++){
                expect(lyrics.performClick()&&main.words.onCover(),"toggle to lyrics");
                expect(lyrics.performClick()&&!main.words.onCover()&&main.albumArt==cover,"cover rebound");
            }
            expect(lyrics.performClick()&&main.words.onCover(),"last lyrics selection");
            expect(deck==main.deck&&main.seek==seek&&cover.isAttachedToWindow(),"player rebuilt for text");
            Playback.seek(4200);main.words.sync();
        });
        await("inline-returned-line",()->contains(main.body,"Глава 1")&&contains(main.body,"Глава 2")
            &&!main.root.isLayoutRequested());
        AtomicReference<View> incoming=new AtomicReference<>();
        ui(()->{
            incoming.set(find(main.body,"Глава 2"));
            Playback.seek(14000);main.words.sync();
        });
        await("inline-roll",()->!contains(main.body,"Глава 1")&&contains(main.body,"Глава 2")
            &&!main.root.isLayoutRequested());
        ui(()->{
            if(RsStrip.effects())expect(find(main.body,"Глава 2")==incoming.get(),"rebuilt wrapped lyric");
            expect(Playback.self==null&&!Playback.playing(),"lyrics unexpectedly started audio");
        });
        shot("focus-inline");
        ui(()->described(main.body,"Развернуть текст песни").performClick());
        await("focus-expand",()->main.lyricsPanel!=null&&main.lyricsPanel.isShowing()&&
            main.lyricsPanel.getWindow().getDecorView().getWidth()>1&&
            contains(main.lyricsPanel.getWindow().getDecorView(),"Глава 2"));
        shot("focus-full");
        ui(()->{
            View dialog=main.lyricsPanel.getWindow().getDecorView();
            View quality=described(dialog,"Качество звука · ");
            expect(quality!=null&&quality.performClick()&&main.capsule!=null&&
                main.capsule.getRootView()==dialog,"missing in-dialog signal");
            main.capsule.dismiss(false);
        });
        Application app=main.getApplication();Observer observer=new Observer();
        app.registerActivityLifecycleCallbacks(observer);
        try{
            recreate(observer,"focus-landscape",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await("focus-reopen",()->main.lyricsPanel!=null&&main.lyricsPanel.isShowing()&&main.words.onCover());
            ui(()->main.lyricsPanel.dismiss());
            await("focus-wide-inline",()->main.lyricsPanel==null&&main.words.onCover()&&contains(main.body,"Глава 2"));
            recreate(observer,"focus-portrait",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        }finally{app.unregisterActivityLifecycleCallbacks(observer);}
        await("focus-collapse",()->main.lyricsPanel==null&&main.words.onCover()&&described(main.body,"Показать обложку")!=null);
        ui(()->described(main.body,"Показать обложку").performClick());
        await("focus-cover",()->main.albumArt!=null&&!main.words.onCover()&&!main.root.isLayoutRequested());
        ui(()->main.scroll.scrollTo(0,99999));
        await("focus-more",()->contains(main.body,"Похожие треки")&&
                described(main.body,"Исполнитель · Контуры")!=null&&described(main.body,"Добавить в Ночь")!=null);
        ui(()->main.scroll.scrollTo(0,99999));
        await("focus-sticky",()->described(main.root,"Вернуться к плееру.")!=null);
        shot("focus-related");
        ui(()->{
            View panel=(View)described(main.root,"Вернуться к плееру.").getParent();
            expect(panel.getWidth()>Art.dp(96)&&panel.getHeight()>Art.dp(55),"floating panel not measured");
            long now=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                MotionEvent touch=MotionEvent.obtain(now,now+action*24,action,panel.getWidth()-Art.dp(32),panel.getHeight()-Art.dp(4),0);
                try{expect(panel.dispatchTouchEvent(touch),"tap passed through the floating mini-player");}
                finally{touch.recycle();}
            }
        });
        ui(()->described(main.root,"Вернуться к плееру.").performClick());
        await("focus-top",()->main.scroll.getScrollY()==0);
        AtomicInteger confirmed=new AtomicInteger();
        ui(()->{
            main.options=new RsPrompt(main).setTitle("Добавить в плейлист")
                .setMessage("Море волн  ·  Контуры")
                .setPositiveButton("Добавить",(dialog,id)->confirmed.incrementAndGet())
                .setNegativeButton("Отмена",null).show();
        });
        await("focus-dialog",()->main.options.isShowing()&&main.options.findViewById(android.R.id.button1)!=null&&
            main.options.findViewById(android.R.id.button1).getWidth()>1);
        shot("focus-prompt");
        ui(()->main.options.findViewById(android.R.id.button1).performClick());
        await("focus-confirm",()->!main.options.isShowing()&&confirmed.get()==1);
        ui(()->{
            main.options=null;
            Dialog other=new RsPrompt(main).setTitle("Удалить загрузку?")
                .setPositiveButton("Удалить",(dialog,id)->confirmed.incrementAndGet())
                .setNegativeButton("Отмена",null).show();
            other.cancel();
        });
        expect(confirmed.get()==1,"cancellation cannot confirm");
        note("focus-cancel");
        spokenChecks();
    }
    private void spokenChecks(){
        java.time.LocalDate date=java.time.LocalDate.of(2026,1,1);
        java.time.ZoneId zone=java.time.ZoneId.of("Europe/Moscow");
        expect(Track.episodeDay("2025-12-31T23:10:22Z",date,zone).equals("Сегодня"),"timezone on episode date");
        expect(Track.episodeDay("2025-12-31",date,zone).equals("Вчера"),"yesterday across years");
        expect(Track.episodeDay("2025-01-40",date,zone).isEmpty(),"invalid episode date");
        ui(()->main.browse.listing("album","209","","Подкаст"));
        await("podcast-tracks",()->main.entityHero!=null&&main.list!=null&&described(main.body,"2 выпуска")!=null);
        ui(()->{
            expect(main.visible.size()==2&&main.visible.get(0).episodeDate().contains("2023"),"podcast published");
            expect(main.visible.get(1).episodeDate().isEmpty(),"malformed podcast date");
            described(main.body,"О подкасте").performClick();
        });
        await("podcast-credits",()->main.list==null&&main.browse.record.showAbout&&contains(main.body,main.browse.record.about())&&main.browse.record.about().contains("Издатели: Студия, Орбита"));
        ui(()->{
            String text=main.browse.record.about();
            expect(text.contains("Космос и его звуки.")&&text.contains("18+")&&!text.contains("<b>"),"podcast text");
            expect(main.body.findViewWithTag("series-about").isSelected(),"spoken tab selection");
            described(main.body,"2 выпуска").performClick();
        });
        await("podcast-return",()->main.list!=null&&main.visible.size()==2&&!main.browse.record.showAbout);
    }
    private void deviceCheck(){
        // Same titles are not proof that two files have the same recording.
        // external and external_primary aliases reference a single physical file.
        ui(()->{
            put("theme","dark");put("amoled","0");put("motion","0");
            put("offline","1");put("sort.saved","0");
            String prefix="content://media/external/audio/media/";
            Track a=Track.document(prefix+"72","Лёд","ATLAS","FLAC",94000,3*1048576);
            Track b=Track.document(prefix+"73","Ночная дорога","Белая ночь","AAC",113000,4*1048576);
            Track c=Track.document(prefix+"74","Лёд","ATLAS","FLAC",137000,5*1048576);
            Track alias=Track.document(prefix.replace("external","external_primary")+"72","Лёд","ATLAS","FLAC",94000,3*1048576);
            expect(new Track(c.json()).localBytes==5*1048576,"size stored");
            ArrayList<Track> data=new ArrayList<>(Arrays.asList(b,c,a,alias));
            Offline.Totals total=Offline.deviceRows(data);
            expect(data.size()==3&&total.bytes==12*1048576L&&total.copies==0,"distinct files and aliases");
            library.clear();library.addAll(data);
            main.go("downloads");
        });
        String hint="Поиск по скачанным";
        await("device-input",()->main.list!=null&&described(main.body,hint)!=null&&main.visible.size()==3);
        ui(()->{
            expect(main.visible.get(0).artist.equals("ATLAS")&&main.visible.get(2).artist.equals("Белая ночь"),"device sort");
            expect(main.list.getHeaderViewsCount()==0,"saved controls stay mounted");
        });
        shot("device-all");
        AtomicReference<android.widget.EditText> input=new AtomicReference<>();
        ui(()->{
            android.widget.EditText field=(android.widget.EditText)described(main.body,hint);
            input.set(field);field.requestFocus();field.setText("лЕд");field.setSelection(2);
            main.changed();
            expect(main.visible.size()==2&&main.visible.get(1).artist.equals("ATLAS"),"ё and е filter");
            expect(described(main.body,hint)==field&&field.getSelectionStart()==2,"retain text and selection");
            field.setText("Несуществующее");
        });
        await("device-empty",()->main.visible.isEmpty()&&contains(main.list,"Ничего не найдено"));
        ui(()->expect(includes(main.body,"Найдено 0")&&includes(main.body,"Всего 3 трека · 12 МБ"),
            "zero search results must not claim all storage"));
        shot("device-zero");
        ui(()->{
            described(main.body,"Очистить поиск").performClick();
            expect(main.visible.size()==3&&input.get().length()==0,"clear");
            input.get().setText("ночь дорога");main.rsSaved.hide();
        });
        await("device-combined",()->main.visible.size()==1&&main.visible.get(0).artist.equals("Белая ночь"));
        ui(()->expect(includes(main.body,"Найдено 1")&&includes(main.body,"Всего 3 трека · 12 МБ"),
            "filtered count and device size must be distinct"));
        shot("device-result");
        Application app=main.getApplication();Observer observer=new Observer();
        app.registerActivityLifecycleCallbacks(observer);
        try{
            recreate(observer,"device-landscape",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await("device-wide",()->main.rsSaved.enabled()&&main.visible.size()==1&&described(main.body,hint)!=null&&
                "ночь дорога".equals(((android.widget.EditText)described(main.body,hint)).getText().toString()));
            shot("device-wide");
            ui(()->described(main.body,"Очистить поиск").performClick());
            recreate(observer,"device-portrait",()->main.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
            await("device-clear-portrait",()->main.visible.size()==3&&main.list!=null);
        }finally{app.unregisterActivityLifecycleCallbacks(observer);}
        ui(()->{
            library.clear();main.changed();
            expect(main.visible.isEmpty()&&described(main.body,hint)!=null,"empty library keeps scan and search");
        });
        note("device-empty-library");
    }
    private boolean playerBinding,preferenceBinding,preferencesIo,waveTiles,upgradeCheck;
    private void verifyUpgrade()throws Exception{
        expect((main.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_TEST_ONLY)!=0&&
            main.checkSelfPermission("android.permission.INTERNET")!=0,"synthetic emulator only");
        expect(Net.signed()&&Fixtures.user.equals(Net.uid())&&Net.access().equals("local-qa-session")&&
            !get("access").contains("local-qa-session"),"fixture session not restored");
        SharedPreferences expected=main.getSharedPreferences("qa-upgrade",0);
        String order=expected.getString("order","");
        expect(!order.isEmpty()&&order.equals(UserLibrary.favorites().getString("likedOrder",""))&&
            order.equals(new UserLibrary.Favorites(likes).json)&&likes.size()==6,"favorite order");
        expect(!prefs.contains("likedOrder")&&!prefs.contains("releaseRows")&&
            "[]".equals(main.getSharedPreferences("bld-releases",0).getString("releaseRows","")),"large preferences not separated");
        ui(()->{
            expect(library.size()==6&&index==1&&queue.size()==3&&current()!=null&&"1".equals(current().id)&&
                "3".equals(queue.get(0).id)&&"2".equals(queue.get(2).id),"queue and library · library="+library.size()+" queue="+queue.size()+" index="+index+" saved="+number("index",-1)+" position="+Playback.elapsed());
            expect(on("resume")&&on("offline")&&Playback.elapsed()==17345,"resume checkpoint");
        });
        expect(main.deleteSharedPreferences("qa-upgrade"),"fixture cleanup");
        note("upgrade-ok-keystore-order-six-likes-queue-index-offline-17345ms");
    }
    private void preferenceFiles(){
        // Real Android SharedPreferences and XML, isolated fixture names.
        // Compare file lengths, not physical flash writes or battery cost.
        Context c=main.getApplicationContext();
        SharedPreferences initial=c.getSharedPreferences("qa-clock",0);
        SharedPreferences favorites=c.getSharedPreferences("qa-likes",0);
        SharedPreferences history=c.getSharedPreferences("qa-feed",0);
        File xml=new File(c.getApplicationInfo().dataDir,"shared_prefs/qa-clock.xml");
        try{
            expect(favorites.edit().clear().commit()&&history.edit().clear().commit(),"sandbox cleanup");
            List<String> ids=new ArrayList<>(12000);
            for(int i=0;i<12000;i++)ids.add(Integer.toString(1100000000+i));
            UserLibrary.Favorites records=new UserLibrary.Favorites(ids);
            expect(initial.edit().clear().putString("elapsed","30000").putString("index","12")
                .putString("uid","31").putString("likedOrder",records.json)
                .putString("savedLikes.31",records.remote).putString("savedLikes.59","33,34")
                .putString("access","private").putString("releaseRows","[]").commit(),"seed preferences");
            long old=xml.length();
            expect(old>200000,"missing original XML");
            expect(LargePreferences.split(initial,favorites,true,"31")==favorites,"favorite copy");
            expect(LargePreferences.split(initial,history,false,"")==history,"release copy");
            expect("30000".equals(initial.getString("elapsed",""))&&"12".equals(initial.getString("index","")),"lost playback");
            expect(initial.edit().putString("elapsed","45000").commit(),"new position");
            long next=xml.length();
            expect(next>0&&next<1000&&"45000".equals(initial.getString("elapsed","")),"unexpected small XML");
            expect(records.json.equals(favorites.getString("likedOrder",""))&&records.remote.equals(favorites.getString("savedLikes.31",""))
                &&"33,34".equals(favorites.getString("savedLikes.59","")),"lost ordering");
            expect(LargePreferences.belongs(favorites,"31")&&!LargePreferences.belongs(favorites,"59")&&
                "[]".equals(history.getString("releaseRows",""))&&!favorites.contains("access")&&!history.contains("access"),"owner or feed");
            note("preferences-fixture-12000 old-xml="+old+" new-xml="+next);
        }finally{
            c.deleteSharedPreferences("qa-clock");c.deleteSharedPreferences("qa-likes");c.deleteSharedPreferences("qa-feed");
        }
    }
    private void preferenceSteps(){
        ui(()->{
            put("theme","dark");put("amoled","0");put("quality","normal");
            main.switchTab("likes");main.go("profile");
        });
        String row="jump:soundPrefs";
        await("profile-rows",()->main.body.findViewWithTag(row)!=null&&main.root.isLaidOut()&&!main.root.isLayoutRequested());
        AtomicReference<View> category=new AtomicReference<>();
        Set<View> before=Collections.newSetFromMap(new IdentityHashMap<>());
        ui(()->{
            expect(contains(main.body,"Оптимальное"),"initial quality");
            category.set(main.body.findViewWithTag(row));collectViews(main.body,before);
            category.get().performClick();
        });
        await("retire-categories",()->main.page.equals("soundPrefs")&&main.idleCategories!=null&&!category.get().isAttachedToWindow());
        ui(main::onBackPressed);
        await("reused-settings",()->main.page.equals("profile")&&main.root.isLaidOut()&&!main.root.isLayoutRequested());
        ui(()->{
            expect(category.get()==main.body.findViewWithTag(row)&&category.get().isAttachedToWindow(),"category not reused");
            Set<View> next=Collections.newSetFromMap(new IdentityHashMap<>());
            collectViews(main.body,next);int total=next.size();next.retainAll(before);
            note("profile-views="+total+" retained="+next.size());
            expect(main.prefPanel.syncTransfers(),"detached transfer summary");
        });
        shot("profile-return");
        ui(()->category.get().performClick());
        await("reused-action",()->main.page.equals("soundPrefs")&&main.idleCategories!=null);
        ui(()->{put("quality","low");main.onBackPressed();});
        await("quality-updated",()->main.page.equals("profile")&&contains(main.body,"Экономичное")&&!contains(main.body,"Оптимальное"));
        ui(()->{
            expect(category.get()!=main.body.findViewWithTag(row),"stale quality category");
            category.set(main.body.findViewWithTag(row));main.go("appearance");
        });
        await("category-before-light",()->main.page.equals("appearance")&&main.idleCategories!=null);
        ui(()->{put("theme","light");main.onBackPressed();});
        await("new-palette",()->main.page.equals("profile")&&Art.light&&main.root.isLaidOut()&&!main.root.isLayoutRequested());
        ui(()->{
            expect(category.get()!=main.body.findViewWithTag(row),"stale theme");
            category.set(main.body.findViewWithTag(row));
        });
        shot("profile-light");
        ui(()->main.go("filePrefs"));
        await("category-before-trim",()->main.page.equals("filePrefs")&&main.idleCategories!=null);
        ui(()->{
            main.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW);
            expect(main.idleCategories==null,"trim retained rows");
            main.onBackPressed();
            expect(main.body.findViewWithTag(row)!=category.get(),"trim retained views");
            main.onBackPressed();
            expect(main.page.equals("likes")&&main.idleCategories==null,"stack left behind");
        });
    }
    private static void collectViews(View root,Set<View> result){
        result.add(root);
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)collectViews(group.getChildAt(i),result);
        }
    }
    // Exercise the real transport listener with no playing decoder. Isolate
    // view churn from platform audio and provider latency. Same harness may
    // be run on the 0.1.1 fixture to measure the original rebuilds.
    private void bindingSteps()throws IOException{
        Track a=new Track("5701","Альбом один","Первый","ym:5701","","FLAC",150000,"150","95");
        Track b=new Track("5702","Другая песня","Второй","ym:5702","","MP3",190000);
        String uri="content://app.local.yandexmusicbld.qa/1";
        Track local=new Track(uri,"Файл","На телефоне",uri,"","WAV",90000);
        ui(()->{
            put("covers","1");put("motion","0");put("offline","0");put("transitions","1");
            likes.add(b.id);likes.remove(a.id);
            selectQueue(Arrays.asList(a,b,local),0,false,0,call("origin","radio",0),true,false);
            main.go("player");
        });
        await("bound-player",()->main.seek!=null&&contains(main.body,a.title)&&main.root.isLaidOut()&&!main.root.isLayoutRequested());
        SystemClock.sleep(650);
        int[] stats={0,0,0};
        boolean stable=!"0.1.1".equals(Updates.name());
        for(int i=0;i<6;i++){
            int at=(i+1)%2;
            Track target=at==1?b:a;
            Set<View> prior=Collections.newSetFromMap(new IdentityHashMap<>());
            ui(()->{collectViews(main.root,prior);index=at;updateTransport();});
            await("selection-"+i,()->contains(main.body,target.title)&&main.seek!=null&&main.seek.getMax()==target.ms&&!main.root.isLayoutRequested());
            ui(()->{
                Set<View> latest=Collections.newSetFromMap(new IdentityHashMap<>());
                collectViews(main.root,latest);
                stats[0]+=latest.size();latest.removeAll(prior);stats[1]+=latest.size();
                if(prior.contains(main.seek))stats[2]++;
                expect(described(main.body,"Моя волна по треку. "+target.title)!=null,"stale station");
                expect(contains(main.body,target.artist)&&!contains(main.body,target==a?b.title:a.title),"stale info");
                expect((described(main.body,"Исполнитель · ")!=null)==(target==a),"stale artist action");
                expect(described(main.body,target==b?"Убрать из лайков":"Мне нравится")!=null,"stale like");
                expect(main.albumArt!=null&&main.albumArt.isAttachedToWindow(),"stale cover");
                if(stable)expect(prior.contains(main.header)&&prior.contains(main.scroll)&&prior.contains(main.seek),"player rebuilt");
            });
            if(i==1)shot("bind-remote");
        }
        note("player-steps=6 views="+stats[0]+" replaced="+stats[1]+" retained-rail="+stats[2]);
        if(stable){
            // A tap on A may not trigger onStartTrackingTouch until B has
            // replaced it. Deliver a real DOWN and UP across a UI update.
            ui(()->{
                put("resume","0");Playback.discardSeek();
                expect(current()==a&&main.seek.getWidth()>0&&Playback.elapsed()==0,"tap setup");
                View rail=main.seek;
                long now=SystemClock.uptimeMillis();
                float x=rail.getWidth()*.7f,y=rail.getHeight()*.5f;
                MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
                MotionEvent up=MotionEvent.obtain(now,now+80,MotionEvent.ACTION_UP,x,y,0);
                try{
                    expect(rail.dispatchTouchEvent(down),"seek press");
                    index=1;listener.refresh(UI_TRANSPORT);
                    rail.dispatchTouchEvent(up);
                    expect(current()==b&&!main.scrubbing&&Playback.elapsed()==0,"old tap moved next song");
                }finally{down.recycle();up.recycle();}
            });
            await("tap-after-step",()->contains(main.body,b.title)&&main.seek!=null&&main.seek.getMax()==b.ms&&!main.root.isLayoutRequested());
            ui(()->{
                View rail=main.seek;
                long now=SystemClock.uptimeMillis();
                float x=rail.getWidth()*.7f,y=rail.getHeight()*.5f;
                for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                    MotionEvent tap=MotionEvent.obtain(now,now+action*24,action,x,y,0);
                    try{rail.dispatchTouchEvent(tap);}finally{tap.recycle();}
                }
                expect(!main.scrubbing&&Playback.elapsed()>b.ms/2,"legitimate seek lost");
                Playback.discardSeek();
            });
        }
        ui(()->{index=2;updateTransport();});
        await("bound-local",()->contains(main.body,local.title)&&main.seek.getMax()==local.ms);
        ui(()->{
            expect(described(main.body,"Моя волна по треку.")==null,"station left in local player");
            expect(described(main.body,"Текст песни недоступен")!=null,"local lyrics");
        });
        shot("bind-local");
        ui(()->{index=0;updateTransport();});
        await("bound-remote-again",()->contains(main.body,a.title)&&described(main.body,"Моя волна по треку. "+a.title)!=null);
        if(stable){
            String privacy=get("private"),session=get("session"),station=get("station");
            try{
                ui(()->{
                    put("private","1");put("station","");put("session","first-private");
                    selectQueue(Arrays.asList(a,b),0,true,0,call("origin","radio",1),true,false);
                    main.draw();
                });
                await("private-radio-layout",()->!main.root.isLayoutRequested()&&contains(main.body,a.title));
                View header=main.header;
                ui(()->{put("session","new-private");index=1;listener.refresh(UI_TRANSPORT);});
                await("private-radio-replaced",()->!main.root.isLayoutRequested()&&contains(main.body,b.title));
                ui(()->expect(main.header!=header&&contains(main.header,NowPlaying.origin()[3]),
                        "private radio header survived a new session"));
            }finally{
                ui(()->{put("private",privacy);put("station",station);put("session",session);});
            }
        }
    }
    private void cloud()throws Exception{
        expect(main.checkSelfPermission("android.permission.INTERNET")!=0,"fixture must not have Internet access");
        expect(News.allowed("<p>Волна <b>тут</b></p>"),"news formatting");
        expect(!News.allowed("<img src='http://invalid'>")&&!News.allowed("<script>bad</script>"),"no external news actions");
        note("local-only");
        ui(()->{
            main.receive(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("http://music.yandex.ru/album/31/track/32")));
            expect(main.received.equals("tracks\t32"),"legacy track link");
            main.received="";
            main.receive(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"Музыка https://music.yandex.ru/artist/97?utm=abc"));
            expect(main.received.equals("artist\t97"),"shared artist link");
            main.received="";
            main.receive(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("http://music.yandex.ru.example.org/album/31")));
            expect(main.received.isEmpty(),"external host rejected");
        });
        note("shared-and-legacy-links");
        // This scenario switches FLAC -> BALANCE -> FLAC. The preceding
        // suite may have kept a different preference in the same QA APK.
        ui(()->{put("private","0");put("family","0");put("musicCache","1");put("preload","0");
            put("quality","lossless");put("eco","0");put("wifi","0");main.login();});
        await("test-login",()->Net.signed()&&Net.uid().equals(Fixtures.user));
        expect(!get("access").contains("local-qa-session")&&Net.access().equals("local-qa-session"),"Keystore");
        note("keystore");
        String identity=Net.deviceId();
        expect(Net.deviceHeader().contains("os=Android")&&Net.deviceHeader().contains("device_id="),"mobile profile");
        await("six-likes",()->likes.size()==6&&library.size()==6&&!Likes.updating());
        ui(()->expect(library.lookup("2")!=null&&library.deviceCount()==0,"remote lookup"));
        expect(library.lookup("3").explicit&&!library.lookup("3").title.contains("🅴"),"mapped warning");
        Track warning=library.lookup("3");
        List<Track> policy=Arrays.asList(library.lookup("1"),warning,warning,library.lookup("2"));
        expect(QueueOrder.playable(policy,1,1,false,true,false)==3&&QueueOrder.playable(policy,2,-1,false,true,false)==0,
            "skip a run of flagged tracks in both directions");
        expect(QueueOrder.playable(policy,4,1,true,true,false)==0&&QueueOrder.playable(policy,-1,-1,true,true,false)==3,
            "repeat filter wraps at the correct edge");
        expect(QueueOrder.playable(Arrays.asList(warning,warning),1,1,true,true,false)==-1&&
            QueueOrder.playable(policy,1,1,false,false,false)==1&&policy.size()==4,
            "an all-filtered queue stops and disabling the filter restores the previous order");
        note("explicit-queue-policy");
        note("indexed-library");
        if(waveTiles){WaveTiles.run(this,main,this::note);return;}
        if(preferencesIo){preferenceFiles();return;}
        if(preferenceBinding){preferenceSteps();return;}
        if(playerBinding){bindingSteps();return;}
        if(uiAudit){new UiCosts(this,main,this::note).run();return;}
        if(hardware){new HardwareFrames(this,main,this::note).run();return;}
        if(screenOffCheck){new ScreenOffChecks(this,main,this::note).run(screenOffPlayer);return;}
        if(waveControls){waveActions();queuedWavePolicy();waveQualityDuringPlay();return;}
        if(pulseCheck){if(pulseStream)streamSpectrum();else pulseAudio();return;}
        if(removeCheck){removeDownloads();return;}
        if(smartCheck){
            smartPreload();
            prefixHandoff(PrefetchNetwork.OTHER);
            prefixHandoff(PrefetchNetwork.METERED_WIFI);
            return;
        }
        if(musicCheck){publicMusic();return;}
        if(liveSaveCheck){liveSave();return;}
        if(transportCheck){if(fileHandoff)fileHandoff();else transportChecks();return;}
        if(likesReturn){new MotionChecks(this,main,this::note,this::shot).likesReturn();return;}
        if(motionCheck){new MotionChecks(this,main,this::note,this::shot).run();return;}
        if(largeSearch){largeLibrary();return;}
        if(longWave){new WaveRun(this,main).run(preloadWave);return;}
        if(measure){new PerformanceChecks(this,main,this::note).run();return;}
        if(waveCheck){waveChecks();return;}
        if(actionCheck){actionChecks();return;}
        if(catalogCheck){catalogueChecks();return;}
        if(newsCheck){newsChecks();return;}
        if(deviceCheck){deviceCheck();return;}
        if(focus){focusCheck();return;}
        if(uiCheck){checkUi();return;}
        if(parity){compareMobileRs();return;}
        if(libraryCheck){accountRegression();return;}
        if(searchOnly){
            ui(()->main.switchTab("likes"));
            likesScreen();
            searchResults();
            return;
        }
        int requests=Collections.frequency(Fixtures.events,"/tracks");
        ui(()->{main.syncLikes();main.syncLikes();});
        await("cached-likes",()->!Likes.updating());
        expect(Collections.frequency(Fixtures.events,"/tracks")==requests,"unchanged likes reuse cached metadata");
        ui(()->{Fixtures.likesError=true;main.syncLikes();});
        await("likes-rollback",()->!Likes.updating()&&likes.size()==6);
        Fixtures.likesError=false;
        note("cached-likes-unchanged");
        await("recommendation-read",()->on("lessAi"));
        ui(()->main.act("toggle:lessAi"));
        await("recommendation-write",()->!on("lessAi")&&!Profile.savingAi()&&Fixtures.events.contains("reduction-off"));
        ui(()->main.act("toggle:lessAi"));
        await("recommendation-rollback",()->!Profile.savingAi()&&!on("lessAi"));
        ui(()->{main.switchTab("likes");expect(main.visible.get(0).id.equals("4"),"order of likes");});
        likesScreen();
        ui(()->{main.listQueries.put("likes","Огни");main.draw();expect(main.visible.size()==1,"list filtering");main.act("clearFilter");expect(main.visible.size()==6,"reset filter");});
        AtomicReference<Track> toggled=new AtomicReference<>();
        ui(()->{toggled.set(main.visible.get(0));main.like(toggled.get());});
        await("unlike",()->likes.size()==5&&!likes.contains("4"));
        ui(()->main.like(toggled.get()));
        await("like",()->likes.size()==6&&likes.contains("4"));
        Net.Batch pl=Net.batch("playlist","99","");
        expect(pl.tracks.size()==3&&pl.tracks.get(0).id.equals("2")&&pl.tracks.get(2).id.equals("1"),"playlist hydration");
        expect(Net.lyrics(pl.tracks.get(0)).lineAt(16001)==1,"lyrics clock");
        String people=Net.decode("people",Net.bytes("tracks","1",""));
        expect(people.contains("artist\t101\t\tПолюс"),"performers");
        note("playlist-and-lyrics");
        QueueChecks.run();note("queue-sqlite-1000");
        Track prepared=pl.tracks.get(0);
        StreamCache.file(prepared,get("quality")).delete();
        try{
            StreamCache.open(prepared,new Net.Stream("https://audio.invalid/refuse","FLAC","0"),get("quality"));
            throw new AssertionError("cache ignored HTTP 451");
        }catch(Net.Status s){expect(s.code==451,"range access refused");}
        expect(StreamCache.open(prepared,new Net.Stream("https://audio.invalid/range-unsupported","FLAC","0"),get("quality"))==null,"range optional");
        for(String suffix:new String[]{"limited","unsupported-seek"}){
            boolean throttled=suffix.equals("limited");
            try(StreamCache blocked=StreamCache.open(prepared,new Net.Stream("https://audio.invalid/"+suffix,"FLAC","0"),get("quality"))){
                expect(blocked!=null&&blocked.getSize()>65536,"large range fixture");
                int before=Fixtures.limitedReads;
                for(int i=0;i<2;i++){
                    try{blocked.readAt(65536,new byte[1],0,1);throw new AssertionError("accepted rejected range");}
                    catch(java.io.IOException e){
                        expect(throttled?blocked.refusal()!=null&&blocked.refusal().code==429:blocked.refusal()==null,
                            "transport fallback only for unsupported range");
                    }
                }
                expect(Fixtures.limitedReads==before+1,"extractor must not repeat a rejected range");
            }
        }
        note("audio-server-refusal");
        Transfers.file(prepared).delete();
        ui(()->{Offline.refresh();queue.clear();index=-1;main.switchTab("home");put("family","1");});
        await("empty-before-prepare",()->!Offline.playable(prepared)&&!Transfers.loading);
        ui(()->{put("preload","1");FirstWave.maybe(main);FirstWave.maybe(main);});
        await("prepared-first",FirstWave::primed);
        ui(()->{
            expect(!Playback.playing()&&current()==null,"preparing never starts playback");
            expect(FirstWave.preview()!=null&&"2".equals(FirstWave.preview().id)&&!FirstWave.loading(),"wave preview mirrors prepared first track");
            main.wave("");
        });
        await("wave-filter-and-stream",()->current()!=null&&current().id.equals("2")&&Playback.playing()&&Playback.elapsed()>0);
        expect(FirstWave.preview()==null,"selection consumes wave preview");
        expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==1,"one wave request");
        expect(callsTo("/get-file-info")==1,"one source request");
        note("shared-first-request");
        Net.Batch fresh=new Net.Batch();
        Track recent=new Track("800","Ранее","","ym:800","","",0),latest=new Track("801","Сейчас","","ym:801","","",0);
        Track novel=new Track("802","Далее","","ym:802","","",0);
        fresh.tracks.addAll(Arrays.asList(latest,recent,novel,novel,latest));
        FirstWave.preferFresh(fresh,"800,801");
        expect(fresh.tracks.equals(Arrays.asList(novel,recent,latest)),"station orders unseen first and deduplicates");
        try{
            for(int status:new int[]{429,451,503}){
                Fixtures.waveError=status;
                try{
                    Net.continueWave("test-session","2,6,4","");
                    throw new AssertionError("Unexpected fallback for HTTP "+status);
                }catch(Net.Status s){expect(s.code==status,"error classification");}
            }
            expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==1,"no second station on refusal");
            Fixtures.waveError=410;
            expect(Net.continueWave("test-session","2,6,4","").tracks.size()==3,"expired session restarts");
            expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==2,"only one replacement");
            note("wave-retry-policy");
        }finally{Fixtures.waveError=0;}
        ui(()->{put("preload","0");expect(queue.size()==3,"explicit filter");main.act("player");});
        await("feedback",()->Fixtures.events.contains("radioStarted")&&Fixtures.events.contains("trackStarted"));
        ui(()->{Playback.self.pause();Playback.seek(12000);});
        await("stream-seek",()->Playback.self.ready()&&Math.abs(Playback.elapsed()-12000)<2500);
        expect(Playback.signal(current()).contains("44,1 кГц")&&Playback.signal(current()).contains("Стерео"),"stream header read");
        ui(()->{
            Track song=current();
            Deck retry=new Deck(null,song,0);
            try{
                retry.routeAttempts=1;
                String rebound=Playback.signal(song,"signalCard",retry);
                expect(rebound.contains("44,1 кГц")&&rebound.contains("Стерео")&&rebound.contains("Без потерь"),"output retry retains measured source");
                retry.routeAttempts=0;
                expect(!Playback.signal(song,"signalCard",retry).contains("Стерео"),"ordinary opens must wait for their own header");
                retry.routeAttempts=1;retry.medium="stream";retry.pendingLabel="MP3";
                String selected=Playback.signal(song,"signalCard",retry);
                expect(selected.contains("MP3")&&!selected.contains("Стерео")&&!selected.contains("Без потерь"),"new selection replaces the last observation");
                retry.pendingLabel="FLAC · 48 кГц";
                retry.pendingHeader=new AudioHeader("flac","audio/flac","FLAC",48000,2,24);
                String early=Playback.signal(song,"signalCard",retry);
                expect(early.contains("48 кГц")&&early.contains("24 бит")&&early.contains("Стерео")&&early.contains("Без потерь"),"header metrics visible before prepare");
                expect(!Playback.signal(recent,"signalCard",retry).contains("24 бит"),"header belongs to just one track");
            }finally{retry.close();}
        });
        note("stream-metadata");
        shot("cloud-player");
        ui(()->main.stopService(new Intent(main,Playback.class)));
        await("paused-measurement-kept",()->Playback.self==null&&Playback.formatFor(current()).contains("44,1 кГц")&&Playback.signal(current(),true).contains("Без потерь"));
        ui(()->main.menu(current()));
        await("track-actions",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested()&&
            described(main.options.getWindow().getDecorView(),"Слушать следующим")==null&&
            (current().albumId.isEmpty()||described(main.options.getWindow().getDecorView(),"Трейлер альбома")!=null)&&
            described(main.options.getWindow().getDecorView(),"Скачать")!=null);
        shot("track-menu");
        ui(()->main.options.dismiss());
        await("track-actions-closed",()->main.options==null);
        ui(()->{
            View quality=described(main.body,"Качество звука");
            View header=described(main.header,"Качество звука");
            expect(header!=null&&header.isClickable()&&quality instanceof Art&&quality!=header&&
                quality.performClick()&&main.fan!=null,"quality tool missing");
        });
        await("fan-open",()->main.fan!=null&&main.fan.getWidth()>0);
        ui(()->expect(main.fan.getChildAt(1).isSelected()&&"lossless".equals(get("quality")),
            "saved FLAC preference is not selected"));
        ui(()->main.onBackPressed());
        await("fan-back",()->main.fan==null&&main.page.equals("player")&&"lossless".equals(get("quality")));
        ui(()->{
            View body=main.body,quality=described(body,"Качество звука");
            expect(quality.performClick()&&main.fan!=null&&main.fan.getChildAt(2).performClick()
                &&"normal".equals(get("quality"))&&main.body==body,"fan selects without recreating player");
        });
        await("fan-choice",()->main.fan==null);
        ui(()->{
            View quality=described(main.body,"Качество звука");
            expect(quality.performClick()&&main.fan.getChildAt(1).performClick(),"restore FLAC");
        });
        await("fan-restore",()->main.fan==null&&"lossless".equals(get("quality")));
        ui(()->expect(described(main.body,"Качество звука").performLongClick(),"quality details missing"));
        await("signal-measured",()->main.signalPanel!=null&&main.signalPanel.dialog.isShowing()&&
            !signalDecor().isLayoutRequested()&&signalDecor().getWidth()>80&&includes(signalDecor(),"44,1 кГц")&&
            includes(signalDecor(),"Стерео")&&contains(signalDecor(),"Без потерь")&&contains(signalDecor(),"Из сети")&&
            contains(signalDecor(),"Качество для следующих треков")&&contains(signalDecor(),"Превосходное"));
        shot("cloud-signal");
        ui(()->{
            RsMini.Overlay dock=new RsMini.Overlay();
            RsMini.build(main,268,false,null,dock);
            expect(dock.badge!=null&&"FLAC".contentEquals(dock.badge.getText())
                &&dock.badge.getVisibility()==View.VISIBLE&&dock.target.getContentDescription().toString().contains("FLAC"),
                "narrow dock signal");
            if(Artwork.visible())expect(dock.artist==null,"narrow badge preserves artist");
            View root=main.body,choice=described(signalDecor(),"Оптимальное");
            choice.performClick();
            expect(main.body==root&&choice==described(signalDecor(),"Оптимальное"),
                "changing quality recreated player or radio row");
        });
        await("signal-choice-keeps-source",()->"normal".equals(get("quality"))&&contains(signalDecor(),"FLAC")&&
            contains(signalDecor(),"Без потерь")&&described(signalDecor(),"Оптимальное").isSelected());
        ui(()->described(signalDecor(),"Превосходное").performClick());
        await("signal-restore",()->"lossless".equals(get("quality"))&&described(signalDecor(),"Превосходное").isSelected());
        ui(()->described(signalDecor(),"Закрыть").performClick());
        await("signal-close",()->main.signalPanel==null);
        expect(!Fixtures.events.contains("/tracks/2/similar"),"no hidden recommendations");
        ui(()->{main.scroll.scrollTo(0,99999);});
        await("lazy-related",()->contains(main.root,"Похожие треки")&&contains(main.root,"Авторы и описание"));
        await("related-lists-ready",()->described(main.root,"Добавить в В дороге")!=null&&!main.root.isLayoutRequested());
        ui(()->main.scroll.scrollTo(0,99999));
        await("related-mini-visible",()->{
            View tap=described(main.root,"Вернуться к плееру.");
            if(tap==null||!tap.isShown())return false;
            for(View frame=tap;frame!=null;frame=frame.getParent() instanceof View?(View)frame.getParent():null)
                if(frame.getAlpha()<.99f)return false;
            return true;
        });
        ui(()->{
            View title=find(main.body,"Добавить в плейлист");
            expect(title!=null,"missing playlist section");
            if(main.viewport(true)>=610&&main.viewport(true)<=700){
                int[] anchor=new int[2],edge=new int[2];
                main.scroll.getLocationInWindow(edge);title.getLocationInWindow(anchor);
                expect(anchor[1]>=edge[1]+Art.dp(12),"heading behind the player toolbar");
            }
        });
        shot("cloud-details");
        expect(Collections.frequency(Fixtures.events,"/tracks/2/similar")==1,"one similar request");
        ui(()->{main.scroll.scrollTo(0,0);main.act("lyrics");});
        await("lyrics-visible",()->main.lyricsPanel!=null&&main.lyricsPanel.isShowing()&&
            contains(main.lyricsPanel.getWindow().getDecorView(),"Глава 2"));
        ui(()->{
            View line=find(main.lyricsPanel.getWindow().getDecorView(),"Глава 2");
            android.widget.ListView lyrics=(android.widget.ListView)line.getParent();
            int position=lyrics.getPositionForView(line);
            expect(position==lyrics.getHeaderViewsCount()+1,"lyric row index");
            lyrics.performItemClick(line,position,lyrics.getItemIdAtPosition(position));
        });
        await("lyrics-stage-paused-seek",()->Playback.self==null&&!Playback.playing()&&Playback.elapsed()==14000);
        ui(()->main.act("play"));
        await("lyric-to-player",()->Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>=13000);
        ui(()->Playback.self.pause());
        ui(()->main.lyricsPanel.dismiss());
        await("lyrics-closed",()->main.lyricsPanel==null);
        await("trailer-option",()->contains(main.root,"Послушать трейлер альбома"));
        ui(()->{
            View name=find(main.root,"Послушать трейлер альбома");
            View action=(View)name.getParent().getParent();
            action.performClick();action.performClick();
        });
        await("trailer-playing",()->queue.size()==2&&current()!=null&&current().id.equals("6")&&
            get("origin").startsWith("album\t202\t")&&Playback.playing());
        expect(Collections.frequency(Fixtures.events,"/albums/202/trailer")==1,"one tap, one trailer");
        ui(()->Playback.self.pause());
        await("trailer-paused",()->!Playback.playing());
        ui(()->{main.onBackPressed();main.switchTab("collection");});
        shot("cloud-collection");
        Track variant=new Track("44088","Формат","Тест","","","",41000);
        Net.Stream lower=Net.source(variant,"normal",true);
        expect(lower.rate.equals("128")&&lower.label.equals("MP3 · 128 кбит/с"),"honor MP3 192 ceiling");
        expect(Net.source(variant,"high",true).rate.equals("320"),"allow 320");
        AudioHeader mp3=new AudioHeader("mp3","audio/mpeg","MP3",44100,2,0);
        expect(Transfers.cacheMatches("normal",mp3,"MP3 · 192 кбит/с · 44,1 кГц"),"eligible cache");
        expect(!Transfers.cacheMatches("normal",mp3,"MP3 · 320 кбит/с"),"cache too big");
        expect(!Transfers.cacheMatches("normal",mp3,"MP3 · 44,1 кГц"),"cache unknown rate");
        note("quality-bounds");
        Track sample=pl.tracks.get(1);
        expect(main.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()),"fixture account");
        // Another offline suite can already have exported this exact fixture to
        // MediaStore. Removing only its private .data leaves it correctly saved.
        expect(MusicFiles.erase(Fixtures.user,sample.id),"remove previous synthetic MediaStore sample");
        ui(()->{
            Transfers.file(sample).delete();Offline.refresh();
            put("offline","1");put("downloadQuality","lossless");
        });
        await("removed-for-saving",()->!Offline.saved(sample));
        ui(()->main.downloads.request(Arrays.asList(sample,sample),false));
        await("save-choices",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        ui(()->{
            View root=main.options.getWindow().getDecorView();
            expect(contains(root,"Качество загрузок")&&contains(root,"1 трек · примерный размер"),"deduplicated");
            described(root,"Оптимальное").performClick();
            expect(described(root,"Оптимальное").isSelected()&&Transfers.left()==0,"no implicit enqueue");
            main.options.cancel();
        });
        await("save-dismiss",()->main.options==null&&Transfers.left()==0);
        ui(()->main.downloads.request(Collections.singletonList(sample),false));
        await("save-present",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        shot("save-sheet");
        ui(()->{
            View root=main.options.getWindow().getDecorView();
            expect(described(root,"Без потерь").isSelected(),"cancel restored quality");
            described(root,"В очередь").performClick();
        });
        await("save-confirmed",()->Transfers.left()==1&&main.options==null);
        put("downloadQuality","");
        ui(()->{Fixtures.network=0;put("offline","0");put("wifi","1");Transfers.order("resume");});
        await("wait-network",()->Transfers.left()==1&&Transfers.status.equals("Ждём сеть"));
        ui(()->{Fixtures.network=1;Transfers.policyChanged();});
        await("wait-wifi",()->Transfers.left()==1&&Transfers.status.equals("Ждём Wi-Fi"));
        ui(()->main.go("filePrefs"));
        await("settings-active-transfer",()->main.page.equals("filePrefs")&&described(main.root,"Приостановить скачивание")!=null&&
            described(main.root,"Отменить скачивание")!=null);
        ui(()->described(main.root,"Приостановить скачивание").performClick());
        await("download-manual-pause",()->Transfers.self==null&&Transfers.left()==1&&Transfers.status.equals("На паузе"));
        await("settings-paused-transfer",()->described(main.root,"Продолжить скачивание")!=null);
        ui(()->{
            Track more=pl.tracks.get(2);
            Transfers.enqueue(Collections.singletonList(more),"lossless","likes");
            expect(Transfers.self==null&&Transfers.left()==2&&Transfers.pending(more)&&Transfers.status.equals("На паузе"),"auto-like respects pause");
            Track second=Transfers.queueSnapshot(false).get(1);
            expect(Transfers.prioritize(second)&&Transfers.queueSnapshot(false).get(0)==second&&Transfers.paused(),"priority keeps explicit pause");
            expect(!Transfers.prioritize(second.atRank(0)),"stale priority snapshot ignored");
        });
        DownloadStore.State ordered=DownloadStore.read(Net.uid()).get(30,java.util.concurrent.TimeUnit.SECONDS);
        expect(ordered.pending.size()==2&&ordered.pending.values().iterator().next().id.equals(pl.tracks.get(2).id),"priority survives store reload");
        ui(()->{
            Track more=pl.tracks.get(2);
            expect(Transfers.remove(more,false)&&Transfers.left()==1&&Transfers.pending(sample),"cancel second item");
            described(main.root,"Продолжить скачивание").performClick();
        });
        await("download-user-resume",()->Transfers.left()==1&&Transfers.status.equals("Ждём Wi-Fi"));
        ui(()->{
            main.onBackPressed();
            put("musicCache","0");Fixtures.streamError=451;
            Fixtures.network=2;Transfers.policyChanged();
        });
        await("region-pause",()->Transfers.self==null&&Transfers.left()==1&&Transfers.errors()==0&&
            Transfers.status.contains("в этом регионе"));
        expect(Fixtures.blockedRequests.get()==1,"no format fallbacks on policy errors");
        ui(()->{put("musicCache","1");Fixtures.streamError=0;Transfers.order("resume");});
        await("saved",()->Transfers.left()==0&&Transfers.saved(sample)&&Transfers.errors()==0);
        ui(()->{put("offline","1");select(Collections.singletonList(sample),0,false);});
        await("listen-offline",()->current()==sample&&Playback.playing()&&Playback.elapsed()>0);
        ui(()->{Playback.self.pause();main.go("downloads");});
        await("offline-index",()->main.visible.stream().anyMatch(t->t.id.equals(sample.id)));
        note("offline-and-queue");
        ui(()->{put("offline","0");main.switchTab("home");});
        shot("cloud-home");
        ui(()->main.act("chart"));
        await("chart-open",()->main.page.equals("listing")&&main.visible.size()==2);
        ui(()->main.listing("artist","105","Север"));
        await("artist-open",()->main.browse.entity.equals("artist")&&main.visible.size()==3);
        await("artist-release",()->main.browse.hasArtist()&&main.browse.artist.profile.sub.contains("за месяц")
            &&main.browse.artist.blocks.stream().anyMatch(group->group.uri.equals("artistPopular")&&group.items.size()==3)
            &&described(main.root,"Новый релиз, Чистый свет")!=null);
        shot("cloud-artist");
        ui(()->main.catalog.biography());
        await("artist-biography",()->main.page.equals("browse")&&contains(main.header,"Об исполнителе")&&contains(main.body,"Группа из Перми"));
        ui(()->main.onBackPressed());
        await("artist-from-biography",()->main.page.equals("listing")&&main.browse.hasArtist()&&described(main.root,"Все треки исполнителя")!=null);
        ui(()->described(main.root,"Все треки исполнителя").performClick());
        await("artist-entire-list",()->main.browse.entity.equals("artist")&&!main.browse.hasArtist()&&main.visible.size()==3);
        ui(()->main.onBackPressed());
        await("artist-back",()->main.browse.hasArtist()&&main.visible.size()==3);
        expect(Collections.frequency(Fixtures.events,"/artists/105/info")==1,"artist metadata cached on back");
        ui(()->main.browse.browse("artistAlbums","105"));
        await("albums-open",()->main.page.equals("browse")&&main.browse.section.equals("artistAlbums"));
        ui(()->main.listing("album","205","Чистый свет"));
        await("album-open",()->main.page.equals("listing")&&main.visible.size()==2&&main.browse.hasRecord()
            &&main.browse.record.artist.equals("105")&&main.browse.record.line.equals("Сингл · 2026"));
        shot("cloud-album");
        ui(()->described(main.root,"Обложка и описание").performClick());
        await("album-cover-sheet",()->main.options!=null&&main.options.isShowing());
        ui(()->main.options.dismiss());
        await("album-cover-dismiss",()->main.options==null);
        ui(()->{
            Bundle saved=new Bundle();ScreenMemory.save(main,saved);ScreenMemory m=new ScreenMemory(main);
            main.stack.clear();main.browse.clear();main.page="home";main.tab="collection";
            ScreenMemory.restore(main,saved,m);main.filter();
            expect(main.page.equals("listing")&&main.browse.entityId.equals("205")&&main.visible.size()==2&&main.browse.hasRecord(),"retain album");
            main.onBackPressed();expect(main.page.equals("browse")&&main.browse.section.equals("artistAlbums"),"back to albums");
            main.onBackPressed();expect(main.browse.hasArtist()&&main.visible.size()==3,"back to artist");
            main.onBackPressed();expect(main.browse.entity.equals("chart")&&main.visible.size()==2,"back to chart");
            main.onBackPressed();expect(main.page.equals("home"),"back to home");
        });
        note("nested-navigation");
        ui(()->{
            main.go("navigation");main.navigation.edit("overview","toggle");main.navigation.edit("history","toggle");
            main.navigation.edit("concerts","toggle");main.navigation.edit("overview","up");
            expect(get("tabs").equals("home,collection,overview,likes,history,concerts"),"edit tabs");
        });
        shot("cloud-nav");
        ui(()->{main.navigation.edit("","reset");main.navigation.open("overview","Обзор");});
        await("partial-sections",()->contains(main.body,"Сейчас слушают")&&contains(main.body,"Дальше по волне")&&contains(main.body,"Повторить загрузку пропущенных разделов"));
        ui(()->{
            expect(!contains(main.body,"Для тебя"),"failed section hidden");
            Fixtures.retryBlock=true;find(main.body,"Повторить загрузку пропущенных разделов").performClick();
        });
        await("recovered-section",()->contains(main.body,"Для тебя"));
        expect(Collections.frequency(Fixtures.events,"/landing-blocks/fixture-0")==1,"do not download successful shelves twice");
        ui(()->{
            expect(contains(main.header,"Что послушать"),"overview title");
            View a=described(main.body,"Тренды"),b=described(main.body,"Подкасты");
            expect(a!=null&&b!=null&&a.getParent()==b.getParent()&&b.getLeft()>a.getLeft(),"one shortcut strip");
        });
        shot("cloud-overview");
        ui(()->main.navigation.open("concerts","Концерты"));
        await("concerts",()->contains(main.header,"Концерты рядом")&&contains(main.body,"Концерты для вас")&&
            contains(main.body,"Казань")&&contains(main.body,"янв")&&contains(main.body,"сб"));
        expect(RsShelves.date("bad")==null&&RsShelves.date("2025-02-29")==null,"invalid concert dates");
        searchResults();
        String sealed=get("access");
        expect("local-qa-session".equals(SessionSecrets.open("token",sealed))&&
            "local-qa-refresh".equals(SessionSecrets.open("refresh",get("refreshToken"))),"open original session slots");
        expect(SessionSecrets.open("refresh",sealed)==null&&SessionSecrets.open("token",get("refreshToken"))==null&&
            SessionSecrets.open("token","v1:token:bad:bad")==null,"reject crossed and malformed session slots");
        note("keystore-slot-isolation");
        String activeId=current().id;
        ui(()->{
            Net.invalidate();
            UserLibrary.signedOut();
            expect(!Net.signed()&&get("profileIcon").isEmpty()&&likes.isEmpty()&&queue.isEmpty()&&library.isEmpty()&&library.lookup("2")==null,"isolate logged out data");
            main.switchTab("home");
        });
        await("signed-out-player",()->Playback.self==null);
        Net.revokeAfterLogout(Net.epoch-1,sealed);
        expect(!Fixtures.events.contains("revoked-local-grant"),"stale request rejected");
        Net.revokeAfterLogout(Net.epoch,sealed);
        expect(Collections.frequency(Fixtures.events,"revoked-local-grant")==1&&SessionSecrets.open("token",sealed)==null,"revoke and forget local key");
        note("device-grant-revoked");
        ui(()->main.login());
        await("returning-session",()->Net.signed()&&likes.size()==6&&current()!=null&&current().id.equals(activeId));
        await("returning-library",()->!Likes.updating()&&Offline.saved(current()));
        expect(!Playback.playing(),"session restore should not autoplay");
        expect(identity.equals(Net.deviceId()),"installation ID must survive a library save");
    }
    static View find(View v,String label){
        if(v instanceof android.widget.TextView&&label.contentEquals(((android.widget.TextView)v).getText()))return v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){View a=find(group.getChildAt(i),label);if(a!=null)return a;}
        }
        return null;
    }
    private static boolean includes(View root,String term){
        if(root instanceof android.widget.TextView&&((android.widget.TextView)root).getText().toString().contains(term))return true;
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)if(includes(group.getChildAt(i),term))return true;
        }
        return false;
    }
    private static String historyDay(int day){
        java.time.LocalDate now=java.time.LocalDate.now(),date=java.time.LocalDate.of(2026,3,day);
        if(now.equals(date))return "Сегодня";
        if(now.minusDays(1).equals(date))return "Вчера";
        return day+" марта"+(now.getYear()==2026?"":" 2026 г.");
    }
    private static boolean contains(View v,String label){return find(v,label)!=null;}
    private void verifyShuffle()throws Exception{
        List<Track> songs=new ArrayList<>();
        for(int i=1;i<=38;i++){
            String id=String.valueOf((i+1)/2);
            songs.add(new Track(id,"Запись "+i,"Тест","ym:"+id,"","MP3",90000,"","","","",-1,i%2));
        }
        // Every pair intentionally shares a track ID. The queue remembers
        // appearances, not just IDs, through reordering and a disk round trip.
        List<Track> initial=QueueOrder.permute(songs,11);
        expect(initial.size()==38&&initial.get(0).title.equals("Запись 12"),"anchor");
        boolean[] seen=new boolean[38];
        for(Track song:initial){
            expect(song.queueRank>=0&&song.queueRank<38&&!seen[song.queueRank],"unique positions");
            seen[song.queueRank]=true;
        }
        note("shuffle-anchor-duplicates");
        List<Track> pending=new ArrayList<>(songs);
        QueueOrder.change(pending,6,true);
        for(int i=0;i<=6;i++)expect(pending.get(i)==songs.get(i),"unchanged history");
        pending.add(new Track("555","Добавлена вручную","Тест","ym:555","","MP3",10000));
        String key="queue.ordertest";
        Store.write(key,pending);
        // Wait for the ordered writer before reading back the physical list.
        java.lang.reflect.Field writer=Store.class.getDeclaredField("disk");writer.setAccessible(true);
        ((java.util.concurrent.ExecutorService)writer.get(null)).submit(()->{}).get(90,java.util.concurrent.TimeUnit.SECONDS);
        List<Track> loaded=new ArrayList<>();
        expect(Store.read(key,loaded)&&loaded.size()==39,"saved order");
        for(int i=0;i<39;i++)expect(loaded.get(i).queueRank==pending.get(i).queueRank,"rank on disk");
        QueueOrder.change(loaded,6,false);
        for(int i=0;i<38;i++)expect(loaded.get(i).title.equals(songs.get(i).title),"restore unplayed");
        expect(loaded.get(38).id.equals("555"),"preserve manual item");
        for(int i=0;i<38;i++)expect(loaded.get(i).explicit==songs.get(i).explicit,"warning belongs to the correct copy");
        Track sample=new Track(songs.get(0).json());
        expect(sample.explicit&&!sample.title.contains("🅴"),"marker is not part of metadata");
        org.json.JSONArray legacy=sample.json();
        legacy.remove(11);legacy.put(1,"Старая запись  🅴");
        Track old=new Track(legacy);
        expect(old.explicit&&old.title.equals("Старая запись"),"legacy tag");
        ui(()->{
            TrackName row=new TrackName(main,15,700,Art.PAPER,true);
            row.song(sample,sample.title);
            expect(row.getPaddingLeft()==row.getPaddingRight()&&row.getPaddingRight()>0,"centred tag margins");
            expect(row.getContentDescription().toString().contains("Explicit"),"accessible warning");
            row.song(songs.get(1),"Новая запись");
            expect(!row.getContentDescription().toString().contains("Explicit")&&row.getPaddingRight()==0,"no recycled warning");
        });
        note("tag-json-disk-centre-rebind");
        note("shuffle-restore-history");
    }
    private void verifyLargeLibrary(){
        IndexedLibrary songs=new IndexedLibrary();
        for(int i=1;i<=20000;i++){
            String id=Integer.toString(i);
            songs.add(new Track(id,"Звёзды "+i,"Тест","ym:"+id,"","MP3",120000));
        }
        for(int i=1;i<=20000;i++)expect(songs.lookup(""+i)==songs.get(i-1),"indexed song");
        expect(songs.deviceCount()==0&&songs.get(4).matches(Track.terms(" ЗВЕЗДЫ 5 ")),"search folding");
        String[] mixed=Track.terms("20000 — ТЕСТ, звезды");
        int found=0;
        for(Track song:songs)if(song.matches(mixed))found++;
        expect(found==1&&songs.get(19999).matches(mixed),"credits in any order");
        expect(!songs.get(4).matches(Track.terms("https://example.invalid/?test")),"ignored pasted address");
        note("local-multiword-search");
        IndexedLibrary copy=new IndexedLibrary();
        copy.adopt(songs);
        expect(copy.size()==20000&&copy.lookup("500")==songs.get(499),"adopt prebuilt index");
        songs.removeIf(t->t.id.equals("500"));
        expect(copy.lookup("500")!=null&&copy.size()==20000,"immutable copy after source edit");
        copy.clear();
        expect(copy.lookup("999")==null&&songs.lookup("999")!=null,"target edit isolation");
        expect(songs.lookup("500")==null&&songs.lookup("20000")!=null,"removeIf invalidation");
        songs.set(0,new Track("local","Нежность","Рассвет","content://test","","",0));
        expect(songs.lookup("1")==null&&songs.lookup("local")!=null&&songs.deviceCount()==1,"set invalidation");
        songs.clear();
        expect(songs.lookup("local")==null&&songs.deviceCount()==0,"no stale songs");
        note("library-20000");
    }
    private View signalDecor(){return main.signalPanel.dialog.getWindow().getDecorView();}
    private View timerDecor(){return main.sleep.dialog.getWindow().getDecorView();}
    private View mixDecor(){return main.mix.dialog.getWindow().getDecorView();}
    private void stableControls(){
        AtomicReference<View> key=new AtomicReference<>(),anchor=new AtomicReference<>();
        AtomicBoolean settled=new AtomicBoolean();
        ui(()->main.root.postOnAnimation(()->main.root.postOnAnimation(()->settled.set(true))));
        await("stable-controller",()->settled.get()&&main.seek!=null&&described(main.root,"Пауза")!=null);
        ui(()->{
            key.set(described(main.root,"Пауза"));anchor.set(main.seek);
            key.get().performClick();
        });
        await("stable-paused",()->!Playback.playing()&&described(main.root,"Продолжить")!=null);
        ui(()->{
            expect(anchor.get()==main.seek&&key.get()==described(main.root,"Продолжить"),"pause recreated controls");
            Playback.seek(7000);
        });
        await("stable-seek",()->!Playback.waiting()&&Math.abs(Playback.elapsed()-7000)<1800);
        ui(()->{
            expect(anchor.get()==main.seek&&key.get().isAttachedToWindow(),"seek recreated controls");
            key.get().performClick();
        });
        await("stable-play",()->Playback.playing()&&described(main.root,"Пауза")!=null);
        ui(()->expect(anchor.get()==main.seek&&key.get()==described(main.root,"Пауза"),"play recreated controls"));
        // Metadata changes during a seek must still cause a single full bind.
        ui(()->{updateTransport();Core.update();updateTransport();});
        await("stable-refresh",()->main.seek!=null&&anchor.get()!=main.seek);
    }
    private static Deck deck(java.lang.reflect.Field field){
        try{return Playback.self==null?null:(Deck)field.get(Playback.self);}
        catch(IllegalAccessException error){throw new AssertionError(error);}
    }
    private static int callsTo(String path){
        synchronized(Fixtures.events){return Collections.frequency(Fixtures.events,path);}
    }
    private static void readStream(StreamCache source)throws Exception{
        byte[] scratch=new byte[32768];
        for(long at=0;at<source.getSize();){
            int count=source.readAt(at,scratch,0,scratch.length);
            if(count<=0)throw new IOException("Short stream");
            at+=count;
        }
    }
    private void cacheSwap(Track song)throws Exception{
        if(!Fixtures.user.equals(Net.uid())||main.checkSelfPermission("android.permission.INTERNET")==
                android.content.pm.PackageManager.PERMISSION_GRANTED)throw new AssertionError("Synthetic cache only");
        java.lang.reflect.Field field=StreamCache.class.getDeclaredField("cleanup");
        field.setAccessible(true);
        ExecutorService owner=(ExecutorService)field.get(null);
        CountDownLatch proceed=new CountDownLatch(1);
        String quality=get("quality");
        Net.Stream src=new Net.Stream("https://audio.invalid/test.flac","FLAC","0");
        File target=StreamCache.file(song,quality);
        try(StreamCache stale=StreamCache.open(song,src,quality)){
            expect(stale!=null&&stale.readAt(0,new byte[1],0,1)==1,"old cache open");
            owner.submit(()->proceed.await(30,TimeUnit.SECONDS));
            // Queue an old commit, a clear and a new open for the same key.
            // New .part may already exist when the clear actually runs.
            readStream(stale);
            ui(()->StreamCache.clear(StreamCache.folder()));
            try(StreamCache fresh=StreamCache.open(song,src,quality)){
                expect(fresh!=null,"fresh cache open");
                proceed.countDown();
                owner.submit(()->{}).get(25,TimeUnit.SECONDS);
                expect(!target.exists(),"old commit survived clear");
                readStream(fresh);
                owner.submit(()->{}).get(25,TimeUnit.SECONDS);
                expect(target.length()==fresh.getSize(),"new commit lost during clear");
            }
        }finally{proceed.countDown();}
        owner.submit(()->{}).get(25,TimeUnit.SECONDS);
        expect(target.isFile()&&target.equals(StreamCache.find(song)),"late close removed replacement");
        note("clear-during-publish-and-reopen");
    }
    private void cancelBody(Track song)throws Exception{
        java.lang.reflect.Field field=StreamCache.class.getDeclaredField("cleanup");
        field.setAccessible(true);
        ExecutorService owner=(ExecutorService)field.get(null);
        for(String phase:new String[]{"open","read"}){
            ExecutorService reader=Executors.newSingleThreadExecutor();
            CountDownLatch blocked=new CountDownLatch(1),release=new CountDownLatch(1);
            Fixtures.audioStall=new CountDownLatch(1);
            Fixtures.disconnected=new CountDownLatch(1);
            Fixtures.disconnectOnMain=false;
            try{
                owner.submit(()->{blocked.countDown();return release.await(30,TimeUnit.SECONDS);});
                expect(blocked.await(12,TimeUnit.SECONDS),"cleanup occupied");
                Net.Stream src=new Net.Stream("https://audio.invalid/stalled-"+phase,"FLAC","0");
                try(StreamCache data=StreamCache.playback(song,src,"lossless")){
                    expect(data!=null,"missing stream gate");
                    Future<Boolean> failed=reader.submit(()->{
                        try{data.readAt(0,new byte[1],0,1);return false;}
                        catch(IOException closed){return true;}
                    });
                    expect(Fixtures.audioStall.await(12,TimeUnit.SECONDS),"no wait at "+phase);
                    ui(data::close);
                    expect(Fixtures.disconnected.await(5,TimeUnit.SECONDS)&&!Fixtures.disconnectOnMain,
                        "skip waits for disk worker or blocked UI: "+phase);
                    expect(failed.get(5,TimeUnit.SECONDS),"read continued after cancellation");
                    note("skip-during-body-"+phase+"-without-cache-worker");
                }
            }finally{
                Fixtures.disconnected.countDown();release.countDown();
                Fixtures.audioStall=null;Fixtures.disconnected=null;
                reader.shutdownNow();
            }
        }
        owner.submit(()->{}).get(25,TimeUnit.SECONDS);
    }
    private File savedTrack(Track song)throws IOException{
        File file=Transfers.file(song);
        if(!file.getParentFile().isDirectory()&&!file.getParentFile().mkdirs())throw new IOException("audio folder");
        if(!file.createNewFile())throw new IOException("test track id already used");
        try(InputStream input=app.getAssets().open("test.flac");OutputStream output=new FileOutputStream(file)){
            byte[] data=new byte[32768];
            for(int n;(n=input.read(data))>0;)output.write(data,0,n);
        }
        return file;
    }
    private void savedWave(long seed,java.lang.reflect.Field front,java.lang.reflect.Field next)throws Exception{
        List<File> files=new ArrayList<>();
        Track[] songs=new Track[5];
        for(int i=0;i<songs.length;i++)songs[i]=new Track(String.valueOf(seed+i),"Лайк "+i,"Тест","remote:","","",45000);
        int fetch=callsTo("/get-file-info"),opens=Fixtures.audioOpens.get();
        // After a handoff, keep the following song out of the request counts
        // until its lookup gate is armed, even on a slow instrumentation run.
        Runnable holdNext=()->{put("preload","0");Playback.self.option("preload");};
        Runnable seekAndPrime=()->{
            Playback.seek(32500);
            put("preload","1");Playback.self.option("preload");
        };
        try{
            files.add(savedTrack(songs[0]));files.add(savedTrack(songs[1]));
            Fixtures.savedWave=seed;long indexed=files.get(1).length();
            ui(()->{
                FirstWave.invalidate();
                put("preload","1");put("family","0");put("wifi","0");put("musicCache","0");
                put("repeat","0");put("private","1");put("autonext","1");put("offline","0");
                for(Track song:songs)likes.add(song.id);
                // Only the second song has been indexed. The first is a newly
                // restored file on a cold library, absent from the UI snapshot.
                Offline.completed(Net.uid(),songs[1].id,indexed);
                main.wave("");
            });
            await("saved-first-wave",()->current()!=null&&current().id.equals(songs[0].id)&&
                Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            ui(()->{
                expect(on("wave")&&current()!=songs[0]&&likes.contains(current().id)&&deck(front).local&&
                    "offline".equals(deck(front).medium),"radio must use the downloaded track by id");
                put("musicCache","1");
                Playback.seek(18000);
            });
            await("saved-next-primed",()->!Playback.waiting()&&deck(next)!=null&&
                deck(next).track.id.equals(songs[1].id)&&deck(next).ready);
            ui(()->{
                Deck before=deck(next);
                expect(before.local&&"offline".equals(before.medium),"preloaded from network");
                Playback.self.step("next");
                expect(deck(front)==before&&current().id.equals(songs[1].id),"saved prefetch was discarded");
                holdNext.run();
            });
            await("saved-handoff",()->Playback.playing()&&!Playback.waiting()&&deck(front).track==current()&&
                current().id.equals(songs[1].id)&&Playback.elapsed()>0);
            expect(callsTo("/get-file-info")==fetch&&Fixtures.audioOpens.get()==opens,"network audio requested for saved likes");
            note("wave-two-saved-likes-zero-urls-zero-audio");
            // Repeat via the real completion callback with no prepared
            // successor. The station still has two unsaved items beyond
            // this pair, so leave speculative network access disabled.
            ui(()->{
                put("fade","0");
                Core.jumpTo(0);
            });
            await("saved-natural-first",()->Playback.playing()&&!Playback.waiting()&&
                current().id.equals(songs[0].id)&&deck(front)!=null&&deck(front).track==current()&&
                "offline".equals(deck(front).medium)&&Playback.elapsed()>0);
            ui(()->{
                expect(on("wave")&&!on("preload")&&deck(next)==null,"unexpected prefetch before completion");
                Playback.seek(42000);
            });
            await("saved-natural-second",()->Playback.playing()&&!Playback.waiting()&&
                current().id.equals(songs[1].id)&&deck(front)!=null&&deck(front).track==current()&&
                "offline".equals(deck(front).medium)&&Playback.elapsed()>0);
            expect(callsTo("/get-file-info")==fetch&&Fixtures.audioOpens.get()==opens,
                "natural advance opened a network source for downloaded music");
            note("wave-saved-natural-zero-urls-zero-audio");
            // Start the third item as a stream. Its permanent download then
            // completes before the server has returned the speculative URL.
            int blocked=Fixtures.blockedStreamReads.get(),beforeCancel=Fixtures.cancelledStreamReads.get();
            Fixtures.blockedStream=songs[2].id;
            ui(seekAndPrime);
            await("download-while-priming",()->Fixtures.blockedStreamReads.get()>blocked&&
                deck(next)!=null&&!deck(next).prefixOnly()&&deck(next).track.id.equals(songs[2].id));
            File finished=savedTrack(songs[2]);files.add(finished);
            long bytes=finished.length();
            ui(()->{
                Deck playing=deck(front),pending=deck(next);
                Offline.completed(Net.uid(),songs[2].id,bytes);
                expect(playing==deck(front)&&Playback.playing()&&pending!=deck(next),"download activation interrupted playback");
                Playback.self.step("next");
                holdNext.run();
            });
            await("download-just-in-time",()->Fixtures.cancelledStreamReads.get()>beforeCancel&&
                current().id.equals(songs[2].id)&&Playback.playing()&&
                !Playback.waiting()&&Playback.elapsed()>0&&deck(front).local&&"offline".equals(deck(front).medium));
            expect(callsTo("/get-file-info")==fetch+1&&Fixtures.audioOpens.get()==opens,"stale stream downloaded");
            note("wave-download-completed-before-handoff");
            // Reverse the order: Next claims the lookup, then the permanent
            // file arrives. Leave the URL blocked until cancellation is seen.
            for(int i=3;i<songs.length;i++){
                Track target=songs[i];
                boolean pause=i==4;
                String mode=pause?"paused":"playing";
                int requests=Fixtures.blockedStreamReads.get(),cancelled=Fixtures.cancelledStreamReads.get();
                Fixtures.blockedStream=target.id;
                ui(()->{
                    // The station returns four tracks. Add one more to repeat
                    // the race with a deliberate pause during preparation.
                    if(pause){
                        Core.enqueue(target,false);
                        Playback.seek(32500);
                    }else seekAndPrime.run();
                });
                await(mode+"-next-url-pending",()->Fixtures.blockedStreamReads.get()>requests&&
                    deck(next)!=null&&!deck(next).prefixOnly()&&deck(next).track.id.equals(target.id));
                ui(()->{
                    Deck pending=deck(next);
                    Playback.self.step("next");
                    expect(deck(front)==pending&&Playback.waiting(),"skip did not claim the blocked lookup");
                    Playback.seek(12000);
                    if(pause)Playback.self.pause();
                });
                File complete=savedTrack(target);files.add(complete);
                long size=complete.length();
                ui(()->{
                    Offline.completed(Net.uid(),target.id,size);
                    expect(Playback.playing()!=pause&&Playback.elapsed()==12000,"download changed playback intent or seek");
                });
                await(mode+"-download-after-handoff",()->Fixtures.cancelledStreamReads.get()>cancelled&&
                    current().id.equals(target.id)&&!Playback.waiting()&&deck(front).local&&
                    "offline".equals(deck(front).medium)&&Playback.elapsed()>=(pause?10500:12001));
                ui(()->{
                    Deck ready=deck(front);
                    Offline.completed(Net.uid(),target.id,size);
                    expect(deck(front)==ready&&Playback.playing()!=pause&&Playback.error.isEmpty(),
                        "download restarted a ready track or changed pause state");
                });
                expect(callsTo("/get-file-info")==fetch+i-1&&Fixtures.audioOpens.get()==opens,
                    "another network source opened after the download");
            }
        }finally{
            Fixtures.blockedStream="";Fixtures.savedWave=0;
            ui(()->{
                if(Playback.self!=null)Playback.self.pause();
                put("preload","1");
                for(Track song:songs)likes.remove(song.id);
            });
            for(File file:files)if(!file.delete())throw new AssertionError("saved fixture cleanup");
            ui(Offline::refresh);
        }
    }
    private static boolean messageContains(View view,String text){
        if(view instanceof android.widget.TextView&&((android.widget.TextView)view).getText().toString().contains(text))return true;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)if(messageContains(group.getChildAt(i),text))return true;
        }
        return false;
    }
    private boolean confirmation(){
        return main.options!=null&&main.options.isShowing()&&main.options.findViewById(android.R.id.button1)!=null&&
            main.options.findViewById(android.R.id.button1).getWidth()>0;
    }
    private void spectrum(String label,Deck target)throws Exception{
        ProfileAudio.Session reader=new ProfileAudio.Session(target,0);
        Thread monitor=new Thread(reader,"test-pcm");
        monitor.start();
        try{
            monitor.join(14000);
            expect(!monitor.isAlive(),"decoder did not yield "+label);
            int packed=reader.spectrum.at(240);
            expect((packed&0xffffff00)!=0,"no measured signal "+label+" missing="+reader.starved);
            note("pcm-"+label+"-read");
        }finally{reader.stop();}
    }
    private Bitmap pulseFrame(PulseSurface surface,String label)throws Exception{
        AtomicReference<Bitmap> sample=new AtomicReference<>();
        ui(()->sample.set(surface.getBitmap(480,270)));
        Bitmap image=sample.get();
        expect(image!=null,"missing "+label);
        try(FileOutputStream file=main.openFileOutput("qa-"+label+".png",0)){
            image.compress(Bitmap.CompressFormat.PNG,95,file);
        }
        note(label);
        return image;
    }
    private void checkSurface()throws Exception{
        AtomicReference<PulseSurface> current=new AtomicReference<>();
        ui(()->{
            ProfileBanner banner=MotionChecks.banner(main.root);
            if(banner!=null&&banner.getChildCount()>0)current.set((PulseSurface)banner.getChildAt(0));
        });
        PulseSurface surface=current.get();
        expect(surface!=null,"missing GL surface");
        note("profile-texture-created");
        await("profile-procedural-frame",()->surface.frames()>=2&&surface.presented());
        Bitmap first=pulseFrame(surface,"pulse-one");
        int count=surface.frames();
        await("more-pulse-frames",()->surface.frames()>=count+6);
        Bitmap second=pulseFrame(surface,"pulse-two");
        int lit=0,changed=0,silhouette=0;
        int[] pixels=new int[480*270],next=new int[pixels.length];
        first.getPixels(pixels,0,480,0,0,480,270);
        second.getPixels(next,0,480,0,0,480,270);
        for(int i=0;i<pixels.length;i++){
            int a=pixels[i],b=next[i];
            int blue=Color.blue(a),later=Color.blue(b);
            if(blue>85)lit++;
            if(Math.abs(blue-later)>22)changed++;
            if((blue>45)!=(later>45))silhouette++;
        }
        first.recycle();second.recycle();
        note("profile-field-lit="+lit+"-changes="+changed+"-crossings="+silhouette);
        expect(lit>2400&&lit<77500&&changed>600&&silhouette>180,"missing live profile geometry");
    }
    private void liveProfile(Track song)throws Exception{
        java.lang.reflect.Field input=ProfileBanner.class.getDeclaredField("spectrum");
        java.lang.reflect.Field session=ProfileAudio.class.getDeclaredField("session");
        input.setAccessible(true);session.setAccessible(true);
        AtomicReference<ProfileAudio> active=new AtomicReference<>();
        ui(()->{
            put("theme","dark");put("motion","1");put("amoled","0");put("eco",pulseEco?"1":"0");
            put("saveMotion",pulseEco?"1":"0");
            put("preload","0");put("repeat","one");put("fade","0");put("private","1");
            put("offline","0");put("autonext","1");put("speed","100");
            main.switchTab("home");
            Core.select(Collections.singletonList(song),0,false);
        });
        await("profile-local-song",()->Playback.audible()!=null&&Playback.audible().local);
        ui(()->main.act("profile"));
        await("profile-visible",()->main.page.equals("profile")&&main.hasWindowFocus()&&PulseChrome.current()!=null&&
              MotionChecks.banner(main.root)!=null&&MotionChecks.banner(main.root).getHeight()>0);
        long end=SystemClock.elapsedRealtime()+26000;
        boolean heard=false;
        while(SystemClock.elapsedRealtime()<end){
            ui(()->{
                try{
                    ProfileBanner view=MotionChecks.banner(main.root);
                    if(view!=null)active.set((ProfileAudio)input.get(view));
                }catch(IllegalAccessException e){throw new AssertionError(e);}
            });
            if(active.get()!=null&&active.get().bass+active.get().mid+active.get().air>.002f){heard=true;break;}
            SystemClock.sleep(175);
        }
        note("profile-activity-responding="+heard);
        if(!heard)note("input-initialized="+(active.get()!=null&&session.get(active.get())!=null));
        checkSurface();
        shot("pulse-live");
        ui(()->Playback.self.pause());
        await("paused-profile",()->!Playback.playing());
        ui(()->main.go("filePrefs"));
        await("profile-hidden",()->main.page.equals("filePrefs")&&MotionChecks.banner(main.root)==null);
        await("detached-audio",()->{
            try{return active.get()==null||session.get(active.get())==null;}
            catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        expect(heard,"the profile did not react to a playing track");
    }
    // Block both FIFO workers so a network change happens deterministically
    // after dispatch and before either the station or URL lookup can run.
    private static final class StationGate implements AutoCloseable {
        private final CountDownLatch release=new CountDownLatch(1);
        StationGate()throws InterruptedException{
            CountDownLatch entered=new CountDownLatch(2);
            for(int i=0;i<2;i++)Net.station(Net.epoch,new MediaRequest(),()->{
                entered.countDown();
                try{release.await(45,TimeUnit.SECONDS);}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            });
            try{expect(entered.await(20,TimeUnit.SECONDS),"station workers not available");}
            catch(Throwable failure){close();throw failure;}
        }
        public void close(){release.countDown();}
    }
    private void queuedWavePolicy()throws Exception{
        await("wave-policy-stopped",()->Playback.self==null);
        int batches=callsTo("/rotor/session/new"),links=callsTo("/get-file-info");
        long seed=630000000L+SystemClock.elapsedRealtime()%50000000L;
        AtomicReference<FirstWave.Link> preview=new AtomicReference<>();
        try{
            Fixtures.savedWave=seed;Fixtures.network=2;
            ui(()->{
                FirstWave.invalidate();queue.clear();index=-1;
                put("wifi","1");put("private","0");put("preload","1");
                put("eco","0");put("offline","0");put("musicCache","0");
            });
            try(StationGate gate=new StationGate()){
                ui(()->{
                    FirstWave.invalidate();
                    FirstWave.request(main,"",false);
                    Track probe=new Track(Long.toString(seed+20),"Превью","Тест","remote:","","",45000);
                    preview.set(new FirstWave.Link(probe,get("quality"),true));
                    Fixtures.network=1;
                });
            }
            // Both workers have finished all previously queued tasks by
            // the time the second gate is entered. Drain posted callbacks.
            try(StationGate drained=new StationGate()){
                ui(()->expect(current()==null&&FirstWave.preview()==null,"unexpected mobile preview"));
                expect(callsTo("/rotor/session/new")==batches&&callsTo("/get-file-info")==links,
                    "queued preview bypassed Wi-Fi only");
                Fixtures.network=2;
                ui(()->{
                    FirstWave.invalidate();FirstWave.request(main,"",false);
                    Fixtures.network=1;
                    FirstWave.request(main,"",true);
                });
            }
            await("queued-preview-promoted-on-mobile",()->current()!=null&&current().id.equals(Long.toString(seed))&&
                Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            expect(callsTo("/rotor/session/new")==batches+1&&callsTo("/get-file-info")==links+1,
                "explicit Play was dropped or issued twice");
        }finally{
            Fixtures.network=2;Fixtures.savedWave=0;
            ui(()->{
                if(preview.get()!=null)preview.get().cancel();
                put("preload","0");put("wifi","0");put("musicCache","1");
                FirstWave.invalidate();main.stopService(new Intent(main,Playback.class));
            });
        }
    }
    private void waveQualityDuringPlay(){
        await("wave-controls-stopped",()->Playback.self==null);
        int batches=callsTo("/rotor/session/new"),links=callsTo("/get-file-info");
        long seed=700000000L+SystemClock.elapsedRealtime()%90000000L;
        String previous=get("quality");
        try{
            Fixtures.savedWave=seed;
            ui(()->{
                // Completion is posted to this same looper. Even an immediate
                // fixture response must wait until both quality changes finish.
                put("quality","lossless");
                main.wave("");
                main.act("quality:high");
                expect("high".equals(get("quality")),"first quality change ignored");
                main.act("quality:normal");
                expect("normal".equals(get("quality")),"final quality change ignored");
            });
            await("wave-play-after-quality-change",()->current()!=null&&current().id.equals(Long.toString(seed))&&
                Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            expect(callsTo("/rotor/session/new")==batches+1,"quality restarted the station");
            expect(callsTo("/get-file-info")==links+1&&"nq".equals(Fixtures.streamQuality),
                "expected one source request at the final quality");
        }finally{
            Fixtures.savedWave=0;
            ui(()->{main.stopService(new Intent(main,Playback.class));put("quality",previous);});
        }
    }
    private void waveActions()throws Exception{
        String toWave="Включить Мою волну",clear="Сбросить и включить Мою волну";
        String prior="activity:trial1";
        ui(()->{
            put("transitions","0");put("family","1");put("motion","0");put("preload","0");
            put("offline","0");put("repeat","one");put("shuffle","0");
            put("station",prior);put("session","test-session");put("waveOptions","");
            main.switchTab("home");
            Core.select(Collections.singletonList(library.lookup("1")),0,false,0,call("origin","page","likes"));
        });
        await("likes-into-home",()->Playback.playing()&&current()!=null&&"1".equals(current().id)&&
             described(main.body,toWave)!=null&&described(main.body,toWave).getWidth()>0);
        ui(()->{
            expect(!on("wave")&&"likes".equals(NowPlaying.origin()[0])&&described(main.body,clear)==null,
                "home stole the liked queue");
            checkWordmark("likes");
            View action=described(main.body,toWave);
            expect(action.performClick()&&action.performClick(),"missing return to wave");
        });
        await("likes-to-radio",()->Playback.playing()&&on("wave")&&get("station").isEmpty()&&
              described(main.body,"Текущая волна · Моя волна")!=null);
        ui(()->{
            expect(described(main.body,toWave)==null&&described(main.body,clear)==null,
                "redundant default wave actions");
            expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==1,"wave double tap duplicate");
            put("station",prior);put("session","test-session");
            Core.select(Collections.singletonList(library.lookup("4")),0,true,0,
                call("origin","radio",1,"station",prior,"heading","Назад к привычному"));
        });
        await("named-radio",()->Playback.playing()&&described(main.body,clear)!=null&&
            described(main.body,"Текущая волна · Назад к привычному")!=null&&described(main.body,clear).getWidth()>0);
        ui(()->{
            expect(!described(main.body,"Текущая волна · ").performClick()&&main.options==null,"station menu");
            expect(described(main.body,clear).performClick(),"no reset control");
        });
        await("reset-to-default",()->Playback.playing()&&on("wave")&&get("station").isEmpty()&&
            "Моя волна".equals(NowPlaying.origin()[3])&&described(main.body,clear)==null);
        ui(()->{
            expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==2,"unique reset request");
            expect(likes.size()==6&&main.options==null,"reset changed likes or opened a modal");
            put("waveOptions","settingLanguage:en");
            Core.select(Collections.singletonList(library.lookup("4")),0,true,0,
                call("origin","radio",1,"station","","heading","Английский"));
        });
        await("language-filter-pill",()->described(main.body,clear)!=null&&described(main.body,"Текущая волна · Английский")!=null);
        ui(()->{
            expect(described(main.body,clear).performClick(),"language reset unavailable");
            expect(prefs.contains("waveOptions")&&get("waveOptions").isEmpty(),"language came back after reset");
        });
        await("default-without-language",()->Playback.playing()&&on("wave")&&get("station").isEmpty()&&
            "Моя волна".equals(NowPlaying.origin()[3])&&described(main.body,clear)==null);
        ui(()->{
            expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==3,"duplicate language reset");
            main.stopService(new Intent(main,Playback.class));
        });
        note("reset-keeps-likes-and-uses-default-seed");
    }
    /** Use the real MediaPlayer and sparse RAM source, not a fully primed
     * artificial stream. The analyser must continue at the seek target. */
    private void streamSpectrum()throws Exception{
        List<String> misses=new ArrayList<>();
        ui(()->{
            put("theme","dark");put("motion","1");put("eco","0");put("musicCache","0");
            put("preload","0");put("repeat","one");put("fade","0");put("private","1");
            put("offline","0");put("autonext","1");put("speed","100");
            main.switchTab("home");
        });
        ProfileAudio audio=new ProfileAudio();
        try{
            for(String format:new String[]{"mp3","m4a","flac"}){
                Fixtures.ramFormat=format;
                Track song=new Track("75"+System.currentTimeMillis()%100000000L,
                    "Мост","Тест","remote:","","",45000);
                ui(()->Core.select(Collections.singletonList(song),0,false));
                await("stream-start-"+format,()->current()==song&&Playback.audible()!=null&&
                    Playback.audible().track==song&&Playback.elapsed()>100);
                ui(()->{
                    expect(Playback.audible().cache!=null&&!Playback.audible().cache.persistent(),"RAM stream");
                    Playback.seek(27000);
                });
                await("stream-seek-"+format,()->Playback.audible()!=null&&Playback.elapsed()>27000);
                int hits=0,probes=0;
                long end=SystemClock.elapsedRealtime()+13500;
                boolean[] level=new boolean[1];
                while(SystemClock.elapsedRealtime()<end&&hits<9){
                    ui(()->{
                        audio.advance(SystemClock.uptimeMillis(),.10f,null);
                        level[0]=audio.bass+audio.mid+audio.air>.005f;
                    });
                    if(level[0])hits++;
                    probes++;
                    SystemClock.sleep(168);
                }
                note("stream-bands-"+format+"="+hits+"/"+probes);
                if(hits<3)misses.add(format);
                ui(()->{audio.stop();Playback.self.pause();});
            }
            expect(misses.isEmpty(),"missing mid-track spectrum "+misses);
        }finally{
            Fixtures.ramFormat="";
            ui(()->{audio.stop();put("musicCache","1");});
        }
    }
    private void pulseAudio()throws Exception{
        Track song=new Track("71"+System.currentTimeMillis()%100000000L,"Пульс","Тест","remote:","","",45000);
        AtomicReference<Deck> holder=new AtomicReference<>();
        ui(()->{put("musicCache","0");holder.set(new Deck(null,song,0));});
        Deck target=holder.get();
        File stored=savedTrack(song);
        try{
            target.local=true;target.url=android.net.Uri.fromFile(stored).toString();
            spectrum("download",target);
            target.local=false;target.url="";
            Fixtures.tracePrefix=true;
            for(String extension:new String[]{"flac","mp3","m4a"}){
                try(StreamCache stream=StreamCache.playback(song,
                        new Net.Stream("https://audio.invalid/window/test."+extension,extension,"0"),"high")){
                    expect(stream!=null&&!stream.persistent(),"no ram window");
                    byte[] segment=new byte[16384];
                    long length=stream.getSize();
                    for(int offset=0;offset<Math.min(length,163840);)offset+=stream.readAt(offset,segment,0,segment.length);
                    long tail=Math.max(0,length-49152);
                    while(tail<length)tail+=stream.readAt(tail,segment,0,segment.length);
                    int requests=Fixtures.previewRanges.size();target.cache=stream;
                    spectrum("memory-"+extension,target);
                    expect(stream.readAt(0,segment,0,48)==48,"analyser closed playing stream");
                    expect(Fixtures.previewRanges.size()==requests,"analysis initiated a network request");
                }finally{target.cache=null;}
            }
            note("pcm-no-additional-network-or-output");
            liveProfile(song);
        }finally{
            Fixtures.tracePrefix=false;stored.delete();
            ui(()->{holder.get().close();put("musicCache","1");});
        }
    }
    private void removeDownloads()throws Exception{
        expect(Fixtures.user.equals(Net.uid())&&
            (app.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_TEST_ONLY)!=0,"fixture required");
        long seed=780000000L+System.currentTimeMillis()%60000000L;
        Track first=new Track(String.valueOf(seed),"Шторм","Тест","remote:","","",45000);
        Track second=new Track(String.valueOf(seed+1),"Ветер","Тест","remote:","","",45000);
        List<File> owned=new ArrayList<>();
        String other="201"+seed;
        File foreign=Transfers.file(second,other);
        try{
            File a=savedTrack(first),b=savedTrack(second);
            owned.add(a);owned.add(b);
            File partial=new File(a.getParentFile(),seed+".part");
            File local=new File(a.getParentFile(),seed+".flac");
            foreign.getParentFile().mkdirs();
            for(File keep:Arrays.asList(partial,local,foreign)){
                expect(keep.createNewFile(),"unique fixture");owned.add(keep);
                try(OutputStream o=new FileOutputStream(keep)){o.write(1);}
            }
            ui(()->{
                put("offline","0");put("motion","0");put("saveLikes","0");
                likes.add(first.id);likes.add(second.id);main.switchTab("home");
                Offline.refresh();
            });
            await("removal-index",()->Offline.saved(first)&&Offline.saved(second));
            for(int i=0;i<2;i++){
                boolean confirm=i==1;
                ui(()->{put("offline",confirm?"1":"0");main.menu(first);});
                await("visible-removal-row",()->main.options!=null&&main.options.isShowing()&&
                    described(main.options.getWindow().getDecorView(),"Удалить с устройства")!=null);
                ui(()->described(main.options.getWindow().getDecorView(),"Удалить с устройства").performClick());
                await("removal-confirmation",this::confirmation);
                ui(()->{
                    expect(messageContains(main.options.getWindow().getDecorView(),"«"+first.title+"»"),"missing song name");
                    main.options.findViewById(confirm?android.R.id.button1:android.R.id.button2).performClick();
                });
                await("removal-closed",()->main.options==null);
                if(!confirm)expect(a.isFile()&&b.isFile()&&Offline.saved(first),"cancel removed audio");
            }
            await("offline-removed-one",()->!Offline.saved(first)&&Offline.saved(second));
            expect(!a.exists()&&b.exists(),"wrong track removed");
            ui(()->{
                expect(likes.contains(first.id)&&likes.contains(second.id),"single removal changed likes");
                put("offline","0");main.go("filePrefs");
            });
            await("removal-setting",()->main.page.equals("filePrefs")&&described(main.body,"Удалить все загрузки")!=null);
            ui(()->described(main.body,"Удалить все загрузки").performClick());
            await("removal-all-prompt",this::confirmation);
            ui(()->{
                expect(messageContains(main.options.getWindow().getDecorView(),main.downloads.savedSize()),"missing size");
                main.options.findViewById(android.R.id.button1).performClick();
            });
            await("removal-all-confirmed",()->!Offline.saved(second)&&Offline.audio()==0);
            expect(!b.exists()&&local.length()==1&&foreign.length()==1&&partial.length()==1,"removal scope");
            ui(()->expect(likes.contains(first.id)&&likes.contains(second.id),"bulk removal changed likes"));
            note("preserved-likes-other-account-local-and-partial");
        }finally{
            for(File file:owned)file.delete();
            foreign.getParentFile().delete();
            ui(()->{likes.remove(first.id);likes.remove(second.id);put("offline","0");Offline.refresh();});
        }
    }
    private void cacheRecovery()throws Exception{
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        java.lang.reflect.Field tail=Playback.class.getDeclaredField("tail");
        front.setAccessible(true);tail.setAccessible(true);
        long seed=910000000L+System.currentTimeMillis()%70000000L;
        Track saved=new Track(String.valueOf(seed),"Один","Тест","remote:","","",45000);
        Track second=new Track(String.valueOf(seed+1),"Два","Тест","remote:","","",45000);
        Track third=new Track(String.valueOf(seed+2),"Три","Тест","remote:","","",45000);
        File copy=StreamCache.file(saved,"high");
        expect(copy.getParentFile().isDirectory()||copy.getParentFile().mkdirs(),"test cache");
        expect(copy.createNewFile(),"new test id");
        try{
            try(InputStream in=app.getAssets().open("test.mp3");OutputStream out=new FileOutputStream(copy)){
                byte[] buf=new byte[32768];
                for(int n;(n=in.read(buf))>0;)out.write(buf,0,n);
            }
            Fixtures.dnsFailure=saved.id;
            Fixtures.network=2;
            ui(()->{
                put("quality","lossless");put("musicCache","1");put("preload","1");put("wifi","0");
                put("eco","1");put("savePrefetch","0");put("private","1");put("fade","6");
                put("offline","0");put("autonext","1");put("shuffle","0");put("repeat","off");
                Core.select(Arrays.asList(saved,second,third),0,false);
            });
            await("dns-cache-ready",()->Playback.playing()&&!Playback.waiting()&&current()==saved&&Playback.elapsed()>150);
            ui(()->{
                expect(Fixtures.streamLookups.contains(saved.id)&&deck(front).local&&"cache".equals(deck(front).medium),
                    "expected network lookup before cache recovery");
                expect(deck(front).label.startsWith("MP3")&&"lossless".equals(get("quality")),"cache quality and preference");
                Playback.seek(34500);
            });
            await("eco-cache-to-stream",()->current()==second&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            ui(()->{
                expect(deck(tail)!=null&&deck(front).label.startsWith("FLAC")&&!deck(front).local,"follow-up quality");
                Playback.seek(34500);
            });
            await("eco-stream-to-stream",()->current()==third&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            ui(()->{
                Deck a=deck(tail),b=deck(front);
                expect(a!=null&&!a.local&&!b.local&&a.media.isPlaying()&&b.media.isPlaying(),"two stream decoders");
            });
            note("dns-cache-actual-quality-then-flac-overlap");
        }finally{
            Fixtures.dnsFailure="";
            copy.delete();StreamCache.forget(copy);
        }
    }
    // The following two items come from a new radio page. An outgoing
    // stream can still report a late read error during the fade. It must
    // neither stop the new song nor drop the next transition alarm.
    private void waveFade()throws Exception{
        java.lang.reflect.Field next=Playback.class.getDeclaredField("next");
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        java.lang.reflect.Field tail=Playback.class.getDeclaredField("tail");
        java.lang.reflect.Field h=Playback.class.getDeclaredField("h");
        java.lang.reflect.Field prime=Playback.class.getDeclaredField("prime");
        next.setAccessible(true);front.setAccessible(true);tail.setAccessible(true);
        h.setAccessible(true);prime.setAccessible(true);
        String page="/rotor/session/test-session/tracks";
        int calls=callsTo(page);
        long seed=850000000L+System.currentTimeMillis()%50000000L;
        Track start=new Track(String.valueOf(seed),"Последний","Тест","remote:","","",45000);
        Fixtures.network=2;Fixtures.savedWave=seed+1;
        try{
            ui(()->{
                put("quality","lossless");put("musicCache","0");put("preload","1");put("wifi","1");
                put("eco","1");put("savePrefetch","0");put("private","0");put("fade","6");
                put("offline","0");put("autonext","1");put("shuffle","0");put("repeat","off");
                put("session","test-session");put("station","");put("family","0");
                Core.select(Collections.singletonList(start),0,true);
            });
            await("eco-wave-start",()->current()==start&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>500);
            ui(()->{
                expect(index==0&&callsTo(page)==calls&&deck(next)==null,"speculative wave page at start");
                Playback.seek(29200);
            });
            await("eco-wave-page",()->queue.size()==5&&current()==start&&Playback.playing()&&!Playback.waiting());
            expect(callsTo(page)==calls+1,"duplicate wave page");
            await("eco-wave-ready",()->deck(next)!=null&&deck(next).track==queue.get(1)&&deck(next).ready);
            await("eco-wave-blend",()->index==1&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            Runnable alarm=(Runnable)prime.get(Playback.self);
            Handler handler=(Handler)h.get(Playback.self);
            ui(()->{
                Playback service=Playback.self;
                Deck prior=deck(tail),currentDeck=deck(front);
                expect(prior!=null&&prior.track==start&&currentDeck.track==current()&&currentDeck.media.isPlaying()
                    &&prior.media.isPlaying()&&service.lastOverlapMs>0,"gap at wave page boundary");
                service.decoderError(prior,android.media.MediaPlayer.MEDIA_ERROR_UNKNOWN,android.media.MediaPlayer.MEDIA_ERROR_IO);
                expect(deck(tail)==null&&deck(front)==currentDeck&&Playback.playing()&&currentDeck.media.isPlaying()
                    &&service.lastOverlapMs>0&&Playback.error.isEmpty(),"outgoing error stopped incoming audio");
                if(Build.VERSION.SDK_INT>=29)
                    expect(handler.hasCallbacks(alarm)||deck(next)!=null,"outgoing error dropped next transition");
            });
            await("eco-wave-after-error",()->index==2&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            ui(()->expect(deck(tail)!=null&&deck(tail).track==queue.get(1)&&deck(front).track==queue.get(2)
                &&deck(front).media.isPlaying()&&deck(tail).media.isPlaying()&&callsTo(page)==calls+1,
                "missing follow-up overlap"));
            note("eco-wave-single-page-and-overlap-recovery");
        }finally{Fixtures.savedWave=0;Fixtures.network=2;}
    }
    private void ecoFade()throws Exception{
        java.lang.reflect.Field next=Playback.class.getDeclaredField("next");
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        java.lang.reflect.Field tail=Playback.class.getDeclaredField("tail");
        next.setAccessible(true);front.setAccessible(true);tail.setAccessible(true);
        String base="content://app.local.yandexmusicbld.qa/";
        Track a=new Track(base+"1","Раз","Тест",base+"1","","WAV",150000);
        Track b=new Track(base+"2","Два","Тест",base+"2","","WAV",150000);
        Track c=new Track(String.valueOf(910000000L+System.currentTimeMillis()%70000000L),
            "Три","Тест","remote:","","",45000);
        ui(()->{
            put("eco","1");put("savePrefetch","0");put("private","1");put("preload","0");
            put("fade","6");put("speed","100");put("autonext","1");put("shuffle","0");
            put("repeat","off");put("offline","1");put("wifi","1");put("musicCache","0");
            put("quality","high");Core.select(Arrays.asList(a,b),0,false);
        });
        await("eco-local-start",()->current()==a&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>2100);
        ui(()->{
            expect(deck(next)==null,"early local decoder");
            Playback.seek(142000);
        });
        await("eco-local-overlap",()->current()==b&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
        ui(()->{
            expect(deck(tail)!=null&&deck(tail).track==a&&deck(front).track==b&&Playback.self.lastOverlapMs>0,
                "local fallback to hard cut");
            expect(deck(front).media.isPlaying()&&deck(tail).media.isPlaying(),"silent local overlap");
        });
        await("eco-tail-released",()->deck(tail)==null&&Playback.playing()&&current()==b);
        Fixtures.network=1;Fixtures.ramFormat="mp3";
        int initial=callsTo("/get-file-info");
        try{
            ui(()->{
                put("preload","1");put("offline","0");
                Core.select(Arrays.asList(b,c),0,false);
            });
            await("eco-mobile-start",()->current()==b&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>2300);
            ui(()->{
                expect(deck(next)==null&&callsTo("/get-file-info")==initial,"early mobile read");
                Playback.seek(139500);
            });
            await("eco-mobile-wifi-only",()->!Playback.waiting()&&Playback.elapsed()>140200);
            ui(()->{
                expect(deck(next)==null&&callsTo("/get-file-info")==initial,"preload despite wifi-only");
                put("wifi","0");Playback.self.option("wifi");
            });
            await("eco-next-prepared",()->deck(next)!=null&&deck(next).ready);
            ui(()->{
                put("fade","0");Playback.self.option("fade");
                expect(deck(next)==null,"disabled fade kept its decoder");
                Playback.seek(131000);
                put("fade","6");Playback.self.option("fade");
            });
            await("eco-rearmed",()->!Playback.waiting()&&Playback.elapsed()<138000);
            new ScreenOffChecks(this,main,this::note).whileAsleep(()->{
                ui(()->Playback.seek(139000));
                await("eco-screen-off-overlap",()->current()==c&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
                ui(()->{
                    expect(Playback.self.lastOverlapMs>0&&deck(tail)!=null&&deck(tail).track==b&&deck(front).track==c,
                        "stream fell back to hard cut");
                    expect(!deck(front).local&&deck(front).media.isPlaying()&&deck(tail).media.isPlaying(),"silent network overlap");
                    expect(deck(front).label.startsWith("MP3")&&on("eco")&&!on("savePrefetch"),"wrong test conditions");
                });
            });
            note("eco-mp3-both-decoders-playing-in-background");
        }finally{Fixtures.network=2;Fixtures.ramFormat="";}
    }
    private void smartPreload()throws Exception{
        String testUrl="https://audio.invalid/test.flac";
        try{Net.range(testUrl,0,8192);throw new AssertionError("over-budget metadata");}
        catch(IOException expected){expect("header range".equals(expected.getMessage()),"wrong metadata limit");}
        for(int[] probe:new int[][]{{0,131073},{-1,65536},{65536,65536},{9000,9800}}){
            try{Net.prefix(testUrl,probe[0],probe[1]);throw new AssertionError("unbounded preview");}
            catch(IOException expected){expect("audio prefix".equals(expected.getMessage()),"wrong preview limit");}
        }
        javax.net.ssl.HttpsURLConnection resumed=Net.prefix(testUrl,8192,65536);
        try{
            expect("bytes=8192-65535".equals(resumed.getRequestProperty("Range"))&&
                "identity".equals(resumed.getRequestProperty("Accept-Encoding"))&&
                resumed.getHeaderField("Content-Range").startsWith("bytes 8192-65535/"),"resumed prefix");
        }finally{resumed.disconnect();}
        note("wire-header-and-resumed-prefix-bounds");
        java.lang.reflect.Field next=Playback.class.getDeclaredField("next");
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        next.setAccessible(true);front.setAccessible(true);
        java.lang.reflect.Field looper=Playback.class.getDeclaredField("h");
        java.lang.reflect.Field expiry=Playback.class.getDeclaredField("expireNext");
        looper.setAccessible(true);expiry.setAccessible(true);
        long seed=910000000L+System.currentTimeMillis()%70000000L;
        String uri="content://app.local.yandexmusicbld.qa/1";
        Track local=new Track(uri,"Начало","Тест",uri,"","WAV",150000);
        try{
            for(int network:new int[]{2,1}){
                String kind=network==2?"wifi":"mobile";
                Fixtures.network=network;
                Fixtures.previewRanges.clear();Fixtures.previewBytes.set(0);Fixtures.tracePrefix=true;
                Track remote=new Track(String.valueOf(seed+network),"Следующий","Тест","remote:","","",45000);
                int initial=callsTo("/get-file-info"),budget=network*RangeFile.BLOCK;
                ui(()->{
                    put("private","1");put("quality","lossless");put("preload","1");put("speed","100");
                    put("eco","0");put("fade","0");put("offline","0");put("repeat","0");put("shuffle","0");
                    put("wifi","1");put("autonext","1");put("musicCache",network==2?"1":"0");
                    Core.select(Arrays.asList(local,remote),0,false);
                });
                await(kind+"-active",()->Playback.playing()&&!Playback.waiting()&&current()==local&&Playback.elapsed()>200);
                if(network==1){
                    await("wifi-only-on-mobile",()->Playback.elapsed()>5500);
                    expect(callsTo("/get-file-info")==initial&&Fixtures.previewRanges.isEmpty(),"mobile bypassed Wi-Fi only");
                    ui(()->{put("wifi","0");Playback.self.option("wifi");});
                }
                // The last read increments previewBytes before the worker
                // parks its response and publishes the completed prefix.
                await(kind+"-prefix",()->Fixtures.previewBytes.get()>=budget&&deck(next)!=null&&
                    deck(next).track==remote&&deck(next).hasPrefix());
                expect(Fixtures.previewBytes.get()==budget&&Fixtures.previewRanges.size()==1&&
                    ("0-"+(budget-1)).equals(Fixtures.previewRanges.get(0)),"unbounded preview "+Fixtures.previewRanges);
                if(network==2)parkedWifiPrefix(front,next,initial,budget);
                AtomicReference<Deck> lead=new AtomicReference<>();
                Handler handler=(Handler)looper.get(Playback.self);
                Runnable expire=(Runnable)expiry.get(Playback.self);
                ui(()->{
                    expect(current()==local,"wrong first track");lead.set(deck(next));
                    Playback.timer(30);Playback.timer(0);
                    put("fade","3");Playback.self.option("fade");
                    put("fade","0");Playback.self.option("fade");
                    expect(deck(next)==lead.get()&&lead.get().hasPrefix(),"timer or fade discarded the pending prefix");
                    Core.enqueue(remote,false);
                    expect(deck(next)==lead.get()&&lead.get().hasPrefix(),"append discarded the pending prefix");
                    expect(Playback.duration()-Playback.elapsed()>35000,"preview started too late");
                    Playback.seek(18000);
                });
                await(kind+"-after-seek",()->Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>=18000);
                ui(()->{
                    expect(deck(next)==lead.get(),"seek discarded the pending track");
                    Playback service=Playback.self;
                    Deck before=deck(front);
                    // This is a real underrun position, beyond the startup grace
                    // period. No bytes are in flight for the completed prefix.
                    expect(before.ready&&Playback.elapsed()>1000,"buffering during startup");
                    before.buffering=true;service.buffered(before);
                    expect(Playback.waiting()&&deck(next)==lead.get()&&lead.get().hasPrefix(),
                        "buffering discarded the completed prefix");
                    before.buffering=false;service.buffered(before);
                    expect(!Playback.waiting()&&deck(front)==before&&deck(next)==lead.get()&&lead.get().hasPrefix(),
                        "buffer recovery replaced a source");
                    expect(callsTo("/get-file-info")==initial+1&&Fixtures.previewBytes.get()==budget&&
                        Fixtures.previewRanges.equals(Collections.singletonList("0-"+(budget-1))),
                        "buffer recovery restarted the preview");
                    service.focusChanged(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                    service.focusChanged(android.media.AudioManager.AUDIOFOCUS_GAIN);
                    expect(deck(next)==lead.get()&&deck(front)==before&&Playback.playing(),"lost stream after focus gain");
                    service.pause();
                    Core.removeQueued(queue.get(2),2);
                    expect(deck(next)==lead.get()&&lead.get().hasPrefix(),"paused edit discarded the pending prefix");
                    service.focusDenied();
                    expect(deck(front)==before&&!Playback.playing()&&before.ready,"focus denial dropped decoder");
                    if(Build.VERSION.SDK_INT>=29)expect(handler.hasCallbacks(expire),"no expiry after focus denial");
                    service.resume();
                    if(Build.VERSION.SDK_INT>=29)expect(!handler.hasCallbacks(expire),"expiry survived successful resume");
                    expect(deck(next)==lead.get()&&deck(front)==before&&Playback.playing()&&Playback.error.isEmpty(),"cold retry after focus");
                });
                note(kind+"-pause-preserved-both-sources");
                long start=SystemClock.elapsedRealtime();
                ui(()->{
                    Playback.self.step("next");
                    expect(deck(front)==lead.get()&&current()==remote,"prefix lost on skip");
                });
                await(kind+"-instant-skip",()->current()==remote&&deck(front)==lead.get()&&
                    Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
                note("early-handoff-"+kind+"-ms="+(SystemClock.elapsedRealtime()-start));
                AtomicInteger resumedAt=new AtomicInteger();
                ui(()->{
                    Deck active=deck(front);
                    expect(active.reusedPrefix&&active.cache!=null&&active.cache.persistent()==(network==2),"wrong replay buffer");
                    Playback.self.focusChanged(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                    Playback.self.focusChanged(android.media.AudioManager.AUDIOFOCUS_GAIN);
                    resumedAt.set(Playback.elapsed());
                });
                await(kind+"-clock-after-rapid-focus-gain",()->deck(front)==lead.get()&&Playback.playing()
                    &&!Playback.waiting()&&Playback.elapsed()>=resumedAt.get()+350);
                await(kind+"-resumed-at-first-missing-byte",()->Fixtures.previewRanges.contains(budget+"--1"));
                expect(callsTo("/get-file-info")==initial+1&&!Fixtures.previewRanges.contains("0--1"),
                    "duplicate start of track "+Fixtures.previewRanges);
                note(kind+"-buffer-recovery-kept-prefix-and-offset");
                note(kind+"-single-source-prefix-bytes="+budget);
                File saved=savedTrack(remote);
                try{
                    boolean paused=network==1;
                    AtomicInteger cursor=new AtomicInteger();
                    long bytes=saved.length();
                    ui(()->{
                        Deck stream=deck(front);
                        Offline.completed(Net.uid(),remote.id,bytes);
                        expect(deck(front)==stream&&!stream.local,"completed download interrupted an active stream");
                        if(paused)Playback.self.pause();
                        cursor.set(Playback.elapsed());
                        if(paused){
                            put("offline","1");Playback.self.option("offline");
                        }else{
                            expect(stream.cache!=null&&stream.url.startsWith("https://"),"stream recovery prerequisite");
                            Playback.self.decoderError(stream,1,-1004);
                        }
                        expect(deck(front)!=stream&&stream.media==null&&stream.cache==null,"offline retained network source");
                    });
                    await(kind+(paused?"-offline":"-io-retry")+"-uses-completed-file",()->current()==remote&&deck(front)!=null&&
                        deck(front).local&&"offline".equals(deck(front).medium)&&!Playback.waiting()&&
                        Playback.playing()!=paused&&Playback.elapsed()>=Math.max(0,cursor.get()-1200));
                    expect(callsTo("/get-file-info")==initial+1,"offline began another URL request");
                    if(!paused){
                        ui(()->{put("offline","1");Playback.self.option("offline");Core.enqueue(local,false);});
                        await(kind+"-next-local-ready",()->deck(next)!=null&&deck(next).ready&&deck(next).local);
                        ui(()->{
                            Deck prepared=deck(next);
                            Playback.self.pause();
                            Core.enqueue(local,false);
                            expect(deck(next)==prepared&&prepared.ready,"append reopened the saved decoder");
                            Core.enqueue(local,true);
                            expect(deck(next)==null&&prepared.media==null,"new occurrence kept stale decoder");
                        });
                    }
                }finally{
                    if(!saved.delete())throw new AssertionError("offline fixture cleanup");
                    ui(()->{put("offline","0");Playback.self.option("offline");Offline.refresh();});
                }
                if(network==2)wifiOnlyNext(local,seed+3,front,next);
            }
        }finally{
            Fixtures.tracePrefix=false;Fixtures.network=2;
            ui(()->{put("wifi","0");put("musicCache","1");put("preload","0");});
        }
    }
    private void wifiOnlyNext(Track local,long id,java.lang.reflect.Field front,java.lang.reflect.Field next){
        Track remote=new Track(Long.toString(id),"После смены сети","Тест","remote:","","",45000);
        int lookups=callsTo("/get-file-info"),blocked=Fixtures.blockedStreamReads.get();
        Fixtures.network=2;Fixtures.blockedStream=remote.id;
        Fixtures.previewRanges.clear();Fixtures.previewBytes.set(0);Fixtures.tracePrefix=true;
        try{
            ui(()->{
                put("preload","0");put("wifi","1");put("musicCache","0");
                Core.select(Arrays.asList(local,remote),0,false);
            });
            await("wifi-only-local-start",()->current()==local&&deck(front)!=null&&deck(front).track==local&&
                Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            ui(()->{
                Playback.seek(Playback.duration()-13000);
                put("preload","1");Playback.self.option("preload");
            });
            await("wifi-only-next-url-pending",()->Fixtures.blockedStreamReads.get()>blocked&&
                deck(next)!=null&&deck(next).track==remote&&!deck(next).prefixOnly()&&"stream".equals(deck(next).medium));
            // Move away from natural completion without cancelling the same
            // pending decoder. Change transport before the URL is released,
            // without notifying Playback.networkChanged on the UI looper.
            AtomicReference<Deck> active=new AtomicReference<>(),pending=new AtomicReference<>();
            ui(()->{active.set(deck(front));pending.set(deck(next));Playback.seek(18000);});
            await("wifi-only-away-from-end",()->!Playback.waiting()&&Playback.duration()-Playback.elapsed()>35000);
            ui(()->{
                expect(deck(next)==pending.get()&&pending.get().opening()&&on("wifi"),"lost blocked Wi-Fi lookup");
                Fixtures.network=1;Fixtures.blockedStream="";
            });
            await("wifi-only-next-result",()->deck(next)==null||!Fixtures.previewRanges.isEmpty()||pending.get().ready);
            ui(()->{
                expect(deck(next)==null&&!pending.get().opening()&&"https://audio.invalid/test.flac".equals(pending.get().url)&&
                    Fixtures.previewRanges.isEmpty()&&
                    Fixtures.previewBytes.get()==0&&callsTo("/get-file-info")==lookups+1,
                    "speculative audio opened on mobile before network callback");
                expect(deck(front)==active.get()&&current()==local&&Playback.playing()&&!Playback.waiting()&&
                    Playback.error.isEmpty(),"network policy interrupted current playback");
                Playback.self.networkChanged(1);
                Playback.self.step("next");
            });
            await("wifi-only-manual-mobile-play",()->current()==remote&&deck(front)!=null&&deck(front).track==remote&&
                !Playback.waiting()&&Playback.playing()&&Playback.elapsed()>0);
            expect(Fixtures.previewRanges.contains("0--1")&&callsTo("/get-file-info")==lookups+2,
                "manual playback did not open a single fresh mobile source");
        }finally{
            Fixtures.blockedStream="";Fixtures.network=2;
            ui(()->{Playback.self.pause();put("preload","0");Playback.self.option("preload");});
        }
    }
    private void parkedWifiPrefix(java.lang.reflect.Field front,java.lang.reflect.Field next,int initial,int budget){
        AtomicReference<Deck> active=new AtomicReference<>(),parked=new AtomicReference<>();
        try{
            ui(()->{
                active.set(deck(front));parked.set(deck(next));
                expect(on("wifi")&&parked.get().hasPrefix(),"missing Wi-Fi prefix");
                for(int network:new int[]{PrefetchNetwork.NONE,PrefetchNetwork.OTHER,PrefetchNetwork.NONE}){
                    Fixtures.network=network;Playback.self.networkChanged(network);
                    expect(deck(next)==parked.get()&&parked.get().hasPrefix()&&parked.get().media==null,
                        "temporary network change discarded or opened the parked prefix");
                }
                // Cross the decoder deadline without an allowed transport.
                Playback.seek(Playback.duration()-11000);
            });
            await("wifi-prefix-near-end",()->!Playback.waiting()&&Playback.duration()-Playback.elapsed()<13000);
            ui(()->{
                expect(deck(front)==active.get()&&deck(next)==parked.get()&&parked.get().hasPrefix()
                    &&parked.get().media==null&&Playback.playing(),"prefix promoted while disconnected");
                Playback.seek(9000);
            });
            await("wifi-prefix-away-from-end",()->!Playback.waiting()&&Playback.duration()-Playback.elapsed()>35000);
            ui(()->{
                Fixtures.network=PrefetchNetwork.WIFI;Playback.self.networkChanged(Fixtures.network);
                expect(deck(next)==parked.get()&&parked.get().hasPrefix()&&deck(front)==active.get()
                    &&callsTo("/get-file-info")==initial+1&&Fixtures.previewBytes.get()==budget
                    &&Fixtures.previewRanges.equals(Collections.singletonList("0-"+(budget-1))),
                    "Wi-Fi return started a duplicate request");
            });
            note("wifi-prefix-preserved-through-temporary-outage");
        }finally{Fixtures.network=PrefetchNetwork.WIFI;}
    }
    private void prefixHandoff(int target)throws Exception{
        boolean hotspot=target==PrefetchNetwork.METERED_WIFI;
        String medium=hotspot?"metered-wifi":"mobile";
        ui(()->put("wifi",hotspot?"1":"0"));
        long id=680000000L+System.currentTimeMillis()%20000000L;
        Track song=new Track(Long.toString(id),"Следующий","Тест","remote:","","",45000);
        int block=RangeFile.BLOCK,lookups=callsTo("/get-file-info"),blocked=Fixtures.blockedStreamReads.get();
        Fixtures.network=2;Fixtures.blockedStream=song.id;
        Fixtures.previewRanges.clear();Fixtures.previewBytes.set(0);Fixtures.tracePrefix=true;
        AudioLead lead=new AudioLead(song,"lossless",Net.epoch,2*block,PlayTiming.flow());
        try{
            await("wifi-prefix-lookup-pending",()->Fixtures.blockedStreamReads.get()>blocked);
            Fixtures.network=target;Fixtures.blockedStream="";
            await(medium+"-prefix-ready",lead::hasPrefix);
            expect(Fixtures.previewBytes.get()==block&&Fixtures.previewRanges.equals(Collections.singletonList("0-"+(block-1))),
                "Wi-Fi budget leaked onto "+medium+" "+Fixtures.previewRanges);
            expect(lead.take()!=null,"lost source on "+medium+" handoff");
            try(StreamCache source=lead.transfer()){
                byte[] first=new byte[block];
                expect(source!=null&&source.readAt(0,first,0,block)==block&&Fixtures.previewRanges.size()==1,
                    "downloaded first block twice");
                expect(source.readAt(block,first,0,1)==1&&Fixtures.previewRanges.size()==2&&
                    Fixtures.previewRanges.get(1).equals(block+"--1")&&callsTo("/get-file-info")==lookups+1,
                    "wrong "+medium+" resume offset "+Fixtures.previewRanges);
            }
            note("wifi-to-"+medium+"-prefix-reused");
        }finally{
            lead.cancel();Fixtures.blockedStream="";Fixtures.network=2;Fixtures.tracePrefix=false;
            ui(()->put("wifi","0"));
        }
    }
    private void cacheHandoff(long seed,java.lang.reflect.Field front)throws Exception{
        java.lang.reflect.Field next=Playback.class.getDeclaredField("next");
        next.setAccessible(true);
        String uri="content://app.local.yandexmusicbld.qa/1";
        Track start=new Track(uri,"Начало","Тест",uri,"","WAV",150000);
        Track moved=new Track(String.valueOf(seed),"Перенос","Тест","remote:","","",45000);
        Track upgraded=new Track(String.valueOf(seed+1),"Качество","Тест","remote:","","",45000);
        File cached=StreamCache.file(moved,"lossless"),mp3=StreamCache.file(upgraded,"normal");
        File saved=savedTrack(moved);
        SharedPreferences original=prefs;
        List<File> owned=new ArrayList<>(Collections.singletonList(saved));
        int queries=callsTo("/get-file-info"),opens=Fixtures.audioOpens.get();
        try{
            cached.getParentFile().mkdirs();
            expect(!cached.exists()&&saved.renameTo(cached),"unique FLAC cache fixture");owned.add(cached);
            expect(mp3.createNewFile(),"unique MP3 cache fixture");owned.add(mp3);
            try(InputStream in=app.getAssets().open("test.mp3");OutputStream out=new FileOutputStream(mp3)){
                byte[] buffer=new byte[32768];
                for(int n;(n=in.read(buffer))>0;)out.write(buffer,0,n);
            }
            ui(()->{
                put("musicCache","1");put("private","1");put("autonext","1");
                Offline.streamChanged();
                Core.select(Arrays.asList(start,moved,upgraded),0,false);
            });
            await("cache-handoff-start",()->current()==start&&Playback.playing()&&!Playback.waiting()&&Offline.localSource(moved));
            // StreamCache.label is read after the worker selects the cache
            // path. Move it at that exact point, delaying the UI callback.
            String key="cached."+Net.uid()+"."+moved.id+"-lossless";
            ui(()->{
                prefs=(SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(Smoke.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},(proxy,method,args)->{
                        if("getString".equals(method.getName())&&key.equals(args[0]))
                            expect(cached.renameTo(saved),"cache promotion");
                        return method.invoke(original,args);
                    });
                Playback.self.step("next");
            });
            await("cache-renamed-during-bind",()->current()==moved&&Playback.playing()&&!Playback.waiting()
                &&"offline".equals(deck(front).medium)&&Playback.elapsed()>0);
            long bytes=saved.length();
            ui(()->{
                prefs=original;
                Deck active=deck(front);
                Offline.completed(Net.uid(),moved.id,bytes);
                expect(active==deck(front),"late callback reopened the promoted file");
                put("quality","normal");put("preload","1");Playback.self.option("preload");
            });
            await("cached-mp3-primed",()->deck(next)!=null&&deck(next).ready&&"cache".equals(deck(next).medium)
                &&deck(next).label.startsWith("MP3"));
            ui(()->{
                Deck prepared=deck(next);
                Playback.removedDownload("");
                expect(prepared==deck(next)&&prepared.ready,"clearing downloads dropped cached decoder");
            });
            note("clear-keeps-primed-cache");
            File flac=savedTrack(upgraded);owned.add(flac);
            long size=flac.length();
            ui(()->{
                Deck active=deck(front),pending=deck(next);
                Offline.completed(Net.uid(),upgraded.id,size);
                expect(active==deck(front)&&Playback.playing()&&pending!=deck(next),"wrong decoder replaced");
            });
            await("downloaded-flac-primed",()->deck(next)!=null&&deck(next).ready&&"offline".equals(deck(next).medium)
                &&deck(next).label.startsWith("FLAC"));
            // Delete only this test's saved copy. The same song still has a
            // valid MP3 in the playback cache and must not go to the network.
            expect(flac.delete(),"remove prepared FLAC fixture");
            ui(()->{
                Deck active=deck(front),prepared=deck(next);
                Offline.removed(Net.uid(),upgraded.id);
                expect(active==deck(front)&&Playback.playing()&&prepared!=deck(next),"deleted FLAC still queued");
            });
            await("removed-flac-back-to-cache",()->deck(next)!=null&&deck(next).ready&&
                "cache".equals(deck(next).medium)&&deck(next).label.startsWith("MP3"));
            expect(savedTrack(upgraded).equals(flac),"restored FLAC fixture path");
            ui(()->Offline.completed(Net.uid(),upgraded.id,size));
            await("restored-flac-primed",()->deck(next)!=null&&deck(next).ready&&
                "offline".equals(deck(next).medium)&&deck(next).label.startsWith("FLAC"));
            ui(()->{
                Deck prepared=deck(next);
                Playback.self.step("next");
                expect(deck(front)==prepared&&current()==upgraded&&Playback.playing(),"lost FLAC on Next");
            });
            expect(callsTo("/get-file-info")==queries&&Fixtures.audioOpens.get()==opens,"network used for cache handoff");
        }finally{
            ui(()->{prefs=original;if(Playback.self!=null)Playback.self.pause();});
            for(File file:owned)file.delete();
            ui(Offline::refresh);
        }
    }
    // A real private file and MediaPlayer are used throughout. The only
    // artificial waits are at the HTTP headers, first read and rename.
    // Completing a download must not interrupt a playing or paused decoder.
    // When the user loops the song the now-durable file should win.
    private void repeatSaved(long seed,java.lang.reflect.Field front)throws Exception{
        java.lang.reflect.Field listen=Playback.class.getDeclaredField("listen");
        listen.setAccessible(true);
        Track song=new Track(String.valueOf(seed),"Повтор","Файл","remote:","","",45000);
        File saved=null;
        try{
            ui(()->Core.select(Collections.singletonList(song),0,false));
            await("repeat-live-stream",()->current()==song&&deck(front)!=null&&"stream".equals(deck(front).medium)&&
                    Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            saved=savedTrack(song);
            long bytes=saved.length();
            int lookups=callsTo("/get-file-info");
            ui(()->{
                Deck original=deck(front);
                Offline.completed(Net.uid(),song.id,bytes);
                expect(original.restartFallback()!=null,"repeat does not prefer the file");
                Transfers.erase(song,Net.uid());
                // The worker can remove the file while its callback still
                // waits on this same looper. Repeating must keep the deck.
                expect(original.restartFallback()==null,"repeat selected a file being erased");
                put("repeat","all");Playback.self.step("next");put("repeat","0");
                expect(original==deck(front)&&original.seekAt>0,"repeat abandoned the active decoder");
                // Simulate the old completion delivered before SeekComplete.
                original.completed(original.media);
                expect(Playback.playing()&&deck(front)==original,"stale completion stopped the rewind");
                Playback.self.pause();
            });
            await("rewind-paused-during-removal",()->!Offline.saved(song)&&!Playback.playing()&&
                    deck(front)!=null&&!deck(front).media.isPlaying()&&deck(front).seekAt==0);
            expect(callsTo("/get-file-info")==lookups,"repeat reloaded the deleted file");
            saved=savedTrack(song);
            ui(()->{
                Deck original=deck(front);
                Offline.completed(Net.uid(),song.id,bytes);
                expect(original==deck(front)&&!Playback.playing(),"download interrupted paused decoder");
                Playback.self.resume();
                expect(original==deck(front),"resume reopened the source");
            });
            await("repeat-live-resumed",()->Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            Object session=listen.get(Playback.self);
            expect(session!=null,"missing listen for repeated track");
            ui(()->{
                put("repeat","all");
                Playback.self.step("next");
                put("repeat","0");
            });
            await("repeat-loaded-file",()->current()==song&&deck(front)!=null&&deck(front).local&&
                    "offline".equals(deck(front).medium)&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            expect(callsTo("/get-file-info")==lookups,"repeat queried network despite download");
            expect(session==listen.get(Playback.self),"repeat submitted an unintended skip");
            note("download-keeps-paused-stream-and-wins-on-repeat");
        }finally{
            ui(()->{put("repeat","0");if(Playback.self!=null)Playback.self.pause();});
            if(saved!=null)ui(()->Transfers.erase(song,Net.uid()));
        }
        await("cleanup-repeated-download",()->!Offline.saved(song));
    }
    private void publicMusic()throws Exception{
        expect(Fixtures.user.equals(Net.uid())&&Build.VERSION.SDK_INT>=29&&
            main.checkSelfPermission("android.permission.INTERNET")!=0,"isolated MediaStore fixture required");
        Track one=library.lookup("2");
        String owner=Net.uid();
        ui(()->{
            prefs.edit().remove("saveCopies").apply();
            put("musicCache","0");put("saveLikes","0");put("preload","0");put("autonext","0");
            Fixtures.network=PrefetchNetwork.WIFI;
            expect(PublicAudio.shared(),"shared by default");
            Transfers.enqueue(Collections.singletonList(one),"lossless","likes");
        });
        await("public-finished",()->Transfers.left()==0&&Transfers.self==null&&Offline.saved(one));
        MusicFiles.Entry saved=MusicFiles.find(owner,one.id);
        expect(saved!=null&&!Transfers.file(one).exists(),"single MediaStore file");
        expect(saved.path.equals("Music/BLD/Likes/Lossless/")&&saved.name.endsWith(".flac")&&saved.bytes>0,"path and suffix");
        expect(MusicFiles.find("1234567890123",one.id)==null,"account scope");
        ArrayList<MusicFiles.Entry> entries=new ArrayList<>();
        MusicFiles.scan(owner,entries::add);
        expect(entries.size()==1&&entries.get(0).id==saved.id,"batch lookup");
        note("shared-index-"+saved.path+saved.bytes);
        int before=callsTo("/get-file-info");
        ui(()->{put("offline","1");Core.select(Collections.singletonList(one),0,false);});
        await("public-offline-playing",()->Playback.playing()&&Playback.elapsed()>250);
        expect(callsTo("/get-file-info")==before,"offline must not request stream");
        ui(()->Transfers.erase(one,owner));
        await("public-removed",()->!Offline.saved(one));
        expect(MusicFiles.find(owner,one.id)==null,"removed index");
        try(android.database.Cursor c=app.getContentResolver().query(saved.uri(),null,null,null,null)){
            expect(c==null||!c.moveToFirst(),"file still present");
        }
        note("public-delete-ok");
    }
    private void liveSave()throws Exception{
        expect(Fixtures.user.equals(Net.uid())&&
            (app.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_TEST_ONLY)!=0,"fixture required");
        await("live-save-idle",()->!Transfers.loading&&Transfers.self==null&&Transfers.left()==0&&Transfers.errors()==0);
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front"),data=StreamCache.class.getDeclaredField("data");
        front.setAccessible(true);data.setAccessible(true);
        String owner=Net.uid();
        Track song=new Track(Long.toString(System.currentTimeMillis()),"Во время прослушивания","Тест","remote:","","",45000);
        File saved=Transfers.file(song),part=new File(saved+".part"),meta=new File(saved+".meta");
        File cached=StreamCache.file(song,"lossless");
        expect(!saved.exists()&&!part.exists()&&!meta.exists()&&!cached.exists(),"live-save requires a fresh track");
        Fixtures.LiveSave live=new Fixtures.LiveSave(song.id);
        Fixtures.liveSave=live;
        int queries=callsTo("/get-file-info");
        try{
            ui(()->{
                Fixtures.network=PrefetchNetwork.WIFI;
                put("quality","lossless");put("musicCache","0");put("saveLikes","0");put("saveCopies","0");
                put("private","1");put("preload","0");put("autonext","0");put("repeat","0");put("shuffle","0");
                Core.select(Collections.singletonList(song),0,false);
            });
            AtomicReference<Deck> active=new AtomicReference<>();
            await("live-save-stream-playing",()->{
                Deck d=deck(front);
                if(current()!=song||d==null||d.track!=song||Playback.waiting()||!Playback.playing()||Playback.elapsed()<350)return false;
                expect(d.media.isPlaying()&&"stream".equals(d.medium)&&d.url.equals(live.url)&&d.label.startsWith("FLAC")
                    &&d.cache!=null&&!d.cache.persistent()&&!d.cache.usingDownload()&&d.knownDuration>44000,
                    "expected an uncached FLAC stream");
                active.set(d);return true;
            });
            Deck original=active.get();
            android.media.MediaPlayer player=original.media;
            StreamCache stream=original.cache;
            RangeFile ranges=(RangeFile)data.get(stream);
            int flow=original.flow,revision=original.seekRevision,opens=live.opens.get(),reads=live.reads.get();
            expect(stream.flow==flow&&opens>0&&reads>0&&callsTo("/get-file-info")==queries+1,"stream fixture unused");
            live.stream=stream;
            ui(()->Transfers.enqueue(Collections.singletonList(song),"lossless"));
            await("live-save-transfer-complete",()->{
                expect(Transfers.errors()==0&&deck(front)==original,"save failed or restarted playback");
                return !Transfers.pending(song)&&Offline.saved(song);
            });
            expect(stream.usingDownload()&&saved.length()==stream.getSize()&&!part.exists()&&!meta.exists()&&!cached.exists()
                &&live.opens.get()>opens&&live.reads.get()>reads&&callsTo("/get-file-info")==queries+2,
                "transfer did not hand the complete file to the active stream");
            int opened=live.opens.get(),read=live.reads.get(),target=original.knownDuration-7000;
            long before;
            synchronized(ranges){before=ranges.savedBytes();}
            ui(()->{
                expect(deck(front)==original&&original.media==player&&player.isPlaying()&&original.seekRevision==revision
                    &&original.cache==stream&&stream.flow==flow&&stream.usingDownload(),"changed decoder during download");
                Playback.seek(target);
            });
            await("live-save-playing-near-end",()->{
                expect(current()==song&&deck(front)==original&&original.media==player&&original.cache==stream
                    &&original.flow==flow&&stream.flow==flow&&stream.usingDownload(),"seek reopened the stream");
                return original.seekRevision>revision&&!Playback.waiting()&&Playback.playing()&&player.isPlaying()
                    &&Playback.elapsed()>=target+500;
            });
            long after;
            synchronized(ranges){after=ranges.savedBytes();}
            // Some platform extractors can buffer the complete small QA asset.
            // Independently verify that the same source now reads from the file.
            byte[] last=new byte[1];
            try(RandomAccessFile file=new RandomAccessFile(saved,"r")){
                file.seek(file.length()-1);
                expect(stream.readAt(file.length()-1,last,0,1)==1&&last[0]==file.readByte(),"saved byte mismatch");
            }
            synchronized(ranges){expect(ranges.savedBytes()>after,"source did not read the pinned file");}
            expect(live.late.get()==0&&live.opens.get()==opened&&live.reads.get()==read&&callsTo("/get-file-info")==queries+2,
                "HTTP activity after handoff");
            note("live-save-flow="+flow+" file-bytes="+saved.length()+" seek-read-bytes="+(after-before)+" http-after=0");
        }finally{
            Fixtures.liveSave=null;
            ui(()->{
                if(Playback.self!=null&&current()==song){Playback.self.pause();Playback.self.drop();}
                if(!Transfers.remove(song,false)&&!Transfers.remove(song,true))Transfers.discard(song);
                Transfers.erase(song,owner);
                put("musicCache","1");
            });
            await("live-save-cleanup",()->!Transfers.pending(song)&&!Offline.saved(song)&&!saved.exists()&&!part.exists()&&!meta.exists());
            expect(!cached.exists()&&DownloadStore.label(owner,song.id).isEmpty(),"leftover live-save file or label");
        }
    }
    private void fileHandoff()throws Exception{
        expect(Fixtures.user.equals(Net.uid())&&
            (app.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_TEST_ONLY)!=0,"fixture required");
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        front.setAccessible(true);
        long seed=780000000L+System.currentTimeMillis()%60000000L;
        ui(()->{
            put("preload","0");put("autonext","0");put("repeat","0");put("speed","100");
            put("quality","lossless");put("shuffle","0");put("fade","0");put("offline","0");
            put("wifi","0");put("saveLikes","0");put("saveCopies","0");put("musicCache","0");put("private","0");
            Fixtures.network=2;
        });
        repeatSaved(++seed,front);
        for(String phase:new String[]{"headers","open"}){
            Track song=new Track(String.valueOf(++seed),"Тест","Сеть","remote:","","",45000);
            boolean pause="open".equals(phase);
            Fixtures.audioStall=new CountDownLatch(1);
            Fixtures.disconnected=new CountDownLatch(1);
            Fixtures.disconnectOnMain=false;Fixtures.stallPhase=phase;Fixtures.stallTrack=song.id;
            File saved=null;
            int queries=callsTo("/get-file-info");
            try{
                ui(()->Core.select(Collections.singletonList(song),0,false));
                await("blocked-"+phase,()->Fixtures.audioStall.getCount()==0&&deck(front)!=null&&
                    deck(front).track==song&&"stream".equals(deck(front).medium)&&!deck(front).ready);
                saved=savedTrack(song);
                long size=saved.length();
                ui(()->{
                    Playback.seek(12000);
                    if(pause)Playback.self.pause();
                    Deck before=deck(front);
                    Offline.completed(Net.uid(),song.id,size);
                    expect(deck(front)!=before&&Playback.playing()!=pause&&Playback.elapsed()==12000,"late handoff lost intent");
                });
                await("switched-from-"+phase,()->Fixtures.disconnected.getCount()==0&&!Playback.waiting()&&
                    deck(front)!=null&&deck(front).local&&"offline".equals(deck(front).medium)&&
                    Playback.playing()!=pause&&Playback.elapsed()>=(pause?10500:12001));
                expect(!Fixtures.disconnectOnMain&&callsTo("/get-file-info")==queries+1,"duplicate source or network on UI");
                if(!pause){
                    ui(()->{
                        Deck playing=deck(front);
                        put("repeat","all");
                        Playback.self.step("next");
                        expect(deck(front)==playing&&Playback.playing(),"single-item loop reopened the decoder");
                        put("repeat","0");
                    });
                    await("loop-on-same-decoder",()->Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0&&Playback.elapsed()<9000);
                }
                ui(()->Playback.self.pause());
            }finally{
                Fixtures.disconnected.countDown();Fixtures.stallTrack="";
                Fixtures.audioStall=null;Fixtures.disconnected=null;
                if(saved!=null)ui(()->Transfers.erase(song,Net.uid()));
            }
            await("cleanup-"+phase,()->!Offline.saved(song));
        }
        await("queue-idle",()->!Transfers.loading&&Transfers.self==null&&Transfers.left()==0);
        for(boolean erase:new boolean[]{false,true}){
            Track song=new Track(String.valueOf(++seed),"Тест","Файл","remote:","","",45000);
            String owner=Net.uid();File audio=Transfers.file(song);
            expect(!audio.exists(),"test file already present");
            String phase=erase?"erase":"keep";
            Fixtures.publishedFile=new CountDownLatch(1);
            Fixtures.finishDownload=new CountDownLatch(1);
            try{
                ui(()->{
                    put("offline","0");
                    Transfers.enqueue(Collections.singletonList(song),"lossless");
                });
                await("renamed-"+phase,()->Fixtures.publishedFile.getCount()==0);
                expect(audio.length()>0,"file not durable at disconnect");
                ui(()->{
                    put("offline","1");Transfers.policyChanged();
                    expect(Transfers.self==null,"transfer still active");
                    if(erase)Transfers.erase(song,owner);
                });
                Fixtures.finishDownload.countDown();
                await("offline-queue-"+phase,()->!Transfers.pending(song)&&Transfers.left()==0);
                if(!erase){
                    await("offline-file-visible",()->Offline.saved(song)&&Offline.localSource(song));
                    expect(Transfers.saved(song),"completed file lost");
                    ui(()->Transfers.erase(song,owner));
                }
                await("offline-index-cleared-"+phase,()->!Offline.saved(song));
                java.lang.reflect.Field w=Transfers.class.getDeclaredField("worker");
                w.setAccessible(true);
                ((ExecutorService)w.get(null)).submit(()->{}).get(25,TimeUnit.SECONDS);
                ui(()->expect(!Offline.saved(song)&&!Transfers.pending(song),"index resurrected"));
                expect(!audio.exists()&&DownloadStore.label(owner,song.id).isEmpty(),"removed file or format resurrected");
            }finally{
                Fixtures.finishDownload.countDown();
                Fixtures.publishedFile=null;Fixtures.finishDownload=null;
                ui(()->put("offline","0"));
            }
        }
        note("completed-file-preempts-stalled-network-and-survives-offline");
        cacheHandoff(seed+1,front);
    }
    private void homeTitleSkips(Track previous,Track other){
        AtomicReference<TrackName> retained=new AtomicReference<>();
        AtomicReference<Float> original=new AtomicReference<>();
        await("home-skip-title-ready",()->find(main.root,previous.title) instanceof TrackName&&
            find(main.root,previous.title).getWidth()>0);
        ui(()->{
            TrackName title=(TrackName)find(main.root,previous.title);
            retained.set(title);original.set(title.getTextSize());
            // Fit the unmarked title exactly, then reserve space for Explicit.
            // Generate the same words for both songs at this device's density.
            int space=title.getWidth()-2*(Art.dp(16)+Art.dp(5))-Art.dp(1);
            String words="i";
            while(words.length()<256&&title.getPaint().measureText(words)<=space)words+="i";
            Core.enqueue(new Track(other.id,words,"Другой","remote:","","",45000,"","","","",-1,1),false);
            Core.enqueue(new Track(previous.id,words,previous.artist,"remote:","","",45000),false);
            Playback.self.step("next");
        });
        await("home-explicit-title",()->current().id.equals(other.id)&&!Playback.waiting()&&
            described(main.root,"Открыть плеер. "+current().title)!=null);
        ui(()->{
            TrackName title=retained.get();
            expect(find(main.root,current().title)==title&&title.getTextSize()<original.get()&&
                title.getPaddingRight()>0&&title.getContentDescription().toString().contains("Explicit"),
                "reused title did not fit the warning");
            View quality=described(main.root,"Качество звука · ");
            if(quality!=null)expect(quality.performClick()&&main.capsule!=null,"stale quality action");
            Playback.self.step("next");
        });
        await("home-unmarked-title",()->current().id.equals(previous.id)&&!Playback.waiting()&&
            described(main.root,current().title+", Explicit")==null);
        ui(()->{
            TrackName title=retained.get();
            expect(find(main.root,current().title)==title&&title.getTextSize()==original.get()&&
                title.getPaddingRight()==0&&current().title.contentEquals(title.getContentDescription())&&main.capsule==null,
                "reused title kept previous size, warning or quality");
        });
    }
    private void doubleNextWhileWaiting(String tag,int before){
        AtomicReference<String> recent=new AtomicReference<>();
        ui(()->{
            expect(queue.size()==before,"delayed batch not appended");
            Playback.self.step("next");
            expect(Playback.waiting(),"wait for delayed batch");
            Playback.self.step("next");
            Journal.recent(recent::set);
        });
        Fixtures.continuationGate.countDown();
        await(tag+"-log",()->recent.get()!=null);
        // The journal is newest first. Stop at our first tap, excluding
        // any earlier requests regardless of the previous test run.
        int requests=0,steps=0;
        for(String row:recent.get().split("\n")){
            if(row.contains(" play_request next "))requests++;
            if(row.contains(" queue_step next ")&&++steps==2)break;
        }
        expect(steps==2&&requests==1,"duplicate Next reset timing: "+tag);
    }
    private void filteredWavePreload(long id,Track hidden,int count,String page,java.lang.reflect.Field front,java.lang.reflect.Field next){
        Track start=new Track(Long.toString(id),"Перед скрытым треком","Тест","remote:","","",45000);
        List<Track> initial=new ArrayList<>();
        initial.add(start);initial.addAll(Collections.nCopies(count,hidden));
        int successor=initial.size();
        int requests=callsTo(page);
        Fixtures.continuationGate=new CountDownLatch(1);
        ui(()->{
            put("session","test-session");put("private","0");put("family","1");put("preload","1");
            Core.select(initial,0,true,32000);
        });
        // A request made only at natural completion would leave Playback
        // waiting for this gate. It must start while the first song still plays.
        await("filtered-wave-early-request-"+count,()->callsTo(page)>requests);
        ui(()->{
            expect(queue.equals(initial)&&hidden.explicit&&current()==start&&index==0&&
                deck(front)!=null&&deck(front).track==start&&Playback.playing()&&!Playback.waiting()&&
                deck(next)==null&&callsTo(page)==requests+1,"filtered wave did not request ahead of playback");
            Fixtures.continuationGate.countDown();
        });
        await("filtered-wave-successor-"+count,()->current()!=start||queue.size()>successor&&deck(next)!=null);
        ui(()->{
            Deck prepared=deck(next);
            expect(current()==start&&index==0&&queue.size()>successor&&queue.subList(0,successor).equals(initial)&&
                prepared!=null&&prepared.track==queue.get(successor)&&
                !prepared.track.explicit&&"2".equals(prepared.track.id)&&!Fixtures.streamLookups.contains(hidden.id),
                "wave append moved playback or selected an explicit track");
            Playback.self.step("next");
            expect(index==successor&&deck(front)==prepared&&current()==prepared.track,"filtered skip discarded the successor");
        });
        await("filtered-wave-preloaded-handoff-"+count,()->index==successor&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
        expect(callsTo(page)==requests+1&&!Fixtures.streamLookups.contains(hidden.id),
            "filtered skip repeated the batch or resolved the hidden URL");
    }
    // The following prefix can legitimately start while UI and journal
    // assertions run. Require exactly one lookup per track, in queue order,
    // and allow at most the single upcoming track to have started.
    private void checkLookups(List<Track> songs,int played){
        List<String> seen=new ArrayList<>(Fixtures.streamLookups);
        expect(seen.size()>=played&&seen.size()<=played+1,"unexpected lookup count "+seen.size()+" for "+played);
        for(int i=0;i<seen.size();i++)
            expect(songs.get(i).id.equals(seen.get(i)),"duplicate or out of order lookup at "+i);
        note("ordered-lookups-"+played+"-ahead-"+(seen.size()-played));
    }
    private void transportChecks()throws Exception{
        java.lang.reflect.Field link=FirstWave.class.getDeclaredField("reservation");
        link.setAccessible(true);
        java.lang.reflect.Field next=Playback.class.getDeclaredField("next");
        java.lang.reflect.Field front=Playback.class.getDeclaredField("front");
        next.setAccessible(true);front.setAccessible(true);
        long seed=800000000L+System.currentTimeMillis()%90000000L;
        List<Track> songs=new ArrayList<>();
        for(int i=0;i<8;i++)songs.add(new Track(String.valueOf(seed+i),"Трек "+i,"Тест","remote:","","",45000));
        cacheSwap(new Track(String.valueOf(seed+9),"Тест","Кэш","remote:","","",45000));
        cancelBody(new Track(String.valueOf(seed+10),"Тест","Сеть","remote:","","",45000));
        Fixtures.streamLookups.clear();
        ui(()->{
            put("diagnostics","1");put("preload","0");put("autonext","1");put("repeat","0");put("speed","100");
            put("quality","lossless");put("shuffle","0");put("fade","0");
            put("eco","0");put("private","1");put("musicCache","1");put("offline","0");
            boolean cold=Playback.self==null;
            Core.select(songs,0,false);
            if(cold)try{
                expect(link.get(null)!=null,"missing cold link");
            }catch(IllegalAccessException error){throw new AssertionError(error);}
        });
        try{
            await("first-decoder",()->current()==songs.get(0)&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            expect(link.get(null)==null&&callsTo("/get-file-info")==1,"cold selection resolved twice");
            note("cold-play-single-lookup");
            await("first-wave-controls",()->main.strip!=null&&described(main.root,"Открыть плеер. Трек 0")!=null);
            AtomicReference<View> timeline=new AtomicReference<>(),brand=new AtomicReference<>();
            ui(()->{
                timeline.set(main.strip);brand.set(described(main.root,"Яндекс Музыка, альфа BLD"));
                expect(brand.get()!=null,"missing wordmark");
            });
            Fixtures.blockedStream=songs.get(1).id;
            ui(()->{
                Playback.seek(32000);
                put("preload","1");
                Playback.self.option("preload");
            });
            await("next-loading",()->Fixtures.blockedStreamReads.get()==1&&deck(next)!=null&&
                "stream".equals(deck(next).medium));
            ui(()->{
                Deck pending=deck(next);
                expect("stream".equals(pending.medium),"missing pending stream");
                Playback.removedDownload("");
                expect(deck(next)==pending&&pending.opening(),"clearing downloads restarted URL lookup");
            });
            note("clear-keeps-pending-url");
            AtomicReference<String> resumeLog=new AtomicReference<>();
            AtomicInteger resumedFlow=new AtomicInteger();
            ui(()->{
                Deck before=deck(next);
                Playback.self.step("next");
                expect(current()==songs.get(1)&&deck(front)==before&&Playback.waiting(),"reuse loading decoder");
                Playback.self.pause();
                Playback.self.resume();
                expect(Playback.playing()&&Playback.waiting()&&deck(front)==before,"reopened pending decoder on resume");
                resumedFlow.set(before.flow);
                Journal.recent(resumeLog::set);
            });
            Fixtures.blockedStream="";
            await("pending-handoff",()->current()==songs.get(1)&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            expect(Fixtures.blockedStreamReads.get()==1,"repeated URL lookup after clearing downloads");
            await("pending-resume-log",()->resumeLog.get()!=null);
            int attached=0;
            for(String row:resumeLog.get().split("\n")){
                if(row.contains(" play_request resume "))break;
                if(row.contains(" play_source resume ")&&row.contains(" flow="+resumedFlow.get()+" ")&&row.contains(" warm=0 "))attached++;
            }
            expect(attached==1,"missing cold resume assignment");
            await("title-after-skip",()->described(main.root,"Открыть плеер. Трек 1")!=null);
            ui(()->{
                expect(main.strip==timeline.get()&&brand.get().isAttachedToWindow(),"skip replaced the home page");
                expect(described(main.root,"Открыть плеер. Трек 0")==null,"stale track still shown");
            });
            checkLookups(songs,2);
            ui(()->Playback.seek(32500));
            await("next-ready",()->deck(next)!=null&&deck(next).ready);
            Fixtures.blockedStream=songs.get(3).id;
            ui(()->{
                Deck before=deck(next);
                Playback.self.step("next");
                expect(current()==songs.get(2)&&deck(front)==before&&Playback.playing(),"reuse prepared decoder");
            });
            await("ready-handoff",()->!Playback.waiting()&&Playback.elapsed()>0);
            checkLookups(songs,3);
            ui(()->Playback.self.step("next"));
            await("blocked-link",()->Fixtures.blockedStreamReads.get()==2&&current()==songs.get(3));
            checkLookups(songs,4);
            ui(()->Playback.self.step("next"));
            await("cancelled-link",()->Fixtures.cancelledStreamReads.get()==1&&current()==songs.get(4)&&Playback.playing()&&!Playback.waiting());
            Fixtures.blockedStream="";
            ui(()->{Playback.self.pause();put("preload","0");Playback.self.option("preload");});
            Fixtures.streamError=429;
            ui(()->Playback.self.step("next"));
            await("limit-no-retry",()->!Playback.error.isEmpty()&&!Playback.playing()&&Fixtures.blockedRequests.get()>0);
            expect(Fixtures.blockedRequests.get()==1,"repeated rate-limited link");
            Fixtures.streamError=0;
            ui(()->Playback.self.resume());
            await("resume-after-user-retry",()->current()==songs.get(5)&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0&&Playback.error.isEmpty());
            ui(()->{
                put("offline","1");Playback.self.option("offline");
                expect(!Playback.playing()||Offline.playable(current()),"blocked live stream in offline mode");
                put("offline","0");Playback.self.option("offline");Playback.self.pause();
            });
            note("primed-skips-recovery-and-offline");
            String page="/rotor/session/test-session/tracks";
            ui(()->{
                put("family","0");put("private","0");put("preload","1");put("wifi","0");
                put("session","test-session");put("station","");
                Core.select(Collections.singletonList(songs.get(6)),0,true,32000);
            });
            await("batch-before-end",()->queue.size()==5&&current()==songs.get(6)&&Playback.playing()
                &&!Playback.waiting()&&deck(next)!=null);
            expect(callsTo(page)==1,"one early batch");
            ui(()->{
                Deck before=deck(next);
                Playback.self.step("next");
                expect(index==1&&before==deck(front),"reuse primed track of following batch");
            });
            await("next-batch-playing",()->index==1&&Playback.playing()&&!Playback.waiting());
            Fixtures.continuationGate=new CountDownLatch(1);
            ui(()->Core.select(Collections.singletonList(songs.get(7)),0,true,26000));
            await("batch-in-flight",()->callsTo(page)==2&&current()==songs.get(7));
            doubleNextWhileWaiting("wave-next",1);
            await("reuse-in-flight-batch",()->queue.size()==5&&index==1&&Playback.playing()&&!Playback.waiting());
            expect(callsTo(page)==2,"no duplicate batch on manual skip");
            Fixtures.continuationGate=new CountDownLatch(1);
            Track hidden=new Track(String.valueOf(seed+48),"Скрытый","Тест","remote:","","",45000,"","","","",-1,1);
            ui(()->{
                put("family","1");put("preload","0");Playback.self.option("preload");
                Core.select(Arrays.asList(songs.get(7),hidden),0,true);
            });
            await("filtered-wave-ready",()->current()==songs.get(7)&&deck(front)!=null&&deck(front).track==current()
                &&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            doubleNextWhileWaiting("filtered-wave-next",2);
            await("filtered-wave-continued",()->index>=2&&Playback.playing()&&!Playback.waiting());
            expect(callsTo(page)==3,"duplicate batch after filtered tail");
            filteredWavePreload(seed+47,hidden,1,page,front,next);
            // The history trim must also preserve the playing item when
            // the filtered tail alone exceeds the 120-item history window.
            filteredWavePreload(seed+49,hidden,121,page,front,next);
            ui(()->put("family","0"));
            List<Track> burst=new ArrayList<>();
            for(int i=0;i<8;i++)burst.add(new Track(String.valueOf(seed+50+i),"Новый "+i,"Тест","remote:","","",45000));
            int started=Fixtures.blockedStreamReads.get();
            Fixtures.blockedStream=burst.get(7).id;
            ui(()->{
                put("preload","0");Playback.self.option("preload");
                Core.select(burst,0,false);
                for(int at=1;at<burst.size();at++)Core.jumpTo(at);
            });
            await("rapid-selection",()->current()==burst.get(7)&&Fixtures.blockedStreamReads.get()>started&&
                deck(front)!=null&&deck(front).track==current());
            Fixtures.blockedStream="";
            await("rapid-selection-final-track",()->current()==burst.get(7)&&Playback.playing()&&
                !Playback.waiting()&&Playback.elapsed()>0&&deck(front).track==current());
            expect(Fixtures.blockedStreamReads.get()==started+1,"restarted the final selection");
            homeTitleSkips(burst.get(7),burst.get(6));
            ui(()->{Playback.self.pause();put("musicCache","0");});
            for(String format:new String[]{"flac","mp3","m4a"}){
                Fixtures.ramFormat=format;
                Track song=new Track(String.valueOf(++seed+100),"Без кэша","Тест","remote:","","",45000);
                ui(()->Core.select(Collections.singletonList(song),0,false));
                await("memory-open-"+format,()->current()==song&&deck(front)!=null&&deck(front).track==song&&
                    Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>100);
                ui(()->{
                    Deck playing=deck(front);
                    expect(playing.cache!=null&&!playing.cache.persistent()&&playing.knownDuration>44000,
                        "expected in-memory data source for "+format);
                    Playback.seek(27000);
                });
                await("memory-seek-"+format,()->Playback.playing()&&!Playback.waiting()&&deck(front).position()>27000);
                ui(()->Playback.self.pause());
                File[] files=StreamCache.folder().listFiles((dir,name)->name.startsWith(song.id+"-"));
                expect(files==null||files.length==0,"stream left files while caching was off");
                note("memory-stream-no-file-"+format);
            }
            Fixtures.ramFormat="";
            savedWave(seed+200,front,next);
        }finally{
            if(Fixtures.continuationGate!=null){Fixtures.continuationGate.countDown();Fixtures.continuationGate=null;}
            Fixtures.streamError=0;Fixtures.blockedStream="";Fixtures.ramFormat="";
            ui(()->put("musicCache","1"));
        }
    }
    private void controlsAndTempo()throws Exception{
        java.lang.reflect.Field field=Playback.class.getDeclaredField("front");
        field.setAccessible(true);
        ui(()->{Playback.self.pause();main.act("player");main.act("tempo");});
        await("speed-sheet",()->main.mix!=null&&main.mix.slider.getWidth()>70&&!main.mix.slider.isLayoutRequested());
        ui(()->{
            expect(!Playback.playing(),"stay paused");
            described(mixDecor(),"1,50×").performClick();
            described(mixDecor(),"Уменьшить скорость").performClick();
            expect(main.mix.value==145,"negative step");
            described(mixDecor(),"Увеличить скорость").performClick();
            expect(main.mix.value==150,"positive step");
            expect(number("speed",100)==100,"slider does not change player");
        });
        shot("speed");
        ui(()->described(mixDecor(),"Применить").performClick());
        await("speed-saved-paused",()->main.mix==null&&!Playback.playing()&&number("speed",100)==150);
        ui(()->Playback.self.resume());
        await("speed-actual",()->{
            if(!Playback.playing()||Playback.waiting())return false;
            try{return Math.abs(((Deck)field.get(Playback.self)).media.getPlaybackParams().getSpeed()-1.5f)<.01f;}
            catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        ui(()->{Playback.self.pause();main.act("tempo");});
        await("speed-reopen",()->main.mix!=null&&main.mix.value==150);
        ui(()->{
            described(mixDecor(),"1,00×").performClick();
            described(mixDecor(),"Применить").performClick();
        });
        await("speed-reset-paused",()->!Playback.playing()&&number("speed",0)==100&&main.mix==null);
        ui(()->Playback.self.resume());
        await("speed-actual-reset",()->{
            if(!Playback.playing()||Playback.waiting())return false;
            try{return Math.abs(((Deck)field.get(Playback.self)).media.getPlaybackParams().getSpeed()-1f)<.01f;}
            catch(IllegalAccessException e){throw new AssertionError(e);}
        });
        stableControls();
        ui(()->{Playback.self.pause();main.act("fadeTime");});
        await("fade-sheet",()->main.mix!=null&&main.mix.slider.getWidth()>70&&!main.mix.slider.isLayoutRequested());
        ui(()->{
            described(mixDecor(),"6 с").performClick();
            expect(main.mix.value==6,"crossfade selector");
        });
        shot("fade-time");
        ui(()->described(mixDecor(),"Закрыть без изменений").performClick());
        await("fade-cancelled",()->main.mix==null&&number("fade",0)==0&&!Playback.playing());
    }
    private void pickOptions(){
        List<Browse.Entry> rows=Arrays.asList(
            new Browse.Entry("playlist","9","","Звёзды","","","2024-06-08"),
            new Browse.Entry("playlist","7","","Альфа","","","2024-01-03"),
            new Browse.Entry("playlist","2","","Музыка","","","2026-03-07"));
        expect(Browse.ordered(rows,1).get(0).id.equals("2"),"newest");
        expect(Browse.ordered(rows,2).get(0).id.equals("7"),"alphabetical");
        expect(Browse.ordered(rows,0).get(0).id.equals("9"),"immutable server order");
        ui(()->{main.act("profile");main.act("settings");main.act("quality");});
        await("quality-options",()->contains(main.body,"Автоматическое")&&contains(main.body,"Качество загрузок"));
        ui(()->{
            View root=main.body;
            main.act("quality:high");
            expect(main.body==root&&described(root,"Автоматическое").isSelected(),"settings quality focus");
            main.act("downloadQuality");
        });
        await("quality-choices",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        shot("download-quality");
        ui(()->{
            View panel=main.options.getWindow().getDecorView();
            String pref=get("downloadQuality");
            described(panel,"Экономичное").performClick();
            expect(pref.equals(get("downloadQuality"))&&main.options.isShowing(),"profile choice stays draft");
            described(panel,"Сохранить").performClick();
        });
        await("separate-qualities",()->main.options==null&&get("downloadQuality").equals("low")&&get("quality").equals("high"));
        ui(()->{main.act("quality:lossless");main.act("downloadQuality");});
        await("reopen-quality",()->main.options!=null&&main.options.isShowing());
        ui(()->{
            View panel=main.options.getWindow().getDecorView();
            described(panel,"Как при прослушивании").performClick();
            described(panel,"Сохранить").performClick();
        });
        await("inherited-quality",()->main.options==null&&get("downloadQuality").isEmpty()&&Transfers.preferredQuality().equals("lossless"));
        ui(()->main.switchTab("home"));
    }
    private void importAndTimer()throws Exception{
        expect(LocalMusic.candidate("application/octet-stream","音楽.FLAC")&&
            !LocalMusic.candidate("application/octet-stream","документ.pdf")&&
            !LocalMusic.candidate("text/plain","скрытый.mp3"),"check media before decoding");
        expect(LocalMusic.duration("80000")==80000&&LocalMusic.duration("bad")==0&&LocalMusic.duration("-1")==0
            &&LocalMusic.duration("4294967296")==0&&LocalMusic.duration(null)==0,"unreliable provider duration");
        pickOptions();
        verifyLargeLibrary();
        verifyShuffle();
        String root="content://app.local.yandexmusicbld.qa/";
        android.net.Uri flac=android.net.Uri.parse(root+"flac");
        android.net.Uri mp3=android.net.Uri.parse(root+"mp3");
        ui(()->{
            ClipData items=ClipData.newRawUri("Образец",flac);
            items.addItem(new ClipData.Item(mp3));items.addItem(new ClipData.Item(flac));
            items.addItem(new ClipData.Item(android.net.Uri.parse("https://example.invalid/blocked")));
            Intent pick=new Intent();pick.setClipData(items);main.localMusic.receive(LocalMusic.FILES,pick);
        });
        await("picked-two-documents",()->library.size()==2&&library.lookup(flac.toString())!=null&&library.lookup(mp3.toString())!=null);
        ui(()->{
            expect(library.lookup(flac.toString()).format.startsWith("FLAC"),"FLAC label");
            expect(library.lookup(mp3.toString()).format.startsWith("MP3"),"MP3 label");
            main.localMusic.receive(LocalMusic.FOLDER,new Intent().setData(android.net.Uri.parse(root+"tree/top")));
        });
        await("nested-folder",()->library.size()==4&&library.lookup(root+"tree/top/document/wav")!=null);
        ui(()->{
            expect(library.stream().noneMatch(t->t.id.endsWith("readme")||t.id.endsWith("skip")),"ignored metadata and hidden file");
            expect(library.deviceCount()==4,"four local files");main.switchTab("collection");main.act("local");
        });
        shot("imported");
        ui(()->{
            put("timerChoice","30");put("speed","100");put("fade","0");
            select(Collections.singletonList(library.lookup(root+"tree/top/document/wav")),0,false);
        });
        await("import-play",()->Playback.playing()&&Playback.elapsed()>0);
        controlsAndTempo();
        ui(()->main.act("timer"));
        await("timer-ready",()->main.sleep!=null&&main.sleep.dial.getWidth()>70&&!main.sleep.dial.isLayoutRequested());
        ui(()->{
            View dialog=timerDecor();
            SleepPanel timer=main.sleep;
            expect(timer.minutes==30,"preselected minutes");
            described(dialog,"Добавить 15 минут").performClick();expect(timer.minutes==45,"timer plus");
            described(dialog,"Убавить 15 минут").performClick();expect(timer.minutes==30,"timer minus");
            float center=timer.dial.getWidth()/2f,r=center-Art.dp(13);
            long now=SystemClock.uptimeMillis();
            for(int i=0;i<4;i++){
                double angle=(i==0?59:i==1?0:1)*Math.PI/30.0;
                MotionEvent e=MotionEvent.obtain(now,now+i*50,i==0?0:i<3?2:1,center+r*(float)Math.sin(angle),
                    center-r*(float)Math.cos(angle),0);
                timer.dial.dispatchTouchEvent(e);e.recycle();
            }
            expect(timer.minutes==61,"hour crossing is 61, was "+timer.minutes);
            Bundle value=new Bundle();
            value.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,40);
            timer.dial.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),value);
            expect(timer.minutes==40,"TalkBack timer");
        });
        note("timer-rotate-accessibility");
        shot("timer");
        ui(()->described(timerDecor(),"Запустить таймер").performClick());
        await("timer-counts",()->main.sleep==null&&Playback.sleepAt>SystemClock.elapsedRealtime()+39*60000L);
        ui(()->main.act("timer"));
        await("timer-active",()->main.sleep!=null&&described(timerDecor(),"Остановить таймер")!=null);
        ui(()->described(timerDecor(),"Остановить таймер").performClick());
        await("timer-stopped",()->main.sleep==null&&!Playback.sleepEnd&&Playback.sleepAt==0);
        ui(()->main.act("timer"));
        await("timer-again",()->main.sleep!=null&&described(timerDecor(),"До конца трека")!=null);
        ui(()->{
            View toggle=described(timerDecor(),"До конца трека");
            toggle.performClick();
            described(timerDecor(),"Запустить таймер").performClick();
        });
        await("timer-track",()->main.sleep==null&&Playback.sleepEnd&&Playback.sleepAt==0);
        ui(()->{Playback.timer(0);put("timerChoice","30");});
    }
    private View newsView(String tag){
        Dialog d=main.news.dialog();
        return d==null?null:d.getWindow().getDecorView().findViewWithTag(tag);
    }
    private boolean sheetText(String title){
        return main.options!=null&&main.options.isShowing()&&contains(main.options.getWindow().getDecorView(),title);
    }
    private void actionChecks(){
        ui(()->{
            put("theme","dark");put("amoled","0");put("offline","0");put("motion","0");put("listSort","0");
            TrackSheet.about(main,library.lookup("2"));
            expect(sheetText("О треке")&&sheetText(library.lookup("2").title),"instant credits");
        });
        await("track-credits",()->sheetText("Вокал")&&sheetText("Север, Декабрь")&&sheetText("Май"));
        ui(()->{
            main.options.dismiss();TrackSheet.about(main,library.lookup("3"));
        });
        await("blank-credits",()->sheetText("Нет данных об участниках записи")&&!sheetText("Вокал"));
        ui(()->{
            main.options.dismiss();main.browse.choose(library.lookup("2"));
            expect(sheetText("Добавить в плейлист"),"instant picker");
        });
        await("writable-lists",()->sheetText("Ночь")&&sheetText("3 трека")&&sheetText("На повторе"));
        ui(()->{
            main.options.dismiss();
            RsInfoSheets.pick(main,library.lookup("2"),Arrays.asList(
                new Browse.Entry("sharedList","9","713","Чужой",""),new Browse.Entry("@tab","","","Мои",""),
                new Browse.Entry("playlist","..","","Неверный","")));
            expect(sheetText("Нет плейлистов")&&sheetText("Создать плейлист")&&!sheetText("Чужой"),"empty pick");
            main.options.dismiss();
            TrackSheet.about(main,library.lookup("2"));
            main.options.dismiss();
            expect(RsInfoSheets.artists(main,Arrays.asList(
                new Browse.Entry("artist","105","","Север",""),new Browse.Entry("artist","102","","Контуры",""),
                new Browse.Entry("album","202","","Альбом",""),new Browse.Entry("artist","105","","Повтор",""))),"artists");
        });
        await("artists-only",()->sheetText("Исполнители")&&sheetText("Контуры")&&!sheetText("Альбом")&&!sheetText("Повтор"));
        ui(()->find(main.options.getWindow().getDecorView(),"Север").performClick());
        await("artist-picked",()->main.page.equals("listing")&&main.browse.hasArtist()&&main.browse.entityId.equals("105")&&
            (main.options==null||!main.options.isShowing()));
        await("artist-reaction-ready",()->main.entityHero!=null&&"artistWave".equals(main.listAction()[1])&&
            main.body.findViewWithTag("entity-hide")!=null&&main.body.findViewWithTag("entity-hide").isSelected()&&
            !main.body.findViewWithTag("entity-favorite").isSelected());
        ui(()->{
            View heart=main.body.findViewWithTag("entity-favorite");
            heart.performClick();heart.performClick();
        });
        String route="/users/"+Fixtures.user+"/likes/artists/";
        await("artist-liked-once",()->main.body.findViewWithTag("entity-favorite").isSelected()&&
            !main.body.findViewWithTag("entity-hide").isSelected()&&
            java.util.Collections.frequency(Fixtures.events,route+"add-multiple")==1);
        ui(()->main.body.findViewWithTag("entity-favorite").performClick());
        await("artist-like-removed",()->!main.body.findViewWithTag("entity-favorite").isSelected()&&
            java.util.Collections.frequency(Fixtures.events,route+"remove")==1);
    }
    private void catalogueChecks(){
        ui(()->{
            put("theme","dark");put("amoled","0");put("offline","0");put("motion","0");put("listSort","0");put("eco","0");
            put("tabs","home,overview,concerts,collection,likes,playlists,favoriteAlbums,history,favoriteArtists,blocked");
            main.switchTab("likes");
            main.root.findViewWithTag("nav-extra").performClick();
            expect(sheetText("Любимые исполнители")&&sheetText("Дизлайки"),"extra tab labels");
            View mine=described(main.options.getWindow().getDecorView(),"Мне нравится");
            expect(mine!=null&&mine.isSelected(),"active overflow row");
            main.options.dismiss();put("tabs","");
            main.switchTab("collection");
        });
        await("collection-top",()->contains(main.root,"3 · 2 часа")&&contains(main.root,"Север")&&contains(main.body,"Ваши дизлайки"));
        ui(()->{
            expect(!contains(main.body,"Мои волны"),"no duplicate section tiles");
            described(main.root,"Разделы коллекции").performClick();
        });
        await("extra-library-tools",()->sheetText("История прослушивания")&&sheetText("На устройстве"));
        ui(()->{
            main.options.dismiss();
            main.navigation.open("playlists","Плейлисты");
        });
        await("lists-own",()->main.page.equals("browse")&&main.list!=null&&contains(main.root,"Побережье 1")&&
            described(main.root,"Создал")!=null&&described(main.root,"Сортировка.")!=null);
        ui(()->described(main.root,"Понравились").performClick());
        await("lists-liked",()->main.browse.catalogTab==1&&contains(main.root,"На повторе 1")&&!contains(main.root,"Побережье 1"));
        ui(()->described(main.root,"Сортировка.").performClick());
        await("lists-sort",()->main.options!=null&&main.options.isShowing());
        ui(()->described(main.options.getWindow().getDecorView(),"Недавно обновлённые").performClick());
        await("lists-reordered",()->number("listSort",0)==1&&main.browse.catalogTab==1&&
            main.list!=null&&main.list.getAdapter().getCount()>1&&
            ((Browse.Entry)main.list.getAdapter().getItem(main.list.getHeaderViewsCount())).title.equals("На повторе 5"));
        ui(()->{put("listSort","0");main.navigation.open("favoriteAlbums","Альбомы");});
        await("records-grid",()->main.page.equals("browse")&&main.list!=null&&contains(main.root,"Побережье 1")&&
            contains(main.root,"Побережье 2")&&described(main.root,"Ожидаются")!=null);
        ui(()->described(main.root,"Ожидаются").performClick());
        await("records-tab",()->contains(main.root,"На повторе 1")&&main.browse.catalogTab==1);
        ui(()->described(main.root,"На повторе 1").performClick());
        await("records-open",()->main.page.equals("listing")&&main.browse.hasRecord()&&main.browse.entityId.equals("205"));
        ui(()->main.onBackPressed());
        await("records-return",()->main.page.equals("browse")&&contains(main.root,"На повторе 1")&&main.browse.catalogTab==1);
        ui(()->main.browse.browse("shelf",""));
        await("books-liked",()->main.page.equals("browse")&&contains(main.header,"Моя полка")&&contains(main.root,"Дом"));
        ui(()->described(main.root,"Слушал недавно").performClick());
        await("books-recent",()->contains(main.root,"Остров")&&!contains(main.root,"Дом"));
        ui(()->main.navigation.open("history","История"));
        await("history-days",()->main.page.equals("browse")&&main.list!=null&&contains(main.header,"История")&&
            contains(main.root,historyDay(10))&&contains(main.root,historyDay(9))&&contains(main.root,"Медленные волны")&&
            main.list.getAdapter().getCount()-main.list.getHeaderViewsCount()==4);
        ui(()->described(main.root,"Медленные волны").performClick());
        await("history-source",()->main.page.equals("listing")&&main.browse.entityId.equals("205"));
        ui(()->main.onBackPressed());
        await("history-restore",()->main.page.equals("browse")&&contains(main.root,historyDay(10)));
        ui(()->main.navigation.open("blocked","Дизлайки"));
        await("disliked-tracks",()->main.browse.hiddenTrackList()&&main.visible.size()==2&&
            main.visible.get(0).id.equals("2")&&contains(main.header,"Ваши дизлайки")&&described(main.body,"Исполнители")!=null);
        ui(()->described(main.body,"Исполнители").performClick());
        await("disliked-artists",()->!main.browse.hiddenTrackList()&&contains(main.root,"Звёздный шум"));
        ui(()->described(main.body,"Треки").performClick());
        await("disliked-return",()->main.browse.hiddenTrackList()&&main.visible.size()==2);
        ui(()->main.navigation.open("overview","Обзор"));
        await("one-shortcut-strip",()->contains(main.header,"Что послушать")&&described(main.body,"Подкасты")!=null&&
            described(main.body,"Тренды").getParent()==described(main.body,"Подкасты").getParent());
        await("weekly-preview",()->described(main.root,"Просмотреть все · Чарт недели")!=null&&
            described(main.root,"Просмотреть все · Альбомы недели")!=null&&contains(main.body,"10")&&!contains(main.body,"11"));
        ui(()->described(main.root,"Просмотреть все · Чарт недели").performClick());
        await("weekly-full",()->main.page.equals("browse")&&main.list!=null&&main.visible.size()==6&&
            main.browse.rank(0)==6&&main.browse.rank(5)==11&&contains(main.root,"6")&&contains(main.header,"Чарт недели"));
        ui(()->main.onBackPressed());
        await("weekly-return",()->main.page.equals("overview")&&described(main.body,"Просмотреть все · Альбомы недели")!=null);
        ui(()->described(main.root,"Просмотреть все · Альбомы недели").performClick());
        await("full-grid",()->{
            if(!main.page.equals("browse")||main.list==null||!contains(main.root,"Альбом 1"))return false;
            Browse.Cursor cursor=new Browse.Cursor(main.browse,"browse");
            return cursor.cards.size()==13&&cursor.cards.get(12).title.equals("Альбом 13");
        });
        ui(()->main.landing.visit("landing/main/1","Тренды"));
        await("paired-likes-and-history",()->contains(main.body,"122 трека")&&contains(main.body,"Свет, Море"));
        await("wave-header",()->described(main.body,"Сет волны · Бег")!=null&&described(main.body,"Дома")!=null);
        ui(()->described(main.body,"Дома").performClick());
        await("wave-changed",()->described(main.body,"Дома").isSelected()&&
            described(main.body,"Сет волны · Вечер")!=null&&!contains(main.body,"Бег"));
        await("release-date",()->contains(main.body,"сингл • 30 октября")&&contains(main.body,"Полетели"));
        await("genre-shelves",()->contains(main.body,"Юность")&&described(main.body,"Джаз")!=null);
        ui(()->described(main.body,"Джаз").performClick());
        await("genre-changed",()->contains(main.body,"Первые лучи")&&!contains(main.body,"Юность")&&
            described(main.body,"Сет волны · Вечер")!=null);
        await("compact-mixes",()->contains(main.body,"Подборки музыки")&&!contains(main.body,"Скрытые клипы"));
        ui(()->main.landing.visit("tag/evening","Вечер"));
        await("tag-playlist-grid",()->main.list!=null&&contains(main.list,"День")&&contains(main.list,"Вечер")&&
            main.list.getCount()==2);
        ui(()->main.browse.openEntry(new Browse.Entry("category","dialogs","","Диалоги","")));
        await("podcast-category",()->main.page.equals("browse")&&contains(main.root,"Голоса")&&
            contains(main.root,"Разговор")&&main.list!=null);
        ui(()->main.navigation.open("concerts","Концерты"));
        await("dated-concerts",()->contains(main.header,"Концерты рядом")&&contains(main.body,"Концерты для вас")&&
            contains(main.body,"Казань")&&contains(main.body,"янв")&&contains(main.body,"сб"));
        preferenceChecks();
    }
    private void preferenceChecks(){
        String old=get("fade"),prior=get("priorFade");
        try{
            ui(()->{put("fade","0");put("priorFade","6");main.go("soundPrefs");});
            await("inline-fade-disabled",()->main.body.findViewWithTag("jump:fadeSwitch")!=null&&
                main.body.findViewWithTag("choice:fade:6")==null);
            ui(()->main.body.findViewWithTag("jump:fadeSwitch").performClick());
            await("inline-fade-active",()->{
                View choice=main.body.findViewWithTag("choice:fade:6");
                return choice!=null&&choice.isSelected()&&choice.getHeight()==Art.dp(48)&&main.mix==null;
            });
            ui(()->{
                View eight=main.body.findViewWithTag("choice:fade:8");
                eight.performClick();
                main.body.findViewWithTag("choice:fade:4").performClick();
                eight.performClick();
                expect(eight==main.body.findViewWithTag("choice:fade:8")&&eight.isSelected()&&
                    !main.body.findViewWithTag("choice:fade:4").isSelected(),"inline fade animation interrupted");
            });
            await("inline-fade-picked",()->number("fade",0)==8&&main.body.findViewWithTag("choice:fade:8").isSelected());
            ui(()->main.body.findViewWithTag("jump:fadeSwitch").performClick());
            await("inline-fade-closed",()->number("fade",0)==0&&main.body.findViewWithTag("choice:fade:8")==null);
            ui(()->main.body.findViewWithTag("jump:fadeSwitch").performClick());
            await("inline-fade-restored",()->number("fade",0)==8&&main.body.findViewWithTag("choice:fade:8")!=null);
            ui(()->main.act("about"));
            await("about-brief",()->main.page.equals("about")&&main.body.findViewWithTag("jump:licenses")!=null);
            ui(()->main.body.findViewWithTag("jump:licenses").performClick());
            await("about-credits",()->main.body.findViewWithTag("jump:licenses").isSelected()&&
                described(main.body,"Открыть тексты лицензий").getVisibility()==View.VISIBLE);
            ui(()->main.body.findViewWithTag("jump:licenses").performClick());
            await("about-collapsed",()->!main.body.findViewWithTag("jump:licenses").isSelected()&&
                main.page.equals("about"));
        }finally{ui(()->{put("fade",old);put("priorFade",prior);});}
    }
    private void newsChecks()throws Exception{
        bulletins();
        String previous=get("announcements"),read=get("readNews"),hidden=get("hideNews");
        try{
            ui(()->{
                put("readNews","");put("hideNews","");put("announcements","1");
                main.news.accept(VisualParity.bulletins());
                expect(main.news.count()==2&&main.news.unread(),"two articles ready");
                main.switchTab("home");
                main.go("updates");
            });
            await("archive-entry",()->main.body.findViewWithTag("news-row")!=null&&!main.root.isLayoutRequested());
            // Navigating away during the 650 ms grace period must win.
            SystemClock.sleep(710);
            ui(()->{
                expect(main.news.dialog()==null,"news stole focus outside home");
                main.switchTab("home");
            });
            await("news-shown-once",()->newsView("news-card")!=null&&newsView("news-card").getHeight()>0);
            ui(()->{
                expect(contains(newsView("news-card"),"Поиск без сети"),"first title");
                expect(newsView("news-hide")==null,"home dismissal must not hide an article");
                newsView("news-next").performClick();
                expect(contains(newsView("news-card"),"Подборки"),"second title");
                newsView("news-prev").performClick();
                newsView("news-close").performClick();
            });
            await("news-return",()->main.news.dialog()==null&&!main.news.unread()&&main.root.findViewWithTag("news-bell")!=null);
            ui(()->main.root.findViewWithTag("news-bell").performClick());
            await("news-reopen",()->newsView("news-open")!=null);
            ui(()->newsView("news-open").performClick());
            await("news-updates",()->main.page.equals("updates")&&main.news.dialog()==null&&main.body.findViewWithTag("news-row")!=null);
            ui(()->main.news.reveal(true));
            await("news-archive-hide",()->newsView("news-hide")!=null);
            ui(()->newsView("news-hide").performClick());
            await("news-archive-smaller",()->main.news.dialog()==null&&main.news.count()==1);
            ui(()->{
                main.news.accept(VisualParity.bulletins());
                expect(main.news.count()==1&&main.news.name().equals("Подборки"),"hidden id must stay excluded");
                main.news.hideOnly();
                expect(main.news.count()==0,"dismiss only item");
            });
            note("news-dismissed");
        }finally{
            ui(()->{
                main.news.destroy();put("readNews",read);put("hideNews",hidden);put("announcements",previous);
            });
        }
    }
    private void bulletins()throws Exception{
        String id="alpha-qa-internal";
        String prior=get("readNews");
        put("readNews",id);
        String rich="<p>Обновили <b>плеер</b></p><ol><li>Новое</li><li><a href=\"#history\">Версии</a></li></ol>";
        org.json.JSONObject story=new org.json.JSONObject().put("enabled",true).put("id",id)
            .put("title","Волна").put("html",rich).put("platform","android").put("kind","news")
            .put("action","updates").put("min_version","0.1.0");
        try{
            expect(News.parse(story.toString(),false).isEmpty(),"closed news not offered twice");
            List<News.Entry> batch=News.parse(story.toString(),true);
            expect(batch.size()==1&&batch.get(0).html.contains("2. "),"manual news order");
            AtomicInteger got=new AtomicInteger();
            ui(()->{
                android.text.SpannableString text=News.styled(batch.get(0).html,got::incrementAndGet);
                expect(text.getSpans(0,text.length(),android.text.style.URLSpan.class).length==0,"no system links");
                android.text.style.ClickableSpan[] links=text.getSpans(0,text.length(),android.text.style.ClickableSpan.class);
                expect(links.length==1,"one internal link");links[0].onClick(main.root);
            });
            expect(got.get()==1,"local destination");
            story.put("expires_at","2021-08-03T08:03:00Z");
            expect(News.parse(story.toString(),true).isEmpty(),"expired bulletin");
            expect(!News.allowed("<img src=\"https://example.org\">")&&!News.allowed("<a href=\"#open\">Тест</a>"),"inert news");
            note("local-news-links-expiry");
        }finally{put("readNews",prior);}
    }
    private void cleanFixture(){
        if(!Fixtures.user.equals(Net.uid()))return;
        Net.invalidate();
        if(Transfers.self!=null)Transfers.self.finish("");
        main.stopService(new Intent(main,Playback.class));
        queue.clear();history.clear();library.clear();likes.clear();index=-1;
        UserLibrary.favorites().edit().remove("likedOrder").remove(LargePreferences.OWNER).remove("likes").commit();
        prefs.edit().remove("uid").remove("login").remove("access").remove("refreshToken").remove("session").remove("wave")
            .remove("family").remove("lessAi").remove("origin").remove("index").remove("elapsed").remove("musicCache").remove("offline").remove("likedOrder").remove("tabs").commit();
    }
    private void diagnostics()throws Exception{
        AtomicReference<Boolean> ok=new AtomicReference<>();
        AtomicReference<String> text=new AtomicReference<>();
        ui(()->{put("diagnostics","1");put("theme","dark");main.issuesOnly=false;main.go("journal");});
        Journal.clear(ok::set);await("logs-start-blank",()->ok.get()!=null);expect(ok.get(),"clear");
        String canary="PRIVATE_AUDIO_ACCOUNT";
        Journal.operation("action","search:"+canary,1);
        Journal.error("request_error","tracks:"+canary,new IOException("https://example.invalid/"+canary,
            new java.net.UnknownHostException(canary)),Journal.now());
        Journal.event("library_rows",491,new TraceLine().n("removed",1));
        Journal.operation("api_error","tracks",429,new TraceLine().n("retry_ms",2000));
        Journal.resources("player_start",1);
        Journal.operation("play_move_ms","next",509,new TraceLine().n("attempt",4).n("flow",2));
        Journal.operation("frames_slow","player",3,new TraceLine().n("over_100ms",1).n("peak_ms",131));
        Journal.recent(text::set);await("logs-events",()->text.get()!=null);
        String recent=text.get();
        expect(recent.contains("ms=")&&recent.contains("cause=dns")&&recent.contains("at=Smoke.diagnostics:")&&
            recent.contains("action search 1")&&recent.contains("library_rows 491 removed=1")&&
            recent.contains("heap_kb=")&&!recent.contains(canary),"detailed events");
        text.set(null);Journal.recent(true,text::set);await("logs-errors",()->text.get()!=null);
        expect(text.get().contains("api_error tracks 429 retry_ms=2000")&&!text.get().contains("library_rows")
            &&text.get().contains("request_error"),"native issue filter");
        ui(()->described(main.root,"Обновить список").performClick());
        await("logs-localized",()->{
            android.widget.TextView recentRows=main.root.findViewWithTag("rs-journal-preview");
            return recentRows!=null&&recentRows.getText().toString().contains("Сеть · Треки · HTTP 429")
                &&recentRows.getText().toString().contains("Медиатека · Прочитано 491");
        });
        shot("journal");
        ui(()->{
            View back=described(main.root,"Назад");
            expect(back instanceof Art&&((Art)back).shape!=null,"missing back icon");
            float size=((android.widget.TextView)described(main.root,"Все события")).getTextSize();
            for(String label:new String[]{"Замеры","Проблемы"})
                expect(size==((android.widget.TextView)described(main.root,label)).getTextSize(),"journal filter typography");
            for(String label:new String[]{"Сохранить TXT","Отправить журнал","Очистить","Все события","Замеры","Проблемы","Звук","Обновить список"}){
                android.widget.TextView button=(android.widget.TextView)described(main.root,label);
                expect(button!=null&&button.getLayout()!=null&&button.getLayout().getEllipsisCount(0)==0,
                    "clipped journal button "+label);
            }
        });
        note("journal-controls-fit");
        if(main.getString(R.string.diagnostics_host).isEmpty()&&main.getString(R.string.diagnostics_pair).isEmpty()){
            ui(()->{
                ReportPanel panel=main.root.findViewWithTag("rs-journal-send");
                expect(panel!=null&&panel.dialog()==null,"upload prompt without tap");
                described(main.root,"Отправить журнал").performClick();
                Dialog sheet=panel.dialog();
                expect(sheet!=null&&sheet.isShowing(),"missing manual upload notice");
                android.widget.TextView positive=sheet.findViewById(android.R.id.button1);
                expect("Сохранить TXT".contentEquals(positive.getText()),"empty host must not upload");
                sheet.cancel();
            });
            note("journal-unconfigured-no-upload");
        }else{
            ReportUpload.Endpoint target=ReportUpload.Endpoint.parse(
                main.getString(R.string.diagnostics_host),main.getString(R.string.diagnostics_pair));
            expect(target!=null,"invalid diagnostics receiver");
            ui(()->{
                expect(main.checkSelfPermission("android.permission.INTERNET")!=0,"networked QA variant");
                ReportPanel panel=main.root.findViewWithTag("rs-journal-send");
                expect(panel!=null&&panel.dialog()==null,"upload prompt without tap");
                described(panel,"Отправить журнал").performClick();
            });
            await("journal-consent",()->{
                ReportPanel panel=main.root.findViewWithTag("rs-journal-send");
                Dialog sheet=panel.dialog();
                if(sheet==null||!sheet.isShowing())return false;
                android.widget.TextView message=sheet.findViewById(android.R.id.message);
                if(message==null||message.getWidth()==0)return false;
                String notice=message.getText().toString();
                expect(notice.contains(target.recipient())&&notice.contains("весь журнал")&&notice.contains("100 МБ")&&
                    notice.contains("IP-адрес")&&!notice.contains("BLD1:"),"receiver and privacy notice");
                return true;
            });
            ui(()->{
                ReportPanel panel=main.root.findViewWithTag("rs-journal-send");
                Dialog sheet=panel.dialog();
                android.widget.TextView accept=sheet.findViewById(android.R.id.button1);
                android.widget.TextView cancel=sheet.findViewById(android.R.id.button2);
                expect("Отправить".contentEquals(accept.getText())&&"Отмена".contentEquals(cancel.getText()),
                    "manual consent buttons");
                cancel.performClick();
                expect(!sheet.isShowing()&&described(panel,"Отправить журнал")!=null,"cancel must not upload");
            });
            note("journal-configured-manual-consent");
        }
        ui(()->described(main.root,"Проблемы").performClick());
        await("logs-localized-filter",()->{
            android.widget.TextView recentRows=main.root.findViewWithTag("rs-journal-preview");
            return main.issuesOnly&&recentRows.getText().toString().contains("HTTP 429")
                &&!recentRows.getText().toString().contains("Прочитано 491");
        });
        shot("journal-issues");
        ui(()->described(main.root,"Замеры").performClick());
        await("logs-metrics",()->{
            android.widget.TextView rows=main.root.findViewWithTag("rs-journal-preview");
            String events=rows.getText().toString();
            return events.contains("509 мс")&&events.contains("131 мс")&&!events.contains("HTTP 429");
        });
        Journal.audioFormat("FLAC · 96 кГц",48,123,24,2,true);
        Journal.audioFormat(canary,73,125,0,0,true);
        ui(()->described(main.root,"Звук").performClick());
        await("logs-audio",()->{
            android.widget.TextView rows=main.root.findViewWithTag("rs-journal-preview");
            String events=rows.getText().toString();
            return events.contains("Определён FLAC · 48 мс")&&events.contains("формат · 73 мс")&&
                !events.contains("HTTP 429")&&!events.contains(canary)&&!events.contains("131 мс");
        });
        ClassCastException crash=new ClassCastException("https://example.invalid/"+canary);
        crash.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("android.widget.ListView","removeUnusedFixedViews",canary,2001),
            new StackTraceElement("app.local.yandexmusicbld.RsMotion$Page","onLayout",canary,105)});
        Journal.crash(Thread.currentThread(),crash);
        for(int i=0;i<142;i++)Journal.event("test_burst",i);
        ui(()->described(main.root,"Обновить список").performClick());
        await("logs-failure-pinned",()->{
            android.widget.TextView card=main.root.findViewWithTag("rs-journal-crash");
            return card!=null&&card.isShown()&&card.getText().toString().contains("ClassCastException")&&
                card.getText().toString().contains("МСК")&&card.getText().toString().contains("ListView.removeUnusedFixedViews");
        });
        shot("journal-crash");
        ui(()->{described(main.root,"Очистить").performClick();
            View erase=described(main.root,"Удалить");
            expect(erase!=null,"missing clearing confirmation");
            ViewGroup actions=(ViewGroup)erase.getParent().getParent();
            android.widget.TextView prompt=(android.widget.TextView)actions.getChildAt(0);
            // 320 dp wide phone, enlarged text. Exercise the parent's height constraint too.
            prompt.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,22);
            actions.measure(View.MeasureSpec.makeMeasureSpec(Art.dp(288),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            expect(prompt.getLineCount()>1&&prompt.getMeasuredHeight()>=prompt.getLayout().getHeight()
                +prompt.getCompoundPaddingTop()+prompt.getCompoundPaddingBottom(),"journal confirmation clipped");
            described(main.root,"Отмена").performClick();
            expect(described(main.root,"Сохранить TXT")!=null,"cancel clearing journal");});
        ui(()->{main.act("toggle:diagnostics");expect(!on("diagnostics"),"logging disabled");
            Journal.event("test_hidden",443);main.act("toggle:diagnostics");});
        ok.set(null);Journal.save(android.net.Uri.parse("content://app.local.yandexmusicbld.qa/diagnostics"),ok::set);
        await("logs-export",()->ok.get()!=null);expect(ok.get(),"SAF export failed");
        try(FileInputStream in=app.openFileInput("qa-journal.txt")){
            String raw=Net.read(in,131072);
            boolean[] exported=new boolean[142];int total=0;
            for(String row:raw.split("\n")){
                String[] parts=row.split(" ",4);
                if(parts.length<3||!"test_burst".equals(parts[1]))continue;
                int event=Integer.parseInt(parts[2]);
                expect(event>=0&&event<exported.length&&!exported[event],"invalid or duplicate export row");
                exported[event]=true;total++;
            }
            expect(total==exported.length,"export restricted to on-screen rows");
            note("txt-all-142-events");
            expect(raw.contains("msk=")&&raw.contains("+03:00")&&raw.contains("type=ClassCastException")
                &&raw.contains("os=ListView.removeUnusedFixedViews")&&raw.contains("Смена трека · 1 изм.")
                &&raw.contains("thread=")&&raw.contains("dt_ms=")&&raw.contains("cause=dns")
                &&!raw.contains(canary)&&!raw.contains("test_hidden")&&!raw.contains("https://"),"export privacy");
        }
        app.deleteFile("qa-journal.txt");ok.set(null);
        Journal.clear(ok::set);await("logs-clear",()->ok.get()!=null);expect(ok.get(),"clear journal");
        text.set(null);Journal.recent(text::set);await("logs-final",()->text.get()!=null);
        expect(!text.get().contains("library_rows 491")&&Journal.latest().isEmpty()&&
            new LogStore(app.getFilesDir()).pinned().isEmpty(),"previous events visible");
    }
    private boolean uiCheck;
    private boolean parity,focus,deviceCheck,newsCheck,catalogCheck,sections,actionCheck,waveCheck;
    private View checkWordmark(String key){
        String label="Яндекс Музыка, альфа BLD";
        View title=described(main.root,label);
        expect(title instanceof WaveWordmark&&label.contentEquals(title.getContentDescription()),"brand title "+key);
        expect(!title.isClickable()&&!title.isFocusable(),"passive brand title "+key);
        expect(!title.performClick()&&main.options==null,"brand opened menu "+key);
        return title;
    }
    private void waveFrame(VisualParity probe,String label,int w,int h)throws Exception{
        String key="home-"+w+"-"+h+"-"+label;
        AtomicReference<Bitmap> frame=new AtomicReference<>();
        ui(()->{
            frame.set(probe.frame(label,w,h));
            if(label.startsWith("wave")){
                View title=checkWordmark(key);
                expect(title.getHeight()>=Art.dp(48),"brand height "+key);
                View profile=described(main.root,"Профиль");
                View right=label.equals("wave-bell")?main.root.findViewWithTag("news-bell"):described(main.root,"Поиск");
                expect(profile!=null&&right!=null&&profile.getRight()<=title.getLeft()&&title.getRight()<=right.getLeft(),
                    "brand hit boundaries "+key);
                if(w==539&&h==344){
                    android.widget.TextView station=(android.widget.TextView)find(main.wheel.carousel,"Альтернатива, не как у всех");
                    expect(station!=null&&station.getLayout()!=null&&station.getLayout().getLineEnd(0)>="Альтернатива,".length(),
                        "mid-word station break "+key);
                }
                if(w==720&&h==340&&label.equals("wave")){
                    View badge=described(main.root,"Текущая волна · ");
                    expect(badge!=null&&!badge.isClickable()&&title.getRight()<=badge.getLeft()
                        &&badge.getRight()<=right.getLeft(),"landscape station boundaries "+key);
                }
            }
            if(main.bottomTabs()>0&&main.waveSurface!=null){
                int y=h-main.bottomTabs()-1;
                for(int x=2;x<w-2;x+=11){
                    int c=frame.get().getPixel(x,y);
                    expect(Math.abs(Color.red(c)-3)+Math.abs(Color.green(c)-1)+Math.abs(Color.blue(c)-5)<=8,
                        "bottom fade "+key+" "+Integer.toHexString(c));
                }
            }
        });
        Bitmap bitmap=frame.get();
        try(FileOutputStream file=main.openFileOutput("qa-"+key+".png",0)){
            expect(bitmap.compress(Bitmap.CompressFormat.PNG,100,file),"wave PNG");
        }finally{bitmap.recycle();}
        note(key);
    }
    private void waveChecks()throws Exception{
        expect(main.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()),"QA only");
        VisualParity probe=new VisualParity(main);
        ui(()->{probe.prepare();main.wheel.forget();put("station","");});
        CountDownLatch gate=Fixtures.stationGate=new CountDownLatch(1);
        try{
            waveFrame(probe,"wave-wait",390,842);
            ui(()->{
                RsStations rail=main.wheel.carousel;
                expect(rail!=null&&!contains(rail,"Любимые")&&!contains(rail,"Настроить")&&!contains(rail,"Новая волна"),"no temporary actions");
                expect(rail.getImportantForAccessibility()==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    "waiting rail cannot be selected");
                expect(get(StationSnapshot.KEY).isEmpty(),"empty cache at first visit");
            });
        }finally{gate.countDown();Fixtures.stationGate=null;}
        await("stations-first-response",()->contains(main.wheel.carousel,"В дорогу")&&!get(StationSnapshot.KEY).isEmpty());
        int called=Fixtures.stationsAsked.get();
        CountDownLatch again=Fixtures.stationGate=new CountDownLatch(1);
        try{
            ui(()->{
                String key=StationSnapshot.context("");
                List<String[]> rows=StationSnapshot.restore(key);
                expect(rows.size()==4&&StationSnapshot.restore(key+"other").isEmpty(),"account and context isolation");
                String saved=get(StationSnapshot.KEY);
                put("private","1");expect(StationSnapshot.restore(key).isEmpty(),"private restore");
                StationSnapshot.save(key,rows.subList(0,1));expect(saved.equals(get(StationSnapshot.KEY)),"private save");
                put("private","0");
                put(StationSnapshot.KEY,"1"+saved.substring(saved.indexOf('\n')));
                expect(StationSnapshot.restore(key).isEmpty(),"expired snapshot");
                put(StationSnapshot.KEY,"bad\n"+key+"\ndata");
                expect(StationSnapshot.restore(key).isEmpty(),"broken snapshot");
                put(StationSnapshot.KEY,saved);
                main.wheel.clear();main.draw();
            });
            await("stations-from-cache-before-response",()->Fixtures.stationsAsked.get()>called&&contains(main.wheel.carousel,"В дорогу"));
            ui(()->{
                WaveSurface surface=main.waveSurface;
                RsStations rail=main.wheel.carousel;
                main.draw();
                expect(surface==main.waveSurface,"wave shader reused on redraw");
                expect(rail==main.wheel.carousel,"station views reused on redraw");
            });
            await("stations-after-redraw",()->contains(main.wheel.carousel,"В дорогу"));
            expect(Fixtures.stationsAsked.get()==called+1,"single flight");
        }finally{again.countDown();Fixtures.stationGate=null;}
        try{
            Fixtures.stationsEmpty=true;
            ui(()->{main.wheel.forget();main.draw();});
            await("stations-empty-response",()->contains(main.wheel.carousel,"Любимые")&&contains(main.wheel.carousel,"Новая волна")&&!contains(main.wheel.carousel,"Все волны"));
            Fixtures.stationsEmpty=false;Fixtures.stationsFail=true;
            ui(()->{main.wheel.forget();main.draw();});
            await("stations-error-response",()->contains(main.wheel.carousel,"Настроить"));
        }finally{Fixtures.stationsFail=false;Fixtures.stationsEmpty=false;}
        ui(()->{main.wheel.forget();main.draw();});
        await("stations-reloaded",()->contains(main.wheel.carousel,"Бодрое утро"));
        // The feed may change order while the thumb is still down. The
        // centre ID and fractional position must both survive the update.
        AtomicReference<Float> target=new AtomicReference<>();
        ui(()->{
            RsStations rail=main.wheel.carousel;
            List<String[]> reordered=new ArrayList<>(StationSnapshot.restore(StationSnapshot.context("")));
            Collections.rotate(reordered,1);
            long now=SystemClock.uptimeMillis();
            float x=rail.getWidth()*.5f,y=rail.getHeight()*.45f;
            MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
            MotionEvent cancel=MotionEvent.obtain(now,now+45,MotionEvent.ACTION_CANCEL,x-32,y,0);
            try{
                rail.dispatchTouchEvent(down);rail.scrollBy(Art.dp(19),0);
                float held=rail.position();
                rail.bind(reordered,false);
                expect(Math.abs(rail.position()-held)<.01f,"bind during drag");
                rail.dispatchTouchEvent(cancel);
                rail.scrollBy(Art.dp(5),0);
                target.set(1+rail.position());
            }finally{down.recycle();cancel.recycle();}
        });
        await("stations-drag-preserved",()->Math.abs(main.wheel.carousel.position()-target.get())<.015f);
        ui(()->main.wheel.clear());
        waveFrame(probe,"wave-ready",390,842);
        waveFrame(probe,"wave-ready",320,414);
        waveFrame(probe,"wave-bell",320,680);
        waveFrame(probe,"wave-ready",360,760);
        waveFrame(probe,"wave-ready-oled",412,915);
        waveFrame(probe,"wave-ready",539,344);
        waveFrame(probe,"wave",720,340);
        waveFrame(probe,"wave",390,842);
        waveFrame(probe,"long",390,842);
        ui(()->{
            View name=described(main.root,"Исполнитель · Луна");
            View badge=described(main.root,"Текущая волна · ");
            expect(name instanceof android.widget.TextView&&((android.widget.TextView)name).getLineCount()==2,"long artist wraps");
            expect(badge!=null&&badge.getBottom()<=name.getTop(),"long artist overlaps station");
        });
        ui(()->{main.wheel.forget();put("theme","dark");put("amoled","0");put("profileName","");put("profileIcon","");});
    }
    private void checkUi()throws Exception{
        VisualParity probe=new VisualParity(main);
        ui(probe::prepare);
        if(!homeUi)PulseChrome.request(null);
        String station="Альтернатива, не как у всех";
        ui(()->{
            probe.stationIcons();
            put("station","activity:trial1");
            Wheel.rememberName("activity:trial1",station);
            expect(station.equals(NowPlaying.origin()[3]),"restore station from previous build");
            put("origin",call("origin","radio",1,"station","activity:trial1","heading",station));
            Wheel.rememberName("activity:trial1","Другая рекомендация");
            expect(station.equals(NowPlaying.origin()[3]),"station belongs to the queue");
        });
        if(homeUi){
            SignalProbe stream=new SignalProbe("https://audio.invalid/test.flac",null,()->true);
            AudioHeader info=stream.read();
            expect(info.hz>0&&info.channels>0&&info.bits>0&&info.codec.equals("FLAC")&&stream.size>4096,"direct FLAC header");
            note("direct-stream-metadata");
        }
        for(String screen:homeUi?new String[]{"wave","wave-narrow","wave-detail","album-single","quality-sheet","vibes"}:new String[]{"wave","wave-narrow","player","settings","profile","likes","collection","settings-playback","settings-downloads"}){
            String key="ui-"+screen;
            // Software captures draw a synthetic, unattached tree exactly
            // once. Decode the same poster used by the on-device fallback.
            if("profile".equals(screen))await("chrome-poster-ready",()->PulseChrome.current()!=null);
            AtomicReference<Bitmap> frame=new AtomicReference<>();
            boolean narrow=screen.equals("settings")||screen.equals("wave-narrow");
            ui(()->{
                boolean details=screen.equals("wave-detail"),single=screen.equals("album-single");
                frame.set(probe.frame(screen.equals("wave-narrow")||details?"wave":screen,narrow?320:390,narrow?680:single?784:842));
                if(screen.startsWith("wave")){
                    checkWordmark(key);
                    View capsule=described(main.body,"Текущая волна · "+station);
                    expect(capsule!=null&&!capsule.isClickable()&&!capsule.performClick()&&main.page.equals("home"),"passive station caption");
                    View quality=described(main.body,"Качество звука · Без потерь · 44,1 кГц");
                    expect(quality!=null,"measured quality caption");
                    if(details){
                        expect(quality.performClick()&&main.capsule!=null,"show quality inline");
                        main.capsule.animate().cancel();main.capsule.setScaleX(1);main.capsule.setScaleY(1);main.capsule.setAlpha(1);
                        frame.get().recycle();frame.set(probe.visibleFrame());
                        expect(main.capsule.getParent()==quality.getParent()&&main.capsule.getHeight()>0
                            &&main.capsule.getHeight()<=quality.getHeight(),"details stay inside quality slot");
                        String description=main.capsule.getContentDescription().toString();
                        expect(description.contains("24 бит")&&description.contains("1030 кбит/с")&&description.contains("44,1 кГц"),"real signal details");
                        main.capsule.dismiss(false);
                        expect(main.capsule==null&&quality.getVisibility()==View.VISIBLE,"restore compact quality");
                    }
                    expect(main.strip!=null&&main.strip.getParent() instanceof View&&
                        String.valueOf(((View)main.strip.getParent()).getContentDescription()).startsWith("Открыть плеер."),
                        "waterline belongs to title");
                }
                if(screen.equals("player"))expect(described(main.header,"Открыть источник · "+station)!=null,"player station");
            });
            try(FileOutputStream file=main.openFileOutput("qa-"+key+".png",0)){
                expect(frame.get().compress(Bitmap.CompressFormat.PNG,100,file),"PNG export");
            }finally{frame.get().recycle();}
            note(key);
        }
        if(homeUi)return;
        ui(()->{
            main.switchTab("home");main.go("player");
            View badge=described(main.header,"Качество звука");
            expect(badge!=null&&badge.performClick()&&main.signalPanel==null&&main.capsule!=null,"top information only");
            main.capsule.dismiss(false);
            expect(main.capsule==null,"dismiss capsule");
            main.switchTab("likes");
            Track unavailable=new Track("8080123","Облако","Тест","ym:8080123","","MP3",90000);
            Core.add(unavailable);likes.clear();likes.add("103");likes.add(unavailable.id);likes.add("101");
            main.changed();
            expect(main.visible.size()==3&&main.visible.get(1)==unavailable,"online order");
            Fixtures.network=0;main.connection.refresh();
            expect(main.visible.size()==2&&main.visible.get(0).id.equals("103")&&main.visible.get(1).id.equals("101"),"offline stable subsequence");
            Fixtures.network=2;main.connection.refresh();
            expect(main.visible.size()==3&&main.visible.get(1)==unavailable,"reconnect order");
        });
        note("quality-and-ordered-likes");
    }
    private void compareMobileRs()throws Exception{
        VisualParity probe=new VisualParity(main);
        // Capture the settled update header here. The regular update suite
        // also exercises the cold path before any art is available.
        ui(()->{
            PulseChrome.request(null);
            ReleaseImages.requestNews(probe);
            long bits=ReleaseDigits.bits(Updates.titleTiles(ReleaseDigits.titleNumber(Updates.version),false))
                |ReleaseDigits.bits(Updates.titleTiles("0.1.0",false))
                |ReleaseDigits.bits(Updates.titleTiles("0.4.0",true));
            if(releaseArt){
                bits|=ReleaseDigits.bits(ReleaseDigits.tiles("2.0.2",4,true))|
                    ReleaseDigits.bits(ReleaseDigits.tiles("2.1.1",6,true))|
                    ReleaseDigits.bits(ReleaseDigits.tiles("2.0.0",1,true))|
                    ReleaseDigits.bits(ReleaseDigits.tiles("2.0.10",4,true));
            }
            ReleaseImages.request(probe,bits);
            probe.prepare();
        });
        await("profile-art-loaded",()->PulseChrome.current()!=null);
        await("release-art-loaded",probe::hasReleaseArt);
        note(RsResources.hasFonts()?"installed-fonts":RsFonts.type(500,false)==null?"offline-fonts":"web-fonts");
        String base="wave wave-new player-paused files-dark settings profile updates upgrade upgrade-progress opt cache logs logs-issue long minilong player-long navigation equalizer quality about collection likes queue releaseSettings search files settings-light cache-light logs-light opt-oled opt-light equalizer-on player-bright startup login album playlist podcast podcast-about lyrics-inline player-modes same-history notice notice-open timer quality-sheet devices player-menu lyrics-full settings-playback settings-downloads settings-recommend settings-appearance list-menu saved-menu overview vibes release-cards editorial settings-fade concerts albums-grid artists-grid playlists bookshelf artist history dislikes muted-artists biography save-one save-options list-sort logout add-playlist track-about choose-artist search-results search-blank search-start collection-month more-tabs";
        if(matrixWidth==720||matrixWidth==800)base+=" album-single album-noart artist-noart playlist-noart";
        if(sections)base="settings-playback settings-recommend opt about startup login overview vibes release-cards editorial settings-fade concerts albums-grid artists-grid playlists bookshelf artist history dislikes muted-artists biography save-one save-options list-sort logout add-playlist track-about choose-artist search-results search-blank search-start collection-month more-tabs wave updates settings-appearance settings-downloads album podcast-about playlist player-menu list-menu saved-menu quality-sheet timer devices lyrics-full same-history notice-open";
        String[] cases=matrixWidth>0?new String[]{matrixWidth+" "+matrixHeight+" "+base}:
            new String[]{"390 842 "+base+" appearance transfers playback","320 680 wave player settings upgrade",
                "720 340 wave player settings updates files-dark equalizer","800 480 player wave equalizer"};
        if(releaseArt)cases=new String[]{
            "390 842 updates upgrade upgrade-progress upgrade-one upgrade-two upgrade-major upgrade-ten updates-light updates-oled profile profile-light profile-oled about-light",
            "320 680 updates upgrade-ten profile-light about","720 340 updates upgrade-major updates-light profile-light",
            "800 480 updates upgrade-two profile-oled"};
        if(controlsArt){
            String scenes=" player-fan player-fan-auto player-fan-balance player-fan-low player-scroll player-credit"+
                " wave-custom wave-default wave-likes likes-offset album-single profile-light profile-oled updates-light files-error-light";
            cases=new String[]{"320 680"+scenes,"390 842"+scenes+" player-error-light",
                "720 340"+scenes,"800 480"+scenes};
        }
        for(String viewport:cases){
            String[] words=viewport.split(" ");int width=Integer.parseInt(words[0]),height=Integer.parseInt(words[1]);
            for(int i=2;i<words.length;i++){
                String name=words[i],key="rs-"+width+"-"+name;
                AtomicReference<Bitmap> frame=new AtomicReference<>();
                ui(()->frame.set(probe.frame(name,width,height)));
                Bitmap bitmap=frame.get();
                try(FileOutputStream file=main.openFileOutput("qa-"+key+".png",0)){
                    if((controlsArt||releaseArt)&&(name.startsWith("profile")||name.startsWith("updates"))){
                        int expected=name.endsWith("-light")?Color.WHITE:name.endsWith("-oled")?Color.BLACK:0xff141419;
                        int outer=bitmap.getPixel(width/2,4);
                        expect(Math.abs(Color.red(expected)-Color.red(outer))<=4&&
                            Math.abs(Color.green(expected)-Color.green(outer))<=4&&
                            Math.abs(Color.blue(expected)-Color.blue(outer))<=4,
                            "theme at top of "+key+" was "+Integer.toHexString(outer));
                    }
                    expect(bitmap.compress(Bitmap.CompressFormat.PNG,100,file),"PNG export");
                }finally{bitmap.recycle();}
                note(key);
            }
        }
        ui(()->{put("theme","dark");put("amoled","0");put("eco","0");put("limit","0");put("preload","0");
            put("profileName","");put("profileIcon","");});
    }
    private boolean iconCheck,homeUi;
    private void checkIcons(Context c)throws Exception{
        int[] icons={MusicMark.section("chart"),MusicMark.section("book"),MusicMark.section("kids"),MusicMark.section("podcast"),
            R.drawable.mark_shuffle,R.drawable.mark_alternative,R.drawable.mark_run,R.drawable.mark_mystic,R.drawable.mark_party,
            R.drawable.mark_alt_en,R.drawable.mark_english,R.drawable.mark_witch,R.drawable.mark_unfamiliar,
            R.drawable.mark_dance,R.drawable.mark_training,R.drawable.mark_avantpop,R.drawable.mark_instrumental,
            R.drawable.mark_electro,R.drawable.mark_road,R.drawable.mark_rap};
        String[] station={"activity:1","Альтернатива, не как у всех","","","","wave"};
        expect(MusicMark.station(station)==R.drawable.mark_alternative,"station by name");
        String[] names={"Альтернатива на английском","Только на английском","Витч-хаус в полумраке","Незнакомое",
            "Танцевать что есть сил","Тренироваться в ритме","Авангардный поп","100% музыки, 0% слов",
            "Хочется электроники","В дорогу","Йо, рэп"};
        for(int i=0;i<names.length;i++){
            String[] row={"activity:test"+i,names[i],"","","","wave"};
            expect(MusicMark.station(row)==icons[i+9],"match "+names[i]);
        }
        String[] english={"genre:alternative,settingLanguage:en","Волна по жанру","","","","wave"};
        expect(MusicMark.station(english)==R.drawable.mark_alt_en,"language before generic genre");
        List<String[]> unknown=new ArrayList<>();
        for(int i=0;i<16;i++)unknown.add(new String[]{"activity:mix"+i,"Микс "+i,"","same/%%","","wave"});
        Set<Integer> variants=new HashSet<>();int requests=0;
        for(MusicMark.Choice choice:MusicMark.plan(unknown).values()){
            expect(variants.add(choice.variant),"distinct station fallback");
            if(choice.remote)requests++;
        }
        expect(variants.size()==16&&requests==1,"one preview per URL");
        for(int[] model:new int[][]{{320,107,6},{390,130,6},{480,131,7},{540,108,8}}){
            int width=model[0],step=model[1],pool=model[2];
            for(int count:new int[]{1,2,3,4,5,16}){
                RsStations.Strip strip=new RsStations.Strip(count,pool,width,step,4);
                if(count*step<=width+4){
                    expect(strip.width==width&&strip.active==count,"single short station row");
                    expect(strip.center(0)+strip.center(count-1)==0,"station row centred");
                }else expect(strip.width>width,"station row can scroll");
                Set<Integer> reached=new HashSet<>();
                int start=strip.home*step,end=Math.min(start+count*step,strip.width-width);
                for(int scroll=start;;scroll=Math.min(end,scroll+step/2)){
                    int first=strip.first(scroll);
                    Set<Integer> visible=new HashSet<>();
                    for(int i=first;i<first+strip.active;i++){
                        if(i<0||i>=strip.limit||Math.abs(strip.center(i)-scroll)>=width*.5f)continue;
                        expect(visible.add(i%count),"duplicate station "+width+"/"+count);
                    }
                    reached.addAll(visible);
                    if(scroll==end)break;
                }
                expect(reached.size()==count,"missing station "+width+"/"+count);
            }
        }
        Bitmap sample=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        expect(!MusicMark.Remote.usable(sample,false),"ignore transparent station cover");
        sample.eraseColor(Color.BLACK);
        expect(!MusicMark.Remote.usable(sample,false)&&MusicMark.Remote.usable(sample,true),"keep normal photos");
        sample.eraseColor(Color.TRANSPARENT);
        Paint ink=new Paint();ink.setColor(Color.WHITE);
        new Canvas(sample).drawCircle(24,24,16,ink);
        expect(MusicMark.Remote.usable(sample,false),"accept transparent background with visible art");
        sample.recycle();
        station[5]="artist";
        expect(MusicMark.station(station)==0,"keep artist photo");
        Bitmap bitmap=Bitmap.createBitmap(480,120*((icons.length+3)/4+4),Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bitmap);
        for(int i=0;i<icons.length+WaveMotif.COUNT;i++){
            int x=i%4*120,y=i/4*120;
            android.graphics.drawable.Drawable icon=i<icons.length?c.getDrawable(icons[i]):new WaveMotif(i-icons.length,0xff5577bb);
            icon.setBounds(x,y,x+120,y+120);icon.draw(canvas);
            int count=0;
            for(int j=0;j<120;j+=4)for(int k=0;k<120;k+=4)
                if(Color.alpha(bitmap.getPixel(x+j,y+k))>120)count++;
            expect(count>50&&count<740,"free-form icon "+i);
        }
        try(FileOutputStream file=c.openFileOutput("qa-icons.png",0)){
            expect(bitmap.compress(Bitmap.CompressFormat.PNG,100,file),"icon capture");
        }finally{bitmap.recycle();}
        note("station-icons-and-fallbacks");
    }
    private int matrixWidth,matrixHeight;
    private boolean releaseArt,controlsArt;
    private String runId="";
    private boolean largeSearch;
    private void largeLibrary(){
        expect(main.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()),"fixture only");
        final int count=12000;
        IndexedLibrary generated=new IndexedLibrary();
        for(int i=0;i<count;i++){
            String id="content://app.local.yandexmusicbld.qa/"+(900000+i);
            String name=i==7331?"Пятый полёт":i==1302?"Шестой полёт":"Станция "+i;
            generated.add(new Track(id,name,"Группа "+i,id,"","WAV",100000));
        }
        generated.add(new Track("910000","Дальний полёт","Группа","ym:910000","","",100000));
        generated.prepareIndex();
        long[] cost=new long[3];
        ui(()->{
            put("offline","1");put("motion","0");put("transitions","0");
            main.switchTab("home");main.act("search");main.hideKeyboard();
            library.adopt(generated);
            history.clear();history.add(generated.get(7331));
            long cpu=Debug.threadCpuTimeNanos();
            main.search.setText("полет");
            cost[0]=Debug.threadCpuTimeNanos()-cpu;
        });
        await("large-cold-and-offline",()->main.visible.size()==2&&main.visible.get(0)==generated.get(7331)
            &&main.visible.get(1)==generated.get(1302));
        ui(()->{
            long cpu=Debug.threadCpuTimeNanos();
            main.search.setText("полет 130");
            cost[1]=Debug.threadCpuTimeNanos()-cpu;
        });
        await("large-narrowed",()->main.visible.size()==1&&main.visible.get(0)==generated.get(1302));
        ui(()->{
            long cpu=Debug.threadCpuTimeNanos();
            for(String term:new String[]{"с","ст","стан","станция","станция 11","станция 11999","полет","станция 11998"})
                main.search.setText(term);
            cost[2]=Debug.threadCpuTimeNanos()-cpu;
        });
        await("large-latest-query",()->main.visible.size()==1&&main.visible.get(0)==generated.get(11998));
        note("large-count="+count+" cold-us="+cost[0]/1000+" refined-us="+cost[1]/1000+" eight-edits-us="+cost[2]/1000);
        ui(()->{
            Track last=library.get(11998);
            main.search.setText("метель");
            library.set(11998,new Track(last.id,"Метель",last.artist,last.source,"","WAV",100000));
            main.searchPanel.refresh(false);
        });
        await("large-same-size-library-change",()->main.visible.size()==1&&main.visible.get(0).title.equals("Метель"));
        ui(()->{
            main.search.setText("станция");
            main.switchTab("home");
        });
        SystemClock.sleep(900);
        ui(()->{
            expect(main.page.equals("home")&&main.visible.size()<=4,"late search crossed navigation");
        });
        note("large-search-exit");
        // Sort + type immediately, before the first result is delivered.
        AtomicReference<android.widget.EditText> field=new AtomicReference<>();
        ui(()->{
            put("sort.saved","1");
            main.go("downloads");
            android.widget.EditText view=(android.widget.EditText)described(main.body,"Поиск по скачанным");
            expect(view!=null,"missing file search");
            field.set(view);view.setText("станция");view.setText("полет");
        });
        await("large-device-order",()->main.visible.size()==2&&main.visible.get(0)==generated.get(7331)
            &&main.visible.get(1)==generated.get(1302));
        ui(()->{
            field.get().setText("станция 11999");
            field.get().setText("полет 130");
        });
        await("large-device-narrow",()->main.visible.size()==1&&main.visible.get(0)==generated.get(1302));
        ui(()->{
            expect(described(main.body,"Поиск по скачанным")==field.get(),"file input replaced");
            field.get().setText("");
            expect(main.visible.size()==count&&main.visible.get(0)==generated.get(count-1),"file reset");
            field.get().setText("станция");
            main.switchTab("home");
        });
        SystemClock.sleep(900);
        ui(()->{
            expect(main.page.equals("home")&&main.visible.size()<=4,"late file search");
            put("offline","0");put("sort.saved","0");
        });
        note("large-device-exit");
    }
    // A surviving paused notification may start the service before any
    // Activity. Hold the library worker at its first synchronized read. The
    // main looper still has to respond while that lock is held.
    private void startFromNotification(Context c)throws Exception{
        int previous=0x01000021;
        String uri="content://app.local.yandexmusicbld.qa/1";
        ui(()->{
            Core.boot(c);
            expect(!Net.signed()&&!Startup.ready&&Playback.self==null,"cold test requires isolated process");
            put("playbackNotice",""+previous);put("index","0");put("elapsed","0");
            put("resume","1");put("private","1");put("offline","0");
            Store.writeUser("queue",Collections.singletonList(new Track(uri,"Начало","Тест",uri,"","WAV",150000)));
        });
        Intent intent=new Intent(c,Playback.class).setAction("toggle").putExtra("playbackNotice",previous);
        try{
            CountDownLatch alive=new CountDownLatch(1);
            AtomicBoolean pending=new AtomicBoolean();
            synchronized(RsResources.class){
                c.startService(intent);
                long until=SystemClock.uptimeMillis()+18000;
                Net.ui.post(new Runnable(){
                    public void run(){
                        if(Playback.self!=null){
                            pending.set(!Startup.ready&&current()==null&&!Playback.playing());alive.countDown();
                        }else if(SystemClock.uptimeMillis()<until)Net.ui.postDelayed(this,30);
                    }
                });
                expect(alive.await(20,TimeUnit.SECONDS)&&pending.get(),"service blocked main looper on library");
            }
            note("cold-main-responsive");
            await("cold-notification-play",()->Startup.ready&&current()!=null&&uri.equals(current().source)&&
                Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
            c.startService(intent);
            await("old-card-rejected",()->Playback.playing()&&Playback.elapsed()>900);
        }finally{
            c.stopService(intent);
        }
        await("cold-service-stop",()->Playback.self==null);
        String origin=get("origin"),wave=get("wave");
        try{
            coldForegroundSelections();
        }finally{
            c.stopService(intent);
            await("cold-selections-stop",()->Playback.self==null);
            ui(()->{
                queue.clear();index=-1;saveQueue();put("private","0");
                put("origin",origin);put("wave",wave);put("elapsed","0");
            });
        }
    }
    private void coldForegroundSelections(){
        String base="content://app.local.yandexmusicbld.qa/";
        Track stale=new Track(base+"slow-stale","Первый","Тест",base+"slow-stale","","WAV",150000);
        Track latest=new Track(base+"2","Второй","Тест",base+"2","","WAV",150000);
        int opened=Tones.opened.get(),before=PlayTiming.flow();
        ui(()->{
            expect(Startup.ready&&Playback.self==null,"cold selections require a stopped service");
            // Both starts reach Android before the main looper can deliver either intent.
            Core.select(Collections.singletonList(stale),0,false);
            Core.select(Collections.singletonList(latest),0,false);
            expect(Playback.self==null&&current()==latest,"selections were not queued together");
        });
        AtomicReference<Deck> selected=new AtomicReference<>();
        AtomicInteger position=new AtomicInteger();
        await("cold-selections-playing",()->{
            Deck active=Playback.audible();
            if(active==null||Playback.elapsed()<=0)return false;
            // A stale intent could also open the newest item twice. Each deck
            // gets a distinct flow and a singleton queue has no successor.
            expect(active.track==latest&&active.flow==before+1,"stale selection started a decoder");
            selected.set(active);position.set(Playback.elapsed());return true;
        });
        // Let the foreground-start deadline pass with the main looper free.
        SystemClock.sleep(12000);
        ui(()->{
            Deck active=selected.get();
            expect(Playback.self==active.service&&Playback.audible()==active&&current()==latest&&
                Playback.elapsed()>position.get()+3000,"latest cold selection did not keep playing");
            expect(Tones.opened.get()==opened,"stale document opened");
            expect(ScreenOffChecks.foreground(active.service),"not in foreground");
            if(Build.VERSION.SDK_INT>=29)expect((active.service.getForegroundServiceType()&
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)!=0,"missing playback foreground service");
        });
        note("cold-selections-survived");
    }
    private void slowDocumentSkips(){
        ArrayList<Track> items=new ArrayList<>();
        for(String path:new String[]{"slow-one","slow-two","wav"}){
            String uri="content://app.local.yandexmusicbld.qa/"+path;
            items.add(new Track(uri,"Трек","Локально",uri,"","WAV",150000));
        }
        Tones.opened.set(0);Tones.cancelled.set(0);
        ui(()->{
            put("preload","0");put("repeat","0");put("shuffle","0");put("private","1");
            select(items,0,false);
        });
        await("provider-first-request",()->Tones.opened.get()==1||!Playback.error.isEmpty()||Playback.playing()&&!Playback.waiting());
        expect(Tones.opened.get()==1&&Playback.waiting(),"first provider not waiting");
        ui(()->Playback.self.step("next"));
        await("provider-second-request",()->Tones.opened.get()==2&&Tones.cancelled.get()>=1||!Playback.error.isEmpty()||Playback.playing()&&!Playback.waiting());
        expect(Tones.opened.get()==2&&Tones.cancelled.get()==1,"first cancellation not delivered");
        ui(()->Playback.self.step("next"));
        await("provider-plays-last",()->current()==items.get(2)&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
        await("provider-second-cancel",()->Tones.cancelled.get()==2);
        ui(()->{
            expect(Playback.error.isEmpty(),"stale provider error");
            Playback.self.pause();queue.clear();index=-1;saveQueue();put("private","0");
        });
        note("cancelled-both-providers-without-waiting-for-timeout");
    }
    private boolean slowDocuments;
    private boolean musicCheck,liveSaveCheck,fileHandoff,likesReturn,waveControls,pulseCheck,pulseStream,pulseEco,removeCheck,smartCheck, notificationCheck, measure, longWave, preloadWave, motionCheck, transportCheck, screenOffCheck, screenOffPlayer, hardware, uiAudit;
    private boolean flacCache,ecoFade,cacheRecovery,waveFade;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        String mode=b==null?"smoke":b.getString("mode","smoke");
        runId=b==null?"":b.getString("runId","");
        flacCache="flac-cache".equals(mode);
        ecoFade="eco-fade".equals(mode);
        waveFade="wave-fade".equals(mode);
        cacheRecovery="cache-recovery".equals(mode);
        notificationCheck="cold-service".equals(mode);
        upgradeCheck="upgrade-check".equals(mode);waveTiles="wave-tiles".equals(mode);preferencesIo="prefs-io".equals(mode);preferenceBinding="settings-rebind".equals(mode);playerBinding="player-rebind".equals(mode);
        largeSearch="search-big".equals(mode);
        measure="performance".equals(mode);preloadWave="wave-preload".equals(mode);
        longWave=preloadWave||"wave-perf".equals(mode);
        likesReturn="likes-return".equals(mode);
        musicCheck="public-music".equals(mode);liveSaveCheck="live-save".equals(mode);
        fileHandoff="file-handoff".equals(mode);
        motionCheck="motion".equals(mode);transportCheck=fileHandoff||"transport".equals(mode);
        waveControls="wave-controls".equals(mode);
        pulseStream="pulse-stream".equals(mode);
        pulseEco="pulse-eco".equals(mode);
        pulseCheck=pulseStream||pulseEco||"pulse-audio".equals(mode);
        removeCheck="remove-downloads".equals(mode);
        smartCheck="smart-preload".equals(mode);
        slowDocuments="cancel-io".equals(mode);
        screenOffPlayer="screen-off-player".equals(mode);screenOffCheck=screenOffPlayer||"screen-off".equals(mode);hardware="hardware".equals(mode);uiAudit="ui-cost".equals(mode);
        panels="panels".equals(mode);visual="visual".equals(mode);iconCheck="icons".equals(mode);
        logs="logs".equals(mode);
        betaHistory="beta-history".equals(mode);
        waveCheck="wave".equals(mode);homeUi="home-ui".equals(mode);uiCheck=homeUi||"interface".equals(mode);
        if("sections".equals(mode)){matrixWidth=390;matrixHeight=842;sections=true;}
        if("narrow".equals(mode)){matrixWidth=320;matrixHeight=680;}
        if("landscape".equals(mode)){matrixWidth=720;matrixHeight=340;}
        if("tablet".equals(mode)){matrixWidth=800;matrixHeight=480;}
        if("phone".equals(mode)){matrixWidth=390;matrixHeight=842;}
        releaseArt="release-art".equals(mode);
        controlsArt="controls-art".equals(mode);
        parity=releaseArt||controlsArt||"parity".equals(mode)||matrixWidth!=0;focus="focus".equals(mode);deviceCheck="device".equals(mode);
        libraryCheck="library".equals(mode);
        newsCheck="news".equals(mode);catalogCheck="catalog".equals(mode);actionCheck="actions".equals(mode);
        quick="fade".equals(mode);searchOnly="search".equals(mode);fixture=musicCheck||liveSaveCheck||upgradeCheck||waveTiles||preferencesIo||preferenceBinding||playerBinding||likesReturn||waveControls||pulseCheck||removeCheck||smartCheck||largeSearch||uiAudit||hardware||screenOffCheck||transportCheck||motionCheck||longWave||measure||uiCheck||waveCheck||actionCheck||catalogCheck||newsCheck||deviceCheck||focus||parity||libraryCheck||searchOnly||"cloud".equals(mode);remote="remote".equals(mode);
        start();
    }
    @Override public void onStart(){
        Bundle out=new Bundle();boolean success=false;
        try{
            Context c=getTargetContext();
            c.deleteFile("qa-results");
            c.getSharedPreferences("bld",0).edit().putString("introduced","1").commit();
            if(runId.matches("[0-9-]{3,48}"))note("run-"+runId);
            if(notificationCheck){startFromNotification(c);note("PASS");success=true;return;}
            if(iconCheck){checkIcons(c);note("PASS");success=true;return;}
            Intent launch=new Intent(c,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);
            long launchStart=SystemClock.elapsedRealtime();
            main=(Main)startActivitySync(launch);note("start");
            await("library-ready",()->Startup.ready&&main.active);
            if(upgradeCheck){verifyUpgrade();note("PASS");success=true;return;}
            if(longWave)note("startActivitySync_ms="+(SystemClock.elapsedRealtime()-launchStart));
            ui(()->{
                if(main.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()))cleanFixture();
                expect(!Net.signed(),"only on a clean emulator");
                if(current()!=null&&current().id.endsWith("/2")){
                    expect(current().id.endsWith("/2"),"restored queue index");
                    expect(library.size()>=2,"restored library");note("restored");
                }
                queue.clear();index=-1;library.clear();history.clear();likes.clear();
                put("fade","0");put("speed","100");put("limit","0");put("motion","0");put("eco","0");put("offline","0");main.switchTab("home");
            });
            if(ecoFade||cacheRecovery||waveFade){
                ui(()->main.login());
                await("test-login",()->Net.signed()&&Net.uid().equals(Fixtures.user));
                if(ecoFade)ecoFade();else if(waveFade)waveFade();else cacheRecovery();
                note("PASS");success=true;return;
            }
            if(flacCache){
                ui(()->{put("quality","lossless");put("musicCache","1");put("audioMB","128");
                    put("wifi","0");put("preload","0");main.login();});
                await("test-login",()->Net.signed()&&Net.uid().equals(Fixtures.user));
                FlacChecks.run(this::note);
                note("PASS");success=true;return;
            }
            if(betaHistory){betaHistory();note("PASS");success=true;return;}
            if(visual){appearance();note("PASS");success=true;return;}
            if(fixture){cloud();note("PASS");success=true;return;}
            if(panels){importAndTimer();note("PASS");success=true;return;}
            if(remote){controllers();note("PASS");success=true;return;}
            if(logs){diagnostics();note("PASS");success=true;return;}
            if(slowDocuments){
                DocumentChecks.staleCovers(this,main);
                note("stale-cover-reads-cancelled");
                slowDocumentSkips();note("PASS");success=true;return;
            }
            if(quick){
                String base="content://app.local.yandexmusicbld.qa/";
                Track first=new Track(base+"1","Раз","Трек 1",base+"1","","WAV",150000);
                Track second=new Track(base+"2","Два","Трек 2",base+"2","","WAV",150000);
                ui(()->{Core.add(second);Core.add(first);saveLibrary();likes.add(first.id);persistLikes();});
                note("curve-limit-"+android.media.VolumeShaper.Configuration.getMaximumCurvePoints());
                coldFamilyRejection();
                restoredScrub(first,second);
                recovery(first,Integer.MIN_VALUE,false);
                recovery(first,-19,false);
                recovery(first,-19,true);
                changeDuringRetry(first,second);
                transitions(first,second);note("PASS");success=true;return;
            }
            bulletins();
            shot("home");
            covers();
            ui(()->{main.act("profile");main.act("updates");expect(main.page.equals("updates"),"routing");});
            await("release-cover-ready",()->main.alpha!=null&&main.alpha.loaded());
            ui(()->{
                main.alpha.images(ReleaseImages.UNAVAILABLE);
                expect(main.alpha.loaded(),"late worker failure replaced decoded version");
            });
            shot("updates");
            ui(()->{main.onBackPressed();main.act("settings");main.act("opt");expect(main.page.equals("opt"),"settings");});
            shot("opt");
            String prefix="content://app.local.yandexmusicbld.qa/";
            codecs(prefix);
            checkGestures();
            Track a=new Track(prefix+"1","Пульс","Тест плеера",prefix+"1","","WAV · 16 кГц",150000);
            Track b=new Track(prefix+"2","Второй трек","Локальный тест",prefix+"2","","WAV · 16 кГц",150000);
            ui(()->{Core.add(b);Core.add(a);saveLibrary();likes.remove(a.id);main.like(a);main.switchTab("likes");expect(main.visible.size()==1,"liked");});
            shot("likes");stopGesture();
            ui(()->{main.switchTab("collection");main.act("local");expect(main.visible.size()==2,"local filter");main.act("all");});
            await("playing",()->Playback.playing()&&Playback.elapsed()>0&&Playback.duration()>=149000);
            ui(()->{main.act("play");});
            await("pause",()->!Playback.playing()&&Playback.self!=null);
            ui(()->Playback.seek(21000));
            await("seek",()->Math.abs(Playback.elapsed()-21000)<3000);
            ui(()->main.act("player"));
            shot("player");
            ui(()->{main.act("play");Playback.timer(15);expect(Playback.sleepAt>0,"timer start");Playback.timer(0);expect(Playback.sleepAt==0,"timer cancel");});
            await("resume",()->Playback.playing()&&Playback.elapsed()>21000);
            ui(()->main.act("next"));
            await("next",()->current()==b&&Playback.playing()&&Playback.elapsed()>0);
            ui(()->{main.act("play");});
            await("re-pause",()->!Playback.playing());
            ui(()->{main.act("queue");expect(main.visible.size()==(main.immersiveQueue()?queue.size()-1-index:queue.size()),"queue");main.switchTab("collection");});
            shot("collection");
            ui(()->{main.act("profile");main.act("updates");});
            shot("updates-mini");
            expect(Lyrics.Sheet.parse("[00:00.01]a\n[00:02.30]b").lineAt(2500)==1,"lyrics");
            note("lyrics");
            ui(()->{
                expect(history.size()==2&&history.get(0)==b,"recently played order");
                Core.enqueue(a,true);expect(queue.size()==3&&queue.get(2).id.equals(a.id),"play-next");
                Core.removeQueued(queue.get(2),0);
                Core.removeQueued(b,1);
                expect(queue.size()==3&&current()==b,"queue ignores moved and active rows");
                Core.removeQueued(queue.get(2),2);expect(queue.size()==2&&current()==b,"queue remove");
                List<Track> restored=new ArrayList<>();expect(Store.read(Store.userKey("queue"),restored)&&restored.size()==2,"save queue");
                main.switchTab("home");main.act("profile");main.act("settings");main.act("equalizer");expect(main.page.equals("equalizer"),"EQ screen");
                main.act("toggle:equalizer");
                if(on("equalizer")){
                    ToneControls.select(main,5);
                    expect(ToneControls.preset()==5&&ToneControls.half(1)==9,"curve value");
                    main.act("flat");expect(ToneControls.preset()==1&&ToneControls.half(1)==0,"reset EQ");
                    main.act("toggle:equalizer");
                    note("eq-enabled-reset");
                }else{note("eq-unavailable");Playback.error="";}
                expect(!on("equalizer"),"EQ bypass");
                main.onBackPressed();main.act("journal");
                expect(main.page.equals("journal")&&on("diagnostics"),"journal page");
                main.act("toggle:diagnostics");expect(!on("diagnostics"),"logging disabled");
                main.act("toggle:diagnostics");
                main.onBackPressed();main.act("quality");main.act("quality:high");expect(get("quality").equals("high"),"quality mode");
                main.act("quality:lossless");
                main.onBackPressed();main.act("transfers");expect(main.page.equals("transfers")&&Transfers.left()==0,"empty transfers");
                main.act("storage");expect(main.page.equals("storage"),"storage screen");
                main.onBackPressed();main.onBackPressed();main.act("opt");main.act("toggle:limit");
                expect(main.page.equals("opt"),"optimization state");
                main.switchTab("likes");main.act("search");main.search.setText("Второй");expect(main.visible.size()==1,"local search");
                main.onBackPressed();expect(main.page.equals("likes"),"back from search");
            });
            note("queue-persistence-forms");
            AtomicReference<String> log=new AtomicReference<>();
            Journal.recent(log::set);await("journal-readable",()->log.get()!=null);
            expect(log.get().contains("action")&&!log.get().contains("Второй"),"sanitized logs");
            Journal.operation("api_error","tracks",429);Journal.event("playing",100);
            log.set(null);Journal.recent(true,log::set);await("journal-filter",()->log.get()!=null);
            expect(log.get().contains("api_error tracks 429")&&!log.get().contains("playing"),"failure category");
            ui(()->{put("diagnostics","0");Journal.event("test_hidden",443);put("diagnostics","1");});
            log.set(null);Journal.recent(log::set);await("journal-disabled",()->log.get()!=null);
            expect(!log.get().contains("test_hidden"),"respect opt out");
            transitions(a,b);note("PASS");success=true;
        }catch(Throwable failure){
            note("FAIL "+Log.getStackTraceString(failure));out.putString("failure",Log.getStackTraceString(failure));Log.e("BldSmoke","FAIL",failure);
        }finally{
            if(main!=null)ui(()->{if(fixture)cleanFixture();main.stopService(new Intent(main,Playback.class));main.finish();});
            out.putString("tests",seen.toString());finish(success?Activity.RESULT_OK:Activity.RESULT_CANCELED,out);
        }
    }
}
