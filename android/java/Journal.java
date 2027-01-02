package app.local.yandexmusicbld;

import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import android.os.SystemClock;
import static app.local.yandexmusicbld.Core.*;

// Only structured fields cross this boundary. Avoid Logcat, identifiers,
// media metadata, bodies, headers, paths, exception text and free-form logs.
// The single queue orders writes, export, the preview and an explicit clear.
final class Journal {
    private static final ExecutorService worker=Workers.pool("log",1);
    private static final AtomicInteger pending=new AtomicInteger(),lost=new AtomicInteger();
    private static final long started=SystemClock.elapsedRealtime();
    private static final int CAP=1024;
    private static volatile LogStore files;
    private static boolean installed;
    private static volatile int build;
    private static volatile String version="",screen="boot",latest="";
    private static volatile android.content.SharedPreferences options;
    private static final ExecutorService exporter=Workers.pool("export",1);
    // At most one active report and one queued snapshot, even if a document
    // provider stops responding. Never wait for a permit on the log worker.
    private static final Semaphore exports=new Semaphore(2);
    // A stalled connection must not occupy the file export lane. Admit a
    // single explicit upload, with no pending second copy or automatic retry.
    private static final ExecutorService uploader=Workers.pool("upload",1);
    private static final Semaphore uploads=new Semaphore(1);
    // Keep this path independent of Core: a native library failure can occur
    // before Core's static initializer or the activity has finished loading.
    static boolean enabled(){
        android.content.SharedPreferences settings=options;
        return settings!=null&&"1".equals(settings.getString("diagnostics","1"));
    }
    static synchronized void install(android.content.Context context){
        if(installed)return;
        files=new LogStore(context.getFilesDir());
        options=context.getSharedPreferences("bld",0);
        Thread.UncaughtExceptionHandler system=Thread.getDefaultUncaughtExceptionHandler();
        if(system==null)return;
        installed=true;
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{crash(thread,error);}
            catch(Throwable ignored){}finally{system.uncaughtException(thread,error);}
        });
    }
    static void screen(String page){
        if(!screen.equals(page))screen=LogEvent.screenKey(page);
    }
    static String currentScreen(){return screen;}
    static String latest(){return latest;}
    private static String identity(){
        return " build="+build+(version.isEmpty()?"":" version="+version);
    }
    static void crash(Thread thread,Throwable error){
        if(!enabled())return;
        long at=System.currentTimeMillis();
        int reason=error instanceof OutOfMemoryError?1:error instanceof SecurityException?2:
            error instanceof IllegalStateException?3:error instanceof NullPointerException?4:
            error instanceof IndexOutOfBoundsException?5:error instanceof LinkageError?6:
            error instanceof ClassCastException?7:0;
        String location=" api="+android.os.Build.VERSION.SDK_INT+identity()+" screen="+screen+
            " main="+(thread==android.os.Looper.getMainLooper().getThread()?1:0);
        String problem;
        try{problem=new TraceLine().error(error).fields();}
        catch(Throwable allocation){problem=" reason=error";}
        try{append(at,elapsed(started),thread.getId(),"crash","",reason,location+problem);}
        catch(IOException ignored){}
    }
    static long now(){return SystemClock.elapsedRealtime();}
    static long elapsed(long at){return Math.max(0,now()-at);}
    static TraceLine span(long at){return new TraceLine().n("ms",elapsed(at));}
    static void event(String tag,long value){write(tag,"",value,null);}
    // The label can come from an external document. Record only a fixed
    // codec and numeric timing, never a path, title, URL or the label itself.
    static void audioFormat(String label,long elapsed,int flow,int bits,int channels,boolean finalSource){
        if(!enabled())return;
        int split=label.indexOf(" · ");
        String codec=split<0?label:label.substring(0,split);
        String tag;
        switch(codec){
            case "FLAC":tag="signal_flac";break;
            case "ALAC":tag="signal_alac";break;
            case "MP3":tag="signal_mpeg";break;
            case "AAC":case "M4A":tag="signal_aac";break;
            case "WAV":case "PCM":tag="signal_pcm";break;
            case "OGG":case "OPUS":case "Opus":tag="signal_ogg";break;
            default:if(!finalSource)return;tag="signal_unknown";
        }
        event(tag,elapsed,new TraceLine().n("flow",flow).n("bits",bits).n("channels",channels).n("ready",finalSource?1:0));
    }
    static void event(String tag,long value,TraceLine info){write(tag,"",value,info);}
    static void operation(String tag,String verb,long value){operation(tag,verb,value,null);}
    static void operation(String tag,String verb,long value,TraceLine info){
        if(!enabled())return;
        // Only exact, fixed transport verbs avoid a native round trip.
        // The native action map still strips arguments before queueing.
        String action=verb==null||verb.isEmpty()?"":TraceLine.transport(verb)?verb:
            call("opCode","name",verb.substring(0,Math.min(verb.length(),48)));
        write(tag,action,value,info);
    }
    static int code(Throwable problem){
        return problem instanceof Net.Status?((Net.Status)problem).code:-1;
    }
    static void error(String tag,Throwable problem){error(tag,"",problem,0);}
    static void error(String tag,String verb,Throwable problem,long at){error(tag,verb,problem,at,0);}
    static void error(String tag,String verb,Throwable problem,long at,int flow){
        if(!enabled())return;
        TraceLine info=at==0?new TraceLine():span(at);
        if(flow!=0)info.n("flow",flow);
        if(problem instanceof Net.Status)info.n("retry_ms",((Net.Status)problem).retryMs);
        operation(tag,verb,code(problem),info.error(problem));
    }
    // Android 11+ can report native crashes, ANRs and memory kills that
    // never run the Java handler. Never open trace files or OS descriptions.
    private static final class ExitHistory {
        static void read(){
            long since=stamp("diagnosticsSince");
            if(since<=0)return;
            android.app.ActivityManager system=app.getSystemService(android.app.ActivityManager.class);
            java.util.List<android.app.ApplicationExitInfo> recent=
                system.getHistoricalProcessExitReasons(app.getPackageName(),0,24);
            long previous=Math.max(since,stamp("diagnosticsLastExit")),last=previous;
            // Android returns most recent first. Keep the latest actual
            // failure pinned even when followed by an upgrade or normal stop.
            for(int i=recent.size()-1;i>=0&&enabled();i--){
                android.app.ApplicationExitInfo info=recent.get(i);
                long at=info.getTimestamp();
                if(at<=previous||at>System.currentTimeMillis())continue;
                int reason=info.getReason();
                if(LogEvent.javaMatch(latest,at,reason)){last=Math.max(last,at);continue;}
                boolean failed=reason==android.app.ApplicationExitInfo.REASON_CRASH||
                    reason==android.app.ApplicationExitInfo.REASON_CRASH_NATIVE||
                    reason==android.app.ApplicationExitInfo.REASON_ANR||
                    reason==android.app.ApplicationExitInfo.REASON_LOW_MEMORY||
                    reason==android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE||
                    reason==android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE||
                    (reason==android.app.ApplicationExitInfo.REASON_SIGNALED&&info.getStatus()!=9&&info.getStatus()!=15);
                TraceLine detail=new TraceLine().n("status",info.getStatus()).n("pss_kb",info.getPss())
                    .n("rss_kb",info.getRss()).n("at_ms",at).n("age_ms",System.currentTimeMillis()-at);
                try{append(at,0,0,failed?"process_exit_error":"process_exit","",reason,detail.fields());}
                catch(IOException unavailable){break;}
                last=Math.max(last,at);
            }
            if(last>previous&&enabled()&&stamp("diagnosticsSince")==since)put("diagnosticsLastExit",Long.toString(last));
        }
    }
    private static long stamp(String key){
        try{return Long.parseLong(get(key));}catch(NumberFormatException ignored){return 0;}
    }
    static void rememberPeriod(){
        options.edit().putString("diagnosticsSince",enabled()?Long.toString(System.currentTimeMillis()):"")
            .remove("diagnosticsLastExit").apply();
    }
    static void booted(){
        if(enabled()&&stamp("diagnosticsSince")==0)rememberPeriod();
        worker.execute(()->{
            try{
                if(!options.contains("diagnosticsPinned")){
                    latest=files.recoverFailure();put("diagnosticsPinned","1");
                }else latest=files.pinned();
            }catch(IOException unavailable){latest=files.pinned();}
            build=Updates.build();
            String name=Updates.name();
            if(name!=null&&name.length()<=24&&name.matches(TraceLine.VERSION))version=name;
            if(!enabled())return;
            if(android.os.Build.VERSION.SDK_INT>=30){
                try{ExitHistory.read();}catch(RuntimeException failure){event("exit_unavailable",1);}
            }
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
        if(!enabled()||!TraceLine.tag(tag)||!TraceLine.verb(action))return;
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
        String prefix=time+" "+tag+(action.isEmpty()?"":" "+action)+" "+value;
        String suffix=(dropped==0?"":" dropped="+dropped)+" dt_ms="+since+" thread="+tid+" msk="+LogEvent.time(time)+"\n";
        // Never lose a whole event if unusually long method names fill the
        // row. Truncate only at a complete structured field boundary.
        int max=LogStore.MAX_ROW-prefix.length()-suffix.length();
        if(fields.length()>max)fields=fields.substring(0,Math.max(0,fields.lastIndexOf(' ',max)));
        String line=prefix+fields+suffix;
        try{
            if(tag.equals("crash")||tag.equals("process_exit_error")){
                // A crash can arrive outside the writer queue. A snapshot
                // or clear should see the marker and the row together.
                synchronized(files){
                    String prior=files.pinned();
                    if(time>=LogEvent.failureTime(prior)&&LogEvent.failure(line)){
                        latest=line;
                        try{files.pin(line);}catch(IOException ignored){}
                    }
                    files.append(line);
                }
            }else files.append(line);
        }catch(IOException e){lost.addAndGet(dropped);throw e;}
    }
    static void clear(Consumer<Boolean> cb){
        worker.execute(()->{
            boolean ok;
            synchronized(files){
                ok=files.clear();
                if(ok){latest="";lost.set(0);}
            }
            if(ok)rememberPeriod();
            Net.ui.post(()->cb.accept(ok));
        });
    }
    static void recent(Consumer<String> cb){recent(false,cb);}
    static void recent(boolean issues,Consumer<String> cb){
        preview(issues,false,false,(size,text)->cb.accept(text));
    }
    private static boolean measurement(String tag){
        if(tag.startsWith("signal_"))return true;
        switch(tag){
            case "play_source":case "play_start_ms":case "pause_ms":case "document_open_ms":
            case "play_move_ms":case "stream_resolved_ms":case "stream_open_ms":case "stream_range_ms":
            case "art_ready_ms":case "screen_ready_ms":case "frames_slow":case "seek_ms":case "buffer_end":
            case "audio_ready":case "download_bytes":case "api_success_ms":case "next_prefix":case "prefix_reused":
            case "transition_ms":case "fade_prepare":case "fade_ended_ms":case "clock_resumed":case "library_ms":case "api_response":case "wave_start_ms":
                return true;
            default:return false;
        }
    }
    static void preview(boolean issues,boolean timings,boolean localized,java.util.function.BiConsumer<Long,String> cb){
        preview(issues,timings,false,localized,cb);
    }
    static void preview(boolean issues,boolean timings,boolean audio,boolean localized,java.util.function.BiConsumer<Long,String> cb){
        worker.execute(()->{
            StringBuilder rows=new StringBuilder();int count=0;long size=files.size();
            DateTimeFormatter fmt=localized?LogEvent.SHORT:LogEvent.FULL;
            for(int i=0;i<LogStore.PARTS&&count<100;i++){
                try{
                    String text=files.tail(i,issues||timings||audio?98304:32768);
                    if(text.isEmpty())continue;
                    if(issues)text=issuesIn(text);
                    String[] lines=text.split("\n");
                    for(int j=lines.length-1;j>=0&&count<100;j--){
                        int sep=lines[j].indexOf(' ');
                        if(sep!=13||lines[j].length()>LogStore.MAX_ROW)continue;
                        String row=lines[j].substring(sep+1);
                        if(!TraceLine.ROW.matcher(row).matches())continue;
                        int pos=row.indexOf(" dt_ms=");
                        if(pos>=0)row=row.substring(0,pos);
                        try{
                            long ms=row.startsWith("process_exit_error ")?LogEvent.failureTime(lines[j]):
                                Long.parseLong(lines[j].substring(0,sep));
                            if(localized){
                                String[] parts=row.split(" ",4);
                                if(parts.length<2||timings&&!measurement(parts[0]))continue;
                                if(audio&&!audioEntry(parts[0]))continue;
                                int last=TraceLine.verb(parts[1])?2:1;
                                if(parts.length<=last)continue;
                                switch(parts[0]){
                                    case "frames_slow":parts[last]=Long.toString(LogEvent.number(row,"peak_ms"));break;
                                    case "audio_ready":case "buffer_end":case "api_response":case "next_prefix":case "download_bytes":
                                        parts[last]=Long.toString(LogEvent.number(row,"ms"));break;
                                }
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
            String preview=count==0?(issues?"В недавних записях проблем нет":timings?"Замеров пока нет":audio?"Событий плеера пока нет":"Событий пока нет"):
                localized?journalLabels(rows.toString()):rows.toString();
            String text=localized?preview:used+" из 100 МБ\n\n"+preview;
            Net.ui.post(()->cb.accept(size,text));
        });
    }
    private static boolean audioEntry(String tag){
        return tag.startsWith("audio_")||tag.startsWith("play_")||tag.startsWith("buffer_")
            ||tag.startsWith("signal_")||tag.startsWith("stream_")||tag.startsWith("clock_")
            ||tag.startsWith("fade_")||tag.startsWith("decoder_")||tag.startsWith("route_")
            ||tag.startsWith("seek_")||tag.startsWith("pause")||tag.equals("prefix_reused")
            ||tag.equals("flac_seek_points")||tag.equals("transition_ms");
    }
    private static String issuesIn(String text){
        // Keep individual native calls below the dispatch limit.
        StringBuilder selected=new StringBuilder();int start=0;
        while(start<text.length()){
            int end=Math.min(text.length(),start+32000);
            if(end<text.length()){
                int line=text.lastIndexOf('\n',end-1)+1;
                if(line>start)end=line;
            }
            selected.append(filterJournal(text.substring(start,end)));start=end;
        }
        return selected.toString();
    }
    // Retained bytes, before TXT normalization, deduplication and summary.
    static void size(Consumer<Long> cb){
        worker.execute(()->{
            long bytes=files.size();
            Net.ui.post(()->cb.accept(bytes));
        });
    }
    interface Transfer { boolean send(Report report)throws IOException; }
    // Synchronous, single use, valid only inside Transfer.send. The sender
    // owns the output stream and reports whether the recipient accepted it.
    static final class Report {
        private LogStore.Snapshot snapshot;
        private boolean written;
        private Report(LogStore.Snapshot view){snapshot=view;}
        void writeTo(OutputStream out,BooleanSupplier cancelled)throws IOException{
            LogStore.Snapshot view=snapshot;
            if(view==null||out==null||cancelled==null)throw new IOException();
            snapshot=null;
            view.writeReport(out,cancelled);
            written=true;
        }
    }
    private static boolean deliver(Transfer send,LogStore.Snapshot snapshot){
        try(LogStore.Snapshot view=snapshot){
            Report report=new Report(view);
            try{return send.send(report)&&report.written;}
            finally{report.snapshot=null;}
        }catch(IOException|RuntimeException unavailable){return false;}
    }
    private static void submit(Transfer send,Consumer<Boolean> cb,ExecutorService pool,Semaphore permits){
        if(!permits.tryAcquire()){Net.ui.post(()->cb.accept(false));return;}
        try{
            worker.execute(()->{
                // Snapshot in order with writes and clears. Neither the
                // provider nor the network runs on the journal worker.
                LogStore.Snapshot held=null;
                try{
                    LogStore.Snapshot view=files.snapshot();
                    held=view;
                    pool.execute(()->{
                        boolean ok;
                        try{ok=deliver(send,view);}
                        finally{permits.release();}
                        Net.ui.post(()->cb.accept(ok));
                    });
                }catch(IOException|RuntimeException unavailable){
                    if(held!=null)held.close();
                    permits.release();
                    Net.ui.post(()->cb.accept(false));
                }
            });
        }catch(RuntimeException unavailable){
            permits.release();
            Net.ui.post(()->cb.accept(false));
        }
    }
    static void transfer(Transfer send,Consumer<Boolean> cb){
        submit(send,cb,uploader,uploads);
    }
    static void save(android.net.Uri u,Consumer<Boolean> cb){
        submit(report->{
            try(OutputStream out=app.getContentResolver().openOutputStream(u,"wt")){
                report.writeTo(out,()->false);
                return true;
            }
        },cb,exporter,exports);
    }
}
