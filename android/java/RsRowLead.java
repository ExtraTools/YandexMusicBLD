package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

/** Only visible rows register for pause/play changes. A numeric album index
 * replaces the image, so scrolling an album doesn't issue cover requests. */
final class RsRowLead extends FrameLayout {
    private final Main host;
    private final boolean numbered,showArt,chart;
    private final CoverView art;
    private final TextView label;
    private ImageView indicator;
    private boolean selected,registered,wasPlaying;
    private Drawable pauseGlyph,playGlyph;

    RsRowLead(Main h,boolean album,boolean rank){
        super(h);host=h;numbered=album;chart=rank;showArt=!album&&Artwork.visible();
        if(numbered||chart){
            label=h.layer(this,h.one("",15,500,PAPER),chart?24:32,-1,Gravity.START,0,0);
            label.setGravity(Gravity.CENTER);label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }else label=null;
        if(showArt)art=h.layer(this,new CoverView(h),52,52,Gravity.START,chart?28:0,0);
        else art=null;
    }
    int span(){return numbered?36:showArt?(chart?92:64):chart?36:24;}
    int gutter(){return chart?8:showArt||numbered?16:10;}
    void bind(Track song,boolean playingItem,int position){
        if(showArt)host.artwork(art,song,135);
        selected=playingItem;
        if(label!=null){
            label.setVisibility(selected&&!showArt?INVISIBLE:VISIBLE);
            label.setText(Integer.toString(position+1));
        }
        if(selected){
            if(indicator==null){
                int width=showArt?52:numbered?32:20;
                indicator=host.layer(this,new ImageView(host),width,52,Gravity.START,chart&&showArt?28:0,0);
                if(showArt)indicator.setBackground(rounded(0x86000000,dp(11)));
                int icon=showArt?24:16;
                host.inset(indicator,(width-icon)/2,(52-icon)/2);
                pauseGlyph=RsResources.symbol("wave");
                if(pauseGlyph==null)pauseGlyph=getContext().getDrawable(R.drawable.i_wave).mutate();
                playGlyph=RsResources.symbol("play");
                if(playGlyph==null)playGlyph=getContext().getDrawable(R.drawable.i_play).mutate();
                pauseGlyph.setTint(showArt?ACCENT:MARK);playGlyph.setTint(showArt?ACCENT:MARK);
            }
            indicator.setVisibility(VISIBLE);transport();
        }else if(indicator!=null)indicator.setVisibility(GONE);
        register(isAttachedToWindow()&&selected);
    }
    void transport(){
        if(!selected)return;
        boolean playing=Playback.playing();
        if(playing==wasPlaying&&indicator.getDrawable()!=null)return;
        wasPlaying=playing;indicator.setImageDrawable(playing?pauseGlyph:playGlyph);
        indicator.setContentDescription(playing?"Сейчас играет":"Пауза");
    }
    private void register(boolean value){
        if(value==registered)return;
        registered=value;
        if(value)host.activeRows.add(this);else host.activeRows.remove(this);
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();register(selected);transport();}
    @Override protected void onDetachedFromWindow(){register(false);super.onDetachedFromWindow();}
}
