package app.local.yandexmusicbld;

/** Directions in an orthographic 16:9 camera. The two long sides keep the
 * ribbon running out of the frame. The remaining jets breathe independently.
 * Length and pressure are coefficients of the surface, not screen scales. */
final class PulseField {
    static final int COUNT=11;
    private static final float[] TIP={
        1.058f,.369f, 1.033f,.133f, .786f,-.031f, .648f,-.022f,
        .417f,.045f, .257f,.151f, -.058f,.369f, .273f,.677f,
        .482f,.925f, .761f,.892f, .978f,.827f};
    private static final float[] WIDTH={.088f,.084f,.100f,.080f,.086f,.095f,.097f,.091f,.1f,.091f,.090f};
    private static final float[] ANGLE=new float[COUNT],LENGTH=new float[COUNT];
    static{
        for(int i=0;i<COUNT;i++){
            float x=(TIP[2*i]-.625f)*(16f/9f)/1.28f, y=.369f-TIP[2*i+1];
            ANGLE[i]=(float)Math.atan2(y,x);
            float len2=x*x+y*y;
            LENGTH[i]=len2/(float)Math.sqrt(len2+.015f);
        }
    }
    final float[] jets=new float[COUNT*4];
    void update(float time,float bass,float middle,float treble,float attack){
        float sway=sin(time*1.17f),settle=.171f*Math.min(1,time*2);
        for(int i=0;i<COUNT;i++){
            boolean tail=i==0||i==6;
            // Each acoustic band has its own group of nozzles. Attack
            // accents pass around the perimeter, never scaling the whole star.
            float band=i==3||i==7||i==9?bass:i==1||i==4||i==8?middle:treble;
            // Keep the roots and nearly vertical rays anchored. The long
            // horizontal ribbon and the four diagonals carry the rhythm.
            boolean wing=i==1||i==5||i==7||i==10;
            float drift=sin(i*1.41f+time*.65f)*sway;
            // A silent band still drifts, but its angular impulse is zero.
            // Only the four wings need the pulse for a separate attack.
            float pulse=tail||band==0&&(!wing||attack==0)?0:.5f+.5f*sin(i*2.65f-time*2.61f);
            float angle=ANGLE[i]+(tail?.012f:wing?.038f:.016f)*drift;
            if(band!=0)angle+=(tail?.052f:wing?.102f:.028f)*band*sin(i*2.42f+time*1.57f);
            float reach=tail?1.014f+.016f*drift+.098f*band:
                wing?1f+.072f*drift+(.25f+.322f*pulse)*band+(.13f+.24f*(1-pulse))*attack
                    -settle:
                1f+.043f*drift+(.079f+.044f*pulse)*band+.028f*attack;
            int k=4*i;
            jets[k]=(float)Math.cos(angle);jets[k+1]=sin(angle);
            jets[k+2]=1f/(LENGTH[i]*reach);
            jets[k+3]=WIDTH[i]*(1+.014f*drift+(wing?.086f:.022f)*band+(tail?.09f:.022f)*attack);
        }
    }
    private static float sin(float v){return (float)Math.sin(v);}
}
