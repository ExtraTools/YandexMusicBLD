package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;

final class HeadersTest {
    public static void main(String[] args)throws Exception{
        for(String row:args){
            String[] parts=row.split("=");
            File file=new File(parts[0]);
            AudioHeader head=AudioHeader.inspect(file);
            if(!head.codec.equals(parts[1])||head.hz!=Integer.parseInt(parts[2]))throw new AssertionError(row+" / "+head.codec+" "+head.hz);
            if(head.channels!=0&&head.channels!=2)throw new AssertionError("channels "+row);
            if(head.codec.equals("FLAC")&&head.bits!=16)throw new AssertionError("depth "+row+" / "+head.bits);
            System.out.println("PASS "+file.getName()+" "+head.describe("")+" "+head.channels+"ch "+head.bits+"bit");
        }
        byte[] b=new byte[512];Random random=new Random(172);
        for(int i=0;i<5000;i++){
            random.nextBytes(b);int count=random.nextInt(b.length+1);
            String magic=new String[]{"fLaC","ID3","OggS","RIFF","    ftyp","    ftypstsd"}[i%6];
            System.arraycopy(magic.getBytes(java.nio.charset.StandardCharsets.US_ASCII),0,b,0,magic.length());
            try{AudioHeader.read(b,count);}catch(IOException expected){}
        }
        System.out.println("PASS 5000 bounded header reads");
    }
}
