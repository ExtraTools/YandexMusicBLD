package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;

// Deterministic station and album placeholders. They are drawn at display
// size, require no image files and never masquerade as an artist photograph.
final class Sleeve extends Drawable {
    private static final int[][] palette={
        {0xff16081f,0xffac2144,0xffff6c51,0xffffc975},
        {0xff090b29,0xff443789,0xff717af2,0xffff9be0},
        {0xff170718,0xffa81536,0xfffa2944,0xffffece0},
        {0xff07142d,0xff094871,0xff449dc6,0xff97ffe8},
        {0xff150617,0xff6d1955,0xffd53582,0xffffbea7},
        {0xff100c27,0xff33235c,0xffb75e75,0xffffad6a},
        {0xff0a1021,0xff45255d,0xffbd4156,0xffffe8a4},
        {0xff0b1115,0xff204456,0xffb6555c,0xffffc997},
        {0xff100924,0xff281561,0xff6c46bb,0xffe6bcff}
    };
    private final int seed,motif;
    private final int[] c;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final Path wave=new Path();
    private final Shader sky,halo,plane,shade;
    private final float cx,cy,radius;
    Sleeve(String id){
        seed=31*id.hashCode()+173;
        int choice=seed^(seed>>>16);
        c=palette[Math.floorMod(choice,palette.length)];
        motif=Math.floorMod(seed*17+31,4);
        cx=50+((seed>>>1)&31)-15;
        cy=40+((seed>>>4)&15);
        radius=23+((seed>>>2)&7);
        sky=new LinearGradient(28,-9,73,104,new int[]{c[0],c[1],c[2],c[1]},new float[]{0,.44f,.67f,1},Shader.TileMode.CLAMP);
        halo=new RadialGradient(cx,cy,radius*1.73f,new int[]{c[3],c[3]&0x93ffffff,c[3]&0x00ffffff},null,Shader.TileMode.CLAMP);
        plane=new LinearGradient(52,cy-radius,45,cy+radius,c[3],c[2],Shader.TileMode.CLAMP);
        shade=new LinearGradient(48,47,51,100,c[1],c[0],Shader.TileMode.CLAMP);
    }
    private void horizon(Canvas canvas,float y,float a,float b,float end,Shader fill,int op){
        wave.rewind();wave.moveTo(-2,y);
        wave.cubicTo(30,a,72,b,102,end);wave.lineTo(102,105);wave.lineTo(-2,105);wave.close();
        p.setShader(fill);p.setAlpha(op);p.setStyle(Paint.Style.FILL);canvas.drawPath(wave,p);p.setShader(null);
    }
    @Override public void draw(Canvas canvas){
        Rect bounds=getBounds();
        canvas.save();canvas.translate(bounds.left,bounds.top);canvas.scale(bounds.width()*.01f,bounds.height()*.01f);
        canvas.clipRect(0,0,100,100);
        p.setStyle(Paint.Style.FILL);p.setAlpha(255);p.setShader(sky);canvas.drawRect(0,0,100,100,p);
        p.setShader(halo);canvas.drawRect(0,0,100,100,p);p.setShader(null);
        p.setColor(0xe9ffebde);
        for(int i=1;i<=38;i++){
            int pos=Math.floorMod((seed^i*71287)*45337,9703);
            canvas.drawCircle((pos%100),((pos/100)*.59f),.1f+i%7*.034f,p);
        }
        if(motif==0||motif==3){
            p.setShader(plane);p.setAlpha(255);canvas.drawCircle(cx,cy,radius,p);p.setShader(null);
            if(motif==3){p.setColor(c[1]);canvas.drawCircle(cx+8,cy-7,radius*.81f,p);}
            p.setStyle(Paint.Style.STROKE);p.setColor(0x5cffe3ec);p.setStrokeWidth(.25f);
            canvas.drawCircle(cx,cy,radius+4,p);
            canvas.drawCircle(cx,cy,radius+7,p);
        }else if(motif==1){
            canvas.save();canvas.rotate(-23,cx,cy);
            p.setStyle(Paint.Style.STROKE);
            for(int i=0;i<17;i++){
                p.setStrokeWidth(i==0?1.8f:.53f);p.setColor(c[3]);p.setAlpha(236-i*10);
                float r=radius-i*.78f;canvas.drawOval(cx-r,cy-r*1.16f,cx+r,cy+r*1.16f,p);
            }
            canvas.restore();
        }else{
            p.setShader(plane);p.setAlpha(255);
            for(int i=-4;i<=4;i++){
                float h=22-(i*i)*.77f+i%2*4;
                canvas.drawRoundRect(cx+i*5.7f-1.6f,cy-h,cx+i*5.7f+1.6f,cy+h,2,2,p);
            }
            p.setShader(null);
        }
        float d=(seed>>>2)&15;
        horizon(canvas,69,55-d,100,43+d,shade,190);
        horizon(canvas,62+d,32,89,82-d,shade,225);
        p.setColor(c[0]);
        horizon(canvas,80,40+d,118,60+d,null,212);
        p.setColor(c[3]);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(.24f);
        for(int i=0;i<12;i++){
            p.setAlpha(103-6*i);
            wave.rewind();wave.moveTo(-1,80+i*1.27f);wave.cubicTo(30,40+d+i,72,118+i,102,60+d+i*1.47f);
            canvas.drawPath(wave,p);
        }
        canvas.restore();
    }
    public void setAlpha(int a){p.setAlpha(a);}
    public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
    public int getOpacity(){return PixelFormat.OPAQUE;}
}
