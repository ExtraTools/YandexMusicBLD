package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Maintenance of transient files only. Permanent audio is stored elsewhere. */
final class CacheFiles {
    static final long RESERVE=96000000L, RECOVERY=128000000L;
    static boolean canStage(long usable,long size){
        return size>=0&&usable>=RESERVE&&size<=usable-RESERVE;
    }
    // Restore some headroom on real storage pressure. Never purge the
    // cache because of an unavailable volume (getUsableSpace returns 0).
    static long budget(long requested,long bytes,long usable){
        if(usable<=0||usable>=RESERVE)return Math.max(0,requested);
        return Math.max(0,Math.min(requested,bytes-(RECOVERY-usable)));
    }
    private static final long STREAM_AGE=TimeUnit.DAYS.toMillis(7);
    private static final long PART_AGE=TimeUnit.DAYS.toMillis(1);
    static boolean fresh(File file,long now){
        return fresh(file,now,file.length());
    }
    static boolean fresh(File file,long now,long bytes){
        return bytes>0&&file.lastModified()>=now-STREAM_AGE;
    }
    // Read modification times once. File.lastModified inside a comparator
    // causes O(n log n) filesystem queries and a moving sort order on hits.
    private static final class Entry implements Comparable<Entry>{
        final File file;
        final long time,size;
        Entry(File f){file=f;time=f.lastModified();size=f.length();}
        public int compareTo(Entry other){return Long.compare(time,other.time);}
    }
    static boolean streams(File dir,long maximum,long now,Consumer<String> expired){
        return streams(dir,maximum,now,expired,null);
    }
    static boolean streams(File dir,long maximum,long now,Consumer<String> expired,File reserved){
        File[] files=dir.listFiles();if(files==null)return false;
        long bytes=0;
        boolean changed=false;
        List<Entry> remaining=new ArrayList<>();
        for(File f:files){
            // A background reservation may run after the pending .part
            // has already been published. Its size was subtracted up front.
            if(f.equals(reserved)||!f.isFile())continue;
            String name=f.getName();
            if(name.endsWith(".part")&&f.lastModified()<now-PART_AGE){f.delete();continue;}
            if(!name.endsWith(".audio"))continue;
            Entry e=new Entry(f);
            if((e.size<=0||e.time<now-STREAM_AGE)&&f.delete()){
                expired.accept(name);changed=true;continue;
            }
            bytes+=e.size;remaining.add(e);
        }
        maximum=budget(maximum,bytes,dir.getUsableSpace());
        if(bytes<=maximum)return changed;
        Collections.sort(remaining);
        for(Entry e:remaining){
            if(bytes<=maximum)break;
            if(e.file.delete()){expired.accept(e.file.getName());bytes-=e.size;changed=true;}
        }
        return changed;
    }
    // Only completed downloads in the current private account directory.
    // Paused transfers keep their .part and .meta sidecars.
    static int clearDownloads(File dir){
        File[] files=dir.listFiles();
        if(files==null)return dir.exists()?1:0;
        int failed=0;
        for(File f:files){
            if(TrackKey.completed(f.getName()).isEmpty()||!f.isFile())continue;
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
            if(!canStage(dir.getUsableSpace(),image.length))return false;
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
            List<Entry> ordered=new ArrayList<>(items.size());
            for(File f:items)if(!f.equals(keep))ordered.add(new Entry(f));
            Collections.sort(ordered);
            for(Entry e:ordered){
                if(bytes<=target)break;
                if(e.file.delete())bytes-=e.size;
            }
        }
        synchronized void clear(File dir){
            List<File> items=inventory(dir);
            for(File f:items){long len=f.length();if(f.delete())bytes-=len;}
        }
    }
}
