package app.local.yandexmusicbld;

import android.os.Bundle;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

/** Android caps the size of saved instance state. Large lists stay in the
 * process only. Cold restore falls back to a safe page below a lost feed. */
final class ScreenMemory {
    private final Browse.Memory catalog;
    private final Landing.Memory landing;
    private final List<Track> matches;
    private final Map<String,String> filters,anchors;
    private final String query,account,sections;
    private final LoginPanel login;
    private final RsInlineLyrics.Memory lyrics;
    private final News.Memory news;
    private final int epoch,next,pages;
    ScreenMemory(Main h){
        catalog=new Browse.Memory(h.browse);landing=new Landing.Memory(h.landing);
        login=h.signIn;account=Net.uid();epoch=Net.epoch;
        // Login may invalidate the old search before the next draw. A
        // rotation in that window must not label it with the new epoch.
        boolean keep=h.searchPanel.owns(epoch);
        matches=keep?new ArrayList<>(h.matches):Collections.emptyList();
        query=keep?h.query:"";sections=keep?h.searchPanel.sections:"";
        next=keep?h.searchPanel.next:0;pages=keep?h.searchPanel.pages:0;
        filters=new HashMap<>(h.listQueries);anchors=new HashMap<>(h.anchors);
        lyrics=new RsInlineLyrics.Memory(h);news=new News.Memory(h.news);
    }
    private static Bundle subset(Map<String,Integer> map){
        Bundle data=new Bundle();
        // Keep recent entries including the current page. No song IDs or
        // text queries go into the saved Android instance state.
        ArrayList<String> keys=new ArrayList<>(map.keySet());
        for(int i=keys.size()-1;i>=0&&data.size()<45;i--){
            String key=keys.get(i);
            if(key.length()<=190)data.putInt(key,map.get(key));
        }
        return data;
    }
    private static void restoreInts(Bundle values,Map<String,Integer> to){
        if(values==null)return;
        for(String k:values.keySet())to.put(k,values.getInt(k));
    }
    static void save(Main h,Bundle out){
        h.remember();h.downloads.save(out);out.putBoolean("issuesOnly",h.issuesOnly);out.putInt("activeBand",h.activeBand);
        out.putBoolean("audioOnly",h.audioOnly);out.putBoolean("timingsOnly",h.timingsOnly);
        out.putString("page",h.page);out.putString("tab",h.tab);
        out.putBundle("positions",subset(h.positions));out.putBundle("offsets",subset(h.offsets));
        ArrayList<String> stack=new ArrayList<>();
        for(String page:h.stack){if(stack.size()>=48)break;stack.add(page);}
        out.putStringArrayList("back",stack);
    }
    private static boolean transientPage(String page){
        return page.equals("listing")||page.equals("browse")||page.startsWith("landing/")||page.startsWith("tag/");
    }
    static void restore(Main h,Bundle state,Object retained){
        h.downloads.restore(state);h.issuesOnly=state.getBoolean("issuesOnly");h.activeBand=Math.max(0,Math.min(9,state.getInt("activeBand",4)));
        h.audioOnly=!h.issuesOnly&&state.getBoolean("audioOnly");
        h.timingsOnly=!h.issuesOnly&&!h.audioOnly&&state.getBoolean("timingsOnly");
        h.page=state.getString("page","home");h.tab=state.getString("tab","home");
        restoreInts(state.getBundle("positions"),h.positions);restoreInts(state.getBundle("offsets"),h.offsets);
        ArrayList<String> previous=state.getStringArrayList("back");
        if(previous!=null)h.stack.addAll(previous);
        if(retained instanceof ScreenMemory){
            ScreenMemory m=(ScreenMemory)retained;
            if(m.epoch==Net.epoch)h.signIn=m.login;
            if(m.epoch==Net.epoch&&m.account.equals(Net.uid())){
                h.words.restore(m.lyrics);h.news.restore(m.news);
                h.query=m.query;h.matches.addAll(m.matches);h.listQueries.putAll(m.filters);h.anchors.putAll(m.anchors);
                h.searchPanel.next=m.next;h.searchPanel.pages=m.pages;h.searchPanel.sections=m.sections;
                h.landing.restore(m.landing);h.browse.restore(m.catalog);
                return;
            }
        }
        h.stack.removeIf(ScreenMemory::transientPage);
        if(transientPage(h.page)){
            if(!h.stack.isEmpty())h.page=h.stack.pop();
            else h.tab=h.page="home";
        }
    }
}
