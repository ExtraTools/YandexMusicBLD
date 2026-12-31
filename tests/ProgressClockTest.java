package app.local.yandexmusicbld;

public final class ProgressClockTest {
    private static void same(int expected,int actual){
        if(expected!=actual)throw new AssertionError("Expected "+expected+", got "+actual);
    }
    public static void main(String[] args){
        ProgressClock clock=new ProgressClock();
        int n=0;
        for(int speed:new int[]{50,75,100,125,150,175,200}){
            for(int len:new int[]{0,300,45000,260000,6400000,Integer.MAX_VALUE}){
                for(int at:new int[]{0,170,333,990,1200,43820,499999,Integer.MAX_VALUE-250}){
                    clock.sample(at,len,speed,2000);
                    int base=Math.min(len,at);
                    same(base,clock.position(1990));
                    same((int)Math.min(len,(long)at+speed*2),clock.position(2200));
                    same((int)Math.min(len,(long)at+speed*11),clock.position(555000));
                    same(-1,clock.redrawAfter(555000,320));
                    int delay=clock.redrawAfter(2150,1024);
                    if(delay!=-1&&!(delay>=33&&delay<=250))throw new AssertionError("Redraw rate");
                    for(int w:new int[]{0,360,1440}){
                        int sample=ProgressClock.sampleAfter(at,len,speed,w,false,false,false);
                        if(sample<180||sample>980)throw new AssertionError("Poll rate");
                        same(980,ProgressClock.sampleAfter(at,len,speed,w,false,true,true));
                    }
                    n++;
                }
            }
        }
        // Buffer stalls, pause, seeks and track changes must take effect immediately.
        clock.sample(833,8500,0,3200);
        same(833,clock.position(3900));same(-1,clock.redrawAfter(3900,300));
        clock.sample(225,7000,100,4000);same(225,clock.position(4000));same(600,clock.position(4375));
        clock.sample(0,1000,100,4530);same(0,clock.position(4529));
        same(1000,clock.position(6000));same(-1,clock.redrawAfter(5555,720));
        same(266,ProgressClock.sampleAfter(500,120000,200,600,true,false,false));
        same(820,ProgressClock.sampleAfter(0,30000,100,780,false,true,false));
        // The large wave and animated dock have the same clock. Verify a
        // full song including samples between updates and at each boundary.
        int[] reads=new int[2];
        for(int mode=0;mode<2;mode++){
            int wake=0;
            for(int time=0;time<180000;time++){
                if(time==wake){
                    clock.sample(time,180000,100,time);reads[mode]++;
                    wake+=ProgressClock.sampleAfter(time,180000,100,1200,false,mode!=0,false);
                }
                same(time,clock.position(time));
            }
        }
        same(1000,reads[0]);same(220,reads[1]);
        System.out.println("180s, 1200px mini timeline. Static pixel schedule="+reads[0]+" animated="+reads[1]);
        System.out.println("PASS "+n+" timeline projections, seek, speed, buffer, sleep, bounds");
    }
}
