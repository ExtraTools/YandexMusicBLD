package app.local.yandexmusicbld;

/** Confirm that an isolated frequency band moves individual tips and that
 * one arm never jumps through a neighbour, even on a strong simultaneous hit. */
public final class PulseFieldTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void validate(PulseField field){
        float[] p=field.jets;
        for(int i=0;i<p.length;i+=4){
            float len=p[i]*p[i]+p[i+1]*p[i+1];
            check(Math.abs(len-1)<.00001f,"ray direction");
            check(p[i+2]>.5f&&p[i+2]<8&&p[i+3]>.05f&&p[i+3]<.15f,"unstable surface");
            int j=(i+4)%p.length;
            check(p[i]*p[j+1]-p[j]*p[i+1]>.005f,"neighbouring rays crossed");
        }
    }
    private static void resetMotion(){
        PulseMotion reused=new PulseMotion(),fresh=new PulseMotion();
        for(int i=0;i<30;i++)reused.apply(0xffffffff,.033f);
        check(reused.bass>0&&reused.flash>0,"missing prior signal");
        reused.resetMotion();
        reused.apply(0,0);
        check(reused.bass==0&&reused.mid==0&&reused.air==0&&reused.flash==0,
            "stale signal in first visible frame");
        reused.apply(0x40303080,.033f);fresh.apply(0x40303080,.033f);
        check(reused.bass==fresh.bass&&reused.mid==fresh.mid&&reused.air==fresh.air&&reused.flash==fresh.flash,
            "previous track masked the next attack");
    }
    public static void main(String[] args){
        resetMotion();
        PulseField idle=new PulseField(),live=new PulseField();
        check(PulseField.COUNT==11,"composition");
        for(int f=0;f<1800;f++){
            float t=f/60f;
            idle.update(t,0,0,0,0);validate(idle);
            for(int band=0;band<3;band++){
                live.update(t,band==0?1:0,band==1?1:0,band==2?1:0,0);
                validate(live);
                for(int i=0;i<PulseField.COUNT;i++){
                    int owner=i==3||i==7||i==9?0:i==1||i==4||i==8?1:2;
                    int width=i*4+3;
                    if(owner==band){
                        check(live.jets[width]>idle.jets[width],"pressure did not respond");
                        check(live.jets[width-1]<idle.jets[width-1],"tip did not extend");
                    }else{
                        for(int k=width-3;k<=width;k++)check(idle.jets[k]==live.jets[k],"uniform zoom");
                    }
                }
            }
            live.update(t,1,1,1,1);validate(live);
            // The four diagonal wings take the impact. The near-vertical
            // crown and roots stay quiet at the very same media timestamp.
            for(int i=0;i<PulseField.COUNT;i++){
                float stretch=idle.jets[4*i+2]/live.jets[4*i+2];
                if(i==1||i==5||i==7||i==10)check(stretch>1.5f,"inert wing");
                else check(stretch<1.17f,"pumping centre");
            }
            live.update(t,0,0,0,0);
            check(java.util.Arrays.equals(live.jets,idle.jets),"residual motion after decay");
        }
        System.out.println("PASS: 1800 frames, 11 live rays, bass, midrange, treble and transient");
    }
}
