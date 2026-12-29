package app.local.yandexmusicbld;

import android.graphics.*;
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
    private boolean tag,saved,row;
    private int side;
    TrackName(Main host,float size,int weight,int color,boolean centre){
        super(host);centred=centre;
        setSingleLine();setEllipsize(TextUtils.TruncateAt.END);
        setTextSize(size);setTypeface(type(weight));setTextColor(color);
        setIncludeFontPadding(false);setLetterSpacing(-.005f);
        setGravity(centre?Gravity.CENTER:Gravity.CENTER_VERTICAL|Gravity.START);
        brush.setTypeface(type(800));brush.setTextAlign(Paint.Align.CENTER);
        brush.setStrokeJoin(Paint.Join.ROUND);brush.setStrokeCap(Paint.Cap.ROUND);
    }
    TrackName library(){row=true;return this;}
    TrackName song(Track track,String title){
        tag=track!=null&&track.explicit;
        saved=track!=null&&((centred&&!track.local()&&Offline.saved(track))||(!blood&&row&&(track.local()||Offline.saved(track))));
        side=Math.min(dp(17),Math.max(dp(12),Math.round(getTextSize()*.78f)));
        int reserve=tag||saved?side+dp(5):0;
        setPadding(centred?reserve:saved?side+dp(5):0,0,centred||tag?reserve:0,0);setText(title);
        setContentDescription(title+(tag?", Explicit":"")+(saved?", скачано":""));
        invalidate();return this;
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(!tag&&!saved)return;
        Layout layout=getLayout();if(layout==null||layout.getLineCount()==0)return;
        float mid=getHeight()*.5f,s=side;
        if(tag){
            float left=Math.min(getWidth()-s-dp(1),getCompoundPaddingLeft()+layout.getLineRight(0)-getScrollX()+dp(5));
            brush.setColor(getCurrentTextColor());brush.setAlpha(190);
            brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(Math.max(1,s*.09f));
            canvas.drawRoundRect(left,mid-s*.5f,left+s,mid+s*.5f,s*.23f,s*.23f,brush);
            brush.setStyle(Paint.Style.FILL);brush.setTextSize(s*.82f);
            canvas.drawText("E",left+s*.5f,mid-(brush.ascent()+brush.descent())*.5f,brush);
        }
        if(saved){
            float left=Math.max(dp(1),getCompoundPaddingLeft()+layout.getLineLeft(0)-getScrollX()-dp(5)-s);
            brush.setColor(blood?0xffffadb6:row?MARK:ACCENT);brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(s*.15f);
            tick.rewind();tick.moveTo(left+s*.08f,mid);tick.lineTo(left+s*.35f,mid+s*.28f);
            tick.lineTo(left+s*.9f,mid-s*.32f);canvas.drawPath(tick,brush);
        }
    }
}
