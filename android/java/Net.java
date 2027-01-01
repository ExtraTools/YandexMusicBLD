package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;
import android.os.*;
import static app.local.yandexmusicbld.Core.*;

// Android owns TLS, device secrets, sockets and storage. Routing, field
// selection, queue transitions and the authorization state machine are Blood.
final class Net {
    static final ExecutorService io=Workers.pool("api",3);
    // Library synchronization, artist pages and device login may all block.
    // The requested station and its continuation have their own bounded lane.
    private static final ExecutorService stations=Workers.pool("wave",2);
    static void station(int expected,MediaRequest request,Runnable work){
        stations.execute(()->run(expected,()->request.run(work)));
    }
    static final Handler ui=new Handler(Looper.getMainLooper());
    static final String API="https://api.music.yandex.net",OAUTH="https://oauth.yandex.ru";
    static volatile int epoch;
    private static final Object sessions=new Object();
    private static final ThreadLocal<Integer> requestedEpoch=new ThreadLocal<>();
    private static String lastWaveOptions;
    private static long optionsUntil;
    static int invalidate(){
        synchronized(sessions){lastWaveOptions=null;sessions.notifyAll();return ++epoch;}
    }
    static void run(int expected,Runnable work){
        if(expected!=epoch)return;
        requestedEpoch.set(expected);
        try{work.run();}finally{requestedEpoch.remove();}
    }
    static void async(int expected,Runnable work){io.execute(()->run(expected,work));}
    static void async(int expected,MediaRequest request,Runnable work){
        async(expected,()->request.run(work));
    }
    static void guard()throws InterruptedIOException{
        MediaRequest.check();
        Integer e=requestedEpoch.get();
        if((e!=null&&e!=epoch)||on("offline"))throw new InterruptedIOException();
    }
    static int prefetchTransport(){
        android.net.ConnectivityManager cm=app.getSystemService(android.net.ConnectivityManager.class);
        if(cm==null)return PrefetchNetwork.NONE;
        android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
        if(caps==null)return PrefetchNetwork.NONE;
        return PrefetchNetwork.of(caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET),
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI),
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
    }
    // Existing download and update policies use the physical transport.
    static int transport(){return PrefetchNetwork.physical(prefetchTransport());}
    static boolean likesOnline(){
        try{
            android.net.ConnectivityManager cm=app.getSystemService(android.net.ConnectivityManager.class);
            if(cm==null)return true;
            android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                &&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }catch(SecurityException unavailable){return true;}
    }
    static synchronized String deviceId(){
        String value=get("device");
        if(value.length()==32&&value.matches("[0-9a-f]{32}"))return value;
        String id=UUID.randomUUID().toString().replace("-","");
        put("device",id);return id;
    }
    private static volatile String mobile;
    static String deviceHeader()throws Exception{
        String cached=mobile;if(cached!=null)return cached;
        // Only a per-install random identifier. Never use ANDROID_ID or hardware identity.
        String id=deviceId();
        String uuid=id.substring(0,8)+"-"+id.substring(8,12)+"-"+id.substring(12,16)+"-"+id.substring(16,20)+"-"+id.substring(20);
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.US_ASCII));
        StringBuilder text=new StringBuilder(64);
        for(byte b:digest)text.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        String os=Build.VERSION.RELEASE.replaceAll("[^0-9.]","");
        return mobile="manufacturer=; model=; uuid="+uuid+"; os=Android; os_version="+os+"; device_id="+text+"; clid=0";
    }
    static String uid(){String id=get("uid");return Store.numeric(id)?id:"";}
    static boolean signed(){return !uid().isEmpty()&&!get("access").isEmpty();}
    static final class Status extends IOException{
        final int code;
        final long retryMs;
        final String disposition,hint;
        Status(int code){this(code,null);}
        Status(int code,java.net.HttpURLConnection response){
            super("HTTP "+code);this.code=code;
            String[] policy=call("serverReply","code",code).split("\t",2);
            disposition=policy[0];
            hint=policy.length>1?policy[1]:"Сервис временно недоступен";
            retryMs=retryDelay(response);
        }
        private static long retryDelay(java.net.HttpURLConnection c){
            if(c==null)return 0;
            String raw=c.getHeaderField("Retry-After");
            if(raw==null)return 0;
            try{
                long seconds=Long.parseLong(raw.trim());
                return 1000L*Math.min(86400L,Math.max(0,seconds));
            }catch(NumberFormatException ex){
                long when=c.getHeaderFieldDate("Retry-After",0);
                return Math.max(0,Math.min(86400000L,when-System.currentTimeMillis()));
            }
        }
    }
    static String explain(Exception e){
        if(e instanceof DeviceReply.Refusal)return ((DeviceReply.Refusal)e).hint();
        if(e instanceof Status)return ((Status)e).hint;
        if(e instanceof UnknownHostException || e instanceof ConnectException)return "Нет подключения к сервису";
        if(e instanceof SocketTimeoutException)return "Сервис долго не отвечает";
        if(e instanceof javax.net.ssl.SSLException)return "Не удалось проверить защищённое соединение";
        if(e instanceof InterruptedIOException)return "Операция отменена";
        return "Не удалось получить данные. Попробуй ещё раз";
    }
    static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    static String form(String[] fields,int offset)throws Exception{
        StringBuilder f=new StringBuilder();
        for(int i=offset;i+1<fields.length;i+=2){
            if(f.length()>0)f.append('&');
            f.append(enc(fields[i])).append('=').append(enc(fields[i+1]));
        }
        return f.toString();
    }
    static URL url(String address)throws Exception{
        URL u=new URL(address);
        if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443))throw new IOException();
        return u;
    }
    static String read(InputStream is,int max)throws Exception{
        return new String(readBytes(is,max),StandardCharsets.UTF_8);
    }
    private static byte[] readBytes(InputStream is,int max)throws Exception{
        return BoundedBody.read(is,-1,max,null);
    }
    static byte[] send(String address,String token,String post,boolean json,boolean oauth)throws Exception{
        return sendWithMethod(address,token,post,json,oauth,post==null?"GET":"POST");
    }
    static byte[] sendWithMethod(String address,String token,String post,boolean json,boolean oauth,String method)throws Exception{
        if(!oauth)guard();
        URL dest=url(address);
        if(!dest.getHost().equals(oauth?"oauth.yandex.ru":"api.music.yandex.net"))throw new IOException();
        HttpsURLConnection cn=(HttpsURLConnection)dest.openConnection();
        try{
            if(!oauth)MediaRequest.watch(cn);
            cn.setInstanceFollowRedirects(false);cn.setUseCaches(false);
            cn.setConnectTimeout(12000);cn.setReadTimeout(18000);
            cn.setRequestProperty("Accept-Language","ru");
            if(!oauth&&dest.getPath().equals("/plays"))cn.setRequestProperty("X-Yandex-Music-Multi-Auth-User-Id",uid());
            if(!oauth){
                boolean mobilePlan="mobile".equals(call("headers","path",dest.getPath(),"method",method));
                cn.setRequestProperty("X-Yandex-Music-Client",mobilePlan?ApiConfig.ANDROID_APP_CLIENT:ApiConfig.ANDROID_CLIENT);
                if(mobilePlan)cn.setRequestProperty("X-Yandex-Music-Device",deviceHeader());
                if(on("lessAi")&&dest.getPath().startsWith("/rotor/"))cn.setRequestProperty("X-Yandex-Music-AI-Content-Rate","reduced");
                if(token==null||token.isEmpty())throw new Status(401);
                cn.setRequestProperty("Authorization","OAuth "+token);
            }
            if(post!=null){
                cn.setRequestMethod(method);cn.setDoOutput(true);
                cn.setRequestProperty("Content-Type",json?"application/json":"application/x-www-form-urlencoded");
                byte[] body=post.getBytes(StandardCharsets.UTF_8);cn.setFixedLengthStreamingMode(body.length);
                try(OutputStream os=cn.getOutputStream()){os.write(body);}
            }
            int rc=cn.getResponseCode();
            if(oauth&&rc==400)return readBytes(cn.getErrorStream(),262144);
            if(rc<200||rc>=300)throw new Status(rc,cn);
            long bytes=cn.getContentEncoding()==null?cn.getContentLengthLong():-1;
            return BoundedBody.read(cn.getInputStream(),bytes,oauth?262144:4*1024*1024,null);
        }finally{MediaRequest.detach(cn);cn.disconnect();}
    }
    static JSONObject oauth(String path,String... params)throws Exception{
        long begin=Journal.now();
        try{
            JSONObject response=new JSONObject(new String(send(OAUTH+path,null,form(params,0),false,true),StandardCharsets.UTF_8));
            Journal.event(response.has("error")?"auth_pending":"auth_response",Journal.elapsed(begin));
            return response;
        }catch(Exception error){Journal.error("auth_error","oauth",error,begin);throw error;}
    }
    private static String hmac(String s,boolean raw)throws Exception{
        Mac signer=Mac.getInstance("HmacSHA256");
        signer.init(new SecretKeySpec(ApiConfig.SIGN_KEY.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String result=android.util.Base64.encodeToString(signer.doFinal(s.getBytes(StandardCharsets.UTF_8)),android.util.Base64.NO_WRAP);
        return raw?result.replace("=",""):result;
    }
    static byte[] request(String token,String kind,String id,String q)throws Exception{
        String plan=call("request","kind",kind,"family",get("family"),"id",id,"q",q,"uid",uid(),"ts",System.currentTimeMillis()/1000);
        long begin=Journal.now();
        try{
            byte[] result=execute(token,plan);
            Journal.operation("api_response",kind,result.length,Journal.span(begin));
            return result;
        }catch(Exception error){
            Journal.error("request_error",kind,error,begin);throw error;
        }
    }
    private static byte[] execute(String token,String plan)throws Exception{
        String[] parts=plan.split("\t",-1);
        if(parts.length<2||!parts[1].startsWith("/"))throw new IOException();
        String address=API+parts[1];
        switch(parts[0]){
            case "PLAYS":return send(address+"?clientNow="+enc(parts[3]),token,parts[2],true,false);
            case "JSON":return send(address,token,parts[2],true,false);
            case "PUT":case "DELETE":
                if(!parts[1].startsWith("/pin/")&&!parts[1].equals("/wave/v1/shares"))throw new IOException();
                if(parts.length>3)address+="?"+form(parts,3);
                return sendWithMethod(address,token,parts[2],true,false,parts[0]);
            case "POST":return send(address,token,form(parts,2),false,false);
            case "FILE":case "LYRICS":
                address+="?"+form(parts,3)+"&sign="+enc(hmac(parts[2],parts[0].equals("FILE")));break;
            case "GET":if(parts.length>2)address+="?"+form(parts,2);break;
            default:throw new IOException();
        }
        return send(address,token,null,false,false);
    }
    static String access()throws Exception{
        if(!signed())throw new Status(401);
        String token=SessionSecrets.open("token",get("access"));if(token==null)throw new Status(401);return token;
    }
    static synchronized void refresh(String old)throws Exception{
        if(!signed()||get("refreshToken").isEmpty())throw new Status(401);
        if(!old.equals(access()))return;
        int e=epoch;
        String refresh=SessionSecrets.open("refresh",get("refreshToken"));
        if(refresh==null||e!=epoch)throw new Status(401);
        JSONObject obj=oauth("/token","grant_type","refresh_token","refresh_token",refresh,
            "client_id",ApiConfig.OAUTH_CLIENT_ID,"client_secret",ApiConfig.OAUTH_CLIENT_SECRET);
        if(!obj.has("access_token")||e!=epoch)throw new Status(401);
        String next=SessionSecrets.seal("token",obj.getString("access_token"));
        String ref=obj.has("refresh_token")?SessionSecrets.seal("refresh",obj.getString("refresh_token")):get("refreshToken");
        synchronized(sessions){if(e==epoch)prefs.edit().putString("access",next).putString("refreshToken",ref).apply();}
    }
    static String api(String kind,String id,String q)throws Exception{
        return new String(bytes(kind,id,q),StandardCharsets.UTF_8);
    }
    static byte[] bytes(String kind,String id,String q)throws Exception{
        guard();String token=access();
        try{return request(token,kind,id,q);}
        catch(Status s){if(s.code!=401)throw s;guard();Journal.event("auth_retry",401);
            refresh(token);guard();return request(access(),kind,id,q);}
    }
    // The local session has already been removed. Revoke only its device
    // grant. A delayed sign-out must not read or remove a later account.
    static void revokeAfterLogout(int expected,String sealed){
        try{
            if(expected!=epoch||signed()||sealed.isEmpty()||on("offline"))return;
            String old=SessionSecrets.open("token",sealed);
            if(old==null||old.isEmpty()||expected!=epoch||signed()||on("offline"))return;
            JSONObject result=oauth("/revoke_token","access_token",old,"client_id",
                ApiConfig.OAUTH_CLIENT_ID,"client_secret",ApiConfig.OAUTH_CLIENT_SECRET);
            if(!"ok".equals(result.optString("status")))throw new IOException();
            Journal.event("grant_revoked",1);
        }catch(Exception e){
            Journal.event("revoke_error",e instanceof Status?((Status)e).code:-1);
            ui.post(()->{if(expected==epoch&&!signed()&&listener!=null)
                android.widget.Toast.makeText(app,"На устройстве выход выполнен. Яндекс не подтвердил отзыв доступа",android.widget.Toast.LENGTH_LONG).show();});
        }finally{
            try{SessionSecrets.forgetAfterLogout(expected);}
            catch(Exception unavailable){Journal.event("keystore_error",1);}
        }
    }
    static void event(String plan)throws Exception{
        guard();String token=access();
        try{execute(token,plan);}catch(Status s){
            if(s.code!=401)throw s;
            guard();refresh(token);guard();execute(access(),plan);
        }
    }
    static String decode(String kind,byte[] raw)throws IOException{
        String parsed=new String(Core.catalog(kind.getBytes(StandardCharsets.US_ASCII),raw),StandardCharsets.UTF_8);
        if(parsed.equals("!malformed"))throw new IOException();
        return parsed;
    }
    interface Login {
        void code(String code,long deadline);
        void complete(String failure);
    }
    static void login(Login callback){
        int e=invalidate();
        io.execute(()->{
            try{

                JSONObject data=oauth("/device/code","client_id",ApiConfig.OAUTH_CLIENT_ID,"device_id",deviceId(),
                    "device_name","YandexMusicBLD (Android)","scope","music:content music:read music:write");
                String code=data.getString("user_code"),device=data.getString("device_code");
                int interval=Math.max(2,Math.min(60,data.optInt("interval",5)));
                long start=SystemClock.elapsedRealtime(),ttl=Math.min(3600,data.optInt("expires_in",300));
                if(!code.matches("[A-Za-z0-9_-]{1,64}")||device.isEmpty()||device.length()>4096)throw new IOException();
                long deadline=start+ttl*1000L;
                if(ttl>0)ui.post(()->{if(e==epoch)callback.code(code,deadline);});
                while(e==epoch){
                    long nextPoll=Math.min(deadline,SystemClock.elapsedRealtime()+interval*1000L);
                    // A dismissed login should release its API worker promptly even
                    // during OAuth slow_down. Never send a poll after expiration.
                    synchronized(sessions){
                        while(e==epoch){
                            long left=nextPoll-SystemClock.elapsedRealtime();
                            if(left<=0)break;
                            sessions.wait(left);
                        }
                    }
                    if(e!=epoch)return;
                    if(SystemClock.elapsedRealtime()>=deadline){
                        ui.post(()->{if(e==epoch)callback.complete("Срок действия кода истёк");});return;
                    }
                    JSONObject reply=new JSONObject();
                    String status;
                    try{
                        reply=oauth("/token","grant_type","device_code","code",device,"client_id",ApiConfig.OAUTH_CLIENT_ID,"client_secret",ApiConfig.OAUTH_CLIENT_SECRET);
                        status=reply.has("access_token")?"ok":reply.optString("error","expired");
                    }catch(IOException ex){status="retry";}
                    String next=call("auth","status",status,"lifetime",ttl,"elapsed",(SystemClock.elapsedRealtime()-start)/1000,"interval",interval);
                    if(e!=epoch)return;
                    if(next.equals("account")){
                        String token=reply.getString("access_token");
                        ui.post(()->{if(e==epoch)callback.code("",0);});
                        if(on("offline"))throw new InterruptedIOException();
                        String[] who=decode("account",request(token,"account","","")).split("\t",-1);
                        if((who.length!=2&&who.length!=4)||!Store.numeric(who[0]))throw new IOException();
                        if(e!=epoch)return;
                        UserLibrary.Snapshot loaded=new UserLibrary.Snapshot(who[0]);
                        if(e!=epoch)return;
                        String secret=SessionSecrets.seal("token",token);
                        String ref=reply.has("refresh_token")?SessionSecrets.seal("refresh",reply.getString("refresh_token")):"";
                        ui.post(()->{
                            if(e!=epoch)return;
                            prefs.edit().putString("uid",who[0]).putString("login",who[1])
                                .putString("profileName",who.length==4?who[2]:"")
                                .putString("profileIcon",who.length==4&&who[3].matches("[0-9a-zA-Z_/-]{1,140}")?who[3]:"")
                                .putString("access",secret).putString("refreshToken",ref).apply();
                            UserLibrary.signedIn(loaded);callback.complete("");
                        });return;
                    }
                    if(next.equals("denied")||next.equals("expired")){
                        ui.post(()->{if(e==epoch)callback.complete(next.equals("denied")?"Вход отклонён":"Срок действия кода истёк");});return;
                    }
                    interval=Integer.parseInt(next);
                }
            }catch(Exception ex){ui.post(()->{if(e==epoch)callback.complete(explain(ex));});}
        });
    }
    static final class Stream{
        final String url,label,rate,tier;
        Stream(String url,String label,String rate){this(url,label,rate,"");}
        Stream(String url,String label,String rate,String tier){
            this.url=url;this.label=label;this.rate=rate;this.tier=tier;
        }
    }
    static Stream source(Track t)throws Exception{
        return source(t,get("quality"));
    }
    static Stream source(Track t,String pref)throws Exception{
        return source(t,pref,false);
    }
    static boolean accepts(String pref,String codec,String rate){
        return "yes".equals(call("saveAllowed","quality",pref,"codec",codec,"rate",rate));
    }
    static Stream source(Track t,String pref,boolean saving)throws Exception{
        String order=call(saving?"saveFormats":"quality","quality",pref,"eco",get("eco"));
        Exception last=new IOException();
        for(String q:order.split(",")){
            try{
                byte[] raw=bytes("stream",t.id,q);
                String[] r;
                try{r=decode("stream",raw).split("\t",-1);}
                catch(IOException missing){last=missing;continue;}
                if(r.length!=3||saving&&!accepts(pref,r[0],r[1]))continue;
                if(q.equals("lossless")&&!r[0].equals("flac")&&!r[0].equals("flac-mp4"))continue;
                String name=r[0].replace("-mp4","").toUpperCase(Locale.ROOT);
                if(!r[1].equals("0")&&!name.equals("FLAC"))name+=" · "+r[1]+" кбит/с";
                return new Stream(url(r[2]).toString(),name,r[1],q.replace("save-",""));
            }catch(Status s){if(!"format".equals(s.disposition))throw s;last=s;}
        }
        throw last;
    }
    static Track readTrack(String[] parts,String batch){
        String thumb=parts[3].replace("%%","400x400");
        if(thumb.startsWith("//"))thumb="https:"+thumb;
        else if(!thumb.isEmpty()&&!thumb.startsWith("https://"))thumb="https://"+thumb;
        int ms;try{ms=Integer.parseInt(parts[4]);}catch(Exception ex){ms=0;}
        return new Track(parts[0],parts[1],parts[2],"ym:"+parts[0],thumb,"",ms,parts[6],parts[7],parts.length>=9?parts[8]:"",batch,-1,parts[5].equals("E")?1:0,parts.length==10?parts[9]:"");
    }
    static final class Batch{
        int pages;
        String session="",batch="";
        RecordCard record;
        String sections="";
        final ArrayList<Track> tracks=new ArrayList<>();
    }
    static Batch continueWave(String session,String history,String station)throws Exception{
        if(!session.isEmpty()){
            try{
                Batch more=batch("more",session,history);
                if(!more.tracks.isEmpty()||!"restart".equals(call("waveFallback","empty",1)))return more;
            }catch(Status s){
                if(!"restart".equals(call("waveFallback","code",s.code)))throw s;
            }
        }
        return batch("wave",station,"");
    }
    // Repeated "new wave" taps do not need a second round-trip for the
    // account's default filters. Never cache tracks or sessions here.
    private static String stationOptions()throws Exception{
        if(prefs.contains("waveOptions"))return get("waveOptions");
        int owner=epoch;
        guard();
        synchronized(sessions){
            if(owner==epoch&&lastWaveOptions!=null&&SystemClock.elapsedRealtime()<optionsUntil)
                return lastWaveOptions;
        }
        String defaults;
        try{defaults=decode("stationLast",bytes("stationLast","",""));}
        catch(Status s){
            if(!"restart".equals(call("waveFallback","code",s.code)))throw s;
            return "";
        }
        guard();
        synchronized(sessions){
            if(owner==epoch){lastWaveOptions=defaults;optionsUntil=SystemClock.elapsedRealtime()+60000;}
        }
        return defaults;
    }
    static Batch batch(String type,String id,String q)throws Exception{
        if(type.equals("artist")){
            Batch all=new Batch();Set<String> seen=new HashSet<>();
            for(int page=0;page<20;page++){
                Batch block=batch("artistPage",id,String.valueOf(page));
                int total=all.tracks.size();
                for(Track t:block.tracks)if(seen.add(t.id))all.tracks.add(t);
                if(block.tracks.size()<100||all.tracks.size()==total)break;
            }
            return all;
        }
        if(type.equals("wave")&&id.isEmpty()&&q.isEmpty()){
            q=stationOptions();
        }
        byte[] raw=bytes(type,id,q);
        Batch b=new Batch();
        String decoded=decode(type.equals("more")?"wave":type,raw);
        if(type.equals("search")||type.equals("tracksPage")){
            if(type.equals("tracksPage")&&id.equals("0"))b.sections=decode("searchSections",raw);
            String count=decode("searchInfo",raw);
            if(!count.isEmpty())b.pages=Integer.parseInt(count);
        }
        LinkedHashMap<String,Track> models=new LinkedHashMap<>();
        boolean ordered=type.equals("sharedList")||type.equals("playlist")||type.equals("uuidList");
        ArrayList<String> order=new ArrayList<>();
        boolean family=on("family")&&(type.equals("wave")||type.equals("more"));
        for(String line:decoded.split("\n")){
            String[] parts=line.split("\t",-1);
            if((parts.length==8||parts.length==10||parts.length==11)&&parts[0].equals("@record")){b.record=new RecordCard(parts);continue;}
            if(parts.length==2&&parts[0].equals("@batch")){b.batch=parts[1];continue;}
            if(parts.length==2&&parts[0].equals("@session")){b.session=parts[1];continue;}
            if(parts.length==2&&parts[0].equals("@id")){if(!models.containsKey(parts[1]))models.put(parts[1],null);if(ordered)order.add(parts[1]);continue;}
            if(parts.length<8||parts.length>10)continue;
            Track t=readTrack(parts,b.batch);
            if(family&&t.explicit)continue;
            if(ordered){order.add(t.id);models.put(t.id,t);}
            else if(type.equals("history")||type.equals("familiar"))models.put(t.id,t);else b.tracks.add(t);
        }
        if(!models.isEmpty()){
            ArrayList<String> missing=new ArrayList<>();
            for(String key:models.keySet())if(models.get(key)==null)missing.add(key);
            for(int i=0;i<missing.size();i+=100){
                String ids=String.join(",",missing.subList(i,Math.min(missing.size(),i+100)));
                for(Track t:batch("tracks",ids,"").tracks)if(models.containsKey(t.id))models.put(t.id,t);
            }
            for(String key:ordered?order:models.keySet()){
                Track t=models.get(key);if(t!=null)b.tracks.add(t);
            }
        }
        return b;
    }
    static HttpsURLConnection publicData(String link)throws Exception{return range(link,-1);}
    static HttpsURLConnection range(String link,long position)throws Exception{
        return range(link,position,-1);
    }
    static HttpsURLConnection imageData(String link)throws Exception{
        return open(link,-1,-1,true,false);
    }
    static HttpsURLConnection range(String link,long position,long last)throws Exception{
        if(last>=0&&(position<0||last<position||last-position>=RangeFile.PREFIX))throw new IOException("header range");
        return open(link,position,last,false,false);
    }
    // Audio previews have a separate, fixed budget. A resumed transfer may
    // only request the remaining suffix, never a new window at that offset.
    static HttpsURLConnection prefix(String link,long position,int limit)throws Exception{
        if((limit!=RangeFile.BLOCK&&limit!=2*RangeFile.BLOCK)||position<0||position>=limit)
            throw new IOException("audio prefix");
        return open(link,position,limit-1L,false,true);
    }
    private static HttpsURLConnection open(String link,long position,long last,boolean image,boolean preview)throws Exception{
        URL u=url(link);
        for(int i=0;i<4;i++){
            HttpsURLConnection c=(HttpsURLConnection)u.openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(25000);
            if(preview){c.setConnectTimeout(6500);c.setReadTimeout(8000);}
            else if(last>=0){c.setConnectTimeout(3500);c.setReadTimeout(3500);}
            else if(image){c.setConnectTimeout(4500);c.setReadTimeout(6500);}
            if(position>=0){
                c.setRequestProperty("Range","bytes="+position+"-"+(last>=0?Long.toString(last):""));
                c.setRequestProperty("Accept-Encoding","identity");
            }
            boolean keep=false;
            try{
                MediaRequest.watch(c);
                int status=c.getResponseCode();
                if(status==200||(status==206&&position>=0)){keep=true;return c;}
                String next=c.getHeaderField("Location");
                if(status<300||status>=400||next==null)throw new Status(status,c);
                u=url(new URL(u,next).toString());
            }finally{MediaRequest.detach(c);if(!keep)MediaRequest.release(c);}
        }
        throw new IOException();
    }
    static Lyrics.Sheet lyrics(Track t)throws Exception{
        if(!on("plainLyrics"))try{
            Lyrics.Sheet synced=Lyrics.Sheet.parse(lyricsFile(t,"LRC"));
            if(synced.synced())return synced;
        }catch(Status s){if(!"format".equals(s.disposition)&&s.code!=400&&s.code!=410)throw s;}
         catch(IOException|JSONException missing){/* Text-only tracks may not offer LRC. */}
        return Lyrics.Sheet.parse(lyricsFile(t,"TEXT"));
    }
    static String lyricsFile(Track t,String format)throws Exception{
        JSONObject obj=new JSONObject(api("lyrics",t.id,format));
        String url=obj.getJSONObject("result").getString("downloadUrl");
        HttpsURLConnection c=publicData(url);
        try{return read(c.getInputStream(),1024*1024);}finally{c.disconnect();}
    }
}
