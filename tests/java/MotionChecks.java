package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.dp;

/** Exercise real traversals and interrupted transitions. No screenshots of
 * private screens or interaction with real accounts, even when reused. */
final class MotionChecks {
    private final Main m;
    private final Instrumentation runner;
    private final Consumer<String> result,shot;

    MotionChecks(Instrumentation runner,Main activity,Consumer<String> record,Consumer<String> capture){
        this.runner=runner;m=activity;result=record;shot=capture;
    }
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private void ui(Runnable command){
        AtomicReference<Throwable> failed=new AtomicReference<>();
        runner.runOnMainSync(()->{try{command.run();}catch(Throwable t){failed.set(t);}});
        if(failed.get()!=null)throw new AssertionError(failed.get());
    }
    private void until(String condition,BooleanSupplier query){
        long limit=SystemClock.elapsedRealtime()+20000;
        AtomicBoolean done=new AtomicBoolean();
        do {
            ui(()->done.set(query.getAsBoolean()));
            if(done.get())return;
            SystemClock.sleep(55);
        }while(SystemClock.elapsedRealtime()<limit);
        AtomicReference<String> state=new AtomicReference<>();
        ui(()->state.set(m.page+" active="+m.active+" focused="+m.root.hasWindowFocus()
            +" height="+m.root.getHeight()+" needsLayout="+m.root.isLayoutRequested()+" alpha="+m.root.getAlpha()
            +" y="+m.root.getTranslationY()+" offset="+m.transitions.pullOffset()+" views="+stage().getChildCount()
            +" behind="+stage().getChildAt(0).getVisibility()));
        throw new AssertionError(condition+" timed out on "+state.get());
    }
    private ViewGroup stage(){return (ViewGroup)m.root.getParent();}
    private int frames,empty,dockFrames,dockFaults;
    private Rect dockPosition;
    private final Rect dockNow=new Rect();
    private void dock(){
        View nav=m.root.getChildAt(m.root.getChildCount()-1);
        boolean placed=nav!=null&&nav.getGlobalVisibleRect(dockNow)&&dockNow.height()==dp(64);
        if(dockPosition==null){
            require(placed,"initial phone dock missing");
            dockPosition=new Rect(dockNow);return;
        }
        dockFrames++;
        if(!placed||!dockPosition.equals(dockNow))dockFaults++;
    }
    private final StringBuilder uncovered=new StringBuilder();
    private final ViewTreeObserver.OnPreDrawListener witness=this::observe;
    private boolean observe(){
        // A transition may legitimately have two pages, or one invisible
        // page below the player. There must be a painted content hierarchy
        // covering the viewport on every traversal, including reversals.
        ViewGroup parent=stage();
        if(!m.active||!parent.isShown()||parent.getHeight()==0)return true;
        frames++;
        if(dockPosition!=null)dock();
        for(int i=0;i<parent.getChildCount();i++){
            View child=parent.getChildAt(i);
            if(!(child instanceof ViewGroup)||child.getVisibility()!=View.VISIBLE||child.getAlpha()<.01f)continue;
            if(child.getHeight()>0&&child.getWidth()>0&&((ViewGroup)child).getChildCount()>0&&
                child.getTranslationY()<=1f)return true;
        }
        if(++empty<=4)uncovered.append(" ").append(m.page).append("#").append(frames)
                .append(" count=").append(parent.getChildCount()).append(" y=").append(m.root.getTranslationY());
        return true;
    }
    private static MotionEvent secondPointer(long time){
        MotionEvent.PointerProperties[] ids=new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] xy=new MotionEvent.PointerCoords[2];
        for(int i=0;i<2;i++){
            ids[i]=new MotionEvent.PointerProperties();ids[i].id=i;
            ids[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            xy[i]=new MotionEvent.PointerCoords();xy[i].x=16+i*20;xy[i].y=dp(170);
            xy[i].pressure=1;xy[i].size=1;
        }
        return MotionEvent.obtain(time,time+55,MotionEvent.ACTION_POINTER_DOWN|
            (1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,ids,xy,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
    }
    private void gestures(){
        ui(()->{
            long t=SystemClock.uptimeMillis();
            AtomicInteger dismissed=new AtomicInteger();
            FrameLayout panel=new FrameLayout(m);panel.layout(0,0,dp(360),dp(400));
            View handle=new View(m);panel.addView(handle);
            SheetPull pull=new SheetPull(panel,72,dismissed::incrementAndGet);
            MotionEvent press=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,16,0,0);
            MotionEvent move=MotionEvent.obtain(t,t+40,MotionEvent.ACTION_MOVE,16,dp(170),0);
            MotionEvent corner=MotionEvent.obtain(t,t+50,MotionEvent.ACTION_MOVE,dp(150),dp(60),0);
            MotionEvent multi=secondPointer(t);
            MotionEvent up=MotionEvent.obtain(t,t+90,MotionEvent.ACTION_UP,16,dp(170),0);
            MotionEvent cancel=MotionEvent.obtain(t,t+90,MotionEvent.ACTION_CANCEL,16,dp(170),0);
            try{
                Gestures drag=new Gestures(m);drag.start(press,false);drag.move(move);
                require(drag.drop(move,false)==dp(170),"initial player pull");
                drag.move(corner);
                require(drag.drop(corner,true)==dp(60),"lost captured axis");
                drag.move(multi);
                require(drag.multiple()&&"ignore".equals(drag.end(up,"player")),"second pointer dismissed player");
                for(int i=0;i<3;i++){
                    panel.animate().cancel();panel.setTranslationY(0);
                    pull.onTouch(handle,press);pull.onTouch(handle,move);
                    require(panel.getTranslationY()==dp(170),"sheet did not follow finger");
                    if(i==1)pull.onTouch(handle,multi);
                    pull.onTouch(handle,i==0?cancel:up);
                    require(dismissed.get()==(i==2?1:0),"unexpected sheet dismissal "+i);
                }
            }finally{
                press.recycle();move.recycle();corner.recycle();multi.recycle();up.recycle();cancel.recycle();
                panel.animate().cancel();
            }
        });
        result.accept("sheet-contact-cancel-multi-and-drag");
    }
    private void settled(String name){
        until(name+" settled",()->m.page.equals(name)&&m.active&&m.root.isLaidOut()&&!m.root.isLayoutRequested()
            &&m.root.getHeight()>0&&m.root.getAlpha()==1&&m.root.getTranslationY()==0&&m.transitions.pullOffset()==0&&
            (stage().getChildCount()==1||("player".equals(name)&&stage().getChildCount()==2&&
                stage().getChildAt(0).getVisibility()==View.INVISIBLE)));
        ui(()->require(m.root.isShown()&&m.root.getClipBounds()==null,"retained clip or invisible content"));
    }
    private void fallbackWave(){
        ui(()->{
            String saved=get("motion");
            java.util.List<Track> before=new java.util.ArrayList<>(queue);
            int position=index;
            Bitmap frame=Bitmap.createBitmap(150,300,Bitmap.Config.ARGB_8888);
            try{
                put("motion","0");
                queue.clear();index=0;
                for(String hue:new String[]{"80","330"})
                    queue.add(new Track("10"+queue.size(),"a","b","remote:","","",45000,"","","","",-1,0,"|"+hue));
                WaveSurface light=new WaveSurface(m,false,false);
                int h=Math.max(300,m.root.getHeight()),w=h/2;
                light.layout(0,0,w,h);
                Canvas c=new Canvas(frame);
                c.scale(150f/w,300f/h);
                light.draw(c);int red=frame.getPixel(75,78);
                index=1;light.transport();
                light.draw(c);int blue=frame.getPixel(75,78);
                require(Color.red(red)>Color.blue(red)+40&&Color.blue(blue)>Color.red(blue)+40,
                    "software wave ignores song colours "+Integer.toHexString(red)+" "+Integer.toHexString(blue));
                light.draw(c);require(frame.getPixel(75,78)==blue,"disabled motion altered colour");
            }finally{
                queue.clear();queue.addAll(before);index=position;
                put("motion",saved);frame.recycle();
            }
        });
        result.accept("song-colours-on-software-canvas");
    }
    private void firstMini(){
        for(boolean enabled:new boolean[]{false,true}){
            ui(()->{
                put("transitions",enabled?"1":"0");
                queue.clear();index=0;m.draw();
            });
            settled("likes");
            ui(()->{
                View before=m.root;
                queue.add(library.lookup("2"));m.draw();
                if(!m.showMini())return;
                if(RsStrip.effects()){
                    require(before!=m.root&&before.getParent()==stage()&&before.getAlpha()==1f&&
                        stage().getChildAt(1)==before,"first mini appeared without a transition");
                }else require(before==m.root&&stage().getChildCount()==1,"disabled mini fade");
            });
            settled("likes");
        }
        result.accept("first-mini-fade-and-reduced-motion");
    }
    private void tabs(){
        if(m.sideNav())return;
        ui(()->{
            ViewGroup bar=(ViewGroup)m.root.getChildAt(m.root.getChildCount()-1);
            require(bar instanceof Navigation.PhoneBar,"phone layout");
            View mini=m.root.getChildAt(m.root.getChildCount()-2);
            SeekStrip strip=m.strip;
            require(mini instanceof RsMini.Dock&&strip!=null,"missing mini");
            m.draw();
            require(mini==m.root.getChildAt(m.root.getChildCount()-2)&&m.strip==strip&&strip.isAttachedToWindow(),
                "same-song mini rebuilt");
            require(bar==m.root.getChildAt(m.root.getChildCount()-1),"same-page navigation bar rebuilt");
            require(bar.getParent()==m.root&&bar.isAttachedToWindow(),"bar missing after refresh");
            int selected=0;
            for(int i=0;i<bar.getChildCount();i++){
                View b=bar.getChildAt(i);
                require(b.isClickable()&&!b.isPressed()&&b.getContentDescription()!=null,"invalid tab target");
                if(b.isSelected())selected++;
            }
            require(selected==1,"one selected tab");
        });
        settled("likes");
        result.accept("phone-bar-preserved");
        ui(this::dock);
        for(String route:new String[]{"home","collection","likes"}){
            ui(()->{
                ViewGroup before=m.root;
                int tabTop=before.getChildAt(before.getChildCount()-1).getTop();
                m.switchTab(route);
                if("home".equals(route)&&RsStrip.effects()){
                    Rect clip=before.getClipBounds();
                    require(clip!=null&&clip.bottom==tabTop,"outgoing mini clipped before the fade");
                }
            });
            settled(route);
            if(route.equals("collection")){ui(this::collectionTile);collectionRows();}
        }
        ui(()->{
            dockPosition=null;
            require(dockFrames>=3&&dockFaults==0,"moving dock "+dockFaults+"/"+dockFrames);
        });
        result.accept("fixed-phone-dock="+dockFrames);
    }
    private void collectionTile(){
        FrameLayout item=(FrameLayout)Smoke.described(m.body,"Плейлисты");
        require(item!=null,"missing playlist tile");
        m.rsLibrary.invalidate("list");
        m.rsLibrary.remember("playlists",java.util.Collections.emptyList());
        require(item.getChildCount()==2,"empty preview created children");
        View icon=item.getChildAt(1);
        String url="https://art.invalid/preview/"+SystemClock.elapsedRealtime()+"/%%";
        Browse.Entry sample=new Browse.Entry("playlist","99","","Закат","",url);
        m.rsLibrary.remember("playlists",java.util.Collections.singletonList(sample));
        CoverView target=(CoverView)item.getChildAt(2);
        require(icon.getVisibility()==View.VISIBLE&&target.getVisibility()!=View.VISIBLE,"preview hid icon before delivery");
        target.setImageDrawable(new Sleeve("99"));
        require(icon.getVisibility()==View.VISIBLE&&target.getVisibility()!=View.VISIBLE,"preview fell back to synthetic art");
        Bitmap bitmap=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888);
        target.setImageBitmap(bitmap);
        require(icon.getVisibility()!=View.VISIBLE&&target.getVisibility()==View.VISIBLE,"preview did not replace icon");
        m.rsLibrary.remember("playlists",java.util.Collections.emptyList());
        require(icon.getVisibility()==View.VISIBLE&&item.getChildCount()==2&&target.getParent()==null,"empty preview still visible");
        bitmap.recycle();
    }
    private void collectionRows(){
        java.util.List<Browse.Entry> cards=new java.util.ArrayList<>();
        for(int i=1;i<=5;i++)cards.add(new Browse.Entry("artist",""+i,"","Группа "+i,"Исполнитель"));
        ui(()->{
            m.rsLibrary.invalidate("artist");
            m.rsLibrary.remember("topArtists",java.util.Collections.emptyList());
        });
        until("empty artist row",()->firstBar(m.body)==null&&!m.body.isLayoutRequested());
        AtomicReference<View> anchor=new AtomicReference<>();
        AtomicInteger relative=new AtomicInteger(),top=new AtomicInteger(),withoutArtists=new AtomicInteger();
        ui(()->{
            View sections=Smoke.described(m.body,"Разделы коллекции");
            require(sections!=null,"missing collection sections");
            anchor.set(sections);
            m.scroll.scrollTo(0,dp(34));
            require(m.scroll.getScrollY()>0,"collection scroll needs overflow");
            top.set(sections.getTop());
            relative.set(top.get()-m.scroll.getScrollY());
            withoutArtists.set(top.get());
            m.rsLibrary.remember("topArtists",cards);
            require(firstBar(m.body)==null,"artist row changed during scroll");
        });
        until("artist row inserted",()->anchor.get().getTop()>top.get()&&!m.body.isLayoutRequested());
        ui(()->{
            require(anchor.get().getTop()-m.scroll.getScrollY()==relative.get(),"a late artist row moved the section");
            HorizontalScrollView bar=firstBar(m.body);
            bar.scrollTo(dp(75),0);
            m.rsLibrary.remember("topArtists",new java.util.ArrayList<>(cards));
            require(firstBar(m.body)==bar,"same artist rail rebuilt");
            // A production same-page refresh remembers the vertical
            // position. A bare draw is used for intentional resets.
            m.changed();
        });
        until("collection refreshed",()->anchor.get().getParent()!=m.body);
        settled("collection");
        ui(()->{
            require(firstBar(m.body)!=null&&firstBar(m.body).getScrollX()==dp(75),"lost collection rail position");
            View sections=Smoke.described(m.body,"Разделы коллекции");
            require(sections!=anchor.get()&&sections.getTop()-m.scroll.getScrollY()==relative.get(),
                "vertical position lost on collection refresh");
        });
        ui(()->{
            View sections=Smoke.described(m.body,"Разделы коллекции");
            anchor.set(sections);
            top.set(sections.getTop());
            relative.set(top.get()-m.scroll.getScrollY());
            m.rsLibrary.remember("topArtists",java.util.Collections.emptyList());
        });
        until("empty artists remove row",()->anchor.get().getTop()<top.get()&&!m.body.isLayoutRequested());
        ui(()->require(anchor.get().getTop()-m.scroll.getScrollY()==relative.get(),"a vanished artist row moved the section"));
        ui(()->{
            m.scroll.scrollTo(0,0);
            m.rsLibrary.remember("topArtists",cards);
        });
        until("top artist insertion settled",()->firstBar(m.body)!=null&&!m.body.isLayoutRequested()&&anchor.get().getTranslationY()==0);
        ui(()->{
            m.scroll.scrollTo(0,dp(22));
            m.rsLibrary.remember("topArtists",java.util.Collections.emptyList());
        });
        until("partial scroll settled",()->firstBar(m.body)==null&&!m.body.isLayoutRequested()
            &&m.scroll.getScrollY()==0&&anchor.get().getTranslationY()==0);
        ui(()->require(anchor.get().getTop()==withoutArtists.get(),
            "section moved past collection start"));
        result.accept("collection-late-section-anchor-icon-and-rail");
        result.accept("collection-empty-response-scroll-preserved");
    }
    private View heart(View v){
        if(v instanceof Art&&("Мне нравится".contentEquals(String.valueOf(v.getContentDescription()))
            ||"Убрать из лайков".contentEquals(String.valueOf(v.getContentDescription()))))return v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                View found=heart(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }
    private void cancelScrub(){
        ui(()->{
            SeekBar seek=m.seek;
            require(seek!=null&&seek.getWidth()>dp(64)&&!Playback.playing(),"paused player required");
            for(int i=0;i<2;i++){
                int before=Playback.elapsed();
                long t=SystemClock.uptimeMillis();
                float w=seek.getWidth(),y=seek.getHeight()/2f;
                MotionEvent press=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,w*.2f,y,0);
                MotionEvent move=MotionEvent.obtain(t,t+40,MotionEvent.ACTION_MOVE,w*.8f,y,0);
                MotionEvent stop=i==0?MotionEvent.obtain(t,t+55,MotionEvent.ACTION_CANCEL,w*.8f,y,0):secondPointer(t);
                MotionEvent up=MotionEvent.obtain(t,t+100,MotionEvent.ACTION_UP,w*.8f,y,0);
                try{
                    seek.dispatchTouchEvent(press);seek.dispatchTouchEvent(move);
                    require(m.scrubbing&&seek.getProgress()!=before,"scrub did not begin");
                    seek.dispatchTouchEvent(stop);
                    if(i==1)seek.dispatchTouchEvent(up);
                    require(!m.scrubbing&&Playback.elapsed()==before,"cancelled slide changed the track position");
                }finally{press.recycle();move.recycle();stop.recycle();up.recycle();}
            }
        });
        result.accept("player-scrub-cancel-and-multitouch");
    }
    private void heartInPlace(){
        AtomicReference<View> heart=new AtomicReference<>(),body=new AtomicReference<>();
        AtomicBoolean initial=new AtomicBoolean();
        ui(()->{
            put("saveLikes","0");
            body.set(m.body);heart.set(heart(m.root));
            require(heart.get()!=null,"missing player heart");
            initial.set(likes.contains(current().id));
            require(heart.get().isSelected()==initial.get(),"wrong player heart state");
            heart.get().performClick();
        });
        until("player reaction",()->heart.get().isSelected()!=initial.get());
        ui(()->{
            require(m.body==body.get()&&heart.get().isAttachedToWindow(),"like rebuilt player");
            heart.get().performClick();
        });
        until("restore reaction",()->heart.get().isSelected()==initial.get());
        ui(()->require(m.body==body.get()&&likes.contains(current().id)==initial.get(),"unlike rebuilt player"));
        result.accept("player-like-without-rebinding");
    }
    private static HorizontalScrollView firstBar(View view){
        if(view instanceof HorizontalScrollView)return (HorizontalScrollView)view;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                HorizontalScrollView found=firstBar(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }
    private void presetPosition(){
        AtomicInteger first=new AtomicInteger(-1);
        ui(()->{
            m.eqScroll=dp(100);
            ViewTreeObserver tree=stage().getViewTreeObserver();
            tree.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
                public boolean onPreDraw(){
                    tree.removeOnPreDrawListener(this);
                    HorizontalScrollView presets=firstBar(m.body);
                    if(presets!=null)first.set(presets.getScrollX());
                    return true;
                }
            });
            m.go("equalizer");
        });
        settled("equalizer");
        ui(()->{
            HorizontalScrollView presets=firstBar(m.body);
            require(presets!=null&&first.get()==Math.min(dp(100),Math.max(0,
                presets.getChildAt(0).getWidth()-presets.getWidth())),"preset scroll in first frame "+first.get());
            presets.scrollTo(dp(20),0);
            presets.requestLayout();
        });
        settled("equalizer");
        ui(()->{
            HorizontalScrollView presets=firstBar(m.body);
            require(presets.getScrollX()==Math.min(first.get(),dp(20)),"preset scroll restored twice");
            m.onBackPressed();
        });
        settled("profile");
        result.accept("presets-first-frame-restored="+first.get());
    }
    static ProfileBanner banner(ViewGroup group){
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child instanceof ProfileBanner)return (ProfileBanner)child;
            if(child instanceof ViewGroup){
                ProfileBanner found=banner((ViewGroup)child);
                if(found!=null)return found;
            }
        }
        return null;
    }
    private void profileHeader(){
        ui(()->{
            ProfileBanner view=banner(m.root);
            require(view!=null&&view.getWidth()>0&&view.getHeight()>0,"missing profile header");
            require(Smoke.described(m.root,"Изменить баннер")==null,"retired picker is still visible");
            require(Smoke.described(m.root,"Яндекс ID · ")!=null,"missing profile action");
            m.scroll.scrollTo(0,dp(22));
            require(view==banner(m.root),"scroll rebuilt profile header");
        });
        result.accept("fixed-profile-header-and-avatar-action");
    }
    private void repaint(){
        ui(()->{
            AtomicInteger posts=new AtomicInteger();
            View indicator=new View(m){
                @Override public boolean postDelayed(Runnable job,long ms){
                    if(job instanceof PaintTick)posts.incrementAndGet();
                    return super.postDelayed(job,ms);
                }
            };
            PaintTick guard=new PaintTick(indicator);
            guard.request(5000);
            require(posts.get()==0,"detached timer");
            stage().addView(indicator,new FrameLayout.LayoutParams(1,1));
            try{
                for(int i=0;i<180;i++)guard.request(5000);
                require(posts.get()==1,"repeated paints multiplied timers");
                guard.cancel();
                guard.request(5000);
                require(posts.get()==2,"timer failed to resume");
                Handler owner=indicator.getHandler();
                stage().removeView(indicator);
                if(Build.VERSION.SDK_INT>=29)require(!owner.hasCallbacks(guard),"stale indicator callback");
            }finally{
                if(indicator.getParent()==stage())stage().removeView(indicator);
            }
        });
        result.accept("180-paints-one-timer-detach-cancelled");
    }
    private void rebindRow(){
        // Recreate ListView's reuse of one row for unrelated positions.
        // Include equal titles with opposite download and explicit marks.
        Track a=new Track("80001","Одна песня","Север","ym:80001","","",100000,"","","","",-1,1);
        Track b=new Track("content:test","Одна песня","Юг","content:test","","",100000);
        LinearLayout row=m.trackRow(a,null);
        require(Smoke.described(row,"Одна песня, Explicit")!=null,"missing explicit mark");
        View menu=Smoke.described(row,"Ещё · Одна песня");
        require(menu!=null,"row menu");
        require(m.trackRow(b,row)==row&&Smoke.described(row,"Одна песня, скачано")!=null,"stale download mark");
        require(Smoke.described(row,"Одна песня, Explicit")==null,"stale explicit mark");
        require(m.trackRow(current(),row)==row&&row.getBackground()!=null,"selection lost");
        int x=row.getPaddingLeft();
        require(Smoke.described(row,"Ещё · "+current().title)==menu,"stale menu title");
        require(m.trackRow(a,row)==row&&row.getBackground()==null&&row.getPaddingLeft()==x,"recycled gutter");
        require(Smoke.described(row,"Одна песня, скачано")==null,"kept old download mark");
        require(Smoke.described(row,"Ещё · Одна песня")==menu,"menu changed");
    }
    private void interruptedPull(){
        ui(()->{
            if(!RsStrip.effects())return;
            m.scroll.scrollTo(0,0);
            View signal=Smoke.described(m.header,"Качество звука · ");
            require(signal!=null&&signal.performClick()&&m.capsule!=null,"missing player signal overlay");
            int[] at=new int[2];m.header.getLocationInWindow(at);
            float x=at[0]+m.header.getWidth()/2f,y=at[1]+m.header.getHeight()/2f;
            long t=SystemClock.uptimeMillis();
            MotionEvent press=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,x,y,0);
            MotionEvent move=MotionEvent.obtain(t,t+50,MotionEvent.ACTION_MOVE,x,y+dp(160),0);
            MotionEvent up=MotionEvent.obtain(t,t+80,MotionEvent.ACTION_UP,x,y+dp(160),0);
            try{
                m.dispatchTouchEvent(press);m.dispatchTouchEvent(move);
                require(m.transitions.pullOffset()>0,"player did not follow drag");
                m.dispatchTouchEvent(up);
                require("player".equals(m.page),"one gesture closed both overlay and player");
            }finally{press.recycle();move.recycle();up.recycle();}
        });
        settled("player");
        result.accept("consumed-back-released-player");
    }
    private void returnToPlayer(){
        ui(()->m.go("soundPrefs"));settled("soundPrefs");
        ui(()->{
            View before=m.root;
            m.onBackPressed();
            if(!RsStrip.effects())return;
            require(before.getParent()==stage()&&before.getClipBounds()==null&&before.getAlpha()==1f&&
                m.root.getTranslationY()==0,"bottom of player exposed before return");
            m.transitions.pull(m.root,dp(56));
            require(m.transitions.pullOffset()>0&&m.root.getTranslationY()==0,"ignored drag during return");
            m.transitions.rebound(m.root);
        });
        settled("player");
        result.accept("player-return-full-height-and-drag");
    }
    private void navigation(){
        ui(()->{
            put("theme","dark");put("amoled","0");put("eco","0");put("transitions","1");
            put("covers","1");put("budget","128");put("motion","1");put("preload","0");put("tabs","");
            queue.clear();queue.add(library.lookup("2"));index=0;
            m.switchTab("likes");
        });
        settled("likes");
        ui(this::rebindRow);result.accept("recycled-song-title-download-explicit-menu-gutters");
        firstMini();
        tabs();
        ui(()->{
            boolean effects=RsStrip.effects();
            View from=m.root;
            m.go("profile");
            require(!effects||from.isAttachedToWindow()&&from!=m.root&&stage().getChildCount()==2,"profile has no underlay");
            require(!effects||from.getImportantForAccessibility()==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                "old page receives focus");
            m.onBackPressed();
            require(stage().getChildCount()<=2&&m.page.equals("likes"),"synchronous reversal");
        });
        settled("likes");
        ui(()->m.go("profile"));
        SystemClock.sleep(70);
        ui(m::onBackPressed);
        settled("likes");
        result.accept("reverse-and-release");
        ui(()->m.go("profile"));
        settled("profile");
        AtomicInteger offset=new AtomicInteger();
        ui(()->{m.scroll.scrollTo(0,dp(108));offset.set(m.scroll.getScrollY());});
        require(offset.get()>0,"profile needs overflow for this check");
        ui(()->m.go("soundPrefs"));
        settled("soundPrefs");
        AtomicInteger first=new AtomicInteger(-1);
        ui(()->{
            ViewTreeObserver tree=stage().getViewTreeObserver();
            tree.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
                public boolean onPreDraw(){
                    tree.removeOnPreDrawListener(this);
                    first.set(m.scroll.getScrollY());return true;
                }
            });
            m.onBackPressed();
        });
        settled("profile");
        require(first.get()==offset.get(),"wrong first profile frame "+first.get()+" expected "+offset.get());
        result.accept("profile-first-frame-restored");
        profileHeader();
        ui(()->{
            ScrollView before=m.scroll;
            int y=before.getScrollY();
            runner.callActivityOnPause(m);
            runner.callActivityOnResume(m);
            require(m.active&&m.scroll==before&&m.scroll.getScrollY()==y,"unchanged profile rebound on resume");
            runner.callActivityOnPause(m);
            update();
            runner.callActivityOnResume(m);
            require(m.active&&m.scroll!=before,"profile ignored a background change");
        });
        settled("profile");
        result.accept("resume-in-place-and-reload-on-change");
        presetPosition();
        ui(()->{
            m.go("player");m.onBackPressed();m.go("player");
            require(stage().getChildCount()<=2,"stacked players");
        });
        settled("player");cancelScrub();heartInPlace();
        ui(()->{
            android.graphics.drawable.Drawable prior=m.root.getBackground();
            require(prior instanceof PlayerBackdrop,"player gradient");
            m.draw();
            require(prior==m.root.getBackground(),"same-track redraw reset the palette");
            PlayerBackdrop shade=new PlayerBackdrop();
            Bitmap b=Bitmap.createBitmap(4,32,Bitmap.Config.ARGB_8888);
            try{
                Canvas canvas=new Canvas(b);shade.setBounds(0,0,4,32);
                shade.select("one",0xff332266,false,true);shade.draw(canvas);
                int initial=b.getPixel(1,1);
                shade.select("two",0xff662233,false,true);
                shade.cover("two",0xff334466);shade.cover("one",Color.WHITE);
                shade.draw(canvas);
                int next=b.getPixel(1,1);
                require(Color.alpha(next)==255&&Color.red(next)<150,"stale tint or blank backdrop");
                if(RsStrip.effects())require(Math.abs(Color.red(next)-Color.red(initial))<10,"player colour jumped");
            }finally{b.recycle();}
        });
        settled("player");
        result.accept("player-palette-stable");
        interruptedPull();
        ui(()->{
            if(RsStrip.effects()){
                m.transitions.pull(m.root,dp(56));
                require(m.root.getTranslationY()==dp(56),"pull follows pointer");
                if(stage().getChildCount()==2)require(stage().getChildAt(0).isShown(),"missing pull underlay");
            }
            m.transitions.rebound(m.root);
        });
        settled("player");
        ui(()->{
            m.transitions.releaseUnderlay();
            if(RsStrip.effects()){
                m.transitions.pull(m.root,dp(360));
                require(m.root.getTranslationY()==0&&m.transitions.pullOffset()>0&&
                    m.transitions.pullOffset()<=dp(36),"empty player backdrop");
                m.transitions.rebound(m.root);
            }
        });
        settled("player");
        returnToPlayer();
        ui(()->{m.onBackPressed();m.go("soundPrefs");m.go("opt");m.onBackPressed();});
        settled("soundPrefs");
        result.accept("player-interrupt-pull-rebound");
        ui(()->m.go("opt"));
        settled("opt");
        ui(()->{
            View face=m.body.findViewWithTag("jump:toggle:motion");
            require(face!=null&&face.isSelected(),"motion toggle missing");
            SeekStrip rail=m.strip;
            require(rail!=null&&rail.isAttachedToWindow(),"missing persistent mini player");
            rail.set(2000,45000,100);
            boolean moves=RsStrip.animationsAllowed();
            require((rail.playhead(SystemClock.uptimeMillis())>=0)==moves,"wrong initial strip policy");
            face.performClick();
            require(!on("motion")&&!face.isSelected()&&face.isAttachedToWindow(),"motion switch replaced the screen");
            require(m.strip==rail&&rail.playhead(SystemClock.uptimeMillis())<0,"hidden strip timer after motion off");
            rail.set(2300,45000,100);
            require(rail.playhead(SystemClock.uptimeMillis())<0,"progress restarted motion while disabled");
            face.performClick();
            require(on("motion")&&face.isSelected()&&face.isAttachedToWindow(),"rapid switch did not reverse");
            rail.set(2600,45000,100);
            require((rail.playhead(SystemClock.uptimeMillis())>=0)==moves,"strip did not resume on new sample");
            rail.set(0,0);
        });
        result.accept("strip-motion-toggle-without-rebinding");
        ui(()->m.go("playback"));settled("playback");
        ui(()->{
            View row=m.body.findViewWithTag("jump:toggle:resume");
            require(row!=null,"resume switch missing");
            boolean initial=on("resume");
            android.widget.TextView subtitle=row.findViewWithTag("switch-value");
            row.performClick();
            require(row.isAttachedToWindow()&&row.isSelected()!=initial&&subtitle!=null&&
                (initial?"Выключено":"Включено").contentEquals(subtitle.getText()),"stale switch value");
            row.performClick();
            require(row.isAttachedToWindow()&&on("resume")==initial,"resume switch restore");
        });
        result.accept("switch-reversal-keeps-layout-and-label");
        ui(()->{
            put("transitions","0");
            for(String route:new String[]{"profile","settings","opt","filePrefs","soundPrefs","appearance","updates"}){
                m.go(route);
                require(stage().getChildCount()==1&&m.root.getTranslationY()==0,"motion disabled "+route);
            }
            m.switchTab("collection");put("transitions","1");put("eco","1");put("saveMotion","0");
            m.switchTab("home");require(stage().getChildCount()==1,"energy saving");
            put("eco","0");m.switchTab("likes");
        });
        settled("likes");
        result.accept("reduced-motion-and-energy");
        for(int i=0;i<5;i++){
            ui(()->{m.switchTab("collection");m.switchTab("likes");m.go("profile");m.go("appearance");});
            ui(()->{m.onBackPressed();m.onBackPressed();m.switchTab("likes");});
        }
        settled("likes");
        ui(()->require(m.stack.isEmpty()&&m.visible.size()==6,"rapid navigation changed contents"));
        result.accept("40-route-changes-single-page");
    }
    private void catalogue(){
        Fixtures.albumReads.set(0);
        CountDownLatch gate=Fixtures.albumGate=new CountDownLatch(1);
        Runnable request=()->m.listing("album","205","Чистый свет");
        try{
            ui(()->{request.run();request.run();});
            until("album pending",()->Fixtures.albumReads.get()>0&&stage().getChildCount()==2);
            ui(()->{
                require(Fixtures.albumReads.get()==1,"duplicate album request");
                require(m.page.equals("likes"),"blank screen while waiting for metadata");
                m.onBackPressed();
            });
            settled("likes");
        }finally{Fixtures.albumGate=null;gate.countDown();}
        ui(request);settled("listing");
        ui(()->require("205".equals(m.browse.entityId)&&m.visible.size()==2,"wrong album"));
        shot.accept("motion-album");
        ui(m::onBackPressed);settled("likes");
        ui(()->{request.run();require("listing".equals(m.page),"album did not open synchronously from cache");});
        settled("listing");
        require(Fixtures.albumReads.get()==2,"album fetched on revisit");
        result.accept("catalogue-cancel-and-revisit");
        ui(()->m.listing("artist","105","Север"));
        until("artist",()->m.browse.hasArtist()&&m.browse.artist.profile.sub.contains("за месяц"));
        settled("listing");
        shot.accept("motion-artist");
        ui(m::onBackPressed);settled("listing");
        ui(()->require("205".equals(m.browse.entityId)&&"album".equals(m.browse.entity),"nested back"));
        ui(m::onBackPressed);settled("likes");
        result.accept("nested-artist-back-to-album");
        ui(()->{
            m.listing("artist","105","Север");
            require("listing".equals(m.page)&&m.browse.hasArtist()&&m.browse.artist.profile.sub.contains("за месяц"),
                "revisit replaced the known artist with an empty one");
        });
        settled("listing");
        until("warm artist details",()->!m.browse.artist.likeCount.isEmpty());
        ui(m::onBackPressed);settled("likes");
        result.accept("artist-summary-and-count-reuse");
    }
    private void covers(){
        AtomicReference<CoverView> detail=new AtomicReference<>(),thumb=new AtomicReference<>();
        AtomicReference<FrameLayout> surface=new AtomicReference<>();
        long base=System.currentTimeMillis();
        String url="https://art.invalid/"+base+"/600x600";
        Track a=new Track(""+base,"A","A","remote:",url,"",0);
        Track b=new Track(""+(base+1),"B","B","remote:",url,"",0);
        Track stale=new Track(""+(base+2),"X","X","remote:","https://art.invalid/stale/"+base,"",0);
        Track broken=new Track(""+(base+3),"X","X","remote:","https://art.invalid/missing/"+base,"",0);
        int before=Fixtures.artReads.get();
        Object oldDeck=new Object(),activeDeck=new Object();
        ui(()->{
            Artwork.audioStarting(oldDeck,a);
            Artwork.audioStarting(activeDeck,a);
            Artwork.audioOpened(oldDeck);
            FrameLayout box=new FrameLayout(m);surface.set(box);
            m.addContentView(box,new FrameLayout.LayoutParams(dp(140),dp(140),Gravity.CENTER));
            detail.set(m.layer(box,new CoverView(m).detail(),100,100,0,0,0));
            thumb.set(m.layer(box,new CoverView(m),38,38,0,0,0));
            Artwork.show(thumb.get(),stale,135);Artwork.show(thumb.get(),a,135);
            box.removeView(thumb.get());
            box.addView(thumb.get());
            Artwork.show(detail.get(),b,600);
            require(detail.get().getDrawable()==null&&thumb.get().getDrawable()==null,"intermediate sleeve");
            MusicMark.Remote badge=new MusicMark.Remote(m);
            String[] row={"genre:test","Тест","","avatars.yandex.net/missing/"+base+"/%%","#da267f","wave"};
            badge.bind(row,new MusicMark.Choice(0,0,true,row[4]),true);
            require(badge.getDrawable() instanceof WaveMotif,"station icon disappeared while waiting for art");
            badge.cancelRequest();
        });
        // Old deck completion must not start a network transfer while
        // the lane belongs to a newer stream. The subscription survives.
        SystemClock.sleep(260);
        ui(()->{
            require(Fixtures.artReads.get()==before,"cover started before stream");
            Artwork.audioOpened(activeDeck);
        });
        until("two renditions",()->bitmap(detail.get(),480)&&bitmap(thumb.get(),240));
        ui(()->{
            require(Fixtures.artReads.get()-before==1,"shared cover was downloaded twice");
            CoverView enlarged=m.layer(surface.get(),new CoverView(m).detail(),80,80,0,0,0);
            Artwork.show(enlarged,b,1100);
            require(enlarged.getDrawable() instanceof BitmapDrawable,"missing real thumbnail");
            Artwork.show(detail.get(),broken,600);
            require(detail.get().getDrawable()==null&&detail.get().getImageAlpha()==255,"old picture shown after rebind");
        });
        until("final fallback",()->detail.get().getDrawable() instanceof Sleeve);
        ui(()->{
            CoverView recycled=new CoverView(m){
                @Override void schedule(Runnable work){throw new AssertionError("scheduled a known artwork miss");}
            };
            Artwork.show(recycled,b,135);
            require(bitmap(recycled,240),"missing cached thumbnail");
            Artwork.show(recycled,broken,600);
            require(recycled.getDrawable() instanceof Sleeve,"reused row blank during backoff");
            Artwork.show(recycled,new Track(""+(base+4),"T","F","remote:","","",0),135);
            require(recycled.getDrawable() instanceof Sleeve,"missing artwork without a URL");
            Artwork.trim(true);
            Artwork.audioStarting(activeDeck,a);
            put("offline","1");
            Artwork.show(detail.get(),a,600);
        });
        until("offline disk lookup",()->bitmap(detail.get(),480));
        ui(()->{
            require(Fixtures.artReads.get()-before==1,"network read during offline artwork lookup");
            Artwork.audioOpened(activeDeck);
            put("offline","0");
            Track cold=new Track(""+(base+9),"T","F","remote:",url+"/test-timeout","",0);
            Artwork.audioStarting(activeDeck,cold);
            Artwork.show(detail.get(),cold,600);
        });
        until("art resumes despite slow stream",()->bitmap(detail.get(),480));
        ui(()->{
            require(Fixtures.artReads.get()-before==2,"timeout lost or duplicated a cold cover");
            Artwork.audioOpened(activeDeck);
            FrameLayout box=surface.get();((ViewGroup)box.getParent()).removeView(box);
        });
        result.accept("art-deduplicated-buckets-rebind-failure-offline");
        result.accept("art-reserved-stream-owner-disk-and-timeout");
    }
    private static boolean bitmap(ImageView view,int pixels){
        if(!(view.getDrawable() instanceof BitmapDrawable))return false;
        Bitmap image=((BitmapDrawable)view.getDrawable()).getBitmap();
        return image.getWidth()==pixels&&image.getPixel(0,0)==0xff12ad78;
    }
    private void artworkPriority(){
        CountDownLatch started=Fixtures.coversStarted=new CountDownLatch(2);
        CountDownLatch release=Fixtures.coversRelease=new CountDownLatch(1);
        long seed=System.currentTimeMillis();
        AtomicReference<FrameLayout> frame=new AtomicReference<>();
        CoverView[] images=new CoverView[4];
        CoverView[] waiting=new CoverView[40];
        try{
            ui(()->{
                FrameLayout box=new FrameLayout(m);frame.set(box);
                m.addContentView(box,new FrameLayout.LayoutParams(dp(140),dp(140),Gravity.CENTER));
                for(int i=0;i<2;i++){
                    images[i]=m.layer(box,new CoverView(m),38,38,0,0,0);
                    String url="https://art.invalid/slow-art/"+seed+"/"+i;
                    Track slow=new Track(""+(seed+i),"A","B","remote:",url,"",0);
                    Artwork.show(images[i],slow,135);
                    if(i==0){
                        // A fixed header and a visible row share the source.
                        images[3]=m.layer(box,new CoverView(m),38,38,0,0,0);
                        Artwork.show(images[3],slow,135);
                    }
                }
            });
            until("two slow thumbnails",()->started.getCount()==0);
            ui(()->{
                for(int i=0;i<waiting.length;i++){
                    waiting[i]=m.layer(frame.get(),new CoverView(m),38,38,0,0,0);
                    String address="https://art.invalid/queue-art/"+seed+"/"+i;
                    Artwork.show(waiting[i],new Track(""+(seed+3+i),"A","B","remote:",address,"",0),135);
                }
                images[2]=m.layer(frame.get(),new CoverView(m).detail(),100,100,0,0,0);
                String url="https://art.invalid/priority/"+seed;
                Artwork.show(images[2],new Track(""+(seed+2),"A","B","remote:",url,"",0),600);
            });
            until("detail bypasses pending thumbnails",()->bitmap(images[2],480));
            ui(()->{
                for(int i=0;i<waiting.length;i++){
                    require(waiting[i].getDrawable()==null,"queued thumbnail took the reserved worker");
                    if(i+1<waiting.length)frame.get().removeView(waiting[i]);
                }
                frame.get().removeView(images[0]);
            });
            release.countDown();
            until("thumbnails still delivered",()->bitmap(images[3],240)&&bitmap(images[1],240)
                &&bitmap(waiting[waiting.length-1],240));
            ui(()->{
                int reads=Fixtures.artReads.get();
                require(images[0].getDrawable()==null,"detached image updated off screen");
                frame.get().addView(images[0]);
                require(bitmap(images[0],240)&&Fixtures.artReads.get()==reads,
                    "reattached header missed cached image on its first frame");
            });
        }finally{
            release.countDown();Fixtures.coversRelease=null;Fixtures.coversStarted=null;
            ui(()->{
                View box=frame.get();
                if(box!=null&&box.getParent() instanceof ViewGroup)((ViewGroup)box.getParent()).removeView(box);
            });
        }
        result.accept("detail-bypassed-two-slow-thumbnails");
        result.accept("cover-completed-while-header-detached");
    }
    void likesReturn(){
        require(m.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()),"fixture only");
        ui(()->{
            put("theme","dark");put("amoled","0");put("eco","0");put("transitions","1");
            put("covers","1");put("motion","1");put("preload","0");put("tabs","home,collection,likes");
            put("saveLikes","0");put("offline","0");put("family","0");put("private","1");put("repeat","one");
            queue.clear();queue.add(library.lookup("2"));index=0;
            for(int i=1;likes.size()<410;i++){
                String key=String.valueOf(941000+i);
                Track tr=new Track(key,"Песня "+i,"Пример","ym:"+key,"","",45000);
                library.add(tr);likes.add(key);
            }
            m.switchTab("home");
        });
        settled("home");
        ui(()->m.switchTab("likes"));
        settled("likes");
        ui(()->require(m.list!=null&&m.visible.size()==410,"expected 410 likes "+m.visible.size()));
        ui(()->require(m.body.getLayoutParams() instanceof AbsListView.LayoutParams,
            "incompatible fixed view parameters"));
        result.accept("likes-410-ready");
        for(int jump:new int[]{0,1,112,402,0}){
            if(jump!=0)ui(()->m.list.setSelectionFromTop(jump,-dp(12)));
            else ui(()->m.list.setSelectionFromTop(0,0));
            settled("likes");
            AtomicInteger top=new AtomicInteger(),y=new AtomicInteger();
            ui(()->{
                top.set(m.list.getFirstVisiblePosition());y.set(m.list.getChildAt(0).getTop());
                m.act("player");
            });
            settled("player");
            ui(()->m.act("back"));
            settled("likes");
            ui(()->require(m.list!=null&&m.visible.size()==410&&m.list.getFirstVisiblePosition()==top.get()
                  &&Math.abs(m.list.getChildAt(0).getTop()-y.get())<=1,"lost likes position "+jump));
            result.accept("player-back-likes-"+jump);
        }
        ui(()->{
            m.act("player");m.act("back");
            require(stage().getChildCount()<=2,"extra layers after fast back");
        });
        settled("likes");
        result.accept("player-back-likes-reversal");
        ui(()->m.list.setSelectionFromTop(145,-dp(9)));
        settled("likes");
        String[] row={"",""};
        ui(()->{row[0]=((RsSongRow)m.list.getChildAt(0)).currentId();row[1]=m.visible.get(15).id;m.act("player");});
        settled("player");
        ui(()->{likes.remove(row[1]);m.act("back");});
        settled("likes");
        ui(()->require(m.list.getChildAt(0) instanceof RsSongRow&&
            row[0].equals(((RsSongRow)m.list.getChildAt(0)).currentId()),"lost anchor when another like removed"));
        result.accept("likes-anchor-after-sync");
    }
    void run(){
        require(m.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid()),"fixture only");
        ui(()->stage().getViewTreeObserver().addOnPreDrawListener(witness));
        try{fallbackWave();navigation();repaint();gestures();catalogue();covers();artworkPriority();}
        finally{ui(()->stage().getViewTreeObserver().removeOnPreDrawListener(witness));}
        require(frames>5&&empty==0,"empty transition frames "+empty+"/"+frames+uncovered);
        result.accept("nonempty-pre-draws="+frames);
    }
}
