package app.local.yandexmusicbld;

import java.net.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import java.security.cert.Certificate;
import org.json.*;
import static app.local.yandexmusicbld.Core.*;

// No Internet permission and no real API constants are present in this build.
// Every unsupported operation fails locally, including unrecognised mutations.
final class Fixtures {
    static volatile int network,streamError,waveError;
    static final java.util.concurrent.atomic.AtomicInteger blockedRequests=new java.util.concurrent.atomic.AtomicInteger();
    static volatile boolean retryBlock,holdLogin,likesError;
    static volatile String customLikes="";
    private static volatile byte[] media;
    static final java.util.concurrent.atomic.AtomicInteger artReads=new java.util.concurrent.atomic.AtomicInteger();
    static final String user="1010101030";
    static final List<String> events=Collections.synchronizedList(new ArrayList<>());
    private static JSONObject track(int id)throws Exception{
        String[] names={"","Зеркала","Море волн","Ночной маршрут","Огни города","Линии света","Утро"};
        String[] artists={"","Полюс","Контуры","СТЕРЕО","Дом на воде","Север","Сад"};
        return new JSONObject().put("id",id).put("title",names[id]).put("durationMs",45000)
            .put("artists",new JSONArray().put(new JSONObject().put("name",artists[id]).put("id",100+id)))
            .put("albums",new JSONArray().put(new JSONObject().put("id",200+id)))
            .put("contentWarning",id==3?"explicit":"").put("available",true);
    }
    private static JSONArray tracks()throws Exception{
        JSONArray all=new JSONArray();
        for(int i=1;i<=6;i++)all.put(track(i));return all;
    }
    static String send(String address,String token,String post,boolean json,boolean oauth)throws Exception{
        URL dest=Net.url(address);
        String path=dest.getPath();
        if(oauth){
            if(path.equals("/revoke_token")&&post.contains("access_token=local-qa-session")){
                events.add("revoked-local-grant");return "{\"status\":\"ok\"}";
            }
            if(path.equals("/device/code"))return "{\"device_code\":\"off-grid\",\"user_code\":\"LOCAL-QA\",\"expires_in\":600,\"interval\":2}";
            if(holdLogin&&path.equals("/token"))return "{\"error\":\"authorization_pending\"}";
            if(path.equals("/token")&&post.contains("off-grid"))return "{\"access_token\":\"local-qa-session\",\"refresh_token\":\"local-qa-refresh\"}";
            throw new IOException("unexpected test auth call");
        }
        Net.guard();
        if(!"local-qa-session".equals(token))throw new Net.Status(401);
        events.add(path);
        String base="/users/"+user;
        JSONObject obj=new JSONObject();
        if(path.equals("/account/status"))obj.put("account",new JSONObject().put("uid",user).put("login","atlas").put("displayName","Александр"));
        else if(path.equals("/account/settings")){
            if(post==null)obj.put("aiContentReductionEnabled",true);
            else if(post.equals("aiContentReductionEnabled=false"))events.add("reduction-off");
            else throw new Net.Status(503);
        }else if(path.equals(base+"/likes/tracks")){
            if(likesError)throw new Net.Status(503);
            if(!customLikes.isEmpty())return customLikes;
            JSONArray liked=new JSONArray();
            for(int i:new int[]{4,1,6,3,5,2})liked.put(new JSONObject().put("id",i));
            obj.put("library",new JSONObject().put("tracks",liked));
        }else if(path.equals("/albums/202/trailer")){
            obj.put("trailer",new JSONObject().put("title","Медленные волны")
                .put("tracks",new JSONArray().put(track(6)).put(track(4))));
        }else if(path.equals("/tracks/2/similar")){
            obj.put("similarTracks",new JSONArray().put(track(6)).put(track(5)).put(track(1)).put(track(4)));
        }else if(path.equals("/tracks")){
            if(post==null||!post.startsWith("track-ids="))throw new IOException("expected ids");
            if(post.equals("track-ids=2")){
                JSONObject album=new JSONObject().put("id",202).put("title","Медленные волны");
                JSONObject item=track(2).put("albums",new JSONArray().put(album));
                return new JSONObject().put("result",new JSONArray().put(item)).toString();
            }
            return new JSONObject().put("result",tracks()).toString();
        }else if(path.equals("/search/suggestions/q2v")){
            obj.put("items",new JSONArray().put(new JSONObject().put("query","Море волн")));
        }else if(path.equals("/search/suggest")){
            obj.put("suggestions",new JSONArray().put("Зеркала"));
        }else if(path.equals("/search")){
            boolean second=dest.getQuery()!=null&&dest.getQuery().contains("page=1");
            JSONArray response=new JSONArray().put(track(second?3:1)).put(track(second?4:2));
            obj.put("tracks",new JSONObject().put("results",response).put("perPage",2).put("total",4));
            if(!second&&dest.getQuery()!=null&&dest.getQuery().contains("type=all")){
                obj.put("artists",new JSONObject().put("results",new JSONArray().put(new JSONObject().put("id",105).put("name","Север"))));
                obj.put("albums",new JSONObject().put("results",new JSONArray().put(new JSONObject().put("id",205).put("title","Чистый свет"))));
                obj.put("playlists",new JSONObject().put("results",new JSONArray().put(new JSONObject().put("owner",new JSONObject().put("uid",101)).put("kind",43).put("title","Тишина"))));
                obj.put("podcast_episodes",new JSONObject().put("results",new JSONArray().put(track(6))));
            }
        }else if(path.equals("/wheel/new")){
            JSONArray result=new JSONArray();int i=0;
            for(String label:new String[]{"В дорогу","Бодрое утро","Снова в эфире","Моя музыка"}){
                result.put(new JSONObject().put("data",new JSONObject().put("wave",new JSONObject()
                    .put("name",label).put("seeds",new JSONArray().put("activity:trial"+(++i))))));
            }
            obj.put("items",result);
        }else if(path.equals("/landing/skeleton/main")||path.equals("/landing/skeleton/Search")){
            JSONArray groups=new JSONArray();
            for(String label:new String[]{"Сейчас слушают","Для тебя","Дальше по волне"}){
                groups.put(new JSONObject().put("type","GRID").put("data",new JSONObject().put("title",label)
                    .put("source",new JSONObject().put("uri","/landing-blocks/fixture-"+groups.length()))));
            }
            groups.put(new JSONObject().put("type","OTHER").put("data",new JSONObject().put("title","Чужой URL")
                .put("source",new JSONObject().put("uri","https://example.invalid/path"))));
            JSONArray sections=new JSONArray().put(new JSONObject().put("title","Музыка").put("blocks",groups))
                .put(new JSONObject().put("title","Тренды").put("blocks",groups));
            obj.put("blocks",new JSONArray().put(new JSONObject().put("type","TABS").put("data",new JSONObject().put("tabs",sections))));
        }else if(path.startsWith("/landing-blocks/fixture-")){
            if(path.endsWith("1")&&!retryBlock)throw new Net.Status(503);
            JSONArray cards=new JSONArray();
            for(int i=1;i<=5;i++)cards.put(new JSONObject().put("type","track_item").put("data",new JSONObject().put("track",track(i))));
            obj.put("items",cards);
        }else if(path.equals("/concerts/feed")){
            JSONArray cards=new JSONArray();
            for(int i=1;i<=5;i++)cards.put(new JSONObject().put("id",10+i).put("concertTitle",track(i).getString("title")).put("city","Казань").put("datetime","2027-01-02T18:35:00+03:00"));
            obj.put("concerts",cards);
        }else if(path.equals("/landing/block/chart")){
            obj.put("chart",new JSONObject().put("tracks",new JSONArray().put(new JSONObject().put("track",track(5))).put(new JSONObject().put("track",track(2)))));
        }else if(path.equals("/artists/105/tracks")){
            obj.put("tracks",new JSONArray().put(track(5)).put(track(2)).put(track(4)));
        }else if(path.equals("/artists/105/info")){
            obj.put("artist",new JSONObject().put("id",105).put("name","Север"))
               .put("stats",new JSONObject().put("lastMonthListeners",1276048));
        }else if(path.equals("/artists/105/blocks/artist-release")){
            obj.put("release",new JSONObject().put("album",new JSONObject().put("title","Чистый свет")
                .put("type","single").put("id",205)).put("releaseDate","2026-04-04"));
        }else if(path.equals("/artists/105/blocks/artist-albums")){
            JSONArray albums=new JSONArray();
            for(String title:new String[]{"С полюса","Дорога домой","Огни города"})albums.put(
                new JSONObject().put("type","album_item").put("data",new JSONObject().put("album",
                    new JSONObject().put("title",title).put("id",205+albums.length()).put("artists",
                        new JSONArray().put(new JSONObject().put("name","Север"))))));
            obj.put("items",albums);
        }else if(path.equals("/artists/105/direct-albums")){
            obj.put("albums",new JSONArray().put(new JSONObject().put("id",205).put("title","Чистый свет")));
        }else if(path.equals("/albums/205/with-tracks")){
            obj.put("title","Чистый свет").put("year",2026).put("type","single")
               .put("artists",new JSONArray().put(new JSONObject().put("name","Север").put("id",105)))
               .put("description","Две композиции в одном издании.")
               .put("volumes",new JSONArray().put(new JSONArray().put(track(1)).put(track(5))));
        }else if(path.equals("/rotor/wave/last")){
            obj.put("seeds",new JSONArray().put("user:onyourwave"));
        }else if(path.equals("/rotor/session/new")||path.equals("/rotor/session/test-session/tracks")){
            JSONObject body=new JSONObject(post);
            if(body.has("queue")&&waveError!=0)throw new Net.Status(waveError);
            if(!body.has("queue")&&!body.getJSONArray("seeds").getString(0).equals("user:onyourwave"))throw new IOException();
            JSONArray rows=new JSONArray();
            for(int i:new int[]{3,2,6,4})rows.put(new JSONObject().put("track",track(i)));
            obj.put("sequence",rows).put("radioSessionId","test-session").put("batchId","test-batch");
        }else if(path.equals("/get-file-info")){
            if(streamError!=0){blockedRequests.incrementAndGet();throw new Net.Status(streamError);}
            if(!dest.getQuery().contains("sign="))throw new IOException();
            if(dest.getQuery().contains("trackId=44088&")){
                String query=dest.getQuery();
                if(!query.contains("codecs=mp3&"))throw new IOException("codec mismatch");
                boolean lower=query.contains("quality=lq&");
                obj.put("downloadInfo",new JSONObject().put("codec","mp3").put("bitrate",lower?128000:320000)
                    .put("url","https://audio.invalid/test.mp3"));
            }else obj.put("downloadInfo",new JSONObject().put("codec","flac").put("url","https://audio.invalid/test.flac"));
        }else if(path.equals("/rotor/session/test-session/feedback/")){
            events.add(new JSONObject(post).getJSONObject("event").getString("type"));
        }else if(path.equals("/plays")){
            events.add(new JSONObject(post).getJSONArray("plays").getJSONObject(0).getString("changeReason"));
        }else if(path.equals(base+"/playlists/99")){
            obj.put("revision",7).put("trackCount",3).put("kind",99).put("title","В дороге")
                .put("tracks",new JSONArray().put(new JSONObject().put("id",2)).put(new JSONObject().put("track",track(5))).put(new JSONObject().put("id",1)));
        }else if(path.startsWith("/tracks/")&&path.endsWith("/lyrics")){
            obj.put("downloadUrl","https://audio.invalid/text.lrc");
        }else if(path.equals(base+"/likes/tracks/add-multiple")||path.equals(base+"/likes/tracks/remove")){
            if(post==null||!post.startsWith("track-ids="))throw new IOException("likes plan");
        }else throw new Net.Status(404);
        return new JSONObject().put("result",obj).toString();
    }
    static synchronized HttpsURLConnection range(String link,long at)throws Exception{
        URL url=Net.url(link);
        if(url.getHost().equals("art.invalid")){
            artReads.incrementAndGet();
            android.graphics.Bitmap picture=android.graphics.Bitmap.createBitmap(480,480,android.graphics.Bitmap.Config.ARGB_8888);
            picture.eraseColor(0xff12ad78);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            picture.compress(android.graphics.Bitmap.CompressFormat.PNG,90,data);picture.recycle();
            return new Data(url,data.toByteArray(),at);
        }
        if(!url.getHost().equals("audio.invalid"))throw new Net.Status(404);
        if(link.endsWith("/refuse"))throw new Net.Status(451);
        if(link.endsWith("/range-unsupported"))throw new Net.Status(416);
        if(link.endsWith("/limited")&&at>0)throw new Net.Status(429);
        if(link.endsWith(".lrc"))return new Data(url,"[00:00.01]Глава 1\n[00:14.00]Глава 2".getBytes(StandardCharsets.UTF_8),at);
        if(media==null){
            try(InputStream is=app.getAssets().open("test.flac");ByteArrayOutputStream buf=new ByteArrayOutputStream()){
                int n;byte[] b=new byte[32768];while((n=is.read(b))!=-1)buf.write(b,0,n);media=buf.toByteArray();
            }
        }
        return new Data(url,media,at);
    }
    static final class Data extends HttpsURLConnection {
        final byte[] body;final int at;final boolean range;
        Data(URL url,byte[] content,long pos){super(url);body=content;at=(int)Math.max(0,pos);range=pos>=0;}
        public InputStream getInputStream(){return new ByteArrayInputStream(body,at,body.length-at);}
        public int getResponseCode(){return range?206:200;}
        public String getContentType(){return "audio/flac";}
        public long getContentLengthLong(){return body.length-at;}
        public String getHeaderField(String name){
            if("Content-Range".equals(name))return "bytes "+at+"-"+(body.length-1)+"/"+body.length;
            return "ETag".equals(name)?"qa":null;
        }
        public void disconnect(){}
        public void connect(){}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "test-only";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
    }
}
