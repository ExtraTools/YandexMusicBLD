"""Generate an offline API adapter for testOnly instrumentation only."""
from pathlib import Path
import sys
import re

out=Path(sys.argv[1])
net=Path("android/java/Net.java").read_text()
def replace_method(start,stop,body):
    global net
    a=net.index(start)
    b=net.index(stop,a)
    net=net[:net.index("{",a)+1]+"\n        "+body+"\n    }\n"+net[b:]
replace_method("    static int transport(","    static boolean likesOnline(","return Fixtures.network;")
replace_method("    static boolean likesOnline(","    static synchronized String deviceId(","return Fixtures.network!=0;")
replace_method("    static byte[] sendWithMethod(","    static JSONObject oauth(","return Fixtures.send(address,token,post,json,oauth).getBytes(StandardCharsets.UTF_8);")
replace_method("    private static HttpsURLConnection open(String link,long position,long last,boolean image)","    static Lyrics.Sheet lyrics(","return Fixtures.range(link,position,last);")
(out/"gen"/"ApiConfig.java").write_text("""
package app.local.yandexmusicbld;
final class ApiConfig {
    static final String ANDROID_CLIENT="qa",ANDROID_APP_CLIENT="qa",OAUTH_CLIENT_ID="qa",OAUTH_CLIENT_SECRET="qa",SIGN_KEY="qa";
}
""")
(out/"fixture").mkdir(exist_ok=True)
(out/"fixture"/"Net.java").write_text(net)
