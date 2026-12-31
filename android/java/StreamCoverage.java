package app.local.yandexmusicbld;

import java.util.Arrays;

/** Byte ranges actually read from one HTTP representation. The extractor
 * serializes reads. Contiguous chunks need just a cursor. Merge spans on
 * seeks and retries, never on a clock and never with a map per audio page. */
final class StreamCoverage {
    private long first,limit;
    private long[] spans;
    private int used;
    void read(long start,int size){
        if(start!=limit){
            merge();
            first=start;
        }
        limit=start+size;
    }
    private void merge(){
        if(first==limit||used<0)return;
        if(spans==null)spans=new long[8];
        int i=0;
        while(i<used&&spans[i+1]<first)i+=2;
        int j=i;
        long from=first,until=limit;
        while(j<used&&spans[j]<=until){
            from=Math.min(from,spans[j]);until=Math.max(until,spans[j+1]);j+=2;
        }
        int count=i+2+used-j;
        if(count>spans.length){
            // Omit this metric after 128 disjoint spans. A hostile or
            // fragmented stream cannot make diagnostics grow with file size.
            if(count>256){used=-1;spans=null;return;}
            spans=Arrays.copyOf(spans,spans.length*2);
        }
        if(i+2!=j)System.arraycopy(spans,j,spans,i+2,used-j);
        spans[i]=from;spans[i+1]=until;used=count;
    }
    long repeats(long bytes){
        if(used<0)return -1;
        if(used==0)return 0;
        merge();
        if(used<0)return -1;
        for(int i=0;i<used;i+=2)bytes-=spans[i+1]-spans[i];
        return bytes;
    }
}
