package app.local.yandexmusicbld;

import android.graphics.*;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Mobile RS wave. Blood calculates the anchors in safe, density independent
 * coordinates. The album, text and control slots never wait for the network. */
final class RsHome {
    private final Main m;
    private final Track song;
    private final boolean playing,started,online;
    private FrameLayout stage;
    private int w,h,col,left,edge,art,size,track;
    RsHome(Main host){
        m=host;song=current();playing=Playback.playing();
        online=Net.signed()&&!on("offline");
        started=song!=null&&(Playback.self!=null||Playback.elapsed()>0);
    }
    void render(String caption){
        w=m.contentWidth();
        String[] parts=call("rsWave","width",w,"height",m.viewport(true)-(m.sideNav()?0:64),
            "current",started?1:0).split("\t");
        h=Integer.parseInt(parts[0]);left=Integer.parseInt(parts[1]);col=Integer.parseInt(parts[2]);
        edge=Integer.parseInt(parts[3]);art=Integer.parseInt(parts[4]);size=Integer.parseInt(parts[5]);track=Integer.parseInt(parts[6]);
        int name=Integer.parseInt(parts[7]),height=Integer.parseInt(parts[8]),wheelX=Integer.parseInt(parts[11]);
        boolean wide=wheelX>0;
        m.header.setVisibility(View.GONE);
        m.scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        stage=m.add(m.body,new FrameLayout(m),F,h);
        m.waveSurface=m.layer(stage,new WaveSurface(m,false,wide),F,F,0,0,0);
        String header=started?"Моя волна":"Музыка BLD";
        int room=Math.max(112,w-114);
        TextView top=label(header,started?21:32,800,ACCENT,room,44,(w-room)/2,4,started?16:21);
        if(online)m.hit(top,"tuner","Настроить Мою волну");
        m.layer(stage,m.icon("profile","profile","Профиль",WHITE,22),48,48,0,4,2);
        m.layer(stage,m.icon("search","search","Поиск",WHITE,24),48,48,0,w-52,2);
        if(height>=24){
            boolean headline=!started||song.artist.isEmpty();
            String text=headline?"Моя волна":song.artist;
            float fs=Math.min(headline?62:56,Math.min(height*.9f,col/(headline?6.4f:4.7f)));
            TextView title=label(text,fs,820,WHITE,col-(headline?4:32),height,left+(headline?2:16),name,19);
            title.setShadowLayer(dp(22),0,dp(2),0x65000000);
            title.setLetterSpacing(-.038f);title.getPaint().setFakeBoldText(true);
            if(!headline&&online&&!song.artistId.isEmpty())m.hit(title,"currentArtist","Исполнитель · "+text);
            else if(online)m.hit(title,"tuner","Настроить Мою волну");
            int ph=track-148;
            if(!headline&&ph>=size*2&&Artwork.visible()&&!song.look(3).isEmpty()){
                int pw=Math.min(col-48,Math.round(ph*1.12f));
                ImageView portrait=m.layer(stage,new ImageView(m){
                    @Override public void setImageBitmap(Bitmap bmp){
                        super.setImageBitmap(bmp);if(bmp==null)return;
                        FrameLayout.LayoutParams slot=(FrameLayout.LayoutParams)title.getLayoutParams();
                        slot.topMargin=dp(66);title.setLayoutParams(slot);
                        setVisibility(VISIBLE);
                    }
                },pw,ph,0,left+(col-pw)/2,136);
                portrait.setVisibility(View.INVISIBLE);
                Artwork.card(portrait,song.look(3).replace("%%","orig"),Math.min(800,dp(ph)),false);
                portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);portrait.setBackground(null);
                if(online&&!song.artistId.isEmpty())m.hit(portrait,"currentArtist","Исполнитель · "+text);
            }
        }
        int cx=left+(col-size)/2;
        if(started){
            if(Artwork.visible()){
                FrameLayout mount=m.layer(stage,new FrameLayout(m),size,size,0,cx,art);
                ImageView image=m.layer(mount,new CoverView(m),F,F,0,0,0);
                m.artwork(image,song,Math.min(450,dp(size*1.35f)));
                image.setBackground(rounded(0x2611101a,dp(Math.min(22,size/4))));image.setClipToOutline(true);
                mount.setForeground(panel(0,Math.min(22,size/4),0x24ffffff));
                songGesture(mount,"Открыть плеер. "+song.title);
            }else{
                Art sound=m.layer(stage,new Art(m,"wave",ACCENT,44),size,size,0,cx,art);
                songGesture(sound,"Открыть плеер. "+song.title);
            }
        }else play(cx,art,size);
        now(caption);
        if("yes".equals(parts[10])&&song!=null)quality();
        int y=Integer.parseInt(parts[12]),railH=Integer.parseInt(parts[13]);
        if(online)m.wheel.rs(stage,wheelX,y,w-wheelX,railH);
        else localCards(wheelX,y,w-wheelX,railH);
    }
    private TextView label(String name,float size,int weight,int color,int width,int height,int x,int y,int min){
        TextView title=m.layer(stage,m.one(name,size,weight,color),width,height,0,x,y);
        if(size>32){android.graphics.Typeface font=RsResources.type(weight,true);if(font!=null)title.setTypeface(font);}
        title.setGravity(Gravity.CENTER);
        if(size>min)title.setAutoSizeTextTypeUniformWithConfiguration(min,Math.round(size),1,TypedValue.COMPLEX_UNIT_DIP);
        return title;
    }
    private void play(int x,int y,int side){
        String action=song==null&&!Net.signed()&&library.isEmpty()?"login":"play";
        Art button=m.layer(stage,m.icon(playing?"pause":"play",action,playing?"Пауза":"Играть",ON_ACCENT,
            Math.max(23,(int)(side*.53f))),side,side,0,x,y);
        button.setBackground(rounded(ACCENT,dp(side/2f)));button.setClipToOutline(true);
    }
    private void now(String caption){
        int x=left+edge,width=col-2*edge;
        String action=song!=null?"player":online?"tuner":!library.isEmpty()?"mix":"import";
        if(started){play(x,track,56);x+=62;width-=124;}
        FrameLayout surface=m.layer(stage,new FrameLayout(m),width,56,0,x,track);
        surface.setBackground(panel(0xb228222b,28,started?0x24ffffff:0x0affffff));surface.setClipToOutline(true);
        if(!started&&song!=null){
            ImageView image=m.layer(surface,new CoverView(m),40,40,Gravity.LEFT|Gravity.CENTER_VERTICAL,8,0);
            m.artwork(image,song,130);
        }
        if(song==null){
            m.layer(surface,new Art(m,online?"settings":"music",WHITE,22),48,56,0,0,0);
            m.layer(surface,new Art(m,online?"right":action.equals("mix")?"shuffle":"plus",WHITE,20),48,56,0,width-48,0);
        }
        int margin=started?8:48;
        TrackName text=m.layer(surface,new TrackName(m,started?17:16,800,WHITE,true),Math.max(1,width-2*margin),F,0,margin,0);
        text.song(song,caption);
        if(song!=null){
            songGesture(text,"Открыть плеер. "+song.title);
            if(started){
                m.strip=m.layer(surface,new SeekStrip(m),F,3,Gravity.BOTTOM,0,0);
                Art heart=m.layer(stage,m.heart(true),56,56,0,left+col-edge-56,track);
                heart.setBackground(panel(0xb228222b,28,0x24ffffff));heart.setClipToOutline(true);
            }else{
                View area=m.layer(surface,new View(m),48,56,0,0,0);
                songGesture(area,"Открыть плеер. "+song.title);
                m.layer(surface,m.heart(true),48,56,0,width-48,0);
            }
        }else m.hit(surface,action,caption);
    }
    private void songGesture(View view,String label){
        m.hit(view,"player",label);
        Gestures drag=new Gestures(m);
        view.setOnTouchListener((v,e)->{
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:drag.start(e,false);break;
                case MotionEvent.ACTION_CANCEL:drag.end(e,"art");break;
                case MotionEvent.ACTION_UP:
                    String action=drag.end(e,"art");
                    if(!action.equals("tap")){
                        v.setPressed(false);
                        if(song==current()&&(action.equals("prev")||action.equals("next")))m.act(action);
                        return true;
                    }
                    break;
                default:drag.move(e);
            }
            return false;
        });
    }
    static String signal(Track t){
        String format=Playback.signal(t).split("\n",2)[0];
        String[] parts=format.split(" · ");
        if(parts.length==0||parts[0].isEmpty()||parts[0].startsWith("Формат пока")||parts[0].startsWith("save:"))return "";
        for(String element:parts)if(element.endsWith(" кГц"))return parts[0]+" · "+element;
        return parts[0];
    }
    private void quality(){
        String fmt=signal(song);if(fmt.isEmpty())return;
        TextView text=m.one(fmt,13,750,WHITE);
        int width=Math.min(col-32,Math.round(text.getPaint().measureText(fmt)/m.getResources().getDisplayMetrics().density)+55);
        LinearLayout row=m.layer(stage,m.row(),width,30,0,left+(col-width)/2,track+67);
        row.setGravity(Gravity.CENTER);row.setBackground(panel(0x99110f18,16,0x24ffffff));
        m.add(row,new Art(m,"wave",ACCENT,16),21,26);
        m.add(row,text,W,26);m.add(row,new Art(m,"right",DIM,11),15,23);
        m.hit(row,"signalInfo","Качество звука · "+fmt);
    }
    private void localCards(int x,int y,int width,int height){
        String[] captions=Net.signed()?new String[]{"Скачанные","На устройстве","Коллекция"}:
            new String[]{"Войти в Яндекс","На устройстве","Коллекция"};
        String[] actions={Net.signed()?"downloads":"login",library.deviceCount()>0?"local":"import","collection"};
        String[] glyphs={Net.signed()?"download":"profile","music","collection"};
        int[] hues={0xff354b9d,0xffbd162c,0xff6224bd};
        for(int i=0;i<3;i++){
            int side=(i+1)*width/3-i*width/3;
            LinearLayout tile=m.layer(stage,Wheel.artTile(m,side,height,hues[i],captions[i],null,glyphs[i],false),
                side,height,0,x+i*width/3,y);
            m.hit(tile,actions[i],captions[i]);
            Gestures.protect(tile);
        }
    }
}
