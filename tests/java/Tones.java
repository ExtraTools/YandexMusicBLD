package app.local.yandexmusicbld;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
                cursor.addRow(new Object[]{"wav","Эхо.WAV","application/octet-stream"});
                cursor.addRow(new Object[]{"wav","Эхо.WAV","audio/wav"});
            }
        }else if(p.length==1&&"_display_name".equals(p[0])){
            cursor.addRow(new Object[]{"flac".equals(u.getLastPathSegment())?"Звёзды":"Северный ветер"});
        }
        return cursor;
    }
    static final java.util.concurrent.atomic.AtomicInteger opened=new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicInteger cancelled=new java.util.concurrent.atomic.AtomicInteger();
    static final class CoverProbe {
        final String path="/qa-covers-"+android.os.SystemClock.elapsedRealtimeNanos()+"/";
        final CountDownLatch opened=new CountDownLatch(2),cancelled=new CountDownLatch(2);
        final CountDownLatch first=new CountDownLatch(1),second=new CountDownLatch(1),fresh=new CountDownLatch(1);
        void read(String name,android.os.CancellationSignal signal){
            if(signal==null||android.os.Looper.myLooper()==android.os.Looper.getMainLooper())return;
            if("fresh".equals(name)){fresh.countDown();return;}
            CountDownLatch gate="first".equals(name)?first:second;
            signal.setOnCancelListener(gate::countDown);
            opened.countDown();
            try{
                if(gate.await(5,TimeUnit.SECONDS)&&signal.isCanceled()){
                    cancelled.countDown();
                    signal.throwIfCanceled();
                }
            }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            finally{signal.setOnCancelListener(null);}
        }
    }
    static volatile CoverProbe coverProbe;
    @Override public android.content.res.AssetFileDescriptor openTypedAssetFile(Uri uri,String type,
            android.os.Bundle opts,android.os.CancellationSignal signal)throws FileNotFoundException{
        CoverProbe probe=coverProbe;
        if(probe!=null&&uri.getPath().startsWith(probe.path)){
            probe.read(uri.getLastPathSegment(),signal);
            return null; // No audio bytes or native decoder needed for the cover test.
        }
        // The metadata extractor can ask for the same URI while the audio
        // source opens. Block only the two actual decoder requests.
        if(uri.getLastPathSegment().startsWith("slow-")&&signal!=null&&
                Thread.currentThread().getName().startsWith("bld-document-")){
            opened.incrementAndGet();
            long until=android.os.SystemClock.elapsedRealtime()+12000;
            while(signal!=null&&!signal.isCanceled()&&android.os.SystemClock.elapsedRealtime()<until)
                android.os.SystemClock.sleep(20);
            if(signal!=null&&signal.isCanceled()){
                cancelled.incrementAndGet();
                signal.throwIfCanceled();
            }
            throw new FileNotFoundException("uncancelled");
        }
        return super.openTypedAssetFile(uri,type,opts,signal);
    }
    public synchronized ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if("/diagnostics".equals(uri.getPath())&&"wt".equals(mode)){
            return ParcelFileDescriptor.open(new File(getContext().getFilesDir(),"qa-journal.txt"),
                ParcelFileDescriptor.MODE_WRITE_ONLY|ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if(!"r".equals(mode))throw new FileNotFoundException();
        String codec=uri.getLastPathSegment();
        if("absent-art".equals(codec))throw new FileNotFoundException("Missing local document");
        if("mp3".equals(codec)||"m4a".equals(codec)||"flac".equals(codec)){
            String name="test."+codec;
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
