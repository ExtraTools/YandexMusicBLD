package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.content.res.Resources;

import static app.local.yandexmusicbld.Art.dp;

/**
 * Colour and edge lighting of RS station cards. The red channel of the
 * shared mask stores diffuse light, green the specular rim. A per-colour
 * matrix tints it on the canvas, so 16 stations still need one bitmap.
 */
final class StationLight extends Drawable {
    private static Bitmap mask;
    private static final int[] LIMIT={19,64,149,164,179,189,204,219,234,249,259,269,299,329,339,360};
    private static final int[] COLOR={0xf53700,0xf56e00,0x34c03e,0x00c789,0x00c7a6,0x00b2cc,0x5c8e9b,0x4f6c9b,
        0x0c41e8,0x160ce8,0x5035c0,0x7c35c0,0xbb1adb,0xdb1a7d,0xf5007c,0xf5002e};
    static int palette(int c){
        int hi=Math.max(Color.red(c),Math.max(Color.green(c),Color.blue(c)));
        int low=Math.min(Color.red(c),Math.min(Color.green(c),Color.blue(c)));
        if(hi==low){
            int l=Math.round(100f*hi/255);
            return 0xff000000|COLOR[l<22?10:l<32?9:l<42?2:l<51?13:5];
        }
        float[] hsv=new float[3];Color.colorToHSV(c,hsv);
        int hue=Math.round(hsv[0]),index=0;
        if(hue<2)index=15;
        while(index<LIMIT.length-1&&hue>LIMIT[index])index++;
        return 0xff000000|COLOR[index];
    }
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF target=new RectF();
    private int color;
    private float offset,rise;
    StationLight(Resources resources){
        if(mask==null)mask=BitmapFactory.decodeResource(resources,R.drawable.station_light);
    }
    void tint(int rgb){
        if(rgb==color)return;
        color=rgb;
        p.setColorFilter(new ColorMatrixColorFilter(new float[]{
            Color.red(rgb)/255f,.12f,0,0,0,
            Color.green(rgb)/255f,.12f,0,0,0,
            Color.blue(rgb)/255f,.12f,0,0,0,
            0,0,0,1,0
        }));invalidateSelf();
    }
    void top(float pixels,float displacement){
        if(offset==pixels&&rise==displacement)return;
        offset=pixels;rise=displacement;invalidateSelf();
    }
    @Override public void draw(Canvas c){
        Rect r=getBounds();
        target.set(r.left,r.top+offset,r.right,Math.min(r.bottom-rise,r.top+offset+dp(160)));
        if(mask!=null&&target.height()>0)c.drawBitmap(mask,null,target,p);
    }
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    @Override public void setAlpha(int value){p.setAlpha(value);}
    @Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
}
