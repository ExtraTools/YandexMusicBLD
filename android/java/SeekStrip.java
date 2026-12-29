package app.local.yandexmusicbld;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import static app.local.yandexmusicbld.Art.*;

final class SeekStrip extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress;
    SeekStrip(Context c){super(c);p.setColor(ACCENT);}
    void tint(int color){p.setColor(color);}
    void set(int elapsed,int length){
        float next=length>0?Math.min(1,Math.max(0,(float)elapsed/length)):0;
        if(Math.round(progress*getWidth())!=Math.round(next*getWidth()))invalidate();
        progress=next;
    }
    @Override public void onDraw(Canvas c){
        c.drawRoundRect(0,0,getWidth()*progress,getHeight(),dp(2),dp(2),p);
    }
}
