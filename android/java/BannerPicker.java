package app.local.yandexmusicbld;

import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.*;
import java.lang.ref.WeakReference;

/** A device preference. No account data, provider paths or URI grants are retained. */
final class BannerPicker {
    static final int REQUEST=175;
    private static final int EDGE=1080,MAX_BYTES=32*1024*1024;
    private BannerPicker(){}

    static android.app.Dialog choose(Main m){
        if(!m.active||m.isFinishing()||m.isDestroyed())return null;
        if(!ProfileBanner.hasPhoto()){open(m);return null;}
        return new RsPrompt(m).setTitle("Баннер профиля")
            .setMessage("Фото видно только в приложении на этом устройстве.")
            .setPositiveButton("Выбрать фото",(d,i)->open(m))
            .setNeutralButton("Сбросить",(d,i)->change(m,null))
            .setNegativeButton("Отмена",null).show();
    }

    private static File destination(Context context){
        return new File(context.getFilesDir(),"profile-banner.jpg");
    }

    private static void open(Main m){
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{m.startActivityForResult(pick,REQUEST);}
        catch(ActivityNotFoundException|SecurityException e){m.toast("Не удалось открыть выбор фото");}
    }

    static void result(Main m,Uri uri){
        if(uri==null)return;
        if(!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())){
            m.toast("Не удалось открыть фото");return;
        }
        change(m,uri);
    }

    private static void change(Main m,Uri uri){
        Context context=m.getApplicationContext();
        WeakReference<Main> owner=new WeakReference<>(m);
        // The single worker also orders a reset after any pending write.
        Main.worker.execute(()->{
            File target=destination(context);
            Bitmap chosen;
            try{
                if(uri==null){
                    if(!target.delete()&&target.exists())throw new IOException();
                    chosen=null;
                }else chosen=save(context,uri,target);
            }catch(IOException|RuntimeException|OutOfMemoryError e){
                Net.ui.post(()->{
                    Main host=owner.get();
                    if(host!=null&&!host.isDestroyed()&&!host.isFinishing())
                        host.toast(uri==null?"Не удалось сбросить баннер":"Не удалось сохранить баннер. Попробуй другое фото");
                });
                return;
            }
            Net.ui.post(()->ProfileBanner.replace(chosen));
        });
    }

    private static Bitmap save(Context context,Uri uri,File target)throws IOException{
        // A provider can return an unseekable pipe. Use one bounded, private
        // snapshot for metadata and both decode passes. Unlink it before
        // writing so even process death cannot leave the original photo.
        File scratch=File.createTempFile("banner-",null,context.getCacheDir());
        Bitmap source;
        int orientation;
        try(RandomAccessFile data=new RandomAccessFile(scratch,"rw")){
            if(!scratch.delete())throw new IOException();
            try(InputStream in=context.getContentResolver().openInputStream(uri)){
                if(in==null)throw new IOException();
                byte[] bytes=new byte[32768];
                int remaining=MAX_BYTES;
                for(int n;(n=in.read(bytes))!=-1;){
                    if(n==0||n>remaining)throw new IOException();
                    data.write(bytes,0,n);remaining-=n;
                }
            }
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inJustDecodeBounds=true;
            data.seek(0);
            BitmapFactory.decodeFileDescriptor(data.getFD(),null,opts);
            int w=opts.outWidth,h=opts.outHeight;
            if(w<=0||h<=0||w>32768||h>32768||(long)w*h>128_000_000L||
                opts.outMimeType==null||!opts.outMimeType.startsWith("image/"))throw new IOException();
            data.seek(0);
            try{orientation=new ExifInterface(data.getFD()).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);}
            catch(IOException ignored){orientation=1;}
            opts.inJustDecodeBounds=false;
            opts.inSampleSize=1;
            while(Math.max(w,h)>EDGE*2*opts.inSampleSize)opts.inSampleSize*=2;
            data.seek(0);
            source=BitmapFactory.decodeFileDescriptor(data.getFD(),null,opts);
            if(source==null)throw new IOException();
        }finally{if(scratch.exists())scratch.delete();}

        Bitmap output=null;
        boolean delivered=false;
        // Rename only a completed JPEG on the same filesystem. The previous
        // banner remains readable if a decoder, write or sync fails.
        File stage=new File(target.getParentFile(),"profile-banner.new");
        try{
            output=transform(source,orientation);
            try(FileOutputStream stream=new FileOutputStream(stage)){
                if(!output.compress(Bitmap.CompressFormat.JPEG,90,stream))throw new IOException();
                stream.getFD().sync();
            }
            if(!stage.renameTo(target))throw new IOException();
            delivered=true;
            return output;
        }finally{
            if(stage.exists())stage.delete();
            if(!delivered&&output!=null&&output!=source)output.recycle();
            if(!delivered||source!=output)source.recycle();
        }
    }

    private static Bitmap transform(Bitmap source,int orientation){
        int w=source.getWidth(),h=source.getHeight();
        float scale=Math.min(1f,(float)EDGE/Math.max(w,h));
        Matrix m=new Matrix();
        switch(orientation){
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:m.setScale(-1,1);break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:m.setScale(1,-1);break;
            case ExifInterface.ORIENTATION_ROTATE_180:m.setRotate(180);break;
            case ExifInterface.ORIENTATION_ROTATE_90:m.setRotate(90);break;
            case ExifInterface.ORIENTATION_ROTATE_270:m.setRotate(-90);break;
            case ExifInterface.ORIENTATION_TRANSPOSE:m.setRotate(90);m.postScale(-1,1);break;
            case ExifInterface.ORIENTATION_TRANSVERSE:m.setRotate(-90);m.postScale(-1,1);break;
        }
        m.postScale(scale,scale);
        return Bitmap.createBitmap(source,0,0,w,h,m,true);
    }
}
