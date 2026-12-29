package app.local.yandexmusicbld;

import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import app.local.yandexmusicbld.Browse.Entry;

/** Track detail, artist choice and playlist picker use the same anchored
 * handle and title. Requests belong to one visible sheet and one account. */
final class RsInfoSheets {
    private final Main m;
    private final RsPanel sheet;
    private final int epoch=Net.epoch;
    private final String origin;
    private RsInfoSheets(Main host,String title){
        m=host;origin=m.page;
        if(m.options!=null)m.options.dismiss();
        sheet=new RsPanel(host,title,"Закрыть");
        sheet.headingLeft();
        m.options=sheet.dialog;
        sheet.dialog.setOnDismissListener(d->{if(m.options==sheet.dialog)m.options=null;});
    }
    private boolean open(){
        return epoch==Net.epoch&&m.active&&!m.isFinishing()&&!m.isDestroyed()&&origin.equals(m.page)
            &&m.options==sheet.dialog&&sheet.dialog.isShowing();
    }
    private void run(Runnable task){
        if(!open())return;
        sheet.dialog.dismiss();task.run();
    }
    static void about(Main host,Track song){
        details(host,song,null).requestCredits(song);
    }
    private void requestCredits(Track song){
        Net.async(epoch,()->{
            long began=SystemClock.elapsedRealtime();
            try{
                String data=Net.decode("credits",Net.bytes("credits",song.id,""));
                Net.ui.post(()->{if(open())credits(song,data,"Нет данных об участниках записи",null);});
            }catch(Exception e){
                Journal.error("api_error","credits",e,began);
                Net.ui.post(()->{
                    if(open())credits(song,"","Не удалось загрузить. Повторить",()->{
                        if(!open())return;
                        credits(song,"","Загрузка…",null);
                        requestCredits(song);
                    });
                });
            }
        });
    }
    static RsInfoSheets details(Main host,Track song,String data){
        RsInfoSheets view=new RsInfoSheets(host,"О треке");
        view.credits(song,data==null?"":data,data==null?"Загрузка…":"Нет данных об участниках записи",null);
        view.sheet.present();
        return view;
    }
    private void credits(Track t,String data,String status,Runnable retry){
        LinearLayout rows=sheet.content;
        rows.removeAllViews();
        rows.setPadding(dp(16),dp(5),dp(16),dp(20));
        TextView title=m.add(rows,m.one(t.title,17,500,PAPER),F,23);
        title.setOnLongClickListener(v->{run(()->TrackSheet.metadata(m,t));return true;});
        m.add(rows,m.one(t.artist,15,400,DIM),F,22);
        m.spacer(rows,15);
        int count=0;
        for(String line:data.split("\n")){
            String[] pair=line.split("\t",2);
            if(pair.length!=2||pair[0].isEmpty()||pair[1].isEmpty())continue;
            LinearLayout row=m.add(rows,m.col(),F,60);
            m.spacer(row,8);
            m.add(row,m.one(pair[0],13,400,DIM),F,17);
            m.spacer(row,3);
            TextView value=m.add(row,m.one(pair[1],17,400,PAPER),F,22);
            value.setTooltipText(pair[1]);
            if(++count>=128)break;
        }
        if(count==0){
            TextView note=m.add(rows,m.txt(status,15,400,DIM),F,W);
            note.setMinimumHeight(dp(60));note.setGravity(Gravity.TOP);
            note.setPadding(0,dp(4),0,0);
            if(retry!=null)note.setOnClickListener(v->{v.setEnabled(false);retry.run();});
        }
        if(sheet.dialog.isShowing())sheet.size(true);
    }
    static boolean artists(Main host,List<Entry> performers){
        List<Entry> artists=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(Entry e:performers)if(e.type.equals("artist")&&Store.numeric(e.id)&&seen.add(e.id))artists.add(e);
        if(artists.isEmpty())return false;
        if(artists.size()==1){host.browse.openEntry(artists.get(0));return true;}
        RsInfoSheets view=new RsInfoSheets(host,"Исполнители");
        LinearLayout rows=view.sheet.content;
        rows.setPadding(0,dp(11),0,dp(36));
        for(Entry artist:artists){
            TextView label=host.add(rows,host.one(artist.title,17,500,PAPER),F,56);
            host.inset(label,16,0);host.hit(label,"",artist.title);
            label.setOnClickListener(v->view.run(()->host.browse.openEntry(artist)));
            label.setOnLongClickListener(v->{view.run(()->host.catalog.peopleMenu(artist));return true;});
        }
        view.sheet.present();return true;
    }
    static void addToList(Main host,Track song){
        List<Entry> recent=host.details.cards.recentLists();
        if(recent!=null){pick(host,song,recent);return;}
        RsInfoSheets view=new RsInfoSheets(host,"Добавить в плейлист");
        view.status("Загрузка…",null);
        view.sheet.present();
        // Only the user's own playlists can be edited. The collection endpoint
        // also returns liked lists and tab markers, which must never go here.
        Net.async(view.epoch,()->{
            long began=SystemClock.elapsedRealtime();
            try{
                List<Entry> rows=Browse.read("playlists","");
                Net.ui.post(()->{if(view.open())view.playlists(song,rows);});
            }catch(Exception e){
                Journal.error("api_error","playlists",e,began);
                Net.ui.post(()->{
                    if(view.open())view.status("Не удалось загрузить. Повторить",()->addToList(host,song));
                });
            }
        });
    }
    static void pick(Main host,Track song,List<Entry> rows){
        RsInfoSheets view=new RsInfoSheets(host,"Добавить в плейлист");
        view.playlists(song,rows);view.sheet.present();
    }
    private void status(String text,Runnable retry){
        LinearLayout content=sheet.content;
        content.removeAllViews();
        content.setPadding(dp(16),dp(19),dp(16),dp(24));
        TextView note=m.add(content,m.txt(text,16,400,DIM),F,W);
        note.setGravity(Gravity.TOP);note.setMinimumHeight(dp(64));
        if(retry!=null)note.setOnClickListener(v->run(retry));
    }
    private void playlists(Track t,List<Entry> rows){
        List<Entry> own=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(Entry row:rows)if("playlist".equals(row.type)&&row.scope.isEmpty()&&Store.numeric(row.id)&&seen.add(row.id))own.add(row);
        sheet.label.setTooltipText("Удерживай, чтобы создать плейлист");
        sheet.label.setOnLongClickListener(v->{run(()->m.browse.create(t));return true;});
        if(own.isEmpty()){
            status("Нет плейлистов",null);
            LinearLayout content=sheet.content;
            TextView note=(TextView)content.getChildAt(0);
            note.setMinimumHeight(dp(26));
            TextView create=m.add(content,m.one("Создать плейлист",16,600,MARK),F,44);
            create.setOnClickListener(v->run(()->m.browse.create(t)));
        }else{
            final List<Entry> entries=Browse.ordered(own,number("listSort",0));
            sheet.root.removeView(sheet.scroll);
            // ListView measures and binds only the portion that fits on the
            // screen. Reused rows resolve actions against their current key.
            ListView list=m.add(sheet.root,new ListView(m),F,W);
            list.setDivider(null);list.setDividerHeight(0);
            list.setPadding(0,dp(11),0,dp(24));list.setClipToPadding(false);
            list.setVerticalScrollBarEnabled(false);
            list.setAdapter(new BaseAdapter(){
                public int getCount(){return entries.size();}
                public Entry getItem(int position){return entries.get(position);}
                public long getItemId(int position){return position;}
                public View getView(int position,View prior,ViewGroup parent){
                    PlaylistRow row=prior instanceof PlaylistRow?(PlaylistRow)prior:new PlaylistRow();
                    row.bind(getItem(position));return row;
                }
            });
            list.setOnItemClickListener((parent,row,position,id)->{
                if(position>=0&&position<entries.size())run(()->m.browse.edit(t,entries.get(position).id,false));
            });
        }
        if(sheet.dialog.isShowing())sheet.size(true);
    }
    private final class PlaylistRow extends LinearLayout {
        final ImageView art;
        final TextView label,detail;
        PlaylistRow(){
            super(m);
            setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);m.inset(this,16,0);
            setLayoutParams(new AbsListView.LayoutParams(F,dp(72)));
            if(Artwork.visible()){
                art=m.add(this,new CoverView(m),56,56);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);m.spacer(this,12);
            }else art=null;
            LinearLayout caption=m.add(this,m.col(),0,F,1);
            m.spacer(caption,16);
            label=m.add(caption,m.one("",17,500,PAPER),F,22);
            m.spacer(caption,2);
            detail=m.add(caption,m.one("",14,400,DIM),F,18);
        }
        void bind(Entry entry){
            setTag(entry);label.setText(entry.title);detail.setText(entry.sub);
            if(art!=null)entry.bind(art,Math.max(112,dp(56)));
        }
    }
}
