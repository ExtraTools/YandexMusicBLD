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
            try(RandomAccessFile source=new RandomAccessFile(file,"r")){
                source.seek(3);
                AudioHeader pinned=AudioHeader.inspect(source);
                if(source.getFilePointer()!=3||!head.codec.equals(pinned.codec)||head.hz!=pinned.hz||
                    head.channels!=pinned.channels||head.bits!=pinned.bits)throw new AssertionError("descriptor "+row);
                source.seek(0);
                byte[] prefix=new byte[(int)Math.min(4096,source.length())];source.readFully(prefix);
                int[] extra={0};
                AudioHeader streaming=AudioHeader.probe(prefix,source.length(),at->{
                    if(++extra[0]>1||at<0||at>=source.length())throw new AssertionError("range "+row);
                    byte[] suffix=new byte[(int)Math.min(8192,source.length()-at)];
                    source.seek(at);source.readFully(suffix);return suffix;
                });
                if(!head.codec.equals(streaming.codec)||head.hz!=streaming.hz||head.bits!=streaming.bits||
                        head.channels!=streaming.channels)throw new AssertionError("stream "+row+" "+streaming.codec+" "+streaming.hz);
            }
            System.out.println("PASS "+file.getName()+" "+head.describe("")+" "+head.channels+"ch "+head.bits+"bit");
        }
        byte[] tag=new byte[4096];
        tag[0]='I';tag[1]='D';tag[2]='3';tag[8]=100;
        AudioHeader afterTag=AudioHeader.probe(tag,25000,at->{
            if(at!=12810)throw new AssertionError("wrong ID3 jump");
            return new byte[]{(byte)0xff,(byte)0xfb,(byte)0x90,0,0,0,0,0,0,0,0,0};
        });
        if(afterTag.hz!=44100||afterTag.channels!=2)throw new AssertionError("ID3 frame");
        AudioHeader shortTag=AudioHeader.probe(tag,8200,at->{throw new AssertionError("past EOF");});
        if(shortTag.hz!=0)throw new AssertionError("invented rate");
        AudioHeader lossless=AudioHeader.inspect(new File("test-flac.mp4"));
        if(!"FLAC · 44,1 кГц".equals(lossless.describe("AAC · 256 кбит/с"))||
           !"FLAC · 44,1 кГц".equals(lossless.describe("save:lossless"))||
           !"FLAC · 44,1 кГц".equals(lossless.describe("FLAC · 48 кГц")))throw new AssertionError("stale format");
        if(!"AAC · 256 кбит/с · 44,1 кГц".equals(AudioHeader.inspect(new File("test.m4a")).describe("AAC · 256 кбит/с")))
            throw new AssertionError("retain actual bitrate");
        System.out.println("PASS direct streams, MP4 index and long ID3");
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
