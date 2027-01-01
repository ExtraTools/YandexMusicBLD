package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;

import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

public final class Main extends Activity {
    static final int F=-1,W=-2;
    static final ExecutorService worker=Workers.pool("screen",1);
    final DownloadPanel downloads=new DownloadPanel(this);
    final Landing landing=new Landing(this);
    final RsLibrary rsLibrary=new RsLibrary(this);
    final RsSaved rsSaved=new RsSaved(this);
    final Navigation navigation=new Navigation(this);
    final RsMotion transitions=new RsMotion();
    final Browse browse=new Browse(this);
    final CatalogActions catalog=new CatalogActions(this);
    boolean issuesOnly,audioOnly,timingsOnly;
    final LikesConnection connection=new LikesConnection(this);
    boolean likesOffline(){return on("offline")||connection.offline;}
    long totalMinutes;
    Devices devices;
    final News news=new News(this);
    final Wheel wheel=new Wheel(this);
    final LocalMusic localMusic=new LocalMusic(this);
    String page="home",tab="home",query="",received="";
    final Map<String,String> listQueries=new HashMap<>();
    final Deque<String> stack=new ArrayDeque<>();
    final Map<String,Integer> positions=new LinkedHashMap<>(48,.75f,true),offsets=new LinkedHashMap<>(48,.75f,true);
    final Map<String,String> anchors=new HashMap<>();
    private boolean returning;
    private String previous="";
    private int previousDepth;
    SeekStrip strip;
    private Gestures artworkGesture;
    private String gestureOrigin;
    private boolean capturedPull;
    View albumArt;
    final NowPlaying now=new NowPlaying(this);
    final PlayerDetails details=new PlayerDetails(this);
    final RsInlineLyrics words=new RsInlineLyrics(this);
    final ArrayList<Track> visible=new ArrayList<>();
    private int queueFrom;
    final Handler h=new Handler(Looper.getMainLooper());
    LinearLayout root,chrome,body,header,dock;
    ScrollView scroll;
    SeekBar seek;
    TextView left,right;
    ListView list;
    EditText search;
    RsDeck deck;
    RsReleases releases;
    RsEntity entityHero;
    RsPreferences prefPanel;
    RsPreferences.Categories idleCategories;
    RsUpdateHero alpha;
    WaveSurface waveSurface;
    boolean active,scrubbing,installerPermissionReturned;
    private boolean deferredLayout;
    private Track shownTrack;
    private long renderedRevision=-1;
    private int renderedAccount=-1;
    private long shownHistory,shownLineup,shownPlay;
    private String shownError="";
    private boolean homeStarted;
    private RsHome home;
    boolean showPendingWave(){return home!=null&&home.pending();}
    private RsMini.Dock miniHolder,idleMini;
    void stash(RsMini.Dock row){idleMini=row;}
    private final ArrayList<Art> playButtons=new ArrayList<>(3);
    private final ArrayList<CurrentHeart> currentHearts=new ArrayList<>(3);
    final ArrayList<RsRowLead> attachedRows=new ArrayList<>(12);
    boolean changingSong;
    private final UiTiming screenTiming=new UiTiming();
    private final Runnable resumeWhenReady=this::showContents;
    private boolean initialPlayer;
    private int lastPosition=-1,lastLength=-1;
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!active||(seek==null&&strip==null))return;
            int len=Playback.duration(),pos=Playback.elapsed(),rate=Playback.visualSpeed();
            if(strip!=null)strip.set(pos,len,rate);
            if(seek!=null&&!scrubbing){
                int max=Math.max(1,len);
                if(seek.getMax()!=max)seek.setMax(max);
                seek.setProgress(Math.min(max,pos));
                if(lastPosition!=pos/1000){
                    lastPosition=pos/1000;left.setText(clock(pos));
                }
                if(lastLength!=len/1000){
                    lastLength=len/1000;right.setText(clock(len));
                }

            }
            if(Playback.playing()&&!scrubbing){
                // Both the home wave and animated mini-player draw from
                // a local clock. A screen-wide rail does not need a media
                // service call each time the playhead advances one pixel.
                boolean animated=strip!=null&&strip.interpolates();
                int delay=ProgressClock.sampleAfter(pos,len,rate,strip==null?0:strip.getWidth(),
                    seek!=null,animated,on("eco")||!hasWindowFocus());
                h.postDelayed(this,delay);
            }
        }
    };
    private float textScale=1;
    public void onCreate(Bundle b){
        textScale=Math.max(1,getResources().getConfiguration().fontScale);
        boot(this);Startup.start();Art.theme();setTheme(light?R.style.RsLight:R.style.RsDark);
        super.onCreate(b);Journal.resources("launch",b==null?0:1);
        // Keep the artwork continuous through the clock and system icons
        // on Android versions preceding enforced edge-to-edge. On legacy
        // Android extend only the top, leaving adjustResize and the bottom
        // navigation inset with the window decor.
        if(Build.VERSION.SDK_INT<35){
            Window window=getWindow();
            if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false);
            else{
                View decor=window.getDecorView();
                decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    |View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
            if(Build.VERSION.SDK_INT>=29)window.setStatusBarContrastEnforced(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            if(on("amoled"))window.setNavigationBarColor(Color.BLACK);
        }
        if(get("quality").isEmpty())put("quality","lossless");
        if("transfers".equals(getIntent().getAction()))page="transfers";
        if("updates".equals(getIntent().getAction()))page="updates";
        Updates.restorePrepared();
        if(b==null)receive(getIntent());
        if(on("checks")&&getSystemService(android.app.job.JobScheduler.class).getPendingJob(Updates.JOB)==null)Updates.schedule();
        if(b!=null)ScreenMemory.restore(this,b,getLastNonConfigurationInstance());
        if("updates".equals(page))ReleaseImages.warm();
        initialPlayer=b==null&&"player".equals(getIntent().getAction());
        Art.theme();FrameLayout stage=transitions.attach(this);
        stage.addOnLayoutChangeListener((view,l,t,r,bottom,pl,pt,pr,pb)->{
            if(active&&(viewport(true)!=layoutHeight||viewport(false)!=layoutWidth)){
                transitions.resize();
                h.removeCallbacks(resizePlayer);h.post(resizePlayer);
            }
        });
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::onBackPressed);
        if(Build.VERSION.SDK_INT>=30)stage.setOnApplyWindowInsetsListener((v,i)->{
            typing=i.isVisible(WindowInsets.Type.ime());
            android.graphics.Insets q=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            root.setPadding(q.left,q.top,q.right,q.bottom);return i;
        });
        else stage.setOnApplyWindowInsetsListener((v,i)->{
            root.setPadding(0,i.getSystemWindowInsetTop(),0,0);
            return i;
        });
        if(!Startup.ready){
            // Keep the system splash visually continuous while a large library loads.
            FrameLayout launch=add(root,new FrameLayout(this),F,F);
            launch.setBackgroundColor(0xff090a12);
            int size=Build.VERSION.SDK_INT>=31?288:212;
            ImageView logo=layer(launch,new ImageView(this),size,size,Gravity.CENTER,0,0);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setImageResource(R.drawable.launcher_mark);
        }
    }
    // Startup and the return from the login dialog can acquire focus in either order.
    private void requestReleasePermission(){
        if(Build.VERSION.SDK_INT>=33&&active&&signIn==null&&"home".equals(page)&&hasWindowFocus()&&
                get("asked").isEmpty()&&!on("offline")&&on("alerts")&&(on("checks")||on("checkOnOpen")))
            requestNotifications(false);
    }
    void requestNotifications(boolean explicit){
        if(Build.VERSION.SDK_INT<33||checkSelfPermission("android.permission.POST_NOTIFICATIONS")==0)return;
        if(!get("asked").isEmpty()){
            if(!explicit)return;
            if(!shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS")){
                new RsPrompt(this).setTitle("Уведомления отключены")
                    .setMessage("Разреши уведомления YandexMusicBLD в настройках Android, чтобы видеть ход загрузки и новые версии.")
                    .setPositiveButton("Открыть настройки",(d,i)->{
                        try{startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));}
                        catch(ActivityNotFoundException e){toast("Открой настройки уведомлений Android");}
                    }).setNegativeButton("Позже",null).show();
                return;
            }
        }
        put("asked","1");requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},45);
    }
    protected void onNewIntent(Intent i){
        super.onNewIntent(i);receive(i);
        if(active)offeredLink();
        String action=i.getAction();
        if(!Startup.ready){
            initialPlayer="player".equals(action);
            if("updates".equals(action)||"transfers".equals(action))page=action;
            return;
        }
        if("updates".equals(action))go("updates");
        if("transfers".equals(action))go("transfers");
        if(current()!=null&&"player".equals(action))go("player");
    }
    @Override public Object onRetainNonConfigurationInstance(){return new ScreenMemory(this);}
    protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);ScreenMemory.save(this,b);}
    protected void onResume(){super.onResume();RateControl.apply(this);screenTiming.start(getWindow());Journal.resources("foreground",1);Startup.after(resumeWhenReady);}
    private void showContents(){
        if(isDestroyed()||isFinishing())return;
        if(initialPlayer&&current()!=null)page="player";
        initialPlayer=false;
        Playback.syncSleepTimer();
        active=true;
        Offline.foreground();
        Updates.host=new java.lang.ref.WeakReference<>(this);
        listener=this::refresh;
        if(canResumeInPlace()){
            screenTiming.screen(root,Journal.now(),false);
            refresh(UI_TRANSPORT);
            if("player".equals(page)&&deck!=null){deck.resumeArtwork();details.resume();}
            news.entered();
            if("home".equals(page))warmIfNeeded();
        }else draw();
        if(sleep!=null)sleep.resume();
        if(lyricsPanel!=null)lyricsPanel.positionChanged();
        words.resume();
        if(signalPanel!=null)signalPanel.refresh();
        if(signIn!=null)signIn.attach(this);
        Profile.fetchRecommendations();Likes.refresh(false);Updates.onOpen();offeredLink();RsFonts.prepare();
        if(installerPermissionReturned){installerPermissionReturned=false;Updates.afterPermission(this);}
        if(!on("introduced")&&page.equals("home")&&signIn==null){
            put("introduced","1");
            if(!Net.signed()&&!on("offline")&&library.isEmpty()&&current()==null)login();
        }
        requestReleasePermission();
    }
    // A transient loss of focus (unlocking the screen, Android permission
    // prompts, returning from a link) must not tear down unchanged views.
    // Screens whose contents depend on timers, a connection or async page
    // results still run their full binding path on return.
    private boolean canResumeInPlace(){
        if(renderedRevision!=layoutRevision||renderedAccount!=Net.epoch||!previous.equals(page)
                ||previousDepth!=stack.size()||!root.isLaidOut()||layoutWidth!=viewport(false)
                ||layoutHeight!=viewport(true)||scrubbing||deferredLayout||shownTrack!=current()
                ||shownLineup!=lineupRevision||!shownError.equals(Playback.error))return false;
        switch(page){
            case "player":return shownPlay==playRevision&&shownTrack!=null&&shownError.isEmpty()
                    &&lyricsPanel==null&&signalPanel==null&&deck!=null&&deck.canResume()&&details.canResume();
            case "home":return wheel.carousel!=null&&shownTrack!=null&&homeStarted&&Playback.self!=null;
            case "appearance":case "profile":case "navigation":case "about":case "profileLinks":
            case "tastePrefs":case "filePrefs":return true;
            default:return false;
        }
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);Journal.resources("memory_trim",level);
        Artwork.pressure(level);
        if(level>=TRIM_MEMORY_RUNNING_LOW){transitions.releaseUnderlay();idleMini=null;idleCategories=null;navigation.trim();browse.pages.trim();trimLayouts();trimListData();ReleaseImages.trim();PulseChrome.trim();}
        if(!active&&level>=TRIM_MEMORY_UI_HIDDEN)searchPanel.clearLocal();
        if(level>=TRIM_MEMORY_RUNNING_LOW)
            Artwork.trim(level>=TRIM_MEMORY_BACKGROUND||level==TRIM_MEMORY_RUNNING_CRITICAL);
    }
    android.app.Dialog options;
    SleepPanel sleep;
    MixPanel mix;
    SignalPanel signalPanel;
    QualityFan fan;
    SignalCapsule capsule;
    Runnable refreshSignal;
    private int signalRevision;
    protected void onDestroy(){words.destroy();details.destroy();browse.invalidate();searchPanel.stop();rsSaved.cancel();if(options!=null)options.dismiss();if(signalPanel!=null)signalPanel.dialog.dismiss();if(mix!=null)mix.dialog.dismiss();if(sleep!=null)sleep.dialog.dismiss();lyricRequest++;closeLyricsRequest();news.destroy();localMusic.destroy();if(signIn!=null)signIn.detach(this);if(lyricsPanel!=null)lyricsPanel.dismiss();h.removeCallbacksAndMessages(null);super.onDestroy();}
    protected void onPause(){screenTiming.stop();if(sleep!=null)sleep.pause();if(fan!=null)fan.dismiss(false);browse.pages.hide();if(capsule!=null)capsule.dismiss(false);connection.stop();news.pause();words.stop();transitions.stop();artworkGesture=null;capturedPull=false;root.setTranslationY(0);Journal.resources("background",isChangingConfigurations()?1:0);lyricRequest++;closeLyricsRequest();Startup.remove(resumeWhenReady);if(active)remember();super.onPause();active=false;listener=null;h.removeCallbacks(tick);}
    CoverView accountPhoto;
    // Menus and album download actions read the current queue on tap.
    // Only these pages include live counters, status or queue actions.
    static boolean showsTransfers(String page){
        switch(page){
            case "profile":case "settings":case "filePrefs":case "transfers":case "likes":return true;
            default:return false;
        }
    }
    private void refresh(int changes){
        if(!active)return;
        if((changes&(UI_TRANSPORT|UI_FULL))!=0){
            if(deck!=null)deck.syncTimer();
            if(prefPanel!=null)prefPanel.syncTimer();
            if(sleep!=null)sleep.dismissIfExpired();
        }
        boolean rebuild=(changes&UI_FULL)!=0;
        if(!rebuild&&(changes&UI_TRANSFERS)!=0&&showsTransfers(page))
            rebuild=prefPanel==null||!prefPanel.syncTransfers();
        if(!rebuild&&(changes&UI_SIZES)!=0&&(page.equals("storage")||page.equals("opt")||on("offline")))
            rebuild=prefPanel==null||!prefPanel.refreshSizes();
        if((changes&UI_LIKES_SYNC)!=0&&page.equals("likes")&&visible.isEmpty())rebuild=true;
        if((changes&UI_LIKED)!=0){
            for(CurrentHeart heart:currentHearts)heart.sync();
            if(home!=null)home.refreshHeart();
            else if(prefPanel==null&&entityHero==null&&!"player".equals(page)&&!"updates".equals(page))rebuild=true;
        }
        if((changes&UI_RECOMMENDATIONS)!=0){
            if(page.equals("tastePrefs"))rebuild=true;
            if(home!=null&&on("preload")&&current()==null)rebuild=true;
        }
        if((changes&UI_RELEASES)!=0){
            if(page.equals("profile")||page.equals("settings")||page.equals("updates")||
                    page.equals("releaseSettings")||page.equals("releaseMore"))rebuild=true;
            if(home!=null)home.refreshUpdates();
        }
        if(!rebuild&&(changes&UI_AVATAR)!=0&&accountPhoto!=null&&Net.signed())
            Artwork.avatar(accountPhoto,get("profileIcon"));
        if(!rebuild&&(changes&UI_TRANSPORT)==0)return;
        Track latest=current();
        boolean historyChanged=historyRevision!=shownHistory,playerRebound=false;
        // A metadata-only extension of this wave changes the system queue,
        // never the song, origin, title, carousel or current cover.
        if(("home".equals(page)||"player".equals(page))&&shownTrack==latest&&shownPlay==playRevision)shownLineup=lineupRevision;
        boolean selection=shownTrack!=latest||shownLineup!=lineupRevision||!shownError.equals(Playback.error);
        rebuild|=historyChanged&&("recent".equals(page)||"collection".equals(page)||"search".equals(page));
        if("home".equals(page)&&latest!=null&&!homeStarted&&Playback.self!=null)rebuild=true;
        if(scrubbing){deferredLayout|=rebuild||selection;return;}
        if(!rebuild&&selection&&home!=null&&shownPlay==playRevision&&Playback.self!=null&&
                shownTrack!=null&&latest!=null&&shownError.equals(Playback.error)&&renderedAccount==Net.epoch){
            changingSong=!shownTrack.id.equals(latest.id);
            if(home.changeTrack(latest)){
                shownTrack=latest;shownLineup=lineupRevision;
                signalRevision=Playback.signalRevision;
                selection=false;
            }
            changingSong=false;
        }
        // A queue step leaves the source, layout and controls in place.
        // Rebind just the song. A new play context, configuration change,
        // interrupted gesture or error still gets the full screen policy.
        if(!rebuild&&selection&&"player".equals(page)&&deck!=null&&shownTrack!=null&&latest!=null&&
                shownTrack!=latest&&shownPlay==playRevision&&shownError.isEmpty()&&Playback.error.isEmpty()&&
                renderedAccount==Net.epoch&&renderedRevision==layoutRevision&&layoutWidth==viewport(false)&&
                layoutHeight==viewport(true)&&artworkGesture==null&&!capturedPull&&lyricsPanel==null&&fan==null){
            changingSong=!shownTrack.id.equals(latest.id);
            if(deck.changeTrack(latest)){
                shownTrack=latest;shownLineup=lineupRevision;
                for(CurrentHeart heart:currentHearts)heart.sync();
                playerRebound=true;
                selection=false;
            }
            changingSong=false;
        }
        boolean fixedList="likes".equals(page)||rsSaved.enabled()||entityHero!=null;
        if(!rebuild&&selection&&shownTrack!=null&&latest!=null&&miniHolder!=null&&
            (fixedList||prefPanel!=null||"updates".equals(page))){
            // Keep the actual list, keyboard, switches and scroll motion.
            // Only the old and new selected rows need a different style.
            if(fixedList&&shownTrack!=latest)
                for(RsRowLead row:attachedRows)row.select(latest);
            playButtons.remove(miniHolder.controls.button);
            changingSong=shownTrack!=latest;
            bindMini();
            changingSong=false;
            shownTrack=latest;shownError=Playback.error;shownLineup=lineupRevision;
            if(page.equals("quality")&&refreshSignal!=null)refreshSignal.run();
            selection=false;
        }
        if(rebuild||selection){changed();return;}
        shownHistory=historyRevision;
        if(playerRebound||signalRevision!=Playback.signalRevision){
            signalRevision=Playback.signalRevision;
            if(miniHolder!=null)miniHolder.controls.signal();
            if(refreshSignal!=null)refreshSignal.run();
            if(capsule!=null)capsule.refresh();
            if(signalPanel!=null)signalPanel.refresh();
        }
        // Preserve the actual list, header, input focus and active animations.
        for(Art control:playButtons)control.transport(Playback.playing());
        if(page.equals("likes"))rsLibrary.playback();
        if(rsSaved.enabled())rsSaved.playback();
        if(waveSurface!=null)waveSurface.transport();
        if("profile".equals(page))ProfileBanner.transport(this);
        if(wheel.carousel!=null)wheel.carousel.playback();
        if(entityHero!=null)entityHero.refresh();
        for(RsRowLead row:attachedRows)row.transport();
        h.removeCallbacks(tick);tick.run();
        if(lyricsPanel!=null)lyricsPanel.positionChanged();
        words.sync();
    }
    void endScrub(){
        scrubbing=false;
        // A cancelled drag can end on the same second as the previous tick.
        lastPosition=-1;
        if(deferredLayout){deferredLayout=false;update();}
        else updateTransport();
    }
    void changed(){
        if(!active)return;
        if(scrubbing){deferredLayout=true;return;}
        if(signalPanel!=null)signalPanel.refresh();
        if(lyricsPanel!=null)lyricsPanel.positionChanged();
        View prior=list==null?scroll:list;
        Runnable refresh=()->{if(prior!=null&&prior==(list==null?scroll:list))changed();};
        if(page.equals("home")&&wheel.carousel!=null&&wheel.carousel.defer(refresh))return;
        if(prior instanceof Gestures.Songs&&((Gestures.Songs)prior).defer(refresh))return;
        if(prior instanceof Gestures.PageScroll&&((Gestures.PageScroll)prior).defer(refresh))return;
        if(page.equals("search")&&search!=null&&search.hasFocus()){searchPanel.refresh(false);return;}
        if(rsSaved.focused()&&viewport(false)==layoutWidth){
            layoutHeight=viewport(true);
            rsSaved.refresh();return;
        }
        remember();draw();
    }
    void toast(String msg){Toast.makeText(app,msg,Toast.LENGTH_SHORT).show();}
    LinearLayout col(){LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);return box;}
    LinearLayout row(){LinearLayout box=new LinearLayout(this);box.setGravity(Gravity.CENTER_VERTICAL);return box;}
    int px(int v){return v<0?v:dp(v);}
    // Give text room to grow in shelves and scrolling rows. A few overlaid
    // controls (e.g. the progress timestamps) have fixed room between two
    // other touch targets. Only cap a single line that cannot fit there.
    int lineBox(int base){return textScale>1?Math.round(base*textScale):base;}
    private void fitFixedLine(ViewGroup parent,View child,int height){
        if(textScale<=1||!(child instanceof TextView))return;
        TextView word=(TextView)child;
        if(word.getMaxLines()!=1||word.getAutoSizeTextType()!=TextView.AUTO_SIZE_TEXT_TYPE_NONE)return;
        int limit;
        if(height>0)limit=dp(height);
        else if(height==F&&parent.getLayoutParams()!=null&&parent.getLayoutParams().height>0)
            limit=parent.getLayoutParams().height-parent.getPaddingTop()-parent.getPaddingBottom();
        else return;
        int line=word.getLineHeight();
        int room=limit-word.getCompoundPaddingTop()-word.getCompoundPaddingBottom();
        if(room>0&&line>room)word.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
            word.getTextSize()*room/line);
    }
    <T extends View> T add(LinearLayout p,T child,int width,int height,float weight){
        fitFixedLine(p,child,height);
        p.addView(child,new LinearLayout.LayoutParams(px(width),px(height),weight));return child;
    }
    <T extends View> T add(LinearLayout p,T child,int width,int height){return add(p,child,width,height,0);}
    <T extends View> T layer(FrameLayout box,T child,int w,int ht,int gravity,int x,int y){
        fitFixedLine(box,child,ht);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(px(w),px(ht),gravity);lp.leftMargin=dp(x);lp.topMargin=dp(y);box.addView(child,lp);return child;
    }
    void inset(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void spacer(LinearLayout p,int size){add(p,new View(this),size,size);}
    TextView txt(String s,float sz,int weight,int color){
        return label(s,sz,weight,color,false);
    }
    TextView one(String s,float sz,int weight,int color){
        return label(s,sz,weight,color,true);
    }
    private TextView label(String s,float sz,int weight,int color,boolean one){
        // All the text attributes are set here. Skip the theme's generic
        // TextView style and apply the transformation before assigning text.
        TextView v=new TextView(this,null,0);
        v.setTextSize(sz);v.setTextColor(color);v.setTypeface(type(weight));
        v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);v.setLetterSpacing(-.005f);
        if(one){
            v.setSingleLine();v.setHorizontallyScrolling(false);
            v.setEllipsize(TextUtils.TruncateAt.END);
        }
        v.setText(s);return v;
    }
    <T extends View> T hit(T view,String action,String hint){
        view.setContentDescription(hint);
        view.setOnClickListener(v->act(action));
        if("profile".equals(action)||"updates".equals(action)){
            // Start decoding on press, without warming either destination
            // on every cold start or waiting for the end of the gesture.
            view.setOnTouchListener((target,event)->{
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
                    if("profile".equals(action))PulseChrome.request(null);
                    else ReleaseImages.warm();
                }
                return false;
            });
        }
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(light?0x19000000:0x33ffffff),null,rounded(-1,dp(22))));
        return view;
    }
    Art icon(String glyph,String action,String hint,int color,int size){
        Art button=hit(new Art(this,glyph,color,size),action,hint);
        if("play".equals(action)&&("play".equals(glyph)||"pause".equals(glyph)))playButtons.add(button);
        return button;
    }
    TextView button(String id,String label){
        TextView b=hit(one(label,16,740,ON_ACCENT),id,label);b.setGravity(Gravity.CENTER);b.setBackground(primaryFill(dp(30)));return b;
    }
    void cta(LinearLayout p,String id,String name){
        LinearLayout wrap=add(p,col(),F,W);inset(wrap,16,9);add(wrap,button(id,name),F,53);
    }
    void remember(){
        int y=scroll==null?0:scroll.getScrollY();
        if(list!=null){
            // A quick back or rotation can beat layout. Preserve the last
            // real position until at least one row has been measured.
            if(list.getChildCount()==0)return;
            y=list.getFirstVisiblePosition();
            View first=list.getChildAt(0);
            offsets.put(page,first.getTop());
            if(y>0&&first instanceof RsSongRow&&("likes".equals(page)||"recent".equals(page)||"downloads".equals(page)))
                anchors.put(page,((RsSongRow)first).currentId());
            else anchors.remove(page);
        }
        positions.put(page,y);
    }
    void go(String dest){
        if(dest.equals("profile"))PulseChrome.request(null);
        if(dest.equals("storage")||dest.equals("filePrefs"))Offline.refresh();
        if(page.equals(dest))return;
        if(page.equals("search"))hideKeyboard();
        if(rsSaved.focused())rsSaved.hide();
        browse.invalidate();remember();stack.push(page);page=dest;if(dest.equals("tastePrefs"))Profile.fetchRecommendations();draw();
    }
    void hideKeyboard(){
        if(search!=null){
            typing=false;
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
            search.setCursorVisible(false);search.clearFocus();lookup++;h.removeCallbacks(searchRequest);
        }
    }
    void enterTab(String id,String dest){
        if(page.equals("search"))hideKeyboard();
        if(rsSaved.focused())rsSaved.hide();
        remember();tab=id;page=dest;stack.clear();browse.clear();
        if(page.equals("browse")||page.equals("listing")){positions.remove(dest);offsets.remove(dest);}
    }
    void switchTab(String dest){enterTab(dest,dest);draw();}
    public void onBackPressed(){
        if(fan!=null){fan.dismiss(true);return;}
        if(capsule!=null){capsule.dismiss(true);return;}
        if(!Startup.ready){moveTaskToBack(true);return;}
        if(browse.pages.cancel())return;
        returning=true;
        if(page.equals("search"))hideKeyboard();
        if(rsSaved.focused())rsSaved.hide();
        if(!stack.isEmpty()){remember();page=stack.pop();browse.back(stack.size());draw();}
        else if(!page.equals("home"))switchTab("home");
        else moveTaskToBack(true);
    }
    private int layoutHeight,layoutWidth;
    private final Runnable resizePlayer=()->{
        if(active&&(viewport(true)!=layoutHeight||viewport(false)!=layoutWidth))changed();
    };
    int viewport(boolean vertical){
        int pixels=vertical?root.getHeight()-root.getPaddingTop()-root.getPaddingBottom():
            root.getWidth()-root.getPaddingLeft()-root.getPaddingRight();
        if(pixels>0)return (int)(pixels/getResources().getDisplayMetrics().density);
        android.content.res.Configuration config=getResources().getConfiguration();
        return vertical?config.screenHeightDp:config.screenWidthDp;
    }
    boolean immersiveQueue(){return "queue".equals(page)&&current()!=null;}
    private boolean typing;
    private String bars="t";
    private void measureBars(){
        int inset=Math.round((root.getPaddingTop()+root.getPaddingBottom())/getResources().getDisplayMetrics().density);
        bars=call("rsChrome","width",viewport(false),"height",viewport(true),"insets",inset,
                "page",page,"typing",typing&&(page.equals("search")||rsSaved.focused())?1:0,"track",current()==null?0:1);
    }
    boolean sideNav(){return bars.indexOf('r')>=0;}
    int bottomTabs(){return bars.indexOf('t')<0?0:64;}
    int contentWidth(){return Math.max(220,viewport(false)-(sideNav()?88:0));}
    boolean wideWave(){return contentWidth()>=472&&viewport(false)>viewport(true);}
    boolean showMini(){return current()!=null&&bars.indexOf('m')>=0;}
    int pageInset(){return bottomTabs()+(showMini()?84:16);}
    void systemBarStyle(boolean inverse,boolean hero){
        int bg=inverse?0xff030105:INK;
        Window window=getWindow();
        if(Build.VERSION.SDK_INT<35){
            if(window.getNavigationBarColor()!=bg)window.setNavigationBarColor(bg);
        }
        int flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        View decor=window.getDecorView();int original=decor.getSystemUiVisibility();
        int updated=original&~flags;
        if(light&&!inverse){
            updated|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if(!hero)updated|=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        if(original!=updated)decor.setSystemUiVisibility(updated);
    }
    String ask(String op,String action){
        Track c=current();
        if(op.equals("event")){
            // views.event and playerEvent need only these decisions. Do not
            // inspect pending APKs, audio storage or display modes on each tap.
            int local=c!=null&&c.local()?1:0;
            return call("event","action",action,"active",c==null?0:1,"count",library.size(),
                "local",local,"isLocal",local,"signed",Net.signed()?1:0,"offline","likes".equals(page)&&likesOffline()?"1":get("offline"),
                "repeat",get("repeat"),"origin","openSource".equals(action)?NowPlaying.origin()[0]:"");
        }
        layoutWidth=viewport(false);layoutHeight=viewport(true);
        // Keep Blood responsible for screen composition. Only marshal the
        // fields its selected screen reads. In particular a player frame
        // must not format storage sizes, settings, or download information.
        switch(page){
            case "player":
            case "queue":
                return call("ui","page",page,"originName",NowPlaying.origin()[3],"width",contentWidth(),"height",layoutHeight,
                    "bars",Math.round((root.getPaddingTop()+root.getPaddingBottom())/getResources().getDisplayMetrics().density),
                    "isLocal",c!=null&&c.local()?1:0,"isWave",on("wave")?1:0,"signed",Net.signed()?1:0,"offline",get("offline"),
                    "title",c==null?"":c.title,"artist",c==null?"":c.artist,"active",c==null?0:1,"format",Playback.formatFor(c),
                    "minutes",totalMinutes,"visible",visible.size());
            case "listing":case "likes":case "local":case "downloads":case "recent":
                return call("ui","page",page,"heading",heading,"performer",browse.hasArtist()?1:0,
                    "recordLabel",browse.hasRecord()?browse.record.label:"",
                    "recordAbout",browse.hasRecord()&&browse.record.spoken()&&browse.record.showAbout?1:0,
                    "signed",Net.signed()?1:0,"offline","likes".equals(page)&&likesOffline()?"1":get("offline"),
                    "listQuery",listFilter().isEmpty()?0:1,"minutes",totalMinutes,"visible",visible.size(),"syncing",Likes.updating()?1:0);
            case "collection":
                return call("ui","page",page,"signed",Net.signed()?1:0,"offline",get("offline"),"login",get("login"),
                    "visible",visible.size(),"liked",likes.size(),"localCount",Core.localCount());
            case "browse":
                return call("ui","page",page,"section",browse.section,"listSort",get("listSort"),
                    "sectionTitle",browse.section.equals("shelfCards")?browse.term:"");
            case "profile":case "settings":
                return call("ui","page",page,"theme",get("theme"),"amoled",get("amoled"),"eco",get("eco"),"limit",get("limit"),
                    "fps",on("limit")?RateControl.effective(number("fps",30),RsPreferences.refresh(this)):30,
                    "available",Updates.next==null?0:1,"version",ReleaseDigits.label(Updates.version),
                    "nextVersion",Updates.next==null?"":ReleaseDigits.label(Updates.next.version),
                    "qualityLabel",qualityLabel(),"saveLabel",call("saveLabel","quality",get("downloadQuality")),
                    "left",Transfers.left(),"errors",Transfers.errors(),"total",Transfers.total());
            case "soundPrefs":
                return call("ui","page",page,"qualityLabel",qualityLabel(),"equalizer",get("equalizer"),"preset",ToneControls.label(),
                    "speed",number("speed",100),"autonext",get("autonext"),"preload",get("preload"),
                    "eco",get("eco"),"savePrefetch",get("savePrefetch"),"wifi",get("wifi"),"offline",get("offline"),
                    "fadeOn",number("fade",0)>0?1:0,"timerLabel",RsPreferences.timerText());
            case "equalizer":
                return call("ui","page",page,"width",contentWidth(),"eqArea",Math.max(1,layoutHeight-56-pageInset()),
                    "equalizer",get("equalizer"),"preset",ToneControls.label());
            case "quality":
                return call("ui","page",page,"quality",get("quality"),"saveLabel",call("saveLabel","quality",get("downloadQuality")));
            case "playback":
                return call("ui","page",page,"preload",get("preload"),"savePrefetch",get("savePrefetch"),"eco",get("eco"),
                    "fadeOn",number("fade",0)>0?1:0,
                    "autonext",get("autonext"),"autowave",get("autowave"),"resume",get("resume"),
                    "plainLyrics",get("plainLyrics"),"private",get("private"),
                    "speedLabel",Playback.speedLabel());
            case "filePrefs":case "transfers":
                return call("ui","page",page,"signed",Net.signed()?1:0,"used",downloads.savedSize(),
                    "left",Transfers.left(),"errors",Transfers.errors(),"total",Transfers.total(),
                    "queueLoading",Transfers.loading?1:0,"queueWarning",Transfers.persistenceError?1:0,
                    "downloadPaused",Transfers.paused()?1:0,"transferStatus",Transfers.status,"running",Transfers.self!=null?1:0,
                    "offline",get("offline"),"publicMusic",Build.VERSION.SDK_INT>=29?1:2,"saveCopies",PublicAudio.enabled()?1:0,
                    "saveLabel",call("saveLabel","quality",get("downloadQuality")));
            case "storage":case "opt":
                int budget=RsPreferences.artBudget();
                return call("ui","page",page,"storeCovers",budget>0?1:0,"budget",budget+" МБ","artSize",mb(Offline.art()),
                    "used",mb(Offline.audio()),"musicCache",get("musicCache"),"hasAudioCache",Offline.stream()>0?1:0,
                    "limit",get("limit"),"amoled",get("amoled"),"eco",get("eco"),"saveMotion",get("saveMotion"),
                    "motionDisabled",android.animation.ValueAnimator.areAnimatorsEnabled()?0:1);
            case "updates":case "releaseSettings":case "releaseMore":
                return call("ui","page",page,"checked",Updates.checked?1:0,"version",Updates.version,"ready",Updates.ready()?1:0,
                    "cancellable",Updates.cancellable?1:0,"checking",Updates.checking?1:0,"staging",Updates.staging?1:0,
                    "available",Updates.next==null?0:1,"nextVersion",Updates.next==null?"":Updates.next.version,"updateHint",Updates.message,
                    "announcements",get("announcements"),"checks",get("checks"),"checkOnOpen",get("checkOnOpen"),"alerts",get("alerts"),
                    "updateWifi",get("updateWifi"),"autoStage",get("autoStage"),"fullUpdate",get("fullUpdate"),"seamless",get("seamless"));
            case "appearance":return call("ui","page",page,"theme",get("theme"),"amoled",get("amoled"));
            case "navigation":return call("ui","page",page,"tabs",get("tabs"));
            case "profileLinks":case "tastePrefs":
                return call("ui","page",page,"signed",Net.signed()?1:0,"savingAi",Profile.savingAi()?1:0);
            case "search":case "blocked":case "about":case "journal":return call("ui","page",page);
            default:
                if(page.equals("overview")||page.equals("concerts")||page.startsWith("landing/")||page.startsWith("tag/"))
                    return call("ui","page",page,"landingTitle",landing.title(page),"signed",Net.signed()?1:0,"login",get("login"),"offline",get("offline"));
                return call("ui","page",page,"title",c==null?"":c.title,"signed",Net.signed()?1:0,"offline",get("offline"),"count",library.size());
        }
    }
    void act(String action){
        long issued=Journal.now();
        String[] parts=ask("event",action).split("\t",-1);
        Journal.operation("action",action,0);
        switch(parts[0]){
            case "likes":switchTab("likes");break;
            case "listing":String[] source=NowPlaying.origin();browse.listing(parts[1],source[1],source[2],source[3]);break;
            case "site":Profile.open(this,parts[1]);break;
            case "theme":
                prefs.edit().putString("theme",parts[1]).putString("amoled",parts[1].equals("amoled")?"1":"0").apply();
                remember();
                Art.theme();setTheme(light?R.style.RsLight:R.style.RsDark);
                getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(INK));
                transitions.palette(this);
                draw();break;
            case "browse":browse.browse(parts[1],"");break;
            case "remote":cloud(parts[1]);break;
            case "transfer":transfer(parts[1]);break;
            case "back":onBackPressed();break;
            case "tab":switchTab(parts[1]);break;
            case "open":go(parts[1]);break;
            case "import":localMusic.choose();break;
            case "dialog":dialog(parts[1]);break;
            case "transport":send(parts[1],issued);break;
            case "toggle":put(parts[1],on(parts[1])?"0":"1");
                if("diagnostics".equals(parts[1])){
                    Journal.rememberPeriod();
                    if(Journal.enabled())screenTiming.start(getWindow());else screenTiming.stop();
                }
                // Both switches on the compact update page explicitly describe
                // work in the background. The independent job remains optional
                // in the advanced panel, including for previously saved profiles.
                if(page.equals("releaseSettings")){
                    if("autoStage".equals(parts[1])||"alerts".equals(parts[1])){
                        put("checks",on("alerts")||on("autoStage")?"1":"0");
                        Updates.schedule();
                    }else if("checkOnOpen".equals(parts[1])){
                        put("checks",on("checkOnOpen")&&(on("alerts")||on("autoStage"))?"1":"0");
                        Updates.schedule();
                    }
                }
                if("limit".equals(parts[1]))RateControl.apply(this);
                if("private".equals(parts[1])&&on("private"))wheel.forget();
                if("musicCache".equals(parts[1])&&!on("musicCache"))StreamCache.clearUser(Net.uid());
                Journal.operation("preference",parts[1],on(parts[1])?1:0);
                if("shuffle".equals(parts[1]))QueueOrder.toggle();else if(Playback.self!=null)Playback.self.option(parts[1]);if(parts[1].equals("wifi")||parts[1].equals("offline"))Transfers.policyChanged();if(parts[1].equals("checks")||parts[1].equals("updateWifi"))Updates.schedule();
                if(Arrays.asList("preload","offline","private","family","eco","savePrefetch","wifi").contains(parts[1]))FirstWave.invalidate();
                if((parts[1].equals("alerts")||parts[1].equals("saveLikes"))&&on(parts[1]))requestNotifications(true);
                if("announcements".equals(parts[1])||"offline".equals(parts[1]))news.preferencesChanged();
                if("offline".equals(parts[1])&&on("offline"))ReportPanel.cancel();
                if(parts[1].equals("offline")&&!on("offline")){Artwork.retry();Profile.fetchRecommendations();Likes.refresh(false);Updates.onOpen();}
                if(Updates.automaticStage&&(!on("autoStage")||!on("checks")||on("offline")))Updates.cancel();
                if(prefPanel==null||!prefPanel.toggleChanged(parts[1]))changed();
                break;
            case "set":put(parts[1],parts[2]);
                if("quality".equals(parts[1]))FirstWave.qualityChanged();
                if(Playback.self!=null)Playback.self.option(parts[1]);
                if("quality".equals(parts[1])&&(fan!=null||signalPanel!=null||page.equals("quality"))){
                    if(signalPanel!=null)signalPanel.refresh();
                    if(page.equals("quality")&&refreshSignal!=null)refreshSignal.run();
                }else changed();
                break;
            case "start":{
                List<Track> tracks=parts[1].equals("mix")?new ArrayList<>(library):new ArrayList<>(visible);
                if(on("offline"))tracks.removeIf(t->!Offline.playable(t));
                if(tracks.isEmpty()){toast("Нет доступных треков");break;}
                if(!parts[1].equals("all"))tracks=QueueOrder.permute(tracks,tracks.size());
                if("mix".equals(parts[1]))select(tracks,0,false);
                else now.choose(tracks,0);
                break;
            }
        }
    }
    void showReleaseHeader(){
        if(releases!=null){positions.remove("updates");scroll.scrollTo(0,0);}
    }
    void dialog(String a){
        if(a.equals("fadeSwitch")){
            int was=number("fade",0);
            if(was>0)put("priorFade",""+was);
            put("fade",was>0?"0":""+Math.max(1,Math.min(12,number("priorFade",6))));
            if(Playback.self!=null)Playback.self.option("fade");
            changed();return;
        }
        if(a.equals("artStorage")){
            int previous=RsPreferences.artBudget();if(previous>0)put("lastArtLimit",""+previous);
            RsPreferences.setCoverLimit(this,previous>0?0:Math.max(1,number("lastArtLimit",128)));return;
        }
        if(a.equals("signalInfo")){now.signal();return;}
        if(a.equals("shareTrack")){now.share(current());return;}
        if(a.equals("transferQueue")||a.equals("transferErrors")){downloads.review(a.equals("transferErrors"));return;}
        if(a.equals("publicCopies")){downloads.copies();return;}
        if(a.equals("licenses")){Profile.licenses(this);return;}
        if(a.equals("resetTabs")){navigation.edit("","reset");return;}
        if(a.equals("listFilter")){
            EditText input=new EditText(this);input.setSingleLine();input.setHint("Трек или исполнитель");input.setText(listFilter());
            input.setSelection(input.length());inset(input,24,16);
            new RsPrompt(this).setTitle("Поиск по списку").setView(input)
                .setPositiveButton("Найти",(d,i)->{listQueries.put(listKey(),input.getText().toString().trim());positions.remove(page);draw();})
                .setNegativeButton("Отмена",null).setNeutralButton("Сбросить",(d,i)->act("clearFilter")).show();
        }
        if(a.equals("clearFilter")){listQueries.remove(listKey());positions.remove(page);draw();}
        if(a.equals("sort")){
            String key="sort."+listKey();
            ChoiceSheet.show(this,"Сортировка","tracks",String.valueOf(number(key,0)),id->{
                put(key,id);positions.remove(page);offsets.remove(page);draw();
            });
        }
        if(a.equals("playlistSort")){
            RsCatalog.sort(this);return;
        }
        if(a.equals("news"))news.check(true);
        if(a.equals("scan"))localMusic.choose();
        if(a.equals("login"))login();
        if(a.equals("account"))account();
        if(a.equals("clearLog")){
            new RsPrompt(this).setTitle("Очистить журнал?").setMessage("События и ошибки будут удалены с этого устройства.")
                .setPositiveButton("Очистить",(d,i)->{
                    ReportPanel.forget();
                    Journal.clear(ok->{
                        if(!isDestroyed()){toast(ok?"Журнал очищен":"Не все события удалось удалить");changed();}
                    });
                }).setNegativeButton("Отмена",null).show();
        }
        if(a.equals("export")){
            try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"YandexMusicBLD-log.txt"),71);}
            catch(Exception e){toast("Нет файлового менеджера");}
        }
        if(a.equals("flat"))ToneControls.select(this,1);
        if(a.equals("eqPick"))ToneControls.pick(this);
        if(a.equals("downloadQuality")){
            RsSavePanel.preferences(this);return;
        }
        if(a.equals("audioBudget")){
            ChoiceSheet.show(this,"Кэш музыки","musicBudget",String.valueOf(number("audioMB",256)),id->{
                put("audioMB",id);StreamCache.trim();changed();
            });
        }
        if(a.equals("clearStream")){
            String account=Net.uid();
            new RsPrompt(this).setTitle("Очистить кэш музыки?").setMessage("Скачанные треки останутся на месте.")
                .setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,i)->StreamCache.clearUser(account)).show();
        }
        if(a.equals("budget")){
            ChoiceSheet.show(this,"Кэш обложек","artBudget",String.valueOf(RsPreferences.artBudget()),id->{
                put("budget",id);worker.execute(()->{Artwork.reduce();Offline.refresh();h.post(this::changed);});
            });
        }
        if(a.equals("clearAudio"))downloads.confirmRemoval(null);
        if(a.equals("clearArt")){
            new RsPrompt(this).setTitle("Очистить кэш обложек?")
                .setMessage("При следующем открытии обложки загрузятся заново.").setNegativeButton("Отмена",null)
                .setPositiveButton("Очистить",(d,i)->{
                    wheel.forget();worker.execute(()->{Artwork.clear(Artwork.folder());Offline.refresh();h.post(this::changed);});
                }).show();
        }
        if(a.equals("check"))Updates.check(false,null);
        if(a.equals("install"))Updates.start(null);
        if(a.equals("cancelUpdate"))Updates.cancel();
        if(a.equals("installReady"))Updates.confirmReady(this);
        if(a.equals("manualUpdate")||a.equals("manualPatch")||a.equals("manualApk")){
            if(Updates.staging||Updates.checking){toast("Дождись завершения проверки");return;}
            int kind=a.equals("manualApk")?Updates.PICK_APK:a.equals("manualPatch")?Updates.PICK_PATCH:Updates.PICK_ANY;
            try{startActivityForResult(Updates.fileIntent(kind),kind);}
            catch(Exception e){toast("Нет файлового менеджера");}
        }
        if((a.equals("fadeTime")||a.equals("tempo"))&&mix==null)mix=new MixPanel(this,a.equals("tempo"));
        if(a.equals("timer")&&sleep==null)sleep=new SleepPanel(this);
        if(a.equals("like")&&current()!=null)like(current());
        if(a.equals("menu")&&current()!=null)menu(current());
    }
    protected void onActivityResult(int rc,int code,Intent data){
        super.onActivityResult(rc,code,data);
        if(!Startup.ready){Startup.after(()->{if(!isDestroyed())activityResult(rc,code,data);});return;}
        activityResult(rc,code,data);
    }
    private void activityResult(int rc,int code,Intent data){
        if(rc==DownloadPanel.TREE){downloads.treeResult(code,data);return;}
        if(rc==DownloadPanel.COPY){downloads.result(code,data);return;}
        if(Updates.isPicker(rc)&&code==RESULT_OK&&data!=null&&data.getData()!=null&&"content".equals(data.getData().getScheme())){
            if(Updates.staging||Updates.checking){toast("Дождись завершения проверки");return;}
            remember();
            while(!stack.isEmpty()&&("releaseSettings".equals(stack.peek())||"updates".equals(stack.peek())))stack.pop();
            page="updates";Updates.fromFile(data.getData(),rc);return;
        }
        if(rc==89){
            if(active)Updates.afterPermission(this);
            else installerPermissionReturned=true;
            return;
        }
        if(rc==71&&code==RESULT_OK&&data!=null&&data.getData()!=null){Journal.save(data.getData(),ok->toast(ok?"Журнал сохранён":"Ошибка сохранения"));return;}
        if((rc==LocalMusic.FILES||rc==LocalMusic.FOLDER)&&code==RESULT_OK&&data!=null)localMusic.receive(rc,data);
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        if(code==45&&results.length>0){
            if(results[0]!=0)toast("Проверить загрузки и обновления можно в приложении");
            else if(Updates.checked)Updates.notifyRelease();
        }
        if(code==LocalMusic.AUDIO){
            if(results.length>0&&results[0]==0)Startup.after(()->{if(!isDestroyed())localMusic.mediaLibrary();});
            else toast("Можно добавить музыку через выбор файлов или папки");
        }
    }

    int lookup;
    private boolean warming;
    private final Runnable warmStation=()->{warming=false;FirstWave.maybe(this);};
    LoginPanel signIn;
    Lyrics lyricsPanel;
    String heading="Подборка";
    final ListRows.Matches matches=new ListRows.Matches();
    final SearchPanel searchPanel=new SearchPanel(this);
    final Runnable searchRequest=()->searchPanel.request(0);
    interface Work<T>{T run()throws Exception;}
    <T> void fetch(String code,String tag,Work<T> job,java.util.function.Consumer<T> done){
        int e=Net.epoch;
        Journal.operation("api_start",code,0);long begun=SystemClock.elapsedRealtime();
        Net.async(e,()->{
            try{
                Net.guard();T result=job.run();
                Net.ui.post(()->{if(!isDestroyed()&&Net.epoch==e)done.accept(result);});
                Journal.operation("api_success_ms",code,(int)Math.min(2147483647L,SystemClock.elapsedRealtime()-begun));
            }catch(Exception ex){
                Journal.error("api_error",code,ex,begun);
                Net.ui.post(()->{if(!isDestroyed()&&e==Net.epoch&&(!code.equals("search")||query.trim().equals(tag)))toast(Net.explain(ex));});
            }
        });
    }
    void login(){
        if(Net.signed()){account();return;}
        if(on("offline")){toast("Для входа выключи офлайн-режим");return;}
        if(signIn!=null)return;
        signIn=new LoginPanel();signIn.start(this);
    }
    void account(){
        if(options!=null)options.dismiss();
        String help=on("offline")?"Без сети выйдем только на этом устройстве. Доступ можно отозвать в Яндекс ID.":
            "Приложение запросит отзыв доступа BLD на этом устройстве. Вход в основную RS сохранится.";
        options=new RsPrompt(this).setTitle("Выйти из аккаунта?").setMessage(get("login")+(on("offline")?"\n"+help:""))
            .setNegativeButton("Остаться",null).setPositiveButton("Выйти",(d,i)->{
                ReportPanel.forget();
                Net.invalidate();String sealed=on("offline")?"":get("access");
                Reactions.clear();catalog.reset();wheel.clear();searchPanel.reset();query="";lookup++;
                if(Transfers.self!=null)Transfers.self.finish("");
                UserLibrary.signedOut();browse.clear();browse.pages.trim();matches.clear();listQueries.clear();positions.clear();offsets.clear();anchors.clear();
                int session=Net.epoch;
                Net.io.execute(()->Net.revokeAfterLogout(session,sealed));
                switchTab("home");
            }).show();
        options.setOnDismissListener(d->{if(options==d)options=null;});
    }
    void syncLikes(){
        if(!Net.signed()){login();return;}
        if(on("offline")){toast("Включён офлайн-режим");return;}
        Likes.refresh(true);
    }
    void resetWave(){
        // An explicitly empty value also suppresses the remote last-used
        // language/mood. Removing the preference would restore those filters.
        if(Net.signed()&&!on("offline"))put("waveOptions","");
        wave("");
    }
    void wave(String seed){wave(seed,"");}
    void wave(String seed,String name){
        if(!Net.signed()){login();return;}
        if(on("offline")){toast("Офлайн-режим включён");return;}
        FirstWave.request(this,seed,true,name);
    }
    void listing(String kind,String id,String name){browse.listing(kind,id,"",name);}
    void cloud(String id){
        switch(id){
            case "reduceAi":Profile.reduceAi(this);break;
            case "devices":if(devices==null)devices=new Devices(this);devices.open();break;
            case "wave":case "radio":wave("");break;
            case "syncLikes":syncLikes();break;
            case "tuner":browse.tune();break;
            case "entityDetails":catalog.details();break;
            case "clearSearch":case "blocked":case "podcastMenu":case "discover":catalog.more(id);break;
            case "chart":listing("chart","","Чарт");break;
            case "episodes":listing("episodes","","Новые выпуски");break;
            case "dislikedTracks":listing("dislikedTracks","","Скрытые треки");break;
            case "history":browse.browse("timeline","");break;
            case "newList":browse.create(null);break;
            case "listSettings":browse.menu();break;
            case "currentArtist":catalog.people(current());break;
            case "currentAlbum":if(current()!=null&&!current().albumId.isEmpty())browse.album(current());break;
            case "dislike":if(current()!=null)Reactions.toggle(current(),true);break;
            case "trackwave":if(current()!=null)wave(current().id,current().title);break;
            case "lyrics":if(current()!=null)lyrics(current());break;
        }
    }
    private Dialog pendingLyrics;
    private int lyricRequest;
    private MediaRequest lyricRead;
    private void cancelLyrics(){
        lyricRequest++;
        closeLyricsRequest();
    }
    private void closeLyricsRequest(){
        if(lyricRead!=null){lyricRead.cancel();lyricRead=null;}
        if(pendingLyrics!=null){pendingLyrics.dismiss();pendingLyrics=null;}
    }
    void showLyrics(Track t,Lyrics.Sheet sheet){
        if(!active||isDestroyed()||sheet==null||sheet.lines.isEmpty())return;
        if(lyricsPanel!=null)lyricsPanel.dismiss();
        words.stop();
        Lyrics panel=new Lyrics(this,t,sheet);lyricsPanel=panel;
        panel.setOnDismissListener(d->{if(lyricsPanel==panel){lyricsPanel=null;words.sync();}});
        panel.show();
    }
    void lyrics(Track t){
        if(t.local()){toast("Для локального трека текст недоступен");return;}
        if(on("offline")){toast("Для текста нужно подключение к сети");return;}
        Lyrics.Sheet available=words.cached(t);
        if(available!=null){showLyrics(t,available);return;}
        int request=++lyricRequest,e=Net.epoch;
        String screen=page;
        closeLyricsRequest();
        Runnable waiting=()->{
            if(!active||request!=lyricRequest||e!=Net.epoch||!screen.equals(page))return;
            LinearLayout content=row();inset(content,22,18);
            add(content,new ProgressBar(this),28,28);spacer(content,16);
            add(content,txt("Загружаем текст…",16,680,PAPER),0,W,1);
            pendingLyrics=new RsPrompt(this).setTitle(t.title).setView(content)
                .setNegativeButton("Отмена",(d,i)->cancelLyrics())
                .setOnCancelListener(d->cancelLyrics()).show();
        };
        h.postDelayed(waiting,450);
        MediaRequest read=lyricRead=new MediaRequest();
        Net.async(e,read,()->{
            try{
                Lyrics.Sheet sheet=Net.lyrics(t);
                h.post(()->{
                    h.removeCallbacks(waiting);if(request!=lyricRequest)return;
                    closeLyricsRequest();
                    if(e!=Net.epoch||!active||!screen.equals(page)||isDestroyed())return;
                    if(sheet.lines.isEmpty()){toast("У трека нет текста");return;}
                    if(!"player".equals(screen)||current()==t)showLyrics(t,sheet);
                });
            }catch(Exception error){
                if(read.cancelled())return;
                Journal.error("api_error","lyrics",error,0);
                h.post(()->{
                    h.removeCallbacks(waiting);if(request!=lyricRequest)return;
                    closeLyricsRequest();
                    if(e!=Net.epoch||!active||!screen.equals(page)||isDestroyed())return;
                    if(error instanceof Net.Status&&((Net.Status)error).code==404){toast("У трека нет текста");return;}
                    pendingLyrics=new RsPrompt(this).setTitle("Текст не загрузился")
                        .setMessage(Net.explain(error)).setNegativeButton("Закрыть",null)
                        .setPositiveButton("Повторить",(d,i)->lyrics(t)).show();
                });
            }
        });
    }
    void like(Track t){
        if(!t.local()&&!Net.signed()){login();return;}
        Reactions.toggle(t,false);
    }
    void menu(Track t){menu(t,-1);}
    void menu(Track t,int row){
        int occurrence=page.equals("queue")&&row>=0?queueFrom+row:-1;
        String rows=call("rsMenu","deck",page.equals("player")&&current()==t&&row<0?1:0,"noLyrics",words.unavailable()?1:0,
            "fromDevice",rsSaved.enabled()?1:0,"offline",get("offline"),"local",t.local()?1:0,"isLiked",likes.contains(t.id)?1:0,"saved",Offline.saved(t)?1:0,"pending",Transfers.pending(t)?1:0,
            "hidden",browse.hiddenTrackList()?1:0,"owned",browse.ownList()?1:0,"playing",current()!=null?1:0,"queued",occurrence>=0&&occurrence!=index?1:0,
            "album",t.albumId.isEmpty()?0:1,"artist",t.artistId.isEmpty()?0:1);
        String account=Net.uid();
        TrackSheet.open(this,t,rows,key->{
            if(!account.equals(Net.uid()))return;
            switch(key){
                case "like":like(t);break;
                case "toList":browse.choose(t);break;
                case "fromList":browse.edit(t,browse.entityId,true);break;
                case "unqueue":Core.removeQueued(t,occurrence);changed();break;
                case "playNext":case "enqueue":Core.enqueue(t,key.equals("playNext"));toast("Добавлено в очередь");changed();break;
                case "save":downloads.request(Collections.singletonList(t),false);break;
                case "copyFile":downloads.export(t);break;
                case "cancelOne":if(Transfers.remove(t,false))toast("Трек убран из очереди");break;
                case "erase":downloads.confirmRemoval(t);break;
                case "remove":library.removeIf(x->x.id.equals(t.id));history.removeIf(x->x.id.equals(t.id));Store.writeUser("history",history);likes.remove(t.id);persistLikes();saveLibrary();changed();break;
                case "credits":catalog.credits(t);break;
                case "undislike":
                    fetch("undislike",t.id,()->Net.api("undislike",t.id,""),ok->{
                        toast("Трек снова в рекомендациях");
                        if(browse.onDislikes())browse.allowed(t.id,false);
                        else if(page.equals("listing")&&browse.entity.equals("dislikedTracks")){results.removeIf(r->r.id.equals(t.id));changed();}
                    });break;
                case "dislike":Reactions.toggle(t,true);break;
                case "trackwave":wave(t.id,t.title);break;
                case "similar":listing("similar",t.id,"Похожие треки");break;
                case "album":browse.album(t);break;
                case "artist":catalog.people(t);break;
                case "trailer":if(current()==t)details.trailer();break;
                case "timer":case "signalInfo":if(current()==t)act(key);break;
                case "lyrics":lyrics(t);break;
                case "share":now.share(t);break;
                case "about":TrackSheet.about(this,t);break;
            }
        });
    }
    int activeBand=4,eqScroll=-1;
    void eq(){new BandEditor(this).render();}
    private boolean sortable(){return page.equals("local")||page.equals("downloads")||page.equals("likes")||page.equals("listing")||page.equals("recent");}
    private String listKey(){return rsSaved.enabled()?"saved":page;}
    private String listFilter(){return listQueries.getOrDefault(listKey(),"");}
    static void sortRows(List<Track> visible,int sort,boolean device){
        switch(sort){
            case 1:Collections.reverse(visible);break;
            case 2:visible.sort(Comparator.comparing(t->t.title,String.CASE_INSENSITIVE_ORDER));break;
            case 3:visible.sort(Comparator.comparing(t->t.artist,String.CASE_INSENSITIVE_ORDER));break;
            case 4:visible.sort(Comparator.comparingInt(t->t.ms));break;
            case 5:visible.sort(Comparator.comparingInt(t->-t.ms));break;
            default:if(device)visible.sort(Comparator.comparing((Track t)->t.artist,String.CASE_INSENSITIVE_ORDER)
                .thenComparing(t->t.title,String.CASE_INSENSITIVE_ORDER).thenComparing(t->t.id));
        }
    }
    private ListRows.Likes likedOrder;
    private int listOwner=-1;
    void trimListData(){
        likedOrder=null;searchPanel.trimPages();browse.trimOrder();
    }
    void filter(){
        if(listOwner!=Net.epoch){trimListData();listOwner=Net.epoch;}
        if(!"browse".equals(page)||!"playlists".equals(browse.section))browse.trimOrder();
        boolean ordered=sortable(),device=rsSaved.enabled();
        int sort=ordered?number("sort."+listKey(),0):0;
        String[] q=ordered&&!device?Track.terms(listFilter()):null;
        boolean reuse=page.equals("likes")&&!likesOffline()&&likes.size()>=LibrarySearch.ASYNC_AT
                &&likes.size()<=ListRows.Likes.LIMIT;
        if(reuse&&likedOrder!=null&&likedOrder.current(library.revision(),sort,likes)){
            totalMinutes=likedOrder.restore(visible,q);
            return;
        }
        if(page.equals("likes"))likedOrder=null;
        loadVisible();totalMinutes=0;
        if(!ordered&&!page.equals("queue"))return;
        if(device){
            // Device totals and the editable filter require the full snapshot.
            if(rsSaved.prepare(Offline.deviceRows(visible),sort))return;
            sortRows(visible,sort,true);
            rsSaved.snapshot(visible);
            ListRows.filter(visible,Track.terms(listFilter()));
        }else if(ordered){
            // Filtering commutes with stable sorting and reversal. Only sort
            // the surviving rows when a query narrows a large catalogue.
            ListRows.filter(visible,q);
            sortRows(visible,sort,false);
        }
        for(Track t:visible)totalMinutes+=Math.max(0,t.ms);
        totalMinutes/=60000;
        if(reuse&&q!=null&&q.length==0)
            likedOrder=new ListRows.Likes(library.revision(),sort,likes,visible,totalMinutes);
    }
    boolean likePreview(){return page.equals("collection")&&Net.signed()&&!on("offline");}
    void loadVisible(){
        visible.clear();
        boolean offline=page.equals("likes")?likesOffline():on("offline");
        String mode=call("filter","page",page,"offline",offline?1:0,"signed",Net.signed()?1:0);
        if(mode.equals("none"))return;
        String[] q=Track.terms(mode.equals("search")?query:"");
        if(q==null||mode.equals("search")&&q.length==0&&!offline&&Net.signed()){
            searchPanel.clearLocal();return;
        }
        if(mode.equals("history")||mode.equals("recent")){
            for(Track t:Core.history){
                if(offline&&!Offline.playable(t))continue;
                visible.add(t);if(mode.equals("recent")&&visible.size()>=(page.equals("collection")?3:4))break;
            }
            return;
        }
        if(mode.equals("likes")||mode.equals("localLikes")||mode.equals("preview")){
            boolean onlyLocal=mode.equals("localLikes");
            for(String id:likes){
                Track t=library.lookup(id);
                if(t!=null&&(!onlyLocal||t.local()||Offline.saved(t)))visible.add(t);
                if(mode.equals("preview")&&visible.size()==3)break;
            }
            return;
        }
        queueFrom=0;
        if(mode.equals("queue")&&immersiveQueue()){
            String[] window=call("nextWindow","count",queue.size(),"at",index).split("\t");
            queueFrom=Integer.parseInt(window[0]);
            visible.addAll(queue.subList(queueFrom,Integer.parseInt(window[1])));
            return;
        }
        List<Track> src=mode.equals("queue")?queue:mode.equals("remote")?results:library;
        boolean search=mode.equals("search");
        Set<String> seen=search?new HashSet<>():null;
        Set<String> remote=Collections.emptySet();
        boolean filtered=search&&q.length>0&&library.size()>=LibrarySearch.ASYNC_AT;
        if(search){
            if(filtered)src=searchPanel.local(q);
            else searchPanel.clearLocal();
            if(!offline)remote=searchPanel.publishPages(visible);
            // Recent radio items can be searched without reindexing / rewriting
            // the entire media library at the beginning of each song.
            for(Track t:history){
                if(t.matches(q)&&(!offline||Offline.playable(t))&&!remote.contains(t.id)&&seen.add(t.id))visible.add(t);
            }
        }
        boolean documents=mode.equals("documents"),saved=mode.equals("offline");
        boolean checkPlayable=offline&&!documents&&!saved&&!mode.equals("queue");
        for(Track t:src){
            if(documents&&!t.local())continue;
            if(saved&&!t.local()&&!Offline.saved(t))continue;
            if(search&&(!filtered&&!t.matches(q)||remote.contains(t.id)||!seen.add(t.id)))continue;
            if(checkPlayable&&!Offline.playable(t))continue;
            visible.add(t);
        }
    }
    String qualityLabel(){return qualityName(get("quality"));}
    String qualityName(String value){
        switch(value){case "normal":return "Оптимальное";case "high":return "Автоматическое";case "low":return "Экономичное";default:return "Превосходное";}
    }
    String mb(long bytes){
        long tenths=bytes/100000+(bytes%100000>=50000?1:0);
        return (tenths/10)+","+(tenths%10)+" МБ";
    }
    void transfer(String task){
        if(task.equals("saveAll")){
            if(!Net.signed()){login();return;}
            if(on("offline")){toast("Включён офлайн-режим");return;}
            downloads.request(visible,true);
        }
        else if(task.equals("retry"))Transfers.retry();
        else Transfers.order(task);
    }

    void draw(){
        if(!active)return;
        // Back, keyboard and accessibility actions can arrive without
        // ACTION_DOWN. Decode alongside the outgoing page handoff.
        if("updates".equals(page)&&!page.equals(previous))ReleaseImages.warm();
        if(fan!=null)fan.dismiss(false);
        signalRevision=Playback.signalRevision;refreshSignal=null;
        if(capsule!=null)capsule.refresh();
        long viewBegan=Journal.now();
        searchPanel.detach();landing.detach();details.detach();words.detach();Art.theme();
        if(current()==null&&page.equals("player"))page=tab;
        Journal.screen(page);
        measureBars();
        boolean routeChange=!previous.equals(page)||previousDepth!=stack.size();
        boolean firstMini=!routeChange&&shownTrack==null&&showMini()&&!typing&&
            (search==null||!search.hasFocus())&&!rsSaved.focused()&&
            layoutWidth==viewport(false)&&layoutHeight==viewport(true)&&RsStrip.effects();
        if((routeChange||firstMini)&&list instanceof Gestures.Songs)((Gestures.Songs)list).freezeRows();
        transitions.prepare(this,previous,page,returning,routeChange,firstMini);
        rsLibrary.begin();rsSaved.detach();
        connection.watch(page.equals("likes"));
        changingSong=!routeChange&&shownTrack!=null&&current()!=null&&!shownTrack.id.equals(current().id);
        shownTrack=current();shownHistory=historyRevision;shownLineup=lineupRevision;shownPlay=playRevision;
        shownError=Playback.error;
        homeStarted=page.equals("home")&&shownTrack!=null&&(Playback.self!=null||Playback.elapsed()>0);
        if(current()==null||changingSong)idleMini=null;
        home=null;accountPhoto=null;miniHolder=null;playButtons.clear();deferredLayout=false;
        WaveSurface oldWave=waveSurface;
        lastPosition=lastLength=-1;left=right=null;
        filter();h.removeCallbacks(tick);seek=null;strip=null;albumArt=null;alpha=null;waveSurface=null;deck=null;releases=null;
        prefPanel=RsPreferences.accepts(page)?new RsPreferences(this):null;search=null;list=null;scrubbing=false;
        root.removeAllViews();
        boolean wavePage=page.equals("home");
        if(!page.equals("home")||!Net.signed()||on("offline"))wheel.leave();
        root.setOrientation(sideNav()?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(routeChange||!page.equals("player")||!(root.getBackground() instanceof PlayerBackdrop))
            root.setBackgroundColor(wavePage?0xff030105:INK);

        if(sideNav()){nav();chrome=add(root,col(),0,F,1);}
        else chrome=root;
        boolean updateScreen=page.equals("updates");
        entityHero=RsEntity.accepts(this)?new RsEntity(this):null;
        boolean overlay=entityHero!=null&&entityHero.overlay();
        boolean immersive=page.equals("player");
        boolean likesHero=page.equals("likes")&&!visible.isEmpty();
        boolean profileHero=page.equals("profile");
        systemBarStyle(wavePage||immersiveQueue()||immersive,overlay||likesHero);
        // Only the painted surfaces extend under the status bar. Keep
        // controls, scrolling, hit testing and the viewport in the safe area.
        boolean backdrop=wavePage||updateScreen||overlay||likesHero||profileHero;
        int inset=backdrop?root.getPaddingTop():0;
        // The frame paints across the top padding. clipToPadding alone
        // does not disable clipping to the bounds of the weighted slot.
        root.setClipToPadding(inset==0);root.setClipChildren(inset==0);
        if(sideNav())chrome.setClipChildren(inset==0);
        // A weighted first child of LinearLayout cannot have a negative
        // top margin. Android clamps its contribution to zero on the first
        // measure pass, moving every following control upward by the inset.
        // Expand only the inner frame so the dock still reaches the bottom.
        FrameLayout slot=backdrop||immersive?add(chrome,new FrameLayout(this),F,0,1):null;
        FrameLayout stack=slot;
        if(inset>0){
            slot.setClipChildren(false);
            stack=layer(slot,new FrameLayout(this),F,F,0,0,0);
            ((FrameLayout.LayoutParams)stack.getLayoutParams()).topMargin=-inset;
        }
        if(wavePage){
            boolean wide=wideWave();
            if(oldWave!=null&&oldWave.reusable(this,wide)){
                if(oldWave.getParent() instanceof ViewGroup)((ViewGroup)oldWave.getParent()).removeView(oldWave);
                oldWave.transport();
            }else oldWave=new WaveSurface(this,false,wide);
            waveSurface=layer(stack,oldWave,F,F,0,0,0);
        }
        LinearLayout area=stack!=null?layer(stack,col(),F,F,0,0,0):add(chrome,col(),F,0,1);
        if(inset>0&&!overlay&&!likesHero&&!profileHero)((FrameLayout.LayoutParams)area.getLayoutParams()).topMargin=inset;
        if(updateScreen){
            spacer(area,56);header=row();
            releases=new RsReleases(this,stack);
        }else if(overlay){
            header=layer(stack,row(),F,56,Gravity.TOP,0,0);
            header.getLayoutParams().height=dp(56)+inset;
        }
        else header=add(area,row(),F,56);
        if(likesHero)header.getLayoutParams().height=dp(56)+inset;
        inset(header,4,0);
        if(profileHero)header.setVisibility(View.GONE);
        if(overlay)header.setPadding(dp(4),inset,dp(4),0);
        scroll=add(area,new Gestures.PageScroll(this),F,0,1);
        scroll.setVerticalScrollBarEnabled(false);
        body=col();scroll.addView(body,new ScrollView.LayoutParams(F,W));
        dock=add(chrome,col(),F,W);
        if(page.equals("player")&&!Playback.error.isEmpty())note(Playback.error);
        String plan=ask("ui","");
        if(idleCategories!=null&&!idleCategories.inStack(this))idleCategories=null;
        if(prefPanel==null||!prefPanel.index(plan)){
            for(String line:plan.split("\n"))if(!line.isEmpty())render(line.split("\t",-1));
        }
        if(likesHero)header.setPadding(dp(4),inset,dp(4),0);
        if(profileHero&&inset>0)ProfileBanner.protectStatusBar(this,stack,inset);
        if(prefPanel!=null)spacer(body,8);
        if(!wavePage&&!updateScreen&&!immersive&&!immersiveQueue()){
            View viewport=list==null?scroll:list;
            if(viewport.getForeground()==null)viewport.setForeground(new ScrollShade(viewport,INK,!overlay&&!profileHero));
        }
        if(immersive&&deck!=null)deck.overlay(stack);
        if(immersiveQueue()&&deck!=null&&list!=null)deck.featherEdges(list);
        if(!page.equals("player")&&!immersiveQueue()){
            if(showMini())mini();
            else if(!wavePage)spacer(chrome,16);
            if(bottomTabs()>0)nav();
        }
        int pos=positions.getOrDefault(page,0);
        if(list!=null){
            if(pos>0)pos=ListRows.anchor(visible,anchors.get(page),pos,list.getHeaderViewsCount());
            list.setSelectionFromTop(pos,positions.containsKey(page)?offsets.getOrDefault(page,0):0);
        }
        else if(pos>0&&scroll instanceof Gestures.PageScroll)((Gestures.PageScroll)scroll).restore(pos);
        changingSong=false;
        transitions.arrive(slot!=null?slot:area);
        if(routeChange){
            screenTiming.screen(root,viewBegan,returning);
            Journal.operation("screen",Journal.currentScreen(),this.stack.size(),Journal.span(viewBegan)
                .n("back",returning?1:0).n("width",layoutWidth).n("height",layoutHeight).n("rows",visible.size()));
        }else if(Journal.elapsed(viewBegan)>=70){
            Journal.operation("slow_draw",Journal.currentScreen(),Journal.elapsed(viewBegan),new TraceLine().n("rows",visible.size()));
        }
        if(page.equals("search")&&search!=null&&!returning&&!previous.equals(page)){
            EditText field=search;
            field.post(()->{
                if(!active||field!=search||!field.isAttachedToWindow()||!page.equals("search"))return;
                field.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(field,InputMethodManager.SHOW_IMPLICIT);
            });
        }
        renderedRevision=layoutRevision;renderedAccount=Net.epoch;
        previous=page;previousDepth=this.stack.size();returning=false;tick.run();
        news.entered();
        warmIfNeeded();
    }
    private void warmIfNeeded(){
        if(page.equals("home")&&on("preload")&&current()==null&&Net.signed()&&!on("offline")){
            if(!warming){warming=true;h.postDelayed(warmStation,120);}
        }else if(warming){warming=false;h.removeCallbacks(warmStation);}
    }
    void note(String s){
        TextView v=add(body,txt(s,14,540,page.equals("player")?WHITE:DIM),F,W);
        inset(v,21,10);v.setLineSpacing(dp(2),1);
    }
    void render(String[] f){
        if(prefPanel!=null){
            if(!f[0].equals("item")&&!f[0].equals("cacheLimit")&&!f[0].equals("tabChoice")&&!f[0].equals("fadeChoices"))prefPanel.reset();
            switch(f[0]){
                case "head":prefPanel.header(f);return;
                case "group":prefPanel.section(f[1],f.length>2?f[2]:"");return;
                case "tabChoice":prefPanel.navigation(f);return;
                case "prefAction":prefPanel.action(f[1],f[2]);return;
                case "updateFiles":prefPanel.files();return;
                case "rsEq":new RsEqualizer(this,prefPanel,f).render();return;
                case "signalTile":prefPanel.source();return;
                case "item":if(!page.equals("quality")||!f[1].startsWith("quality:"))
                    prefPanel.item(f[1],f[2],f[3],f[4]);return;
                case "text":prefPanel.text(f[1]);return;
                case "identity":prefPanel.identity();return;
                case "brand":prefPanel.brand();return;
                case "feature":prefPanel.feature(f[1],f[2]);return;
                case "profileHeading":prefPanel.profileHeading(f[1],f[2]);return;
                case "themeStrip":prefPanel.themes();return;
                case "fadeChoices":prefPanel.fadeChoices();return;
                case "frameCard":prefPanel.limit();return;
                case "rsJournal":prefPanel.journal();return;
                case "cacheLimit":prefPanel.cache(f[1]);return;
            }
        }
        switch(f[0]){
            case "head":
                if(page.equals("search"))break;
                if(entityHero!=null){entityHero.install();break;}
                if((page.equals("collection")||page.equals("likes"))){rsLibrary.title(f[1]);break;}
                if(releases!=null){releases.header();break;}
                if(landing.page()){RsShelves.header(this,f[1],!page.startsWith("tag/"));break;}
                if(page.equals("browse")){RsShelves.header(this,f[1],false);break;}
                if(!f[2].isEmpty())add(header,icon(f[2],f[2],f[2].equals("back")?"Назад":"Профиль",PAPER,22),46,46);
                TextView pageTitle=add(header,one(f[1],20,800,PAPER),0,F,1);
                pageTitle.setGravity(Gravity.CENTER);
                pageTitle.setAutoSizeTextTypeUniformWithConfiguration(15,20,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
                if(f[3].equals("raise"))navigation.raise();
                else if(!f[3].isEmpty())add(header,icon(f[3].equals("releaseSettings")?"settings":f[3],sortable()&&f[3].equals("search")?"listFilter":f[3],f[3].equals("search")?"Поиск":f[3].equals("queue")?"Очередь":"Настройки",PAPER,22),46,46);
                else spacer(header,46);break;
            case "historyTitle":{
                LinearLayout titleRow=add(body,row(),F,56);inset(titleRow,18,0);hit(titleRow,"recent","Вся история прослушивания");
                add(titleRow,txt("Недавние",20,800,PAPER),0,F,1);add(titleRow,new Art(this,"right",DIM,18),37,46);break;}
            case "shelves":landing.render();break;
            case "shortcuts":landing.shortcuts();break;
            case "jump":navigation.jumps(f);break;
            case "rsSections":rsLibrary.group(f[1]);break;
            case "group":TextView g=add(body,txt(f[1],20,800,PAPER),F,W);g.setPadding(dp(19),dp(19),dp(16),dp(10));break;
            case "text":
                if(releases==null||Updates.showDetail())note(f[1]);
                break;
            case "item":item(f[1],f[2],f[3],f[4]);break;
            case "button":cta(body,f[1],f[2]);break;
            case "dock":Updates.action(this,f[1],f[2]);break;
            case "alpha":releases.hero(f);break;
            case "versions":releases.title();break;
            case "notes":releases.history();break;
            case "rsHome":home=new RsHome(this);home.render(f[1]);break;
            case "rsLiked":rsLibrary.liked(f[1]);break;
            case "rsLink":rsLibrary.link(f[1],f[2]);break;
            case "rsFavorites":rsLibrary.artists(f[1],f[2]);break;
            case "pair":if(page.equals("collection"))rsLibrary.pair(f);else libraryPair(f);break;
            case "tracks":tracks();break;
            case "rsLikeTools":rsLibrary.tools(f[1],listAction(),listFilter());break;
            case "playall":if(entityHero==null)listControls(f[1]);break;
            case "deviceFiles":rsSaved.show(listFilter(),contentWidth()>=552);break;
            case "search":searchBar();break;
            case "listTools":browse.tools();break;
            case "performer":new ArtistPage(this,browse.artist).draw(Integer.parseInt(f[1]));break;
            case "playlistTools":RsCatalog.tools(this,f[1]);break;
            case "cards":browse.render();break;
            case "playerHead":
                deck=new RsDeck(this);deck.header(f[1]);
                break;
            case "rsPlayer":deck.layout(f);break;
            case "queueHead":deck.queue(f[1],f[2]);break;
            case "trackinfo":deck.info(f[1],f[2]);break;
            case "timeline":deck.timeline();break;
            case "transport":deck.transport(f[1]);break;
            case "extras":deck.extras(f);break;
            case "related":details.attach();break;
        }
    }


    void item(String id,String name,String desc,String symbol){
        if(deck!=null&&"trackwave".equals(id)){deck.station(name,desc);return;}
        LinearLayout l=add(body,row(),F,W);inset(l,18,8);l.setMinimumHeight(dp(65));hit(l,id,name);
        if(page.equals("settings"))l.setTag("jump:"+id);
        if(id.equals("trackwave"))Gestures.protect(l);
        Art ic=add(l,new Art(this,symbol,MARK,21),39,39);ic.setBackground(rounded(SELECTED,dp(14)));spacer(l,12);
        LinearLayout content=add(l,col(),0,W,1);
        add(content,txt(name,15,730,PAPER),F,W);
        if(!desc.isEmpty()){
            spacer(content,3);TextView subtitle=add(content,txt(desc,13,520,DIM),F,W);
            if(id.equals("eqPick"))subtitle.setTag("tone-preset");
        }
        if(id.startsWith("quality:")){
            boolean chosen=id.substring(8).equals(get("quality"));l.setSelected(chosen);
            if(chosen)ic.setBackground(rounded(light?0xffffceda:0xff550e20,dp(14)));
            l.setContentDescription(name+". "+desc+(chosen?". Выбрано":""));return;
        }
        if(id.startsWith("toggle:")){
            Switch sw=add(l,new Switch(this),W,W);sw.setChecked(on(id.substring(7)));sw.setClickable(false);sw.setFocusable(false);
        }else add(l,new Art(this,"right",DIM,18),25,36);
    }
    private void libraryPair(String[] data){
        LinearLayout l=add(body,row(),F,W);inset(l,16,5);
        int height=getResources().getConfiguration().fontScale>1.16f?106:86;
        int[] ink={0xfff23b59,0xfffc8447,0xffdd407c,0xffb173fb,0xfff35955,0xffc05490,0xff3496aa,0xff777be6};
        for(int i=1;i<=4;i+=3){
            if(i==4)spacer(l,10);
            String action=data[i],label=data[i+1],symbol=data[i+2];
            int tint=ink[Math.floorMod(action.hashCode(),ink.length)];
            LinearLayout panel=add(l,col(),0,height,1);inset(panel,12,10);
            panel.setGravity(Gravity.CENTER_VERTICAL);hit(panel,action,label);
            GradientDrawable fill=new GradientDrawable(GradientDrawable.Orientation.TR_BL,new int[]{mix(PANEL,tint,light?.16f:.24f),PANEL});
            fill.setCornerRadius(dp(18));panel.setBackground(fill);
            Art glyph=add(panel,new Art(this,symbol,light?mix(tint,0xff480d31,.34f):mix(tint,WHITE,.35f),23),24,24);
            spacer(panel,5);TextView text=add(panel,txt(label,14,760,PAPER),F,0,1);
            text.setMaxLines(2);text.setEllipsize(TextUtils.TruncateAt.END);text.setGravity(Gravity.BOTTOM);
        }
    }
    static int mix(int a,int b,float f){
        return Color.rgb((int)(Color.red(a)*(1-f)+Color.red(b)*f),(int)(Color.green(a)*(1-f)+Color.green(b)*f),
            (int)(Color.blue(a)*(1-f)+Color.blue(b)*f));
    }
    Art heart(){return heart(false);}
    Art heart(boolean dark){
        boolean liked=current()!=null&&likes.contains(current().id);
        return hit(new CurrentHeart(this,dark,liked),"like",CurrentHeart.hint(liked));
    }
    // A player can have a second heart in a scrolled header or the
    // lyrics dialog. Update all attached controls without replacing
    // their progress views, artwork or the song that's being read.
    private static final class CurrentHeart extends Art {
        final Main host;
        final boolean dark;
        CurrentHeart(Main host,boolean dark,boolean liked){
            super(host,liked?"liked":"like",color(dark,liked),23);
            this.host=host;this.dark=dark;
            setSelected(liked);
        }
        private static String hint(boolean liked){return liked?"Убрать из лайков":"Мне нравится";}
        private static int color(boolean dark,boolean liked){
            return liked?(dark?ACCENT:MARK):(dark?WHITE:PAPER);
        }
        void sync(){
            boolean liked=current()!=null&&likes.contains(current().id);
            if(liked==isSelected())return;
            reaction(liked?"liked":"like",color(dark,liked));
            setSelected(liked);setContentDescription(hint(liked));
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();host.currentHearts.add(this);sync();
        }
        @Override protected void onDetachedFromWindow(){
            host.currentHearts.remove(this);super.onDetachedFromWindow();
        }
    }
    void mini(){
        if(current()==null)return;
        miniHolder=idleMini==null?new RsMini.Dock(this):idleMini;
        idleMini=null;
        bindMini();
        add(chrome,miniHolder,F,84);
    }
    private void bindMini(){
        miniHolder.bind(Math.min(680,contentWidth()-24));
        playButtons.add(miniHolder.controls.button);
        strip=miniHolder.controls.strip;
    }
    void nav(){navigation.draw();}
    void listControls(String info){
        if(!listFilter().isEmpty()){
            LinearLayout q=add(body,row(),F,44);inset(q,19,0);hit(q,"clearFilter","Сбросить поиск");
            add(q,one("Поиск · "+listFilter(),14,680,MARK),0,F,1);add(q,txt("×",23,640,PAPER),25,F);
        }
        LinearLayout row=add(body,row(),F,68);inset(row,17,6);
        LinearLayout labels=add(row,col(),0,W,1);
        String[] parts=info.split("     ");
        add(labels,one(parts[0],16,760,PAPER),F,25);
        if(parts.length>1)add(labels,one(parts[1],13,560,DIM),F,21);
        if(sortable())add(row,icon("sort","sort","Сортировка",number("sort."+listKey(),0)>0?MARK:DIM,21),43,48);
        if(Net.signed()&&!likesOffline()&&page.equals("likes")){
            add(row,icon("download","saveAll","Скачать всё",DIM,21),43,48);
        }
        add(row,icon("shuffle","random","Перемешать",PAPER,22),44,48);
        spacer(row,5);
        String[] control=listAction();
        Art play=add(row,icon(control[0],control[1],control[2],ON_ACCENT,25),48,48);play.setBackground(primaryFill(dp(25)));
    }
    String[] listAction(){
        String[] source=NowPlaying.origin();Track t=current();
        boolean filtered=!listFilter().isEmpty(),here=false;
        if(t!=null&&!filtered){
            // Only a complete unfiltered list is equivalent to the ID set.
            if(page.equals("likes")&&visible.size()==likes.size())here=likes.contains(t.id);
            else for(Track row:visible)if(t.id.equals(row.id)){here=true;break;}
        }
        return call("listControl","page",page,"playing",Playback.playing()?1:0,
            "filtered",filtered?1:0,"containsCurrent",here?1:0,"origin",source[0],"originId",source[1],
            "originOwner",source[2],"kind",browse.entity,"owner",browse.owner,"id",browse.entityId,
            "station",get("station"),"rs",browse.hasArtist()?1:0,"wave",get("wave"),"active",t!=null?1:0).split("\t");
    }
    void fps(){
        int max=Math.max(15,Math.round(getWindowManager().getDefaultDisplay().getRefreshRate()));
        int value=Math.min(max,number("fps",30));
        int steps=(max+14)/15;
        LinearLayout wrap=add(body,col(),F,W);inset(wrap,16,4);
        TextView caption=add(wrap,txt(value+" FPS",15,760,MARK),F,28);
        SeekBar slider=add(wrap,new SeekBar(this),F,44);
        slider.setMax(steps-1);slider.setProgress((value+14)/15-1);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){int val=Math.min(max,(i+1)*15);put("fps",""+val);caption.setText(val+" FPS");}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
    }
    private static boolean startsInside(View target,MotionEvent event){
        if(target==null||!target.isShown())return false;
        Rect bounds=new Rect();
        return target.getGlobalVisibleRect(bounds)&&bounds.contains((int)event.getRawX(),(int)event.getRawY());
    }
    private void cancelPlayerTouch(MotionEvent event){
        MotionEvent stop=MotionEvent.obtain(event);
        stop.setAction(MotionEvent.ACTION_CANCEL);
        try{super.dispatchTouchEvent(stop);}finally{stop.recycle();}
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)requestReleasePermission();
        news.focus(focused);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        news.touch(event.getActionMasked());
        if(fan!=null)return super.dispatchTouchEvent(event);
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            artworkGesture=null;capturedPull=false;
            if(capsule!=null){
                if(startsInside(capsule,event))return super.dispatchTouchEvent(event);
                capsule.dismiss(true);
            }
            if(page.equals("player")&&scroll!=null&&!startsInside(seek,event)){
                boolean atTop=scroll.getScrollY()==0;
                boolean onArt=!words.onCover()&&startsInside(albumArt,event)&&!startsInside(header,event);
                if(onArt||atTop){
                    gestureOrigin=onArt?(atTop?"art":"artScrolled"):"player";
                    artworkGesture=new Gestures(this);
                    artworkGesture.start(event,false);
                }
            }
        }else if(artworkGesture!=null){
            boolean player=page.equals("player")&&scroll!=null;
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
                String result=artworkGesture.end(event,gestureOrigin);artworkGesture=null;
                boolean captured=capturedPull;capturedPull=false;
                boolean back=player&&scroll.getScrollY()==0&&result.equals("back");
                if(!back)transitions.rebound(root);
                boolean change=player&&!captured&&(result.equals("prev")||result.equals("next"));
                if(back||change){
                    if(!captured)cancelPlayerTouch(event);
                    act(result);
                    // Back may only dismiss an overlay or cancel a pending
                    // album request. Release the drag if the player stayed.
                    if(back&&captured&&page.equals("player"))transitions.rebound(root);
                    return true;
                }
                if(captured)return true;
            }else{
                artworkGesture.move(event);
                if(capturedPull&&artworkGesture.multiple()){
                    transitions.rebound(root);
                    return true;
                }
                if(player&&!gestureOrigin.equals("artScrolled")&&scroll.getScrollY()==0){
                    float drag=artworkGesture.drop(event,capturedPull);
                    if(!capturedPull&&drag>0){
                        capturedPull=true;cancelPlayerTouch(event);
                    }
                    if(capturedPull)transitions.pull(root,drag);
                }
                if(capturedPull)return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }
    void artwork(ImageView view,Track t,int size){Artwork.show(view,t,size);}
    void receive(Intent input){
        String address="";
        if(Intent.ACTION_VIEW.equals(input.getAction())&&input.getData()!=null)address=input.getData().toString();
        if(Intent.ACTION_SEND.equals(input.getAction())){
            String text=input.getStringExtra(Intent.EXTRA_TEXT);
            if(text!=null&&text.length()<4096){
                for(String part:text.split("\\s+"))if(part.startsWith("https://music.yandex.")||part.startsWith("http://music.yandex.")){address=part;break;}
            }
        }
        if(!address.isEmpty()&&address.length()<1800)received=call("link","link",address);
    }
    void offeredLink(){
        if(received.isEmpty())return;
        String link=received;received="";
        new RsPrompt(this).setTitle("Открыть в BLD?")
            .setMessage("Ссылка ведёт в Яндекс Музыку.").setNegativeButton("Отмена",null)
            .setPositiveButton("Открыть",(d,i)->openMusicLink(link)).show();
    }
    void openMusicLink(String plan){
        String[] parts=plan.split("\t",-1);
        if(parts.length<2)return;
        String type=parts[0],id=parts[1];
        if(type.equals("tracks")&&on("offline")){
            Track t=library.lookup(id);
            if(t!=null&&Offline.playable(t)){
                browse.localResult(t);return;
            }
        }
        String label=type.equals("artist")?"Исполнитель":type.equals("album")?"Альбом":type.equals("tracks")?"Трек":"Плейлист";
        browse.listing(type,id,parts.length==3?parts[2]:"",label);
    }
    void share(String text,String caption){
        Intent share=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text);
        try{startActivity(Intent.createChooser(share,caption));}catch(ActivityNotFoundException e){toast("Нет приложения для отправки");}
    }
    void searchBar(){
        search=searchPanel.bar();
        search.setSingleLine();search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1800)});
        search.setText(query);search.setSelection(query.length());
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);search.setTextSize(17);
        search.setOnEditorActionListener((v,action,key)->{
            if(action!=EditorInfo.IME_ACTION_SEARCH&&(key==null||key.getKeyCode()!=KeyEvent.KEYCODE_ENTER||key.getAction()!=KeyEvent.ACTION_UP))return false;
            String address=query.trim();String plan=call("link","link",address);
            hideKeyboard();h.removeCallbacks(searchRequest);
            if(!plan.isEmpty())openMusicLink(plan);
            else if(address.startsWith("https://"))toast("Эта ссылка не поддерживается");
            else searchRequest.run();return true;
        });
        search.addTextChangedListener(new TextWatcher(){
            public void afterTextChanged(Editable e){query=e.toString();searchPanel.edited();}
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
        });
    }
    void asList(boolean fixedHeader){
        LinearLayout parent=(LinearLayout)scroll.getParent();
        scroll.removeView(body);parent.removeView(scroll);
        if(fixedHeader)add(parent,body,F,W);
        list=add(parent,new Gestures.Songs(this),F,0,1);list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        if(!fixedHeader){
            // removeView() leaves ScrollView's FrameLayout.LayoutParams on
            // body. If we restore past the header, ListView skips measuring
            // it and casts those stale parameters in removeUnusedFixedViews.
            body.setLayoutParams(new AbsListView.LayoutParams(F,W));
            list.addHeaderView(body,null,false);
        }
    }
    void tracks(){
        if(page.equals("home")||page.equals("collection")){
            for(int i=0;i<visible.size();i++){final int id=i;View line=trackRow(i,null);add(body,line,F,W);line.setOnClickListener(v->now.choose(visible,id));}
            return;
        }
        boolean device=rsSaved.enabled();
        asList(page.equals("search")||device);
        BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){
                if(page.equals("search"))return searchPanel.trackCount();
                return device?Math.max(1,visible.size()):visible.size();
            }
            public Object getItem(int i){return empty()?null:visible.get(i);}
            private boolean empty(){return device&&visible.isEmpty();}
            public int getViewTypeCount(){return device?2:1;}
            public int getItemViewType(int i){return empty()?1:0;}
            public boolean areAllItemsEnabled(){return !device;}
            public boolean isEnabled(int pos){return !empty();}
            public long getItemId(int i){return i;}
            public View getView(int i,View view,ViewGroup p){return empty()?rsSaved.empty(view):trackRow(i,(LinearLayout)view);}
        };
        if(page.equals("search"))searchPanel.attach(adapter);
        if(device)rsSaved.attach(adapter);
        if(entityHero!=null){
            LinearLayout wave=entityHero.waveCard();
            if(wave!=null)list.addFooterView(wave,null,false);
        }
        list.setAdapter(adapter);
        if(page.equals("likes"))rsLibrary.followLikes(list);
        if(page.equals("queue"))list.setOnItemLongClickListener((p,v,i,id)->{
            if(p!=list)return false;
            int relative=i-list.getHeaderViewsCount(),from=queueFrom+relative;
            if(relative<0||relative>=visible.size()||from>=queue.size()||queue.get(from)!=visible.get(relative))return false;
            Track occurrence=queue.get(from);
            int first=queueFrom;
            new RsPrompt(this).setTitle(occurrence.title).setItems(new String[]{"Выше","Ниже","В начало","В конец"},(d,choice)->{
                if(from>=queue.size()||occurrence!=queue.get(from)||first>0&&first!=index+1)return;
                int[] targets={Math.max(first,from-1),from+1,first,queue.size()-1};
                Core.moveQueued(from,targets[choice]);
            }).show();return true;
        });
        list.setOnItemClickListener((p,v,i,id)->{
            if(p!=list)return;
            int pos=i-list.getHeaderViewsCount();
            if(pos<0||pos>=visible.size())return;
            if(device)rsSaved.hide();
            if(immersiveQueue()){
                int at=queueFrom+pos;
                if(queueFrom!=index+1||at>=queue.size()||queue.get(at)!=visible.get(pos))return;
                jumpTo(at);
                if(!stack.isEmpty()&&"player".equals(stack.peek()))onBackPressed();
                else go("player");
            }else now.choose(visible,pos);
        });
    }
    LinearLayout trackRow(int i,LinearLayout l){return trackRow(visible.get(i),l,i,browse.rank(i));}
    LinearLayout rankedRow(Track t,int rank){return trackRow(t,null,-1,rank);}
    LinearLayout trackRow(Track t,LinearLayout l){return trackRow(t,l,-1,0);}
    private LinearLayout trackRow(Track t,LinearLayout recycled,int n,int rank){
        RsSongRow row=recycled instanceof RsSongRow?(RsSongRow)recycled:new RsSongRow(this,n,rank);
        row.bind(t,n,rank);
        return row;
    }
}

