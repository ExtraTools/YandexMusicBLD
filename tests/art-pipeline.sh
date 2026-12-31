#!/usr/bin/env bash
# Host-only artwork pipeline. Provide a prior checkout via --baseline <dir>
# for the same synthetic load without the new regression expectations.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-art.XXXXXXXX")
trap 'rm -r -- "$dest"' EXIT
sdk=${ANDROID_HOME:?Set ANDROID_HOME}/platforms/android-35/android.jar
mkdir -p "$dest/classes" "$dest/covers"
# The uncalled Android APIs come from android.jar. Only the small parts used
# by the deterministic scheduler/decoder below are replaced on the host.
cat >"$dest/SystemClock.java" <<'JAVA'
package android.os;
public final class SystemClock {
    public static long now;
    public static long elapsedRealtime(){return now;}
}
JAVA
cat >"$dest/LruCache.java" <<'JAVA'
package android.util;
import java.util.LinkedHashMap;
public class LruCache<K,V> {
    private final LinkedHashMap<K,V> map=new LinkedHashMap<>(16,.75f,true);
    private final int limit;
    private int used;
    public LruCache(int max){limit=max;}
    public int maxSize(){return limit;}
    protected int sizeOf(K key,V value){return 1;}
    public V get(K key){return map.get(key);}
    public V remove(K key){
        V old=map.remove(key);
        if(old!=null)used-=sizeOf(key,old);
        return old;
    }
    public V put(K key,V value){
        V old=remove(key);
        map.put(key,value);used+=sizeOf(key,value);
        trimToSize(limit);return old;
    }
    public void trimToSize(int size){while(used>size)remove(map.keySet().iterator().next());}
    public void evictAll(){trimToSize(0);}
}
JAVA
cat >"$dest/Bitmap.java" <<'JAVA'
package android.graphics;
public final class Bitmap {
    final int edge;
    Bitmap(int size){edge=size;}
    public static int scales;
    public static Bitmap createScaledBitmap(Bitmap image,int width,int height,boolean filter){
        if(width!=height||width>=image.edge||!filter)throw new AssertionError("invalid thumbnail resize");
        scales++;
        return new Bitmap(width);
    }
    public int getAllocationByteCount(){return 4*edge*edge;}
    public int getWidth(){return edge;}
    public int getHeight(){return edge;}
    public boolean isRecycled(){return false;}
}
JAVA
cat >"$dest/BitmapFactory.java" <<'JAVA'
package android.graphics;
public final class BitmapFactory {
    public static int headers,decodes,allocated;
    public static final class Options {
        public int outWidth,outHeight,inSampleSize;
        public boolean inJustDecodeBounds;
    }
    public static Bitmap decodeByteArray(byte[] bytes,int off,int len,Options o){
        int edge=java.nio.ByteBuffer.wrap(bytes,off,len).getInt();
        if(o.inJustDecodeBounds){headers++;o.outWidth=o.outHeight=edge;return null;}
        Bitmap bitmap=new Bitmap(edge/o.inSampleSize);
        decodes++;allocated+=bitmap.getAllocationByteCount();return bitmap;
    }
}
JAVA
cat >"$dest/Paint.java" <<'JAVA'
package android.graphics;
public class Paint { public static final int FILTER_BITMAP_FLAG=2; public Paint(int flags){} }
JAVA
echo 'package android.graphics; public class Path { public void rewind(){} public void addRoundRect(float a,float b,float c,float d,float e,float f,Direction g){} public enum Direction { CW } }' >"$dest/Path.java"
echo 'package android.graphics.drawable; public class Drawable {}' >"$dest/Drawable.java"
cat >"$dest/GradientDrawable.java" <<'JAVA'
package android.graphics.drawable;
public class GradientDrawable extends Drawable {
    public void setColor(int color){}
    public void setCornerRadius(float r){}
    public float getCornerRadius(){return 0;}
}
JAVA
cat >"$dest/BitmapDrawable.java" <<'JAVA'
package android.graphics.drawable;
import android.graphics.Bitmap;
public class BitmapDrawable extends Drawable {
    private final Bitmap image;
    public BitmapDrawable(Bitmap image){this.image=image;}
    public Bitmap getBitmap(){return image;}
}
JAVA
cat >"$dest/ImageView.java" <<'JAVA'
package android.widget;
import android.graphics.*;
import android.graphics.drawable.*;
public class ImageView {
    public enum ScaleType { CENTER_CROP }
    private static final java.util.ArrayDeque<Runnable> frame=new java.util.ArrayDeque<>();
    private boolean attached=true;
    public static int backgrounds;
    private Object tag;
    private Drawable image,background;
    public ImageView(android.content.Context c){}
    public Drawable getDrawable(){return image;}
    public void setImageBitmap(Bitmap b){image=b==null?null:new BitmapDrawable(b);}
    public void setImageDrawable(Drawable d){image=d;}
    public void setImageResource(int id){image=null;}
    public void setBackground(Drawable d){backgrounds++;background=d;}
    public Drawable getBackground(){return background;}
    public void setTag(Object value){tag=value;}
    public Object getTag(){return tag;}
    public boolean isAttachedToWindow(){return attached;}
    public void postOnAnimation(Runnable task){frame.add(task);}
    public void removeCallbacks(Runnable task){frame.remove(task);}
    public static void nextFrame(){while(!frame.isEmpty())frame.remove().run();}
    protected void onAttachedToWindow(){attached=true;}
    protected void onDetachedFromWindow(){attached=false;}
    public void setImageAlpha(int alpha){}
    public void setScaleType(ScaleType type){}
    public ScaleType getScaleType(){return ScaleType.CENTER_CROP;}
    public void setClipToOutline(boolean clip){}
    public boolean getClipToOutline(){return false;}
    public boolean isShown(){return attached;}
    public int getHeight(){return 100;}
    public int getWidth(){return 100;}
    protected void onDraw(Canvas c){}
    public void draw(Canvas c){}
}
JAVA
src=android/java
mode=check
if [[ $# == 2 && $1 == --baseline ]]; then src=$2/android/java; mode=baseline
elif [[ $# != 0 ]]; then echo "Usage: $0 [--baseline checkout]" >&2; exit 2
fi
# Host the player's actual foreground callback without Android layout code.
{
  cat <<'JAVA'
package app.local.yandexmusicbld;
import static app.local.yandexmusicbld.Core.*;
final class ArtResume {
    final ArtResume m=this;
    final int artSize=800;
    static int dp(float value){return Math.round(value);}
    boolean tiny;
    static class Credit {
        android.widget.ImageView photo;
        android.widget.ImageView getChildAt(int i){return i==0?photo:null;}
    }
    final Credit credit=new Credit();
    final android.widget.ImageView cover;
    final Track showing;
    ArtResume(CoverView image,Track t){cover=image;showing=t;}
    int retries;
    void artwork(android.widget.ImageView image,Track t,int size){retries++;Artwork.show(image,t,size);}
JAVA
  if [[ $mode == check ]]; then
    sed -n '/^    void resumeArtwork()/,/^    }/p' "$src/RsDeck.java"
  else
    echo '    void resumeArtwork(){throw new AssertionError("current version only");}'
  fi
  echo '}'
} >"$dest/ArtResume.java"
javac --release 11 -encoding UTF-8 -cp "$sdk" -d "$dest/classes" "$dest"/*.java \
  tests/ArtPipelineTest.java "$src"/{Artwork,CoverView,ArtKey,MediaRequest,BoundedBody,CacheFiles,TrackKey}.java
java -Djava.io.tmpdir="$dest" -cp "$dest/classes:$sdk" app.local.yandexmusicbld.ArtPipelineTest "$mode"
