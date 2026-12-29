package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.List;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Profile selection is a draft. Only the bottom action can enqueue it.
 * A storage or network change while the dialog is up is re-evaluated. */
final class SaveSheet {
    private final Main host;
    private final List<Track> incoming;
    private final boolean review;
    private final String user,group;
    private final ChoiceSheet.Frame frame;
    private final String[][] profiles;
    private final TextView[] titles,sizes;
    private final LinearLayout[] rows;
    private final View[] ticks;
    private final TextView footer,details;
    private int selected;

    static void open(Main host,List<Track> items,long seconds,boolean review){
        if(!host.active||host.isFinishing()||items.isEmpty()||!Net.signed())return;
        if(!blood){RsSavePanel.tracks(host,items,review,seconds);return;}
        String[] data=call("profiles","seconds",seconds).split("\n");
        String[][] profiles=new String[data.length][];
        String pref=Transfers.preferredQuality();
        int at=0;
        for(int i=0;i<data.length;i++){
            profiles[i]=data[i].split("\t");
            if(profiles[i].length!=4)return;
            if(pref.equals(profiles[i][0]))at=i;
        }
        new SaveSheet(host,items,review,profiles,at);
    }
    private SaveSheet(Main host,List<Track> items,boolean review,String[][] profiles,int at){
        this.host=host;this.incoming=items;this.profiles=profiles;
        this.user=Net.uid();this.review=review;this.selected=at;
        String kind=!review?"track":host.page.equals("likes")?"likes":
            host.page.equals("listing")?host.browse.entity:"track";
        group=call("saveGroup","kind",kind,"id",host.browse.entityId,
            "owner",host.browse.owner.isEmpty()?user:host.browse.owner);
        String[] plan=plan();
        frame=new ChoiceSheet.Frame(host,plan[0]);
        LinearLayout list=frame.list;
        if(items.size()==1){
            Track t=items.get(0);
            TextView song=host.add(list,host.one(t.artist.isEmpty()?t.title:t.title+" · "+t.artist,14,610,DIM),F,42);
            host.inset(song,10,0);
        }
        int n=profiles.length;
        rows=new LinearLayout[n];ticks=new View[n];
        titles=new TextView[n];sizes=new TextView[n];
        for(int i=0;i<n;i++){
            int position=i;
            String name=profiles[i][1],size=profiles[i][2];
            LinearLayout row=rows[i]=host.add(list,host.row(),F,W);
            host.inset(row,10,9);row.setMinimumHeight(dp(55));
            host.hit(row,"",name+", примерно "+size);
            row.setFocusable(true);row.setOnClickListener(v->choose(position));
            ticks[i]=host.add(row,new Art(host,"check",MARK,18),22,28);
            host.spacer(row,5);
            titles[i]=host.add(row,host.txt(name,15,710,PAPER),0,W,1);
            host.spacer(row,6);
            sizes[i]=host.add(row,host.one("≈ "+size,13,580,DIM),W,W);
            titles[i].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            sizes[i].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        details=host.add(list,host.txt("",13,530,DIM),F,W);host.inset(details,11,11);
        details.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        host.spacer(frame.shell,6);
        footer=host.add(frame.shell,host.button("",""),F,52);
        footer.setOnClickListener(v->confirm());
        updatePlan(plan);frame.present(rows[at]);
    }
    private String[] plan(){
        String[] profile=profiles[selected];
        long bytes=Long.parseLong(profile[3]);
        return call("saveSheet","signed",1,"count",incoming.size(),"quality",profile[0],
            "estimate",on("saveCopies")?bytes*2:bytes,"copies",get("saveCopies"),
            "free",host.getFilesDir().getUsableSpace(),"offline",get("offline"),
            "wifiOnly",get("wifi"),"wifi",!on("wifi")||Net.transport()==2?1:0).split("\t",-1);
    }
    private void choose(int index){
        if(index==selected)return;
        selected=index;updatePlan(plan());
    }
    private void updatePlan(String[] plan){
        for(int i=0;i<profiles.length;i++){
            boolean active=i==selected;
            ticks[i].setVisibility(active?View.VISIBLE:View.INVISIBLE);
            titles[i].setTextColor(active?MARK:PAPER);sizes[i].setTextColor(active?MARK:DIM);
            rows[i].setSelected(active);rows[i].setBackground(active?rounded(SELECTED,dp(17)):null);
        }
        boolean storage="storage".equals(plan[3]);
        details.setTextColor(storage?MARK:DIM);
        String path="";
        if(on("saveCopies"))path="\n"+PublicAudio.rootName()+"/"+call("saveFolder","quality",profiles[selected][0],"group",group);
        details.setText(plan[1]+(plan[4].isEmpty()?"":" "+plan[4])+path);
        String title=plan[2]+" · "+profiles[selected][2];
        footer.setText(title);footer.setContentDescription(title);
        footer.setAlpha(storage?.55f:1f);
    }
    private void confirm(){
        if(host.options!=frame.dialog||!frame.dialog.isShowing())return;
        if(!frame.current()||!Net.signed()||!Net.uid().equals(user)){frame.dialog.dismiss();return;}
        String[] plan=plan();updatePlan(plan);
        if(plan[3].equals("storage")){
            host.toast(plan[4]);frame.scroll.fullScroll(View.FOCUS_DOWN);
            return;
        }
        frame.dialog.dismiss();
        Transfers.enqueue(incoming,profiles[selected][0],group);host.requestNotifications(false);
        if(plan[3].equals("park")||plan[3].equals("wait"))host.toast(plan[4]);
        else host.toast("В очереди · "+incoming.size());
        if(review)host.go("transfers");else host.changed();
    }
}
