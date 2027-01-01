package app.local.yandexmusicbld;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;

public final class LargePreferencesTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static final class File {
        final Map<String,Object> disk=new HashMap<>(),memory=new HashMap<>();
        boolean full,die;
        int reads,writes;
        final SharedPreferences pref=(SharedPreferences)Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{SharedPreferences.class},(p,f,args)->{
                switch(f.getName()){
                    case "contains":return memory.containsKey(args[0]);
                    case "getString":case "getStringSet":return memory.getOrDefault(args[0],args[1]);
                    case "getAll":reads++;return new HashMap<>(memory);
                    case "edit":return edit();
                    default:throw new AssertionError(f);
                }
            });
        void restart(){memory.clear();memory.putAll(disk);full=die=false;}
        SharedPreferences.Editor edit(){
            Map<String,Object> pending=new HashMap<>();
            return (SharedPreferences.Editor)Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},(p,f,args)->{
                    switch(f.getName()){
                        case "putString":case "putStringSet":pending.put((String)args[0],args[1]);return p;
                        case "remove":pending.put((String)args[0],null);return p;
                        case "apply":case "commit":
                            if(die)throw new Interrupted();
                            pending.forEach((k,v)->{if(v==null)memory.remove(k);else memory.put(k,v);});
                            if(!full){writes++;disk.clear();disk.putAll(memory);}
                            return !full;
                        default:throw new AssertionError(f);
                    }
                });
        }
    }
    private static final class Interrupted extends RuntimeException {}
    private static void updateDefaults(){
        File fresh=new File();
        PreferenceDefaults.apply(fresh.pref);
        for(String key:new String[]{"checkOnOpen","checks","alerts","announcements","preload"})
            check("1".equals(fresh.disk.get(key)));
        check("0".equals(fresh.disk.get("autoStage"))&&!fresh.disk.containsKey("asked")&&fresh.writes==1);
        fresh.restart();
        PreferenceDefaults.apply(fresh.pref);
        check(fresh.writes==1);

        File saved=new File();
        saved.edit().putString("checkOnOpen","0").putString("alerts","0").putString("announcements","0")
            .putString("autoStage","1").putString("checks","1").putString("asked","1").commit();
        Map<String,Object> explicit=new HashMap<>(saved.disk);
        PreferenceDefaults.apply(saved.pref);
        check(saved.disk.entrySet().containsAll(explicit.entrySet()));
        for(String key:new String[]{"checkOnOpen","alerts","checks"}){
            File partial=new File();
            partial.edit().putString(key,"0").commit();
            PreferenceDefaults.apply(partial.pref);
            check("0".equals(partial.disk.get(key))&&"0".equals(partial.disk.get("checks")));
            check("1".equals(partial.disk.get("announcements")));
        }
        File download=new File();
        download.edit().putString("alerts","0").putString("autoStage","1").commit();
        PreferenceDefaults.apply(download.pref);
        check("1".equals(download.disk.get("checks")));
        System.out.println("PASS update defaults, saved choices, background job, no redundant writes");
    }
    public static void main(String[] args){
        updateDefaults();
        File main=new File(),likes=new File(),feed=new File();
        main.edit().putString("elapsed","23141").putString("index","42").putString("uid","31")
            .putString("access","private").putString("resume.31.origin","local")
            .putString("likedOrder","[1,2]").putString("savedLikes.31","1,2").putString("savedLikes.59","88")
            .putString("savedLikes.31.bad","bad").putString("savedLikes.","empty").putString("savedLikes.device","device")
            .putStringSet("likes",Set.of("legacy")).putString("releaseRows","notes").commit();
        Map<String,Object> before=new HashMap<>(main.disk);
        likes.full=true;
        check(LargePreferences.split(main.pref,likes.pref,true,"31")==main.pref);
        before.put(LargePreferences.OWNER,"31");
        check(main.disk.equals(before)&&main.memory.equals(before)&&likes.disk.isEmpty());
        main.restart();likes.restart();main.die=true;
        try{LargePreferences.split(main.pref,likes.pref,true,"59");throw new AssertionError();}
        catch(Interrupted expected){}
        check(main.disk.equals(before)&&likes.disk.size()==6);
        check("88".equals(likes.disk.get("savedLikes.59"))&&"1,2".equals(likes.disk.get("savedLikes.31")));
        check(Set.of("legacy").equals(likes.disk.get("likes")));
        check(LargePreferences.belongs(likes.pref,"31")&&!LargePreferences.belongs(likes.pref,"59"));
        check(!likes.disk.containsKey("uid")&&!likes.disk.containsKey("access"));
        likes.edit().putString("likedOrder","[2,1]").commit();
        main.restart();likes.restart();
        check(LargePreferences.split(main.pref,likes.pref,true,"31")==likes.pref);
        check("[2,1]".equals(likes.disk.get("likedOrder")));
        check(!main.memory.containsKey(LargePreferences.OWNER));
        check(!main.memory.containsKey("likedOrder")&&!main.memory.containsKey("savedLikes.31"));
        check(main.memory.containsKey("savedLikes.")&&main.memory.containsKey("savedLikes.31.bad")&&main.memory.containsKey("savedLikes.device"));
        check(main.memory.containsKey("releaseRows")&&!likes.memory.containsKey("releaseRows"));
        check(LargePreferences.split(main.pref,feed.pref,false,"")==feed.pref);
        check("notes".equals(feed.disk.get("releaseRows"))&&feed.disk.size()==2);
        check(!main.disk.containsKey("releaseRows"));
        for(String k:new String[]{"elapsed","index","uid","access","resume.31.origin"})check(before.get(k).equals(main.disk.get(k)));
        main.restart();likes.restart();feed.restart();
        int reads=main.reads,writes=main.writes;
        LargePreferences.split(main.pref,likes.pref,true,"59");
        LargePreferences.split(main.pref,feed.pref,false,"");
        check(reads==main.reads&&writes==main.writes);
        int bulk=likes.writes+feed.writes;
        for(int i=1;i<=80;i++)main.edit().putString("elapsed",Integer.toString(i*15000)).apply();
        check(bulk==likes.writes+feed.writes&&"1200000".equals(main.disk.get("elapsed")));
        File fresh=new File(),empty=new File();
        check(LargePreferences.split(fresh.pref,empty.pref,true,"device")==empty.pref&&empty.writes==0);
        System.out.println("PASS preference migration: ENOSPC, death after copy, retry, owners, legacy sets, no copying secrets, 80 checkpoints");
    }
}
