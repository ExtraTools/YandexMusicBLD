package app.local.yandexmusicbld;

import java.util.regex.Pattern;

// The API deliberately has no form that accepts a message, exception text,
// thread name or arbitrary key/value pairs. Attribute values are numbers.
// Only our own frames contribute their class, method and line numbers.
final class TraceLine {
    static final Pattern TAG=Pattern.compile("[a-z_]{1,32}"), OP=Pattern.compile("[a-zA-Z]{0,28}");
    private static final Pattern FRAME=Pattern.compile("[A-Za-z0-9_$<>]{1,54}");
    static final Pattern ROW=Pattern.compile("[a-z_]{1,32}(?: [a-zA-Z]{1,28})? -?[0-9]{1,20}(?: [a-z_]{1,24}=[a-zA-Z0-9.$_<>:+,-]{1,600}){0,26}");
    private final StringBuilder data=new StringBuilder();
    TraceLine n(String key,long number){
        if(key.length()<=24&&TAG.matcher(key).matches()&&data.length()<410)
            data.append(' ').append(key).append('=').append(number);
        return this;
    }
    private static String category(Throwable t){
        if(t instanceof OutOfMemoryError)return "memory";
        if(t instanceof SecurityException)return "permission";
        if(t instanceof java.net.SocketTimeoutException)return "timeout";
        if(t instanceof java.net.UnknownHostException)return "dns";
        if(t instanceof javax.net.ssl.SSLException)return "tls";
        if(t instanceof java.net.ConnectException)return "connect";
        if(t instanceof java.net.SocketException)return "socket";
        if(t instanceof java.io.InterruptedIOException||t instanceof InterruptedException)return "interrupted";
        if(t instanceof java.io.FileNotFoundException)return "file";
        if(t instanceof java.io.EOFException)return "eof";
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
        if(t.getClass().getName().equals("app.local.yandexmusicbld.Net$Status"))return "http";
        return t instanceof Error?"error":"exception";
    }
    TraceLine error(Throwable t){
        if(t==null)return this;
        data.append(" reason=").append(category(t));
        if(t instanceof OutOfMemoryError)return this;
        String prefix="app.local.yandexmusicbld.";
        int frames=0;
        for(int cause=0;cause<3&&t!=null;cause++){
            if(cause!=0)data.append(" cause=").append(category(t));
            for(StackTraceElement f:t.getStackTrace()){
                if(frames>=5||data.length()>540)break;
                String name=f.getClassName();
                if(!name.startsWith(prefix))continue;
                name=name.substring(prefix.length());
                if(!FRAME.matcher(name).matches()||!FRAME.matcher(f.getMethodName()).matches())continue;
                data.append(" at=").append(name).append('.').append(f.getMethodName()).append(':')
                    .append(f.getLineNumber());frames++;
            }
            t=t.getCause();
        }
        return this;
    }
    String fields(){return data.toString();}
}
