package app.local.yandexmusicbld;

import java.util.*;

final class StreamCoverageTest {
    private static void equal(long expected,long actual){
        if(expected!=actual)throw new AssertionError(expected+" != "+actual);
    }
    public static void main(String[] args){
        StreamCoverage known=new StreamCoverage();
        equal(0,known.repeats(0));
        known.read(99,101);known.read(200,20);known.read(50,5);known.read(0,100);
        known.read(25,190);known.read(200,120);known.read(0,320);
        int n=101+20+5+100+190+120+320;
        equal(n-320,known.repeats(n));
        Random rng=new Random(122546);
        BitSet seen=new BitSet();
        for(int series=0;series<500;series++){
            StreamCoverage coverage=new StreamCoverage();
            seen.clear();
            long count=0;
            for(int i=0;i<200;i++){
                int start=rng.nextInt(30000),size=1+rng.nextInt(1200);
                seen.set(start,start+size);count+=size;
                for(int at=start;at<start+size;){
                    int part=Math.min(1+rng.nextInt(256),start+size-at);
                    coverage.read(at,part);at+=part;
                }
            }
            equal(count-seen.cardinality(),coverage.repeats(count));
        }
        StreamCoverage huge=new StreamCoverage();
        for(int i=0;i<128;i++)huge.read(3000000000L+i*2,1);
        equal(0,huge.repeats(128));
        huge.read(5000000000L,1);equal(-1,huge.repeats(129));
        huge.read(0,1);equal(-1,huge.repeats(130));
        System.out.println("PASS range accounting: 100000 random intervals, chunks, nested retries, exact cap and overflow");
    }
}
