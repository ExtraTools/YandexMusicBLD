package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** SaveSheet in RS. Choosing a profile only edits this dialog's draft.
 * Validate the account, connection and space again on confirmation. */
final class RsSavePanel {
    private final Main host;
    private final int epoch=Net.epoch;
    private final String user=Net.uid(),page,group;
    private final List<Track> incoming;
    private final boolean review,prefs;
    private final RsPanel sheet;
    private final RsQuality.Option[] choices=new RsQuality.Option[4];
    private final String[][] tiers=new String[4][];
    private final TextView submit,destination,caption;
    private int selected;
    private boolean inherited,reading,confirmWhenReady;
    private long available=-1;

    static void preferences(Main m){open(m,Collections.emptyList(),false,0);}
    static void tracks(Main m,List<Track> items,boolean review,long seconds){open(m,items,review,seconds);}
    private static void open(Main m,List<Track> items,boolean review,long seconds){
        if(!m.active||m.isFinishing())return;
        String[] data=call("saveOptions","count",items.size(),"prefs",items.isEmpty()?1:0,"seconds",seconds).split("\n");
        if(data.length!=5)return;
        new RsSavePanel(m,items,review,data);
    }
    private RsSavePanel(Main m,List<Track> tracks,boolean queue,String[] data){
        host=m;page=m.page;
        incoming=new ArrayList<>(tracks);review=queue;prefs=tracks.isEmpty();
        String kind=!review?"track":page.equals("likes")?"likes":page.equals("listing")?m.browse.entity:"track";
        group=prefs?"":call("saveGroup","kind",kind,"id",m.browse.entityId,
            "owner",m.browse.owner.isEmpty()?user:m.browse.owner);
        String[] heading=data[0].split("\t",-1);
        String pref=Transfers.preferredQuality();
        inherited=prefs&&get("downloadQuality").isEmpty();
        if(m.options!=null)m.options.dismiss();
        sheet=new RsPanel(host,heading[0],"Закрыть");
        sheet.heading();
        m.options=sheet.dialog;
        sheet.dialog.setOnDismissListener(d->{if(m.options==sheet.dialog)m.options=null;});
        LinearLayout list=sheet.content;
        list.setPadding(dp(12),0,dp(12),dp(12));
        caption=host.add(list,host.txt(heading[1],14,400,DIM),F,W);
        caption.setGravity(Gravity.CENTER);caption.setMinHeight(dp(prefs?42:24));m.inset(caption,4,0);
        if(prefs){
            // Preserve BLD's optional link with streaming preferences.
            sheet.label.setOnLongClickListener(v->{inherit();return true;});
            caption.setOnClickListener(v->inherit());
            caption.setContentDescription("Как при прослушивании. "+heading[1]);
            caption.setTooltipText("Как при прослушивании");
        }
        m.spacer(list,9);
        for(int i=0;i<tiers.length;i++){
            int index=i;
            String[] t=tiers[i]=data[i+1].split("\t",-1);
            if(i!=0)m.spacer(list,4);
            if(t[0].equals(pref))selected=i;
            choices[i]=new RsQuality.Option(host,list,t[1],t[2],t[3],false);
            choices[i].row.setOnClickListener(v->{
                if(!current())return;
                if(selected!=index)confirmWhenReady=false;
                selected=index;inherited=false;update();
            });
        }
        destination=m.add(list,m.txt("",14,400,DIM),F,W);
        destination.setGravity(Gravity.CENTER);
        destination.setPadding(dp(4),dp(12),dp(4),dp(2));
        destination.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout bottom=m.add(sheet.root,m.col(),F,W);
        bottom.setPadding(dp(16),0,dp(16),dp(16));
        submit=m.add(bottom,m.button("",heading[2]),F,52);
        submit.setOnClickListener(v->confirm());
        update();sheet.present();
        if(!prefs)checkSpace();
    }
    private boolean current(){
        return host.options==sheet.dialog&&host.active&&!host.isFinishing()&&sheet.dialog.isShowing()
            &&host.page.equals(page)&&Net.epoch==epoch&&(prefs||Net.signed()&&Net.uid().equals(user));
    }
    private void inherit(){
        if(!prefs||!current())return;
        inherited=true;selected=0;
        for(int i=0;i<tiers.length;i++)if(tiers[i][0].equals(get("quality")))selected=i;
        update();host.toast("Как при прослушивании");
    }
    private String[] update(){
        for(int i=0;i<choices.length;i++)choices[i].select(i==selected);
        if(prefs){
            caption.setSelected(inherited);destination.setVisibility(View.GONE);
            submit.setContentDescription(inherited?"Сохранить. Как при прослушивании":"Сохранить");
            return null;
        }
        String[] t=tiers[selected];
        long bytes=Long.parseLong(t[4]);
        String[] plan=call("saveSheet","signed",1,"count",incoming.size(),"quality",t[0],
            "estimate",available<0?0:PublicAudio.legacyCopies()?bytes*2:bytes,"copies",PublicAudio.legacyCopies()?1:0,
            "free",available,"offline",get("offline"),
            "wifiOnly",get("wifi"),"wifi",!on("wifi")||Net.transport()==2?1:0).split("\t",-1);
        boolean storage="storage".equals(plan[3]);
        String path=PublicAudio.enabled()?PublicAudio.rootName()+"/"+call("saveFolder","quality",t[0],"group",group)+"/":
            "Загрузки · Скачанные";
        if(PublicAudio.shared())path+="\nФайл будет доступен другим плеерам";
        destination.setText(plan[4].isEmpty()?path:plan[4]+"\n"+path);
        destination.setTextColor(storage?MARK:DIM);
        submit.setText(plan[2]);submit.setAlpha(storage?.55f:1f);
        submit.setContentDescription(plan[2]+". "+t[3]+". "+plan[1]);
        if(sheet.dialog.isShowing())sheet.fit();
        return plan;
    }
    private void confirm(){
        if(!current()){sheet.dialog.dismiss();return;}
        if(prefs){
            put("downloadQuality",inherited?"":tiers[selected][0]);
            sheet.dialog.dismiss();host.changed();return;
        }
        if(confirmWhenReady)return;
        confirmWhenReady=true;
        checkSpace();
    }
    private void checkSpace(){
        if(reading)return;
        reading=true;
        Main.worker.execute(()->{
            long space=app.getFilesDir().getUsableSpace();
            Net.ui.post(()->{
                reading=false;
                boolean submitNow=confirmWhenReady;
                confirmWhenReady=false;
                if(!current())return;
                available=space;
                String[] plan=update();
                if(submitNow)submitPlan(plan);
            });
        });
    }
    private void submitPlan(String[] plan){
        if("storage".equals(plan[3])){
            host.toast(plan[4]);sheet.scroll.fullScroll(View.FOCUS_DOWN);return;
        }
        sheet.dialog.dismiss();
        Transfers.enqueue(incoming,tiers[selected][0],group);host.requestNotifications(false);
        if(plan[3].equals("park")||plan[3].equals("wait"))host.toast(plan[4]);
        else host.toast("В очереди · "+incoming.size());
        if(review)host.go("transfers");else host.changed();
    }
}
