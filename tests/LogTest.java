package app.local.yandexmusicbld;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;

public final class LogTest {
    private static void test(boolean v,String str){if(!v)throw new AssertionError(str);}
    static String export(LogStore log)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        log.export(data);return data.toString("US-ASCII");
    }
    static void rotation(File dir)throws Exception{
        LogStore log=new LogStore(dir,100);
        for(int i=1;i<=2000;i++){
            log.append(String.format(java.util.Locale.ROOT,"1700000000000 test %05d\n",i));
            test(log.size()<=1000,"ring bound");
        }
        String text=export(log);
        test(text.startsWith("1700000000000 test 01961")&&text.endsWith("test 02000\n"),"oldest first");
        test(text.split("\n").length==40,"40 records");
        test(log.tail(0,51).equals("1700000000000 test 01999\n1700000000000 test 02000\n"),"partial prefix");
        test(log.tail(0,50).equals(log.tail(0,51)),"exact prefix");
        test(log.tail(0,10).isEmpty(),"no partial record");
        test(log.clear()&&log.size()==0,"cleanup");
        log.append("1700000000000 start 1\n");
        log.close(); // Simulate process restart without leaking the old descriptor.
        try(FileOutputStream s=new FileOutputStream(log.part(0),true)){
            s.write("1700000000000 unfinished".getBytes(StandardCharsets.US_ASCII));
        }
        log=new LogStore(dir,100);log.append("1700000000001 recovered 1\n");
        test(!export(log).contains("unfinished")&&export(log).contains("start 1\n1700"),"torn last record");
        boolean rejected=false;
        try{log.append("a".repeat(101)+"\n");}catch(IOException e){rejected=true;}
        test(rejected,"oversize");
        test(log.clear(),"clear");
    }
    static void activeWriter(File dir)throws Exception{
        String first="1700000000000 start 1\n",next="1700000000001 event 2\n";
        String crash="1700000000002 crash 4 type=NullPointerException\n",shorter="1700000000003 crash 4\n";
        int cap=256;
        try(LogStore log=new LogStore(dir,cap)){
            log.append(first);
            test(Files.readString(log.part(0).toPath()).equals(first),"last row visible without close");
            log.pin(crash);
            String filled=first+"x".repeat(cap-first.length()-crash.length()-1)+"\n";
            log.append(filled.substring(first.length()));
            test(!log.part(1).exists()&&log.size()==cap,"exact fit including fresh pin");
            try(LogStore.Snapshot view=log.snapshot()){
                log.append(next);
                test(log.tail(1,cap).equals(filled)&&log.tail(0,cap).equals(next),"rotation after pin");
                log.pin(shorter);
                log.append("x".repeat(cap-shorter.length()-next.length()-1)+"\n");
                test(log.part(0).length()==cap-shorter.length(),"smaller pin frees space");
                test(log.clear(),"clear with writer and snapshot");
                log.append(next);
                test(export(log).equals(next)&&log.pinned().isEmpty(),"new writer after clear");
                ByteArrayOutputStream old=new ByteArrayOutputStream();
                view.export(old);
                test(old.toString("US-ASCII").equals(filled)&&view.pinned.equals(crash),"snapshot survived replacement");
            }
            test(log.clear(),"active writer cleanup");
            log.append(filled);
            File last=log.part(LogStore.PARTS-1),blocker=new File(last,"block");
            test(last.mkdir()&&blocker.createNewFile(),"simulate failed rotation");
            try{
                log.append("x".repeat(crash.length())+"\n");
                throw new AssertionError("ignored failed rotation");
            }catch(IOException expected){
                test(log.tail(0,cap).equals(filled),"failed rotation changed active data");
            }finally{test(blocker.delete()&&last.delete(),"remove simulated failure");}
            log.append(next);
            test(export(log).equals(filled+next),"resume after failed rotation");
            test(log.clear(),"failure cleanup");
        }
    }
    private static String movement(int id){
        long stamp=1700000000000L+id;
        return stamp+" play_move_ms next "+id+" flow="+id+" msk="+LogEvent.time(stamp);
    }
    static void fullReport(File dir)throws Exception{
        // Twelve parts of 25 equal-length events. Only the last ten survive.
        LogStore log=new LogStore(dir,25L*(movement(100).length()+1));
        for(int i=100;i<400;i++)log.append(movement(i)+"\n");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try(LogStore.Snapshot view=log.snapshot()){
            log.append(movement(400)+"\n"); // Rotate again after the save request.
            LogExport out=new LogExport(data,view.pinned);
            view.export(out);out.finish();
        }
        String report=data.toString("UTF-8");
        String[] events=report.lines().filter(line->!line.startsWith("#")).toArray(String[]::new);
        test(events.length==250,"TXT includes all retained events across parts");
        for(int i=0;i<events.length;i++)test(events[i].equals(movement(150+i)),"TXT event at index "+i);
        test(report.contains("Смена трека · 200 изм. · медиана 299 мс · p95 389 мс · макс. 399 мс"),
            "only the timing summary is limited to the last 200 samples");
        test(log.clear(),"report cleanup");
    }
    static void large(File dir)throws Exception{
        // Sparse files exercise the real 100 MB rotation boundary cheaply.
        LogStore log=new LogStore(dir);
        for(int i=0;i<LogStore.PARTS;i++){
            try(RandomAccessFile r=new RandomAccessFile(log.part(i),"rw")){
                r.seek(LogStore.PART_BYTES-1);r.write('\n');
            }
        }
        test(log.size()==100_000_000L,"decimal budget");
        log.append("1700000000001 rotated 1\n");
        test(log.size()==90_000_024L,"one old part expired");
        test(log.clear(),"real cleanup");
    }
    static void privacy(){
        String secret="https://example.invalid/audio?token=SECRET/песня";
        IOException trouble=new IOException(secret,new java.net.SocketTimeoutException(secret));
        trouble.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("com.external.Files","read",secret,7),
            new StackTraceElement("app.local.yandexmusicbld.Deck","open",secret,42),
            new StackTraceElement("app.local.yandexmusicbld.Bad/"+secret,"name",secret,66)});
        String info=new TraceLine().n("ms",33).n(secret,8).error(trouble).fields();
        test(!info.contains("SECRET")&&!info.contains("invalid")&&!info.contains("external"),"no private text");
        test(info.contains("ms=33")&&info.contains("cause=timeout")&&info.contains("at=Deck.open:42"),"useful context");
        String event="network_error audio 403"+info+" dt_ms=271 thread=39 utc=2026-03-10T09:10:11.117Z";
        test(TraceLine.ROW.matcher(event).matches(),"parse record");
        test(TraceLine.ROW.matcher("api_error tracks 429").matches(),"old record");
        test(!TraceLine.ROW.matcher(event+"\nsecret").matches(),"reject injection");
        test(!TraceLine.ROW.matcher("api_error tracks 429 query=PRIVATE_TOKEN").matches(),"reject arbitrary text field");
        test(!LogEvent.failure("1700000000000 crash 4 token=PRIVATE_TOKEN\n"),"reject untrusted marker");
        test(!TraceLine.tag("a.b")&&!TraceLine.verb(secret),"reject metadata");
        for(String verb:new String[]{"next","resume","retry","gain","prev","dislike","select","auto","restart"}){
            test(TraceLine.transport(verb)&&TraceLine.verb(verb),"fixed playback verb");
            test(!TraceLine.transport(verb+":"+secret)&&!TraceLine.transport(verb+"More"),"no argument or prefix shortcut");
        }
        test(!TraceLine.transport(secret)&&!TraceLine.transport("Private"),"no generic verb shortcut");
    }
    static void token(String s){
        test(TraceLine.tag(s)==s.matches("[a-z_]{1,32}"),"event tag grammar");
        test(TraceLine.verb(s)==s.matches("[a-zA-Z]{0,28}"),"verb grammar");
        String fields=new TraceLine().n(s,7).fields();
        test(fields.equals(s.matches("[a-z_][a-z_0-9]{0,23}")?" "+s+"=7":""),"numeric field grammar");
    }
    static void tokens(){
        for(int i=0;i<256;i++){
            String unit=String.valueOf((char)i);
            token(unit);token("a"+unit);token(unit+"b");
        }
        for(int len:new int[]{0,1,23,24,25,27,28,29,31,32,33})token("a".repeat(len));
        token("трек");token("a１");token("over_100ms");
    }
    static void nestedFailure(){
        ClassCastException cause=new ClassCastException("PRIVATE_TOKEN");
        cause.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("android.widget.ListView","removeUnusedFixedViews",null,317),
            new StackTraceElement("android.widget.ListView","layoutChildren",null,318),
            new StackTraceElement("android.widget.ListView","onLayout",null,319),
            new StackTraceElement("app.local.yandexmusicbld.RsMotion$Page","onLayout",null,99)});
        RuntimeException wrapper=new RuntimeException(cause),outer=new RuntimeException(wrapper);
        StackTraceElement[] frames={
            new StackTraceElement("android.app.ActivityThread","performLaunchActivity",null,9),
            new StackTraceElement("android.app.ActivityThread","handleLaunchActivity",null,10),
            new StackTraceElement("android.app.ActivityThread","handleMessage",null,11),
            new StackTraceElement("app.local.yandexmusicbld.Main","onCreate",null,12)};
        wrapper.setStackTrace(frames);outer.setStackTrace(frames);
        String row="1700000000000 crash 0 api=37"+new TraceLine().error(outer).fields()+"\n";
        String card=LogEvent.describe(row);
        test(card.contains("ClassCastException")&&card.contains("API 37")&&card.contains("RsMotion$Page.onLayout:99")
            &&card.contains("ListView.removeUnusedFixedViews:317")&&!card.contains("ActivityThread")&&!row.contains("PRIVATE_TOKEN"),
            "root Android failure, not ActivityThread wrapper");
    }
    static void legacy(File dir)throws Exception{
        LogStore log=new LogStore(dir);
        String crash="1700000000000 crash 4 api=37 reason=null at=Deck.open:12 utc=2023-11-14T22:13:20Z\n";
        String exit="1700000180000 process_exit_error 4 at_ms=1700000003200 utc=2023-11-14T22:16:20Z\n";
        // The crash crosses a 64 KiB scan boundary beyond the old preview
        // suffix, in another part, before a generic exit recorded on restart.
        String block="1700000005000 event 1\n";
        int size=9*65536-1;
        String later=block.repeat(size/block.length())+"x".repeat(size%block.length());
        Files.writeString(log.part(7).toPath(),"\n"+crash+later);
        log.append(exit);
        test(log.recoverFailure().equals(crash)&&log.pinned().equals(crash),"prefer detailed pre-restart crash");
        test(LogEvent.describe(crash).contains("NullPointerException"),"legacy reason");
        test(LogEvent.describe(exit).contains("01:13:23.200 МСК")&&
            LogEvent.normalized(exit.trim()).startsWith("1700000003200 process_exit_error 4 at_ms=1700000003200 msk=2023-11-15T01:13:23.200+03:00"),
            "actual Android exit time");
        test(log.clear(),"migration cleanup");
        String nativeExit="1700000180000 process_exit_error 5 status=11 at_ms=1700000003200\n";
        log.append(crash);log.append(nativeExit);
        test(log.recoverFailure().equals(nativeExit)&&LogEvent.describe(nativeExit).contains("Сигнал 11"),"distinct native crash retained");
        test(log.clear(),"native cleanup");
    }
    static void metrics()throws IOException{
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        LogExport out=new LogExport(result,"");
        test("landing".equals(LogEvent.screenKey("landing/PRIVATE/4"))&&"tag".equals(LogEvent.screenKey("tag/PRIVATE"))&&
            "other".equals(LogEvent.screenKey("listing/PRIVATE"))&&"listing".equals(LogEvent.screenKey("listing")),"fixed route names only");
        for(String event:new String[]{"play_move_ms restart 42","pause_ms 6 flow=3 dispatch_ms=2 command_ms=1","api_response tracks 4000 ms=152",
            "api_response search 2999","document_open_ms 21 flow=4","play_move_ms next 52","play_move_ms retry 9601","play_move_ms gain 78",
            "play_source select 91","play_source resume 817 at_start=1 flow=2",
            "play_start_ms select 123","play_failed 1 flow=4",
            "art_ready_ms 700 priority=1","art_ready_ms 15 priority=2","buffer_end 1000",
            "api_response search 50 query=PRIVATE_TOKEN"}){
            out.write(("1700000000000 "+event+"\n").getBytes(StandardCharsets.US_ASCII));
        }
        out.finish();
        String report=result.toString("UTF-8");
        test(report.contains("Смена трека · 1 изм. · медиана 52 мс")&&
            report.contains("Восстановление воспроизведения · 1 изм. · медиана 9601 мс")&&
            report.contains("Возобновление · 1 изм. · медиана 78 мс"),"do not mix decoder retries into track changes");
        test(report.contains("Пауза · 1 изм. · медиана 6 мс")&&report.contains("Ответ API · 1 изм. · медиана 152 мс")&&
            report.contains("С начала трека · 1 изм. · медиана 42 мс")&&report.contains("Открытие файла · 1 изм. · медиана 21 мс"),"pause, rewind, document and API latency");
        test(report.contains("play_source resume 817 at_start=1 flow=2")&&
            report.contains("До назначения декодера · 1 изм. · медиана 91 мс")&&
            report.contains("До команды плееру · 1 изм. · медиана 123 мс")&&
            report.contains("Ошибок воспроизведения за весь журнал · 1"),"playback stages");
        test(report.contains("приоритетной обложки · 1 изм. · медиана 15 мс")&&report.contains("art_ready_ms 700")&&
            !report.contains("Буферизация ·")&&!report.contains("PRIVATE_TOKEN"),"sampled art, absent duration and redaction");
    }
    private static String traffic(String... events)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        LogExport out=new LogExport(data,"");
        for(String event:events)out.write(("1700000000000 "+event+"\n").getBytes(StandardCharsets.US_ASCII));
        out.finish();
        String report=data.toString("UTF-8");
        return report.substring(report.lastIndexOf("# Сводка"));
    }
    static void streamTotals()throws IOException{
        String mixed=traffic("stream_stats 1000 ms=4500 flow=5 ranges=2 read_ms=10 max_read_ms=6 max_open_ms=3"+
                " slow_reads=0 disk=1 length=4000 lead_b=300 saved_b=2500 started=1 repeat_b=50 dt_ms=6000 thread=21",
            "stream_stats 500 ranges=1 started=0 lead_b=100 saved_b=0",
            "stream_stats 200 ranges=1","stream_stats 0 ranges=1 started=1 repeat_b=0 lead_b=0 saved_b=0",
            "stream_direct 11 flow=5 retry=1","stream_open_ms 12 flow=5 direct=1 prefix=0",
            "stream_open_ms 8 flow=6 prefix=1","stream_direct 42 flow=7 retry=0");
        test(mixed.contains("Закрытых потоков StreamCache · 4 · с запуском плеера 2 · без запуска 1 · без отметки 1")&&
            mixed.contains("тел ответов HTTPS · 1700 Б · запросов диапазонов · 5")&&
            mixed.contains("Повторно · 50 Б (2 из 4) · предзагрузка префикса · 400 Б (3 из 4)")&&
            mixed.contains("в том же потоке · 2500 Б (3 из 4)"),"independent coverage and measured zeroes");
        test(mixed.contains("Прямых открытий в обход StreamCache · 1\n")&&mixed.contains("общий трафик телефона не измеряются")&&
            !mixed.contains("flow=")&&mixed.contains("Открытие потока · 2 изм."),"count only successful direct opens");
        String legacy=traffic("stream_stats 300");
        test(legacy.contains("о запуске плеера нет данных")&&legacy.contains("тел ответов HTTPS · 300 Б")&&
            legacy.contains("запросов диапазонов · нет данных")&&legacy.contains("Повторно · нет данных")&&
            legacy.contains("префикса · нет данных")&&legacy.contains("в том же потоке · нет данных"),"legacy fields unknown");
        String direct=traffic("stream_open_ms 4 direct=1");
        test(direct.contains("Прямых открытий")&&!direct.contains("тел ответов HTTPS"),"direct without measured bytes");
        String invalid=traffic("stream_stats -5 started=1","stream_stats 9223372036854775808 ranges=2",
            "stream_stats 50 ranges=0 started=2 repeat_b=51 lead_b=-1 saved_b=-3",
            "stream_stats 1 ranges=2147483648 started=1 started=0 repeat_b=-1 lead_b=2 saved_b=99999999999999999999",
            "stream_open_ms 1 direct=9","stream_open_ms -1 direct=1");
        test(invalid.contains("неверным размером · 2")&&invalid.contains("тел ответов HTTPS · 51 Б")&&
            invalid.contains("о запуске плеера нет данных")&&invalid.contains("запросов диапазонов · нет данных")&&
            invalid.contains("Повторно · нет данных")&&invalid.contains("префикса · нет данных")&&
            invalid.contains("в том же потоке · нет данных")&&!invalid.contains("Прямых открытий"),"invalid or ambiguous counters");
        test(traffic("stream_stats 9223372036854775807","stream_stats 1").contains("тел ответов HTTPS · переполнение"),"no wrapped total");
        String[] many=new String[301];
        java.util.Arrays.fill(many,"stream_stats 4000000000 ranges=1 started=1 repeat_b=0 lead_b=0 saved_b=0");
        String all=traffic(many);
        test(all.contains("тел ответов HTTPS · 1204000000000 Б")&&all.contains("с запуском плеера 301")&&
            all.contains("Повторно · 0 Б"),"include every retained stream beyond the 200 latency samples");
    }
    static void snapshot(File dir)throws Exception{
        LogStore log=new LogStore(dir);
        String failure="1700000000000 crash 0 type=SecurityException\n",before="1700000000001 before 1\n";
        log.pin(failure);log.append(before);
        try(LogStore.Snapshot view=log.snapshot()){
            // Simulate clearing the journal while the document provider
            // is still opening. Neither the marker nor the rows may change.
            log.append("1700000000002 appended 1\n");
            test(log.clear(),"clear during provider open");
            log.pin("1700000000003 crash 4 type=NullPointerException\n");
            log.append("1700000000004 after 1\n");
            ByteArrayOutputStream result=new ByteArrayOutputStream();
            LogExport out=new LogExport(result,view.pinned);
            view.export(out);out.finish();
            String report=result.toString("UTF-8");
            test(report.contains("SecurityException")&&report.contains(" before 1")&&
                !report.contains("NullPointerException")&&!report.contains(" after 1")&&!report.contains(" appended 1"),
                "pin and data captured at request time");
        }
        CountDownLatch blocked=new CountDownLatch(1),resume=new CountDownLatch(1);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try{
            Future<?> send=pool.submit(()->{
                log.export(new OutputStream(){
                    @Override public void write(int one)throws IOException{
                        blocked.countDown();
                        try{if(!resume.await(8,TimeUnit.SECONDS))throw new IOException("timeout");}
                        catch(InterruptedException e){throw new IOException(e);}
                    }
                });
                return null;
            });
            test(blocked.await(5,TimeUnit.SECONDS),"waiting for provider");
            Future<?> crash=pool.submit(()->{log.pin(failure);log.append(failure);return null;});
            crash.get(3,TimeUnit.SECONDS);resume.countDown();send.get(5,TimeUnit.SECONDS);
        }finally{resume.countDown();pool.shutdownNow();}
        OutputStream unavailable=new OutputStream(){public void write(int one)throws IOException{throw new IOException();}};
        for(int i=0;i<80;i++){
            try{log.export(unavailable);throw new AssertionError("provider error ignored");}
            catch(IOException expected){}
        }
        test(log.clear(),"snapshot cleanup");
    }
    static void tornSnapshot(File dir)throws Exception{
        String old=movement(100)+"\n",later=movement(101)+"\n";
        String torn="1700000000101 audio_ready stream 123456 ms=99 flow=2 queue_ms=0 source_ms=22 bind_ms=34";
        for(int count:new int[]{1,2}){
            // After restart the user may export before recording resumes.
            // Recovery then replaces the torn tail with fewer or more bytes.
            LogStore log=new LogStore(dir);
            Files.writeString(log.part(0).toPath(),old+torn);
            try(LogStore.Snapshot view=log.snapshot()){
                test(log.size()==old.length()+torn.length(),"snapshot must not repair the file");
                for(int i=0;i<count;i++)log.append(later);
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                view.writeReport(data,()->false);
                String report=data.toString("UTF-8");
                test(report.contains(old)&&!report.contains(later),"snapshot changed after tail recovery");
            }
            test(export(log).equals(old+later.repeat(count)),"live log after recovery");
            test(log.clear(),"recovered snapshot cleanup");
        }
        String partial="x".repeat(LogStore.MAX_ROW-1),full=partial+"\n";
        for(String saved:new String[]{"",partial,full,full+partial}){
            LogStore log=new LogStore(dir,2*LogStore.MAX_ROW-1);
            Files.writeString(log.part(0).toPath(),saved);
            try(LogStore.Snapshot view=log.snapshot()){
                log.append(full); // Rotates if the first complete row survived.
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                view.export(data);
                test(data.toString("US-ASCII").equals(saved.startsWith(full)?full:""),"snapshot row boundary");
            }
            test(log.clear(),"boundary cleanup");
        }
    }
    static void streaming(File dir)throws Exception{
        LogStore log=new LogStore(dir);
        log.pin("1700000000000 crash 4 type=NullPointerException\n");
        String old="1700000000000 play_move_ms next 75 flow=4 utc=2023-11-14T22:13:20Z\n";
        String block=old+movement(102)+"\n1700000000000 event 4 query=PRIVATE_TOKEN\n";
        Files.writeString(log.part(0).toPath(),block.repeat(3000));
        long before=log.size();
        ByteArrayOutputStream reference=new ByteArrayOutputStream();
        try(LogStore.Snapshot view=log.snapshot()){
            LogExport txt=new LogExport(reference,view.pinned);
            view.export(txt);txt.finish();
        }
        class Capture extends ByteArrayOutputStream{
            boolean closed;
            @Override public void close(){closed=true;}
        }
        Capture cancelled=new Capture();
        for(boolean initial:new boolean[]{true,false}){
            try(LogStore.Snapshot view=log.snapshot()){
                view.writeReport(cancelled,()->initial||cancelled.size()>0);
                throw new AssertionError("ignored cancellation");
            }catch(InterruptedIOException expected){}
            test(!cancelled.closed&&(initial?cancelled.size()==0:
                cancelled.size()>0&&cancelled.size()<=65536&&cancelled.size()<reference.size()),
                "stop before opening or soon after first write");
        }
        IOException disconnected=new IOException();
        try(LogStore.Snapshot view=log.snapshot()){
            view.writeReport(new OutputStream(){
                @Override public void write(int one)throws IOException{throw disconnected;}
            },()->false);
            throw new AssertionError("disconnect ignored");
        }catch(IOException expected){test(expected==disconnected,"propagate destination failure");}
        Capture result=new Capture();
        try(LogStore.Snapshot view=log.snapshot()){
            log.append("1700000000001 after 3\n");
            view.writeReport(result,()->false);
        }
        String text=result.toString("UTF-8");
        test(!result.closed&&java.util.Arrays.equals(reference.toByteArray(),result.toByteArray())&&
            text.contains("NullPointerException")&&text.contains("Смена трека · 200 изм.")&&
            !text.contains("PRIVATE_TOKEN")&&!text.contains("utc=")&&!text.contains(" after 3"),
            "exact retained filtered TXT, including pin, migration and summary");
        test(log.size()>before&&log.pinned().contains("NullPointerException"),"delivery never clears the journal");
        test(log.clear(),"stream cleanup");
    }
    static void failure(File dir)throws Exception{
        String token="PRIVATE_TOKEN",old="1700000000000 crash 7 screen=likes build=8 version=0.1.1cbt6";
        ClassCastException ex=new ClassCastException(token);
        ex.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("com.private."+token,"secret",token,80),
            new StackTraceElement("android.widget.ListView","removeUnusedFixedViews",token,2001),
            new StackTraceElement("app.local.yandexmusicbld.RsMotion$Page","onLayout",token,105)});
        String record=old+new TraceLine().error(ex).fields()+" utc=2023-11-14T22:13:20Z\n";
        test(LogEvent.failure(record)&&!record.contains(token)&&!LogEvent.failure(record+"bad\n"),"failure privacy");
        test(LogEvent.javaMatch(record,1700000004512L,4)&&!LogEvent.javaMatch(record,1700000040000L,4)
            &&!LogEvent.javaMatch(record,1700000004512L,5),"native/Java exit de-duplication");
        LogStore log=new LogStore(dir,1024);
        log.append(record);
        test(log.recoverFailure().equals(record),"legacy crash recovery");
        String description=LogEvent.describe(record);
        test(description.contains("15.11.2023 01:13:20.000 МСК")&&description.contains("Мне нравится")
            &&description.contains("0.1.1cbt6")&&description.contains("ClassCastException")
            &&description.contains("ListView.removeUnusedFixedViews")&&description.contains("RsMotion$Page.onLayout:105"),
            "localized failure details");
        for(int i=1;i<=640;i++)log.append("1700000000001 evt "+i+"\n");
        log.close();
        log=new LogStore(dir,1024);
        test(log.size()<=10240&&log.pinned().equals(record)&&!export(log).contains("crash"),"survives rotation");
        Files.write(new File(dir,"failure.new").toPath(),"1700000000000 cr".getBytes(StandardCharsets.US_ASCII));
        test(log.pinned().equals(record),"torn marker does not overwrite crash");
        String replacement="1700000100000 process_exit_error 6 api=37\n";
        log.pin(replacement);
        test(new LogStore(dir).pinned().equals(replacement)&&LogEvent.describe(replacement).contains("не отвечало"),"replace after restart");
        test(log.clear()&&log.pinned().isEmpty()&&log.size()==0,"clear pinned");
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        LogExport out=new LogExport(buffer,record);
        for(int i=1;i<=240;i++){
            byte[] row=("1700000000000 play_move_ms next "+i+" flow="+i+" utc=2023-11-14T22:13:20Z\n").getBytes(StandardCharsets.US_ASCII);
            out.write(row,0,9);out.write(row,9,row.length-9);
        }
        byte[] bad="bad record\n1700000000000 event 4 url=https://secret\n".getBytes(StandardCharsets.US_ASCII);
        out.write(bad);out.finish();
        String ready=buffer.toString("UTF-8");
        test(ready.contains("msk=2023-11-15T01:13:20.000+03:00")&&!ready.contains("utc=")
            &&ready.contains("Смена трека · 200 изм. · медиана 140 мс · p95 230 мс · макс. 240 мс")
            &&ready.contains("type=ClassCastException")&&!ready.contains(token)&&!ready.contains("secret"),"Moscow export/summary");
        buffer.reset();
        out=new LogExport(buffer,record);out.write(record.getBytes(StandardCharsets.US_ASCII));out.finish();
        test(buffer.toString("UTF-8").split("type=ClassCastException",-1).length==2,"no duplicate pinned record");
        test(new TraceLine().n("over_100ms",2).fields().contains("over_100ms=2"),"frame stats");
    }
    static void concurrent(File dir)throws Exception{
        LogStore log=new LogStore(dir);
        ExecutorService pool=Executors.newFixedThreadPool(4);
        java.util.List<Future<?>> results=new java.util.ArrayList<>();
        for(int i=0;i<4;i++)results.add(pool.submit(()->{
            for(int j=0;j<100;j++)log.append("1700000000000 test "+j+"\n");
            return null;
        }));
        pool.shutdown();for(Future<?> f:results)f.get(20,TimeUnit.SECONDS);
        String snapshot=export(log);
        test(snapshot.split("\n").length==400,"concurrent writes");
        ByteArrayOutputStream copy=new ByteArrayOutputStream(){
            @Override public synchronized void write(byte[] b,int off,int len){
                try{log.append("1700000000010 crash 3\n");}catch(Exception e){throw new AssertionError(e);}
                super.write(b,off,len);
            }
        };
        log.export(copy);
        test(copy.toString("US-ASCII").equals(snapshot),"immutable export boundary");
        test(export(log).endsWith("crash 3\n"),"crash marker");
        test(log.clear(),"end");
    }
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("bld-logs").toFile();
        try{
            privacy();tokens();rotation(dir);activeWriter(dir);fullReport(dir);large(dir);concurrent(dir);failure(dir);
            nestedFailure();legacy(dir);metrics();streamTotals();snapshot(dir);tornSnapshot(dir);streaming(dir);
            System.out.println("PASS: redaction, 2,000 rotation writes, 100 MB cap, recovery, 400 concurrent writes, MSK, timing summaries, nested and legacy crashes, isolated export, cancellable streaming, clear");
        }finally{
            new LogStore(dir).clear();
            if(!dir.delete())throw new IOException();
        }
    }
}
