package app.local.yandexmusicbld;

import android.content.SharedPreferences;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

/** One bounded, account- and context-specific preview of the station rail.
 * The cover bytes stay in Artwork's normal cache. The API is always refreshed. */
final class StationSnapshot {
    static final String KEY="home.stationPreview";
    private static final long DAY=86_400_000L;
    private static final int LIMIT=24576;

    static String context(String seed){
        return String.join("\t",Net.uid(),get("family"),get("lessAi"),seed);
    }
    static List<String[]> rows(String data){
        List<String[]> result=new ArrayList<>(16);
        Set<String> seen=new HashSet<>();
        for(String row:data.split("\n")){
            String[] parts=row.split("\t",-1);
            if(parts.length!=7||parts[0].isEmpty()||parts[1].isEmpty()||!seen.add(parts[0]))continue;
            result.add(parts);
            if(result.size()==16)break;
        }
        return result;
    }
    static List<String[]> restore(String context){
        if(on("private")||!Net.signed())return Collections.emptyList();
        String text=get(KEY);
        if(text.isEmpty()||text.length()>LIMIT)return Collections.emptyList();
        int time=text.indexOf('\n'),body=text.indexOf('\n',time+1);
        if(time<1||body<=time||!context.equals(text.substring(time+1,body)))return Collections.emptyList();
        try{
            long written=Long.parseLong(text.substring(0,time)),now=System.currentTimeMillis();
            if(written<=0||written>now||now-written>DAY)return Collections.emptyList();
        }catch(NumberFormatException malformed){return Collections.emptyList();}
        return rows(text.substring(body+1));
    }
    static void save(String context,List<String[]> rows){
        if(on("private")||!Net.signed()||rows.isEmpty())return;
        StringBuilder text=new StringBuilder().append(System.currentTimeMillis()).append('\n').append(context).append('\n');
        SharedPreferences.Editor edit=prefs.edit();
        for(String[] row:rows){
            String id=row[0],name=row[1];
            if(id.length()<850&&name.length()<300){
                String key=Wheel.key(id);
                if(!name.equals(get(key)))edit.putString(key,name);
            }
            // Do not store signed URLs, query strings or promotional links.
            if(row[3].indexOf('?')>=0||row[3].indexOf('#')>=0||row[3].indexOf('@')>=0)continue;
            String line=String.join("\t",row);
            if(text.length()+line.length()+1<=LIMIT)text.append(line).append('\n');
        }
        if(text.length()<=LIMIT)edit.putString(KEY,text.toString());
        edit.apply();
    }
}
