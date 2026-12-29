package app.local.yandexmusicbld;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Arrays;

public final class FontCheck {
    private static void reject(byte[] data){
        try{FontContainer.unpack(data);throw new AssertionError("unexpected font accepted");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        for(int n=0;n<128;n++)reject(new byte[n]);
        reject(new byte[FontContainer.MAX_FILE+1]);
        // Synthetic single head table with no proprietary outlines.
        byte[] table=new byte[120];
        ByteBuffer b=ByteBuffer.wrap(table);
        b.putInt(0x774f4646).putInt(65536).putInt(120).putShort((short)1);
        b.putInt(16,84);b.position(44);
        b.putInt(0x68656164).putInt(64).putInt(56).putInt(56).putInt(0);
        byte[] view=FontContainer.unpack(table);
        if(view.length!=84)throw new AssertionError("uncompressed font size");
        for(int p:new int[]{0,4,8,12,16,44,48,52,56,60,66}){
            byte[] copy=table.clone();copy[p]^=1;reject(copy);
        }
        for(String arg:args){
            byte[] src=Files.readAllBytes(Paths.get(arg));
            byte[] decoded=FontContainer.unpack(src);
            if(decoded.length!=ByteBuffer.wrap(src).getInt(16))throw new AssertionError("font size");
            for(int i=0;i<64;i++)reject(Arrays.copyOf(src,src.length*i/64));
            byte[] altered=src.clone();altered[ByteBuffer.wrap(src).getInt(48)]^=0x40;reject(altered);
            if(System.getProperty("output")!=null){
                String file=Paths.get(arg).getFileName().toString().replace(".woff",".ttf");
                Files.write(Paths.get(System.getProperty("output"),file),decoded);
            }
        }
        System.out.println("Font checks passed ("+args.length+" external samples)");
    }
}
