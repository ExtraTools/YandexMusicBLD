package app.local.yandexmusicbld;

import java.util.regex.Pattern;

// The API deliberately has no form that accepts a message, exception text,
// thread name or arbitrary key/value pairs. Attribute values are numbers.
// Only classes, method names and line numbers from the app and OS are allowed.
final class TraceLine {
    // Validate small ASCII tokens in place. A single playback event can
    // carry a dozen numeric fields on the service looper.
    private static boolean label(String text,boolean key){
        int n=text.length();
        if(n==0||n>(key?24:32))return false;
        for(int i=0;i<n;i++){
            char c=text.charAt(i);
            if(c=='_'||c>='a'&&c<='z'||key&&i>0&&c>='0'&&c<='9')continue;
            return false;
        }
        return true;
    }
    static boolean tag(String text){return label(text,false);}
    static boolean verb(String text){
        if(text.length()>28)return false;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(!(c>='a'&&c<='z'||c>='A'&&c<='Z'))return false;
        }
        return true;
    }
    static boolean transport(String verb){
        switch(verb){
            case "select":case "next":case "prev":case "dislike":case "auto":
            case "resume":case "gain":case "retry":case "restart":
            case "toggle":case "start":case "end":case "stop":case "pause":return true;
            default:return false;
        }
    }
    private static final String NAME="[A-Za-z0-9_$<>]{1,54}";
    private static final Pattern FRAME=Pattern.compile(NAME);
    // Historical files pass through the same filter as current records.
    // Unknown text fields (even plain ASCII) never enter a card or report.
    static final String VERSION="[0-9]{1,4}(?:[.][0-9]{1,4}){2}(?:cbt[1-9][0-9]?(?:p[1-9][0-9]?)?|[Ff][Ii][Xx](?:[1-9][0-9]{0,2})?|(?:[.][0-9]{1,4})?(?:[A-Za-z](?:[1-9][0-9]{0,2})?)?)";
    private static final String ATTRIBUTE="[a-z_][a-z_0-9]{0,23}=-?[0-9]{1,20}"+
        "|(?:reason|cause|screen)=[a-zA-Z]{1,28}|type="+NAME+
        "|(?:at|os)="+NAME+"[.]"+NAME+":-?[0-9]{1,11}"+
        "|version="+VERSION+
        "|(?:utc|msk)=[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]{1,9})?(?:Z|[+-][0-9]{2}:[0-9]{2})";
    static final Pattern ROW=Pattern.compile("[a-z_]{1,32}(?: [a-zA-Z]{1,28})? -?[0-9]{1,20}(?: (?:"+ATTRIBUTE+")){0,26}");
    private final StringBuilder data=new StringBuilder();
    TraceLine n(String key,long number){
        if(data.length()<410&&label(key,true))
            data.append(' ').append(key).append('=').append(number);
        return this;
    }
    private static String category(Throwable t){
        if(t instanceof OutOfMemoryError)return "memory";
        if(t instanceof SecurityException)return "permission";
        if(t instanceof ClassCastException)return "cast";
        if(t instanceof StackOverflowError)return "overflow";
        if(t.getClass().getName().equals("android.app.ForegroundServiceStartNotAllowedException"))return "background";
        if(t instanceof java.net.SocketTimeoutException)return "timeout";
        if(t instanceof java.net.UnknownHostException)return "dns";
        if(t instanceof javax.net.ssl.SSLException)return "tls";
        if(t instanceof java.net.ConnectException)return "connect";
        if(t instanceof java.net.SocketException)return "socket";
        if(t instanceof java.io.InterruptedIOException||t instanceof InterruptedException)return "interrupted";
        if(t instanceof java.io.FileNotFoundException)return "file";
        if(t instanceof java.io.EOFException)return "eof";
        if(t.getClass().getName().equals("app.local.yandexmusicbld.Net$Status"))return "http";
        if(t instanceof java.io.IOException)return "io";
        if(t instanceof java.security.GeneralSecurityException)return "keystore";
        if(t instanceof IllegalStateException)return "state";
        if(t instanceof NumberFormatException)return "number";
        if(t instanceof IllegalArgumentException)return "argument";
        if(t instanceof NullPointerException)return "null";
        if(t instanceof IndexOutOfBoundsException)return "bounds";
        if(t instanceof LinkageError)return "linkage";
        if(t instanceof java.util.concurrent.TimeoutException)return "timeout";
        if(t instanceof java.util.concurrent.CancellationException)return "cancelled";
        if(t.getClass().getName().equals("org.json.JSONException"))return "json";
        return t instanceof Error?"error":"exception";
    }
    private static final String APP="app.local.yandexmusicbld.";
    private static boolean system(String name){
        return name.startsWith("android.")||name.startsWith("java.")||name.startsWith("javax.")||
            name.startsWith("dalvik.")||name.startsWith("com.android.")||name.startsWith("libcore.")||
            name.startsWith("org.json.");
    }
    private static String simple(String name){return name.substring(name.lastIndexOf('.')+1);}
    // Preserve the Android failure site even when an app frame is far down
    // the stack. Budget the cause chain before the less important frames.
    TraceLine error(Throwable t){
        if(t==null)return this;
        int remaining=12;
        for(int cause=0;cause<3&&t!=null&&remaining>0;cause++){
            String name=t.getClass().getName();
            data.append(cause==0?" reason=":" cause=").append(category(t));
            remaining--;
            if((name.startsWith(APP)||system(name))&&FRAME.matcher(simple(name)).matches()){
                data.append(" type=").append(simple(name));remaining--;
            }
            if(t instanceof OutOfMemoryError||t instanceof StackOverflowError)break;
            Throwable next=t.getCause();
            int own=0,platform=0;
            // A wrapper gets at most four fields (reason, type, OS, app).
            // Even two nested wrappers leave four slots for the root cause.
            boolean wrapper=next!=null&&next!=t&&cause<2;
            int maxOwn=wrapper?1:5,maxPlatform=wrapper?1:3;
            int ceiling=wrapper?360:700;
            for(StackTraceElement f:t.getStackTrace()){
                if(remaining<=0||data.length()>=ceiling||(own>=maxOwn&&platform>=maxPlatform))break;
                String cls=f.getClassName();
                boolean local=cls.startsWith(APP);
                if(local?own>=maxOwn:!system(cls)||platform>=maxPlatform)continue;
                cls=local?cls.substring(APP.length()):simple(cls);
                String method=f.getMethodName();
                if(!FRAME.matcher(cls).matches()||!FRAME.matcher(method).matches())continue;
                int upper=data.length()+cls.length()+method.length()+17;
                if(upper>ceiling)continue;
                // A long platform stack must not consume the last app slot.
                if(!local&&own==0&&(remaining==1||upper>575))continue;
                data.append(local?" at=":" os=").append(cls).append('.').append(method).append(':').append(f.getLineNumber());
                if(local)own++;else platform++;
                remaining--;
            }
            if(next==t)break;
            t=next;
        }
        return this;
    }
    String fields(){return data.toString();}
}
