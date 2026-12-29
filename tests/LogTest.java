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
        test(!TraceLine.TAG.matcher("a.b").matches()&&!TraceLine.OP.matcher(secret).matches(),"reject metadata");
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
            privacy();rotation(dir);large(dir);concurrent(dir);
            System.out.println("PASS: redaction, 2,000 rotations test writes, 100 MB cap, recovery, 400 concurrent writes, export, clear");
        }finally{
            new LogStore(dir).clear();
            if(!dir.delete())throw new IOException();
        }
    }
}
