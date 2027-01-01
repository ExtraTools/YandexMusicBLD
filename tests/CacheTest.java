package app.local.yandexmusicbld;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class CacheTest {
    private static File make(File dir,String name,long at)throws Exception{
        File file=new File(dir,name);
        Files.write(file.toPath(),new byte[128]);
        if(!file.setLastModified(at))throw new IOException();
        return file;
    }
    private static void require(boolean actual){if(!actual)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        long now=1777000000000L,day=86400000L;
        require(CacheFiles.budget(900000000,200000000,80000000)==152000000);
        require(CacheFiles.budget(80000000,200000000,80000000)==80000000);
        require(CacheFiles.budget(900000000,4000,80000000)==0);
        require(CacheFiles.budget(12345,4000,0)==12345);
        require(CacheFiles.budget(12345,4000,CacheFiles.RESERVE)==12345);
        require(CacheFiles.canStage(CacheFiles.RESERVE+1,1));
        require(!CacheFiles.canStage(CacheFiles.RESERVE,1));
        require(!CacheFiles.canStage(0,0)&&!CacheFiles.canStage(10,Long.MAX_VALUE));
        Path root=Files.createTempDirectory("bld-cache-tests-");
        try{
            File dir=root.toFile();
            File guarded=make(dir,"1.data",now-100*day);
            File expired=make(dir,"2-high.audio",now-7*day-1);
            File boundary=make(dir,"3-high.audio",now-7*day);
            File newest=make(dir,"4-high.audio",now);
            File interrupted=make(dir,"5.part",now-day-1);
            File active=make(dir,"6.part",now-11000);
            Set<String> removed=new HashSet<>();
            CacheFiles.streams(dir,512,now,removed::add);
            require(guarded.isFile()&&!expired.exists()&&boundary.isFile()&&newest.isFile());
            require(!interrupted.exists()&&active.isFile()&&removed.equals(Collections.singleton(expired.getName())));
            CacheFiles.streams(dir,128,now,removed::add);
            require(!boundary.exists()&&newest.isFile()&&guarded.isFile()&&removed.size()==2);
            File replaced=make(dir,"7-high.audio",now-5000);
            require(!CacheFiles.streams(dir,128,now,removed::add,replaced));
            require(newest.isFile()&&replaced.isFile());
            require(CacheFiles.streams(dir,0,now,removed::add,replaced));
            require(!newest.exists()&&replaced.isFile()&&guarded.isFile()&&active.isFile());
            CacheFiles.Covers covers=new CacheFiles.Covers();
            File folder=Files.createDirectory(root.resolve("covers")).toFile();
            File oldest=make(folder,"old",now-5000);
            File recent=make(folder,"recent",now);
            File target=new File(folder,"target");
            require(!covers.store(target,new byte[0],320));
            require(!covers.store(target,new byte[350],320));
            require(covers.store(target,new byte[64],320));
            require(oldest.isFile()&&recent.isFile()&&target.length()==64);
            require(covers.store(target,new byte[128],320));
            require(!oldest.exists()&&recent.isFile()&&target.length()==128);
            for(int i=0;i<500;i++){
                require(covers.store(new File(folder,"i"+i),new byte[64],512));
                require(Arrays.stream(folder.listFiles()).mapToLong(File::length).sum()<=512);
            }
            covers.reduce(folder,64);require(folder.list().length==1);
            covers.clear(folder);require(folder.list().length==0&&guarded.isFile());
            File saved=Files.createDirectory(root.resolve("saved")).toFile();
            File ready=make(saved,"12.data",now), pause=make(saved,"15.data.part",now), validator=make(saved,"15.data.meta",now);
            File other=make(saved,"catalog.data",now);
            String key="150a123f-0e22-4222-ae20-a01ff00222aa";
            File uploaded=make(saved,key+".data",now), held=make(saved,key+".data.part",now);
            File invalid=make(saved,key+".extra.data",now);
            require(TrackKey.cover(key)&&TrackKey.cover("12")&&TrackKey.cover("art-aaaabbbbccccddddeeeeffff"));
            require(!TrackKey.numeric(key)&&!TrackKey.cover("../"+key)&&!TrackKey.cover("99.data"));
            require(!TrackKey.valid("1".repeat(23))&&!TrackKey.valid("a".repeat(36)));
            require(TrackKey.completed(key+".data").equals(key)&&TrackKey.completed(key+".data.meta").isEmpty());
            require(CacheFiles.clearDownloads(saved)==0&&!ready.exists()&&pause.exists()&&validator.exists()&&other.exists()&&guarded.exists());
            require(!uploaded.exists()&&held.exists()&&invalid.exists());
            require(CacheFiles.clearDownloads(saved)==0);
            System.out.println("PASS: audio TTL, paused transfers, scoped download clearing, cover replacement and 500 capacity-bound writes.");
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path f:(Iterable<Path>)files.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(f);
            }
        }
    }
}
