package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** The five proportional bars in the format badge, not the radio tab icon. */
final class SignalMark extends View {
    private static final float[] HEIGHT={.26f,.62f,1,.48f,.76f};
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    SignalMark(Context context,int tint){super(context);paint.setColor(tint);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    @Override protected void onDraw(Canvas canvas){
        float w=getWidth(),h=getHeight(),r=w*.06f;
        for(int i=0;i<HEIGHT.length;i++){
            float x=i*w*.22f,y=(1-HEIGHT[i])*h*.5f;
            canvas.drawRoundRect(x,y,x+2*r,h-y,r,r,paint);
        }
    }
}
