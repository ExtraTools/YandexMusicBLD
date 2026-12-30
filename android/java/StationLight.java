package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.content.res.Resources;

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
    // Scale the circular crown uniformly. A separate feather controls how
    // far the light reaches, even when only a short part of a card fits.
    private final RadialGradient feather=new RadialGradient(0,0,1,
        new int[]{0xffffffff,0xffffffff,0xeaffffff,0x93ffffff,0x26ffffff,0x00ffffff},
        new float[]{0,.42f,.61f,.76f,.90f,1},Shader.TileMode.CLAMP);
    private final Matrix transform=new Matrix();
    private float lastHeight=-1;
    private int color;
    private float offset,rise;
    StationLight(Resources resources){
        if(mask==null)mask=BitmapFactory.decodeResource(resources,R.drawable.station_light);
        if(mask!=null){
            BitmapShader light=new BitmapShader(mask,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
            p.setShader(new ComposeShader(light,feather,PorterDuff.Mode.DST_IN));
        }
    }
    void tint(int rgb){
        if(rgb==color)return;
        color=rgb;
        p.setColorFilter(new ColorMatrixColorFilter(new float[]{
            Color.red(rgb)/235f,.16f,0,0,0,
            Color.green(rgb)/235f,.16f,0,0,0,
            Color.blue(rgb)/235f,.16f,0,0,0,
            0,0,0,1,0
        }));invalidateSelf();
    }
    void top(float pixels,float displacement){
        if(offset==pixels&&rise==displacement)return;
        offset=pixels;rise=displacement;invalidateSelf();
    }
    @Override public void draw(Canvas c){
        Rect r=getBounds();
        if(mask==null||r.isEmpty()||p.getAlpha()==0)return;
        float scale=(float)r.width()/mask.getWidth();
        float height=Math.min(mask.getHeight(),(r.height()-offset-rise)/scale);
        if(height<=0)return;
        if(height!=lastHeight){
            // End the diffuse tail above the navigation bar. The feather is
            // applied to the backdrop alone, leaving marks and labels intact.
            transform.setScale(mask.getWidth()*.71f,height*.96f);
            transform.postTranslate(mask.getWidth()*.57f,0);
            feather.setLocalMatrix(transform);
            lastHeight=height;
        }
        int save=c.save();
        c.translate(r.left,r.top+offset);
        c.scale(scale,scale);
        c.drawRect(0,0,mask.getWidth(),height,p);
        c.restoreToCount(save);
    }
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    @Override public void setAlpha(int value){p.setAlpha(value);}
    @Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
}
