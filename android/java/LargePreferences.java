package app.local.yandexmusicbld;

import android.content.SharedPreferences;
import java.util.*;

/** SharedPreferences writes a whole XML document for one changed position.
 * Isolate the ordered library and release feed on their respective workers.
 * No token, profile, queue position or unrelated preference is copied. */
final class LargePreferences {
    private LargePreferences(){}
    private static final String IMPORTED="copiedFromSettings";
    static final String OWNER="likedOwner";

    // Call once per file on the initial worker. A successful commit of the
    // destination is the durability barrier. A death before source cleanup
    // must not replay old data over a newer save. On ENOSPC continue using
    // the original store for this process and retry after the next launch.
    static SharedPreferences split(SharedPreferences main,SharedPreferences target,boolean likes,String owner){
        String marker=likes?"favoritesSeparated":"historySeparated";
        if(main.contains(marker))return target;
        SharedPreferences.Editor remove=main.edit();
        SharedPreferences.Editor copy=null;
        boolean imported=target.contains(IMPORTED);
        for(Map.Entry<String,?> entry:main.getAll().entrySet()){
            String key=entry.getKey();
            Object value=entry.getValue();
            boolean oldSet=likes&&"likes".equals(key)&&value instanceof Set;
            if(!oldSet&&(!(value instanceof String)||!(likes?
                    "likedOrder".equals(key)||savedKey(key):"releaseRows".equals(key))))continue;
            if(!imported){
                if(copy==null)copy=target.edit();
                if(oldSet)copy.putStringSet(key,main.getStringSet(key,Collections.emptySet()));
                else copy.putString(key,(String)value);
            }
            remove.remove(key);
        }
        if(likes)remove.remove(OWNER);
        if(copy!=null){
            // A previous launch may have fallen back to the original file
            // on a full disk and then changed accounts before writing again.
            if(likes)copy.putString(OWNER,main.getString(OWNER,owner));
            if(!copy.putString(IMPORTED,"1").commit()){
                // Pin an untagged legacy order before any change of uid,
                // including a cold start while signed out. Even if this
                // apply cannot reach disk, the next successful main-file
                // write will include the owner alongside the changed uid.
                if(likes&&!main.contains(OWNER))main.edit().putString(OWNER,owner).apply();
                return main;
            }
        }
        remove.putString(marker,"1").apply();
        return target;
    }
    private static boolean savedKey(String key){
        return key.startsWith("savedLikes.")&&TrackKey.numeric(key.substring("savedLikes.".length()));
    }
    static boolean belongs(SharedPreferences file,String owner){
        return owner.equals(file.getString(OWNER,owner));
    }
}
