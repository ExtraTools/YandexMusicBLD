package app.local.yandexmusicbld;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Indices into the mobile BLD Chrome artwork. Number groups, not positions
 * in a string, determine what changed when 9 becomes 10 or 19 becomes 20. */
final class ReleaseDigits {
    private static final String FIELD="(?:0|[1-9][0-9]{0,3})";
    private static final String THREE=FIELD+"[.]"+FIELD+"[.]"+FIELD;
    private static final Pattern NAME=Pattern.compile("("+THREE+"(?:[.]"+FIELD+")?)([a-zA-Z](?:[1-9][0-9]{0,2})?)?");
    private static final Pattern CBT=Pattern.compile("("+THREE+")cbt[1-9][0-9]?(?:p[1-9][0-9]?)?");
    static final int DOT=50;
    private static final String[] MATERIALS={"yellow","green","red","green-pulse","red-pulse"};
    private ReleaseDigits(){}

    static String base(String full){
        if(full==null||full.length()>23)return "";
        Matcher m=(full.contains("cbt")?CBT:NAME).matcher(full);
        if(!m.matches())return "";
        String number=m.group(1);
        return "0.0.0".equals(number)||"0.0.0.0".equals(number)?"":number;
    }
    // A single display alias. The fourth numeric group is part of the actual
    // package version, release URL and version ordering, even on this build.
    private static final String FIX="0.2.0.1";
    static String label(String full){return FIX.equals(full)?"0.2.0 FIX":full;}
    static String titleNumber(String full){return FIX.equals(full)?"0.2.0":base(full);}

    // Only the drawn label is capitalized. Keep release tags and asset names exact.
    static String suffix(String full){
        if(FIX.equals(full))return "FIX";
        String number=base(full);
        if(number.isEmpty()||full.length()==number.length()||full.contains("cbt"))return "";
        return full.substring(number.length()).toUpperCase(java.util.Locale.ROOT);
    }
    static int changes(String before,String after){
        String from=base(before),to=base(after);
        if(from.isEmpty()||to.isEmpty()||from.equals(to))return 0;
        String[] a=from.split("\\."),b=to.split("\\.");
        int mask=0;
        for(int i=0;i<b.length;i++)if(i>=a.length||!a[i].equals(b[i]))mask|=1<<i;
        return mask;
    }
    // A rebuild or CBT-to-stable install is still the same printed number.
    // Preserve the last numeric change over both those installs and restarts.
    static int mask(String observed,String current,int prior){
        String before=base(observed),now=base(current);
        if(now.isEmpty())return 0;
        if(before.isEmpty())return "0.1.1".equals(now)||"0.1.2".equals(now)?4:0;
        return before.equals(now)?prior&(now.split("[.]").length==4?15:7):changes(before,now);
    }
    static int[] tiles(String numeric,int changed,boolean pending){
        if(numeric==null||numeric.isEmpty()||!numeric.equals(base(numeric)))return new int[0];
        int[] result=new int[numeric.length()];
        int field=1;
        for(int i=0;i<numeric.length();i++){
            char ch=numeric.charAt(i);
            if(ch=='.'){result[i]=DOT;field<<=1;continue;}
            boolean accent=(field&changed)!=0;
            int set=field==1?(accent&&pending?4:2):!accent?0:pending?3:1;
            result[i]=set*10+ch-'0';
        }
        return result;
    }
    static long bits(int[] tiles){
        long mask=0;
        for(int id:tiles)mask|=1L<<id;
        return mask;
    }
    static String path(int id){
        if(id==DOT)return "update/yellow/dot.webp";
        return "update/"+MATERIALS[id/10]+"/"+(id%10)+".webp";
    }
}
