package app.local.yandexmusicbld;

/** Directions in an orthographic 16:9 camera. The two long sides keep the
 * ribbon running out of the frame. The remaining jets breathe independently.
 * Length and pressure are coefficients of the surface, not screen scales. */
final class PulseField {
    static final int COUNT=11;
    private static final float[] TIP={
        1.058f,.369f, 1.033f,.133f, .813f,-.062f, .648f,-.022f,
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
        for(int i=0;i<COUNT;i++){
            boolean tail=i==0||i==6;
            // Each acoustic band has its own group of nozzles. Attack
            // accents pass around the perimeter, never scaling the whole star.
            float band=i==3||i==7||i==9?bass:i==1||i==4||i==8?middle:treble;
            float drift=sin(i*21.43f+time*1.17f);
            float pulse=.5f+.5f*sin(i*2.65f-time*3.1f);
            float angle=ANGLE[i]+(tail?.012f:.044f)*drift+
                (tail?.009f:.061f)*band*sin(i*2.42f+time*1.57f);
            float reach=tail?1.012f+.016f*drift+.04f*band:
                .955f+.099f*sin(i*27.3f+time*1.26f)+.031f*sin(time*2.1f+3*i)
                    +band*(.145f+.166f*pulse)+attack*pulse*.095f;
            int k=4*i;
            jets[k]=(float)Math.cos(angle);jets[k+1]=sin(angle);
            jets[k+2]=1f/(LENGTH[i]*reach);
            jets[k+3]=WIDTH[i]*(1+.055f*sin(time*1.82f+3*i)+.105f*band+.045f*attack);
        }
    }
    private static float sin(float v){return (float)Math.sin(v);}
}
