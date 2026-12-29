package app.local.yandexmusicbld;

import android.app.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

// Home always reserves the same space for stations. Refresh this horizontal
// row without rebuilding the player, losing focus or moving the outer scroll.
final class Wheel {
    private final Main host;
    private LinearLayout holder;
    private HorizontalScrollView bar;
    private String selection="",owner="";
    private List<String[]> stations=new ArrayList<>();
    private boolean running;
    private long checked;
    private int revision;
    private int rsWidth,rsHeight;
    private boolean rsStyle;
    private static final String[][] standard={
        {"user:favorite","Любимые","Твои лайки","","#F32150","heart",""},
        {"","Настроить","Мою волну","","#C11D60","tune",""},
        {"","Все волны","Под настроение","","#9D3264","all",""}
    };
    Wheel(Main screen){host=screen;}
    void clear(){
        selection=owner="";running=false;checked=0;revision++;stations.clear();holder=null;bar=null;
    }
    void render(){render(null,0,0,0,0);}
    void rs(FrameLayout parent,int left,int top,int width,int height){render(parent,left,top,width,height);}
    private void render(FrameLayout parent,int left,int top,int width,int height){
        if(!Net.signed()||on("offline"))return;
        if(!owner.equals(Net.uid())){clear();owner=Net.uid();}
        int oldX=bar==null||rsStyle!=(parent!=null)||rsWidth!=width?0:bar.getScrollX();
        rsStyle=parent!=null;rsWidth=width;rsHeight=height;
        bar=rsStyle?host.layer(parent,new HorizontalScrollView(host),width,height,0,left,top):
            host.add(host.body,new HorizontalScrollView(host),F,146);
        bar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bar.setHorizontalScrollBarEnabled(false);
        holder=host.row();bar.addView(holder);if(!rsStyle)host.inset(holder,14,2);
        bind();
        if(oldX>0){HorizontalScrollView page=bar;bar.post(()->{if(page==bar)page.scrollTo(oldX,0);});}
        String seed=on("wave")?get("station"):"";
        if(seed.matches("[0-9]+"))seed="track:"+seed;
        if(seed.equals("favorites"))seed="user:favorite";
        if(on("private")||on("eco"))seed="";
        if(running||selection.equals(seed)&&checked!=0&&SystemClock.elapsedRealtime()-checked<180000)return;
        selection=seed;
        final String context=seed;
        final int request=++revision,e=Net.epoch;
        running=true;checked=SystemClock.elapsedRealtime();
        Net.async(e,()->{
            List<String[]> fresh=new ArrayList<>();
            try{
                String data=Net.decode("wheel",Net.bytes("wheel",context,""));
                Set<String> seen=new HashSet<>();
                for(String row:data.split("\n")){
                    String[] fields=row.split("\t",-1);
                    if(fields.length!=7||fields[0].isEmpty()||!seen.add(fields[0]))continue;
                    fresh.add(fields);if(fresh.size()==16)break;
                }
            }catch(Exception ex){Journal.event("wheel_error",ex instanceof Net.Status?((Net.Status)ex).code:-1);}
            Net.ui.post(()->{
                if(request!=revision)return;
                running=false;
                if(e!=Net.epoch||host.isDestroyed()||!owner.equals(Net.uid())||on("offline"))return;
                if(!fresh.isEmpty())stations=fresh;
                if(!on("private"))for(String[] option:fresh)rememberName(option[0],option[1]);
                if(host.page.equals("home")&&holder!=null&&bar!=null&&bar.getScrollX()==0)bind();
            });
        });
    }
    private static final int[] swatches={0xfff61942,0xffcb2860,0xffd13228,0xffad1858};
    private void bind(){
        holder.removeAllViews();
        if(stations.isEmpty())for(String[] item:standard)add(item,true);
        else for(String[] item:stations)add(item,false);
    }
    private void add(String[] item,boolean fallback){
        if(rsStyle){rsItem(item,fallback);return;}
        String id=item[0],title=item[1],caption=item[2],uri=item[3],type=item[5];
        int column=Math.min(168,Math.max(108,(host.getResources().getConfiguration().screenWidthDp-33)/3));
        LinearLayout outer=host.add(holder,host.col(),column,142);host.inset(outer,4,0);
        LinearLayout tile=host.add(outer,host.col(),F,F);
        int tint=swatches[holder.getChildCount()%swatches.length];
        if(item[4].matches("#?[A-Fa-f0-9]{6}"))tint=Color.parseColor(item[4].startsWith("#")?item[4]:"#"+item[4]);
        if(on("amoled"))tint=(tint&0x00ffffff)|0xb0000000;
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{(tint&0xffffff)|0x8c000000,(tint&0xffffff)|0x29000000,INK});
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);bg.setGradientCenter(.5f,.2f);bg.setGradientRadius(dp(column*.92f));
        bg.setCornerRadius(dp(22));tile.setBackground(bg);tile.setGravity(Gravity.CENTER_HORIZONTAL);host.inset(tile,5,12);
        if(!uri.isEmpty()&&on("covers")&&(!on("eco")||on("saveArt"))){
            ImageView image=host.add(tile,new CoverView(host),53,53);
            Artwork.card(image,uri,166,"artist".equals(type));
        }else if(!fallback&&Artwork.visible()){
            ImageView image=host.add(tile,new CoverView(host),53,53);
            image.setClipToOutline(true);image.setBackground(rounded(INK,dp(14)));image.setImageDrawable(new Sleeve(id));
        }else{
            String glyph=!fallback?"wave":type.equals("heart")?"liked":type.equals("all")?"radio":"settings";
            Art a=host.add(tile,new Art(host,glyph,PAPER,25),53,53);
            a.setBackground(rounded(0x29000000,dp(22)));
        }
        host.spacer(tile,8);
        TextView label=host.add(tile,host.txt(title,13.3f,780,PAPER),F,W);label.setMaxLines(2);label.setGravity(Gravity.CENTER);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if(title.length()<15&&!caption.isEmpty()){
            TextView detail=host.add(tile,host.one(caption,11,530,DIM),F,21);detail.setGravity(Gravity.CENTER);
        }
        bindTap(tile,item,fallback);
    }
    private void bindTap(View tile,String[] item,boolean fallback){
        String id=item[0],title=item[1],caption=item[2],type=item[5];
        tile.setContentDescription(title+(caption.isEmpty()?"":". "+caption));
        tile.setOnClickListener(v->{
            if(fallback&&"tune".equals(type))host.act("tuner");
            else if(fallback&&"all".equals(type))host.act("stationDashboard");
            else host.wave(id);
        });
        if(!id.isEmpty()&&!call("waveActions","id",id).isEmpty())tile.setOnLongClickListener(v->{options(id,title,false);return true;});
    }
    private void rsItem(String[] item,boolean fallback){
        int pos=holder.getChildCount();
        int column=(pos+1)*rsWidth/3-pos*rsWidth/3;
        int[] colors={0xff0992ae,0xffc90c46,0xff6a00db,0xff2263b3,0xffca7024};
        int tint=colors[pos%colors.length];
        if(!fallback&&item[4].matches("#?[A-Fa-f0-9]{6}"))
            tint=Color.parseColor(item[4].startsWith("#")?item[4]:"#"+item[4]);
        String type=item[5],glyph=!fallback?"burst":type.equals("heart")?"liked":type.equals("all")?"radio":"settings";
        LinearLayout tile=host.add(holder,artTile(host,column,rsHeight,tint,item[1],
            fallback||item[3].isEmpty()?null:item[3],glyph,"artist".equals(type)),column,rsHeight);
        bindTap(tile,item,fallback);
    }
    static LinearLayout artTile(Main h,int width,int height,int color,String title,String cover,String glyph,boolean round){
        LinearLayout tile=h.col();tile.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        int size=Math.min(64,Math.min(width-13,Math.max(32,(height-28)/2)));
        int top=Math.max(0,Math.min(20,(height-size-51)/3));
        tile.setBackground(new Halo(color,top+size/2));
        h.inset(tile,4,0);h.spacer(tile,top);
        if(cover!=null&&Artwork.visible()){
            ImageView image=h.add(tile,new CoverView(h),size,size);
            Artwork.card(image,cover,190,round);
        }else{
            int base=Main.mix(color,0xff070810,.45f);
            FrameLayout glass=h.add(tile,new FrameLayout(h),size,size);
            GradientDrawable tint=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{base,Main.mix(base,0xff070810,.68f)});
            tint.setCornerRadius(dp(Math.min(16,size/4)));tint.setStroke(Math.max(dp(.8f),1),0x6affffff);
            glass.setBackground(tint);
            h.layer(glass,new Art(h,glyph,glyph.equals("settings")?ACCENT:WHITE,Math.round(size*.58f)),F,F,0,0,0);
        }
        h.spacer(tile,5);
        TextView text=h.add(tile,h.txt(title,width<110?12.5f:14,755,WHITE),F,W);
        text.setGravity(Gravity.CENTER_HORIZONTAL);text.setMaxLines(2);text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.setShadowLayer(dp(4),0,1,0x99000000);
        return tile;
    }
    // Rounded dome behind each station. The bottom dissolves into the
    // black tab rail regardless of the aspect ratio or navigation mode.
    private static final class Halo extends android.graphics.drawable.Drawable{
        private final android.graphics.Paint ink=new android.graphics.Paint(3);
        private final int tint,y;
        private final android.graphics.Path shape=new android.graphics.Path();
        private android.graphics.Shader border,sky,fall;
        Halo(int tint,int start){this.tint=tint;this.y=dp(start);}
        protected void onBoundsChange(android.graphics.Rect r){
            if(r.width()==0||r.height()<=y)return;
            float w=r.width(),h=r.height(),radius=Math.min(w*.5f,h-y);
            shape.rewind();shape.moveTo(0,h);shape.lineTo(0,y+radius);
            shape.cubicTo(0,y+.42f*radius,.23f*w,y,.5f*w,y);
            shape.cubicTo(.77f*w,y,w,y+.42f*radius,w,y+radius);
            shape.lineTo(w,h);shape.close();
            sky=new android.graphics.LinearGradient(0,y,0,h,new int[]{Main.mix(tint,WHITE,.07f),Main.mix(tint,Color.BLACK,.49f),0xff08040b,Color.BLACK},
                new float[]{0,.35f,.86f,1},android.graphics.Shader.TileMode.CLAMP);
            border=new android.graphics.RadialGradient(w*.79f,y+.1f*(h-y),w*.69f,0x62ffffff,0x00ffffff,android.graphics.Shader.TileMode.CLAMP);
            fall=new android.graphics.LinearGradient(0,0,w,0,0x88000000,0x00000000,android.graphics.Shader.TileMode.CLAMP);
        }
        public void draw(android.graphics.Canvas c){
            if(sky==null)return;
            ink.setShader(sky);c.drawPath(shape,ink);
            ink.setShader(fall);c.drawPath(shape,ink);
            ink.setShader(border);ink.setStyle(android.graphics.Paint.Style.STROKE);ink.setStrokeWidth(dp(1.3f));
            c.drawPath(shape,ink);ink.setStyle(android.graphics.Paint.Style.FILL);
        }
        public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
        public void setAlpha(int a){ink.setAlpha(a);}
        public void setColorFilter(android.graphics.ColorFilter f){ink.setColorFilter(f);}
    }
    private static String key(String id){
        String[] parts=id.split(",");Arrays.sort(parts);
        return "waveName."+Net.uid()+"."+String.join(",",parts);
    }
    static void rememberName(String id,String label){
        if(!on("private")&&id.length()<850&&label.length()<300&&!label.equals(get(key(id))))put(key(id),label);
    }
    static String name(String id,String def){
        String cached=on("private")?"":get(key(id));
        return cached.isEmpty()?def:cached;
    }
    void options(String id,String name,boolean liked){
        String allowed=call("waveActions","id",id);
        List<String> options=new ArrayList<>();
        List<Runnable> handlers=new ArrayList<>();
        if(allowed.contains("like")){
            options.add(liked?"Убрать из любимых волн":"В любимые волны");
            handlers.add(()->{
                String task=liked?"unlikeWave":"likeWave";
                host.fetch(task,id,()->Net.api(task,id,""),ok->{
                    if(!liked)rememberName(id,name);
                    host.toast(liked?"Убрано из любимых":"Волна сохранена");
                    if(host.page.equals("browse")&&host.browse.section.equals("likedWaves"))host.browse.reload();
                });
            });
        }
        if(allowed.contains("share")){
            options.add("Поделиться волной");
            handlers.add(()->host.fetch("shareWave",id,()->Net.decode("shareWave",Net.bytes("shareWave",id,"")),url->{
                if(!url.isEmpty())host.share(url,name);else host.toast("Не удалось получить ссылку");
            }));
        }
        if(allowed.contains("pin")){
            options.add("Закрепить");handlers.add(()->host.catalog.setPin(true,id,"station"));
            options.add("Открепить");handlers.add(()->host.catalog.setPin(false,id,"station"));
        }
        if(options.isEmpty())return;
        new AlertDialog.Builder(host).setTitle(name).setItems(options.toArray(new String[0]),(d,i)->handlers.get(i).run()).show();
    }
}
