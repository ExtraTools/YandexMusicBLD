package app.local.yandexmusicbld;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** A list owns its row shape. Rebinding only changes the song, position
 * and dynamic marks. Never capture the old position in a recycled button. */
final class RsSongRow extends LinearLayout {
    private final Main host;
    private final RsRowLead lead;
    private final TrackName title;
    private final TextView subtitle;
    private final View menu;
    private final boolean upNext,album,podcast;
    private Track song;
    private int position;
    String currentId(){return song==null?"":song.id;}

    RsSongRow(Main host,int index,int rank){
        super(host);
        this.host=host;
        setGravity(Gravity.CENTER_VERTICAL);
        upNext=host.immersiveQueue();
        boolean player=upNext||"player".equals(host.page);
        boolean listing=index>=0&&"listing".equals(host.page);
        boolean numbered=listing&&"album".equals(host.browse.entity);
        album=numbered&&host.browse.record!=null;
        podcast=album&&"Подкаст".equals(host.browse.record.label);

        lead=new RsRowLead(host,numbered,rank>0||listing&&"chart".equals(host.browse.entity));
        host.add(this,lead,lead.span(),52);
        LinearLayout labels=host.add(this,host.col(),0,Main.W,1);
        title=host.add(labels,new TrackName(host,16,600,player?WHITE:PAPER,false).library(),Main.F,host.lineBox(23));
        subtitle=host.add(labels,host.one("",upNext?14:15,upNext?400:490,
            upNext?0xb8ffffff:player?0x99ffffff:DIM),Main.F,host.lineBox(22));
        if(upNext){
            TextView time=host.add(this,host.one("",13,500,0xb3ffffff),Main.W,48);
            time.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
            time.setMinWidth(dp(44));time.setMaxWidth(dp(66));time.setPadding(dp(9),0,dp(10),0);
            menu=time;
        }else menu=host.add(this,new Art(host,"menu",player?0xbfffffff:DIM,23),44,48);
        menu.setOnClickListener(v->host.menu(song,position));
        menu.setFocusable(false);
    }
    void bind(Track t,int row,int rank){
        boolean changed=song!=t;
        position=row;song=t;
        Track playing=current();
        boolean selected=!upNext&&playing!=null&&playing.id.equals(t.id)&&(!"queue".equals(host.page)||row==index);
        title.song(t,t.title);
        lead.bind(t,selected,rank>0?rank-1:row,title,upNext);
        int pad=upNext?Math.max(0,(host.contentWidth()-680)/2):0;
        setPadding(dp(pad+lead.gutter()),dp(upNext?6:12),dp(pad+6),dp(upNext?10:12));
        String by=podcast?t.episodeDate():t.artist;
        if(album&&!podcast&&t.ms>0){
            String duration=clock(t.ms);
            by=by.isEmpty()||host.visible.size()>1&&host.browse.record.credit.equals(by)?duration:by+" · "+duration;
        }
        subtitle.setVisibility(by.isEmpty()?View.GONE:View.VISIBLE);
        if(!by.contentEquals(subtitle.getText()))subtitle.setText(by);
        if(!changed)return;
        String duration=upNext&&t.ms>0?clock(t.ms):"";
        if(upNext)((TextView)menu).setText(duration.isEmpty()?"…":duration);
        menu.setContentDescription("Ещё · "+t.title+(duration.isEmpty()?"":" · "+duration));
    }
}
