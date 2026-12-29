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
    private static final String WINDOWS="https://github.com/ExtraTools/YandexMusicRS/releases/tag/v2.3.1-build31";
    private static final ExecutorService serial=Executors.newSingleThreadExecutor();
    private static final long MAX_AGE=7L*24*60*60*1000;
    private static long next;
    private static boolean fetching;
    private final Main host;
    private Dialog pop;
    private boolean offered;
    News(Main h){host=h;}
    static final class Entry {
        final String id,title,text,html,action,caption;
        final Bitmap poster;
        Entry(JSONObject obj,String decision)throws Exception{
            String[] d=decision.split("\t");
            id=obj.getString("id");title=obj.getString("title");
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
    static SpannableString styled(String html,Runnable updates){
        SpannableString result=new SpannableString(Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT));
        for(URLSpan target:result.getSpans(0,result.length(),URLSpan.class)){
            int a=result.getSpanStart(target),b=result.getSpanEnd(target);
            result.removeSpan(target);
            if(a>=0&&b>a&&("#updates".equals(target.getURL())||"#history".equals(target.getURL()))){
                result.setSpan(new ClickableSpan(){
                    @Override public void onClick(View v){updates.run();}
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
        if(fetching||!manual&&(!on("announcements")||offered||!host.page.equals("home")||System.currentTimeMillis()<next))return;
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
                rows=parse(raw,manual);write(cache,raw);fresh=true;
            }catch(Exception e){
                if(!on("offline"))Journal.error("news_error","feed",e,began);
                long age=now-cache.getBaseFile().lastModified();
                if(age>=0&&age<MAX_AGE)try{rows=parse(Net.read(cache.openRead(),1550000),manual);}catch(Exception ignored){}
            }
            Journal.operation("news_result",fresh?"online":"cached",rows.size(),Journal.span(began));
            List<Entry> items=rows;boolean ok=fresh;
            Net.ui.post(()->{
                fetching=false;next=now+(ok?1200000:180000);
                if(host.isDestroyed()||!host.active||!manual&&(!on("announcements")||!host.page.equals("home")||host.signIn!=null))return;
                if(items.isEmpty()){
                    if(manual)host.toast(ok?"Новых объявлений нет":"Лента Alpha пока недоступна");return;
                }
                if(manual&&items.size()>1){
                    String[] labels=new String[items.size()];for(int i=0;i<labels.length;i++)labels[i]=items.get(i).title;
                    new AlertDialog.Builder(host).setTitle("Новости Alpha").setItems(labels,(d,i)->show(items.get(i))).show();
                }else{offered=true;show(items.get(0));}
            });
        });
    }
    void destroy(){if(pop!=null){pop.setOnDismissListener(null);pop.dismiss();pop=null;}}
    void show(Entry entry){
        if(pop!=null)return;
        Dialog d=new Dialog(host);pop=d;d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(host);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout story=host.col();story.setBackground(rounded(PANEL,dp(26)));story.setClipToOutline(true);
        scroll.addView(story,new ScrollView.LayoutParams(F,W));
        int width=Math.min(dp(430),Math.max(dp(235),host.root.getWidth()-dp(36)));
        int picture=155;
        if(entry.poster!=null){
            float ratio=(float)entry.poster.getHeight()/entry.poster.getWidth();
            int fit=Math.min(Math.round(width*ratio),Math.max(dp(96),host.root.getHeight()*55/100));
            picture=Math.max(1,Math.round(fit/host.getResources().getDisplayMetrics().density));
        }
        FrameLayout top=host.add(story,new FrameLayout(host),F,picture);
        if(entry.poster!=null){
            ImageView image=host.layer(top,new ImageView(host),F,F,0,0,0);
            image.setImageBitmap(entry.poster);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }else host.layer(top,new Art(host,"brand",MARK,0),F,F,0,0,0);
        FrameLayout corner=host.layer(top,new FrameLayout(host),51,51,Gravity.RIGHT,0,0);
        TextView close=host.layer(corner,host.txt("×",22,600,WHITE),33,33,Gravity.CENTER,0,0);
        close.setBackground(rounded(0x9a100810,dp(22)));corner.setOnClickListener(v->d.dismiss());
        close.setGravity(Gravity.CENTER);close.setContentDescription("Закрыть");close.setOnClickListener(v->d.dismiss());
        TextView title=host.add(story,host.txt(entry.title,24,800,PAPER),F,W);host.inset(title,19,12);
        TextView copy=host.add(story,host.txt(entry.text,15,540,DIM),F,W);host.inset(copy,19,3);
        if(!entry.html.isEmpty()){
            copy.setLinkTextColor(MARK);
            copy.setText(styled(entry.html,()->{d.dismiss();host.go("updates");}));
            copy.setMovementMethod(LinkMovementMethod.getInstance());
        }
        copy.setLineSpacing(dp(2),1);
        LinearLayout actions=host.add(story,host.col(),F,W);host.inset(actions,17,17);
        TextView open=host.add(actions,host.button("news",entry.caption),F,51);
        open.setOnClickListener(v->{
            d.dismiss();
            if("updates".equals(entry.action))host.go("updates");
            if("windows".equals(entry.action))try{host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(WINDOWS)));}
            catch(ActivityNotFoundException e){host.toast("Браузер недоступен");}
        });
        d.setContentView(scroll);
        d.setOnDismissListener(x->{
            pop=null;
            ArrayList<String> ids=new ArrayList<>(Arrays.asList(get("readNews").split(",")));
            ids.remove("");ids.remove(entry.id);ids.add(entry.id);
            while(ids.size()>64)ids.remove(0);
            put("readNews",String.join(",",ids));
        });
        d.show();
        Window w=d.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setLayout(width,W);
    }
}
