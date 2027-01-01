package app.local.yandexmusicbld;

import java.util.Arrays;

public final class ReleaseDigitsTest {
    private static void same(String label,Object expected,Object actual){
        if(!expected.equals(actual))throw new AssertionError(label+" expected "+expected+", got "+actual);
    }
    private static void tiles(String number,int mask,boolean pending,int... expected){
        int[] actual=ReleaseDigits.tiles(number,mask,pending);
        if(!Arrays.equals(expected,actual))
            throw new AssertionError(number+" mask="+mask+" pending="+pending+
                " expected "+Arrays.toString(expected)+", got "+Arrays.toString(actual));
    }
    private static void versions(){
        same("minimum","0.0.1",ReleaseDigits.base("0.0.1"));
        same("microfix","0.1.2",ReleaseDigits.base("0.1.2f1"));
        same("microfix suffix","F1",ReleaseDigits.suffix("0.1.2f1"));
        same("uppercase suffix","F1",ReleaseDigits.suffix("0.1.2F1"));
        same("letter only","A",ReleaseDigits.suffix("0.1.2a"));
        same("fourth","0.0.0.1",ReleaseDigits.base("0.0.0.1"));
        same("fourth with suffix","9999.9999.9999.9999",ReleaseDigits.base("9999.9999.9999.9999f999"));
        same("largest suffix","F999",ReleaseDigits.suffix("9999.9999.9999.9999f999"));
        same("hidden preview","",ReleaseDigits.suffix("1.2.3cbt10p1"));
        same("hotfix","0.1.1",ReleaseDigits.base("0.1.1cbt10p1"));
        same("hotfix upper bound","9999.9999.9999",ReleaseDigits.base("9999.9999.9999cbt99p99"));
        same("first CBT","1.0.0",ReleaseDigits.base("1.0.0cbt1"));
        same("maximum","9999.9999.9999",ReleaseDigits.base("9999.9999.9999cbt99"));
        for(String bad:new String[]{null,"","0.0.0","0.0.0cbt1","1.2","1.2.","1..3","1.2.3.4.5","1.2.3.04","0.0.0.0","0.0.0f1",
                "1.2.3.10000","1.2.3f0","1.2.3f01","1.2.3b1000","1.2.3.4cbt1","1.2.3a5b",
                "01.2.3","1.02.3","1.2.03","10000.0.0","0.10000.0","0.0.10000",
                "-1.0.0","1.+2.3","1.2.３"," 1.2.3","1.2.3\n","1.2.3cbt","1.2.3cbt0",
                "1.2.3cbt06","1.2.3cbt100","1.2.3CBT6","1.2.3cbt1cbt2","1.2.3cbt10p","1.2.3cbt1p0","1.2.3cbt10p01","1.2.3cbt10p1p1"}){
            same("invalid "+bad,"",ReleaseDigits.base(bad));
            same("invalid suffix "+bad,"",ReleaseDigits.suffix(bad));
            same("invalid source "+bad,0,ReleaseDigits.changes(bad,"2.0.0"));
            same("invalid target "+bad,0,ReleaseDigits.changes("2.0.0",bad));
            tiles(bad,7,true);
        }
        tiles("0.1.1cbt6",4,false); // The atlas takes only the numeric part.
    }
    private static void transition(String from,String to,int mask,int[] pending,int[] installed){
        String number=ReleaseDigits.base(to);
        same(from+" -> "+to,mask,ReleaseDigits.changes(from,to));
        tiles(number,mask,true,pending);
        same("install "+to,mask,ReleaseDigits.mask(from,to,7));
        tiles(number,mask,false,installed);
        same("restart "+to,mask,ReleaseDigits.mask(to,to,mask));
    }
    private static void fixLabel(){
        String name="0.2.0.1";
        same("technical name unchanged",name,ReleaseDigits.base(name));
        same("fixed build description","0.2.0 FIX",ReleaseDigits.label(name));
        same("chrome","0.2.0",ReleaseDigits.titleNumber(name));
        same("red italic suffix","FIX",ReleaseDigits.suffix(name));
        same("retains the accent of build 18",6,ReleaseDigits.mask("0.2.0",ReleaseDigits.titleNumber(name),6));
        same("direct update from 0.1.3",6,ReleaseDigits.changes("0.1.3",ReleaseDigits.titleNumber(name)));
        tiles(ReleaseDigits.titleNumber(name),6,false,20,50,12,50,10);
        String next="0.2.0.2";
        same("technical FIX2 version",next,ReleaseDigits.base(next));
        same("second fix description","0.2.0 FIX2",ReleaseDigits.label(next));
        same("second fix chrome","0.2.0",ReleaseDigits.titleNumber(next));
        same("second red italic suffix","FIX2",ReleaseDigits.suffix(next));
        same("FIX to FIX2 keeps chrome accents",6,ReleaseDigits.mask(
            ReleaseDigits.titleNumber(name),ReleaseDigits.titleNumber(next),6));
        same("new package despite same chrome",8,ReleaseDigits.changes(name,next));
        same("next fix before install","0.2.1 FIX",ReleaseDigits.label("0.2.1.1"));
        same("future fix","0.2.0 FIX10",ReleaseDigits.label("0.2.0.10"));
        same("explicit fix","0.2.0 FIX",ReleaseDigits.label("0.2.0fix"));
        same("explicit fix one","0.2.0 FIX",ReleaseDigits.label("0.2.0FIx1"));
        same("explicit fix two","0.2.0 FIX2",ReleaseDigits.label("0.2.0Fix2"));
        same("explicit fix bar","0.2.0",ReleaseDigits.titleNumber("0.2.0FIX999"));
        for(String bad:new String[]{"0.2.0fix0","0.2.0FIX01","0.2.0.1fix2","0.0.0fix","0.2.0fix1000"})
            same("invalid word fix "+bad,"",ReleaseDigits.base(bad));
        same("future digits","0.2.1",ReleaseDigits.titleNumber("0.2.1.7"));
        same("technical rank intact","0.2.1.7",ReleaseDigits.base("0.2.1.7"));
        same("literal suffix","0.1.2 F1",ReleaseDigits.label("0.1.2f1"));
        same("fourth and letter","0.2.0.2 F1",ReleaseDigits.label("0.2.0.2f1"));
        for(String ordinary:new String[]{"0.2.0","0.2.0.0"}){
            same("no alias for "+ordinary,ordinary,ReleaseDigits.label(ordinary));
            same("ordinary chrome "+ordinary,ReleaseDigits.base(ordinary),ReleaseDigits.titleNumber(ordinary));
        }
    }
    private static void artwork(){
        // A 32-bit shift would alias tile 32 with 0. Both dots share one bit.
        int[] ids=ReleaseDigits.tiles("9.2.0",3,true);
        same("sprite cache",(1L<<49)|(1L<<50)|(1L<<32)|1L,ReleaseDigits.bits(ids));
        same("dots","update/yellow/dot.webp",ReleaseDigits.path(50));
        String[] sets={"yellow","green","red","green-pulse","red-pulse"};
        for(int i=0;i<sets.length;i++)for(int n=0;n<10;n++)
            same("tile "+(10*i+n),"update/"+sets[i]+"/"+n+".webp",ReleaseDigits.path(10*i+n));
    }
    public static void main(String[] args){
        versions();
        fixLabel();
        artwork();
        transition("1.2.3","1.2.3.1",8,new int[]{21,50,2,50,3,50,31},new int[]{21,50,2,50,3,50,11});
        transition("1.2.3.2f3","1.2.4",4,new int[]{21,50,2,50,34},new int[]{21,50,2,50,14});
        same("same digits fix",4,ReleaseDigits.mask("0.1.2","0.1.2f1",4));
        same("retain fourth",8,ReleaseDigits.mask("1.2.3.4","1.2.3.4f1",8));
        tiles("0.1.2f1",4,false);
        same("same version",0,ReleaseDigits.changes("2.0.1","2.0.1"));
        same("CBT only",0,ReleaseDigits.changes("2.0.1cbt6","2.0.1cbt7"));
        same("public release",0,ReleaseDigits.changes("2.0.1cbt7","2.0.1"));
        tiles("2.0.1",0,true,22,50,0,50,1);
        tiles("2.0.1",0,false,22,50,0,50,1);
        transition("2.0.1","2.0.2",4,new int[]{22,50,0,50,32},new int[]{22,50,0,50,12});
        transition("2.0.0","2.1.1",6,new int[]{22,50,31,50,31},new int[]{22,50,11,50,11});
        transition("1.0.0","2.0.0",1,new int[]{42,50,0,50,0},new int[]{22,50,0,50,0});
        transition("2.9.9cbt1","2.10.9cbt2",2,new int[]{22,50,31,30,50,9},new int[]{22,50,11,10,50,9});
        transition("1.9.0","2.0.0",3,new int[]{42,50,30,50,0},new int[]{22,50,10,50,0});
        transition("1.0.9","2.0.0",5,new int[]{42,50,0,50,30},new int[]{22,50,0,50,10});
        // A changed field includes digits that stayed the same within it.
        transition("18.23.4567cbt9","19.24.4568",7,
            new int[]{41,49,50,32,34,50,34,35,36,38},new int[]{21,29,50,12,14,50,14,15,16,18});

        // The first install uses the known 0.1.0 -> 0.1.1 change, regardless of CBT.
        for(String current:new String[]{"0.1.1cbt6","0.1.1cbt7","0.1.1cbt8","0.1.1cbt9","0.1.1cbt10","0.1.1cbt10p1","0.1.1"})
            same("first install "+current,4,ReleaseDigits.mask("",current,0));
        tiles("0.1.1",4,false,20,50,1,50,11);
        same("known history",6,ReleaseDigits.mask("0.0.2","0.1.1cbt6",0));
        same("known restart",6,ReleaseDigits.mask("0.1.1cbt6","0.1.1cbt6",6));
        same("new install",4,ReleaseDigits.mask("","0.1.2",0));
        same("upgrade",4,ReleaseDigits.mask("0.1.1","0.1.2",6));
        tiles("0.1.2",4,false,20,50,1,50,12);
        same("other CBT install",0,ReleaseDigits.mask("","0.1.3cbt6",0));
        same("other public install",0,ReleaseDigits.mask("","1.0.0",0));
        same("CBT rebuild",6,ReleaseDigits.mask("2.1.1cbt1","2.1.1cbt2",6));
        same("CBT to public",6,ReleaseDigits.mask("2.1.1cbt2","2.1.1",6));
        System.out.println("PASS release versions, component masks, pending and installed digit tiles");
    }
}
