package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;

/** Streams the ring in order. Never loads the log into RAM. Durations use
 * monotonic clocks, including when a device changes its timezone or date. */
final class LogExport extends OutputStream {
    private final OutputStream out;
    private final byte[] pending=new byte[LogStore.MAX_ROW];
    private final Matcher valid=TraceLine.ROW.matcher("");
    private int used;
    private boolean overflow;
    private int rejected,failed;
    private final String pinned;
    private boolean found;
    private static final class Sample {
        final String label;
        final long[] values=new long[200];
        int total;
        Sample(String label){this.label=label;}
        void record(long ms){if(ms>=0)values[total++%values.length]=ms;}
        String describe(){
            if(total==0)return "";
            int count=Math.min(total,values.length);
            long[] sorted=Arrays.copyOf(values,count);Arrays.sort(sorted);
            return "# "+label+" · "+count+" изм. · медиана "+sorted[(count-1)/2]+
                " мс · p95 "+sorted[(95*count+99)/100-1]+" мс · макс. "+sorted[count-1]+" мс\n";
        }
    }
    // Unlike the latency percentiles, traffic totals span the entire ring.
    // Each optional field can cover a different subset of closed streams.
    private static final class Total {
        int known;
        long sum;
        void add(long value){
            if(value<0)return;
            known++;
            if(sum>=0)sum=value>Long.MAX_VALUE-sum?-1:sum+value;
        }
        String show(int streams,String unit){
            if(known==0)return "нет данных";
            return (sum<0?"переполнение":sum+unit)+(known==streams?"":" ("+known+" из "+streams+")");
        }
    }
    private final Total bodies=new Total(),ranges=new Total(),repeat=new Total(),lead=new Total(),saved=new Total();
    private int started,unstarted,direct,badStreams;
    private static long value(String row,int at){
        int stop=row.indexOf(' ',at);
        try{return Long.parseLong(row.substring(at,stop<0?row.length():stop));}
        catch(NumberFormatException ignored){return -1;}
    }
    private static long field(String row,String key){
        int at=row.indexOf(key);
        return at<0||row.indexOf(key,at+1)>=0?-1:value(row,at+key.length());
    }
    private void stream(String row,int at){
        long bytes=value(row,at);
        if(bytes<0){badStreams++;return;}
        bodies.add(bytes);
        long requests=field(row," ranges=");
        if(requests>0&&requests<=Integer.MAX_VALUE)ranges.add(requests);
        long again=field(row," repeat_b="),prefix=field(row," lead_b=");
        if(again<=bytes)repeat.add(again);
        if(prefix<=bytes)lead.add(prefix);
        // Reading a completed download can supply more than the HTTPS body.
        saved.add(field(row," saved_b="));
        long play=field(row," started=");
        if(play==1)started++;else if(play==0)unstarted++;
    }
    private void traffic()throws IOException{
        int count=bodies.known;
        if(count==0&&badStreams==0&&direct==0)return;
        put("# Аудиопотоки · весь сохранённый журнал\n");
        if(count>0){
            int unknown=count-started-unstarted;
            put("# Закрытых потоков StreamCache · "+count+
                (unknown==count?" · о запуске плеера нет данных":" · с запуском плеера "+started+" · без запуска "+unstarted+
                    (unknown>0?" · без отметки "+unknown:""))+"\n");
            put("# Прочитано из тел ответов HTTPS · "+bodies.show(count," Б")+" · запросов диапазонов · "+ranges.show(count,"")+"\n");
            put("# Повторно · "+repeat.show(count," Б")+" · предзагрузка префикса · "+lead.show(count," Б")+"\n");
            put("# Из скачанного файла после переключения в том же потоке · "+saved.show(count," Б")+"\n");
        }
        if(badStreams>0)put("# Пропущено записей stream_stats с неверным размером · "+badStreams+"\n");
        if(direct>0)put("# Прямых открытий в обход StreamCache · "+direct+"\n");
        put("# Объём прямых потоков и общий трафик телефона не измеряются.\n");
    }
    private final Sample change=new Sample("Смена трека"),resume=new Sample("Возобновление"),
        start=new Sample("Запуск трека"),retry=new Sample("Восстановление воспроизведения"),
        restart=new Sample("С начала трека"),pause=new Sample("Пауза"),
        source=new Sample("До назначения декодера"),command=new Sample("До команды плееру"),
        api=new Sample("Ответ API"),opened=new Sample("Открытие файла"),
        buffer=new Sample("Буферизация"),seek=new Sample("Перемотка"),
        screen=new Sample("Открытие экрана"),link=new Sample("Получение ссылки"),
        net=new Sample("Открытие потока"),image=new Sample("Загрузка приоритетной обложки");
    LogExport(OutputStream dest,String last)throws IOException{
        out=new BufferedOutputStream(dest,32768);
        pinned=LogEvent.failure(last)?LogEvent.normalized(last.trim()):"";
        put("# YandexMusicBLD · Журнал событий · МСК (UTC+03:00)\n"+
            "# Время Unix в мс, событие, действие, значение и параметры. Сводка в конце файла.\n"+
            "# flow связывает этапы воспроизведения. play_move_ms — до первого замера движения позиции.\n");
    }
    private void put(String text)throws IOException{out.write(text.getBytes(StandardCharsets.UTF_8));}
    @Override public void write(int one)throws IOException{
        if(one=='\n'){line();return;}
        if(used<pending.length)pending[used++]=(byte)one;else overflow=true;
    }
    @Override public void write(byte[] raw,int off,int len)throws IOException{
        int until=off+len;
        while(off<until){
            int end=off;
            while(end<until&&raw[end]!='\n')end++;
            int count=Math.min(end-off,pending.length-used);
            System.arraycopy(raw,off,pending,used,count);
            used+=count;overflow|=count!=end-off;
            if(end<until)line();
            off=end+1;
        }
    }
    private void line()throws IOException{
        if(!overflow&&used>0){
            String text=new String(pending,0,used,StandardCharsets.US_ASCII);
            if(LogEvent.timestamp(text)>0&&valid.reset(text).region(14,text.length()).matches()){
                String row=LogEvent.normalized(text);
                if(pinned.equals(row))found=true;
                // Current rows are already ASCII with Moscow timestamps.
                // Re-encode only when migrating a legacy timestamp.
                if(row==text)out.write(pending,0,used);
                else put(row);
                out.write('\n');
                collect(row);
            }else rejected++;
        }else if(overflow)rejected++;
        used=0;overflow=false;
    }
    private void collect(String row){
        int end=row.indexOf(' ',14);
        if(end<=14)return;
        String tag=row.substring(14,end);
        Sample metric;
        switch(tag){
            case "play_move_ms":
                if(row.startsWith(" resume ",end)||row.startsWith(" gain ",end))metric=resume;
                else if(row.startsWith(" select ",end)||row.startsWith(" start ",end))metric=start;
                else if(row.startsWith(" retry ",end))metric=retry;
                else if(row.startsWith(" restart ",end))metric=restart;
                else metric=change;
                break;
            case "play_failed":failed++;return;
            case "play_source":
                // An existing decoder first seen on return from start()
                // supplies a flow ID, not an assignment latency.
                if(LogEvent.number(row,"at_start")==1)return;
                metric=source;break;
            case "pause_ms":metric=pause;break;
            case "document_open_ms":metric=opened;break;
            case "api_response":api.record(LogEvent.number(row,"ms",-1));return;
            case "play_start_ms":metric=command;break;
            case "buffer_end":buffer.record(LogEvent.number(row,"ms",-1));return;
            case "seek_ms":metric=seek;break;
            case "screen_ready_ms":metric=screen;break;
            case "stream_resolved_ms":metric=link;break;
            case "stream_stats":stream(row,end+1);return;
            case "stream_open_ms":metric=net;break;
            case "art_ready_ms":
                // Artwork only logs *slow* low-priority jobs. Mixing that
                // partial sample into the complete high-priority one biases it.
                if(LogEvent.number(row,"priority")<2)return;
                metric=image;break;
            default:return;
        }
        int start=end+1;
        if(Character.isLetter(row.charAt(start)))start=row.indexOf(' ',start)+1;
        long ms=value(row,start);
        // stream_direct records intent before setDataSource. Count only
        // successful direct opens, never both events.
        if(metric==net&&ms>=0&&field(row," direct=")==1)direct++;
        metric.record(ms);
    }
    void finish()throws IOException{
        if(!pinned.isEmpty()&&!found)put("# Последний сохранённый сбой\n"+pinned+"\n");
        put("# Сводка · до 200 последних измерений каждого вида\n");
        for(Sample s:new Sample[]{start,change,resume,pause,restart,retry,source,command,seek,buffer,link,net,api,opened,image,screen})put(s.describe());
        if(failed>0)put("# Ошибок воспроизведения за весь журнал · "+failed+"\n");
        traffic();
        if(rejected>0||used>0)put("# Пропущено повреждённых строк "+(rejected+(used>0?1:0))+"\n");
        out.flush();
    }
}
