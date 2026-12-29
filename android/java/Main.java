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
    static final ExecutorService worker=Executors.newSingleThreadExecutor();
    final DownloadPanel downloads=new DownloadPanel(this);
    final Landing landing=new Landing(this);
    final RsLibrary rsLibrary=new RsLibrary(this);
    final RsSaved rsSaved=new RsSaved(this);
    RsTesting testing;
    final Navigation navigation=new Navigation(this);
    final RsMotion transitions=new RsMotion();
    final Browse browse=new Browse(this);
    final CatalogActions catalog=new CatalogActions(this);
    boolean savedOnly,issuesOnly;
    long totalMinutes;
    Devices devices;
    final News news=new News(this);
    final Wheel wheel=new Wheel(this);
    final LocalMusic localMusic=new LocalMusic(this);
    String page="home",tab="home",query="",received="";
    final Map<String,String> listQueries=new HashMap<>();
    final Deque<String> stack=new ArrayDeque<>();
    final Map<String,Integer> positions=new HashMap<>(),offsets=new HashMap<>();
    private boolean returning;
    private String previous="";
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
    Art alpha;
    WaveSurface waveSurface;
    boolean active,scrubbing,installerPermissionReturned;
    private boolean deferredLayout;
    private Track shownTrack;
    private final ArrayList<Art> playButtons=new ArrayList<>(3);
    final ArrayList<RsRowLead> activeRows=new ArrayList<>(2);
    private final Runnable resumeWhenReady=this::showContents;
    private boolean initialPlayer;
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!active||(seek==null&&strip==null))return;
            int len=Playback.duration(),pos=Playback.elapsed();
            if(strip!=null)strip.set(pos,len);
            if(seek!=null&&!scrubbing){
                seek.setMax(Math.max(1,len));seek.setProgress(Math.min(seek.getMax(),pos));
                String at=clock(pos),end=clock(len);
                if(!at.contentEquals(left.getText()))left.setText(at);
                if(!end.contentEquals(right.getText()))right.setText(end);
            }
            if(Playback.playing())h.postDelayed(this,on("eco")?980:430);
        }
    };
    public void onCreate(Bundle b){
        boot(this);Startup.start();Art.theme();setTheme(blood?R.style.Blood:light?R.style.RsLight:R.style.RsDark);
        super.onCreate(b);Journal.resources("launch",b==null?0:1);
        if(on("amoled")){getWindow().setStatusBarColor(Color.BLACK);getWindow().setNavigationBarColor(Color.BLACK);}
        if(get("quality").isEmpty())put("quality","lossless");
        if("transfers".equals(getIntent().getAction()))page="transfers";
        if("updates".equals(getIntent().getAction()))page="updates";
        Updates.restore();
        if(b==null)receive(getIntent());
        if(on("checks")&&getSystemService(android.app.job.JobScheduler.class).getPendingJob(Updates.JOB)==null)Updates.schedule();
        if(b!=null)ScreenMemory.restore(this,b,getLastNonConfigurationInstance());
        initialPlayer=b==null&&"player".equals(getIntent().getAction());
        Art.theme();root=col();root.setBackgroundColor(INK);transitions.attach(this);
        root.addOnLayoutChangeListener((view,l,t,r,bottom,pl,pt,pr,pb)->{
            if(active&&(page.equals("player")||!blood)&&(viewport(true)!=layoutHeight||viewport(false)!=layoutWidth)){
                h.removeCallbacks(resizePlayer);h.post(resizePlayer);
            }
        });
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::onBackPressed);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{
            typing=i.isVisible(WindowInsets.Type.ime());
            android.graphics.Insets q=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(q.left,q.top,q.right,q.bottom);return i;
        });
        if(!Startup.ready){
            // Keep the system splash visually continuous while a large library loads.
            ImageView logo=add(root,new ImageView(this),F,F);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);logo.setImageResource(R.drawable.alpha);
            int side=Math.max(0,Math.min(getResources().getDisplayMetrics().widthPixels/2-dp(53),
                getResources().getDisplayMetrics().heightPixels/2-dp(53)));
            logo.setPadding(side,side,side,side);
        }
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
    protected void onResume(){super.onResume();RateControl.apply(this);Journal.resources("foreground",1);Startup.after(resumeWhenReady);}
    private void showContents(){
        if(isDestroyed()||isFinishing())return;
        if(initialPlayer&&current()!=null)page="player";
        initialPlayer=false;
        active=true;if(lyricsPanel!=null)lyricsPanel.positionChanged();Offline.refresh();Updates.host=new java.lang.ref.WeakReference<>(this);listener=this::refresh;draw();words.resume();if(signalPanel!=null)signalPanel.refresh();if(signIn!=null)signIn.attach(this);Profile.fetchRecommendations();Likes.refresh(false);Updates.onOpen();offeredLink();RsFonts.prepare();
        if(installerPermissionReturned){installerPermissionReturned=false;Updates.afterPermission(this);}
        if(!on("introduced")&&page.equals("home")&&signIn==null){
            put("introduced","1");
            if(!Net.signed()&&!on("offline")&&library.isEmpty()&&current()==null)login();
        }
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);Journal.resources("memory_trim",level);
        if(level>=TRIM_MEMORY_RUNNING_LOW)transitions.releaseUnderlay();
        if(level>=TRIM_MEMORY_RUNNING_LOW)
            Artwork.trim(level>=TRIM_MEMORY_BACKGROUND||level==TRIM_MEMORY_RUNNING_CRITICAL);
    }
    android.app.Dialog options;
    SleepPanel sleep;
    MixPanel mix;
    SignalPanel signalPanel;
    protected void onDestroy(){if(options!=null)options.dismiss();if(signalPanel!=null)signalPanel.dialog.dismiss();if(mix!=null)mix.dialog.dismiss();if(sleep!=null)sleep.dialog.dismiss();lyricRequest++;closeLyricsRequest();news.destroy();localMusic.destroy();if(signIn!=null)signIn.detach(this);if(lyricsPanel!=null)lyricsPanel.dismiss();h.removeCallbacksAndMessages(null);super.onDestroy();}
    protected void onPause(){news.cancelDelay();words.stop();transitions.stop();artworkGesture=null;capturedPull=false;root.setTranslationY(0);Journal.resources("background",isChangingConfigurations()?1:0);lyricRequest++;closeLyricsRequest();Startup.remove(resumeWhenReady);if(active)remember();super.onPause();active=false;listener=null;h.removeCallbacks(tick);}
    private void refresh(boolean rebuild){
        if(!active)return;
        if(scrubbing){deferredLayout|=rebuild;return;}
        if(rebuild||shownTrack!=current()||!Playback.error.isEmpty()){changed();return;}
        // Preserve the actual list, header, input focus and active animations.
        for(Art control:playButtons)control.transport(Playback.playing());
        if(waveSurface!=null)waveSurface.transport();
        if(entityHero!=null)entityHero.refresh();
        for(RsRowLead row:activeRows)row.transport();
        h.removeCallbacks(tick);tick.run();
        if(lyricsPanel!=null)lyricsPanel.positionChanged();
        words.sync();
    }
    void endScrub(){
        scrubbing=false;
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
    <T extends View> T add(LinearLayout p,T child,int width,int height,float weight){
        p.addView(child,new LinearLayout.LayoutParams(px(width),px(height),weight));return child;
    }
    <T extends View> T add(LinearLayout p,T child,int width,int height){return add(p,child,width,height,0);}
    <T extends View> T layer(FrameLayout box,T child,int w,int ht,int gravity,int x,int y){
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(px(w),px(ht),gravity);lp.leftMargin=dp(x);lp.topMargin=dp(y);box.addView(child,lp);return child;
    }
    void inset(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void spacer(LinearLayout p,int size){add(p,new View(this),size,size);}
    TextView txt(String s,float sz,int weight,int color){
        TextView v=new TextView(this);v.setTextSize(sz);v.setTextColor(color);v.setTypeface(type(weight));v.setText(s);
        v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);v.setLetterSpacing(-.005f);return v;
    }
    TextView one(String s,float sz,int weight,int color){
        TextView v=txt(s,sz,weight,color);
        // Keep the single-line transformation but measure against the real width.
        // Android's default horizontal scrolling defeats uniform text auto-sizing.
        v.setSingleLine();v.setHorizontallyScrolling(false);
        v.setEllipsize(TextUtils.TruncateAt.END);return v;
    }
    <T extends View> T hit(T view,String action,String hint){
        view.setContentDescription(hint);
        view.setOnClickListener(v->act(action));
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(light?0x19000000:0x33ffffff),null,rounded(-1,dp(22))));
        return view;
    }
    Art icon(String glyph,String action,String hint,int color,int size){
        Art button=hit(new Art(this,glyph,color,size),action,hint);
        if("play".equals(action)&&("play".equals(glyph)||"pause".equals(glyph)))playButtons.add(button);
        return button;
    }
    TextView button(String id,String label){
        TextView b=hit(one(label,16,blood?800:740,ON_ACCENT),id,label);b.setGravity(Gravity.CENTER);b.setBackground(primaryFill(dp(30)));return b;
    }
    void cta(LinearLayout p,String id,String name){
        LinearLayout wrap=add(p,col(),F,W);inset(wrap,16,9);add(wrap,button(id,name),F,53);
    }
    void remember(){
        int y=scroll==null?0:scroll.getScrollY();
        if(list!=null&&list.getChildCount()>0){y=list.getFirstVisiblePosition();offsets.put(page,list.getChildAt(0).getTop());}
        positions.put(page,y);
    }
    void go(String dest){
        if(dest.equals("storage"))Offline.refresh();
        if(page.equals(dest))return;
        if(page.equals("search"))hideKeyboard();
        if(rsSaved.focused())rsSaved.hide();
        browse.invalidate();remember();stack.push(page);page=dest;if(dest.equals("settings"))Profile.fetchRecommendations();draw();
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
        if(!Startup.ready){moveTaskToBack(true);return;}
        returning=true;
        if(page.equals("search"))hideKeyboard();
        if(rsSaved.focused())rsSaved.hide();
        if(!stack.isEmpty()){remember();page=stack.pop();browse.back(stack.size());draw();}
        else if(!page.equals("home"))switchTab("home");
        else moveTaskToBack(true);
    }
    private int layoutHeight,layoutWidth;
    private final Runnable resizePlayer=()->{
        if(active&&(page.equals("player")||!blood)&&(viewport(true)!=layoutHeight||viewport(false)!=layoutWidth))changed();
    };
    int viewport(boolean vertical){
        int pixels=vertical?root.getHeight()-root.getPaddingTop()-root.getPaddingBottom():
            root.getWidth()-root.getPaddingLeft()-root.getPaddingRight();
        if(pixels>0)return (int)(pixels/getResources().getDisplayMetrics().density);
        android.content.res.Configuration config=getResources().getConfiguration();
        return vertical?config.screenHeightDp:config.screenWidthDp;
    }
    boolean immersiveQueue(){return !blood&&"queue".equals(page)&&current()!=null;}
    private boolean typing;
    private String bars="t";
    private void measureBars(){
        if(blood){bars="tm";return;}
        int inset=Math.round((root.getPaddingTop()+root.getPaddingBottom())/getResources().getDisplayMetrics().density);
        bars=call("rsChrome","width",viewport(false),"height",viewport(true),"insets",inset,
                "page",page,"typing",typing&&(page.equals("search")||rsSaved.focused())?1:0,"track",current()==null?0:1,"saved",savedOnly?1:0);
    }
    boolean sideNav(){return bars.indexOf('r')>=0;}
    int bottomTabs(){return bars.indexOf('t')<0?0:blood?62:64;}
    int contentWidth(){return Math.max(220,viewport(false)-(sideNav()?88:0));}
    boolean showMini(){return current()!=null&&bars.indexOf('m')>=0;}
    int pageInset(){return bottomTabs()+(showMini()?84:16);}
    private void systemBarStyle(boolean inverse){
        int bg=inverse?0xff030105:INK;
        Window window=getWindow();
        if(Build.VERSION.SDK_INT<35){
            if(window.getStatusBarColor()!=bg)window.setStatusBarColor(bg);
            if(window.getNavigationBarColor()!=bg)window.setNavigationBarColor(bg);
        }
        int flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        View decor=window.getDecorView();int original=decor.getSystemUiVisibility();
        int updated=light&&!inverse?original|flags:original&~flags;
        if(original!=updated)decor.setSystemUiVisibility(updated);
    }
    String ask(String op,String action){
        Track c=current();long timer=Playback.sleepAt-SystemClock.elapsedRealtime();
        String[] source=NowPlaying.origin();
        int width=viewport(false),height=viewport(true);
        if(op.equals("ui")){layoutWidth=width;layoutHeight=height;}
        return call(op,"origin",source[0],"originName",source[3],"width",contentWidth(),"height",height,
            "eqArea",page.equals("equalizer")?Math.max(1,height-56-pageInset()):0,
            "bars",Math.round((root.getPaddingTop()+root.getPaddingBottom())/getResources().getDisplayMetrics().density),
            "isLocal",c!=null&&c.local()?1:0,"isWave",on("wave")?1:0,"checked",Updates.checked?1:0,"version",Updates.version,"ready",Updates.ready()?1:0,"cancellable",Updates.cancellable?1:0,"checking",Updates.checking?1:0,"staging",Updates.staging?1:0,"available",Updates.next==null?0:1,
            "nextVersion",Updates.next==null?"":Updates.next.version,"updateHint",Updates.message,"announcements",get("announcements"),"checks",get("checks"),"checkOnOpen",get("checkOnOpen"),"alerts",get("alerts"),"updateWifi",get("updateWifi"),"autoStage",get("autoStage"),"fullUpdate",get("fullUpdate"),"seamless",get("seamless"),
            "tabs",get("tabs"),"action",action,"savedOnly",savedOnly?1:0,"performer",browse.hasArtist()?1:0,"recordLabel",browse.hasRecord()?browse.record.label:"","recordAbout",!blood&&browse.hasRecord()&&browse.record.spoken()&&browse.record.showAbout?1:0,"signed",Net.signed()?1:0,"offline",get("offline"),"login",get("login"),"heading",heading,
            "quality",get("quality"),"qualityLabel",qualityLabel(),"equalizer",get("equalizer"),"preset",page.equals("equalizer")||page.equals("settings")?ToneControls.label():"","wifi",get("wifi"),"left",Transfers.left(),"errors",Transfers.errors(),
            "queueLoading",Transfers.loading?1:0,"queueWarning",Transfers.persistenceError?1:0,"total",Transfers.total(),"downloadPaused",Transfers.paused()?1:0,"transferStatus",Transfers.status,"running",Transfers.self!=null?1:0,
            "fps",page.equals("settings")?RateControl.effective(number("fps",30),RsPreferences.refresh(this)):30,"fadeOn",number("fade",0)>0?1:0,
            "storeCovers",RsPreferences.artBudget()>0?1:0,"hasAudioCache",Offline.stream()>0?1:0,"budget",RsPreferences.artBudget()+" МБ","used",page.equals("storage")?mb(Offline.audio()):"",
            "musicCache",get("musicCache"),"audioLimit",number("audioMB",256)+" МБ","saveLikes",get("saveLikes"),
            "publicMusic",Build.VERSION.SDK_INT>=29?1:2,"saveCopies",get("saveCopies"),"saveLabel",call("saveLabel","quality",get("downloadQuality")),"saveTier",get("downloadQuality"),
            "audioSize",page.equals("storage")?mb(Offline.stream()):"",
            "artSize",page.equals("storage")||page.equals("opt")?mb(Offline.art()):"","page",page,"title",c==null?"":c.title,"artist",c==null?"":c.artist,"active",c==null?0:1,
            "listQuery",listFilter().isEmpty()?0:1,"minutes",totalMinutes,"theme",get("theme"),"amoled",get("amoled"),"private",get("private"),"preload",get("preload"),"savePrefetch",get("savePrefetch"),"saveArt",get("saveArt"),"saveMotion",get("saveMotion"),"motionDisabled",android.animation.ValueAnimator.areAnimatorsEnabled()?0:1,
            "addToEnd",get("addToEnd"),"fadeLabel",number("fade",0)==0?"Выключен":number("fade",0)+" с",
            "speedLabel",String.format(Locale.ROOT,"%.2f×",number("speed",100)/100f).replace('.',','),
            "transitions",get("transitions"),"section",browse.section,"listSort",get("listSort"),"landingTitle",landing.title(page),"sectionTitle",browse.section.equals("shelfCards")?browse.term:"","plainLyrics",get("plainLyrics"),"family",get("family"),"lessAi",get("lessAi"),"savingAi",Profile.savingAi()?1:0,
            "localCount",page.equals("collection")?Core.localCount():0,"format",Playback.formatFor(c),
            "playing",Playback.playing()?1:0,"count",library.size(),"visible",visible.size(),"liked",likes.size(),"syncing",Likes.updating()?1:0,"repeat",get("repeat"),
            "resume",get("resume"),"autonext",get("autonext"),"autowave",get("autowave"),"motion",get("motion"),"eco",get("eco"),"limit",get("limit"),"covers",get("covers"),"diagnostics",get("diagnostics"),
            "timerLabel",Playback.sleepEnd?"До конца трека":timer<=0?"Выключен":((timer+59999)/60000)+" мин");
    }
    void act(String action){
        String[] parts=ask("event",action).split("\t",-1);
        Journal.operation("action",action,0);
        switch(parts[0]){
            case "likes":savedOnly=parts[1].equals("saved");switchTab("likes");break;
            case "listing":String[] source=NowPlaying.origin();browse.listing(parts[1],source[1],source[2],source[3]);break;
            case "site":Profile.open(this,parts[1]);break;
            case "theme":
                prefs.edit().putString("theme",parts[1]).putString("amoled",parts[1].equals("amoled")?"1":"0").apply();
                recreate();break;
            case "browse":browse.browse(parts[1],"");break;
            case "remote":cloud(parts[1]);break;
            case "transfer":transfer(parts[1]);break;
            case "back":onBackPressed();break;
            case "tab":switchTab(parts[1]);break;
            case "open":go(parts[1]);break;
            case "import":localMusic.choose();break;
            case "dialog":dialog(parts[1]);break;
            case "transport":send(parts[1]);break;
            case "toggle":put(parts[1],on(parts[1])?"0":"1");
                if("diagnostics".equals(parts[1]))Journal.rememberPeriod();
                // Both switches on the compact update page explicitly describe
                // work in the background. The independent job remains optional
                // in the advanced panel, including for previously saved profiles.
                if(page.equals("releaseSettings")&&!blood){
                    if("autoStage".equals(parts[1])||"alerts".equals(parts[1])){
                        put("checks",on("alerts")||on("autoStage")?"1":"0");
                        Updates.schedule();
                    }else if("checkOnOpen".equals(parts[1])){
                        put("checks",on("checkOnOpen")&&(on("alerts")||on("autoStage"))?"1":"0");
                        Updates.schedule();
                    }
                }
                if("limit".equals(parts[1]))RateControl.apply(this);
                if("musicCache".equals(parts[1])&&!on("musicCache"))StreamCache.clear(StreamCache.folder());
                Journal.operation("preference",parts[1],on(parts[1])?1:0);
                if("shuffle".equals(parts[1]))QueueOrder.toggle();else if(Playback.self!=null)Playback.self.option(parts[1]);if(parts[1].equals("wifi")||parts[1].equals("offline"))Transfers.policyChanged();if(parts[1].equals("checks")||parts[1].equals("updateWifi"))Updates.schedule();
                if(Arrays.asList("preload","offline","private","family","eco","savePrefetch","wifi").contains(parts[1]))FirstWave.invalidate();
                if((parts[1].equals("alerts")||parts[1].equals("saveLikes"))&&on(parts[1]))requestNotifications(true);
                if(parts[1].equals("offline")&&!on("offline")){Artwork.retry();Profile.fetchRecommendations();Likes.refresh(false);Updates.onOpen();}
                if(Updates.automaticStage&&(!on("autoStage")||!on("checks")||on("offline")))Updates.cancel();
                changed();break;
            case "set":put(parts[1],parts[2]);
                if("quality".equals(parts[1]))FirstWave.invalidate();
                if(Playback.self!=null)Playback.self.option(parts[1]);changed();break;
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
    void spin(){
        Updates.lastSpin=SystemClock.uptimeMillis();
        if(releases!=null){positions.remove("updates");scroll.scrollTo(0,0);}
        if(alpha!=null){alpha.check=Updates.lastSpin;alpha.invalidate();}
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
            if(!blood){RsCatalog.sort(this);return;}
            String rows=call("choices","kind","lists");
            ChoiceSheet.showRows(this,"Сортировка",rows,String.valueOf(number("listSort",0)),id->{
                put("listSort",id);positions.remove(page);offsets.remove(page);draw();
            });
        }
        if(a.equals("news"))news.check(true);
        if(a.equals("scan"))localMusic.choose();
        if(a.equals("login"))login();
        if(a.equals("account"))account();
        if(a.equals("clearLog")){
            new RsPrompt(this).setTitle("Очистить журнал?").setMessage("События и ошибки будут удалены с этого устройства.")
                .setPositiveButton("Очистить",(d,i)->Journal.clear(ok->{
                    if(!isDestroyed()){toast(ok?"Журнал очищен":"Не все события удалось удалить");changed();}
                })).setNegativeButton("Отмена",null).show();
        }
        if(a.equals("export")){
            try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"YandexMusicBLD-log.txt"),71);}
            catch(Exception e){toast("Нет файлового менеджера");}
        }
        if(a.equals("flat"))ToneControls.select(this,1);
        if(a.equals("eqPick"))ToneControls.pick(this);
        if(a.equals("downloadQuality")){
            if(!blood){RsSavePanel.preferences(this);return;}
            String choice=get("downloadQuality");
            ChoiceSheet.show(this,"Качество загрузок","downloadQuality",choice.isEmpty()?"inherit":choice,id->{
                put("downloadQuality",id.equals("inherit")?"":id);changed();
            });
        }
        if(a.equals("audioBudget")){
            ChoiceSheet.show(this,"Кэш музыки","musicBudget",String.valueOf(number("audioMB",256)),id->{
                put("audioMB",id);StreamCache.trim();changed();
            });
        }
        if(a.equals("clearStream")){
            java.io.File dir=StreamCache.folder();
            new RsPrompt(this).setTitle("Очистить кэш музыки?").setMessage("Скачанные треки останутся на месте.")
                .setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,i)->StreamCache.clear(dir)).show();
        }
        if(a.equals("budget")){
            ChoiceSheet.show(this,"Кэш обложек","artBudget",String.valueOf(RsPreferences.artBudget()),id->{
                put("budget",id);worker.execute(()->{Artwork.reduce();Offline.refresh();h.post(this::changed);});
            });
        }
        if(a.equals("clearArt")||a.equals("clearAudio")){
            boolean covers=a.equals("clearArt");
            if(!covers&&Transfers.self!=null){toast("Сначала останови загрузки");return;}
            String account=Net.uid();
            new RsPrompt(this).setTitle(covers?"Очистить кэш обложек?":"Удалить скачанные треки?")
                .setMessage(covers?"При следующем открытии обложки загрузятся заново.":"Файлы на телефоне и незавершённые загрузки останутся.").setNegativeButton("Отмена",null)
                .setPositiveButton("Очистить",(d,i)->{
                    if(covers)worker.execute(()->{Artwork.clear(Artwork.folder());Offline.refresh();h.post(this::changed);});
                    else if(Transfers.self!=null)toast("Сначала останови загрузки");
                    else Transfers.clearSaved(account);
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
        if(code==45&&results.length>0&&results[0]!=0)toast("Проверить загрузки и обновления можно в приложении");
        if(code==LocalMusic.AUDIO){
            if(results.length>0&&results[0]==0)Startup.after(()->{if(!isDestroyed())localMusic.mediaLibrary();});
            else toast("Можно добавить музыку через выбор файлов или папки");
        }
    }

    int lookup;
    private final Runnable warmStation=()->FirstWave.maybe(this);
    LoginPanel signIn;
    Lyrics lyricsPanel;
    String heading="Подборка";
    final ArrayList<Track> matches=new ArrayList<>();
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
                Net.invalidate();String sealed=on("offline")?"":get("access");
                Reactions.clear();catalog.reset();wheel.clear();searchPanel.reset();query="";lookup++;
                if(Transfers.self!=null)Transfers.self.finish("");
                UserLibrary.signedOut();browse.clear();matches.clear();listQueries.clear();positions.clear();offsets.clear();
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
    void wave(String seed){
        if(!Net.signed()){login();return;}
        if(on("offline")){toast("Офлайн-режим включён");return;}
        FirstWave.request(this,seed,true);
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
            case "history":if(blood)listing("history","","История прослушивания");else browse.browse("timeline","");break;
            case "newList":browse.create(null);break;
            case "listSettings":browse.menu();break;
            case "currentArtist":catalog.people(current());break;
            case "currentAlbum":if(current()!=null&&!current().albumId.isEmpty())listing("album",current().albumId,"Альбом");break;
            case "dislike":if(current()!=null)Reactions.toggle(current(),true);break;
            case "trackwave":if(current()!=null)wave(current().id);break;
            case "lyrics":if(current()!=null)lyrics(current());break;
        }
    }
    private Dialog pendingLyrics;
    private int lyricRequest;
    private void closeLyricsRequest(){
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
                .setNegativeButton("Отмена",(d,i)->lyricRequest++)
                .setOnCancelListener(d->lyricRequest++).show();
        };
        h.postDelayed(waiting,450);
        Net.async(e,()->{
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
    private void menu(Track t,int row){
        int occurrence=page.equals("queue")&&row>=0?queueFrom+row:-1;
        String rows=call(blood?"trackSheet":"rsMenu","deck",!blood&&page.equals("player")&&current()==t&&row<0?1:0,"noLyrics",words.unavailable()?1:0,
            "fromDevice",page.equals("likes")&&savedOnly?1:0,"offline",get("offline"),"local",t.local()?1:0,"isLiked",likes.contains(t.id)?1:0,"saved",Transfers.saved(t)?1:0,"pending",Transfers.pending(t)?1:0,
            "hidden",browse.hiddenTrackList()?1:0,"owned",browse.ownList()?1:0,"playing",current()!=null?1:0,"queued",occurrence>=0&&occurrence!=index?1:0,
            "album",t.albumId.isEmpty()?0:1,"artist",t.artistId.isEmpty()?0:1);
        TrackSheet.open(this,t,rows,key->{
            switch(key){
                case "like":like(t);break;
                case "toList":browse.choose(t);break;
                case "fromList":browse.edit(t,browse.entityId,true);break;
                case "unqueue":Core.removeQueued(t,occurrence);changed();break;
                case "playNext":case "enqueue":Core.enqueue(t,key.equals("playNext"));toast("Добавлено в очередь");changed();break;
                case "save":downloads.request(Collections.singletonList(t),false);break;
                case "copyFile":downloads.export(t);break;
                case "cancelOne":if(Transfers.remove(t,false))toast("Трек убран из очереди");break;
                case "erase":if(Transfers.file(t).delete()){DownloadStore.forget(Net.uid(),t.id);prefs.edit().remove("fmt."+Net.uid()+"."+t.id).apply();toast("Загрузка удалена");Offline.refresh();}changed();break;
                case "remove":library.removeIf(x->x.id.equals(t.id));history.removeIf(x->x.id.equals(t.id));Store.writeUser("history",history);likes.remove(t.id);persistLikes();saveLibrary();changed();break;
                case "credits":catalog.credits(t);break;
                case "undislike":
                    fetch("undislike",t.id,()->Net.api("undislike",t.id,""),ok->{
                        toast("Трек снова в рекомендациях");
                        if(browse.onDislikes())browse.allowed(t.id,false);
                        else if(page.equals("listing")&&browse.entity.equals("dislikedTracks")){results.removeIf(r->r.id.equals(t.id));changed();}
                    });break;
                case "dislike":Reactions.toggle(t,true);break;
                case "trackwave":wave(t.id);break;
                case "similar":listing("similar",t.id,"Похожие треки");break;
                case "album":listing("album",t.albumId,"Альбом");break;
                case "artist":catalog.people(t);break;
                case "trailer":if(current()==t)details.trailer();break;
                case "timer":case "signalInfo":if(current()==t)act(key);break;
                case "lyrics":lyrics(t);break;
                case "share":now.share(t);break;
                case "about":TrackSheet.about(this,t);break;
            }
        });
    }
    int activeBand=4,eqScroll;
    void eq(){new BandEditor(this).render();}
    private boolean sortable(){return page.equals("local")||page.equals("downloads")||page.equals("likes")||page.equals("listing")||page.equals("recent");}
    private String listKey(){return page.equals("likes")&&savedOnly?"saved":page;}
    private String listFilter(){return listQueries.getOrDefault(listKey(),"");}
    void filter(){
        loadVisible();totalMinutes=0;
        if(!sortable()&&!page.equals("queue"))return;
        if(sortable()){
            boolean device=rsSaved.enabled();
            Offline.Totals totals=device?Offline.deviceRows(visible):null;
            int sort=number("sort."+listKey(),0);
            switch(sort){
                case 1:Collections.reverse(visible);break;
                case 2:visible.sort(Comparator.comparing(t->t.title,String.CASE_INSENSITIVE_ORDER));break;
                case 3:visible.sort(Comparator.comparing(t->t.artist,String.CASE_INSENSITIVE_ORDER));break;
                case 4:visible.sort(Comparator.comparingInt(t->t.ms));break;
                case 5:visible.sort(Comparator.comparingInt(t->-t.ms));break;
                default:if(device)visible.sort(Comparator.comparing((Track t)->t.artist,String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(t->t.title,String.CASE_INSENSITIVE_ORDER).thenComparing(t->t.id));
            }
            if(device)rsSaved.snapshot(totals);
            String[] q=Track.terms(listFilter());
            if(q==null)visible.clear();
            else if(q.length!=0)visible.removeIf(t->!t.matches(q));
        }
        for(Track t:visible)totalMinutes+=Math.max(0,t.ms);
        totalMinutes/=60000;
    }
    boolean likePreview(){return !blood&&page.equals("collection")&&Net.signed()&&!on("offline");}
    void loadVisible(){
        visible.clear();
        boolean offline=on("offline");
        String mode=call("filter","page",page,"offline",offline?1:0,"savedOnly",savedOnly?1:0,"signed",Net.signed()?1:0,"theme",get("theme"));
        if(mode.equals("none"))return;
        String[] q=Track.terms(mode.equals("search")?query:"");
        if(q==null||mode.equals("search")&&q.length==0&&!offline&&Net.signed())return;
        if(mode.equals("history")||mode.equals("recent")){
            for(Track t:Core.history){
                if(offline&&!Offline.playable(t))continue;
                visible.add(t);if(mode.equals("recent")&&visible.size()>=(page.equals("collection")?3:4))break;
            }
            return;
        }
        if(mode.equals("likes")||mode.equals("preview")){
            for(String id:likes){
                Track t=library.lookup(id);
                if(t!=null)visible.add(t);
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
        Set<String> seen=new HashSet<>();
        if(mode.equals("search")){
            if(!offline)for(Track t:matches)if(seen.add(t.id))visible.add(t);
            // Recent radio items can be searched without reindexing / rewriting
            // the entire media library at the beginning of each song.
            for(Track t:history){
                if(t.matches(q)&&(!offline||Offline.playable(t))&&seen.add(t.id))visible.add(t);
            }
        }
        for(Track t:src){
            if(mode.equals("documents")&&!t.local())continue;
            if((mode.equals("saved")||mode.equals("offline"))&&!t.local()&&!Offline.saved(t))continue;
            if(mode.equals("usable")&&!t.local()&&!Offline.saved(t)&&!likes.contains(t.id))continue;
            if(mode.equals("search")&&(!t.matches(q)||!seen.add(t.id)))continue;
            if(mode.equals("recent")&&visible.size()>=(page.equals("collection")?3:4))break;
            if(offline&&!Offline.playable(t)&&!mode.equals("queue"))continue;
            visible.add(t);
        }
    }
    String qualityLabel(){return qualityName(get("quality"));}
    String qualityName(String value){
        switch(value){case "normal":return "Оптимальное";case "high":return "Автоматическое";case "low":return "Экономичное";default:return "Превосходное";}
    }
    String mb(long bytes){return String.format(Locale.forLanguageTag("ru"),"%.1f МБ",bytes/1000000.0);}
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
        long viewBegan=Journal.now();
        searchPanel.detach();landing.detach();details.detach();words.detach();Art.theme();
        if(current()==null&&page.equals("player"))page=tab;
        measureBars();
        transitions.prepare(this,previous,page,returning);
        root.setBackgroundColor(INK);
        rsLibrary.begin();rsSaved.detach();testing=null;
        shownTrack=current();playButtons.clear();deferredLayout=false;
        filter();h.removeCallbacks(tick);seek=null;strip=null;albumArt=null;alpha=null;waveSurface=null;deck=null;releases=null;
        prefPanel=!blood&&RsPreferences.accepts(page)?new RsPreferences(this):null;search=null;list=null;scrubbing=false;
        root.removeAllViews();
        boolean wavePage=!blood&&page.equals("home");
        root.setOrientation(sideNav()?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        root.setBackgroundColor(wavePage?0xff030105:INK);
        systemBarStyle(wavePage||page.equals("testing")||immersiveQueue()||!blood&&(page.equals("updates")||page.equals("player")));
        if(sideNav()){nav();chrome=add(root,col(),0,F,1);}
        else chrome=root;
        boolean updateScreen=!blood&&page.equals("updates");
        entityHero=RsEntity.accepts(this)?new RsEntity(this):null;
        boolean overlay=entityHero!=null&&entityHero.overlay();
        boolean immersive=!blood&&page.equals("player");
        // Only the painted surfaces extend under the status bar. Keep
        // controls, scrolling, hit testing and the viewport in the safe area.
        boolean backdrop=wavePage||updateScreen||overlay;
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
            boolean wide=viewport(false)>=540&&viewport(false)>viewport(true);
            waveSurface=layer(stack,new WaveSurface(this,false,wide),F,F,0,0,0);
        }
        LinearLayout area=stack!=null?layer(stack,col(),F,F,0,0,0):add(chrome,col(),F,0,1);
        if(inset>0&&!overlay)((FrameLayout.LayoutParams)area.getLayoutParams()).topMargin=inset;
        if(updateScreen){
            spacer(area,56);header=row();
            releases=new RsReleases(this,stack);
        }else if(overlay){
            header=layer(stack,row(),F,56,Gravity.TOP,0,0);
            header.getLayoutParams().height=dp(56)+inset;
        }
        else header=add(area,row(),F,blood?53:56);
        inset(header,blood?6:4,0);
        if(overlay)header.setPadding(dp(4),inset,dp(4),0);
        scroll=add(area,new Gestures.PageScroll(this),F,0,1);
        if(blood&&page.equals("updates")){scroll.setVerticalFadingEdgeEnabled(true);scroll.setFadingEdgeLength(dp(18));}
        scroll.setVerticalScrollBarEnabled(false);
        body=col();scroll.addView(body,new ScrollView.LayoutParams(F,W));
        dock=add(chrome,col(),F,W);
        if(page.equals("player")&&!Playback.error.isEmpty())note(Playback.error);
        for(String line:ask("ui","").split("\n")){
            if(!line.isEmpty())render(line.split("\t",-1));
        }
        if(prefPanel!=null)spacer(body,8);
        if(immersive&&deck!=null)deck.overlay(stack);
        if(!page.equals("player")&&!immersiveQueue()){
            if(showMini())mini();
            else if(!blood&&!wavePage)spacer(chrome,16);
            if(bottomTabs()>0)nav();
        }
        int pos=positions.getOrDefault(page,0);
        if(list!=null)list.setSelectionFromTop(pos,positions.containsKey(page)?offsets.getOrDefault(page,0):0);
        else if(pos>0){ScrollView old=scroll;old.post(()->old.scrollTo(0,pos));}
        if(!previous.equals(page)){
            Journal.operation("screen",page,this.stack.size(),Journal.span(viewBegan)
                .n("back",returning?1:0).n("width",layoutWidth).n("height",layoutHeight).n("rows",visible.size()));
            if(blood)Gestures.animate(area,previous,page,returning);
            else transitions.arrive(this,slot!=null?slot:area);
        }else if(Journal.elapsed(viewBegan)>=70){
            Journal.operation("slow_draw",page,Journal.elapsed(viewBegan),new TraceLine().n("rows",visible.size()));
        }
        if(!blood&&page.equals("search")&&search!=null&&!returning&&!previous.equals(page)){
            EditText field=search;
            field.post(()->{
                if(!active||field!=search||!field.isAttachedToWindow()||!page.equals("search"))return;
                field.requestFocus();
                getSystemService(InputMethodManager.class).showSoftInput(field,InputMethodManager.SHOW_IMPLICIT);
            });
        }
        previous=page;returning=false;tick.run();
        news.entered();
        h.removeCallbacks(warmStation);
        if(page.equals("home")&&on("preload")&&current()==null)h.postDelayed(warmStation,450);
    }
    void note(String s){TextView v=add(body,txt(s,14,540,DIM),F,W);inset(v,21,10);v.setLineSpacing(dp(2),1);}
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
                case "profileShortcuts":prefPanel.shortcuts();return;
                case "themeStrip":prefPanel.themes();return;
                case "fadeChoices":prefPanel.fadeChoices();return;
                case "frameCard":prefPanel.limit();return;
                case "rsJournal":prefPanel.journal();return;
                case "cacheLimit":prefPanel.cache(f[1]);return;
            }
        }
        switch(f[0]){
            case "head":
                if(!blood&&page.equals("search"))break;
                if(entityHero!=null){entityHero.install();break;}
                if(!blood&&(page.equals("collection")||page.equals("likes"))){rsLibrary.title(f[1]);break;}
                if(releases!=null){releases.header();break;}
                if(!blood&&landing.page()){RsShelves.header(this,f[1],!page.startsWith("tag/"));break;}
                if(!blood&&page.equals("browse")){RsShelves.header(this,f[1],false);break;}
                if(!f[2].isEmpty())add(header,icon(f[2],f[2],f[2].equals("back")?"Назад":"Профиль",PAPER,22),46,46);
                TextView title=add(header,one(f[1],20,800,page.equals("home")?MARK:PAPER),0,F,1);title.setGravity(Gravity.CENTER);
                if(f[3].equals("raise"))navigation.raise();
                else if(!f[3].isEmpty())add(header,icon(f[3].equals("releaseSettings")?"settings":f[3],sortable()&&f[3].equals("search")?"listFilter":f[3],f[3].equals("search")?"Поиск":f[3].equals("queue")?"Очередь":"Настройки",PAPER,22),46,46);
                else spacer(header,46);break;
            case "historyTitle":{
                LinearLayout titleRow=add(body,row(),F,56);inset(titleRow,18,0);hit(titleRow,"recent","Вся история прослушивания");
                add(titleRow,txt("Недавние",20,800,PAPER),0,F,1);add(titleRow,new Art(this,"right",DIM,18),37,46);break;}
            case "profileShortcuts":Profile.shortcuts(this);break;
            case "shelves":landing.render();break;
            case "shortcuts":landing.shortcuts();break;
            case "tabChoice":navigation.choice(f);break;
            case "jump":navigation.jumps(f);break;
            case "rsSections":rsLibrary.group(f[1]);break;
            case "group":TextView g=add(body,txt(f[1],20,800,PAPER),F,W);g.setPadding(dp(19),dp(19),dp(16),dp(10));break;
            case "text":
                if(releases==null||Updates.showDetail())note(f[1]);
                break;
            case "item":item(f[1],f[2],f[3],f[4]);break;
            case "button":cta(body,f[1],f[2]);break;
            case "rsTesting":testing=new RsTesting(this,f);break;
            case "testWelcome":testing.welcome(f);break;
            case "testHint":testing.hint(f);break;
            case "testDock":testing.dock(f);break;
            case "dock":Updates.action(this,f[1],f[2]);break;
            case "brand":case "alpha":
                if(releases!=null){releases.hero(f);break;}
                int bannerWidth=getResources().getConfiguration().screenWidthDp-(light?32:0);
                alpha=add(body,new Art(this,f[0],MARK,0),F,Math.min(240,bannerWidth*55/100));
                if(light)((LinearLayout.LayoutParams)alpha.getLayoutParams()).setMargins(dp(16),dp(8),dp(16),dp(4));
                if(f.length==4)alpha.badge(f[1],f[2],"new".equals(f[3]));
                else alpha.badge(Updates.version,"Версия Alpha",false);
                break;
            case "versions":if(releases!=null)releases.title();else Updates.drawTags(this);break;
            case "notes":if(releases!=null)releases.history();else Updates.notes(this);break;
            case "rsHome":new RsHome(this).render(f[1]);break;
            case "wave":hero(f[1],f[2]);break;
            case "modes":
                if(Net.signed()&&!on("offline")){
                    LinearLayout actions=add(body,row(),F,53);inset(actions,17,5);
                    TextView wave=add(actions,button("radio","Новая волна"),0,42,1);wave.setTextSize(14);
                    spacer(actions,8);TextView likes=add(actions,button("tuner","Настроить"),0,42,1);likes.setTextSize(14);likes.setTextColor(PAPER);likes.setBackground(rounded(PANEL,dp(22)));
                    wheel.render();
                    item("stationDashboard","Все волны","Под настроение и занятие","wave");
                    item("discover","Открыть музыку","Чарт, подборки и новые плейлисты","music");
                }
                break;
            case "rsLiked":rsLibrary.liked(f[1]);break;
            case "rsLink":rsLibrary.link(f[1],f[2]);break;
            case "rsFavorites":rsLibrary.artists(f[1],f[2]);break;
            case "pair":if(!blood&&page.equals("collection"))rsLibrary.pair(f);else libraryPair(f);break;
            case "collection":
                FrameLayout box=add(body,new FrameLayout(this),F,112);inset(box,16,4);
                FrameLayout card=layer(box,new FrameLayout(this),F,F,0,0,0);card.setBackground(rounded(PANEL,dp(22)));card.setClipToOutline(true);
                layer(card,new Art(this,"tile",MARK,0),F,F,0,0,0);hit(card,"likes","Мне нравится");
                TextView likedTitle=layer(card,one("Мне нравится",23,800,WHITE),F,34,0,18,21);likedTitle.setPadding(0,0,dp(72),0);likedTitle.setAutoSizeTextTypeUniformWithConfiguration(14,23,1,android.util.TypedValue.COMPLEX_UNIT_SP);
                layer(card,txt("Треков · "+f[1],14,650,WHITE),W,W,0,19,58);
                layer(card,new Art(this,"liked",WHITE,48),86,80,Gravity.RIGHT|Gravity.CENTER_VERTICAL,0,0);break;
            case "tracks":tracks();break;
            case "rsLikeTools":rsLibrary.tools(f[1],listAction(),listFilter());break;
            case "playall":if(entityHero==null)listControls(f[1]);break;
            case "filters":if(blood)tabs();else rsLibrary.tabs();break;
            case "search":searchBar();break;
            case "searchTypes":searchTypes();break;
            case "listTools":browse.tools();break;
            case "performer":new ArtistPage(this,browse.artist).draw(Integer.parseInt(f[1]));break;
            case "logFilter":{
                LinearLayout wrap=add(body,col(),F,60);inset(wrap,16,7);
                LinearLayout group=add(wrap,row(),F,F);inset(group,4,4);group.setBackground(rounded(PANEL,dp(19)));
                for(int i=0;i<2;i++){
                    boolean issues=i==1,active=issuesOnly==issues;
                    TextView option=add(group,one(issues?"Ошибки":"Все события",14,760,active?PAPER:DIM),0,F,1);
                    option.setSelected(active);option.setGravity(Gravity.CENTER);
                    if(active)option.setBackground(rounded(light?WHITE:0xff3d3039,dp(15)));
                    option.setOnClickListener(v->{issuesOnly=issues;changed();});
                }
                break;
            }
            case "logPreview":{
                TextView logs=add(body,txt("Читаем журнал…",12,540,DIM),F,W);inset(logs,16,8);
                logs.setTypeface(Typeface.MONOSPACE);logs.setTextIsSelectable(true);
                Journal.recent(issuesOnly,text->{if(!isDestroyed()&&logs.getParent()==body)logs.setText(text);});
                break;
            }
            case "playlistTools":RsCatalog.tools(this,f[1]);break;
            case "cards":browse.render();break;
            case "playerHead":
                if(blood)now.header(f[1],f[2]);
                else{deck=new RsDeck(this);deck.header(f[1],f[2]);}
                break;
            case "rsPlayer":deck.layout(f);break;
            case "queueHead":deck.queue(f[1],f[2]);break;
            case "playerBody":now.layout(f);break;
            case "trackinfo":if(deck!=null)deck.info(f[1],f[2]);else now.info(f[1],f[2]);break;
            case "timeline":
                if(deck!=null)deck.timeline();
                else{seek=add(body,new SeekBar(this),F,now.slim?30:37);inset(seek,now.slim?16:22,0);}
                seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                    public void onProgressChanged(SeekBar s,int p,boolean user){if(user)left.setText(clock(p));}
                    Track atPress;
                    public void onStartTrackingTouch(SeekBar s){scrubbing=true;atPress=current();}
                    public void onStopTrackingTouch(SeekBar s){
                        if(atPress!=null&&atPress==current())Playback.seek(s.getProgress());
                        endScrub();atPress=null;
                    }
                });
                if(deck!=null)break;
                LinearLayout times=add(body,row(),F,now.slim?17:20);inset(times,now.slim?16:22,0);
                left=add(times,one("",12,750,DIM),0,F,1);right=add(times,one("",12,600,DIM),W,F);break;
            case "transport":if(deck!=null)deck.transport(f[1]);else now.transport(f[1]);break;
            case "extras":if(deck!=null)deck.extras(f);else now.extras(f);break;
            case "related":details.attach();break;
            case "bands":eq();break;case "fps":fps();break;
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
    void hero(String name,String symbol){
        int ww=getResources().getConfiguration().screenWidthDp;
        boolean compact=Net.signed()&&!on("offline");
        int ht=Math.max(261,Math.min(460,getResources().getConfiguration().screenHeightDp*(compact?38:49)/100));
        FrameLayout stage=add(body,new FrameLayout(this),F,ht);
        layer(stage,new Art(this,"hero",MARK,0),F,F,0,0,0);
        LinearLayout l=layer(stage,col(),F,F,Gravity.CENTER,0,0);l.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.CENTER_VERTICAL);
        TextView title=add(l,one("Моя волна",Math.min(53,ww*.133f),800,WHITE),F,W);title.setGravity(Gravity.CENTER);title.setLetterSpacing(-.025f);
        title.setAutoSizeTextTypeUniformWithConfiguration(22,Math.max(23,Math.min(53,Math.round(ww*.133f))),1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        spacer(l,18);
        String action=current()==null&&!Net.signed()&&library.isEmpty()&&!on("offline")?"login":"play";
        Art play=add(l,icon(symbol,action,Playback.playing()?"Пауза":"Играть",0xff22000b,44),89,89);
        play.setBackground(rounded(0xfffff4ee,dp(46)));play.setElevation(dp(6));
        spacer(l,19);
        LinearLayout song=add(l,row(),Math.max(235,Math.min(ww-52,380)),51);song.setBackground(rounded(light?0xcc2f212a:0x752f212a,dp(28)));
        String dest=current()!=null?"player":Net.signed()&&!on("offline")?"tuner":library.isEmpty()?"import":"mix";
        if(current()!=null){
            FrameLayout box=add(song,new FrameLayout(this),47,F);
            ImageView image=layer(box,new CoverView(this),34,34,Gravity.RIGHT|Gravity.CENTER_VERTICAL,0,0);
            artwork(image,current(),135);hit(box,"player","Открыть плеер");
        }else add(song,new Art(this,"wave",WHITE,22),47,F);
        TrackName nameView=new TrackName(this,16,750,WHITE,true);
        hit(nameView,dest,name);add(song,nameView.song(current(),name),0,F,1);
        if(current()==null)add(song,icon(dest.equals("tuner")?"settings":dest.equals("mix")?"shuffle":"plus",dest,name,WHITE,21),47,F);else add(song,heart(true),47,F);
    }
    Art heart(){return heart(false);}
    Art heart(boolean dark){boolean y=current()!=null&&likes.contains(current().id);return icon(y?"liked":"like","like",y?"Убрать из лайков":"Мне нравится",y?(dark?ACCENT:MARK):(dark?WHITE:PAPER),23);}
    void mini(){
        if(!blood){rsMini();return;}
        LinearLayout outer=add(chrome,row(),F,68);inset(outer,11,3);
        FrameLayout panel=add(outer,new FrameLayout(this),F,F);panel.setBackground(rounded(light?0xfff4e3e9:0xff251d23,dp(19)));panel.setClipToOutline(true);
        LinearLayout l=layer(panel,row(),F,F,0,0,0);inset(l,7,5);
        strip=layer(panel,new SeekStrip(this),F,2,Gravity.BOTTOM,0,0);
        Track t=current();LinearLayout summary=add(l,row(),0,F,1);hit(summary,"player","Открыть плеер");
        ImageView cover=add(summary,new CoverView(this),45,45);artwork(cover,t,135);spacer(summary,11);
        LinearLayout lines=add(summary,col(),0,W,1);
        boolean failed=!Playback.error.isEmpty()&&!Playback.playing();
        add(lines,new TrackName(this,15,780,PAPER,false).song(t,t.title),F,23);
        add(lines,one(failed?Playback.error:t.artist,12,540,failed?MARK:DIM),F,19);add(l,heart(),43,F);
        Art a=add(l,icon(Playback.playing()?"pause":"play","play",Playback.playing()?"Пауза":"Играть",PAPER,21),40,40);
        a.setBackground(rounded(light?0xfffffbfc:0xff41333b,dp(25)));
    }
    private void rsMini(){
        if(current()==null)return;
        LinearLayout outer=add(chrome,row(),F,84);outer.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
        outer.setPadding(0,0,0,dp(6));
        int width=Math.min(680,contentWidth()-24);
        add(outer,RsMini.build(this,width,false),width,64);
    }
    void nav(){navigation.draw();}
    void tabs(){
        LinearLayout wrap=add(body,col(),F,60);inset(wrap,16,7);
        LinearLayout group=add(wrap,row(),F,F);inset(group,4,4);group.setBackground(rounded(PANEL,dp(19)));
        for(int i=0;i<2;i++){
            boolean value=i==1,active=savedOnly==value;
            TextView control=add(group,one(value?"Скачанные":"Все",14,760,active?PAPER:DIM),0,F,1);
            control.setGravity(Gravity.CENTER);control.setSelected(active);
            if(active)control.setBackground(rounded(light?WHITE:0xff3d3039,dp(15)));
            control.setOnClickListener(v->{savedOnly=value;positions.remove("likes");draw();});
        }
    }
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
        if(Net.signed()&&!on("offline")&&page.equals("likes")&&!savedOnly){
            add(row,icon("download","saveAll","Скачать всё",DIM,21),43,48);
        }
        add(row,icon("shuffle","random","Перемешать",PAPER,22),44,48);
        spacer(row,5);
        String[] control=listAction();
        Art play=add(row,icon(control[0],control[1],control[2],ON_ACCENT,25),48,48);play.setBackground(primaryFill(dp(25)));
    }
    String[] listAction(){
        String[] source=NowPlaying.origin();Track t=current();
        boolean here=t!=null&&visible.stream().anyMatch(x->x.id.equals(t.id));
        return call("listControl","page",page,"playing",Playback.playing()?1:0,"savedOnly",savedOnly?1:0,
            "filtered",listFilter().isEmpty()?0:1,"containsCurrent",here?1:0,"origin",source[0],"originId",source[1],
            "originOwner",source[2],"kind",browse.entity,"owner",browse.owner,"id",browse.entityId,
            "station",get("station"),"rs",!blood&&browse.hasArtist()?1:0,"wave",get("wave"),"active",t!=null?1:0).split("\t");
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
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            artworkGesture=null;capturedPull=false;
            if(page.equals("player")&&scroll!=null&&!startsInside(seek,event)){
                boolean atTop=scroll.getScrollY()==0;
                boolean onArt=!words.onCover()&&startsInside(albumArt,event)&&!startsInside(header,event);
                if(onArt||!blood&&atTop){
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
                    act(result);return true;
                }
                if(captured)return true;
            }else{
                artworkGesture.move(event);
                if(player&&!blood&&!gestureOrigin.equals("artScrolled")&&scroll.getScrollY()==0){
                    float drag=artworkGesture.drop(event);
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
        if(blood){
            search=add(body,new EditText(this),F,55);search.setHint("Трек, исполнитель или ссылка");inset(search,18,7);
        }else search=searchPanel.bar();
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
    void searchTypes(){
        if(!Net.signed()||on("offline"))return;
        if(!blood)return;
        HorizontalScrollView bar=add(body,new HorizontalScrollView(this),F,56);
        bar.setHorizontalScrollBarEnabled(false);
        LinearLayout buttons=row();bar.addView(buttons);inset(buttons,15,6);
        String[] types={"discover","findArtists","findAlbums","findLists","findShows","findEpisodes"},
            names={"Обзор","Исполнители","Альбомы","Плейлисты","Подкасты","Выпуски"};
        for(int i=0;i<types.length;i++){
            String kind=types[i];TextView chip=add(buttons,button("search",names[i]),W,42);inset(chip,16,2);
            chip.setTextSize(14);chip.setTextColor(PAPER);chip.setBackground(rounded(PANEL,dp(22)));
            if(kind.equals("discover")){
                chip.setBackground(rounded(SELECTED,dp(22)));chip.setTextColor(blood?0xffff7587:MARK);
                chip.setOnClickListener(v->act("discover"));
            }else chip.setOnClickListener(v->browse.browse(kind,query.trim()));
            spacer(buttons,8);
        }
        suggestionBar();
    }
    private void suggestionBar(){
        if(!on("private")){
            HorizontalScrollView suggestions=add(body,new HorizontalScrollView(this),F,42);
            suggestions.setHorizontalScrollBarEnabled(false);
            LinearLayout options=row();inset(options,9,0);suggestions.addView(options);catalog.suggestionList(options);
        }
    }
    void asList(boolean fixedHeader){
        LinearLayout parent=(LinearLayout)scroll.getParent();
        scroll.removeView(body);parent.removeView(scroll);
        if(fixedHeader)add(parent,body,F,W);
        list=add(parent,new Gestures.Songs(this),F,0,1);list.setDivider(null);
        if(!blood)list.setVerticalScrollBarEnabled(false);
        if(!fixedHeader)list.addHeaderView(body,null,false);
    }
    void tracks(){
        if(page.equals("home")||page.equals("collection")){
            for(int i=0;i<visible.size();i++){final int id=i;View line=trackRow(i,null);add(body,line,F,blood?66:76);line.setOnClickListener(v->now.choose(visible,id));}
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
        if(page.equals("queue"))list.setOnItemLongClickListener((p,v,i,id)->{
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
    private LinearLayout trackRow(Track t,LinearLayout l,int n,int rank){
        boolean queuePage=immersiveQueue();
        boolean immersive=queuePage||!blood&&page.equals("player");
        if(l==null){
            l=row();l.setPadding(dp(16),dp(blood?8:12),dp(blood?16:6),dp(blood?8:12));
            if(blood){add(l,new CoverView(this),48,48);spacer(l,11);}
            else{
                boolean listing=n>=0&&page.equals("listing");
                RsRowLead lead=new RsRowLead(this,listing&&browse.entity.equals("album"),rank>0||listing&&browse.entity.equals("chart"));
                add(l,lead,lead.span(),52);
                spacer(l,0);
            }
            LinearLayout labels=add(l,col(),0,W,1);
            add(labels,new TrackName(this,blood?15:16,blood?740:600,PAPER,false).library(),F,23);
            add(labels,one("",blood?13:15,blood?520:490,DIM),F,blood?20:22);
            if(queuePage){
                TextView time=add(l,one("",13,500,0xb3ffffff),W,48);
                time.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
                time.setMinWidth(dp(44));time.setMaxWidth(dp(66));time.setPadding(dp(9),0,dp(10),0);
            }else add(l,new Art(this,"menu",immersive?0xbfffffff:DIM,23),44,48);
        }
        boolean cur=!queuePage&&current()!=null&&current().id.equals(t.id)&&(!"queue".equals(page)||n==index);
        if(blood)artwork((ImageView)l.getChildAt(0),t,135);
        LinearLayout col=(LinearLayout)l.getChildAt(2);
        TrackName title=(TrackName)col.getChildAt(0);title.song(t,t.title);title.setTextColor(immersive?WHITE:cur&&blood?MARK:PAPER);
        if(!blood){
            title.setTypeface(type(cur?810:queuePage?600:540));
            if(cur){
                if(l.getBackground()==null)l.setBackground(new android.graphics.drawable.InsetDrawable(rounded(SELECTED,dp(16)),dp(8),dp(3),dp(8),dp(3)));
            }else if(l.getBackground()!=null)l.setBackground(null);
            RsRowLead lead=(RsRowLead)l.getChildAt(0);lead.bind(t,cur,rank>0?rank-1:n);
            int pad=queuePage?Math.max(0,(contentWidth()-680)/2):0;
            l.setPadding(dp(pad+lead.gutter()),dp(queuePage?6:12),dp(pad+6),dp(queuePage?10:12));
        }
        TextView subtitle=(TextView)col.getChildAt(1);
        boolean podcast=!blood&&n>=0&&page.equals("listing")&&browse.entity.equals("album")&&browse.record!=null&&"Подкаст".equals(browse.record.label);
        String by=podcast?t.episodeDate():t.artist;
        boolean noCredit=!blood&&(by.isEmpty()||n>=0&&page.equals("listing")&&browse.entity.equals("album")
            &&browse.record!=null&&!podcast&&browse.record.credit.equals(t.artist));
        subtitle.setVisibility(noCredit?View.GONE:View.VISIBLE);
        if(immersive)subtitle.setTextColor(queuePage?0xb8ffffff:0x99ffffff);
        if(queuePage){subtitle.setTextSize(14);subtitle.setTypeface(type(400));}
        subtitle.setText(blood&&Offline.saved(t)?"↓  "+by:by);
        View menu=l.getChildAt(3);
        String duration=queuePage&&t.ms>0?clock(t.ms):"";
        if(queuePage)((TextView)menu).setText(duration.isEmpty()?"…":duration);
        menu.setOnClickListener(v->menu(t,n));menu.setFocusable(false);
        menu.setContentDescription("Ещё · "+t.title+(duration.isEmpty()?"":" · "+duration));
        return l;
    }
}

