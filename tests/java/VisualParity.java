package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

/** Sources shared with the mobile RS reference renderer. Never built into
 * a network-capable APK. Draws Android views, including all their normal
 * measurement and ellipsis rules, at a requested logical viewport. */
final class VisualParity implements ReleaseImages.Target {
    private boolean coverLoaded,digitsLoaded;
    @Override public void images(ReleaseImages value){
        if(value.wave!=null&&value.digits==null)coverLoaded=true;
        if(value.wave==null&&value.digits!=null&&value.logo!=null)digitsLoaded=true;
    }
    boolean hasReleaseArt(){return coverLoaded&&digitsLoaded;}
    private static final String[] titles={"На другом берегу","Линии света","Между нами и холодными звёздами","Кино и танцы","Мимо облаков","Сквозь шум","Высота","Море внутри"};
    private static final String[] artists={"ATLAS","LUMI","Окна, Кипарис","Макс","Время","MOOD","SORA","Лето"};
    private static final int[][] colors={
        {0xff150e2c,0xfffa422c,0xffffcb82},{0xff060c17,0xff133c80,0xff7bfbff},
        {0xff231429,0xff971d68,0xffff94c8},{0xff093840,0xff17a18d,0xffe1f37f},
        {0xff2a1c17,0xff906888,0xfff8dfa8},{0xff1f123a,0xff4624c2,0xffffbeef}
    };
    private final Bitmap[] covers=new Bitmap[6];
    private final Main m;
    private final ArrayList<Track> songs=new ArrayList<>();
    private final List<String[]> stations=new ArrayList<>();
    private int width,height;
    private boolean bright;
    VisualParity(Main host){
        m=host;
        if(!Fixtures.user.equals(Net.uid())||host.checkSelfPermission("android.permission.INTERNET")==0)
            throw new AssertionError("offline test package required");
    }
    void prepare(){
        // Feed identical 384x384 raster data (never screenshots) into the
        // standalone RS probe, including its filtered-down thumbnail path.
        for(int i=0;i<6;i++){
            covers[i]=art(i);
            try(java.io.OutputStream out=m.openFileOutput("qa-fixture-"+i+".png",0)){
                if(!covers[i].compress(Bitmap.CompressFormat.PNG,100,out))throw new AssertionError("fixture export");
            }catch(java.io.IOException e){throw new AssertionError(e);}
        }
        put("quality","lossless");put("downloadQuality","lossless");
        put("musicCache","1");put("audioMB","256");put("budget","128");
        put("diagnostics","1");put("equalizer","0");put("saveLikes","0");put("wifi","0");
        put("checkOnOpen","0");put("offline","0");put("theme","dark");put("amoled","0");
        queue.clear();library.clear();likes.clear();index=-1;
        for(int i=0;i<16;i++){
            int n=i%titles.length;
            String id=""+(i+101);
            Track track=new Track(id,titles[n],artists[n],"ym:"+id,"","FLAC · 44,1 кГц",177000,"205","105","music","",-1,0,"843152||avatars.yandex.net/test/%%|");
            songs.add(track);Core.add(track);likes.add(id);
            Offline.completed(Net.uid(),id,18875000);
        }
        queue.addAll(songs);index=0;
        put("theme","dark");put("amoled","0");put("tabs","");put("profileName","Артур");put("login","atlas");put("profileIcon","");
        put("announcements","0");put("origin","wave\t\t\tМоя волна");put("wave","1");
        put("covers","1");put("resume","1");put("elapsed","76000");put("motion","0");put("transitions","1");
        put("eco","0");put("limit","0");put("preload","0");put("checks","0");put("lessAi","0");put("family","0");
        String[] names={"Альтернатива, не как у всех","Назад к привычному","Бодрый подъём","Чиллаут","Вечеринка","Инди"};
        String[] rgb={"#209cca","#eb256a","#7c1fff"};
        for(int i=0;i<names.length;i++)stations.add(new String[]{"activity:trial"+(i+1),names[i],"","avatars.yandex.net/test/"+i+"/%%",rgb[i%3],"wave",""});
        m.wheel.clear();m.positions.clear();m.offsets.clear();m.tab="likes";m.stack.clear();
    }
    void stationIcons(){
        stations.set(0,new String[]{"diversity:reshuffle","Встряхнуть Мою волну","","","#ffeb00","wave",""});
        stations.set(1,new String[]{"activity:trial1","Альтернатива, не как у всех","","","#f5002e","wave",""});
        stations.set(2,new String[]{"activity:run","Бегаю и не устаю","","","#4f6c9b","wave",""});
    }
    static Bitmap art(int n){
        Bitmap b=Bitmap.createBitmap(384,384,Bitmap.Config.ARGB_8888);
        int[] rgb=colors[n];
        Canvas c=new Canvas(b);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0,0,.35f*384,384,rgb,new float[]{0,.76f,1},Shader.TileMode.CLAMP));
        c.drawPaint(p);p.setShader(null);p.setColor(rgb[2]);c.drawCircle(185,199,115,p);
        for(int j=0;j<28;j++){
            float y=122+n*24+j*11,z=220+j*5;
            Path path=new Path();path.moveTo(-50,204+j*7);
            path.quadTo(148,y,194,z);path.quadTo(240,2*z-y,430,146+n*16+j*9);
            path.lineTo(430,410);path.lineTo(-50,410);path.close();
            p.setStyle(Paint.Style.FILL);p.setColor(rgb[0]);c.drawPath(path,p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.5f);p.setColor(rgb[1]);c.drawPath(path,p);
        }
        return b;
    }
    private void measure(){
        int w=dp(width),h=dp(height);
        m.root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        m.root.layout(0,0,w,h);
    }
    Bitmap visibleFrame(){
        measure();measure();
        Bitmap frame=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(frame);
        canvas.scale((float)width/m.root.getWidth(),(float)height/m.root.getHeight());
        m.root.draw(canvas);
        return frame;
    }
    private void bindCovers(View v){
        if(v instanceof TrackName&&v.getWidth()>70&&v.getHeight()>10&&v.getVisibility()==View.VISIBLE){
            TrackName title=(TrackName)v;
            if(title.getText().length()>0&&title.getLayout()!=null){
                if(title.getLayout().getWidth()>v.getWidth()||title.getLayout().getLineCount()==0)
                    throw new AssertionError("unbounded track title");
                Bitmap ink=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
                title.draw(new Canvas(ink));int pixels=0;
                for(int y=0;y<ink.getHeight();y+=2)for(int x=title.getPaddingLeft();x<ink.getWidth()-title.getPaddingRight();x+=2)
                    if(Color.alpha(ink.getPixel(x,y))>150)pixels++;
                ink.recycle();
                if(pixels<3&&v.getWidth()>title.getPaddingLeft()+title.getPaddingRight()+dp(28))
                    throw new AssertionError("blank track title");
            }
        }
        if(v instanceof CoverView){
            CoverView face=(CoverView)v;
            int i=0;
            String key=String.valueOf(v.getTag());
            for(int j=0;j<songs.size();j++)if(key.contains(":"+songs.get(j).id+"@")){i=j;break;}
            if(key.contains(":art-"))i=2;
            if(v.getParent() instanceof View){
                Object tag=((View)v.getParent()).getTag();
                if(tag instanceof Browse.Entry){
                    Browse.Entry row=(Browse.Entry)tag;
                    for(int j=0;j<songs.size();j++)if(songs.get(j).id.equals(row.id)){i=j;break;}
                }
            }
            if(bright&&m.albumArt==v)i=1;
            for(ViewParent parent=face.getParent();parent instanceof View;parent=parent.getParent()){
                String label=String.valueOf(((View)parent).getContentDescription());
                for(int j=0;j<stations.size();j++)if(stations.get(j)[1].equals(label))i=j+1;
            }
            // The player mirrors a resolved album cover into its station tile.
            // Settle any real crossfade before substituting a fixture frame.
            if(face instanceof CoverView)((CoverView)face).resetBinding();
            face.setScaleType(ImageView.ScaleType.CENTER_CROP);face.setImageBitmap(covers[i%6]);
            // These bitmap fixtures stand in for the completed asynchronous
            // cover load. Capture the settled frame rather than t=0 of a fade.
            if(face.getAlpha()==0f){face.animate().cancel();face.setAlpha(1f);}
            if(face.getImageAlpha()!=255)throw new AssertionError("image opacity lost on bind");
        }
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int j=0;j<group.getChildCount();j++)bindCovers(group.getChildAt(j));
        }
    }
    static List<News.Entry> bulletins(){
        try{
            return News.parse("{\"enabled\":true,\"items\":[{\"id\":\"local-one\",\"kind\":\"info\",\"title\":\"Поиск без сети\",\"action\":\"updates\",\"body\":\"Скачанные треки можно найти даже в дороге. Откройте «Мне нравится». Без сети останутся только скачанные треки.\"},{\"id\":\"local-two\",\"kind\":\"news\",\"title\":\"Подборки\"}]}",true);
        }catch(Exception e){throw new AssertionError(e);}
    }
    Bitmap frame(String label,int w,int h){
        if(label.equals("wave-likes")||label.equals("wave-custom")||label.equals("wave-default")){
            String seed=get("station"),source=get("origin"),wave=get("wave");
            boolean likes=label.equals("wave-likes"),custom=label.equals("wave-custom");
            try{
                put("wave",likes?"0":"1");
                put("station",custom||likes?"activity:trial1":"");
                put("origin",likes?call("origin","page","likes"):call("origin","radio",1,
                    "station",get("station"),"heading",custom?"Альтернатива, не как у всех":""));
                Bitmap result=render("wave",w,h);
                View start=Smoke.described(m.body,"Включить Мою волну");
                View reset=Smoke.described(m.body,"Сбросить и включить Мою волну");
                if(likes!=(start!=null&&start.isClickable())||custom!=(reset!=null&&reset.isClickable())||
                    custom&&reset.getHeight()<dp(47)||!likes&&Smoke.described(m.body,"Текущая волна · ")==null)
                    throw new AssertionError("home radio action "+label);
                return result;
            }finally{put("station",seed);put("origin",source);put("wave",wave);}
        }
        if(label.equals("player-error-light")||label.equals("files-error-light")){
            String before=Playback.error;
            try{
                Playback.error=Net.explain(new java.net.UnknownHostException());
                boolean deck=label.startsWith("player");
                Bitmap frame=render(deck?"player-light":"files-light",w,h);
                if(!Art.light)throw new AssertionError("expected light theme");
                if(deck){
                    if(m.body.getChildCount()==0||!(m.body.getChildAt(0) instanceof TextView)||
                        ((TextView)m.body.getChildAt(0)).getCurrentTextColor()!=Color.WHITE)
                        throw new AssertionError("player error on a dark backdrop");
                }
                View control=Smoke.described(deck?RsMini.build(m,w,true):m.root,
                    deck?"Вернуться к плееру. ":"Открыть плеер. ");
                if(control==null||!control.getContentDescription().toString().contains(Playback.error))
                    throw new AssertionError("missing accessible playback error");
                if(!deck){
                    TextView detail=(TextView)Smoke.find(control,"Нет связи");
                    if(detail==null)detail=(TextView)Smoke.find(control,Playback.error);
                    if(detail==null||detail.getLayout()==null||detail.getLayout().getEllipsisCount(0)!=0)
                        throw new AssertionError("network error truncated in mini player");
                }
                return frame;
            }finally{Playback.error=before;}
        }
        if(label.startsWith("player-fan")){
            String before=get("quality"),motion=get("transitions");
            try{
                put("quality",label.endsWith("-auto")?"high":label.endsWith("-balance")?"normal":
                    label.endsWith("-low")?"low":"lossless");
                put("transitions","0");
                return render("player-fan",w,h);
            }finally{
                if(m.fan!=null)m.fan.dismiss(false);
                put("quality",before);put("transitions",motion);
            }
        }
        if(label.endsWith("-noart")){
            String prior=get("covers");put("covers","0");
            try{return render(label.substring(0,label.length()-6),w,h);}
            finally{put("covers",prior);}
        }
        if(label.equals("notice")||label.equals("notice-open")||label.equals("wave-bell")){
            News.Memory keep=new News.Memory(m.news);
            String read=get("readNews"),muted=get("hideNews"),enabled=get("announcements");
            try{
                boolean open=label.endsWith("-open");
                put("readNews",open?"local-one,local-two":"");put("hideNews","");put("announcements","1");
                List<News.Entry> demo=bulletins();m.news.accept(demo);
                Bitmap frame=render(label.equals("wave-bell")?"wave-ready":"wave",w,h);
                if(demo.size()!=2||m.root.findViewWithTag("news-bell")==null||m.news.unread()==open)
                    throw new AssertionError("home bell state");
                if(!open)return frame;
                RsNews.Card card=new RsNews.Card(m,demo.get(0),0,demo.size(),false,w,h-24,()->{});
                card.measure(View.MeasureSpec.makeMeasureSpec(dp(card.width),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dp(card.room),View.MeasureSpec.AT_MOST));
                card.layout(0,0,card.getMeasuredWidth(),card.getMeasuredHeight());
                Canvas c=new Canvas(frame);c.drawColor(0xa8000000);
                c.scale((float)w/m.root.getWidth(),(float)h/m.root.getHeight());
                c.translate((dp(w)-card.getWidth())*.5f,dp(24)+(dp(h-24)-card.getHeight())*.5f);
                android.graphics.Path clip=new android.graphics.Path();
                float radius=dp(card.room<380?22:28);
                clip.addRoundRect(0,0,card.getWidth(),card.getHeight(),radius,radius,android.graphics.Path.Direction.CW);
                c.clipPath(clip);card.draw(c);
                return frame;
            }finally{
                m.news.cancelDelay();put("readNews",read);put("hideNews",muted);put("announcements",enabled);
                m.news.restore(keep);
            }
        }
        // Keep real releases in 'updates'. Use equal names and copy in a
        // second pair to see the placement of markers and line breaks.
        if("same-history".equals(label)){
            List<Updates.Release> entries=new ArrayList<>(Updates.entries);
            Updates.Release prior=Updates.next;
            String name=Updates.version;
            try{
                Updates.version="0.1.0";Updates.entries.clear();Updates.next=null;
                Updates.entries.add(new Updates.Release("0.1.0",Updates.build(),"Перемешивание и повтор доступны прямо в плеере. • Обложки остаются на месте при переходе из поиска в коллекцию. • Улучшена работа очереди."));
                Updates.entries.add(new Updates.Release("0.0.9",1,"Появилась тёмная тема."));
                Updates.entries.add(new Updates.Release("0.0.8",0,"Новый поиск."));
                return render("updates",w,h);
            }finally{
                Updates.version=name;Updates.entries.clear();Updates.entries.addAll(entries);Updates.next=prior;
            }
        }
        if(label.equals("settings-fade")){
            String before=get("fade");
            try{put("fade","6");return render(label,w,h);}finally{put("fade",before);}
        }
        if(!label.startsWith("upgrade"))return render(label,w,h);
        String oldName=Updates.version;
        List<Updates.Release> keep=new ArrayList<>(Updates.entries);
        Updates.Release prior=Updates.next;
        int previous=Updates.selected;
        boolean oldCheck=Updates.checked,oldStage=Updates.staging,oldCancel=Updates.cancellable;
        int oldProgress=Updates.percent;
        String oldPolicy=get("fullUpdate");
        try{
            String number="0.4.0";
            switch(label){
                case "upgrade-one":Updates.version="2.0.1";number="2.0.2";break;
                case "upgrade-two":Updates.version="2.0.0";number="2.1.1";break;
                case "upgrade-major":Updates.version="1.0.0";number="2.0.0";break;
                case "upgrade-ten":Updates.version="2.0.9";number="2.0.10";break;
            }
            Updates.Release release=new Updates.Release(number,Updates.build()+1,"Улучшена работа очереди. • Исправлено отображение обложек при переходе из поиска.");
            release.available=true;release.bytes=2420000;release.delta=890000;
            release.patchDigest=String.format(Locale.ROOT,"%064d",0);
            Updates.entries.add(0,release);Updates.next=release;Updates.checked=true;put("fullUpdate","0");
            boolean download=label.endsWith("-progress");
            Updates.staging=download;Updates.cancellable=download;Updates.percent=61;
            Bitmap frame=render(download?label:"upgrade",w,h);
            if(m.alpha==null||!m.alpha.loaded()||!number.equals(m.alpha.version)||!m.alpha.available)
                throw new AssertionError("incorrect version art "+number);
            if(!download){
                View apk=m.dock.findViewWithTag("release-apk");
                View patch=m.dock.findViewWithTag("release-patch");
                if(apk==null||patch==null||apk.isSelected()||!patch.isSelected()||!release.usePatch(true))
                    throw new AssertionError("patch amount or selection");
                apk.performClick();
                if(release.usePatch(true)||!release.usePatch(false)||!m.dock.findViewWithTag("release-apk").isSelected())
                    throw new AssertionError("manual APK option should not change background policy");
                m.dock.findViewWithTag("release-patch").performClick();
                if(!release.usePatch(true))throw new AssertionError("reselect patch");
            }
            return frame;
        }finally{
            Updates.version=oldName;
            Updates.entries.clear();Updates.entries.addAll(keep);Updates.next=prior;
            Updates.selected=previous;Updates.checked=oldCheck;Updates.staging=oldStage;Updates.cancellable=oldCancel;
            Updates.percent=oldProgress;put("fullUpdate",oldPolicy);
        }
    }
    /** Draw the actual dialog at its window's requested dimensions.
     * The dim alpha comes from LayoutParams, not the reference picture.
     * System decorations, IME and status messages aren't part of either app. */
    private void sheet(Canvas canvas,String name,Lyrics.Sheet words){
        android.app.Dialog dialog;
        boolean full=name.equals("lyrics-full");
        switch(name){
            case "more-tabs":
                m.root.findViewWithTag("nav-extra").performClick();
                dialog=m.options;break;
            case "add-playlist":{
                java.util.List<Browse.Entry> rows=new java.util.ArrayList<>();
                for(int i=0;i<4;i++)rows.add(new Browse.Entry("playlist",songs.get(i).id,"",titles[i],"16 треков"));
                RsInfoSheets.pick(m,current(),rows);dialog=m.options;break;
            }
            case "track-about":
                RsInfoSheets.details(m,current(),"Музыка\tATLAS\nТекст\tATLAS, LUMI\nПродюсер\tАлександр Рощин");
                dialog=m.options;break;
            case "choose-artist":{
                java.util.List<Browse.Entry> rows=new java.util.ArrayList<>();
                for(int i=0;i<3;i++)rows.add(new Browse.Entry("artist",songs.get(i).id,"",artists[i],""));
                RsInfoSheets.artists(m,rows);dialog=m.options;break;
            }
            case "save-one":
                put("saveCopies","0");
                SaveSheet.open(m,java.util.Collections.singletonList(current()),177,false);dialog=m.options;break;
            case "save-options":RsSavePanel.preferences(m);dialog=m.options;break;
            case "list-sort":put("listSort","0");RsCatalog.sort(m);dialog=m.options;break;
            case "logout":m.account();dialog=m.options;break;
            case "timer":put("timerChoice","30");m.sleep=new SleepPanel(m);dialog=m.sleep.dialog;break;
            case "quality-sheet":m.signalPanel=new SignalPanel(m);dialog=m.signalPanel.dialog;break;
            case "devices":{
                m.devices=new Devices(m);
                RsDevices view=new RsDevices(m,m.devices);
                view.show(false);view.ready(m.devices.parse("{\"active_device_id_optional\":\"desktop-1\",\"devices\":["+
                    "{\"info\":{\"device_id\":\"desktop-1\",\"title\":\"Студия\",\"type\":\"WEB_DESKTOP\"}},"+
                    "{\"info\":{\"device_id\":\"head-unit\",\"title\":\"Магнитола\",\"type\":\"ANDROID\"}}]}"));
                dialog=m.options;break;
            }
            case "list-menu":case "saved-menu":
                String origin="saved-menu".equals(name)?"downloads":"likes";
                if(!origin.equals(m.page))throw new AssertionError(name+" started on "+m.page);
                m.menu(current());dialog=m.options;
                if(dialog==null||!origin.equals(m.page))throw new AssertionError(name+" unavailable on "+m.page);
                break;
            case "player-menu":
                m.menu(current());dialog=m.options;
                if(dialog==null||!m.page.equals("player"))throw new AssertionError("player options unavailable");
                break;
            case "lyrics-full":m.showLyrics(current(),words);dialog=m.lyricsPanel;break;
            default:return;
        }
        if(dialog==null||!dialog.isShowing())throw new AssertionError("sheet did not open: "+name);
        try{
            Window window=dialog.getWindow();
            WindowManager.LayoutParams params=window.getAttributes();
            int inset=m.root.getPaddingTop(),maxW=m.root.getWidth(),maxH=m.root.getHeight();
            int width=full?maxW:params.width,height=full?maxH:params.height;
            FrameLayout panel=dialog.findViewById(android.R.id.content);
            if(height==ViewGroup.LayoutParams.WRAP_CONTENT&&width>0){
                panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(maxH-inset,View.MeasureSpec.AT_MOST));
                height=panel.getMeasuredHeight();
            }
            if(width<=0||width>maxW+2||height<=0||height>maxH)throw new AssertionError(name+" "+width+" x "+height);
            if(full)panel.setPadding(0,inset,0,0);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
            panel.layout(0,0,width,height);bindCovers(panel);
            if(!full)canvas.drawARGB(Math.round(params.dimAmount*255),0,0,0);
            else{
                android.graphics.drawable.Drawable background=window.getDecorView().getBackground();
                if(background!=null){background.setBounds(0,0,width,height);background.draw(canvas);}
            }
            canvas.save();canvas.translate((maxW-width)/2f,maxH-height);
            canvas.clipRect(0,0,width,height);panel.draw(canvas);canvas.restore();
        }finally{
            dialog.dismiss();
            if(dialog==m.options)m.options=null;
            if(dialog==m.lyricsPanel)m.lyricsPanel=null;
            if(name.equals("timer"))m.sleep=null;
            if(name.equals("quality-sheet"))m.signalPanel=null;
        }
    }
    private void sources(String label){
        List<Browse.Entry> rows=new ArrayList<>();
        if("history".equals(label)){
            for(int i=10;i>=8;i--){
                rows.add(new Browse.Entry("@day","","","2026-03-"+(i==10?"10":"0"+i),""));
                for(int j=0;j<4;j++)rows.add(new Browse.Entry("album",songs.get(j).id,"",titles[j],artists[j]));
            }
            m.browse.accept("timeline","",rows);
        }else if("biography".equals(label)){
            m.browse.accept("artistBio","ATLAS — музыкальный проект из Санкт-Петербурга. В его песнях переплетаются инди-поп и электроника. Новый альбом «Горизонт» вышел весной.",rows);
            m.stack.push("listing");
        }else{
            rows.add(new Browse.Entry("@tab","","","Треки",""));
            for(int i=0;i<8;i++)rows.add(new Browse.Entry(songs.get(i)));
            rows.add(new Browse.Entry("@tab","","","Исполнители",""));
            for(int i=0;i<8;i++)rows.add(new Browse.Entry("artist",songs.get(i).id,"",artists[i],""));
            m.browse.accept("dislikes","",rows);
            m.browse.catalogTab="muted-artists".equals(label)?1:0;
        }
    }
    private void catalog(String kind){
        List<Browse.Entry> items=new ArrayList<>();
        boolean lists=kind.equals("playlists"),artistsOnly=kind.equals("favoriteArtists"),shelf=kind.equals("shelf");
        if(!artistsOnly){
            items.add(new Browse.Entry("@tab","","",shelf?"Слушал недавно":lists?"Создал":"Избранные",""));
            if(shelf)items.add(new Browse.Entry("@tab","","","Мне нравится",""));
        }
        for(int i=0;i<8;i++){
            String type=artistsOnly?"artist":lists?"playlist":"album";
            items.add(new Browse.Entry(type,""+(i+101),"",artistsOnly?artists[i]:titles[i],
                artistsOnly?"Исполнитель":lists?"16 треков":artists[i]));
        }
        if(!shelf&&!artistsOnly)items.add(new Browse.Entry("@tab","","",lists?"Понравились":"Ожидаются",""));
        m.browse.accept(kind,"",items);
    }
    private void shelves(boolean concert){
        Landing.Memory data=new Landing.Memory(m.landing);
        Landing.Page page=new Landing.Page(concert?"concerts":"overview");page.loaded=true;
        for(int n=0;n<(concert?1:2);n++){
            Landing.Def g=new Landing.Def(concert?"Концерты для вас":n==0?"Сейчас слушают":"Исполнители","");
            g.queued=g.complete=true;
            for(int i=0;i<5;i++){
                String type=concert?"concert":n==0?"album":"artist";
                String place=concert?"2027-01-02T18:35:00+03:00":"";
                String title=concert||n==0?titles[i]:artists[i];
                String sub=concert?"Казань · 16+":n==0?artists[i]:"";
                g.items.add(Browse.Entry.from(new String[]{type,""+(i+101),place,title,sub}));
            }
            page.groups.add(g);
        }
        data.pages.put(page.key,page);m.landing.restore(data);
    }
    private void discovery(String label){
        Landing.Memory data=new Landing.Memory(m.landing);
        Landing.Page page=new Landing.Page("overview");page.loaded=true;
        if(label.equals("editorial")){
            Landing.Def single=new Landing.Def("Слушать сейчас","","ALBUM_PROMO",false,null);
            single.lanes=FeedPanes.read("release\t"+songs.get(1).id+"\tНа берегу\tТест\t\t\t34345d\tальбом\t2026-11-10\n");
            single.items.addAll(single.lanes.pages.get(0));page.groups.add(single);
            Landing.Def banner=new Landing.Def("От редакции","","EDITORIAL_PROMOTIONS",false,null);
            banner.items.add(new Browse.Entry("album",songs.get(2).id,"","Полетели","Лёд"));
            page.groups.add(banner);
        }else if(label.equals("vibes")){
            Landing.Def pair=new Landing.Def("","","LIKES_AND_HISTORY",false,null);
            pair.items.add(new Browse.Entry("jump","likes","","Нравится","122 трека","images.yandex.net/qa-favorites/%%"));
            pair.items.add(new Browse.Entry("jump","history","","История","Свет, Море","images.yandex.net/qa-history/%%"));
            page.groups.add(pair);
            Landing.Def waves=new Landing.Def("Сеты волны","","SETS_BY_WAVES",false,null);
            waves.lanes=FeedPanes.read("@tab\tНа ходу\nvibe\tactivity:run\tБег\tСет волны\t\t3d2345\tfeeeff\n"+
                "@tab\tДома\nvibe\tmood:calm\tВечер\tСет волны\t\t3d2345\tffffff\n");
            waves.items.addAll(waves.lanes.pages.get(0));page.groups.add(waves);
            Landing.Def mixes=new Landing.Def("Подборки музыки","","MIXES_MUSIC",false,null);
            for(int i=0;i<5;i++)mixes.items.add(new Browse.Entry("album",songs.get(i).id,"",titles[i],artists[i]));
            page.groups.add(mixes);
        }else{
            Landing.Def releases=new Landing.Def("Новые релизы","","NEW_RELEASES",false,null);
            releases.lanes=FeedPanes.read("release\t"+songs.get(2).id+"\tПолетели\tЛёд\t\t\t462450\tсингл\t2026-10-29T21:00:00+00:00\n"+
                "release\t"+songs.get(1).id+"\tНа берегу\tТест\t\t\t34345d\tальбом\t2026-11-10\n");
            releases.items.addAll(releases.lanes.pages.get(0));page.groups.add(releases);
            Landing.Def styles=new Landing.Def("В стиле","","IN_STYLE",false,null);
            styles.lanes=FeedPanes.read("@tab\tРок\nalbum\t101\t\tЮность\tATLAS\n@tab\tДжаз\nalbum\t102\t\tПервый свет\tАрка\n");
            styles.items.addAll(styles.lanes.pages.get(0));page.groups.add(styles);
        }
        for(Landing.Def g:page.groups)g.queued=g.complete=true;
        data.pages.put(page.key,page);m.landing.restore(data);
    }
    private void searchState(String name){
        m.catalog.reset();m.searchPanel.reset();m.query="";m.matches.clear();
        if(name.equals("search-start")){
            put("private","0");
            m.catalog.suggestions("",java.util.Arrays.asList("Что слушают зимой","Песни на повторе","Для пробежки"));
            Landing.Memory data=new Landing.Memory(m.landing);
            Landing.Page page=new Landing.Page("search");page.loaded=true;
            page.tabs.addAll(java.util.Arrays.asList("Музыка","Тренды","Книги"));
            Landing.Def g=new Landing.Def("Сейчас слушают","searchResults");
            g.queued=g.complete=true;
            for(int i=0;i<5;i++)g.items.add(new Browse.Entry("album",songs.get(i).id,"",titles[i],artists[i]));
            page.groups.add(g);data.pages.put("search",page);m.landing.restore(data);return;
        }
        // Search merges recent plays with the supplied results. "Зеркала"
        // can already be in the fixture history, even after a library reset.
        boolean blank=name.equals("search-blank");
        m.query=blank?"Лунный маяк":"Зеркала";m.searchPanel.pages=1;m.searchPanel.next=1;
        if(blank)return;
        m.matches.addAll(songs.subList(0,2));
        StringBuilder rows=new StringBuilder("@section\tИсполнители\n");
        for(int i=0;i<4;i++)rows.append("artist\t").append(songs.get(i).id).append("\t\t").append(artists[i]).append("\t\n");
        rows.append("@section\tАльбомы\n");
        for(int i=0;i<4;i++)rows.append("album\t").append(songs.get(i).id).append("\t\t").append(titles[i]).append("\t").append(artists[i]).append("\n");
        m.searchPanel.sections=rows.toString();
    }
    private Bitmap render(String requestedLabel,int w,int h){
        boolean offset=requestedLabel.endsWith("-offset");
        String label=offset?requestedLabel.substring(0,requestedLabel.length()-7):requestedLabel;
        width=w;height=h;bright=label.equals("player-bright");
        int inset=24;
        m.transitions.stop();m.root.setPadding(0,dp(inset),0,0);
        measure();
        if(label.equals("login")||label.equals("startup")){
            put("theme","dark");put("amoled","0");put("motion","0");Art.theme();
            Runnable stop=()->{throw new AssertionError("no authorisation from a visual test");};
            FrameLayout panel=new RsLogin(m).content(label.equals("startup"),false,"","ABCD-1234",stop,stop,stop,stop);
            panel.setPadding(0,dp(inset),0,0);
            panel.measure(View.MeasureSpec.makeMeasureSpec(dp(w),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(h),View.MeasureSpec.EXACTLY));
            panel.layout(0,0,dp(w),dp(h));
            Bitmap frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(frame);c.drawColor(Color.BLACK);
            c.scale((float)w/panel.getWidth(),(float)h/panel.getHeight());panel.draw(c);
            return frame;
        }
        m.stack.clear();
        boolean light=label.endsWith("-light")||label.equals("files");
        if(!m.news.available())put("announcements","releaseSettings".equals(label)?"1":"0");
        put("theme",light?"light":"dark");put("equalizer",label.equals("equalizer-on")?"1":"0");
        put("amoled",label.endsWith("-oled")?"1":"0");
        String page=label.replace("-dark","").replace("-light","").replace("-oled","");
        switch(page){
            case "wave":case "wave-new":case "wave-ready":case "wave-wait":case "long":page="home";break;
            case "editorial":case "vibes":case "release-cards":page="overview";break;
            case "collection-month":{
                page="collection";m.rsLibrary.begin();
                java.util.List<Browse.Entry> entries=new java.util.ArrayList<>();
                for(int i=0;i<5;i++)entries.add(new Browse.Entry("artist",songs.get(i).id,"",artists[i],(i+1)+" · 3 часа"));
                m.rsLibrary.remember("topArtists",entries);
                break;
            }
            case "search-blank":case "search-results":case "search-start":searchState(label);page="search";break;
            case "files":case "minilong":case "saved-menu":page="downloads";break;
            case "list-menu":page="likes";break;
            case "settings-fade":case "settings-playback":page="soundPrefs";break;
            case "settings-downloads":page="filePrefs";break;
            case "settings-recommend":page="tastePrefs";break;
            case "settings-appearance":page="appearance";break;
            case "lyrics-full":case "player-menu":case "devices":case "quality-sheet":case "timer":
            case "player-fan":case "player-scroll":case "player-credit":
            case "lyrics-inline":case "player-modes":case "player-long":case "player-paused":case "player-bright":page="player";break;
            case "equalizer-on":page="equalizer";break;
            case "list-sort":catalog("playlists");page="browse";break;
            case "logout":page="profile";break;
            case "save-options":page="settings";break;
            case "more-tabs":case "add-playlist":case "track-about":case "choose-artist":case "save-one":page="likes";break;
            case "dislikes":case "muted-artists":case "history":case "biography":sources(label);page="browse";break;
            case "albums-grid":case "artists-grid":case "playlists":case "bookshelf":
                catalog(page.equals("albums-grid")?"favoriteAlbums":page.equals("artists-grid")?"favoriteArtists":
                    page.equals("playlists")?"playlists":"shelf");page="browse";break;
            case "cache":page="storage";break;
            case "upgrade":case "upgrade-progress":page="updates";break;
            case "logs":case "logs-issue":page="journal";break;
        }
        if(label.equals("opt")||label.equals("opt-oled")){
            put("limit","1");put("fps","45");put("eco","1");put("saveArt","1");put("saveMotion","1");put("motion","1");
        }else{put("limit","0");put("eco","0");put("motion","0");}
        boolean single=label.equals("album-single");
        boolean album=single||label.equals("album"),list=label.equals("playlist"),podcast=label.startsWith("podcast");
        boolean artist=label.equals("artist");
        if(artist){
            page="listing";Browse b=m.browse;
            results.clear();results.addAll(songs.subList(0,5));
            b.record=null;b.entity="artist";b.entityId="105";b.owner="";
            b.title=m.heading="ATLAS";
            b.artist=new ArtistPage.Data(b.entityId,b.title,results);
            b.artist.profile=new Browse.Entry("artist",b.entityId,"843152","ATLAS","1 234 567 за месяц");
            b.artist.likeCount="62 462";
            RsFavorites.remember("artist",b.entityId,"",false);
            for(Landing.Def def:b.artist.blocks)def.complete=true;
        }else if(album||list||podcast){
            page="listing";Browse b=m.browse;
            results.clear();results.addAll(single?songs.subList(0,1):songs);
            b.artist=null;b.entity=list?"sharedList":"album";b.entityId="205";b.owner="99321";
            b.title=m.heading=podcast?"Между звёзд":list?"С ночи до утра":"Горизонт";
            String type=podcast?"Подкаст":list?"Плейлист":single?"Сингл":"Альбом";
            b.record=new RecordCard(new String[]{"@record",b.title,type,type+" · 2026","ATLAS",list?"":"105","","Космос и его звуки.","Издатели: Студия, Орбита","Возрастное ограничение: 18+"});
            b.record.showAbout=label.endsWith("-about");
        }else{m.browse.record=null;m.browse.artist=null;m.browse.entity="";results.clear();}
        m.issuesOnly="logs-issue".equals(label);
        Track a=songs.get(0);
        if(bright)a=new Track(a.id,a.title,a.artist,a.source,"",a.format,a.ms,a.albumId,a.artistId,a.type,"",-1,0,"ffffff||avatars.yandex.net/test/%%|");
        if(label.contains("long"))a=new Track(a.id,"Незаметно исчезающие воспоминания о лете",
            "Луна, Слушатель, LUMI, Beyoncé · Una noche más",a.source,"",a.format,a.ms,a.albumId,a.artistId,a.type,"",-1,1,a.style);
        else if("wave".equals(label))a=new Track(a.id,a.title,a.artist,a.source,"",a.format,a.ms,a.albumId,a.artistId,a.type,"",-1,1,a.style);
        put("elapsed",label.startsWith("wave-ready")||label.equals("wave-wait")?"0":
            label.equals("player-long")||label.equals("minilong")?"177000":"76000");
        queue.set(0,a);index=label.equals("wave-new")?-1:0;
        boolean inline=label.startsWith("lyrics-"),modes="player-modes".equals(label);
        Lyrics.Sheet words=null;
        if(inline){
            String[] lines="На другом берегу|Погасли фонари|Не спит наш город|Звёзды за нами|Оглянись|Мы увидим рассвет|Без лишних слов|Наш путь домой|Снова рядом".split("\\|");
            words=new Lyrics.Sheet();
            for(int i=0;i<lines.length;i++)words.lines.add(new Lyrics.Cue(lines[i],i*30000));
        }
        m.words.restore(new RsInlineLyrics.Memory(a,words,on("plainLyrics")));
        // The unliked example must not reorder the next Collection preview.
        if(modes)likes.remove(a.id);
        else if(!likes.contains(a.id)){
            likes.clear();
            for(Track song:songs)likes.add(song.id);
        }
        put("shuffle",modes?"1":"0");put("repeat",modes?"one":"off");Playback.sleepEnd=modes;
        if("quality".equals(page)||"quality-sheet".equals(label)||"wave".equals(label)){
            Deck currentSource=new Deck(null,a,0);
            currentSource.label="FLAC · 44,1 кГц · ≈ 1030 кбит/с";
            currentSource.medium="wave".equals(label)?"stream":"cache";currentSource.channels=2;currentSource.bits=24;currentSource.measured=true;
            Playback.remember(currentSource);
        }else Playback.remember(null);
        boolean catalogue=page.equals("overview")||page.equals("concerts");
        put("tabs",catalogue?"home,overview,concerts,collection,likes":
            label.startsWith("wave-ready")||label.equals("wave-wait")?"likes,home,collection":"");
        if(label.equals("more-tabs"))put("tabs","home,overview,concerts,collection,likes,playlists,favoriteAlbums,history,favoriteArtists,blocked");
        if(label.equals("editorial")||label.equals("vibes")||label.equals("release-cards"))discovery(label);
        else if(catalogue)shelves(page.equals("concerts"));
        m.tab=catalogue?page:page.equals("home")?"home":"likes";m.page=page;
        m.positions.clear();m.offsets.clear();m.scroll.scrollTo(0,0);
        boolean checked=Updates.checked;
        if(label.equals("updates"))Updates.checked=true;
        try{m.navigation.settle();m.draw();m.transitions.stop();}
        finally{Updates.checked=checked;}
        if("journal".equals(page)){
            m.prefPanel.bindLog(2400000,m.issuesOnly?
                journalLabels("16:03:18 api_error tracks 429\n16:02:24 frames_slow player 131\n"):
                "16:03:17   Плеер · Пауза\n16:03:12   Медиатека · Обновлён список\n16:03:10   Обложки · Загрузка из кэша");
        }
        if("home".equals(page)&&m.wheel.carousel!=null&&!label.equals("wave-wait"))m.wheel.carousel.bind(stations,false);
        measure();measure();
        if(label.startsWith("settings-")&&!light&&m.body.getChildCount()==0)throw new AssertionError("empty settings section: "+label);
        if(inline){m.words.sync();measure();if(!m.words.onCover())throw new AssertionError("lyrics not shown");}
        if(m.search!=null){m.search.requestFocus();m.search.setCursorVisible(false);measure();}
        if(label.equals("search-blank")){
            View empty=Smoke.find(m.list,"По запросу «"+m.query+"» ничего не нашлось");
            if(!m.visible.isEmpty()||empty==null||empty.getHeight()==0||!m.query.contentEquals(m.search.getText()))
                throw new AssertionError("missing empty search result");
        }
        if(label.equals("logs-issue")){
            TextView rows=m.body.findViewWithTag("rs-journal-preview");
            View filter=Smoke.described(m.body,"Проблемы");
            if(filter==null||!filter.isSelected()||rows==null||!rows.getText().toString().contains("HTTP 429")
                    ||!rows.getText().toString().contains("131 мс"))throw new AssertionError("missing journal issues");
            // ScrollView clamps to the measured end, including wrapped rows.
            m.scroll.scrollTo(0,m.body.getHeight());
            Rect data=new Rect(),window=new Rect();
            rows.getDrawingRect(data);m.scroll.offsetDescendantRectToMyCoords(rows,data);
            m.scroll.getDrawingRect(window);
            if(m.scroll.canScrollVertically(-1))window.top+=dp(19);
            if(data.isEmpty()||!window.contains(data))throw new AssertionError("journal rows clipped: "+data+" in "+window);
        }
        if(page.equals("home")||page.equals("updates")||page.equals("listing")){
            View last=m.chrome.getChildAt(m.chrome.getChildCount()-1);
            int bottom=m.chrome.getHeight()-m.chrome.getPaddingBottom();
            if(Math.abs(last.getBottom()-bottom)>1)
                throw new AssertionError("bottom bar moved with the top inset: "+label+" "+last.getBottom()+" / "+bottom);
        }
        if(w>=600&&w>h&&h>=320&&h<=480&&"listing".equals(page)){
            View play=m.body.findViewWithTag("entity-listen");
            if(play==null)throw new AssertionError("no main action: "+label);
            Rect r=new Rect();
            play.getDrawingRect(r);m.root.offsetDescendantRectToMyCoords(play,r);
            View viewport=m.list==null?m.scroll:m.list;
            Rect visible=new Rect();
            viewport.getDrawingRect(visible);m.root.offsetDescendantRectToMyCoords(viewport,visible);
            if(!visible.contains(r)||r.height()<dp(44)||r.width()<dp(44))
                throw new AssertionError("main action clipped: "+label+" "+w+"x"+h+" "+r+" in "+visible);
        }
        if(artist&&(!m.browse.hasArtist()||m.entityHero==null))throw new AssertionError("artist missing");
        if(!artist&&"listing".equals(page)){
            if(m.entityHero==null||m.browse.record==null||m.browse.record.showAbout!=(m.list==null))throw new AssertionError("album header or track list");
            if(podcast&&m.body.findViewWithTag("series-content")==null)throw new AssertionError("missing podcast tabs");
        }
        if(("player".equals(page)||m.immersiveQueue())&&w>=320){
            View source=Smoke.described(m.header,"Открыть источник · ");
            View quality=Smoke.described(m.header,"Качество звука · ");
            if(source==null||quality==null)throw new AssertionError("missing player header action");
            Rect sourceRect=new Rect(),qualityRect=new Rect();
            source.getDrawingRect(sourceRect);m.header.offsetDescendantRectToMyCoords(source,sourceRect);
            quality.getDrawingRect(qualityRect);m.header.offsetDescendantRectToMyCoords(quality,qualityRect);
            if(Math.min(sourceRect.height(),qualityRect.height())<dp(32)||Math.min(sourceRect.width(),qualityRect.width())<dp(44)||Rect.intersects(sourceRect,qualityRect))
                throw new AssertionError("player header tap geometry "+label+" "+sourceRect+" "+qualityRect);
        }
        if("player".equals(page)&&!inline&&m.albumArt==null)throw new AssertionError("missing artwork");
        if("home".equals(page)&&w>=320){
            RsStations rail=m.wheel.carousel;
            if(rail==null||rail.slots()<5||rail.slots()>24)throw new AssertionError("station slots");
            if(w==390&&Math.abs(rail.position()-1)>.05f)throw new AssertionError("station offset "+rail.position());
        }
        if(offset){
            if(m.list!=null)m.list.scrollListBy(dp(116));else m.scroll.scrollTo(0,dp(116));
            measure();
            if(label.startsWith("likes")&&(m.list==null||!(m.list.getForeground() instanceof ScrollShade)
                    ||!m.list.canScrollVertically(-1)))throw new AssertionError("likes fade missing on scroll");
        }
        bindCovers(m.root);
        if(label.equals("player-fan")){
            View trigger=Smoke.described(m.body,"Качество звука");
            if(trigger==null||!trigger.performClick()||m.fan==null)throw new AssertionError("quality fan not shown");
            measure();measure();
            Rect[] rects=new Rect[4];
            for(int i=0;i<4;i++){
                View target=m.fan.getChildAt(i);
                Rect bounds=rects[i]=new Rect(target.getLeft(),target.getTop(),target.getRight(),target.getBottom());
                if(bounds.left<0||bounds.top<0||bounds.right>m.fan.getWidth()||bounds.bottom>m.fan.getHeight()
                        ||bounds.height()<dp(47)||i>0&&bounds.top<=rects[0].top)
                    throw new AssertionError("quality fan bounds "+i+" "+bounds);
                for(int j=0;j<i;j++)if(Rect.intersects(rects[j],bounds))throw new AssertionError("quality fan overlap "+i+" "+j);
            }
        }
        if(label.equals("player-scroll")||label.equals("player-credit")){
            View address=Smoke.described(m.root,"Моя волна по треку");
            if(!(address instanceof ViewGroup))throw new AssertionError("track station missing");
            ViewGroup station=(ViewGroup)address;
            View tail=station.getChildAt(station.getChildCount()-1);
            if(!(tail instanceof CoverView))throw new AssertionError("station thumbnail slot missing");
            ImageView photo=(ImageView)tail;
            // Deliver the main cover late. Its thumbnail must match it without
            // another request, including tracks with a missing initial URL.
            ((ImageView)m.albumArt).setImageBitmap(covers[1]);
            if(!(photo.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)||
                ((android.graphics.drawable.BitmapDrawable)photo.getDrawable()).getBitmap()!=covers[1])
                throw new AssertionError("stale track station thumbnail");
            ((CoverView)photo).resetBinding();
            if(photo.getImageAlpha()!=255)throw new AssertionError("invisible station thumbnail");
            View credit=Smoke.described(m.root,"Исполнитель · ");
            if(credit==null||credit.getForeground()!=null)throw new AssertionError("wrong artist feedback");
            if(label.equals("player-credit"))credit.setPressed(true);
            if(label.equals("player-scroll")){
                m.scroll.scrollTo(0,dp(110));
                if(m.scroll.getScrollY()==0)throw new AssertionError("player did not scroll");
                if(m.header.getBackground()!=null)throw new AssertionError("solid bar over backdrop");
            }
        }
        Bitmap frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(frame);
        canvas.scale((float)w/m.root.getWidth(),(float)h/m.root.getHeight());
        if(label.equals("updates"))Updates.checked=true;
        try{m.root.draw(canvas);sheet(canvas,label,words);}
        finally{Updates.checked=checked;}
        return frame;
    }
}
