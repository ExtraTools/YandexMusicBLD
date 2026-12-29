package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.nio.file.*;

final class PatchTest {
    static byte[] apply(File old,byte[] patch,int build)throws Exception{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        int produced=UpdatePatch.apply(old,build,new ByteArrayInputStream(patch),data);
        if(produced!=build+1)throw new AssertionError("Wrong target version");
        return data.toByteArray();
    }
    static void reject(File old,byte[] patch,int build)throws Exception{
        try{apply(old,patch,build);throw new AssertionError("Bad patch accepted");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        File old=new File(args[0]);byte[] patch=Files.readAllBytes(Paths.get(args[1]));
        byte[] expected=Files.readAllBytes(Paths.get(args[2]));
        int base=Integer.parseInt(args[3]);
        if(!Arrays.equals(apply(old,patch,base),expected))throw new AssertionError("APK differs");
        reject(old,patch,base+1);
        reject(old,Arrays.copyOf(patch,patch.length/2),base);
        reject(new File(args[2]),patch,base);
        patch[patch.length/2]^=1;reject(old,patch,base);
        System.out.println("PASS: exact APK restored; wrong build, wrong APK, truncated and changed patches rejected.");
    }
}
