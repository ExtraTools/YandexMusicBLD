package app.local.yandexmusicbld;

import android.graphics.*;

/** The two gold ribbons cross at the left of the version and above the
 * Alpha mark. Draw once on the release worker, never per scroll frame. */
final class ReleaseSilk {
    static Bitmap render(){
        Bitmap surface=Bitmap.createBitmap(960,480,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(surface);
        c.scale(.96f,.96f);c.drawColor(Color.BLACK);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
        glow(c,p,140,365,430,185,0x64582a02);
        glow(c,p,751,203,495,212,0x68562c00);
        glow(c,p,808,102,250,86,0x5c924900);
        Path path=new Path();
        p.setStyle(Paint.Style.STROKE);
        // A soft glow under the fine threads, with no stepped outlines.
        for(int layer=0;layer<2;layer++){
            p.setMaskFilter(new BlurMaskFilter(layer==0?37f:9f,BlurMaskFilter.Blur.NORMAL));
            p.setStrokeWidth(layer==0?31:6);
            for(int i=0;i<2;i++){
                thread(path,i,0);
                p.setColor(i==0?0x82eca00d:0x56ffc011);
                c.drawPath(path,p);
            }
        }
        p.setMaskFilter(null);
        Shader strand=new LinearGradient(0,0,1000,0,
            new int[]{0x88faac00,0xfffcdd85,0x97ffbd00,0x58ffbc09,0xffffce42,0x82f29a00,0xffffe66b,0x84ffbf00},
            new float[]{0,.11f,.22f,.33f,.49f,.65f,.85f,1},Shader.TileMode.CLAMP);
        for(int i=0;i<2;i++){
            p.setColor(Color.WHITE);p.setShader(strand);
            for(int j=-10;j<=10;j++){
                float s=j/10f;
                thread(path,i,s);
                p.setStrokeWidth(j==0?2.1f:.94f);
                p.setAlpha(j==0?230:Math.round(134-76*Math.abs(s)));
                c.drawPath(path,p);
            }
            p.setShader(null);
        }
        p.setStyle(Paint.Style.FILL);
        glint(c,p,111,366,.68f);
        glint(c,p,850,101,1f);
        p.setColor(Color.WHITE);
        p.setShader(new LinearGradient(0,0,0,500,new int[]{0xff000000,0x00000000,0x00000000,0xff000000},
            new float[]{0,.17f,.71f,.98f},Shader.TileMode.CLAMP));
        c.drawRect(0,0,1000,500,p);
        surface.prepareToDraw();
        return surface;
    }
    private static void thread(Path line,int index,float s){
        line.rewind();
        if(index==0){
            line.moveTo(-44,432+s*41);
            line.cubicTo(32,399+s*22,65,371-s*4,111,366);
            line.cubicTo(248,347+s*51,313,468+s*24,478,348+s*15);
            line.cubicTo(633,236+s*10,666,117+s*96,850,101);
            line.cubicTo(930,94-s*8,972,51-s*32,1040,-4-s*27);
        }else{
            line.moveTo(-18,247+s*43);
            line.cubicTo(46,325+s*31,66,356+s*9,111,366);
            line.cubicTo(258,421-s*54,309,368+s*40,445,401+s*15);
            line.cubicTo(591,436-s*17,685,80-s*96,850,101);
            line.cubicTo(976,117+s*14,986,124+s*51,1055,189+s*86);
        }
    }
    private static void glint(Canvas c,Paint p,float x,float y,float strength){
        glow(c,p,x,y,124*strength,48*strength,0x99ffac00);
        glow(c,p,x,y,62*strength,13*strength,0xa0ffe111);
        glow(c,p,x,y,22*strength,6*strength,0xffffef9a);
        glow(c,p,x,y,9*strength,4*strength,0xffffffff);
    }
    private static void glow(Canvas c,Paint p,float x,float y,float rx,float ry,int color){
        c.save();c.translate(x,y);c.scale(rx,ry);
        p.setColor(Color.WHITE);
        p.setShader(new RadialGradient(0,0,1,color,color&0xffffff,Shader.TileMode.CLAMP));
        c.drawRect(-1,-1,1,1,p);p.setShader(null);c.restore();
    }
}
