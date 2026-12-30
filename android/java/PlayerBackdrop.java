package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import java.util.Arrays;

/** The player keeps its colour across rebinding. A late thumbnail or the next
 * track can interrupt a fade at the last displayed colour. Keep two gradients
 * at most and never capture the screen or retain a cover bitmap here. */
final class PlayerBackdrop extends Drawable {
    private final Paint brush=new Paint(Paint.DITHER_FLAG);
    private int[] before,after;
    private Shader source,target;
    private long started;
    private int opacity=255;
    private float visible=1;
    private boolean painted,oled,art;
    private String song;

    void select(String id,int tint,boolean black,boolean covers){
        if(id.equals(song)&&oled==black&&art==covers)return;
        song=id;oled=black;art=covers;
        if(black)change(new int[]{Main.mix(tint,Color.BLACK,.36f),0xff080709,Color.BLACK,Color.BLACK});
        else{
            int bottom=Main.mix(tint,Color.BLACK,1-1/1.35f);
            change(new int[]{tint,Main.mix(tint,bottom,.50f),bottom,0xff101014});
        }
    }
    void cover(String id,int tint){
        if(!art||!id.equals(song))return;
        int bottom=oled?Color.BLACK:0xff101014;
        change(new int[]{tint,Main.mix(tint,bottom,.40f),bottom,bottom});
    }
    private void change(int[] colors){
        if(Arrays.equals(after,colors))return;
        if(painted&&RsStrip.effects()){
            if(before!=null)for(int i=0;i<before.length;i++)
                before[i]=Main.mix(before[i],after[i],visible);
            else before=after;
            visible=0;started=SystemClock.uptimeMillis();
        }else{before=null;visible=1;}
        after=colors;
        onBoundsChange(getBounds());
        invalidateSelf();
    }
    private Shader gradient(int[] colors){
        Rect r=getBounds();
        return colors==null||r.height()<=0?null:new LinearGradient(0,r.top,0,r.bottom,colors,null,Shader.TileMode.CLAMP);
    }
    @Override protected void onBoundsChange(Rect bounds){
        source=gradient(before);target=gradient(after);
    }
    @Override public void draw(Canvas canvas){
        if(target==null)return;
        if(source!=null){
            float time=Math.min(1f,(SystemClock.uptimeMillis()-started)/280f);
            visible=RsMotion.MOVE.getInterpolation(time);
            if(time<1f){
                brush.setShader(source);brush.setAlpha(opacity);
                canvas.drawRect(getBounds(),brush);
                invalidateSelf();
            }else{source=null;before=null;visible=1;}
        }
        brush.setShader(target);brush.setAlpha(Math.round(visible*opacity));
        canvas.drawRect(getBounds(),brush);
        painted=true;
    }
    @Override public void setAlpha(int value){if(value!=opacity){opacity=value;invalidateSelf();}}
    @Override public int getAlpha(){return opacity;}
    @Override public void setColorFilter(ColorFilter filter){brush.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return opacity==255?PixelFormat.OPAQUE:PixelFormat.TRANSLUCENT;}
}
