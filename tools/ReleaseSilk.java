import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.ImageIO;

/** Generate the fixed silk layer once so a cold visit never has to draw
 * the 54 individual filaments. The moving glint stays native on Android.
 * Run java tools/ReleaseSilk.java android/assets/update-silk.png.
 */
final class ReleaseSilk {
    private static final int WIDTH=960, HEIGHT=480, STRIP=32, THREADS=27;
    private static final float SCALE=WIDTH/1000f;

    // Each ribbon has a bright edge, a trailing edge and a signed bow
    // between them. Heights every 100 units, including one off each side
    // for the tangents. Keep the two crossings on the update glint's path.
    private static final int[] FRONT={125,274,360,382,373,347,287,194,122,98,112,199,314};
    private static final int[] FRONT_TRAIL={18,176,352,367,327,304,313,259,173,111,103,127,148};
    private static final int[] FRONT_BOW={0,12,1,9,24,30,3,-23,-25,-7,11,45,48};
    private static final int[] BACK={523,418,367,349,375,392,344,224,132,108,79,6,-36};
    private static final int[] BACK_TRAIL={625,477,372,335,342,360,338,254,175,124,71,-50,-65};
    private static final int[] BACK_BOW={0,-14,0,7,11,27,40,33,21,19,-19,-17,0};

    private final float[] light=new float[HEIGHT];
    private final float[] offset=new float[THREADS], sheen=new float[THREADS];

    public static void main(String[] args) throws IOException {
        ImageIO.write(new ReleaseSilk().draw(), "png", new File(args[0]));
    }

    private BufferedImage draw(){
        BufferedImage surface=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
        // Accumulate the light before coloring it. Small strips avoid a
        // second bitmap-sized buffer and temporary blurred path masks.
        int[] pixels=new int[STRIP*HEIGHT],gold=new int[1024];
        float[] fade=new float[HEIGHT];
        for(int i=0;i<gold.length;i++){
            float v=i/512f;
            int r=Math.min(255,Math.round(300*v));
            int g=Math.min(247,Math.round(176*v+35*v*v));
            int b=Math.min(196,Math.round(24*v+154*Math.max(0,v-.61f)));
            gold[i]=0xff000000|(r<<16)|(g<<8)|b;
        }
        for(int i=0;i<HEIGHT;i++){
            float y=(i+.5f)/SCALE;
            fade[i]=512*ease((y-3)/84)*ease((417-y)/41);
        }
        // Cluster fine strands at the edges, with slightly uneven spacing.
        for(int i=0;i<THREADS;i++){
            float t=(float)i/(THREADS-1);
            offset[i]=ease(t)+.06f*t*(1-t)*(float)Math.sin(i*3);
            sheen[i]=.184f+.113f*(float)Math.sin(i*i*16)+.06f*(1-offset[i]);
        }
        for(int start=0;start<WIDTH;start+=STRIP){
            for(int col=0;col<STRIP;col++){
                Arrays.fill(light,0);
                float x=(start+col+.5f)/SCALE;
                float exposure=.505f+.36f*peak(x-98,170)+.33f*peak(x-530,200)+.45f*peak(x-842,225);
                ribbon(curve(x,FRONT),curve(x,FRONT_TRAIL),curve(x,FRONT_BOW),
                    exposure*(.92f+.19f*(float)Math.sin(x*.022f)),x*.007f+.25f);
                ribbon(curve(x,BACK),curve(x,BACK_TRAIL),curve(x,BACK_BOW),
                    exposure*(.75f+.28f*(float)Math.sin(x*.016f)),x*.007f+1.63f);
                for(int y=0;y<HEIGHT;y++){
                    int tone=(int)(light[y]*fade[y]+.5f);
                    pixels[y*STRIP+col]=gold[Math.min(gold.length-1,tone)];
                }
            }
            surface.setRGB(start,0,STRIP,HEIGHT,pixels,0,STRIP);
        }
        return surface;
    }

    private void ribbon(float edge,float trail,float bow,float power,float angle){
        float width=Math.abs(edge-trail);
        stroke((edge+trail)*.5f,115+width*.62f,.064f*power);
        stroke(edge,45+width*.12f,.11f*power);
        stroke(trail,32+width*.28f,.076f*power);
        // Let the reflection move across the fold. Reduce individual
        // strand intensity as they converge to retain a fine bright seam.
        float reflection=.12f+.55f*(float)Math.sin(angle);
        float gain=power*(.17f+.83f*Math.min(1,(width+Math.abs(bow)*1.3f)/78));
        for(int i=0;i<THREADS;i++){
            float t=offset[i],y=edge+(trail-edge)*t+bow*4*t*(1-t);
            float strength=gain*(sheen[i]+.22f*peak(t-reflection,.31f));
            stroke(y,2.5f,strength);
            stroke(y,9,strength*.086f);
        }
        stroke(edge,15,.24f*power);
        stroke(edge,5,.55f*power);
        stroke(trail,3.8f,.29f*power);
    }

    // Smooth, compact falloff for both hairlines and broad reflections.
    private void stroke(float center,float radius,float strength){
        center=center*SCALE-.5f;
        radius*=SCALE;
        int from=Math.max(0,(int)Math.ceil(center-radius));
        int to=Math.min(HEIGHT-1,(int)Math.floor(center+radius));
        float inv=1/(radius*radius);
        for(int i=from;i<=to;i++){
            float d=i-center,m=1-d*d*inv;
            light[i]+=strength*m*m*m;
        }
    }

    private static float peak(float distance,float radius){
        float t=distance/radius,m=Math.max(0,1-t*t);
        return m*m*m;
    }

    private static float ease(float t){
        t=Math.min(1,Math.max(0,t));
        return t*t*(3-2*t);
    }

    // Uniform Catmull-Rom interpolation in the 1000 by 500 design space.
    private static float curve(float x,int[] points){
        int i=(int)(x/100);
        float t=x/100-i;
        float a=points[i],b=points[i+1],c=points[i+2],d=points[i+3];
        return b+.5f*t*(c-a+t*((2*a-5*b+4*c-d)+t*(3*(b-c)+d-a)));
    }
}
