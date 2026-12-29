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
        long end=SystemClock.uptimeMillis()+210000;
        AtomicBoolean ok=new AtomicBoolean();
        do{
            ui(()->ok.set(criterion.getAsBoolean()));
            if(ok.get()){note(stage);return;}
            SystemClock.sleep(350);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError(stage+" failed: "+Playback.error);
    }
    private static View described(View node,String start){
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
        await("layout-"+label,()->main.active&&!main.root.isLayoutRequested()&&main.root.getHeight()>50&&main.body.getWidth()>1);
        AtomicReference<Bitmap> frame=new AtomicReference<>();
        ui(()->{
            View root=main.root;
            Bitmap bitmap=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(bitmap);root.draw(canvas);
            if(label.startsWith("login-")&&Fixtures.holdLogin&&main.signIn!=null&&main.signIn.ready()){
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
        ui(()->{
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
        for(String ext:new String[]{"mp3","m4a","flac"}){
            Track test=new Track(prefix+ext,ext,"Тест кодека",prefix+ext,"",ext,45000);
            ui(()->select(Collections.singletonList(test),0,false));
            await("decode-"+ext,()->current()==test&&Playback.playing()&&Playback.elapsed()>0&&Playback.duration()>=44000);
            ui(()->Playback.self.pause());
            await("stop-"+ext,()->!Playback.playing());
        }
        ui(()->{history.clear();queue.clear();index=-1;main.stopService(new Intent(main,Playback.class));});
        await("service-release",()->Playback.self==null);
    }
    private void controllers(){
        // Repeated media sources still need distinct, short-lived controller IDs.
        ArrayList<Track> group=new ArrayList<>();
        String prefix="content://app.local.yandexmusicbld.qa/";
        for(int i=1;i<=53;i++){
            String url=prefix+(1+(i%2));
            group.add(new Track(url,"Часть "+i,"Дорога",url,"","WAV",150000));
        }
        ui(()->{
            Core.add(group.get(0));Core.add(group.get(1));saveLibrary();
            put("shuffle","0");put("preload","0");Core.select(group,24,false);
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
        controls.seekTo(24000L);
        await("controller-seek",()->!Playback.waiting()&&Math.abs(Playback.elapsed()-24000)<2500);
        if(Build.VERSION.SDK_INT>=29){
            controls.setPlaybackSpeed(1.25f);
            await("controller-rate",()->number("speed",100)==125&&!Playback.playing());
            controls.setPlaybackSpeed(1f);
            await("controller-reset-rate",()->number("speed",0)==100&&!Playback.playing());
        }
        controls.skipToQueueItem(list.get(12).getQueueId());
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
        ui(()->{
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
            oldDismissal=Playback.self.command("stop",4);
            oldNotice=number("playbackNotice",0);
            Playback.self.pause();put("resume","1");
            main.stopService(new Intent(main,Playback.class));
        });
        await("restored-scrub-stop",()->Playback.self==null);
        ui(()->{
            Playback.seek(47000);
            expect(!Playback.playing()&&number("elapsed",-1)==47000,"store paused seek");
            put("elapsed","0");Playback.discardSeek();
        });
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
            main.switchTab("likes");main.savedOnly=true;main.draw();expect(main.visible.size()==2,"saved includes unliked local");
            main.savedOnly=false;main.draw();expect(main.visible.size()==1,"only favorites");main.switchTab("home");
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
            int silver=0,blood=0;
            for(int y=0;y<256;y+=2)for(int x=0;x<256;x+=2){
                int pixel=frame.getPixel(x,y);
                if(Color.alpha(pixel)>200&&Color.green(pixel)>184)++silver;
                if(Color.alpha(pixel)>200&&Color.red(pixel)>120&&Color.green(pixel)<100)++blood;
            }
            expect(silver>230&&blood>350,"visible logo");
            if(Build.VERSION.SDK_INT>=33)
                expect(((android.graphics.drawable.AdaptiveIconDrawable)icon).getMonochrome()!=null,"tonal icon");
        });
        try(FileOutputStream stream=main.openFileOutput("qa-launcher.png",0)){
            frame.compress(Bitmap.CompressFormat.PNG,90,stream);
        }catch(IOException e){throw new AssertionError(e);}
        frame.recycle();note("adaptive-launcher");
    }
    private void appearance(){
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
            ui(()->main.signIn.dialog.cancel());
            await("challenge-cancelled",()->main.signIn==null&&request!=Net.epoch&&!Net.signed());
            Fixtures.holdLogin=false;
            ui(()->{main.act("profile");expect(main.page.equals("profile"),"profile");});
            shot("profile");
            ui(()->main.act("settings"));
            shot("settings");
            ui(()->described(main.body,"К разделу «Загрузки»").performClick());
            await("settings-jump",()->main.scroll.getScrollY()>0&&described(main.header,"В начало настроек").getVisibility()==View.VISIBLE);
            ui(()->described(main.header,"В начало настроек").performClick());
            await("settings-top",()->main.scroll.getScrollY()==0);
            ui(()->{main.act("opt");expect(main.page.equals("opt"),"settings → optimization");});
            ui(()->{if(!on("limit"))main.act("toggle:limit");});
            await("fps-shown",()->on("limit")&&described(main.body,"Лимит FPS")!=null);
            shot("fps-enabled");
            ui(()->{main.act("toggle:limit");main.onBackPressed();main.act("storage");});
            shot("storage");
            ui(()->{main.onBackPressed();main.act("updates");});
            await("rs-update",()->main.alpha instanceof RsUpdateHero&&described(main.body,"Версия 0.1.0")!=null);
            ui(()->expect(Updates.entries.stream().filter(r->r.version.equals(Updates.version)).count()==1&&
                includes(main.body,"Первая Alpha.")&&includes(main.body,"тема Blood")&&Updates.next==null,"bundled release"));
            note("offline-version-history");
            shot("updates-dark");
            ui(()->{described(main.body,"Версия 0.1.0").performClick();});
            await("rs-update-fold",()->!main.body.isLayoutRequested()&&described(main.body,"Версия 0.1.0")!=null);
            ui(()->{described(main.body,"Версия 0.1.0").performClick();main.onBackPressed();});
            ui(()->{main.act("appearance");expect(main.page.equals("appearance"),"appearance");});
            recreate(observer,"light",()->main.act("theme:light"));
            ui(()->expect(Art.light&&main.page.equals("appearance")&&contains(main.body,"Светлая"),"light theme restored"));
            shot("appearance-light");
            ui(()->{main.onBackPressed();expect(main.page.equals("settings"),"restore settings stack");main.act("updates");});
            shot("updates-light");
            ui(()->main.switchTab("home"));shot("home-light");
            ui(()->{main.switchTab("collection");main.act("settings");main.act("appearance");});
            recreate(observer,"amoled",()->main.act("theme:amoled"));
            ui(()->expect(!Art.light&&Art.INK==Color.BLACK&&main.page.equals("appearance"),"AMOLED"));
            shot("appearance-black");
            recreate(observer,"blood",()->main.act("theme:blood"));
            ui(()->{expect(Art.blood&&!Art.light,"separate Blood theme");main.act("updates");});
            shot("blood-updates");
            ui(()->main.onBackPressed());
            recreate(observer,"night",()->main.act("theme:dark"));
            ui(()->{
                expect(!Art.light&&!on("amoled"),"dark");
                main.onBackPressed();main.act("navigation");
            });
            shot("navigation");
            ui(()->{main.onBackPressed();put("equalizer","1");main.act("equalizer");ToneControls.select(main,1);});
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
            for(String label:new String[]{"Все лайки","Скачанные"}){
                android.widget.TextView word=(android.widget.TextView)find(main.body,label);
                expect(word!=null&&word.getLayout()!=null&&word.getLayout().getEllipsisCount(0)==0,
                    "clipped likes tab "+label);
            }
        });
        note("likes-tabs-fit");
    }
    private void searchResults(){
        ui(()->{main.switchTab("home");put("tabs","");main.act("search");});
        await("explore-search",()->contains(main.root,"Сейчас слушают"));
        await("trending-query",()->contains(main.body,"Море волн"));
        ui(()->main.search.setText("Зеркала"));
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
        ui(()->main.searchPanel.request(1));
        await("more-search",()->main.matches.size()==4&&main.searchPanel.next==2);
        int count=Collections.frequency(Fixtures.events,"/search");
        ui(()->{main.search.setText("https://music.yandex.ru/artist/91");main.searchRequest.run();});
        expect(Collections.frequency(Fixtures.events,"/search")==count,"never send link to search");
        note("link-not-searched");
        ui(()->{
            described(main.root,"Очистить поиск").performClick();
            expect(main.query.isEmpty()&&main.searchPanel.sections.isEmpty(),"clear all search sections");
            main.hideKeyboard();
        });
        ui(()->main.onBackPressed());
    }
    private void accountRegression()throws Exception{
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
        ui(()->{put("private","0");put("family","0");put("musicCache","1");put("preload","0");put("eco","0");put("wifi","0");main.login();});
        await("test-login",()->Net.signed()&&Net.uid().equals(Fixtures.user));
        expect(!get("access").contains("local-qa-session")&&Net.access().equals("local-qa-session"),"Keystore");
        note("keystore");
        String identity=Net.deviceId();
        expect(Net.deviceHeader().contains("os=Android")&&Net.deviceHeader().contains("device_id="),"mobile profile");
        await("six-likes",()->likes.size()==6&&library.size()==6&&!Likes.updating());
        ui(()->expect(library.lookup("2")!=null&&library.deviceCount()==0,"remote lookup"));
        expect(library.lookup("3").explicit&&!library.lookup("3").title.contains("🅴"),"mapped warning");
        note("indexed-library");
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
        try(StreamCache blocked=StreamCache.open(prepared,new Net.Stream("https://audio.invalid/limited","FLAC","0"),get("quality"))){
            expect(blocked!=null&&blocked.getSize()>65536,"large range fixture");
            try{blocked.readAt(65536,new byte[1],0,1);throw new AssertionError("accepted HTTP 429");}
            catch(java.io.IOException e){expect(blocked.refusal()!=null&&blocked.refusal().code==429,"throttled range cannot switch transport");}
        }
        note("audio-server-refusal");
        Transfers.file(prepared).delete();
        ui(()->{Offline.refresh();queue.clear();index=-1;main.switchTab("home");put("family","1");});
        await("empty-before-prepare",()->!Offline.playable(prepared)&&!Transfers.loading);
        ui(()->{put("preload","1");FirstWave.maybe(main);FirstWave.maybe(main);});
        await("prepared-first",FirstWave::primed);
        ui(()->{
            expect(!Playback.playing()&&current()==null,"preparing never starts playback");
            main.wave("");
        });
        await("wave-filter-and-stream",()->current()!=null&&current().id.equals("2")&&Playback.playing()&&Playback.elapsed()>0);
        expect(Collections.frequency(Fixtures.events,"/rotor/session/new")==1,"one wave request");
        expect(Collections.frequency(Fixtures.events,"/get-file-info")==1,"one source request");
        note("shared-first-request");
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
        note("stream-metadata");
        shot("cloud-player");
        ui(()->main.stopService(new Intent(main,Playback.class)));
        await("paused-measurement-kept",()->Playback.self==null&&Playback.formatFor(current()).contains("44,1 кГц")&&Playback.signal(current(),true).contains("Без потерь"));
        ui(()->main.menu(current()));
        await("track-actions",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested()&&
            described(main.options.getWindow().getDecorView(),"Слушать следующим")!=null&&
            described(main.options.getWindow().getDecorView(),"Скачать")!=null);
        shot("track-menu");
        ui(()->main.options.dismiss());
        await("track-actions-closed",()->main.options==null);
        ui(()->{
            View quality=described(main.body,"Качество звука");
            View header=described(main.header,"Качество звука");
            expect(header!=null&&header.isClickable()&&quality instanceof Art&&quality!=header&&
                quality.performClick(),"quality tool missing");
        });
        await("signal-measured",()->main.signalPanel!=null&&main.signalPanel.dialog.isShowing()&&
            !signalDecor().isLayoutRequested()&&signalDecor().getWidth()>80&&contains(signalDecor(),"44,1 кГц")&&
            includes(signalDecor(),"Стерео")&&contains(signalDecor(),"Без потерь")&&contains(signalDecor(),"Из сети")&&
            contains(signalDecor(),"Предпочитаемое качество")&&contains(signalDecor(),"Превосходное"));
        shot("cloud-signal");
        ui(()->described(signalDecor(),"Оптимальное").performClick());
        await("signal-choice-keeps-source",()->"normal".equals(get("quality"))&&contains(signalDecor(),"FLAC")&&
            contains(signalDecor(),"Без потерь")&&described(signalDecor(),"Оптимальное").isSelected());
        ui(()->described(signalDecor(),"Превосходное").performClick());
        await("signal-restore",()->"lossless".equals(get("quality"))&&described(signalDecor(),"Превосходное").isSelected());
        ui(()->described(signalDecor(),"Закрыть").performClick());
        await("signal-close",()->main.signalPanel==null);
        expect(!Fixtures.events.contains("/tracks/2/similar"),"no hidden recommendations");
        ui(()->{main.scroll.scrollTo(0,99999);});
        await("lazy-related",()->contains(main.root,"Похожие треки")&&contains(main.root,"Авторы и описание"));
        ui(()->main.scroll.scrollTo(0,99999));
        shot("cloud-details");
        expect(Collections.frequency(Fixtures.events,"/tracks/2/similar")==1,"one similar request");
        ui(()->{main.scroll.scrollTo(0,0);main.act("lyrics");});
        await("lyrics-visible",()->main.lyricsPanel!=null&&main.lyricsPanel.isShowing()&&
            contains(main.lyricsPanel.getWindow().getDecorView(),"Глава 2"));
        ui(()->{
            View line=find(main.lyricsPanel.getWindow().getDecorView(),"Глава 2");
            ((android.widget.ListView)line.getParent()).performItemClick(line,1,1);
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
        ui(()->{
            expect(Fixtures.user.equals(Net.uid()),"fixture account");
            Transfers.file(sample).delete();Offline.refresh();
            put("offline","1");put("downloadQuality","lossless");
        });
        await("removed-for-saving",()->!Offline.saved(sample));
        ui(()->main.downloads.request(Arrays.asList(sample,sample),false));
        await("save-choices",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        ui(()->{
            View root=main.options.getWindow().getDecorView();
            expect(contains(root,"Скачать трек"),"deduplicated");
            described(root,"MP3 до 192").performClick();
            expect(described(root,"MP3 до 192").isSelected()&&Transfers.left()==0,"no implicit enqueue");
            main.options.cancel();
        });
        await("save-dismiss",()->main.options==null&&Transfers.left()==0);
        ui(()->main.downloads.request(Collections.singletonList(sample),false));
        await("save-present",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        shot("save-sheet");
        ui(()->{
            View root=main.options.getWindow().getDecorView();
            expect(described(root,"FLAC").isSelected(),"cancel restored quality");
            described(root,"В очередь").performClick();
        });
        await("save-confirmed",()->Transfers.left()==1&&main.options==null);
        put("downloadQuality","");
        ui(()->{Fixtures.network=0;put("offline","0");put("wifi","1");Transfers.order("resume");});
        await("wait-network",()->Transfers.left()==1&&Transfers.status.equals("Ждём сеть"));
        ui(()->{Fixtures.network=1;Transfers.policyChanged();});
        await("wait-wifi",()->Transfers.left()==1&&Transfers.status.equals("Ждём Wi-Fi"));
        ui(()->Transfers.order("pause"));
        await("download-manual-pause",()->Transfers.self==null&&Transfers.left()==1&&Transfers.status.equals("На паузе"));
        ui(()->{
            Track more=pl.tracks.get(2);
            Transfers.enqueue(Collections.singletonList(more),"lossless","likes");
            expect(Transfers.self==null&&Transfers.left()==2&&Transfers.pending(more)&&Transfers.status.equals("На паузе"),"auto-like respects pause");
            expect(Transfers.remove(more,false)&&Transfers.left()==1&&Transfers.pending(sample),"cancel second item");
            Transfers.order("resume");
        });
        await("download-user-resume",()->Transfers.left()==1&&Transfers.status.equals("Ждём Wi-Fi"));
        ui(()->{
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
        ui(()->{Playback.self.pause();main.switchTab("likes");main.savedOnly=true;main.draw();});
        await("offline-index",()->main.visible.stream().anyMatch(t->t.id.equals(sample.id)));
        note("offline-and-queue");
        ui(()->{put("offline","0");main.savedOnly=false;main.switchTab("home");});
        shot("cloud-home");
        ui(()->main.act("chart"));
        await("chart-open",()->main.page.equals("listing")&&main.visible.size()==2);
        ui(()->main.listing("artist","105","Север"));
        await("artist-open",()->main.browse.entity.equals("artist")&&main.visible.size()==3);
        await("artist-release",()->main.browse.hasArtist()&&main.browse.artist.profile.sub.contains("за месяц")
            &&main.browse.artist.blocks.get(2).items.size()==3
            &&described(main.root,"Новый релиз, Чистый свет")!=null);
        shot("cloud-artist");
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
        shot("cloud-overview");
        ui(()->main.navigation.open("concerts","Концерты"));
        await("concerts",()->contains(main.body,"Концерты для тебя"));
        searchResults();
        String sealed=get("access");
        String activeId=current().id;
        ui(()->{
            Net.invalidate();
            UserLibrary.signedOut();
            expect(!Net.signed()&&likes.isEmpty()&&queue.isEmpty()&&library.isEmpty()&&library.lookup("2")==null,"isolate logged out data");
            main.switchTab("home");
        });
        await("signed-out-player",()->Playback.self==null);
        Net.revokeAfterLogout(Net.epoch-1,sealed);
        expect(!Fixtures.events.contains("revoked-local-grant"),"stale request rejected");
        Net.revokeAfterLogout(Net.epoch,sealed);
        expect(Collections.frequency(Fixtures.events,"revoked-local-grant")==1&&SessionSecrets.open(sealed)==null,"revoke and forget local key");
        note("device-grant-revoked");
        ui(()->main.login());
        await("returning-session",()->Net.signed()&&likes.size()==6&&current()!=null&&current().id.equals(activeId));
        await("returning-library",()->!Likes.updating()&&Offline.saved(current()));
        expect(!Playback.playing(),"session restore should not autoplay");
        expect(identity.equals(Net.deviceId()),"installation ID must survive a library save");
    }
    private static View find(View v,String label){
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
        ui(()->{main.act("quality:high");main.act("downloadQuality");});
        await("quality-choices",()->main.options!=null&&main.options.isShowing()&&!main.options.getWindow().getDecorView().isLayoutRequested());
        shot("download-quality");
        ui(()->described(main.options.getWindow().getDecorView(),"Экономичное").performClick());
        await("separate-qualities",()->main.options==null&&get("downloadQuality").equals("low")&&get("quality").equals("high"));
        ui(()->{main.act("quality:lossless");main.act("downloadQuality");});
        await("reopen-quality",()->main.options!=null&&main.options.isShowing());
        ui(()->described(main.options.getWindow().getDecorView(),"Как при прослушивании").performClick());
        await("inherited-quality",()->main.options==null&&get("downloadQuality").isEmpty()&&Transfers.preferredQuality().equals("lossless"));
        ui(()->main.switchTab("home"));
    }
    private void importAndTimer()throws Exception{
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
            for(String label:new String[]{"Весь журнал","Очистить","Все события","Проблемы","Обновить список"}){
                android.widget.TextView button=(android.widget.TextView)described(main.root,label);
                expect(button!=null&&button.getLayout()!=null&&button.getLayout().getEllipsisCount(0)==0,
                    "clipped journal button "+label);
            }
        });
        note("journal-controls-fit");
        ui(()->described(main.root,"Проблемы").performClick());
        await("logs-localized-filter",()->{
            android.widget.TextView recentRows=main.root.findViewWithTag("rs-journal-preview");
            return main.issuesOnly&&recentRows.getText().toString().contains("HTTP 429")
                &&!recentRows.getText().toString().contains("Прочитано 491");
        });
        shot("journal-issues");
        ui(()->{described(main.root,"Очистить").performClick();
            expect(described(main.root,"Удалить")!=null,"missing clearing confirmation");
            described(main.root,"Отмена").performClick();
            expect(described(main.root,"Весь журнал")!=null,"cancel clearing journal");});
        ui(()->{main.act("toggle:diagnostics");expect(!on("diagnostics"),"logging disabled");
            Journal.event("test_hidden",443);main.act("toggle:diagnostics");});
        ok.set(null);Journal.save(android.net.Uri.parse("content://app.local.yandexmusicbld.qa/diagnostics"),ok::set);
        await("logs-export",()->ok.get()!=null);expect(ok.get(),"SAF export failed");
        try(FileInputStream in=app.openFileInput("qa-journal.txt")){
            String raw=Net.read(in,131072);
            expect(raw.contains("utc=")&&raw.contains("thread=")&&raw.contains("dt_ms=")&&raw.contains("cause=dns")
                &&!raw.contains(canary)&&!raw.contains("test_hidden")&&!raw.contains("https://"),"export privacy");
        }
        app.deleteFile("qa-journal.txt");ok.set(null);
        Journal.clear(ok::set);await("logs-clear",()->ok.get()!=null);expect(ok.get(),"clear journal");
        text.set(null);Journal.recent(text::set);await("logs-final",()->text.get()!=null);
        expect(!text.get().contains("library_rows 491"),"previous events visible");
    }
    private String runId="";
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        String mode=b==null?"smoke":b.getString("mode","smoke");
        runId=b==null?"":b.getString("runId","");
        panels="panels".equals(mode);visual="visual".equals(mode);
        logs="logs".equals(mode);
        libraryCheck="library".equals(mode);
        quick="fade".equals(mode);searchOnly="search".equals(mode);fixture=libraryCheck||searchOnly||"cloud".equals(mode);remote="remote".equals(mode);
        start();
    }
    @Override public void onStart(){
        Bundle out=new Bundle();boolean success=false;
        try{
            Context c=getTargetContext();
            c.deleteFile("qa-results");
            c.getSharedPreferences("bld",0).edit().putString("introduced","1").commit();
            if(runId.matches("[0-9-]{3,48}"))note("run-"+runId);
            Intent launch=new Intent(c,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);
            main=(Main)startActivitySync(launch);note("start");
            await("library-ready",()->Startup.ready&&main.active);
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
            if(visual){appearance();note("PASS");success=true;return;}
            if(fixture){cloud();note("PASS");success=true;return;}
            if(panels){importAndTimer();note("PASS");success=true;return;}
            if(remote){controllers();note("PASS");success=true;return;}
            if(logs){diagnostics();note("PASS");success=true;return;}
            if(quick){
                String base="content://app.local.yandexmusicbld.qa/";
                Track first=new Track(base+"1","Раз","Трек 1",base+"1","","WAV",150000);
                Track second=new Track(base+"2","Два","Трек 2",base+"2","","WAV",150000);
                ui(()->{Core.add(second);Core.add(first);saveLibrary();likes.add(first.id);persistLikes();});
                note("curve-limit-"+android.media.VolumeShaper.Configuration.getMaximumCurvePoints());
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
            ui(()->{main.act("queue");expect(main.visible.size()==2,"queue");main.switchTab("collection");});
            shot("collection");
            ui(()->{main.act("profile");main.act("updates");});
            shot("updates-mini");
            expect(Lyrics.Sheet.parse("[00:00.01]a\n[00:02.30]b").lineAt(2500)==1,"lyrics");
            note("lyrics");
            ui(()->{
                expect(history.size()==2&&history.get(0)==b,"recently played order");
                Core.enqueue(a,true);expect(queue.size()==3&&queue.get(2).id.equals(a.id),"play-next");
                Core.removeQueued(queue.get(2));expect(queue.size()==2&&current()==b,"queue remove");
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
