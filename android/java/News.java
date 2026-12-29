package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.*;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import android.text.style.*;
import android.text.method.LinkMovementMethod;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class News {
    private static final String FEED="https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/main/announcement-v2.json";
    private static final String WINDOWS="https://github.com/ExtraTools/YandexMusicRS/releases/latest";
    private static final ExecutorService serial=Executors.newSingleThreadExecutor();
    private static final long MAX_AGE=7L*24*60*60*1000;
    private long next;
    private boolean fetching;
    private final Main host;
    private Dialog pop;
    private boolean offered,scheduled,fromUpdates;
    private List<Entry> items=Collections.emptyList();
    private int pending=-1,index;
    private String restore="";
    private final Runnable delayed=this::offer;
    News(Main h){host=h;}
    static final class Entry {
        final String id,title,text,html,action,caption,kind,alt;
        final long until;
        final Bitmap poster;
        Entry(JSONObject obj,String decision)throws Exception{
            String[] d=decision.split("\t");
            id=obj.getString("id");title=obj.getString("title");kind=obj.optString("kind","info");
            until=date(obj,"expires_at",Long.MAX_VALUE);
            String altText=obj.optString("poster_description");
            alt=!altText.isEmpty()&&altText.length()<=1000&&plain(altText,true)?altText:title;
            text=obj.optString("body");String rich=obj.optString("html");
            html=markup(rich);
            action=d[0];caption=d[1];
            if(text.codePointCount(0,text.length())>480||title.codePointCount(0,title.length())>64||
                !plain(title,false)||!plain(text,true)||(!rich.isEmpty()&&html.isEmpty()))throw new IOException();
            String encoded=obj.optString("poster");
            if(encoded.isEmpty()){poster=null;return;}
            if(encoded.length()>700000)throw new IOException();
            byte[] binary=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT);
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(binary,0,binary.length,opts);
            if(!"image/webp".equals(opts.outMimeType)||opts.outWidth<1||opts.outHeight<1||opts.outWidth>1600||opts.outHeight>1600)throw new IOException();
            opts.inJustDecodeBounds=false;opts.inSampleSize=1;
            while(opts.outWidth/opts.inSampleSize>850||opts.outHeight/opts.inSampleSize>1080)opts.inSampleSize*=2;
            poster=BitmapFactory.decodeByteArray(binary,0,binary.length,opts);
            if(poster==null)throw new IOException();
        }
    }
    static boolean plain(String text,boolean multiline){
        for(int i=0;i<text.length();i++){
            int c=text.charAt(i);
            if(multiline&&(c=='\n'||c=='\r'||c=='\t'))continue;
            if(Character.isISOControl(c)||c>=0x2028&&c<=0x202e||c>=0x2066&&c<=0x2069)return false;
        }
        return true;
    }
    static String markup(String html){
        if(html.isEmpty()||html.length()>16000||!plain(html,true))return "";
        return call("newsMarkup","html",html);
    }
    static boolean allowed(String html){return html.isEmpty()||!markup(html).isEmpty();}
    static SpannableString styled(String html,Runnable updates){return styled(html,updates,updates);}
    static SpannableString styled(String html,Runnable updates,Runnable history){
        SpannableString result=new SpannableString(Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT));
        for(URLSpan target:result.getSpans(0,result.length(),URLSpan.class)){
            int a=result.getSpanStart(target),b=result.getSpanEnd(target);
            result.removeSpan(target);
            if(a>=0&&b>a&&("#updates".equals(target.getURL())||"#history".equals(target.getURL()))){
                result.setSpan(new ClickableSpan(){
                    @Override public void onClick(View v){("#history".equals(target.getURL())?history:updates).run();}
                },a,b,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return result;
    }
    private static long date(JSONObject obj,String key,long fallback){
        if(obj.isNull(key))return fallback;
        return OffsetDateTime.parse(obj.optString(key)).toEpochSecond();
    }
    static List<Entry> parse(String json,boolean manual)throws Exception{
        JSONObject feed=new JSONObject(json);
        ArrayList<Entry> list=new ArrayList<>();
        if(!feed.getBoolean("enabled"))return list;
        JSONArray items=feed.has("items")?feed.getJSONArray("items"):new JSONArray().put(feed);
        if(items.length()>16)throw new IOException();
        long now=System.currentTimeMillis()/1000;
        List<String> hidden=Arrays.asList(get("readNews").split(","));
        Set<String> seen=new HashSet<>();
        int build=Updates.build();String version=Updates.name();
        for(int i=0;i<items.length()&&list.size()<6;i++){
            JSONObject obj=items.getJSONObject(i);
            String key=obj.getString("id");
            if(!seen.add(key))throw new IOException();
            String decision=call("notice","id",key,"enabled",obj.optBoolean("enabled",true)?1:0,
                "kind",obj.optString("kind","info"),"action",obj.optString("action"),"title",obj.optString("title"),
                "minVersion",obj.optString("min_version"),"maxVersion",obj.optString("max_version"),
                "minBuild",obj.optLong("min_build",1),"maxBuild",obj.optLong("max_build",Integer.MAX_VALUE),
                "begin",date(obj,"starts_at",0),"end",date(obj,"expires_at",Long.MAX_VALUE),"now",now,
                "build",build,"version",version,"platform",obj.optString("platform"),"hidden",!manual&&hidden.contains(key)?1:0);
            if(!decision.isEmpty())list.add(new Entry(obj,decision));
        }
        return list;
    }
    private static void write(AtomicFile cache,String raw)throws IOException{
        FileOutputStream out=cache.startWrite();
        try{out.write(raw.getBytes(StandardCharsets.UTF_8));cache.finishWrite(out);}
        catch(IOException e){cache.failWrite(out);throw e;}
    }
    void check(boolean manual){
        if(host.checkSelfPermission("android.permission.INTERNET")!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        if(fetching||!manual&&(!on("announcements")||!host.page.equals("home")||System.currentTimeMillis()<next))return;
        fetching=true;long now=System.currentTimeMillis(),began=Journal.now();
        if(manual)host.toast("Проверяем новости…");
        serial.execute(()->{
            AtomicFile cache=new AtomicFile(new File(app.getCacheDir(),"news.json"));
            List<Entry> rows=Collections.emptyList();
            boolean fresh=false;
            try{
                if(on("offline"))throw new InterruptedIOException();
                HttpsURLConnection cn=Net.publicData(FEED);
                String raw;
                try{raw=Net.read(cn.getInputStream(),1550000);}finally{cn.disconnect();}
                rows=parse(raw,true);fresh=true;
                try{write(cache,raw);}catch(IOException e){Journal.error("news_error","cache",e,began);}
            }catch(Exception e){
                if(!on("offline"))Journal.error("news_error","feed",e,began);
                long age=now-cache.getBaseFile().lastModified();
                if(age>=0&&age<MAX_AGE)try{rows=parse(Net.read(cache.openRead(),1550000),true);}catch(Exception ignored){}
            }
            Journal.operation("news_result",fresh?"online":"cached",rows.size(),Journal.span(began));
            List<Entry> items=rows;boolean ok=fresh;
            Net.ui.post(()->{
                fetching=false;next=now+(ok?1200000:180000);
                if(host.isDestroyed())return;
                accept(items);
                if(!host.active)return;
                String page=host.page;
                if(page.equals("home")||page.equals("updates"))host.changed();
                if(!manual)return;
                if(!available())host.toast(ok?"Новых объявлений нет":"Лента Alpha пока недоступна");
                else reveal(true);
            });
        });
    }

    /** Unread and hidden are separate. A normal dismissal must leave an
     * article in the archive. Keep ids only, never status or URLs. */
    private static void remember(String key,String id){
        ArrayList<String> ids=new ArrayList<>(Arrays.asList(get(key).split(",")));
        ids.remove("");ids.remove(id);ids.add(id);
        while(ids.size()>64)ids.remove(0);
        put(key,String.join(",",ids));
    }
    void accept(List<Entry> feed){
        long now=System.currentTimeMillis()/1000;
        LinkedHashMap<String,Entry> candidates=new LinkedHashMap<>();
        for(Entry x:feed)if(now<x.until)candidates.put(x.id,x);
        String[] result=call("noticeOrder","items",String.join(",",candidates.keySet()),
            "shown",get("readNews"),"hidden",get("hideNews")).split("\t",-1);
        ArrayList<Entry> batch=new ArrayList<>();
        pending=-1;
        if(result.length==2)for(String id:result[1].split(",")){
            Entry x=candidates.get(id);
            if(x==null)continue;
            if(id.equals(result[0]))pending=batch.size();
            batch.add(x);
        }
        items=Collections.unmodifiableList(batch);
    }
    boolean available(){return !items.isEmpty();}
    boolean unread(){return pending>=0;}
    int count(){return items.size();}
    String name(){return count()==1?items.get(0).title:"Новости BLD · "+count();}
    void hideOnly(){if(count()==1)hide(items.get(0));}
    void hide(Entry story){
        remember("hideNews",story.id);accept(items);
        if(pop!=null)pop.dismiss();
        if(host.active)host.changed();
    }
    private boolean canOffer(){
        return host.active&&!host.isDestroyed()&&!host.isFinishing()&&host.page.equals("home")
            &&on("announcements")&&!offered&&pending>=0&&host.signIn==null&&pop==null&&host.options==null;
    }
    // Never intercept the gesture that brought the user here.
    void entered(){
        if(!restore.isEmpty()){
            String id=restore;restore="";
            for(int i=0;i<items.size();i++)if(items.get(i).id.equals(id)){
                index=i;host.h.post(()->{if(host.active&&host.signIn==null&&pop==null&&index<count())show();});break;
            }
        }
        if(!canOffer()){cancelDelay();}
        else if(!scheduled&&!fetching){scheduled=true;host.h.postDelayed(delayed,650);}
        if(host.page.equals("home")&&on("announcements")&&pop==null)check(false);
    }
    private void offer(){
        scheduled=false;
        if(canOffer()&&!fetching&&host.hasWindowFocus())reveal(false);
    }
    void cancelDelay(){host.h.removeCallbacks(delayed);scheduled=false;}
    void destroy(){cancelDelay();if(pop!=null){pop.setOnDismissListener(null);pop.dismiss();pop=null;}}
    void reveal(boolean archive){
        if(pop!=null||!host.active||host.isFinishing())return;
        accept(items);
        if(!available()){host.changed();return;}
        offered=true;fromUpdates=archive;index=Math.max(0,pending);cancelDelay();show();
    }
    void step(int direction){
        if(pop==null||items.size()<2)return;
        index=(index+direction+items.size())%items.size();
        bind();
    }
    void follow(String action){
        if(pop!=null)pop.dismiss();
        if("updates".equals(action)||"history".equals(action)){
            if(!host.page.equals("updates"))host.go("updates");
            if(host.releases!=null&&"history".equals(action))host.releases.revealHistory();
        }else if("windows".equals(action)){
            try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(WINDOWS)));}
            catch(ActivityNotFoundException e){host.toast("Браузер недоступен");}
        }
    }
    private void show(){
        Dialog d=new Dialog(host,android.R.style.Theme_Material_Dialog_NoActionBar);pop=d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);
        d.setOnDismissListener(x->{
            if(pop!=d)return;
            pop=null;accept(items);
            if(host.active&&!host.isFinishing()&&(host.page.equals("home")||host.page.equals("updates")))host.changed();
        });
        d.setOnKeyListener((dialog,key,event)->{
            if(event.getAction()!=KeyEvent.ACTION_UP)return false;
            if(key==KeyEvent.KEYCODE_DPAD_LEFT)step(-1);
            else if(key==KeyEvent.KEYCODE_DPAD_RIGHT)step(1);
            else return false;
            return true;
        });
        Window w=d.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(.659f);w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        bind();d.show();
        if(RsStrip.effects()&&on("motion")){
            View frame=w.getDecorView();frame.setAlpha(0);frame.setTranslationY(dp(28));
            frame.animate().alpha(1).translationY(0).setDuration(320).setInterpolator(RsStrip.EASE).start();
        }
    }
    private void bind(){
        Entry entry=items.get(index);
        remember("readNews",entry.id);
        int width=host.viewport(false),height=host.viewport(true);
        RsNews.Card page=new RsNews.Card(host,entry,index,count(),fromUpdates,width,height,()->{if(pop!=null)pop.dismiss();});
        pop.setContentView(page);
        pop.getWindow().setLayout(dp(page.width),W);
    }
    Dialog dialog(){return pop;}
    static final class Memory {
        final List<Entry> entries;
        final boolean offered,archive;
        final String selected;
        final long next;
        Memory(News source){
            entries=source.items;offered=source.offered;archive=source.fromUpdates;next=source.next;
            selected=source.pop!=null&&source.index<entries.size()?entries.get(source.index).id:"";
        }
    }
    void restore(Memory state){
        accept(state.entries);next=state.next;offered=state.offered;fromUpdates=state.archive;restore=state.selected;
    }
}
