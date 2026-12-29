package app.local.yandexmusicbld;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import static app.local.yandexmusicbld.Browse.Entry;

/** One server shelf, its independent lanes and presentation metadata.
 * Artist portraits, colours and button headers never become part of a URL
 * or a navigation argument. All data is read before posting to the UI. */
final class FeedPanes {
    final List<String> labels=new ArrayList<>();
    final List<List<Entry>> pages=new ArrayList<>();
    final Map<Entry,Style> styles=new IdentityHashMap<>();
    static final class Style {
        final String portrait,format,date;
        final int bg,fg;
        Style(String[] fields,boolean release){
            bg=tint(fields[release?6:5],0xff292932);
            fg=release?0xffffffff:tint(fields[6],0xffffffff);
            portrait=release?fields[5]:"";
            format=release?fields[7]:"";
            date=release?fields[8]:"";
        }
        private static int tint(String hex,int fallback){
            if(hex.length()==6)try{return 0xff000000|Integer.parseInt(hex,16);}
            catch(NumberFormatException ignored){}
            return fallback;
        }
    }
    static boolean supported(String type){
        switch(type){
            case "WAVES":case "SETS_BY_WAVES":case "IN_STYLE":
            case "NEW_RELEASES":case "EDITORIAL_NEW_RELEASES":return true;
            default:return false;
        }
    }
    static FeedPanes read(String source){
        FeedPanes result=new FeedPanes();
        List<Entry> lane=new ArrayList<>();
        for(String row:source.split("\n")){
            String[] f=row.split("\t",-1);
            if(f.length==2&&f[0].equals("@tab")){
                lane=new ArrayList<>();result.labels.add(f[1]);result.pages.add(lane);
                continue;
            }
            Entry e;
            if(f.length==7&&f[0].equals("vibe")){
                e=new Entry("station",f[1],"",f[2],f[3],f[4]);
                result.styles.put(e,new Style(f,false));
            }else if(f.length==9&&f[0].equals("release")){
                e=new Entry("album",f[1],"",f[2],f[3],f[4]);
                result.styles.put(e,new Style(f,true));
            }else e=Entry.from(f);
            if(e!=null){
                if(result.pages.isEmpty())result.pages.add(lane);
                lane.add(e);
            }
        }
        return result.pages.isEmpty()?null:result;
    }
}
