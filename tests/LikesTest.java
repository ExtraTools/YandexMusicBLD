package app.local.yandexmusicbld;
import java.util.*;

// Host check using the compiled app classes. The Android suite covers short
// merges through JNI. Here we exercise the large-collection fallback directly.
// From the repo root after an app build, with the JDK on PATH, run
// cp=build/arm64-v8a/classes:"$ANDROID_HOME"/platforms/android-35/android.jar
// javac --release 11 -classpath "$cp" -d build/unit tests/LikesTest.java
// java -classpath "build/unit:$cp" app.local.yandexmusicbld.LikesTest
final class LikesTest {
    private static void require(boolean valid,String message){
        if(!valid)throw new AssertionError(message);
    }
    private static Likes.Plan merge(Likes.Snapshot remote,List<String> before,List<String> current){
        return new Likes.Plan(remote,before,current,Collections.emptyList(),false);
    }
    public static void main(String[] args){
        List<String> before=new ArrayList<>();
        Likes.Snapshot remote=new Likes.Snapshot();
        for(int i=1;i<=20000;i++)before.add(Integer.toString(i));
        remote.order.addAll(before);
        Likes.Plan same=merge(remote,before,before);
        require(same.saved==null&&same.songs==null,"unchanged snapshot wrote data");
        require(new ArrayList<>(same.order).equals(before),"unchanged order");
        List<String> edited=new ArrayList<>(before);
        // Same count, different membership. Keep the new favorite at the
        // front and ignore a server response that still includes the removed ID.
        edited.set(3,"31001");
        remote.order.remove("19");remote.order.add("31002");
        Likes.Plan retried=merge(remote,before,edited);
        List<String> expected=new ArrayList<>(remote.order);
        expected.remove("4");expected.add(0,"31001");
        require(new ArrayList<>(retried.order).equals(expected),"concurrent unlike or late like lost");
        require(retried.saved!=null&&retried.saved.remote.equals(String.join(",",expected)),"wrong account order");
        require(remote.order.contains("4")&&!remote.order.contains("31001"),"mutated server snapshot");
        // A second retry still compares with the initial selection.
        edited.remove("31001");edited.add("4");edited.add("31003");
        Likes.Plan again=merge(remote,before,edited);
        expected=new ArrayList<>(remote.order);expected.add(0,"31003");
        require(new ArrayList<>(again.order).equals(expected),"second retry ignored latest changes");
        List<String> reversed=new ArrayList<>(before);Collections.reverse(reversed);
        require(new ArrayList<>(merge(remote,before,reversed).order).equals(new ArrayList<>(remote.order)),
            "order-only change lost server order");
        remote.skipped=1;
        Likes.Plan incomplete=merge(remote,before,edited);
        require(incomplete.order.contains("19")&&incomplete.order.contains("31003"),"partial response dropped a known ID");
        require(merge(new Likes.Snapshot(),before,before).order.isEmpty(),"empty server response");
        System.out.println("likes OK: 20000 IDs, cached order, edits during sync, repeated retries, empty response");
    }
}
