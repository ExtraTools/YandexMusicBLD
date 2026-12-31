package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.graphics.*;
import android.view.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Compare the live renderer and a single full-size shader layer side by
 * side in the same Android frame. PixelCopy reads only this fixture window. */
@android.annotation.TargetApi(33)
final class WaveTiles extends View {
    private final Main host;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RuntimeShader single;
    private final WaveSurface.Gpu tiled;
    private final RenderNode all=new RenderNode("Reference");
    private CountDownLatch draw;
    private int step,cols,rows,windowHeight;
    private static final float[] FIRST={1,.1f,0, .9f,.04f,.3f, .4f,1,.5f, .1f,.4f,1, 1,.5f,.2f, .7f,.2f,1};
    private static final float[] SECOND={.7f,.2f,1, .1f,.5f,1, 1,.3f,.6f, .9f,0,.1f, .7f,.4f,1, .2f,.9f,.6f};
    private WaveTiles(Main m)throws Exception{
        super(m);host=m;
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try(InputStream f=m.getAssets().open("wave.agsl")){
            byte[] buf=new byte[2048];int n;
            while((n=f.read(buf))!=-1)data.write(buf,0,n);
        }
        single=new RuntimeShader(data.toString("UTF-8"));
        single.setFloatUniform("vSceneOffsetY",-.225f);
        all.setUseCompositingLayer(true,null);
        tiled=new WaveSurface.Gpu(m,FIRST,-.225f);
    }
    private void sample(int i,CountDownLatch latch){
        step=i;draw=latch;
        float[] c=i>=2?SECOND:FIRST;
        if(i!=1)tiled.colors(c);
        for(int p=0;p<6;p++)single.setFloatUniform("color"+p,c[p*3],c[p*3+1],c[p*3+2]);
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas){
        if(draw==null)return;
        cols=getWidth()/2;rows=(int)(getHeight()*.85f);
        windowHeight=rows+119;
        int w=cols,h=windowHeight;
        float t=step==0?.4f:3.74f;
        float scale=Math.min(240f/Math.min(w,h),552f/Math.max(w,h));
        if(scale>=.90f)throw new AssertionError("need a large window");
        int rw=Math.max(1,Math.round(w*scale)),rh=Math.max(1,Math.round(h*scale));
        int bottom=Math.min(rh,(int)Math.ceil(rows*rh/(double)h)+1);
        single.setFloatUniform("vScreenSize",rw,rh);
        single.setFloatUniform("vTime",t);
        single.setFloatUniform("vDrift",(float)Math.sin(t*.73f),(float)Math.cos(t*.58f));
        all.setPosition(0,0,rw,bottom);
        RecordingCanvas r=all.beginRecording(rw,bottom);
        try{pen.setShader(single);r.drawRect(0,0,rw,bottom,pen);pen.setShader(null);}
        finally{all.endRecording();}
        int save=canvas.save();
        canvas.clipRect(0,0,w,rows);
        canvas.scale(w/(float)rw,h/(float)rh);canvas.drawRenderNode(all);
        canvas.restoreToCount(save);
        save=canvas.save();canvas.translate(w,0);canvas.clipRect(0,0,w,rows);
        tiled.paint(canvas,pen,w,h,rows,0,t);
        canvas.restoreToCount(save);
        host.getWindow().getDecorView().postOnAnimation(draw::countDown);
    }
    private static int diff(int a,int b){
        return Math.max(Math.abs(Color.red(a)-Color.red(b)),Math.max(
            Math.abs(Color.green(a)-Color.green(b)),Math.abs(Color.blue(a)-Color.blue(b))));
    }
    private Bitmap capture(Instrumentation test,int i)throws Exception{
        CountDownLatch rendered=new CountDownLatch(1);
        test.runOnMainSync(()->sample(i,rendered));
        if(!rendered.await(45,TimeUnit.SECONDS))throw new AssertionError("no draw");
        SystemClock.sleep(350);
        CountDownLatch done=new CountDownLatch(1);
        AtomicInteger code=new AtomicInteger(-1);
        Bitmap frame=Bitmap.createBitmap(cols*2,rows,Bitmap.Config.ARGB_8888);
        test.runOnMainSync(()->{
            int[] p=new int[2];getLocationInWindow(p);
            Rect r=new Rect(p[0],p[1],p[0]+cols*2,p[1]+rows);
            PixelCopy.request(host.getWindow(),r,frame,e->{code.set(e);done.countDown();},host.h);
        });
        if(!done.await(45,TimeUnit.SECONDS)||code.get()!=PixelCopy.SUCCESS)
            throw new AssertionError("frame copy "+code.get());
        return frame;
    }
    static void run(Instrumentation test,Main host,Consumer<String> record)throws Exception{
        AtomicReference<WaveTiles> ref=new AtomicReference<>();
        AtomicReference<Throwable> error=new AtomicReference<>();
        test.runOnMainSync(()->{
            try{
                WaveTiles probe=new WaveTiles(host);ref.set(probe);
                host.addContentView(probe,new ViewGroup.LayoutParams(-1,-1));
            }catch(Throwable bad){error.set(bad);}
        });
        if(error.get()!=null)throw new AssertionError(error.get());
        WaveTiles probe=ref.get();
        int[] prior=null;
        try{
            for(int i=0;i<3;i++){
                Bitmap image=probe.capture(test,i);
                int stride=image.getWidth();
                int[] pixels=new int[stride*image.getHeight()];
                try{image.getPixels(pixels,0,stride,0,0,stride,image.getHeight());}
                finally{image.recycle();}
                int max=0,large=0,n=0,changes=0,footer=0,light=0;
                long sum=0;
                for(int y=6;y<probe.rows-6;y++)for(int x=4;x<probe.cols-4;x++){
                    int at=y*stride+x;
                    int a=pixels[at],b=pixels[at+probe.cols];
                    int d=diff(a,b);
                    n++;sum+=d;max=Math.max(max,d);if(d>2)large++;
                    if(Color.red(a)+Color.green(a)+Color.blue(a)>110)light++;
                    if(prior!=null&&diff(prior[at+probe.cols],b)>3){
                        changes++;
                        if(y>probe.windowHeight*.7f)footer++;
                    }
                }
                record.accept("gpu-step="+i+" samples="+n+" max="+max+" sum="+sum+" over2="+large+" changes="+changes+" floor="+footer);
                if(n<10000||light<n/100||max>4||sum>n/5||large>n/1000||
                       i>0&&changes<n/100||i==1&&footer>0||i==2&&footer==0)
                    throw new AssertionError("wave rendering mismatch");
                prior=pixels;
            }
        }finally{
            test.runOnMainSync(()->((ViewGroup)probe.getParent()).removeView(probe));
        }
    }
}
