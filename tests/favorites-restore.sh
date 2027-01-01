#!/usr/bin/env bash
# Run Startup's ordering and account filtering against the in-memory
# preference store from preferences.sh. No emulator or account required.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-favorites.XXXXXXXX")
trap 'rm -r -- "$dest"' EXIT
jar=${ANDROID_JAR:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platforms/android-35/android.jar}
sed 's/private static final class File/static final class File/' tests/LargePreferencesTest.java > "$dest/LargePreferencesTest.java"
{
cat <<'JAVA'
package app.local.yandexmusicbld;
import android.content.SharedPreferences;
import java.util.*;
import app.local.yandexmusicbld.LargePreferencesTest.File;

final class RestoreTest {
    static final String A="content://device/first",B="content://device/second",UPLOAD="userUpload_813246";
    static SharedPreferences prefs;
    static Set<String> likes;
    static class StationSnapshot {static final String KEY="stationSnapshot";}
    static class Net {
        static String uid;
        static boolean signed(){return !uid.isEmpty();}
        static String uid(){return uid;}
    }
    static class Store {
JAVA
sed -n '/^    static String userKey(/p; /^    static boolean trackKey(/p' android/java/Store.java
cat <<'JAVA'
    }
    static class UserLibrary {
        static SharedPreferences file;
        static SharedPreferences favorites(){return file;}
JAVA
sed -n '/^    static String owner()/p; /^    private static void rememberLikes()/,/^    }$/p' android/java/UserLibrary.java
cat <<'JAVA'
        static void logoutBeforeLocalSave(){
            rememberLikes();
JAVA
sed -n '/^        prefs.edit().remove("uid")/,/\.apply();$/p' android/java/UserLibrary.java
cat <<'JAVA'
        }
    }
    // android.jar contains throwing JSON stubs. Only these simple unescaped
    // ID arrays are needed to exercise the production ordering logic.
    static class JSONException extends Exception {}
    static class JSONArray {
        final String[] ids;
        JSONArray(String text)throws JSONException{
            if(!text.startsWith("[\"")||!text.endsWith("\"]"))throw new JSONException();
            ids=text.substring(2,text.length()-2).split("\",\"");
        }
        int length(){return ids.length;}
        String getString(int n){return ids[n];}
    }
    static class Track {boolean local(){return true;}}
    static class Catalog {
        final Set<String> ids=new HashSet<>(List.of(A,B,"9","7","21",UPLOAD));
        Track lookup(String id){return ids.contains(id)?new Track():null;}
    }
    static final Catalog songs=new Catalog();
    static void restore(String uid,String... expected){
        Net.uid=uid;
        LinkedHashSet<String> liked=new LinkedHashSet<>();
        List<Track> order=new ArrayList<>(),recent=new ArrayList<>();
JAVA
sed -n '/^        android.content.SharedPreferences favorites=/,/^        if(pos</p' android/java/Startup.java | sed '$d'
cat <<'JAVA'
        if(!new ArrayList<>(liked).equals(Arrays.asList(expected)))
            throw new AssertionError("owner "+uid+" restored "+liked+" expected "+Arrays.toString(expected));
        likes=liked;
    }
    static void coldStart(File main,File target,boolean full,String... expected){
        main.restart();target.restart();
        main.full=target.full=full;
        prefs=main.pref;
        Net.uid=prefs.getString("uid","");
        UserLibrary.file=LargePreferences.split(prefs,target.pref,true,UserLibrary.owner());
        if(UserLibrary.file!=(full?prefs:target.pref))throw new AssertionError("wrong fallback");
        restore(Net.uid,expected);
    }
    static void interruptedSwitch(boolean startSignedIn,boolean recoverSpace){
        File main=new File(),target=new File();
        SharedPreferences.Editor legacy=main.edit().putString("likedOrder","[\"9\",\""+A+"\"]")
            .putString("savedLikes.59","21,7");
        if(startSignedIn)legacy.putString("uid","31");
        legacy.commit();
        if(startSignedIn){
            // Both writes fail at startup. Space for the main file returns
            // by logout. Kill after uid removal, before persistLikes().
            coldStart(main,target,true,"9",A);
            main.full=false;
            UserLibrary.logoutBeforeLocalSave();
            if(main.disk.containsKey("uid")||!"9".equals(main.disk.get("savedLikes.31")))
                throw new AssertionError("logout not persisted");
        }
        // Also cover an unsigned cold launch with a legacy untagged order.
        // Kill just after Net.login writes the next uid, before signedIn().
        coldStart(main,target,true,A);
        main.full=false;
        prefs.edit().putString("uid","59").apply();
        coldStart(main,target,!recoverSpace,A,"21","7");
        if(!recoverSpace)coldStart(main,target,false,A,"21","7");
    }
    public static void main(String[] args){
        for(boolean signedIn:new boolean[]{true,false})
            for(boolean recover:new boolean[]{true,false})interruptedSwitch(signedIn,recover);
        File main=new File(),target=new File();
        String order="[\"9\",\""+B+"\",\"7\",\"9\",\""+A+"\"]";
        main.edit().putString("likedOrder",order).putString("savedLikes.59","21,7,21,999,"+UPLOAD).commit();
        target.full=true;
        UserLibrary.file=LargePreferences.split(main.pref,target.pref,true,"31");
        if(UserLibrary.file!=main.pref)throw new AssertionError("expected full disk fallback");
        restore("31","9",B,"7",A);
        // The fallback store was last written by 31. Login changed on disk
        // before the new profile's order was saved.
        main.restart();target.restart();
        UserLibrary.file=LargePreferences.split(main.pref,target.pref,true,"59");
        restore("59",B,A,"21","7",UPLOAD);
        restore("83",B,A);
        restore("",B,A);
        restore("31","9",B,"7",A);
        main.restart();target.restart();
        UserLibrary.file=LargePreferences.split(main.pref,target.pref,true,"59");
        restore("59",B,A,"21","7",UPLOAD);
        songs.ids.remove(B);
        restore("59",A,"21","7",UPLOAD);
        target.edit().putString("likedOrder","broken").putStringSet("likes",Set.of(A,"9")).commit();
        restore("59",A,"21","7",UPLOAD);
        System.out.println("PASS restored order, local documents, interrupted logout and login, unsigned cold fallback and full disk");
    }
}
JAVA
} > "$dest/RestoreTest.java"
javac --release 11 -encoding UTF-8 -cp "$jar" -d "$dest" "$dest"/*.java android/java/{LargePreferences,PreferenceDefaults,TrackKey}.java
java -cp "$dest:$jar" app.local.yandexmusicbld.RestoreTest
