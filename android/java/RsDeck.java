package app.local.yandexmusicbld;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** RS player surface. Size and placement are computed in design.blood.
 * Coordinates are relative to the safe viewport, not the physical display. */
final class RsDeck {
    private final Main m;
    private static final int SECONDARY=0xd6ffffff;
    private final int headerHeight;
    private FrameLayout stage,lyrics;
    private View cover;
    private CoverView stationCover;
    private LinearLayout stationButton;
    private TextView stationName;
    private String stationLabel,origin,privateSession;
    private boolean wave,online,hiddenArtwork;
    private Art check,menu;
    private TrackName song;
    private Credit credit;
    private Track showing;
    private int artX,artY,artSize;
    private Art lyricAction,timerAction;
    private GradientDrawable lyricFill,timerFill;
    private android.animation.ValueAnimator mediaChange;
    private float textAmount;
    private int edge,left,width,cx,cy,cw,seek,mid,tools,play,inset,skip;
    private boolean snug,tiny;
    private FrameLayout stack;
    private View mini;
    private boolean miniShown;
    private int threshold;
    int bodyWidth(){return width;}
    // Protect the playlist heading when the listener reaches the bottom
    // of the player. Reserve the toolbar, three actions, the mini-player
    // and room for the fading edge. Keep touch targets on short displays.
    int playlistStep(int count){
        int available=m.viewport(true)-headerHeight-52-24-3*54-90-18;
        return Math.max(66,Math.min(96,available/Math.max(1,Math.min(3,count))));
    }
    int side(){return edge;}
    boolean split(){return cw<width;}
    // Both the player and queue scroll over a stationary, full-height
    // backdrop. Fade the content itself so the toolbar has no hard seam.
    void featherEdges(View content){
        if(content instanceof AbsListView)((AbsListView)content).setCacheColorHint(Color.TRANSPARENT);
        content.setVerticalFadingEdgeEnabled(true);
        content.setFadingEdgeLength(dp(headerHeight==48?18:26));
    }
    void overlay(FrameLayout target){
        stack=target;
        if(current()!=null)featherEdges(m.scroll);
        scrolled(m.scroll.getScrollY());
    }
    void scrolled(int y){
        if(stack==null||current()==null)return;
        boolean reveal=y>threshold;
        if(!reveal&&mini==null)return;
        if(mini==null){
            int span=Math.min(m.contentWidth()-32,680);
            mini=m.layer(stack,RsMini.build(m,span,true),span,64,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,0);
            // Children handle buttons and swipes first. Keep uncovered
            // padding from activating a playlist underneath this overlay.
            mini.setOnTouchListener((v,event)->true);
            ((FrameLayout.LayoutParams)mini.getLayoutParams()).bottomMargin=dp(12);
            mini.setVisibility(View.GONE);
        }
        if(reveal==miniShown)return;
        miniShown=reveal;
        mini.animate().cancel();
        if(!RsStrip.effects()){
            mini.setAlpha(1f);mini.setTranslationY(0);
            mini.setVisibility(reveal?View.VISIBLE:View.GONE);return;
        }
        if(reveal){
            if(mini.getVisibility()!=View.VISIBLE){
                mini.setAlpha(0f);mini.setTranslationY(dp(9));mini.setVisibility(View.VISIBLE);
            }
            mini.animate().alpha(1).translationY(0).setDuration(210).setInterpolator(RsStrip.EASE).start();
        }else mini.animate().alpha(0).translationY(dp(9)).setDuration(145).setInterpolator(RsMotion.RETURN)
            .withEndAction(()->{if(!miniShown)mini.setVisibility(View.GONE);}).start();
    }
    RsDeck(Main host){
        m=host;
        // Put both destinations side by side on short, wide displays.
        // On a phone the two rows share 64 dp above the album art.
        headerHeight=headerHeight(m.contentWidth(),m.viewport(true));
    }
    static int headerHeight(int width,int height){return width>=440&&width>height?48:64;}
    static int buttonWidth(int width){return Math.max(33,Math.min(48,(width-122)/4));}
    private static int mix(int a,int b,float f){
        return Color.rgb(Math.round(Color.red(a)*f+Color.red(b)*(1-f)),
            Math.round(Color.green(a)*f+Color.green(b)*(1-f)),
            Math.round(Color.blue(a)*f+Color.blue(b)*(1-f)));
    }
    private static int tone(Track track){
        int avg=0xff1f1f1f;
        String tint=track.look(0);
        if(tint.length()==6)try{avg=Color.parseColor("#"+tint);}catch(IllegalArgumentException ignored){}
        float hi=Math.max(1,Math.max(Color.red(avg),Math.max(Color.green(avg),Color.blue(avg))));
        return mix(avg,0xff100e17,Math.min(.58f,84/hi));
    }
    static Drawable slope(Track track,int queueY){
        if(on("amoled"))return new ColorDrawable(Color.BLACK);
        int color=tone(track);
        return new Slope(queueY<0?color:mix(color,Color.BLACK,1/1.32f),queueY);
    }
    /** Keep the diagonal gradient in lyrics. The queue's flat toolbar
     * must meet the first colour across the full width, even in landscape. */
    private static final class Slope extends Drawable {
        private final Paint paint=new Paint(Paint.DITHER_FLAG);
        private final int first,top;
        Slope(int color,int start){first=color;top=start;}
        @Override protected void onBoundsChange(Rect b){
            if(top>=0){
                int y=b.top+top;
                paint.setShader(new LinearGradient(0,y,0,Math.max(y+1,b.bottom),
                    first,0xff100e14,Shader.TileMode.CLAMP));
                return;
            }
            float along=.17364818f,down=.98480775f;
            float length=Math.max(1,b.width()*along+b.height()*down);
            paint.setShader(new LinearGradient(b.left,b.top,b.left+length*along,
                b.top+length*down,first,0xff100e14,Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c){c.drawRect(getBounds(),paint);}
        @Override public void setAlpha(int a){paint.setAlpha(a);invalidateSelf();}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);invalidateSelf();}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    private PlayerBackdrop field;
    void header(String title){
        if(m.immersiveQueue())m.root.setBackground(slope(current(),m.root.getPaddingTop()+dp(headerHeight)));
        else{
            Drawable existing=m.root.getBackground();
            field=existing instanceof PlayerBackdrop?(PlayerBackdrop)existing:new PlayerBackdrop();
            field.select(current().id,tone(current()),on("amoled"),Artwork.visible());
            if(field!=existing)m.root.setBackground(field);
        }
        LinearLayout row=m.header;
        row.getLayoutParams().height=dp(headerHeight);
        m.inset(row,0,0);
        int side=buttonWidth(m.contentWidth());
        boolean queuePage=m.immersiveQueue();
        m.add(row,m.icon("collapse","back",queuePage?"Свернуть очередь":"Свернуть плеер",WHITE,22),side,48);
        m.add(row,m.icon("share","shareTrack","Поделиться треком",WHITE,20),side,48);
        boolean selfLink=queuePage&&"open\tqueue".equals(m.ask("event","openSource"));
        headerLabels(m,row,m.contentWidth(),side,headerHeight==48,title,selfLink,null);
        m.add(row,m.icon("devices","devices","Устройства",WHITE,21),side,48);
        m.add(row,m.icon("queue",queuePage?"back":"queue",queuePage?"Свернуть очередь":"Очередь",queuePage?ACCENT:WHITE,22),side,48);
    }
    // Player, queue and lyrics share the same slots. Expanding a lyric
    // must not move either the toolbar buttons or the source caption.
    static void headerLabels(Main m,LinearLayout row,int width,int side,boolean inline,
                             String title,boolean selfLink,Lyrics lyrics){
        LinearLayout label=m.add(row,inline?m.row():m.col(),0,F,1);
        label.setGravity(Gravity.CENTER);
        int room=width-side*4;
        if(inline)m.inset(label,Math.max(0,(room-412)/2),0);
        TextView name=m.add(label,m.one(selfLink?"Очередь":title,14,550,0xe6ffffff),inline?0:F,inline?F:32,inline?1:0);
        name.setGravity(Gravity.CENTER);
        if(inline)m.inset(name,6,0);
        if(!selfLink){
            m.hit(name,"openSource","Открыть источник · "+title);
            if(lyrics!=null)name.setOnClickListener(v->{lyrics.dismiss();m.act("openSource");});
        }
        if(inline)m.add(label,new View(m),1,18).setBackgroundColor(0x38ffffff);
        LinearLayout signal=m.add(label,m.row(),inline?0:F,inline?F:32,inline?1:0);
        signal.setGravity(Gravity.CENTER);
        int span=inline?(Math.min(412,room)-1)/2-12:room;
        if(span>=128&&width>=342){
            m.add(signal,new SignalMark(m,ACCENT),13,13);m.spacer(signal,5);span-=18;
        }
        TextView detail=m.add(signal,m.one(SignalCapsule.caption(current()),13,720,ACCENT),W,22);
        detail.setMaxWidth(dp(Math.max(66,span)));
        detail.setAutoSizeTextTypeUniformWithConfiguration(10,width<342?12:13,1,TypedValue.COMPLEX_UNIT_DIP);
        detail.setGravity(Gravity.CENTER);
        if(lyrics==null)SignalCapsule.bind(m,signal,detail);
        else lyrics.bindSignal(signal,detail);
    }
    void queue(String title,String next){
        int w=Math.min(m.contentWidth(),680),side=w<305?12:16;
        LinearLayout box=m.add(m.body,m.col(),w,168);
        ((LinearLayout.LayoutParams)box.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
        m.inset(box,side,0);
        LinearLayout top=m.add(box,m.row(),F,50);
        top.setPadding(0,dp(9),0,0);
        m.add(top,new SignalMark(m,ACCENT),19,18);m.spacer(top,9);
        m.add(top,m.one(title,22,800,WHITE),0,44,1);
        m.add(box,RsMini.build(m,w-2*side,true,m::onBackPressed),F,64);
        m.spacer(box,16);
        m.add(box,m.one(next,m.visible.isEmpty()?16:20,700,WHITE),F,32);
    }
    void layout(String[] plan){
        int[] v=new int[17];
        for(int i=1;i<v.length;i++)v[i]=Integer.parseInt(plan[i]);
        threshold=dp(Integer.parseInt(plan[17])+210);
        left=v[1];width=v[2];edge=v[3];cx=v[7];cy=v[8]-headerHeight;cw=v[9];seek=v[10];mid=v[11];
        tools=v[12];play=v[13];inset=v[14];skip=v[15];
        snug=seek<96;tiny=seek<80;
        Track t=current();
        origin=get("origin");wave=on("wave");privateSession=privateWaveSession();
        online=Net.signed()&&!on("offline");
        int art=v[6];
        int stageHeight=v[16]-headerHeight;
        if(t.local()||!Net.signed()||on("offline"))stageHeight=Math.max(cy+tools+58,v[5]-headerHeight+art+12);
        stage=m.add(m.body,new FrameLayout(m),F,stageHeight);
        artX=v[4];artY=v[5]-headerHeight;artSize=art;showing=t;
        if(m.words.onCover()){
            textAmount=1;
            lyrics=m.words.show(stage,artX,artY,art);
        }else picture();
    }
    // FirstWave.activeName scopes a private title to its radio session.
    // A replacement session can keep the same persisted origin.
    private String privateWaveSession(){return wave&&on("private")?get("session"):null;}
    private boolean sameSource(){
        return origin.equals(get("origin"))&&wave==on("wave")
                &&java.util.Objects.equals(privateSession,privateWaveSession());
    }
    boolean canResume(){
        return showing==current()&&stage!=null&&cover!=null&&cover.isAttachedToWindow()
                &&!hiddenArtwork&&mini==null&&lyrics==null&&!m.words.onCover()
                &&mediaChange==null&&m.scroll.getScrollY()==0&&sameSource()
                &&online==(Net.signed()&&!on("offline"))
                &&Artwork.visible()==(cover instanceof CoverView);
    }
    void resumeArtwork(){
        if(!(cover instanceof CoverView))return;
        boolean offline=on("offline");
        CoverView image=(CoverView)cover;
        if(image.retryArtwork&&(!offline||showing.local()))
            m.artwork(image,showing,Math.min(1100,dp(artSize)));
        // info() only adds a leading portrait when the artist has artwork.
        // Reuse the same rendition and leave a healthy portrait untouched.
        if(!offline&&credit!=null&&credit.getChildAt(0) instanceof CoverView){
            CoverView photo=(CoverView)credit.getChildAt(0);
            if(photo.retryArtwork){
                String address=showing.look(2);
                if(!address.isEmpty())Artwork.card(photo,address,dp((tiny?21:26)*1.35f),true);
            }
        }
    }
    // Keep the seek rail, toolbar, actions and scroll widget attached during
    // a normal Next/Previous. Only the song-specific views own old closures.
    // Changing source, lyric mode, scroll overlay or policy needs a new plan.
    boolean changeTrack(Track next){
        if(stage==null||showing==null||cover==null||song==null||credit==null||field==null||
                stack==null||mini!=null||lyrics!=null||m.words.onCover()||m.scroll.getScrollY()!=0||
                showing.local()!=next.local()||!sameSource()||
                online!=(Net.signed()&&!on("offline"))||Artwork.visible()!=(cover instanceof CoverView)||
                online&&!next.local()&&(stationName==null||lyricAction==null||!lyricAction.isEnabled()))return false;
        m.words.detach();
        showing=next;
        field.select(next.id,tone(next),on("amoled"),Artwork.visible());
        if(stationName!=null){
            stationName.setText(next.title);
            stationButton.setContentDescription(stationLabel+". "+next.title);
            if(stationCover!=null){
                stationCover.resetBinding();stationCover.setImageDrawable(null);
            }
        }
        stage.removeView(cover);
        picture();
        if(check!=null){stage.removeView(check);check=null;}
        stage.removeView(song);stage.removeView(credit);
        info(next.title,next.artist);
        m.details.changeTrack();
        return true;
    }
    private void picture(){
        hiddenArtwork=false;
        Track t=showing;int art=artSize;
        if(Artwork.visible()){
            CoverView picture=m.layer(stage,new CoverView(m){
                @Override public void setImageDrawable(Drawable image){
                    super.setImageDrawable(image);
                    // A missing file or failed request can resolve to a sleeve
                    // after the station tile has already been laid out.
                    if(image instanceof Sleeve&&stationCover!=null&&stationCover.getDrawable()==null&&
                            m.deck==RsDeck.this&&current()==t)stationCover.setImageDrawable(new Sleeve(t.id));
                }
                @Override public void setImageBitmap(Bitmap b){
                    super.setImageBitmap(b);
                    if(b==null||m.deck!=RsDeck.this||m.immersiveQueue()||current()!=t)return;
                    if(stationCover!=null&&!b.isRecycled())stationCover.loaded(b);
                    if(!m.active){hiddenArtwork=true;return;}
                    if(b.getConfig()==Bitmap.Config.HARDWARE||b.isRecycled())return;
                    int tint=0;
                    for(int i=1;i<=5;i++){
                        int sample=b.getPixel((b.getWidth()-1)*i/6,(b.getHeight()-1)/12);
                        tint=Main.mix(tint,sample,1f/i);
                    }
                    int shade=Main.mix(tone(t),tint,.50f);
                    shade=Main.mix(shade,0xff0f0d16,.42f);
                    if(field!=null)field.cover(t.id,shade);
                }
            }.detail(),art,art,0,artX,artY);
            m.artwork(picture,t,Math.min(1100,dp(art)));
            picture.setBackground(rounded(0x10ffffff,dp(Math.max(14,Math.min(26,art*.075f)))));
            picture.setClipToOutline(true);m.albumArt=picture;
        }else{
            Art glyph=m.layer(stage,new Art(m,"burst",ACCENT,Math.round(art*.36f)),art,art,0,artX,artY);
            glyph.setBackground(rounded(0x10ffffff,dp(Math.max(14,Math.min(26,art*.075f)))));m.albumArt=glyph;
        }
        cover=m.albumArt;
        if(!t.albumId.isEmpty()&&!on("offline"))m.hit(cover,"currentAlbum","Открыть альбом");
    }
    // Both layers occupy exactly the same bounds. Keep the decoded cover,
    // the seek bar, play button, scroll position and related cards mounted.
    boolean toggleText(){
        if(stage==null||showing!=current()||lyricAction==null||lyricFill==null)return false;
        if(mediaChange!=null){mediaChange.cancel();mediaChange=null;}
        boolean text=m.words.onCover(),missing=m.words.unavailable();
        if(text){
            if(lyrics==null)lyrics=m.words.show(stage,artX,artY,artSize);
            else m.words.reveal();
        }else{
            m.words.stop();
            if(cover==null)picture();
        }
        m.albumArt=text?null:cover;
        lyricAction.setSelected(text);
        lyricAction.setContentDescription(missing?"Текст песни недоступен":text?"Показать обложку":"Текст песни");
        lyricAction.setEnabled(!missing);lyricAction.setClickable(!missing);lyricAction.setAlpha(missing?.43f:1f);
        View incoming=text?lyrics:cover,departing=text?cover:lyrics;
        incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        incoming.setVisibility(View.VISIBLE);incoming.bringToFront();
        if(departing!=null)departing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        float end=text?1:0;
        if(!RsStrip.effects()||end==textAmount){mediaFrame(end);return true;}
        mediaFrame(textAmount);
        mediaChange=android.animation.ValueAnimator.ofFloat(textAmount,end);
        mediaChange.setDuration(125+Math.round(115*Math.abs(end-textAmount)));
        mediaChange.setInterpolator(RsMotion.MOVE);
        mediaChange.addUpdateListener(a->{
            if(m.deck!=this||!stage.isAttachedToWindow()){a.cancel();return;}
            mediaFrame((float)a.getAnimatedValue());
        });
        mediaChange.start();
        return true;
    }
    private void mediaFrame(float amount){
        textAmount=amount;
        if(cover!=null){
            cover.setAlpha(1-amount);
            cover.setVisibility(amount==1&&lyricAction.isSelected()?View.INVISIBLE:View.VISIBLE);
        }
        if(lyrics!=null){
            lyrics.setAlpha(amount);
            lyrics.setVisibility(amount==0&&!lyricAction.isSelected()?View.INVISIBLE:View.VISIBLE);
        }
        lyricFill.setColor(blend(0x14ffffff,ACCENT,amount));
        lyricAction.tint(blend(0xdfffffff,ON_ACCENT,amount));
    }
    private static int blend(int from,int to,float fraction){
        int alpha=Math.round(Color.alpha(from)*(1-fraction)+Color.alpha(to)*fraction);
        return (alpha<<24)|(Main.mix(from,to,fraction)&0xffffff);
    }
    private <T extends View> T at(T child,int x,int y,int w,int h){
        return m.layer(stage,child,w,h,0,cx+x,cy+y);
    }
    // Keep the full accessible target. On a press dim the contents where
    // they are, without painting a long capsule behind a short credit.
    static final class Credit extends LinearLayout {
        Credit(Main context){super(context);setGravity(Gravity.CENTER_VERTICAL);}
        @Override public void setPressed(boolean down){
            boolean changed=down!=isPressed();
            super.setPressed(down);
            if(!changed||!isClickable())return;
            for(int i=0;i<getChildCount();i++){
                View item=getChildAt(i);
                if(!(item instanceof TextView))continue;
                float alpha=down?.62f:1f;
                item.animate().cancel();
                if(!RsStrip.effects()||!isAttachedToWindow())item.setAlpha(alpha);
                else item.animate().alpha(alpha).setDuration(down?75:165).setInterpolator(RsStrip.EASE).start();
            }
        }
    }
    void info(String title,String artist){
        Track t=current();boolean saved=!t.local()&&Offline.saved(t);
        int available=Math.max(64,cw-edge-64);
        int start=saved?22:0;
        int top=tiny?0:snug?1:7, titleHeight=tiny?32:snug?40:44;
        if(saved)check=at(new Art(m,"check",ACCENT,18),edge,top+(titleHeight-18)/2,18,18);
        song=at(new TrackName(m,tiny?18:cw<356?21:24,800,WHITE,false).song(t,title),
            edge+start,top,available-start,titleHeight);
        song.setLetterSpacing(0f);
        if(m.changingSong)RsMotion.reveal(song,0,dp(5));
        if(!t.albumId.isEmpty()&&!on("offline"))m.hit(song,"currentAlbum","Альбом трека · "+title);
        else m.hit(song,"menu","Действия · "+title);
        int y=top+titleHeight;
        Credit line=credit=at(new Credit(m),edge,y,available,seek-(tiny?1:7)-y);
        if(Artwork.visible()&&!t.look(2).isEmpty()){
            int size=tiny?21:26;
            CoverView photo=m.add(line,new CoverView(m),size,size);
            Artwork.card(photo,t.look(2),dp(size*1.35f),true);
            m.spacer(line,8);
        }
        m.add(line,m.one(artist,tiny?14:16,550,SECONDARY),0,F,1);
        if(m.changingSong)RsMotion.reveal(line,0,dp(6));
        if(!t.artistId.isEmpty()&&!on("offline")){
            line.setContentDescription("Исполнитель · "+artist);
            line.setOnClickListener(v->m.act("currentArtist"));
        }
        if(menu==null)menu=at(m.icon("menu","menu","Ещё",WHITE,23),cw-58,snug?16:24,48,48);
    }
    void timeline(){
        m.seek=at(new Rail(),edge-8,seek-(tiny?1:7),cw-edge*2+16,tiny?28:34);
        int y=seek+(tiny?15:snug?18:22);
        m.left=at(m.one("",tiny?11:13,750,0xccffffff),edge,y,(cw-2*edge)/2,18);
        m.right=at(m.one("",tiny?11:13,550,0xbfffffff),cw/2,y,cw/2-edge,18);
        m.right.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
    }
    private final class Rail extends SeekBar implements SeekBar.OnSeekBarChangeListener {
        private Track atPress;
        private int pressedIndex;
        private long revision;
        private boolean cancelled;
        private int second;
        final ProgressClock clock=new ProgressClock();
        final PaintTick repaint=new PaintTick(this);
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        Rail(){
            super(m);
            setPadding(dp(8),0,dp(8),0);
            setBackground(null);setThumb(null);setProgressDrawable(null);
            setContentDescription("Позиция в треке");
            setOnSeekBarChangeListener(this);
        }
        @Override public boolean onTouchEvent(MotionEvent event){
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                // In a ScrollView Android may wait until ACTION_UP to start
                // tracking a tap. A queue step can reuse this bar meanwhile.
                cancelled=false;
                atPress=showing==current()?showing:null;
                pressedIndex=Core.index;revision=playRevision;
            }
            if(cancelled)return true;
            if(action==MotionEvent.ACTION_CANCEL)cancelled=true;
            else if(event.getPointerCount()>1){
                cancelled=true;
                MotionEvent stop=MotionEvent.obtain(event);
                stop.setAction(MotionEvent.ACTION_CANCEL);
                try{super.onTouchEvent(stop);}finally{stop.recycle();atPress=null;}
                return true;
            }
            boolean handled=super.onTouchEvent(event);
            if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_UP)atPress=null;
            return handled;
        }
        @Override public void onStartTrackingTouch(SeekBar bar){
            if(m.seek!=this)return;
            m.scrubbing=true;second=-1;
        }
        @Override public void onProgressChanged(SeekBar bar,int ms,boolean user){
            if(!user||m.seek!=this||!m.active||m.left==null)return;
            if(!m.scrubbing){
                // DPAD and accessibility progress actions have no touch callbacks.
                if(showing!=null&&showing==current())Playback.seek(ms);
                return;
            }
            if(ms/1000!=second){second=ms/1000;m.left.setText(Core.clock(ms));}
            invalidate();
        }
        @Override public void onStopTrackingTouch(SeekBar bar){
            if(m.seek!=this)return;
            if(!cancelled&&m.active&&atPress!=null&&atPress==current()&&pressedIndex==Core.index&&revision==playRevision)
                Playback.seek(getProgress());
            atPress=null;m.endScrub();
        }
        @Override public void onWindowFocusChanged(boolean focused){
            super.onWindowFocusChanged(focused);
            if(focused)invalidate();else repaint.cancel();
        }
        @Override protected synchronized void onDraw(Canvas c){
            float x=getPaddingLeft(),w=Math.max(1,getWidth()-x-getPaddingRight());
            int shown=getProgress();
            if(!isPressed()&&!m.scrubbing&&m.active&&hasWindowFocus()&&m.seek==this){
                long frame=getDrawingTime();
                shown=clock.position(frame);
                int delay=clock.redrawAfter(frame,(int)w);
                if(delay>0)repaint.request(delay);else repaint.cancel();
            }else repaint.cancel();
            float p=x+w*shown/Math.max(1,getMax()),y=getHeight()*.5f;
            float b=dp(isPressed()?9:5)*.5f;
            pen.setColor(0x38ffffff);c.drawRoundRect(x,y-b,x+w,y+b,b,b,pen);
            pen.setColor(ACCENT);c.drawRoundRect(x,y-b,p,y+b,b,b,pen);
            if(isPressed())pen.setColor(WHITE);
            c.drawCircle(p,y,dp(isPressed()?20:11)*.5f,pen);
        }
        @Override public synchronized void setProgress(int i){
            super.setProgress(i);
            if(clock!=null)clock.sample(i,getMax(),RsStrip.animationsAllowed()&&!on("eco")?Playback.visualSpeed():0,
                android.os.SystemClock.uptimeMillis());
            invalidate();
        }
        @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
    }
    private Art control(String action,boolean tool){
        if(action.equals("lyrics")&&m.words.unavailable())action="lyricsOff";
        Art v=m.now.control(action);
        if(action.equals("lyrics")){
            v.setSelected(m.words.onCover());v.setOnClickListener(clicked->m.words.toggle());
            v.setContentDescription(m.words.onCover()?"Показать обложку":"Текст песни");
        }
        int color=tool?(v.isSelected()?ON_ACCENT:0xdfffffff):WHITE;
        if(tool){
            String key=action.equals("signalInfo")?"quality":action.equals("lyricsOff")?"lyrics":
                action.equals("repeat")&&"one".equals(get("repeat"))?"repeat_one":action;
            android.graphics.drawable.Drawable path=RsResources.symbol("tool_"+key);
            if(path!=null)v.shape=path;
        }
        v.color=color;v.size=24;if(v.shape!=null)v.shape.setTint(color);
        return v;
    }
    void transport(String leading){
        int x=cw/2,y=mid-24,hit=Math.min(48,Math.max(39,skip*2-play));
        at(control(leading,false),inset,y,hit,48);
        at(m.icon("prev","prev","Предыдущий",WHITE,31),x-skip-hit/2,y,hit,48);
        Art center=at(m.icon(Playback.playing()?"pause":"play","play",Playback.playing()?"Пауза":"Играть",
            0xff0e0e10,play<60?28:34),x-play/2,mid-play/2,play,play);
        center.setBackground(rounded(ACCENT,dp(play/2)));center.setClipToOutline(true);
        at(m.icon("next","next","Дальше",WHITE,31),x+skip-hit/2,y,hit,48);
        Art heart=m.heart(true);heart.size=27;at(heart,cw-inset-hit,y,hit,48);
    }
    void syncTimer(){
        if(timerAction==null)return;
        boolean active=NowPlaying.timerActive();
        if(timerAction.isSelected()==active)return;
        timerAction.setSelected(active);
        timerAction.tint(active?ON_ACCENT:0xdfffffff);
        timerFill.setColor(active?ACCENT:0x14ffffff);
        timerAction.setContentDescription(NowPlaying.controlHint(NowPlaying.TIMER_LABEL,active));
    }
    void extras(String[] plan){
        int count=plan.length-1,span=cw-inset*2,slot=Math.min(48,span/count);
        for(int i=0;i<count;i++){
            int x=inset+i*(span-slot)/Math.max(1,count-1);
            FrameLayout box=at(new FrameLayout(m),x,tools,slot,48);
            Art v=control(plan[i+1],true);
            if("signalInfo".equals(plan[i+1])){
                v.setOnClickListener(view->QualityFan.show(m,stack,view));
                v.setOnLongClickListener(view->{m.now.signal();return true;});
            }
            int background=Math.min(42,slot-2);
            GradientDrawable fill=rounded(v.isSelected()?ACCENT:0x14ffffff,dp(15));
            if("lyrics".equals(plan[i+1])){lyricAction=v;lyricFill=fill;}
            if("timer".equals(plan[i+1])){timerAction=v;timerFill=fill;}
            v.setBackground(new InsetDrawable(fill,
                dp((slot-background)*.5f),dp((48-background)*.5f),dp((slot-background)*.5f),dp((48-background)*.5f)));
            m.layer(box,v,F,F,0,0,0);
        }
    }
    void station(String heading,String name){
        FrameLayout shelf=m.add(m.body,new FrameLayout(m),F,96);
        int span=width-2*edge;
        LinearLayout button=m.layer(shelf,m.row(),span,72,0,left+edge,0);
        stationButton=button;stationLabel=heading;
        // Keep both the station mark and track art on narrow phones.
        boolean compact=span<240&&Artwork.visible();
        int badge=compact?30:44;
        m.inset(button,compact?8:12,0);
        GradientDrawable panel=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0x24ffee6c,0x13ffffff,0x13ffffff});
        panel.setCornerRadius(dp(20));panel.setStroke(Math.max(1,dp(.65f)),0x12ffffff);
        button.setBackground(panel);
        Art icon=m.add(button,new Art(m,"burst",ON_ACCENT,compact?20:27),badge,badge);
        icon.setBackground(rounded(ACCENT,dp(badge/2)));
        m.spacer(button,compact?6:12);LinearLayout text=m.add(button,m.col(),0,W,1);
        TextView caption=m.add(text,m.one(heading,13,600,0xbfffffff),F,20);
        caption.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,TypedValue.COMPLEX_UNIT_DIP);
        stationName=m.add(text,m.one(name,compact?16:18,800,WHITE),F,26);
        if(Artwork.visible()&&showing!=null){
            int size=compact?32:span<302?40:48;
            m.spacer(button,compact?6:8);
            stationCover=m.add(button,new CoverView(m).detail(),size,size);
            stationCover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            // Share the already visible cover and its late decode. Only the
            // lyrics-first layout can lack a main picture to subscribe to.
            if(cover instanceof ImageView){
                stationCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                Drawable image=((ImageView)cover).getDrawable();
                if(image instanceof BitmapDrawable)stationCover.setImageBitmap(((BitmapDrawable)image).getBitmap());
                else if(image instanceof Sleeve||showing.cover.isEmpty()&&!showing.local())
                    stationCover.setImageDrawable(new Sleeve(showing.id));
            }else m.artwork(stationCover,showing,dp(size));
            stationCover.setBackground(rounded(0x10ffffff,dp(11)));
            stationCover.setClipToOutline(true);
        }
        m.hit(button,"trackwave",heading+". "+name);Gestures.protect(button);
    }
}
