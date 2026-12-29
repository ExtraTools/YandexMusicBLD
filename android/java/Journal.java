package app.local.yandexmusicbld;

import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import android.os.SystemClock;
import static app.local.yandexmusicbld.Core.*;

// Only structured fields cross this boundary. Avoid Logcat, identifiers,
// media metadata, bodies, headers, paths, exception text and free-form logs.
// The single queue orders writes, export, the preview and an explicit clear.
final class Journal {
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final AtomicInteger pending=new AtomicInteger(),lost=new AtomicInteger();
    private static final long started=SystemClock.elapsedRealtime();
    private static final int CAP=1024;
    private static volatile LogStore files;
    private static boolean installed;
    private static volatile int build;
    static boolean enabled(){return prefs!=null&&on("diagnostics");}
    static synchronized void install(){
        if(installed)return;
        files=new LogStore(app.getFilesDir());
        Thread.UncaughtExceptionHandler system=Thread.getDefaultUncaughtExceptionHandler();
        if(system==null)return;
        installed=true;
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{
                if(enabled()){
                    int reason=error instanceof OutOfMemoryError?1:error instanceof SecurityException?2:
                        error instanceof IllegalStateException?3:error instanceof NullPointerException?4:
                        error instanceof IndexOutOfBoundsException?5:error instanceof LinkageError?6:0;
                    TraceLine info=new TraceLine().n("api",android.os.Build.VERSION.SDK_INT).error(error);
                    append(System.currentTimeMillis(),elapsed(started),thread.getId(),"crash","",reason,info.fields());
                }
            }catch(Throwable ignored){}finally{system.uncaughtException(thread,error);}
        });
    }
    static long now(){return SystemClock.elapsedRealtime();}
    static long elapsed(long at){return Math.max(0,now()-at);}
    static TraceLine span(long at){return new TraceLine().n("ms",elapsed(at));}
    static void event(String tag,long value){write(tag,"",value,null);}
    static void event(String tag,long value,TraceLine info){write(tag,"",value,info);}
    static void operation(String tag,String verb,long value){operation(tag,verb,value,null);}
    static void operation(String tag,String verb,long value,TraceLine info){
        if(!enabled())return;
        // The native action map discards arguments before the worker sees a record.
        String action=verb==null||verb.isEmpty()?"":call("opCode","name",verb.substring(0,Math.min(verb.length(),48)));
        write(tag,action,value,info);
    }
    static int code(Throwable problem){
        return problem instanceof Net.Status?((Net.Status)problem).code:-1;
    }
    static void error(String tag,Throwable problem){error(tag,"",problem,0);}
    static void error(String tag,String verb,Throwable problem,long at){
        if(!enabled())return;
        TraceLine info=at==0?new TraceLine():span(at);
        if(problem instanceof Net.Status)info.n("retry_ms",((Net.Status)problem).retryMs);
        operation(tag,verb,code(problem),info.error(problem));
    }
    // Android 11+ can report native crashes, ANRs and memory kills that
    // never run the Java handler. Never open trace files or OS descriptions.
    private static final class ExitHistory {
        static void read(){
            long last;
            try{last=Long.parseLong(get("diagnosticsSince"));}catch(NumberFormatException e){return;}
            if(last<=0)return;
            android.app.ActivityManager system=app.getSystemService(android.app.ActivityManager.class);
            for(android.app.ApplicationExitInfo info:system.getHistoricalProcessExitReasons(app.getPackageName(),0,1)){
                if(info.getTimestamp()<last)continue;
                int reason=info.getReason();
                boolean failed=reason==android.app.ApplicationExitInfo.REASON_CRASH||
                    reason==android.app.ApplicationExitInfo.REASON_CRASH_NATIVE||
                    reason==android.app.ApplicationExitInfo.REASON_ANR||
                    reason==android.app.ApplicationExitInfo.REASON_LOW_MEMORY||
                    reason==android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE;
                event(failed?"process_exit_error":"process_exit",reason,new TraceLine()
                    .n("status",info.getStatus()).n("pss_kb",info.getPss()).n("rss_kb",info.getRss())
                    .n("at_ms",info.getTimestamp()));
            }
        }
    }
    static void rememberPeriod(){put("diagnosticsSince",enabled()?Long.toString(System.currentTimeMillis()):"");}
    static void booted(){
        if(enabled())worker.execute(()->{
            if(!enabled())return;
            build=Updates.build();
            if(android.os.Build.VERSION.SDK_INT>=30){
                try{ExitHistory.read();}catch(RuntimeException failure){event("exit_unavailable",1);}
            }
            rememberPeriod();
            resources("process_start",android.os.Process.is64Bit()?64:32);
        });
    }
    static void resources(String tag,int value){
        if(!enabled())return;
        Runtime r=Runtime.getRuntime();
        TraceLine info=new TraceLine().n("api",android.os.Build.VERSION.SDK_INT)
            .n("build",build)
            .n("heap_kb",(r.totalMemory()-r.freeMemory())/1024)
            .n("limit_kb",r.maxMemory()/1024)
            .n("cpu_ms",android.os.Process.getElapsedCpuTime());
        event(tag,value,info);
    }
    private static void write(String tag,String action,long value,TraceLine info){
        if(!enabled()||!TraceLine.TAG.matcher(tag).matches()||!TraceLine.OP.matcher(action).matches())return;
        // Protect playback and low-memory devices, even during an export to
        // a slow third-party document provider. Report dropped entries.
        if(pending.incrementAndGet()>CAP){pending.decrementAndGet();lost.incrementAndGet();return;}
        long time=System.currentTimeMillis(),since=elapsed(started),tid=Thread.currentThread().getId();
        String fields=info==null?"":info.fields();
        worker.execute(()->{
            try{append(time,since,tid,tag,action,value,fields);}
            catch(IOException|RuntimeException failure){lost.incrementAndGet();}
            finally{pending.decrementAndGet();}
        });
    }
    private static void append(long time,long since,long tid,String tag,String action,long value,String fields)throws IOException{
        int dropped=lost.getAndSet(0);
        String line=time+" "+tag+(action.isEmpty()?"":" "+action)+" "+value+fields
            +(dropped==0?"":" dropped="+dropped)+" dt_ms="+since+" thread="+tid+" utc="+Instant.ofEpochMilli(time)+"\n";
        try{files.append(line);}catch(IOException e){lost.addAndGet(dropped);throw e;}
    }
    static void clear(Consumer<Boolean> cb){
        worker.execute(()->{boolean ok=files.clear();if(ok){lost.set(0);rememberPeriod();}Net.ui.post(()->cb.accept(ok));});
    }
    static void recent(Consumer<String> cb){recent(false,cb);}
    static void recent(boolean issues,Consumer<String> cb){
        preview(issues,false,(size,text)->cb.accept(text));
    }
    static void preview(boolean issues,boolean localized,java.util.function.BiConsumer<Long,String> cb){
        worker.execute(()->{
            StringBuilder rows=new StringBuilder();int count=0;long size=files.size();
            DateTimeFormatter fmt=localized?DateTimeFormatter.ofPattern("HH:mm:ss",java.util.Locale.ROOT).withZone(ZoneOffset.UTC):
                DateTimeFormatter.ofPattern("dd.MM HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
            for(int i=0;i<LogStore.PARTS&&count<100;i++){
                try{
                    String text=files.tail(i,32768);
                    if(text.isEmpty())continue;
                    if(issues)text=filterJournal(text);
                    String[] lines=text.split("\n");
                    for(int j=lines.length-1;j>=0&&count<100;j--){
                        int sep=lines[j].indexOf(' ');
                        if(sep!=13||lines[j].length()>LogStore.MAX_ROW)continue;
                        String row=lines[j].substring(sep+1);
                        if(!TraceLine.ROW.matcher(row).matches())continue;
                        int pos=row.indexOf(" dt_ms=");
                        if(pos>=0)row=row.substring(0,pos);
                        try{
                            long ms=Long.parseLong(lines[j].substring(0,sep));
                            if(localized){
                                String[] parts=row.split(" ",4);
                                int last=TraceLine.OP.matcher(parts[1]).matches()?2:1;
                                if(parts.length<=last)continue;
                                rows.append(fmt.format(Instant.ofEpochMilli(ms))).append(' ').append(parts[0]).append(' ');
                                if(last==2)rows.append(parts[1]).append(' ');
                                rows.append(parts[last]).append('\n');
                            }else rows.append(fmt.format(Instant.ofEpochMilli(ms))).append("  ").append(row).append('\n');
                            count++;
                        }catch(NumberFormatException ignored){}
                    }
                }catch(Exception ignored){}
            }
            String used=size==0?"0 КБ":size<1000000?Math.max(1,size/1000)+" КБ":size/1000000+" МБ";
            String preview=count==0?(issues?"В недавних записях ошибок нет":"Событий пока нет"):
                localized?journalLabels(rows.toString()):rows.toString();
            String text=localized?preview:used+" из 100 МБ\n\n"+preview;
            Net.ui.post(()->cb.accept(size,text));
        });
    }
    static void save(android.net.Uri u,Consumer<Boolean> cb){
        worker.execute(()->{
            try(OutputStream out=app.getContentResolver().openOutputStream(u,"wt")){
                if(out==null)throw new IOException();
                files.export(out);
            }catch(Exception e){Net.ui.post(()->cb.accept(false));return;}
            Net.ui.post(()->cb.accept(true));
        });
    }
}
