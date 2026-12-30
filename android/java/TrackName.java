package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.TextView;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Decorations never contaminate the metadata used by search, share and
 * the Android media session. Centre the words between equal side reserves. */
final class TrackName extends TextView {
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick=new Path();
    private final boolean centred;
    private boolean tag,saved,row,artBadge;
    private Drawable tagIcon,checkIcon;
    private int side;
    TrackName(Main host,float size,int weight,int color,boolean centre){
        super(host);centred=centre;
        setSingleLine();setHorizontallyScrolling(false);setEllipsize(TextUtils.TruncateAt.END);
        setTextSize(size);setTypeface(type(weight));setTextColor(color);
        setIncludeFontPadding(false);setLetterSpacing(-.005f);
        setGravity(centre?Gravity.CENTER:Gravity.CENTER_VERTICAL|Gravity.START);
        brush.setTypeface(type(800));brush.setTextAlign(Paint.Align.CENTER);
        brush.setStrokeJoin(Paint.Join.ROUND);brush.setStrokeCap(Paint.Cap.ROUND);
    }
    TrackName artworkBadge(boolean external){artBadge=external;return this;}
    TrackName library(){row=true;return this;}
    TrackName song(Track track,String title){
        boolean explicit=track!=null&&track.explicit;
        boolean downloaded=track!=null&&(row?track.local()||Offline.saved(track)
            :centred&&!artBadge&&!track.local()&&Offline.saved(track));
        // Rechecking the download flag matters even with the same Track.
        if(side>0&&tag==explicit&&saved==downloaded&&title.contentEquals(getText()))return this;
        tag=explicit;saved=downloaded;
        side=dp(row?14:16);
        int reserve=tag||saved?side+dp(5):0;
        int left=centred?reserve:saved?dp(20):0;
        int right=centred?reserve:tag?(row?reserve:dp(22)):0;
        if(tag&&tagIcon==null)tagIcon=RsResources.symbol("explicit");
        if(saved&&checkIcon==null)checkIcon=RsResources.symbol("check");
        setPadding(left,0,right,0);setText(title);
        setContentDescription(title+(tag?", Explicit":"")+(saved?", скачано":""));
        invalidate();return this;
    }
    @Override protected void onDraw(Canvas canvas){
        if(!tag&&!saved){super.onDraw(canvas);return;}
        int save=canvas.save();
        canvas.clipRect(getScrollX()+getPaddingLeft(),0,getScrollX()+getWidth()-getPaddingRight(),getHeight());
        super.onDraw(canvas);canvas.restoreToCount(save);
        Layout layout=getLayout();if(layout==null||layout.getLineCount()==0)return;
        float mid=getHeight()*.5f,s=side;
        if(tag&&tagIcon!=null){
            float end=Math.min(getWidth()-getPaddingRight(),getPaddingLeft()+layout.getLineRight(0)-getScrollX());
            int x=Math.min(getWidth()-side,Math.round(end)+dp(centred||row?5:4));
            mark(canvas,tagIcon,x,side,getCurrentTextColor(),centred||row?179:204);
        }else if(tag){
            float left=Math.min(getWidth()-s-dp(1),getCompoundPaddingLeft()+layout.getLineRight(0)-getScrollX()+dp(5));
            brush.setColor(getCurrentTextColor());brush.setAlpha(190);
            brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(Math.max(1,s*.09f));
            canvas.drawRoundRect(left,mid-s*.5f,left+s,mid+s*.5f,s*.23f,s*.23f,brush);
            brush.setStyle(Paint.Style.FILL);brush.setTextSize(s*.82f);
            canvas.drawText("E",left+s*.5f,mid-(brush.ascent()+brush.descent())*.5f,brush);
        }
        if(saved&&checkIcon!=null){
            int x=Math.max(0,Math.round(getPaddingLeft()+layout.getLineLeft(0)-getScrollX())-dp(centred?21:20));
            mark(canvas,checkIcon,x,dp(centred?18:15),centred?ACCENT:MARK,255);
        }else if(saved){
            float left=Math.max(dp(1),getCompoundPaddingLeft()+layout.getLineLeft(0)-getScrollX()-dp(5)-s);
            brush.setColor(row?MARK:ACCENT);brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(s*.15f);
            tick.rewind();tick.moveTo(left+s*.08f,mid);tick.lineTo(left+s*.35f,mid+s*.28f);
            tick.lineTo(left+s*.9f,mid-s*.32f);canvas.drawPath(tick,brush);
        }
    }
    private void mark(Canvas canvas,Drawable icon,int x,int dim,int color,int alpha){
        int y=(getHeight()-dim)/2;
        icon.setBounds(x,y,x+dim,y+dim);icon.setTint(color);icon.setAlpha(alpha);icon.draw(canvas);
    }
}
