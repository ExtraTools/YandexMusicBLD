package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Maintenance of transient files only. Permanent audio is stored elsewhere. */
final class CacheFiles {
    private static final long STREAM_AGE=TimeUnit.DAYS.toMillis(7);
    private static final long PART_AGE=TimeUnit.DAYS.toMillis(1);
    static boolean fresh(File file,long now){
        return file.length()>0&&file.lastModified()>=now-STREAM_AGE;
    }
    static void streams(File dir,long maximum,long now,Consumer<String> expired){
        File[] files=dir.listFiles();if(files==null)return;
        long bytes=0;
        List<File> remaining=new ArrayList<>();
        for(File f:files){
            if(!f.isFile())continue;
            String name=f.getName();
            if(name.endsWith(".part")&&f.lastModified()<now-PART_AGE){f.delete();continue;}
            if(!name.endsWith(".audio"))continue;
            if(!fresh(f,now)&&f.delete()){expired.accept(name);continue;}
            bytes+=f.length();remaining.add(f);
        }
        if(bytes<=maximum)return;
        remaining.sort(Comparator.comparingLong(File::lastModified));
        for(File f:remaining){
            if(bytes<=maximum)break;
            long len=f.length();
            if(f.delete()){expired.accept(f.getName());bytes-=len;}
        }
    }
    private static final java.util.regex.Pattern PRIVATE_SONG=
        java.util.regex.Pattern.compile("[0-9]{1,22}\\.data");
    // Only completed downloads in the current private account directory.
    // Paused transfers keep their .part and .meta sidecars.
    static int clearDownloads(File dir){
        File[] files=dir.listFiles();
        if(files==null)return dir.exists()?1:0;
        int failed=0;
        for(File f:files){
            if(!PRIVATE_SONG.matcher(f.getName()).matches()||!f.isFile())continue;
            if(!f.delete()&&f.exists())failed++;
        }
        return failed;
    }
    // A cold inventory is shared by subsequent writes. When the bound is hit,
    // free a small reserve so a long scrolling session doesn't sort all the
    // existing covers on every cache insert. Never count .tmp files as covers.
    static final class Covers {
        private long bytes=-1;
        private List<File> inventory(File dir){
            List<File> current=new ArrayList<>();bytes=0;
            File[] files=dir.listFiles();
            if(files!=null)for(File f:files){
                if(!f.isFile())continue;
                if(f.getName().endsWith(".tmp")){f.delete();continue;}
                current.add(f);bytes+=f.length();
            }
            return current;
        }
        synchronized void reset(){bytes=-1;}
        synchronized boolean store(File dest,byte[] image,long maximum)throws IOException{
            if(maximum<=0||image.length>maximum||image.length==0)return false;
            File dir=dest.getParentFile();
            if(dir==null||!dir.isDirectory()&&!dir.mkdirs())return false;
            if(bytes<0)inventory(dir);
            long previous=dest.length();
            File temp=File.createTempFile("img",".tmp",dir);
            try{
                try(FileOutputStream stream=new FileOutputStream(temp)){stream.write(image);}
                if(!temp.renameTo(dest))return false;
                bytes+=image.length-previous;
            }finally{if(temp.exists())temp.delete();}
            if(bytes>maximum)shrink(dir,maximum,Math.max(image.length,maximum-maximum/10),dest);
            return true;
        }
        synchronized void reduce(File dir,long maximum){shrink(dir,maximum,maximum,null);}
        private void shrink(File dir,long maximum,long target,File keep){
            List<File> items=inventory(dir);
            if(bytes<=maximum)return;
            items.sort(Comparator.comparingLong(File::lastModified));
            for(File f:items){
                if(bytes<=target)break;
                if(f.equals(keep))continue;
                long length=f.length();if(f.delete())bytes-=length;
            }
        }
        synchronized void clear(File dir){
            List<File> items=inventory(dir);
            for(File f:items){long len=f.length();if(f.delete())bytes-=len;}
        }
    }
}
