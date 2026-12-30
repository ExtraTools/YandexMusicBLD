package app.local.yandexmusicbld;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.*;

// Deterministic generated WAV. This class and provider only exist in the QA variant.
public final class Tones extends ContentProvider {
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return "audio/wav";}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String q,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String q,String[] a){throw new UnsupportedOperationException();}
    public Cursor query(Uri u,String[] p,String w,String[] a,String sort){
        if(p==null)return null;
        android.database.MatrixCursor cursor=new android.database.MatrixCursor(p);
        if("children".equals(u.getLastPathSegment())&&p.length==3){
            String id=android.provider.DocumentsContract.getDocumentId(u);
            String directory=android.provider.DocumentsContract.Document.MIME_TYPE_DIR;
            if("top".equals(id)){
                cursor.addRow(new Object[]{"branch","Альбом",directory});
                cursor.addRow(new Object[]{"skip",".скрытый","audio/flac"});
                cursor.addRow(new Object[]{"readme","Описание","text/plain"});
                cursor.addRow(new Object[]{"m4a","Пауза","audio/mp4"});
            }else if("branch".equals(id)){
                cursor.addRow(new Object[]{"top","Цикл",directory});
                cursor.addRow(new Object[]{"wav","Эхо","audio/wav"});
            }
        }else if(p.length==1&&"_display_name".equals(p[0])){
            cursor.addRow(new Object[]{"flac".equals(u.getLastPathSegment())?"Звёзды":"Северный ветер"});
        }
        return cursor;
    }
    public synchronized ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if("/diagnostics".equals(uri.getPath())&&"wt".equals(mode)){
            return ParcelFileDescriptor.open(new File(getContext().getFilesDir(),"qa-journal.txt"),
                ParcelFileDescriptor.MODE_WRITE_ONLY|ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if(!"r".equals(mode))throw new FileNotFoundException();
        String codec=uri.getLastPathSegment();
        if("mp3".equals(codec)||"m4a".equals(codec)||"flac".equals(codec)||"banner".equals(codec)){
            String name="banner".equals(codec)?"update-wave.png":"test."+codec;
            File file=new File(getContext().getFilesDir(),name);
            try(InputStream in=getContext().getAssets().open(name);FileOutputStream stream=new FileOutputStream(file)){
                byte[] buf=new byte[32768];int n;
                while((n=in.read(buf))!=-1)stream.write(buf,0,n);
            }catch(IOException e){throw new FileNotFoundException(name);}
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
        }
        File tone=new File(getContext().getFilesDir(),"qa-tone.wav");
        if(!tone.isFile()){
            int hz=16000,sec=150,len=hz*sec*2;
            ByteBuffer b=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            b.put("RIFF".getBytes()).putInt(len+36).put("WAVEfmt ".getBytes()).putInt(16);
            b.putShort((short)1).putShort((short)1).putInt(hz).putInt(2*hz).putShort((short)2).putShort((short)16);
            b.put("data".getBytes()).putInt(len);
            ByteBuffer sample=ByteBuffer.allocate(hz*2).order(ByteOrder.LITTLE_ENDIAN);
            for(int i=0;i<hz;i++)sample.putShort((short)(Math.sin(i*440*2*Math.PI/hz)*160));
            try(FileOutputStream out=new FileOutputStream(tone)){
                out.write(b.array());for(int i=0;i<sec;i++)out.write(sample.array());
            }catch(IOException e){throw new FileNotFoundException("tone");}
        }
        return ParcelFileDescriptor.open(tone,ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
