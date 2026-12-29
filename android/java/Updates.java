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
    static String version="0.1.0",verifiedVersion="";
    private static volatile String verifiedDigest="";
    private static volatile long verifiedCode;
    private static volatile HttpsURLConnection download;
    private static String installing="";
    static volatile int percent;
    static boolean checked,failed;
    static long spinEnd;
    // The pinned release header already announces successful checks, transfers
    // and installs. Preserve every other detail, even with an update available.
    static boolean showDetail(){
        if(staging||message.isEmpty())return false;
        if(failed)return true;
        if(next!=null&&message.equals("Доступна версия "+next.version))return false;
        if(ready()&&message.equals("Можно установить "+verifiedVersion))return false;
        return !message.equals("Установлена последняя версия");
    }
    static boolean ready(){return !verifiedVersion.isEmpty()&&!verifiedDigest.isEmpty()&&(next==null||verifiedCode>=next.code);}
    static void cancel(){
        if(!cancellable)return;
        cancelled=true;
        HttpsURLConnection client=download;
        if(client!=null)Net.io.execute(client::disconnect);
    }
    static void resetPrepared(){
        verifiedCode=0;verifiedVersion="";verifiedDigest="";installing="";
        prefs.edit().remove("verifiedVersion").remove("verifiedDigest").remove("verifiedCode").apply();
    }
    private static void guard()throws InterruptedIOException{
        if(cancelled)throw new InterruptedIOException();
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
                    if(screen.releases!=null)screen.releases.progress(share);else update();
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
            this.version=version;this.code=code;this.notes=notes;
            tag=apkDigest=patchDigest="";
        }
        Release(String[] a){
            available=a[0].equals("upgrade");version=a[1];code=Integer.parseInt(a[2]);tag=a[3];
            bytes=Integer.parseInt(a[4]);apkDigest=a[5].substring(7);
            delta=Integer.parseInt(a[6]);patchDigest=delta>0?a[7].substring(7):"";
            notes=a[8];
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
    static int build(){
        try{return Math.toIntExact(codeOf(app.getPackageManager().getPackageInfo(app.getPackageName(),0)));}
        catch(Exception e){return 0;}
    }
    static String name(){
        try{return app.getPackageManager().getPackageInfo(app.getPackageName(),0).versionName;}
        catch(Exception e){return "0.1.0";}
    }
    static List<Release> parse(String json)throws IOException{
        String raw=call("releases","build",build(),"version",name(),"json",json);
        if("!malformed".equals(raw))throw new IOException();
        Map<String,Release> unique=new HashMap<>();
        for(String row:raw.split("\n")){
            String[] cells=row.split("\t",-1);
            if(cells.length!=9)continue;
            Release r=new Release(cells);Release old=unique.get(r.version);
            if(old==null||old.code<r.code)unique.put(r.version,r);
        }
        List<Release> list=new ArrayList<>(unique.values());list.sort((a,b)->Integer.compare(b.code,a.code));
        return list;
    }
    private static final LinkedHashMap<String,Release> bundled=new LinkedHashMap<>();
    private static void readBundled(){
        if(!bundled.isEmpty())return;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(app.getAssets().open("release-notes.txt"),java.nio.charset.StandardCharsets.UTF_8))){
            int current=build();
            String row;
            while((row=in.readLine())!=null){
                String[] parts=row.split("\t",-1);
                if(parts.length!=3)continue;
                int code=Integer.parseInt(parts[1]);
                if(code<=current&&!parts[2].isEmpty())bundled.put(parts[0],new Release(parts[0],code,parts[2]));
            }
        }catch(IOException|NumberFormatException failure){Journal.event("release_notes_missing",0);}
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
    static void restore(){
        version=name();
        if(number("verifiedCode",0)>build()&&new File(app.getCacheDir(),"verified.apk").isFile()){
            verifiedCode=number("verifiedCode",0);verifiedVersion=get("verifiedVersion");verifiedDigest=get("verifiedDigest");
        }else if(!get("verifiedDigest").isEmpty())resetPrepared();
        if(!entries.isEmpty())return;
        String saved=get("releaseRows");
        try{set(saved.isEmpty()?Collections.emptyList():parse(saved));}
        catch(Exception e){set(Collections.emptyList());Journal.event("release_cache_invalid",0);}
    }
    static void onOpen(){
        if(!on("checkOnOpen")||on("offline")||checking||staging)return;
        String decision=call("checkOnOpen","checkOnOpen",1,"updateWifi",get("updateWifi"),
            "wifi",Net.transport()==2?1:0,"last",get("lastCheck"),"now",System.currentTimeMillis()/1000);
        if("check".equals(decision))check(true,()->{if(checked&&on("checkOnOpen"))notifyRelease();});
    }
    static void check(boolean automatic,Runnable after){
        if(checking||staging||on("offline")){
            if(!automatic&&on("offline")){message="Офлайн-режим включён";update();}
            if(after!=null)after.run();return;
        }
        put("lastCheck",String.valueOf(System.currentTimeMillis()/1000));
        long began=Journal.now();
        checking=true;checked=false;failed=false;Journal.event("update_start",automatic?1:0);
        if(!automatic){message="";if(host.get()!=null)host.get().spin();update();}
        Net.io.execute(()->{
            try{
                HttpsURLConnection cn=Net.publicData(FEED);
                String raw;
                try{raw=Net.read(cn.getInputStream(),3072000);}finally{cn.disconnect();}
                List<Release> list=parse(raw);
                Net.ui.post(()->{
                    set(list);checked=!list.isEmpty();
                    Journal.event("update_result",list.size(),Journal.span(began).n("available",next==null?0:next.code));
                    if(raw.length()<=300000)put("releaseRows",raw);
                    message=next!=null?"Доступна версия "+next.version:list.isEmpty()?"В канале Alpha пока нет сборок":"Установлена последняя версия";

                    finishCheck(automatic,after);
                });
            }catch(Exception e){
                Journal.error("update_error","check",e,began);
                String hint=e instanceof Net.Status&&((Net.Status)e).code==404?
                    "Канал Alpha ещё не опубликован. Можно обновить из файла.":Net.explain(e);
                Net.ui.post(()->{failed=true;message=hint;finishCheck(automatic,after);});
            }
        });
    }
    private static void finishCheck(boolean automatic,Runnable after){
        Runnable done=()->{checking=false;if(!automatic)spinEnd=SystemClock.uptimeMillis();update();if(after!=null)after.run();};
        if(!automatic&&RsStrip.animationsAllowed()&&(!Art.blood||on("motion"))){
            long elapsed=SystemClock.uptimeMillis()-lastSpin;
            Net.ui.postDelayed(done,Math.max(0,930-elapsed));
        }else done.run();
    }
    static long lastSpin;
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
            m.createNotificationChannel(new NotificationChannel("releases","Новые версии Alpha",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent show=PendingIntent.getActivity(app,NOTICE,new Intent(app,Main.class).setAction("updates"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            m.notify(NOTICE,new Notification.Builder(app,"releases").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("YandexMusicBLD "+version).setContentText(ready()?"Обновление загружено. Подтверди установку":"Открой изменения в Alpha").setAutoCancel(true).setContentIntent(show).build());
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
        int page=Math.min(main.contentWidth(),600),space=page-32;
        boolean pair=!blood&&"check".equals(command)&&next==null&&!staging&&!checking&&!ready();
        int launch=pair?Math.round(Math.max(92,Math.min(144,space*.323f))):0;
        int span=space-(pair?launch+10:0);
        if(pair&&span<190)title=failed?"Повторить":"Проверить";
        else if(pair)title=failed?"Повторить проверку":checked?"Проверить ещё раз":"Проверить обновления";
        LinearLayout wrap=main.add(main.dock,main.row(),page,W);
        ((LinearLayout.LayoutParams)wrap.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
        wrap.setPadding(dp(16),dp(10),dp(16),dp(6));
        boolean quiet=!blood&&("busy".equals(command)||"cancelUpdate".equals(command));
        LinearLayout button=main.add(wrap,main.row(),0,blood?53:52,1);
        button.setBackground(quiet?rounded(light?0xfff0f0f4:0xff17171b,dp(26)):primaryFill(dp(30)));button.setGravity(Gravity.CENTER);
        if(!"busy".equals(command)){
            main.hit(button,command,title);
            String icon=command.equals("check")?"refresh":command.equals("cancelUpdate")?"pause":"download";
            if(blood){main.add(button,new Art(main,icon,ON_ACCENT,19),25,F);main.spacer(button,6);}
        }else if(blood){
            ProgressBar bar=main.add(button,new ProgressBar(main,null,android.R.attr.progressBarStyleSmall),20,20);
            bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ON_ACCENT));main.spacer(button,9);
        }
        TextView label=main.add(button,main.one(title,16,800,quiet?("busy".equals(command)?DIM:PAPER):ON_ACCENT),W,F);
        label.setGravity(Gravity.CENTER);
        label.setMaxWidth(dp(Math.max(64,span-(blood?48:18))));
        label.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        if(pair)RsTesting.launch(main,wrap,launch);
    }
    static void drawTags(Main main){
        LinearLayout title=main.add(main.body,main.row(),F,55);main.inset(title,18,0);
        main.add(title,main.one("История версий",21,800,PAPER),0,F,1);
        if(entries.stream().anyMatch(r->!r.version.equals(version))){
            TextView history=main.add(title,main.one("Все  ›",15,700,DIM),64,46);
            history.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
            history.setOnClickListener(v->{
                List<String> names=new ArrayList<>();List<Integer> positions=new ArrayList<>();
                for(int i=0;i<entries.size();i++){
                    Release r=entries.get(i);if(r.version.equals(version))continue;
                    names.add(r.version+(r==next?"  ·  Доступна":""));positions.add(i);
                }
                names.add(version+"  ·  Установлена");positions.add(-1);
                new RsPrompt(main).setTitle("История версий")
                    .setItems(names.toArray(new String[0]),(d,n)->{selected=positions.get(n);main.changed();}).show();
            });
        }
        HorizontalScrollView bar=main.add(main.body,new HorizontalScrollView(main),F,56);
        LinearLayout row=main.row();bar.setHorizontalScrollBarEnabled(false);bar.addView(row);main.inset(row,17,5);
        if(next!=null){tag(main,row,entries.indexOf(next),next.version);main.spacer(row,7);}
        tag(main,row,-1,version);
        int count=0;
        for(int i=0;i<entries.size();i++){
            Release r=entries.get(i);if(r==next||r.version.equals(version))continue;
            main.spacer(row,7);tag(main,row,i,r.version);count++;
        }
        if(count==0&&next==null){main.spacer(row,12);main.add(row,main.one("Установлена",13,650,DIM),W,42);}
    }
    private static void tag(Main main,LinearLayout row,int i,String title){
        TextView tag=main.add(row,main.one(title,15,780,i==selected?ON_ACCENT:PAPER),W,41);main.inset(tag,21,0);
        tag.setGravity(Gravity.CENTER);tag.setBackground(i==selected?primaryFill(dp(23)):rounded(PANEL,dp(22)));
        tag.setSelected(i==selected);tag.setContentDescription(title+(i==-1?", установлена":i==selected?", выбрана":""));
        tag.setOnClickListener(v->{selected=i;main.changed();});
        if(i==selected)tag.post(()->{if(row.getParent() instanceof HorizontalScrollView)((HorizontalScrollView)row.getParent()).scrollTo(Math.max(0,tag.getLeft()-dp(18)),0);});
    }
    static void notes(Main main){
        LinearLayout heading=main.add(main.body,main.row(),F,54);main.inset(heading,18,0);
        main.add(heading,main.one("Что нового",19,800,PAPER),W,F);main.spacer(heading,12);
        TextView badge=main.add(heading,main.one("Android",12,730,light?MARK:0xffff7587),W,27);main.inset(badge,11,0);
        badge.setBackground(rounded(SELECTED,dp(15)));
        Release r=selected>=0&&selected<entries.size()?entries.get(selected):bundled.get(version);
        if(r!=null){
            String[] marks={"burst","wave","download","settings","album","refresh"};
            String[] dest={"about","home","transfers","playback","appearance","releaseSettings"};
            int pos=0;
            for(String copy:r.notes.split(" • ")){
                if(copy.trim().isEmpty())continue;
                if(r.version.equals("0.1.0")&&pos<marks.length)change(main,marks[pos],copy,dest[pos]);
                else main.note("• "+copy.trim());
                pos++;
            }
            if(pos==0)main.note("Яндекс Музыка BLD "+r.version);
            if(r.available&&r==next)main.note("Доступна для Android · "+main.mb(r.bytes));
        }else{
            change(main,"wave","Моя волна, поиск и любимые треки в оформлении «Шёлк».","home");
            change(main,"download","Загружай музыку по Wi-Fi и слушай без сети.","transfers");
            change(main,"settings","Подбирай звук с помощью десяти полос эквалайзера и пресетов RS.","equalizer");
            change(main,"folder","Слушай музыку из файлов и папок на телефоне.","local");
        }
    }

    private static void change(Main main,String icon,String note,String dest){
        LinearLayout line=main.add(main.body,main.row(),F,W);main.inset(line,18,8);main.hit(line,dest,note);
        Art mark=main.add(line,new Art(main,icon,0xffff566e,21),38,38);
        mark.setBackground(rounded(SELECTED,dp(13)));main.spacer(line,12);
        TextView caption=main.add(line,main.txt(note,15,560,light?PAPER:0xffe6dfe4),0,W,1);
        caption.setLineSpacing(dp(2),1);
    }
    private static void fetch(String url,int len,String sha,File file)throws Exception{
        guard();percent=0;
        if(len<=0||len>UpdatePatch.MAX_APK||!url.startsWith(DOWNLOAD))throw new IOException();
        HttpsURLConnection cn=Net.publicData(url);download=cn;
        try(InputStream in=cn.getInputStream();FileOutputStream stream=new FileOutputStream(file)){
            int bytes=0,n;byte[] b=new byte[65536];MessageDigest digest=MessageDigest.getInstance("SHA-256");
            while((n=in.read(b))!=-1){
                guard();bytes+=n;if(bytes>len)throw new IOException();stream.write(b,0,n);digest.update(b,0,n);progress(bytes,len);
            }
            if(bytes!=len||!sha.equals(toHex(digest.digest())))throw new IOException("integrity");
            stream.getFD().sync();
        }finally{download=null;cn.disconnect();}
    }
    static String toHex(byte[] b){
        StringBuilder out=new StringBuilder();for(byte x:b)out.append(String.format(Locale.ROOT,"%02x",x&255));return out.toString();
    }
    private static File rebuild(File patch,File apk)throws Exception{
        try(InputStream in=new FileInputStream(patch);FileOutputStream dest=new FileOutputStream(apk)){
            UpdatePatch.apply(new File(app.getApplicationInfo().sourceDir),build(),in,dest);dest.getFD().sync();
        }
        return apk;
    }
    private static File remote(Release r,File apk,File tmp,boolean usePatch)throws Exception{
        String origin=DOWNLOAD+r.tag+"/";
        if(usePatch)try{
            fetch(origin+"YandexMusicBLD-"+build()+"-to-"+r.code+".ympatch",r.delta,r.patchDigest,tmp);
            rebuild(tmp,apk);MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream input=new FileInputStream(apk)){
                int n;byte[] b=new byte[65536];while((n=input.read(b))!=-1)digest.update(b,0,n);
            }
            if(apk.length()==r.bytes&&toHex(digest.digest()).equals(r.apkDigest))return apk;
        }catch(Exception ex){guard();Journal.event("update_patch_fallback",r.code);}
        fetch(origin+"YandexMusicBLD-"+r.version+"-arm64-v8a.apk",r.bytes,r.apkDigest,apk);
        return apk;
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
    private static File local(Uri uri,File apk,File tmp,int kind)throws Exception{
        try(InputStream in=app.getContentResolver().openInputStream(uri);FileOutputStream dest=new FileOutputStream(tmp)){
            if(in==null)throw new IOException();byte[] buf=new byte[65536];int n,bytes=0;
            while((n=in.read(buf))!=-1){bytes+=n;if(bytes>UpdatePatch.MAX_APK)throw new IOException();dest.write(buf,0,n);}
        }
        int magic;try(DataInputStream s=new DataInputStream(new FileInputStream(tmp))){magic=s.readInt();}
        if(!expectedFile(kind,magic))throw new FileMismatch();
        if(magic==0x594d5031)return rebuild(tmp,apk);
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
        if(release!=null&&on("offline")){message="Для обновления нужна сеть";update();if(after!=null)after.run();return;}
        long began=Journal.now();
        Journal.operation("update_fetch",uri==null?"remote":"file",release==null?0:release.code);
        final boolean usePatch=release!=null&&release.usePatch(after==null);
        automaticStage=after!=null;networkAt=0;percent=0;
        cancelled=false;cancellable=uri==null;staging=true;message=uri==null?"Загрузка обновления":"Проверяем файл обновления";update();
        Net.io.execute(()->{
            File apk=new File(app.getCacheDir(),"update.apk"),tmp=new File(app.getCacheDir(),"import.tmp");
            try{
                File ready=uri==null?remote(release,apk,tmp,usePatch):local(uri,apk,tmp,kind);
                guard();
                PackageManager pm=app.getPackageManager();
                int signerFlags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
                PackageInfo installed=pm.getPackageInfo(app.getPackageName(),signerFlags);
                PackageInfo archive=pm.getPackageArchiveInfo(ready.getAbsolutePath(),signerFlags);
                if(archive==null||!app.getPackageName().equals(archive.packageName)||codeOf(archive)<=codeOf(installed)
                    ||archive.applicationInfo==null||!sameSigner(installed,archive)
                    ||(archive.applicationInfo.flags&(ApplicationInfo.FLAG_DEBUGGABLE|ApplicationInfo.FLAG_TEST_ONLY))!=0
                    ||(release!=null&&(codeOf(archive)!=release.code||!release.version.equals(archive.versionName))))throw new SecurityException();
                String version=archive.versionName;
                if(version==null||!"yes".equals(call("acceptVersion","version",installed.versionName,"file",version)))throw new SecurityException();
                MessageDigest hash=MessageDigest.getInstance("SHA-256");
                try(InputStream in=new FileInputStream(ready)){
                    byte[] data=new byte[65536];int n;while((n=in.read(data))!=-1){guard();hash.update(data,0,n);}
                }
                String fingerprint=toHex(hash.digest());
                int code=Math.toIntExact(codeOf(archive));guard();cancellable=false;
                File staged=new File(app.getCacheDir(),"verified.apk");
                if(!ready.renameTo(staged))throw new IOException();
                Journal.event("update_verified",code,Journal.span(began).n("bytes",staged.length()));
                Net.ui.post(()->{
                    verifiedCode=code;verifiedDigest=fingerprint;verifiedVersion=version;
                    prefs.edit().putString("verifiedCode",String.valueOf(code)).putString("verifiedDigest",fingerprint).putString("verifiedVersion",version).apply();
                    staging=false;automaticStage=false;Main activity=host.get();
                    message="Можно установить "+version;update();
                    if(after!=null){notifyRelease();after.run();}
                    else if(activity!=null&&activity.active&&activity.page.equals("updates"))confirm(activity,staged,version);
                });
            }catch(Exception ex){
                if(cancelled)Journal.event("update_cancel",Journal.elapsed(began));
                else Journal.error("update_error","verify",ex,began);
                String reason=cancelled?"Загрузка отменена":ex instanceof FileMismatch?
                    (kind==PICK_APK?"Выбери установочный файл APK":kind==PICK_PATCH?"Выбери патч .ympatch":"Нужен APK или патч BLD"):
                    ex instanceof SecurityException?"Нужна более новая сборка BLD с той же подписью":"Проверка файла не прошла";
                Net.ui.post(()->{cancellable=false;staging=false;automaticStage=false;message=reason;update();
                    if(after!=null){if(!cancelled)notifyRelease();after.run();}
                });
            }finally{apk.delete();tmp.delete();}
        });
    }
    static void confirmReady(Main activity){
        File f=new File(app.getCacheDir(),"verified.apk");
        if(!ready()||!f.isFile()){resetPrepared();message="Проверь обновления ещё раз";update();return;}
        confirm(activity,f,verifiedVersion);
    }
    static void confirm(Main activity,File apk,String version){
        new RsPrompt(activity).setTitle("Обновить BLD до "+version+"?").setMessage("Подпись совпадает. Приложение закроется на время установки. Android может запросить дополнительное подтверждение.")
            .setPositiveButton("Установить",(dialog,i)->{
                if(!verifiedVersion.equals(version))return;installing=verifiedDigest;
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
        staging=true;cancellable=false;message="Передаём обновление Android";update();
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
                Net.ui.post(()->{message="Не удалось передать файл Android";update();});
            }finally{Net.ui.post(()->{staging=false;update();});}
        });
    }
}
