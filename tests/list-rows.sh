#!/usr/bin/env bash
# Exercise the Activity's actual list methods without instantiating Android
# views. --baseline points at a checkout with the same test data, before
# the list optimization. Only the two method ranges come from that checkout.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-rows.XXXXXXXX")
trap 'rm -r -- "$dest"' EXIT
source=android/java/Main.java
mode=check
if [[ $# == 2 && $1 == --baseline ]]; then source=$2/android/java/Main.java; mode=baseline
elif [[ $# != 0 ]]; then echo "Usage: $0 [--baseline checkout]" >&2; exit 2
fi
{
  echo 'package app.local.yandexmusicbld; import java.util.*; final class Main extends Screen {'
  sed -n '/^    private boolean sortable()/,/^    String qualityLabel()/p' "$source" | sed '$d'
  sed -n '/^    String\[\] listAction()/,/^    void fps()/p' "$source" | sed '$d'
  echo '}'
  echo 'final class SearchStub extends SearchFields { SearchStub(Screen s){super(s);}'
  sed -n '/^    void trimPages()/,/^    void clearLocal()/p' android/java/SearchPanel.java | sed '$d'
  sed -n '/^    void reset(){/p' android/java/SearchPanel.java
  echo '}'
} >"$dest/Main.java"
cat >"$dest/Bundle.java" <<'JAVA'
package android.os;
import java.util.*;
public class Bundle extends HashMap<String,Object> {
    public void putInt(String k,int x){put(k,x);}
    public int getInt(String k){return (int)get(k);}
    public int getInt(String k,int d){return (int)getOrDefault(k,d);}
    public void putString(String k,String x){put(k,x);}
    public String getString(String k,String d){return (String)getOrDefault(k,d);}
    public void putBoolean(String k,boolean x){put(k,x);}
    public boolean getBoolean(String k){return (boolean)getOrDefault(k,false);}
    public void putBundle(String k,Bundle x){put(k,x);}
    public Bundle getBundle(String k){return (Bundle)get(k);}
    public void putStringArrayList(String k,ArrayList<String> x){put(k,x);}
    @SuppressWarnings("unchecked") public ArrayList<String> getStringArrayList(String k){return (ArrayList<String>)get(k);}
}
JAVA
javac --release 11 -encoding UTF-8 -d "$dest" "$dest/Main.java" "$dest/Bundle.java" \
    android/java/{ListRows,ScreenMemory}.java tests/ListRowsTest.java
java -cp "$dest" app.local.yandexmusicbld.ListRowsTest "$mode"
