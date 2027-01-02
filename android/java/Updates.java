package app.local.yandexmusicbld;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.*;
import java.util.*;
import java.io.*;
import java.security.*;
import javax.net.ssl.HttpsURLConnection;
import java.lang.ref.WeakReference;
import java.util.concurrent.TimeUnit;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class Updates {
    private static final String CHANNEL="ExtraTools/YandexMusicBLD";
    private static final String FEED="https://api.github.com/repos/"+CHANNEL+"/releases?per_page=100";
    private static final String DOWNLOAD="https://github.com/"+CHANNEL+"/releases/download/";
    static final int NOTICE=38,JOB=104;
    static String message="";
    static volatile boolean checking,staging,cancellable,cancelled,automaticStage;
    private static long networkAt;
    static String version="0.2.1.2",verifiedVersion="";
    private static volatile int installedCode;
    private static String installedName;
    private static volatile String verifiedDigest="";
    private static volatile long verifiedCode;
    private static volatile MediaRequest download;
    private static String installing="";
    static volatile int percent;
    static boolean checked,failed;
    // The pinned release header already announces successful checks, transfers
    // and installs. Preserve every other detail, even with an update available.
    static boolean showDetail(){
        if(staging||message.isEmpty())return false;
        if(failed)return true;
        if(next!=null&&message.equals("Доступна версия "+ReleaseDigits.label(next.version)))return false;
        if(ready()&&message.equals("Можно установить "+ReleaseDigits.label(verifiedVersion)))return false;
        return !message.equals("Установлена последняя версия");
    }
    static boolean ready(){return !verifiedVersion.isEmpty()&&!verifiedDigest.isEmpty()&&(next==null||verifiedCode>=next.code);}
    static String transferLabel(){
        if(cancellable)return "Загрузка · "+percent+"%";
        return message.isEmpty()?"Проверяем файл…":message;
    }
    static String releaseLabel(boolean available){
        if(checking)return "Проверяем обновления…";
        if(staging)return transferLabel();
        if(ready())return "К установке · сборка "+verifiedCode;
        if(failed)return "Проверка не удалась";
        if(available&&next!=null)return "Доступна сборка "+next.code;
        String state=checked?"Актуально":"На устройстве";
        int code=build();
        return code>0?state+" · сборка "+code:state;
    }
    static void cancel(){
        if(!cancellable)return;
        cancelled=true;
        MediaRequest client=download;
        if(client!=null)client.cancel();
    }
    static void resetPrepared(){
        verifiedCode=0;verifiedVersion="";verifiedDigest="";installing="";
        prefs.edit().remove("verifiedVersion").remove("verifiedDigest").remove("verifiedCode").apply();
    }
    private static void guard()throws InterruptedIOException{
        if(cancelled||cancellable&&on("offline")){cancelled=true;throw new InterruptedIOException();}
        if(automaticStage){
            long now=SystemClock.elapsedRealtime();
            if(now>=networkAt){
                networkAt=now+350;
                if(!on("checks")||!on("autoStage")||on("offline")||!unmeteredWifi()){
                    cancelled=true;throw new InterruptedIOException();
                }
            }
        }
    }
    private static void progress(int current,int total){
        int share=total==0?0:(int)((long)current*100/total);
        if(share<percent+2&&share!=100)return;
        percent=share;
        Net.ui.post(()->{
            if(staging&&cancellable&&!cancelled){
                message="Загрузка · "+share+" %";
                Main screen=host.get();
                if(screen!=null&&screen.active&&screen.page.equals("updates")){
                    if(screen.releases!=null)screen.releases.progress(share);else updatePart(UI_RELEASES);
                }
            }
        });
    }
    static WeakReference<Main> host=new WeakReference<>(null);
    static final List<Release> entries=new ArrayList<>();
    static Release next;
    static int selected=-1;
    static final class Release {
        String version,tag,apkDigest,patchDigest,notes;
        final String platform;
        private static String scope(String[] cells,int index){
            if(cells.length<=index)return "android";
            String name=cells[index];
            return "pc".equals(name)||"all".equals(name)?name:"android";
        }
        int code,bytes,delta;
        boolean available;
        // A manual selection is tied to this exact published build. Do not
        // change the automatic download policy or carry it over to a new tag.
        private Boolean picked;
        boolean choice(){return available&&bytes>0&&delta>0&&delta<bytes&&code==build()+1&&patchDigest.length()==64;}
        void pick(boolean patch){if(choice())picked=patch;}
        boolean usePatch(boolean manual){
            if(!choice())return false;
            boolean custom=manual&&picked!=null;
            return "patch".equals(call("updateFile","apk",bytes,"patch",delta,"picked",custom&&picked?1:0,
                "full",custom?!picked?1:0:on("fullUpdate")?1:0));
        }
        Release(String version,int code,String notes){
            this(version,code,notes,"android");
        }
        Release(String version,int code,String notes,String platform){
            this.version=version;this.code=code;this.notes=notes;this.platform=platform;
            tag=apkDigest=patchDigest="";
        }
        Release(String[] a){
            available=a[0].equals("upgrade");version=a[1];code=Integer.parseInt(a[2]);tag=a[3];
            bytes=Integer.parseInt(a[4]);apkDigest=a[5].substring(7);
            delta=Integer.parseInt(a[6]);patchDigest=delta>0?a[7].substring(7):"";
            notes=a[8];platform=scope(a,9);
        }
    }
    static long codeOf(PackageInfo info){
        return Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
    }
    private static android.content.pm.Signature[] signers(PackageInfo info){
        if(Build.VERSION.SDK_INT<28)return info.signatures;
        return info.signingInfo==null?null:info.signingInfo.getApkContentsSigners();
    }
    static boolean sameSigner(PackageInfo a,PackageInfo b){
        android.content.pm.Signature[] ours=signers(a),theirs=signers(b);
        return ours!=null&&theirs!=null&&ours.length==1&&theirs.length==1&&ours[0]!=null&&ours[0].equals(theirs[0]);
    }
    // Package replacement restarts the process. Cache only a successful read,
    // never a failed lookup or the mutable version shown in the update screen.
    private static synchronized void readInstalled(){
        if(installedCode!=0)return;
        try{
            PackageInfo info=app.getPackageManager().getPackageInfo(app.getPackageName(),0);
            installedName=info.versionName;
            installedCode=Math.toIntExact(codeOf(info));
        }catch(PackageManager.NameNotFoundException|ArithmeticException ignored){}
    }
    static int build(){
        if(installedCode==0)readInstalled();
        return installedCode;
    }
    static String name(){
        if(installedCode==0)readInstalled();
        return installedName==null?version:installedName;
    }
    static List<Release> parse(String json)throws IOException{
        UpdateMirror.document(json,'[');
        String raw=call("releases","build",build(),"version",name(),"platforms",1,"json",json);
        if("!malformed".equals(raw))throw new IOException();
        Map<String,Release> unique=new HashMap<>();
        for(String row:raw.split("\n")){
            String[] cells=row.split("\t",-1);
            if(cells.length!=9&&cells.length!=10)continue;
            Release r=new Release(cells);Release old=unique.get(r.version);
            if(old==null||old.code<r.code)unique.put(r.version,r);
        }
        List<Release> list=new ArrayList<>(unique.values());list.sort((a,b)->Integer.compare(b.code,a.code));
        return list;
    }
    private static final LinkedHashMap<String,Release> bundled=new LinkedHashMap<>();
    private static void readBundled(){
        // Reading the notes must not hold the lock used by readInstalled().
        synchronized(bundled){
            if(!bundled.isEmpty())return;
            try(BufferedReader in=new BufferedReader(new InputStreamReader(app.getAssets().open("release-notes.txt"),java.nio.charset.StandardCharsets.UTF_8))){
                int current=build();
                String row;
                while((row=in.readLine())!=null){
                    String[] parts=row.split("\t",-1);
                    if(parts.length!=3&&parts.length!=4)continue;
                    int code=Integer.parseInt(parts[1]);
                    if(code<=current&&!parts[2].isEmpty())bundled.put(parts[0],new Release(parts[0],code,parts[2],Release.scope(parts,3)));
                }
            }catch(IOException|NumberFormatException failure){Journal.event("release_notes_missing",0);}
        }
    }
    static void set(List<Release> rows){
        readBundled();
        Map<String,Release> all=new LinkedHashMap<>(bundled);
        for(Release r:rows){
            // Local notes survive an API outage or an edited/removed older tag.
            // A second publication of a version cannot introduce a duplicate.
            if(r.available||!all.containsKey(r.version))all.put(r.version,r);
        }
        entries.clear();entries.addAll(all.values());
        entries.sort((a,b)->Integer.compare(b.code,a.code));
        next=null;selected=-1;
        for(Release r:entries)if(r.available){next=r;selected=entries.indexOf(r);break;}
    }
    // The local feed can contain up to 100 releases. Do asset I/O and
    // parsing alongside the library restore, before the first screen binds.
    private static SharedPreferences historyFile;
    private static synchronized SharedPreferences historyFile(){
        if(historyFile==null)historyFile=LargePreferences.split(prefs,app.getSharedPreferences("bld-releases",0),false,"");
        return historyFile;
    }
    static List<Release> readHistory(){
        try{
            readBundled();
            String saved=historyFile().getString("releaseRows","");
            return saved.isEmpty()?Collections.emptyList():parse(saved);
        }catch(Exception e){
            Journal.event("release_cache_invalid",0);return Collections.emptyList();
        }
    }
    static void acceptHistory(List<Release> rows){
        version=name();
        // An update job can finish its live request during a cold launch.
        if(entries.isEmpty())set(rows);
    }
    private static volatile int installedAccent;
    static int[] titleTiles(String number,boolean pending){
        // Never consume the previous version when just checking for an
        // update, opening a downloaded APK, or cancelling an installation.
        int diff=pending?ReleaseDigits.changes(ReleaseDigits.titleNumber(version),number):0;
        return ReleaseDigits.tiles(number,diff!=0?diff:installedAccent,diff!=0);
    }
    private static void rememberInstalled(){
        if(installedCode<=0)return;
        String now=ReleaseDigits.titleNumber(version);
        if(now.isEmpty())return;
        String prior=get("releaseBase");
        installedAccent=ReleaseDigits.mask(prior,now,number("releaseAccent",0));
        if(!prior.equals(now))prefs.edit().putString("releaseBase",now)
            .putString("releaseAccent",Integer.toString(installedAccent)).apply();
    }
    private static boolean acceptsVersion(String installed,String candidate){
        return installed!=null&&candidate!=null&&"yes".equals(call("acceptVersion","version",installed,"file",candidate));
    }
    static void restorePrepared(){
        // A failed library restore can skip acceptHistory() entirely.
        version=name();
        rememberInstalled();
        if(installedCode<=0)return;
        int code=number("verifiedCode",0);
        // An external install can advance the version past a cached APK
        // even when that APK still has a higher Android build number.
        if(code>installedCode){
            String candidate=get("verifiedVersion");
            if(acceptsVersion(installedName,candidate)&&new File(app.getCacheDir(),"verified.apk").isFile()){
                verifiedCode=code;verifiedVersion=candidate;verifiedDigest=get("verifiedDigest");
                return;
            }
        }
        if(!get("verifiedDigest").isEmpty())resetPrepared();
    }
    // Main thread only. A scheduled job can be reading the cache when
    // the Activity opens. Reserve the automatic check for that job only.
    private static JobParameters restoringJob;
    private static boolean openPending;
    private static boolean releaseRestore(JobParameters job){
        if(restoringJob!=job)return false;
        restoringJob=null;return true;
    }
    // A cold job may be stopped or lose eligibility after onOpen yielded
    // to it. Only retry the foreground request while its UI is active.
    private static void retryOpen(){
        if(!openPending)return;
        openPending=false;
        Main main=host.get();
        if(main!=null&&main.active)onOpen();
    }
    static void stopRestore(JobParameters job){
        if(releaseRestore(job))retryOpen();
    }
    static boolean restore(JobParameters job,java.util.function.Consumer<Boolean> done){
        restorePrepared();
        if(!entries.isEmpty()){done.accept(true);return true;}
        Runnable read=()->{
            List<Release> rows=readHistory();
            Net.ui.post(()->{
                boolean reserved=releaseRestore(job);
                if(reserved)acceptHistory(rows);
                done.accept(reserved);
                if(reserved)retryOpen();
            });
        };
        try{Net.io.execute(read);}
        catch(java.util.concurrent.RejectedExecutionException unavailable){return false;}
        // The posted callback cannot run until this main-thread call returns.
        // A rejected submission therefore never leaves a reservation.
        restoringJob=job;
        return true;
    }
    static void onOpen(){
        if(!on("checkOnOpen")||on("offline")||checking||staging)return;
        if(restoringJob!=null){openPending=true;return;}
        String decision=call("checkOnOpen","checkOnOpen",1,"updateWifi",get("updateWifi"),
            "wifi",Net.transport()==2?1:0,"last",get("lastCheck"),"now",System.currentTimeMillis()/1000);
        if("check".equals(decision))check(true,()->{if(checked&&on("checkOnOpen"))notifyRelease();});
    }
    static UpdateMirror mirror(){
        return UpdateMirror.paired(app.getString(R.string.diagnostics_host),app.getString(R.string.diagnostics_pair),
            url->(HttpsURLConnection)url.openConnection());
    }
    private static UpdateMirror.Feed<List<Release>> releases(UpdateMirror site)throws Exception{
        Net.guard();
        HttpsURLConnection cn=site==null?Net.publicData(FEED):site.open(UpdateMirror.RELEASES);
        return UpdateMirror.feed(cn,3072000,()->on("offline"),raw->{
            List<Release> list=parse(raw);
            if(list.isEmpty())throw new IOException("Empty release feed");
            return list;
        });
    }
    private static boolean secondOpinion(UpdateMirror.Feed<List<Release>> feed,boolean manual){
        // A still-valid mirror can be one hotfix behind during a rollout.
        // Query both on demand. A fresh automatic check uses only the VPS.
        return manual||feed.value.get(0).code<build()||feed.stale(System.currentTimeMillis());
    }
    static boolean keepMirror(UpdateMirror.Feed<List<Release>> primary,UpdateMirror.Feed<List<Release>> backup){
        int a=0,b=0;
        for(Release r:primary.value)if(r.available){a=r.code;break;}
        for(Release r:backup.value)if(r.available){b=r.code;break;}
        // Never mix an APK/patch descriptor from one feed with a digest
        // from the other. On equal eligible builds the primary wins.
        if(a!=0||b!=0)return a>=b;
        return primary.value.get(0).code>backup.value.get(0).code;
    }
    static void check(boolean automatic,Runnable after){
        if(checking||staging||on("offline")){
            if(!automatic&&on("offline")){message="Офлайн-режим включён";updatePart(UI_RELEASES);}
            if(after!=null)after.run();return;
        }
        // A manual check can finish before the pending cache read returns.
        openPending=false;
        if(!automatic)restoringJob=null;
        put("lastCheck",String.valueOf(System.currentTimeMillis()/1000));
        long began=Journal.now();
        checking=true;checked=false;failed=false;Journal.event("update_start",automatic?1:0);
        if(!automatic){message="";if(host.get()!=null)host.get().showReleaseHeader();updatePart(UI_RELEASES);}
        Net.io.execute(()->{
            try{
                UpdateMirror.Feed<List<Release>> feed=UpdateMirror.prefer(mirror(),()->on("offline"),
                    Updates::releases,first->secondOpinion(first,!automatic),Updates::keepMirror);
                List<Release> list=feed.value;
                String raw=feed.raw;
                Net.ui.post(()->{
                    if(on("offline")){message="Офлайн-режим включён";finishCheck(after);return;}
                    set(list);checked=!list.isEmpty();
                    Journal.event("update_result",list.size(),Journal.span(began).n("available",next==null?0:next.code));
                    // A large successful response supersedes the older feed,
                    // even if only bundled notes can be kept for offline use.
                    if(raw.length()<=300000)historyFile().edit().putString("releaseRows",raw).apply();
                    else historyFile().edit().remove("releaseRows").apply();
                    message=next!=null?"Доступна версия "+ReleaseDigits.label(next.version):list.isEmpty()?"В канале пока нет сборок":"Установлена последняя версия";

                    finishCheck(after);
                });
            }catch(Exception e){
                Journal.error("update_error","check",e,began);
                String hint=e instanceof Net.Status&&((Net.Status)e).code==404?
                    "Канал обновлений недоступен. Можно обновить из файла.":Net.explain(e);
                Net.ui.post(()->{failed=true;message=hint;finishCheck(after);});
            }
        });
    }
    private static void finishCheck(Runnable after){
        checking=false;updatePart(UI_RELEASES);
        if(after!=null)after.run();
    }
    static boolean unmeteredWifi(){
        ConnectivityManager manager=app.getSystemService(ConnectivityManager.class);
        return Net.transport()==2&&!manager.isActiveNetworkMetered();
    }
    static void background(Runnable after){
        BatteryManager battery=app.getSystemService(BatteryManager.class);
        int level=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean low=!battery.isCharging()&&level>=0&&level<=15;
        String action=call("backgroundRelease","checks",get("checks"),"checked",checked?1:0,"autoStage",get("autoStage"),
            "available",next==null?0:1,"offline",get("offline"),"ready",ready()?1:0,
            "wifi",Net.transport()==2?1:0,"metered",unmeteredWifi()?0:1,"lowBattery",low?1:0);
        if("prepare".equals(action)&&!checking&&!staging&&next!=null&&!on("offline")){
            start(null,after);
        }else{
            if(!"skip".equals(action))notifyRelease();
            after.run();
        }
    }
    static void notifyRelease(){
        if(next!=null&&on("alerts")&&(on("checks")||on("checkOnOpen"))&&!next.version.equals(get("announcedBuild")))notifyVersion(next.version);
    }
    static void notifyVersion(String version){
        try{
            NotificationManager m=app.getSystemService(NotificationManager.class);
            if(!m.areNotificationsEnabled())return;
            m.createNotificationChannel(new NotificationChannel("releases","Новые версии BLD",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent show=PendingIntent.getActivity(app,NOTICE,new Intent(app,Main.class).setAction("updates"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            m.notify(NOTICE,new Notification.Builder(app,"releases").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("YandexMusicBLD "+ReleaseDigits.label(version)).setContentText(ready()?"Обновление загружено. Подтверди установку":"Посмотри, что изменилось в BLD").setAutoCancel(true).setContentIntent(show).build());
            put("announcedBuild",version);
        }catch(Exception e){Journal.event("update_notification",0);}
    }
    static void schedule(){
        JobScheduler js=app.getSystemService(JobScheduler.class);
        if(!on("checks")){js.cancel(JOB);return;}
        JobInfo j=new JobInfo.Builder(JOB,new ComponentName(app,UpdateJob.class))
            .setRequiredNetworkType(on("updateWifi")?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(TimeUnit.HOURS.toMillis(6)).setPersisted(false).build();
        try{js.schedule(j);}catch(RuntimeException e){Journal.event("update_schedule_failed",0);}
    }
    static void action(Main main,String command,String title){
        if(main.releases!=null)title=main.releases.dock(command,title);
        if("check".equals(command))title=failed?"Повторить проверку":"Проверить обновления";
        LinearLayout wrap=main.releases!=null?main.releases.actionRow():main.add(main.dock,main.row(),F,W);
        int height=main.releases==null?52:main.releases.actionHeight();
        boolean quiet=("busy".equals(command)||"cancelUpdate".equals(command));
        LinearLayout button=main.add(wrap,main.row(),0,height,1);
        button.setBackground(quiet?rounded(light?0xfff0f0f4:0xff17171b,dp(height*.5f)):primaryFill(dp(height*.5f)));
        button.setGravity(Gravity.CENTER);
        if(!"busy".equals(command))main.hit(button,command,title);
        int font=quiet?16:19;
        TextView label=main.add(button,main.one(title,font,800,quiet?("busy".equals(command)?DIM:PAPER):ON_ACCENT),F,F);
        main.inset(label,10,0);label.setGravity(Gravity.CENTER);
        label.setAutoSizeTextTypeUniformWithConfiguration(11,font,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
    }
    private static void fetch(UpdateMirror site,String path,int len,String sha,File file)throws Exception{
        guard();percent=0;
        if(len<=0||len>UpdatePatch.MAX_APK||sha.length()!=64)throw new IOException();
        // A stopped transfer must also release a GitHub connection that is
        // still waiting for its headers. Keep cancellation off the API pool.
        MediaRequest request=new MediaRequest();
        download=request;
        try{
            request.open(()->{
                guard();
                HttpsURLConnection cn=site==null?Net.publicData(DOWNLOAD+path):site.open("files/"+path);
                try{MediaRequest.watch(cn);}
                catch(InterruptedIOException stopped){MediaRequest.release(cn);throw stopped;}
                UpdateMirror.file(cn,file,len,sha,Updates::guard,bytes->progress(bytes,len));
                return null;
            });
        }finally{download=null;}
    }
    static String toHex(byte[] b){return UpdateMirror.hex(b);}
    private static File rebuild(File patch,File apk)throws Exception{
        try(InputStream in=new FileInputStream(patch);FileOutputStream dest=new FileOutputStream(apk)){
            UpdatePatch.apply(new File(app.getApplicationInfo().sourceDir),build(),in,dest);dest.getFD().sync();
        }
        return apk;
    }
    private static final class Verified {
        final String version,digest;
        final int code;
        Verified(String version,String digest,int code){this.version=version;this.digest=digest;this.code=code;}
    }
    private static Verified verify(File ready,Release release)throws Exception{
        guard();
        PackageManager pm=app.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo installed=pm.getPackageInfo(app.getPackageName(),flags);
        PackageInfo archive=pm.getPackageArchiveInfo(ready.getAbsolutePath(),flags);
        if(archive==null||!app.getPackageName().equals(archive.packageName)||codeOf(archive)<=codeOf(installed)
            ||archive.applicationInfo==null||!sameSigner(installed,archive)
            ||(archive.applicationInfo.flags&(ApplicationInfo.FLAG_DEBUGGABLE|ApplicationInfo.FLAG_TEST_ONLY))!=0
            ||!acceptsVersion(installed.versionName,archive.versionName)
            ||(release!=null&&(codeOf(archive)!=release.code||!release.version.equals(archive.versionName))))
            throw new SecurityException();
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(ready)){
            byte[] data=new byte[65536];int n;while((n=in.read(data))!=-1){guard();hash.update(data,0,n);}
        }
        String digest=toHex(hash.digest());
        if(release!=null&&(ready.length()!=release.bytes||!digest.equals(release.apkDigest)))throw new IOException("integrity");
        return new Verified(archive.versionName,digest,Math.toIntExact(codeOf(archive)));
    }
    private static Verified remote(Release release,File apk,File tmp,boolean usePatch)throws Exception{
        UpdateMirror site=mirror();
        String origin=release.tag+"/YandexMusicBLD-";
        if(usePatch)try{
            return UpdateMirror.prefer(site,()->cancelled||on("offline"),source->{
                fetch(source,origin+build()+"-to-"+release.code+".ympatch",release.delta,release.patchDigest,tmp);
                guard();
                return verify(rebuild(tmp,apk),release);
            },unused->false);
        }catch(Exception ex){guard();Journal.event("update_patch_fallback",release.code);}
        return UpdateMirror.prefer(site,()->cancelled||on("offline"),source->{
            fetch(source,origin+release.version+"-arm64-v8a.apk",release.bytes,release.apkDigest,apk);
            return verify(apk,release);
        },unused->false);
    }
    static final int PICK_ANY=88,PICK_APK=190,PICK_PATCH=191;
    static boolean isPicker(int kind){return kind==PICK_ANY||kind==PICK_APK||kind==PICK_PATCH;}
    static Intent fileIntent(int kind){
        // Document providers disagree about the MIME type for .ympatch.
        // Match it by content instead of hiding valid files in the picker.
        return new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType(kind==PICK_APK?"application/vnd.android.package-archive":"*/*")
            .addCategory(Intent.CATEGORY_OPENABLE);
    }
    static boolean expectedFile(int kind,int magic){
        return magic==0x594d5031&&(kind==PICK_PATCH||kind==PICK_ANY)||
               magic==0x504b0304&&(kind==PICK_APK||kind==PICK_ANY);
    }
    private static final class FileMismatch extends IOException{}
    private static final class LocalPatchFailure extends IOException{}
    private static File local(Uri uri,File apk,File tmp,int kind)throws Exception{
        try(InputStream in=app.getContentResolver().openInputStream(uri);FileOutputStream dest=new FileOutputStream(tmp)){
            if(in==null)throw new IOException();byte[] buf=new byte[65536];int n,bytes=0;
            while((n=in.read(buf))!=-1){bytes+=n;if(bytes>UpdatePatch.MAX_APK)throw new IOException();dest.write(buf,0,n);}
        }
        int magic;try(DataInputStream s=new DataInputStream(new FileInputStream(tmp))){magic=s.readInt();}
        if(!expectedFile(kind,magic))throw new FileMismatch();
        if(magic==0x594d5031){
            try{return rebuild(tmp,apk);}
            catch(IOException failure){throw new LocalPatchFailure();}
        }
        if(!tmp.renameTo(apk))throw new IOException();
        return apk;
    }
    static void start(Uri uri){start(uri,null);}
    static void fromFile(Uri uri,int kind){
        if(uri!=null&&isPicker(kind))start(uri,null,kind);
    }
    private static void start(Uri uri,Runnable after){start(uri,after,PICK_ANY);}
    private static void start(Uri uri,Runnable after,int kind){
        if(staging||checking){if(after!=null)after.run();return;}
        final Release release=uri==null?next:null;
        if(release==null&&uri==null){if(after!=null)after.run();return;}
        if(release!=null&&on("offline")){message="Для обновления нужна сеть";updatePart(UI_RELEASES);if(after!=null)after.run();return;}
        long began=Journal.now();
        Journal.operation("update_fetch",uri==null?"remote":"file",release==null?0:release.code);
        final boolean usePatch=release!=null&&release.usePatch(after==null);
        automaticStage=after!=null;networkAt=0;percent=0;
        failed=false;cancelled=false;cancellable=uri==null;staging=true;
        message=uri==null?"Загрузка обновления":"Проверяем файл обновления";updatePart(UI_RELEASES);
        Net.io.execute(()->{
            File apk=new File(app.getCacheDir(),"update.apk"),tmp=new File(app.getCacheDir(),"import.tmp");
            try{
                Verified result=uri==null?remote(release,apk,tmp,usePatch):verify(local(uri,apk,tmp,kind),null);
                String version=result.version,fingerprint=result.digest;
                int code=result.code;guard();cancellable=false;
                File staged=new File(app.getCacheDir(),"verified.apk");
                if(!apk.renameTo(staged))throw new IOException();
                Journal.event("update_verified",code,Journal.span(began).n("bytes",staged.length()));
                Net.ui.post(()->{
                    verifiedCode=code;verifiedDigest=fingerprint;verifiedVersion=version;
                    prefs.edit().putString("verifiedCode",String.valueOf(code)).putString("verifiedDigest",fingerprint).putString("verifiedVersion",version).apply();
                    staging=false;automaticStage=false;Main activity=host.get();
                    message="Можно установить "+ReleaseDigits.label(version);updatePart(UI_RELEASES);
                    if(after!=null){notifyRelease();after.run();}
                    else if(activity!=null&&activity.active&&activity.page.equals("updates"))confirm(activity,staged,version);
                });
            }catch(Exception ex){
                if(cancelled)Journal.event("update_cancel",Journal.elapsed(began));
                else Journal.error("update_error","verify",ex,began);
                String reason=cancelled?"Загрузка отменена":ex instanceof FileMismatch?
                    (kind==PICK_APK?"Выбери установочный файл APK":kind==PICK_PATCH?"Выбери патч .ympatch":"Нужен APK или патч BLD"):
                    ex instanceof LocalPatchFailure?"Не удалось применить патч. Выбери патч для установленной сборки или полный APK":
                    ex instanceof SecurityException?"Нужна более новая сборка BLD с той же подписью":"Проверка файла не прошла";
                Net.ui.post(()->{cancellable=false;staging=false;automaticStage=false;message=reason;updatePart(UI_RELEASES);
                    if(after!=null){if(!cancelled)notifyRelease();after.run();}
                });
            }finally{apk.delete();tmp.delete();}
        });
    }
    static void confirmReady(Main activity){
        File f=new File(app.getCacheDir(),"verified.apk");
        if(!ready()||!f.isFile()){resetPrepared();message="Проверь обновления ещё раз";updatePart(UI_RELEASES);return;}
        confirm(activity,f,verifiedVersion);
    }
    static void confirm(Main activity,File apk,String version){
        final long code=verifiedCode;
        final String digest=verifiedDigest;
        boolean rebuild=version.equals(name());
        String target=rebuild?"сборки "+code:ReleaseDigits.label(version);
        String installed=rebuild?"Сейчас установлена сборка "+build()+" версии "+ReleaseDigits.label(version)+". ":"";
        new RsPrompt(activity).setTitle("Обновить BLD до "+target+"?").setMessage(installed+
            "Подпись совпадает. Приложение закроется на время установки. Android может запросить дополнительное подтверждение.")
            .setPositiveButton("Установить",(dialog,i)->{
                // Two signed builds can share the same displayed version.
                if(code!=verifiedCode||!digest.equals(verifiedDigest)||!version.equals(verifiedVersion))return;
                installing=digest;
                if(!activity.getPackageManager().canRequestPackageInstalls()){
                    try{activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+app.getPackageName())),89);}
                    catch(ActivityNotFoundException|SecurityException e){installing="";activity.toast("Открой разрешения BLD в настройках");}
                }else install(apk);
            }).setNegativeButton("Позже",null).show();
    }
    static void afterPermission(Main screen){
        if(!screen.getPackageManager().canRequestPackageInstalls()){
            installing="";screen.toast("Нет разрешения на установку");return;
        }
        if(!ready()){installing="";return;}
        if(installing.isEmpty())confirm(screen,new File(screen.getCacheDir(),"verified.apk"),verifiedVersion);
        else install(new File(screen.getCacheDir(),"verified.apk"));
    }
    static void install(File apk){
        if(!apk.isFile()||staging||!app.getPackageManager().canRequestPackageInstalls()||installing.isEmpty()||!installing.equals(verifiedDigest))return;
        final String expected=installing;installing="";
        failed=false;staging=true;cancellable=false;message="Передаём обновление Android";updatePart(UI_RELEASES);
        Net.io.execute(()->{
            PackageInstaller pi=app.getPackageManager().getPackageInstaller();int id=-1;
            try{
                PackageInstaller.SessionParams sp=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(app.getPackageName());sp.setSize(apk.length());
                if(Build.VERSION.SDK_INT>=31)sp.setRequireUserAction(on("seamless")?PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED:PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                id=pi.createSession(sp);
                try(PackageInstaller.Session s=pi.openSession(id);InputStream in=new FileInputStream(apk)){
                    try(OutputStream out=s.openWrite("base.apk",0,apk.length())){
                        MessageDigest digest=MessageDigest.getInstance("SHA-256");
                        int n;byte[] buf=new byte[65536];while((n=in.read(buf))!=-1){out.write(buf,0,n);digest.update(buf,0,n);}s.fsync(out);
                        if(!expected.equals(toHex(digest.digest())))throw new SecurityException();
                    }
                    Main scope=host.get();
                    if(scope==null||!scope.active)throw new IOException();
                    int flags=PendingIntent.FLAG_UPDATE_CURRENT;
                    if(Build.VERSION.SDK_INT>=31)flags|=PendingIntent.FLAG_MUTABLE;
                    Intent r=new Intent(app,InstallResult.class).setAction(app.getPackageName()+".STATUS");
                    s.commit(PendingIntent.getBroadcast(app,id,r,flags).getIntentSender());
                }
            }catch(Exception e){
                if(id>=0)try{pi.abandonSession(id);}catch(Exception ignored){}
                Net.ui.post(()->{message="Не удалось передать файл Android";updatePart(UI_RELEASES);});
            }finally{Net.ui.post(()->{staging=false;updatePart(UI_RELEASES);});}
        });
    }
}
