package app.local.yandexmusicbld;

import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import java.security.cert.Certificate;
import org.json.*;
import static app.local.yandexmusicbld.Core.*;

// No Internet permission and no real API constants are present in this build.
// Every unsupported operation fails locally, including unrecognised mutations.
final class Fixtures {
    static volatile int network=2,streamError,waveError,limitedReads;
    static volatile boolean artistImage;
    static volatile java.util.concurrent.CountDownLatch stationGate,albumGate,continuationGate;
    static final java.util.concurrent.atomic.AtomicInteger albumReads=new java.util.concurrent.atomic.AtomicInteger();
    static volatile boolean stationsEmpty,stationsFail;
    static final java.util.concurrent.atomic.AtomicInteger stationsAsked=new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicInteger blockedRequests=new java.util.concurrent.atomic.AtomicInteger();
    static volatile boolean measureWave;
    static volatile long savedWave;
    static volatile String streamQuality;
    static final java.util.concurrent.atomic.AtomicInteger audioOpens=new java.util.concurrent.atomic.AtomicInteger();
    static volatile java.util.concurrent.CountDownLatch coversStarted,coversRelease;
    static volatile java.util.concurrent.CountDownLatch audioStall,disconnected;
    static volatile boolean disconnectOnMain;
    static volatile String stallTrack="",stallPhase="";
    static volatile java.util.concurrent.CountDownLatch publishedFile,finishDownload;
    // Only the live-save song has a strong validator. Observe operations
    // at entry, including reads on a body opened before the file arrived.
    static final class LiveSave {
        final String id;
        final String url="https://audio.invalid/live-save.flac";
        final AtomicInteger opens=new AtomicInteger(),reads=new AtomicInteger(),late=new AtomicInteger();
        volatile StreamCache stream;
        LiveSave(String id){this.id=id;}
        void count(AtomicInteger counter){
            if(stream!=null&&stream.usingDownload())late.incrementAndGet();
            counter.incrementAndGet();
        }
    }
    static volatile LiveSave liveSave;
    // Only the transport suite enables this gate. Other suites (including
    // the timed run) never stall the source lookup.
    static volatile String blockedStream="";
    static volatile String dnsFailure="";
    static final List<String> streamLookups=Collections.synchronizedList(new ArrayList<>());
    static final java.util.concurrent.atomic.AtomicInteger blockedStreamReads=new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicInteger cancelledStreamReads=new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong audioBytes=new java.util.concurrent.atomic.AtomicLong();
    static volatile boolean retryBlock,holdLogin,likesError;
    static volatile String customLikes="";
    static volatile String ramFormat="";
    private static String ramAsset="";
    private static byte[] ramBody;
    private static volatile byte[] media;
    static final java.util.concurrent.atomic.AtomicInteger artReads=new java.util.concurrent.atomic.AtomicInteger();
    static final String user="1010101030",opaque="a02d4ed2-67f3-4afd-8612-12c345678901";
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
        else if(path.equals("/account/about"))obj.put("avatarId","42/offline-avatar");
        else if(path.equals("/account/settings")){
            if(post==null)obj.put("aiContentReductionEnabled",true);
            else if(post.equals("aiContentReductionEnabled=false"))events.add("reduction-off");
            else throw new Net.Status(503);
        }else if(path.equals(base+"/dislikes/tracks")){
            obj.put("library",new JSONObject().put("tracks",new JSONArray().put(new JSONObject().put("id",2)).put(new JSONObject().put("id",5))));
        }else if(path.equals(base+"/likes/artists/add-multiple")||path.equals(base+"/likes/artists/remove")){
            if(!"artist-ids=105".equals(post))throw new Net.Status(400);
            return new JSONObject().put("result","ok").toString();
        }else if(path.equals(base+"/dislikes/artists")){
            return new JSONObject().put("result",new JSONArray().put(new JSONObject().put("id",105).put("name","Звёздный шум"))).toString();
        }else if(path.equals("/music-history")){
            JSONArray tabs=new JSONArray();
            for(String stamp:new String[]{"2026-03-10","2026-03-09"}){
                JSONObject context=new JSONObject().put("type","album").put("data",new JSONObject().put("itemId",205));
                JSONObject item=new JSONObject().put("context",context).put("tracks",new JSONArray().put(
                    new JSONObject().put("type","track").put("data",new JSONObject().put("itemId",5))));
                tabs.put(new JSONObject().put("date",stamp).put("items",new JSONArray().put(item)));
            }
            obj.put("historyTabs",tabs);
        }else if(path.equals("/music-history/items")){
            if(!json||post==null)throw new IOException();
            JSONArray need=new JSONObject(post).getJSONArray("items");
            if(need.length()!=1||!"album".equals(need.getJSONObject(0).getString("type")))throw new IOException("duplicate source request");
            JSONObject fields=need.getJSONObject(0).getJSONObject("data");
            if(fields.getInt("itemId")!=205)throw new IOException();
            fields.put("fullModel",new JSONObject().put("album",new JSONObject().put("id",205).put("title","Медленные волны"))
                .put("artists",track(5).get("artists")));
            obj.put("items",need);
        }else if(path.equals(base+"/likes/tracks")){
            if(likesError)throw new Net.Status(503);
            if(!customLikes.isEmpty())return customLikes;
            JSONArray liked=new JSONArray();
            for(int i:new int[]{4,1,6,3,5,2})liked.put(new JSONObject().put("id",i));
            obj.put("library",new JSONObject().put("tracks",liked));
        }else if(path.equals("/albums/202/trailer")){
            obj.put("trailer",new JSONObject().put("title","Медленные волны")
                .put("tracks",new JSONArray().put(track(6)).put(track(4))));
        }else if(path.equals("/tracks/2/credits")){
            obj.put("credits",new JSONArray().put(new JSONObject().put("title","Вокал").put("value","Север, Декабрь"))
                .put(new JSONObject().put("title","Продюсер").put("value","Май")));
        }else if(path.equals("/tracks/3/credits")){
            obj.put("credits",new JSONArray());
        }else if(path.equals("/tracks/2/similar")){
            obj.put("similarTracks",new JSONArray().put(track(6)).put(track(5)).put(track(1)).put(track(4)));
        }else if(path.equals("/tracks")){
            if(post==null||!post.startsWith("track-ids="))throw new IOException("expected ids");
            if(post.contains(opaque)){
                if(post.startsWith("track-ids=2"))throw new Net.Status(400);
                return new JSONObject().put("result",new JSONArray().put(track(6).put("id",opaque))).toString();
            }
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
            stationsAsked.incrementAndGet();
            java.util.concurrent.CountDownLatch gate=stationGate;
            if(gate!=null&&!gate.await(120,java.util.concurrent.TimeUnit.SECONDS))throw new IOException();
            if(stationsFail)throw new Net.Status(503);
            JSONArray result=new JSONArray();int i=0;
            for(String label:new String[]{"В дорогу","Бодрое утро","Снова в эфире","Моя музыка"}){
                if(stationsEmpty)break;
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
            if(path.endsWith("/main")){
                groups.put(new JSONObject().put("type","CHART_TRACKS").put("data",new JSONObject().put("title","Чарт недели")
                    .put("source",new JSONObject().put("uri","/landing-blocks/chart-tracks"))));
                groups.put(new JSONObject().put("type","GRID").put("data",new JSONObject().put("title","Альбомы недели")
                    .put("source",new JSONObject().put("uri","/landing/block/weekly")).put("viewAllAction",new JSONObject())));
            }
            groups.put(new JSONObject().put("type","OTHER").put("data",new JSONObject().put("title","Чужой URL")
                .put("source",new JSONObject().put("uri","https://example.invalid/path"))));
            JSONArray trends=groups;
            if(path.endsWith("/main")){
                trends=new JSONArray();
                for(String[] pair:new String[][]{
                    {"LIKES_AND_HISTORY",""}, {"SETS_BY_WAVES","Сеты волны"},
                    {"NEW_RELEASES","Новые релизы"}, {"IN_STYLE","В стиле"},
                    {"MIXES_MUSIC","Подборки музыки"},{"CLIPS","Скрытые клипы"}
                })trends.put(new JSONObject().put("type",pair[0]).put("data",new JSONObject().put("title",pair[1])
                    .put("source",new JSONObject().put("uri","/landing/block/browse-"+trends.length()))));
            }
            JSONArray sections=new JSONArray().put(new JSONObject().put("title","Музыка").put("blocks",groups))
                .put(new JSONObject().put("title","Тренды").put("blocks",trends));
            obj.put("blocks",new JSONArray().put(new JSONObject().put("type","TABS").put("data",new JSONObject().put("tabs",sections))));
        }else if(path.equals("/landing/block/browse-0")){
            obj.put("favorites",new JSONObject().put("title","Нравится").put("count",122));
            obj.put("history",new JSONObject().put("title","История").put("subtitleElements",new JSONArray().put("Свет").put("Море")));
        }else if(path.equals("/landing/block/browse-1")){
            JSONArray tabs=new JSONArray();
            for(String[] seed:new String[][]{{"На ходу","Бег","activity:run"},{"Дома","Вечер","mood:calm"}}){
                JSONObject item=new JSONObject().put("stationId",seed[2]).put("title",seed[1]).put("header","Сет волны")
                    .put("colors",new JSONObject().put("average","#3d2345").put("waveText","feeeff"));
                tabs.put(new JSONObject().put("title",seed[0]).put("items",new JSONArray().put(item)));
            }
            obj.put("waves",tabs);
        }else if(path.equals("/landing/block/browse-2")){
            JSONObject album=new JSONObject().put("id",205).put("title","Полетели").put("albumType","single");
            obj.put("newReleases",new JSONArray().put(new JSONObject().put("album",album)
                .put("artists",new JSONArray().put(new JSONObject().put("name","Лёд"))).put("releaseDate","2026-10-29T21:00:00+00:00")));
        }else if(path.equals("/landing/block/browse-3")){
            JSONArray lanes=new JSONArray();
            for(String[] item:new String[][]{{"Рок","Юность"},{"Джаз","Первые лучи"}})
                lanes.put(new JSONObject().put("title",item[0]).put("items",new JSONArray().put(
                    new JSONObject().put("album",new JSONObject().put("id",206).put("title",item[1])))));
            obj.put("inStyleTabs",lanes);
        }else if(path.equals("/landing/block/browse-4")){
            obj.put("items",new JSONArray().put(new JSONObject().put("type","track_item").put("data",new JSONObject().put("track",track(5)))));
        }else if(path.equals("/landing-blocks/chart-tracks")||path.equals("/landing3/chart")){
            JSONArray ranked=new JSONArray();
            for(int i=1;i<=6;i++)ranked.put(new JSONObject().put("track",track(i)).put("chart",new JSONObject().put("position",5+i)));
            obj.put("chart",new JSONObject().put("tracks",ranked));
        }else if(path.equals("/landing/block/weekly")||path.equals("/landing/block/weekly/entities")){
            JSONArray albums=new JSONArray();
            int limit=path.endsWith("entities")?13:2;
            if(limit>2&&!dest.getQuery().contains("pageSize=100"))throw new Net.Status(400);
            for(int i=1;i<=limit;i++)albums.put(new JSONObject().put("id",240+i).put("title","Альбом "+i));
            obj.put("albums",albums);
        }else if(path.startsWith("/landing-blocks/fixture-")){
            if(path.endsWith("1")&&!retryBlock)throw new Net.Status(503);
            JSONArray cards=new JSONArray();
            for(int i=1;i<=5;i++)cards.put(new JSONObject().put("type","track_item").put("data",new JSONObject().put("track",track(i))));
            obj.put("items",cards);
        }else if(path.startsWith("/landing-blocks/collection/")){
            boolean lists=path.contains("/playlists-");
            JSONArray tabs=new JSONArray();
            for(int page=0;page<2;page++){
                JSONObject tab=new JSONObject().put("title",page==0?(lists?"Создал":"Избранные"):(lists?"Понравились":"Ожидаются"));
                JSONArray items=new JSONArray();
                for(int i=0;i<5;i++){
                    String title=page==0?"Побережье "+(i+1):"На повторе "+(i+1);
                    JSONObject card=new JSONObject().put("title",title);
                    if(lists)card.put("kind",100+i).put("owner",new JSONObject().put("uid",page==0?user:"104"))
                        .put("trackCount",i+2).put("modified","2026-03-0"+(i+1));
                    else card.put("id",205+i).put("artists",track(5).get("artists"));
                    items.put(new JSONObject().put("data",new JSONObject().put(lists?"playlist":"album",card)));
                }
                tabs.put(tab.put("items",items));
            }
            obj.put("tabs",tabs);
        }else if(path.startsWith("/non-music/bookshelf/")){
            boolean recent=path.endsWith("recently-played");
            JSONObject album=new JSONObject().put("id",205).put("title",recent?"Остров":"Дом").put("artists",track(5).get("artists"));
            obj.put("title",recent?"Слушал недавно":"В коллекции");
            obj.put("entities",new JSONArray().put(new JSONObject().put("album",album)));
        }else if(path.equals("/tags/evening/playlist-ids")){
            obj.put("ids",new JSONArray().put(new JSONObject().put("uid",23).put("kind",41))
                .put(new JSONObject().put("uid",23).put("kind",42)));
        }else if(path.equals("/playlists")){
            JSONArray tagged=new JSONArray();
            for(int key=41;key<=42;key++)tagged.put(new JSONObject().put("owner",new JSONObject().put("uid",23))
                .put("kind",key).put("title",key==41?"День":"Вечер").put("trackCount",31));
            obj.put("playlists",tagged);
        }else if(path.equals("/non-music/category/dialogs/albums")){
            obj.put("albums",new JSONArray().put(205).put(206));
        }else if(path.equals("/albums")){
            String args=java.net.URLDecoder.decode(dest.getQuery(),"UTF-8");
            if(!args.equals("album-ids=205,206"))throw new Net.Status(400);
            return new JSONObject().put("result",new JSONArray()
                .put(new JSONObject().put("id",205).put("title","Голоса"))
                .put(new JSONObject().put("id",206).put("title","Разговор"))).toString();
        }else if(path.equals("/concerts/feed")){
            JSONArray cards=new JSONArray();
            for(int i=1;i<=5;i++)cards.put(new JSONObject().put("id",10+i).put("concertTitle",track(i).getString("title")).put("city","Казань").put("datetime","2027-01-02T18:35:00+03:00"));
            obj.put("concerts",cards);
        }else if(path.equals("/landing/block/chart")){
            obj.put("chart",new JSONObject().put("tracks",new JSONArray().put(new JSONObject().put("track",track(5))).put(new JSONObject().put("track",track(2)))));
        }else if(path.equals("/artists/105/tracks")){
            obj.put("tracks",new JSONArray().put(track(5)).put(track(2)).put(track(4)));
        }else if(path.equals("/artists/102/info")){
            obj.put("artist",new JSONObject().put("id",102).put("name","Контуры"))
               .put("stats",new JSONObject().put("lastMonthListeners",72802));
        }else if(path.equals("/personal/top/artists/month")){
            obj.put("artists",new JSONArray().put(new JSONObject()
                .put("artist",new JSONObject().put("id",105).put("name","Север"))
                .put("listenTimeSeconds",8129).put("top",new JSONObject().put("position",3))));
        }else if(path.equals(base+"/likes/artists/page")){
            obj.put("artists",new JSONArray().put(new JSONObject().put("id",102).put("name","Контуры")));
        }else if(path.equals(base+"/playlists/list")){
            JSONArray lists=new JSONArray();
            for(String title:new String[]{"Ночь","Утро","В дороге","На повторе"})
                lists.put(new JSONObject().put("kind",97+lists.length()).put("revision",7)
                    .put("title",title).put("uid",user).put("trackCount",3));
            return new JSONObject().put("result",lists).toString();
        }else if(path.equals("/artists/105/brief-info")){
            obj.put("artist",new JSONObject().put("likesCount",62462).put("description",new JSONObject().put("text","Группа из Перми")));
        }else if(path.equals("/artists/105/info")){
            JSONObject artist=new JSONObject().put("id",105).put("name","Север");
            if(artistImage)artist.put("cover",new JSONObject().put("uri","avatars.yandex.net/get-music-content/99990/fixture-artist/%%"));
            obj.put("artist",artist).put("stats",new JSONObject().put("lastMonthListeners",1276048));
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
        }else if(path.equals("/albums/209/with-tracks")){
            obj.put("title","Между звёзд").put("year",2026).put("type","podcast")
               .put("artists",new JSONArray().put(new JSONObject().put("name","Север").put("id",105)))
               .put("description","<b>Космос</b> и его звуки.").put("contentWarning","explicit")
               .put("labels",new JSONArray().put("Студия").put(new JSONObject().put("name","Орбита")))
               .put("volumes",new JSONArray().put(new JSONArray()
                    .put(track(2).put("pubDate","2023-08-03T14:00:00Z")).put(track(3).put("pubDate","invalid"))));
        }else if(path.equals("/albums/205/with-tracks")){
            albumReads.incrementAndGet();
            java.util.concurrent.CountDownLatch gate=albumGate;
            if(gate!=null&&!gate.await(25,java.util.concurrent.TimeUnit.SECONDS))throw new IOException("test timeout");
            obj.put("title","Чистый свет").put("year",2026).put("type","single")
               .put("artists",new JSONArray().put(new JSONObject().put("name","Север").put("id",105)))
               .put("description","Две композиции в одном издании.")
               .put("volumes",new JSONArray().put(new JSONArray().put(track(1)).put(track(5))));
        }else if(path.equals("/rotor/wave/last")){
            obj.put("seeds",new JSONArray().put("user:onyourwave"));
        }else if(path.equals("/rotor/session/new")||path.equals("/rotor/session/test-session/tracks")){
            JSONObject body=new JSONObject(post);
            java.util.concurrent.CountDownLatch gate=continuationGate;
            if(body.has("queue")&&gate!=null&&!gate.await(45,java.util.concurrent.TimeUnit.SECONDS))
                throw new IOException("continuation gate timed out");
            if(body.has("queue")&&waveError!=0)throw new Net.Status(waveError);
            if(!body.has("queue")&&!body.getJSONArray("seeds").getString(0).equals("user:onyourwave"))throw new IOException();
            JSONArray rows=new JSONArray();
            if(measureWave){
                // Fresh test identifiers isolate the disk cache without clearing any app data.
                long baseId=80000000L+android.os.SystemClock.elapsedRealtime()%10000000;
                for(int i=0;i<12;i++){
                    long id=baseId+i;
                    rows.put(new JSONObject().put("track",track(i%6+1).put("id",id)
                        .put("coverUri","art.invalid/"+id+"/%%")));
                }
            }else if(savedWave!=0){
                for(int i=0;i<4;i++)rows.put(new JSONObject().put("track",track(2)
                    .put("id",savedWave+i).put("durationMs",45000)));
            }else for(int i:new int[]{3,2,6,4})rows.put(new JSONObject().put("track",track(i)));
            obj.put("sequence",rows).put("radioSessionId","test-session").put("batchId","test-batch");
        }else if(path.equals("/get-file-info")){
            android.net.Uri request=android.net.Uri.parse(address);
            streamLookups.add(request.getQueryParameter("trackId"));
            if(!dnsFailure.isEmpty()&&dnsFailure.equals(request.getQueryParameter("trackId")))
                throw new java.net.UnknownHostException("test.invalid");
            streamQuality=request.getQueryParameter("quality");
            String gate=blockedStream;
            if(!gate.isEmpty()&&dest.getQuery().contains("trackId="+gate+"&")){
                blockedStreamReads.incrementAndGet();
                long deadline=android.os.SystemClock.elapsedRealtime()+35000;
                try{
                    while(gate.equals(blockedStream)){
                        Net.guard();
                        if(android.os.SystemClock.elapsedRealtime()>deadline)throw new IOException("gate timeout");
                        android.os.SystemClock.sleep(24);
                    }
                }catch(InterruptedIOException interrupted){
                    cancelledStreamReads.incrementAndGet();throw interrupted;
                }
            }
            if(streamError!=0){blockedRequests.incrementAndGet();throw new Net.Status(streamError);}
            if(!dest.getQuery().contains("sign="))throw new IOException();
            LiveSave live=liveSave;
            if(live!=null&&live.id.equals(request.getQueryParameter("trackId"))){
                obj.put("downloadInfo",new JSONObject().put("codec","flac").put("url",live.url));
            }else if(!stallTrack.isEmpty()&&dest.getQuery().contains("trackId="+stallTrack+"&")){
                obj.put("downloadInfo",new JSONObject().put("codec","flac").put("url","https://audio.invalid/stalled-"+stallPhase));
            }else if(!ramFormat.isEmpty()){
                obj.put("downloadInfo",new JSONObject().put("codec","m4a".equals(ramFormat)?"aac-mp4":ramFormat.startsWith("flac-mp4-")?"flac-mp4":ramFormat)
                    .put("url","https://audio.invalid/window/test."+ramFormat));
            }else if(dest.getQuery().contains("trackId=44088&")){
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
    static volatile boolean tracePrefix;
    static final java.util.concurrent.atomic.AtomicInteger previewBytes=new java.util.concurrent.atomic.AtomicInteger();
    static final List<String> previewRanges=Collections.synchronizedList(new ArrayList<>());
    static HttpsURLConnection range(String link,long at,long last)throws Exception{
        HttpsURLConnection result=range(link,at);
        if(result instanceof Data&&result.getURL().getHost().equals("audio.invalid")){
            Data audio=(Data)result;
            if(last>=0){
                audio.end=(int)Math.min(audio.body.length,last+1);
                audio.requestedEnd=last;
                audio.preview=tracePrefix;
            }
            if(tracePrefix)previewRanges.add(at+"-"+last);
        }
        return result;
    }
    static synchronized HttpsURLConnection range(String link,long at)throws Exception{
        URL url=Net.url(link);
        if(url.getPath().startsWith("/missing/"))throw new Net.Status(404);
        boolean avatar=link.equals("https://avatars.yandex.net/get-yapic/42/offline-avatar/islands-retina-50");
        boolean album= url.getPath().startsWith("/get-music-content/99990/fixture-album/");
        if(artistImage&&url.getHost().equals("avatars.yandex.net")&&(album||url.getPath().startsWith("/get-music-content/99990/fixture-artist/"))){
            android.graphics.Bitmap picture=VisualParity.art(album?0:1);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            picture.compress(android.graphics.Bitmap.CompressFormat.PNG,90,data);picture.recycle();
            return new Data(url,data.toByteArray(),at);
        }
        if(avatar||url.getHost().equals("art.invalid")){
            if(!avatar)artReads.incrementAndGet();
            android.graphics.Bitmap picture=android.graphics.Bitmap.createBitmap(480,480,android.graphics.Bitmap.Config.ARGB_8888);
            picture.eraseColor(0xff12ad78);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            picture.compress(android.graphics.Bitmap.CompressFormat.PNG,90,data);picture.recycle();
            return new Data(url,data.toByteArray(),at);
        }
        if(!url.getHost().equals("audio.invalid"))throw new Net.Status(404);
        if(savedWave!=0)audioOpens.incrementAndGet();
        if(url.getPath().startsWith("/window/")){
            String name=url.getPath().substring("/window/".length());
            if(!name.matches("test[.](?:mp3|m4a|flac|flac-mp4-(?:16|24))"))throw new Net.Status(404);
            if(!name.equals(ramAsset)){
                try(InputStream is=app.getAssets().open(name);ByteArrayOutputStream buf=new ByteArrayOutputStream()){
                    byte[] b=new byte[32768];int n;
                    while((n=is.read(b))!=-1)buf.write(b,0,n);
                    ramBody=buf.toByteArray();ramAsset=name;
                }
            }
            return new Data(url,ramBody,at);
        }
        if(link.endsWith("/refuse"))throw new Net.Status(451);
        if(link.endsWith("/range-unsupported"))throw new Net.Status(416);
        if(at>0&&link.endsWith("/limited")){limitedReads++;throw new Net.Status(429);}
        if(at>0&&link.endsWith("/unsupported-seek")){limitedReads++;throw new Net.Status(416);}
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
        int end;
        boolean preview;
        long requestedEnd=-1;
        final LiveSave saving;
        Data(URL url,byte[] content,long pos){
            super(url);body=content;at=(int)Math.max(0,pos);range=pos>=0;end=body.length;
            LiveSave live=liveSave;
            saving=live!=null&&live.url.equals(url.toExternalForm())?live:null;
            if(saving!=null)saving.count(saving.opens);
        }
        private void stall()throws IOException{
            java.util.concurrent.CountDownLatch begun=audioStall,closed=disconnected;
            if(begun==null||closed==null)throw new IOException("unexpected gate");
            begun.countDown();
            try{
                if(!closed.await(30,java.util.concurrent.TimeUnit.SECONDS))throw new IOException("gate timeout");
            }catch(InterruptedException e){throw new InterruptedIOException();}
            throw new InterruptedIOException("closed by user");
        }
        public InputStream getInputStream()throws IOException{
            if(audioStall!=null){
                if(getURL().getPath().equals("/stalled-open"))stall();
                if(getURL().getPath().equals("/stalled-read"))return new InputStream(){
                    @Override public int read()throws IOException{stall();return -1;}
                };
            }
            if(!measureWave&&getURL().getPath().startsWith("/slow-art/")){
                java.util.concurrent.CountDownLatch started=coversStarted,release=coversRelease;
                if(started!=null&&release!=null){
                    started.countDown();
                    try{
                        if(!release.await(45,java.util.concurrent.TimeUnit.SECONDS))throw new IOException("cover gate");
                    }catch(InterruptedException e){throw new InterruptedIOException();}
                }
            }
            if(saving!=null)return new ByteArrayInputStream(body,at,end-at){
                @Override public int read(byte[] b,int off,int len){
                    saving.count(saving.reads);return super.read(b,off,len);
                }
                @Override public int read(){saving.count(saving.reads);return super.read();}
            };
            if(preview)return new ByteArrayInputStream(body,at,end-at){
                @Override public int read(byte[] b,int off,int len){
                    int n=super.read(b,off,len);if(n>0)previewBytes.addAndGet(n);return n;
                }
            };
            if(!measureWave||!getURL().getHost().equals("audio.invalid"))return new ByteArrayInputStream(body,at,end-at);
            return new ByteArrayInputStream(body,at,end-at){
                @Override public int read(byte[] b,int off,int len){
                    int n=super.read(b,off,len);if(n>0)audioBytes.addAndGet(n);return n;
                }
                @Override public int read(){
                    int n=super.read();if(n>=0)audioBytes.incrementAndGet();return n;
                }
            };
        }
        public int getResponseCode()throws IOException{
            if(audioStall!=null&&getURL().getPath().equals("/stalled-headers"))stall();
            if(preview&&(!("bytes="+at+"-"+requestedEnd).equals(getRequestProperty("Range"))||
                    !"identity".equals(getRequestProperty("Accept-Encoding"))))
                throw new AssertionError("incorrect HTTP preview headers");
            return range?206:200;
        }
        public String getContentType(){return "audio/flac";}
        public long getContentLengthLong(){return end-at;}
        public String getHeaderField(String name){
            if("Content-Range".equals(name))return "bytes "+at+"-"+(end-1)+"/"+body.length;
            if("ETag".equals(name))return saving==null?"qa":"\"live-save-flac\"";
            return null;
        }
        public void disconnect(){
            java.util.concurrent.CountDownLatch sent=publishedFile,release=finishDownload;
            if(sent!=null&&release!=null&&!range&&getURL().getHost().equals("audio.invalid")){
                sent.countDown();
                try{
                    if(!release.await(45,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("post-rename fixture timeout");
                }catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
            }
            java.util.concurrent.CountDownLatch done=disconnected;
            if(done!=null&&getURL().getPath().startsWith("/stalled-")){
                if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())disconnectOnMain=true;
                done.countDown();
            }
        }
        public void connect(){}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "test-only";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
    }
}
