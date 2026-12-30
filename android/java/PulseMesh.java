package app.local.yandexmusicbld;

/** Project the luminous skin inside the polished shell. Coordinates are
 * fractions of the 16:9 studio shot. The left tail stretches on landscape
 * screens, while the central body keeps its proportions. */
final class PulseMesh {
    static final int COLS=40,SHELL_ROWS=20;
    final float[] shell=new float[(COLS+1)*(SHELL_ROWS+1)*2];
    final int[] gloss=new int[shell.length/2];
    void update(int w,int h,int top,float time,float bass,float body,float air,float flash){
        // Compose at the camera ratio even in split-screen. Crop empty
        // margins first, then extend only the distant ends of the jets.
        float height=Math.min((h-top)*1.12f,w*(9f/16f)),width=Math.min(w,height*(16f/9f));
        float above=top+(h-top-height)*.47f;
        float specular=(time*.52f)%1.75f-.27f;
        // Keep the metal almost stationary. A slight twist in the outer
        // rays follows the flow of the display, never a whole-view bounce.
        for(int i=0;i<=COLS;i++){
            float u=i/(float)COLS;
            float ease=Math.min(1,u*2.4f);
            float x=width*u+(w-width)*ease*ease*(3-2*ease);
            // One displacement field drives both the chrome and the LEDs.
            float muscle=1f/(1f+sq((u-.617f)/.22f));
            float swell=sin(u*16.4f-10.1f-time*1.74f);
            float y=above+height*((.014f+.039f*bass)*muscle*swell+
                .009f*sin(u*7.7f-time*1.3f)+.007f*body*sin(29*u-time*2.2f));
            float twist=height*(.012f+.015f*air)*sin(u*12.7f-time*.55f);
            float bulge=(.045f+.064f*body)*sin(u*17.4f+time*.82f);
            for(int j=0;j<=SHELL_ROWS;j++){
                float v=j/(float)SHELL_ROWS, edge=v-.41f;
                int at=2*(i+j*(COLS+1));
                shell[at]=x+edge*twist-3+6*u;
                shell[at+1]=y+height*(v+bulge*edge);
                // Sweep the reflected strip lights diagonally across the
                // bevels. Treble opens the highlight and attacks sharpen it.
                float delta=u-specular+.36f*edge;
                float lobe=1/(1+sq(delta/(.062f+.035f*air)));
                float facing=.5f+.5f*sin(u*15f+edge*4f+time);
                float reflected=.85f+.14f*facing+lobe*(.18f+.36f*air+.23f*flash);
                int r=(int)(255*Math.min(1,reflected));
                int b=(int)(255*Math.min(1,reflected+.07f));
                gloss[at/2]=0xff000000|(r<<16)|(r<<8)|b;
            }
        }
    }
    private static float sq(float x){return x*x;}
    private static float sin(float x){return (float)Math.sin(x);}
}
