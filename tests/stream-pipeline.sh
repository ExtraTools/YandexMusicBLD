#!/usr/bin/env bash
# HTTP responses stay in memory. Run without Android, a server or credentials.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-stream.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
src=android/java
mode=current
if [[ $# == 2 && $1 == --baseline ]]; then src=$2/android/java; mode=baseline
elif [[ $# != 0 ]]; then echo "Usage: $0 [--baseline checkout]" >&2; exit 2
fi
cat > "$dest/MediaDataSource.java" <<'JAVA'
package android.media;
import java.io.*;
public abstract class MediaDataSource implements Closeable {
    public abstract int readAt(long at,byte[] buf,int off,int size)throws IOException;
    public abstract long getSize()throws IOException;
}
JAVA
cat > "$dest/SystemClock.java" <<'JAVA'
package android.os;
public final class SystemClock {public static long now;public static long elapsedRealtime(){return now;}}
JAVA
javac --release 11 -encoding UTF-8 -d "$dest" "$dest"/*.java tests/StreamPipelineTest.java \
    android/java/{PrefetchNetwork,StreamCoverage,FlacMp4}.java "$src"/{AudioLead,StreamCache,RangeFile,AudioHeader,DownloadFile,MediaRequest,Workers,CacheFiles,TrackKey}.java
java -Djava.io.tmpdir="$dest" -cp "$dest" app.local.yandexmusicbld.StreamPipelineTest "$mode"
if [[ $mode == current ]]; then
    javac --release 11 -encoding UTF-8 -cp "$dest" -d "$dest" tests/DownloadedStreamTest.java tests/StreamCoverageTest.java tests/StreamQualityTest.java
    java -cp "$dest" app.local.yandexmusicbld.StreamCoverageTest
    java -Djava.io.tmpdir="$dest" -cp "$dest" app.local.yandexmusicbld.DownloadedStreamTest
    java -Djava.io.tmpdir="$dest" -cp "$dest" app.local.yandexmusicbld.StreamQualityTest
fi
