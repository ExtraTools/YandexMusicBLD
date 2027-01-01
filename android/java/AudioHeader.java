package app.local.yandexmusicbld;

import java.io.*;

/** Model only the fields we can actually identify without decoding sound.
 * Reads are bounded even for damaged tags, extended boxes or huge files. */
final class AudioHeader {
    final String suffix,mime,codec;
    final int hz,channels,bits;
    private static final int[] AAC_RATE={96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    private static final int[] MP3_RATE={44100,48000,32000};
    AudioHeader(String extension,String type,String name,int rate,int count,int depth){
        suffix=extension;mime=type;codec=name;hz=rate>=7350&&rate<=768000?rate:0;
        channels=count>0&&count<=32?count:0;bits=depth>=8&&depth<=64?depth:0;
    }
    static String rate(int hz){
        return (hz%1000==0?String.valueOf(hz/1000):String.valueOf(hz/1000f).replace('.',','))+" кГц";
    }
    String describe(String label){
        // A named codec in the sample entry wins over a stale catalog or
        // download label. Generic M4A is only a container, never a codec.
        if(label==null||label.isEmpty()||label.startsWith("save:")||label.startsWith("Формат пока")||
            (!"M4A".equals(codec)&&!label.equals(codec)&&!label.startsWith(codec+" · ")))label=codec;
        if(hz>0&&label.contains("кГц")&&!label.contains(" · "+rate(hz)))label=codec;
        return hz>0&&!label.contains("кГц")?label+" · "+rate(hz):label;
    }
    static AudioHeader inspect(File file)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            return inspect(in);
        }
    }
    /** Inspect the exact file selected by the player. A cache entry can be
     * renamed to a download or unlinked while the descriptor remains valid. */
    static AudioHeader inspect(RandomAccessFile in)throws IOException{
        long start=in.getFilePointer();
        try{
            if(start!=0)in.seek(0);
            long length=in.length();
            int offset=(int)Math.min(length,8192L);
            byte[] head=new byte[offset];in.readFully(head);
            AudioHeader kind=read(head,offset);
            if(kind.hz>0)return kind;
            if(kind.suffix.equals("mp3")&&tagEnd(head)>offset-4&&tagEnd(head)<length-8){
                in.seek(tagEnd(head));
                int len=in.read(head);
                if(len>=12&&mpeg(head,0))return read(head,len);
            }
            if(kind.suffix.equals("m4a")){
                long pos=0,limit=length;
                for(int i=0;i<64&&limit-pos>=8;i++){
                    in.seek(pos);long size=Integer.toUnsignedLong(in.readInt());int key=in.readInt();
                    int header=8;
                    if(size==1&&limit-pos>=16){size=in.readLong();header=16;}
                    if(size<header||size>limit-pos)break;
                    if(key==0x6d6f6f76){
                        byte[] moov=new byte[(int)Math.min(size-header,262144)];in.readFully(moov);
                        return mp4(moov,moov.length);
                    }
                    pos+=size;
                }
            }
            return kind;
        }finally{in.seek(start);}
    }
    // A direct MediaPlayer URL has no RangeFile. Inspect at most the first
    // block and one targeted block (large ID3 tag or trailing MP4 index).
    interface Block { byte[] read(long at)throws Exception; }
    static AudioHeader probe(byte[] head,long size,Block source)throws Exception{
        AudioHeader kind=read(head,head.length);
        if(kind.hz>0)return kind;
        int skip=tagEnd(head);
        if(skip>0&&skip>head.length-4&&skip<=16*1024*1024&&skip<=size-12){
            byte[] data=source.read(skip);
            return read(data,data.length);
        }
        if(!"m4a".equals(kind.suffix)||size<=head.length)return kind;
        for(int at=0;at<=head.length-8;){
            long len=Integer.toUnsignedLong(value(head,at));
            if(len==1){
                if(at>head.length-16||value(head,at+8)!=0)break;
                len=Integer.toUnsignedLong(value(head,at+12));
                if(len<16)break;
            }
            if(len<8||len>size-at)break;
            long next=at+len;
            if(next>head.length-8){
                // 'mdat' may end many megabytes beyond the first block.
                if(value(head,at+4)==0x6d646174&&next<=size-48){
                    byte[] data=source.read(next);
                    return mp4(data,data.length);
                }
                break;
            }
            at=(int)next;
        }
        return kind;
    }
    private static int tagEnd(byte[] b){
        if(b.length<10||value(b,0)>>>8!=0x494433)return 0;
        int n=0;
        for(int i=6;i<10;i++){
            if(b[i]<0)return 0;
            n=(n<<7)|b[i];
        }
        return n+10+((b[5]&16)!=0?10:0);
    }
    private static boolean mpeg(byte[] b,int at){
        return (b[at]&255)==255&&(b[at+1]&224)==224&&(b[at+1]&6)!=0;
    }
    private static AudioHeader flac(byte[] b,int length,int at,boolean mp4){
        int hz=0,count=0,depth=0;
        if(length-at>=38&&(b[at]&127)==0&&b[at+1]==0&&b[at+2]==0&&(b[at+3]&255)==34){
            int field=value(b,at+14);
            hz=field>>>12;count=((field>>>9)&7)+1;depth=((field>>>4)&31)+1;
        }
        return new AudioHeader(mp4?"m4a":"flac",mp4?"audio/mp4":"audio/flac","FLAC",hz,count,depth);
    }
    private static AudioHeader mp4(byte[] b,int len){
        // Inspect only an actual audio sample entry following 'stsd'.
        for(int i=4;i<=len-48;i++){
            if(b[i]!='s'||value(b,i)!=0x73747364||value(b,i+8)<1)continue;
            int at=i+12,entry=value(b,at+4),size=value(b,at);
            if(size<36||size>len-at)continue;
            if(entry==0x664c6143){
                for(int j=at+36;j<=at+size-46;j++){
                    if(b[j]=='d'&&value(b,j)==0x64664c61)return flac(b,len,j+8,true);
                }
            }
            String name=entry==0x6d703461?"AAC":entry==0x616c6163?"ALAC":entry==0x664c6143?"FLAC":"";
            if(!name.isEmpty()){
                int hz=value(b,at+32)>>>16;
                return new AudioHeader("m4a","audio/mp4",name,hz,0,0);
            }
        }
        return new AudioHeader("m4a","audio/mp4","M4A",0,0,0);
    }
    static AudioHeader read(byte[] b,int length)throws IOException{
        if(b==null||length<12||length>b.length)throw new IOException("header");
        int container=value(b,0);
        if(container==0x664c6143)return flac(b,length,4,false);
        if(container==0x52494646&&value(b,8)==0x57415645){
            int pos=12;
            while(length-pos>=24){
                int len=Integer.reverseBytes(value(b,pos+4));
                if(value(b,pos)==0x666d7420&&len>=16)
                    return new AudioHeader("wav","audio/wav","WAV",Integer.reverseBytes(value(b,pos+12)),
                        littleShort(b,pos+10),littleShort(b,pos+22));
                if(len<=0||len>length-pos-8)break;
                pos+=8+len+(len&1);
            }
            return new AudioHeader("wav","audio/wav","WAV",0,0,0);
        }
        if(value(b,4)==0x66747970)return mp4(b,length);
        if(container==0x4f676753){
            if(length>=28){
                int start=27+(b[26]&255);
                if(start<=length-16){
                    if(value(b,start)==0x4f707573&&value(b,start+4)==0x48656164)
                        return new AudioHeader("ogg","audio/ogg","OPUS",48000,b[start+9]&255,0);
                    if(value(b,start)==0x01766f72&&value(b,start+4)>>>8==0x626973)
                        return new AudioHeader("ogg","audio/ogg","OGG",Integer.reverseBytes(value(b,start+12)),b[start+11]&255,0);
                }
            }
            return new AudioHeader("ogg","audio/ogg","OGG",0,0,0);
        }
        if((b[0]&255)==255&&(b[1]&246)==240){
            int index=(b[2]>>>2)&15;
            return new AudioHeader("aac","audio/aac","AAC",index<AAC_RATE.length?AAC_RATE[index]:0,
                ((b[2]&1)<<2)|((b[3]>>>6)&3),0);
        }
        int start=tagEnd(b);
        if(start>0&&start<=length-4&&value(b,start)==0x664c6143)return flac(b,length,start+4,false);
        if(start<=length-4&&mpeg(b,start)){
            int version=(b[start+1]>>>3)&3,index=(b[start+2]>>>2)&3;
            int hz=version==1||index>2?0:MP3_RATE[index]/(version==3?1:version==2?2:4);
            return new AudioHeader("mp3","audio/mpeg","MP3",hz,(b[start+3]&192)==192?1:2,0);
        }
        if((container>>>8)==0x494433)return new AudioHeader("mp3","audio/mpeg","MP3",0,0,0);
        throw new IOException("unsupported");
    }
    private static int littleShort(byte[] b,int i){return (b[i]&255)|((b[i+1]&255)<<8);}
    private static int value(byte[] b,int i){return (b[i]&255)<<24|(b[i+1]&255)<<16|(b[i+2]&255)<<8|(b[i+3]&255);}
}
