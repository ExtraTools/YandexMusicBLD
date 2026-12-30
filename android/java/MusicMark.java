package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import java.util.*;

/** Local full-colour marks are not album images. They are never masked or
 * tinted as monochrome controls and do not depend on the cover cache. */
final class MusicMark extends ImageView {
    MusicMark(Context context,int res){
        super(context);
        setScaleType(ScaleType.FIT_CENTER);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if(res!=0)setImageResource(res);
    }
    static int section(String kind){
        switch(kind){
            case "chart":return R.drawable.mark_chart;
            case "book":return R.drawable.mark_book;
            case "kids":return R.drawable.mark_kids;
            case "podcast":return R.drawable.mark_podcast;
            default:return 0;
        }
    }
    static boolean entity(String[] item){
        String seed=item[0],type=item[5].toLowerCase(Locale.ROOT);
        return "artist".equals(type)||"album".equals(type)||"track".equals(type)||"playlist".equals(type)
            ||seed.startsWith("artist:")||seed.startsWith("album:")||seed.startsWith("track:")||seed.startsWith("playlist:");
    }
    static int station(String[] item){
        if(entity(item))return 0;
        String seeds=item[0].toLowerCase(Locale.ROOT);
        String seed=seeds;
        int comma=seed.indexOf(',');
        if(comma>=0)seed=seed.substring(0,comma);
        String name=item[1].replace('\u00a0',' ').replace('\u202f',' ').replace('‑','-').trim().toLowerCase(Locale.ROOT);
        if("diversity:reshuffle".equals(seed)||name.startsWith("встряхнуть"))return R.drawable.mark_shuffle;
        if(name.startsWith("назад к привычному"))return R.drawable.mark_return;
        if(name.startsWith("только на английском"))return R.drawable.mark_english;
        if(name.startsWith("витч-хаус")
                ||name.startsWith("витч хаус")||seed.equals("genre:witchhouse"))return R.drawable.mark_witch;
        if(name.equals("незнакомое"))return R.drawable.mark_unfamiliar;
        if(name.contains("0% слов")||name.contains("0 % слов")||seed.equals("genre:instrumental"))
            return R.drawable.mark_instrumental;
        if(name.startsWith("танц")||seed.equals("activity:dance")||seed.equals("activity:dancing")
                ||seed.equals("genre:dance"))return R.drawable.mark_dance;
        if(name.startsWith("авангардный поп")||name.startsWith("авант-поп")||name.startsWith("авантпоп")
                ||seed.equals("genre:avantpop"))return R.drawable.mark_avantpop;
        if(name.startsWith("тренир")||name.startsWith("в спортзал")||name.startsWith("фитнес")
                ||seed.equals("activity:workout")||seed.equals("activity:training")
                ||seed.equals("activity:fitness")||seed.equals("activity:sport"))return R.drawable.mark_training;
        if(name.startsWith("альтернатива")||seed.equals("genre:alternative")){
            String tags=","+seeds+",";
            if(name.contains("английск")||tags.contains(",settinglanguage:en,"))return R.drawable.mark_alt_en;
            if(name.equals("альтернатива")||name.startsWith("альтернатива, не как у всех")
                    ||name.equals("волна по жанру"))return R.drawable.mark_alternative;
            return 0;
        }
        if(seed.equals("settinglanguage:en")&&comma<0)return R.drawable.mark_english;
        if(name.startsWith("бодрый подъем")||name.startsWith("бодрый подъём")||name.startsWith("бодрое утро")
                ||seed.equals("activity:morning"))return R.drawable.mark_morning;
        if(name.startsWith("в дорогу")||name.equals("в пути")||seed.equals("activity:road"))return R.drawable.mark_road;
        if(name.startsWith("хочется электроники")||name.startsWith("электроника")
                ||seed.equals("genre:electronics")||seed.equals("genre:electronic"))return R.drawable.mark_electro;
        if(name.startsWith("йо, рэп")||seed.equals("genre:rap")||seed.equals("genre:hiphop"))return R.drawable.mark_rap;
        if(name.startsWith("чиллаут")||seed.equals("genre:chillout"))return R.drawable.mark_chill;
        if(name.startsWith("бегаю")||name.equals("бег")||seed.equals("activity:running")||seed.equals("activity:run"))return R.drawable.mark_run;
        if(name.startsWith("мистическое настроен"))return R.drawable.mark_mystic;
        if(name.startsWith("вечеринка")||seed.equals("activity:party"))return R.drawable.mark_party;
        return 0;
    }
    /** One selection per station, shared by every recycled slot and the badge.
     * The server can reuse both the genre and the preview URL for different mixes. */
    static final class Choice {
        final int mark,variant,color;
        final boolean remote;
        Choice(int mark,int variant,boolean remote,String tint){
            this.mark=mark;this.variant=variant;this.remote=remote;
            int raw=tint.matches("#?[A-Fa-f0-9]{6}")?
                StationLight.palette(Color.parseColor(tint.startsWith("#")?tint:"#"+tint)):0xff4f6c9b;
            color=light(mark,raw);
        }
        Drawable drawable(Context c){
            return mark!=0?c.getDrawable(mark):new WaveMotif(variant,color);
        }
    }
    static Map<String,Choice> plan(List<String[]> rows){
        Map<String,Choice> choices=new HashMap<>();
        Set<Integer> taken=new HashSet<>();
        Set<String> urls=new HashSet<>();
        int used=0;
        for(String[] row:rows){
            int mark=station(row);
            if(mark!=0&&!taken.add(mark))mark=0;
            int variant=Math.floorMod(row[0].hashCode(),WaveMotif.COUNT);
            if(mark==0){
                for(int i=0;i<WaveMotif.COUNT&&(used&(1<<variant))!=0;i++)
                    variant=(variant+1)%WaveMotif.COUNT;
                used|=1<<variant;
            }
            boolean remote=mark==0&&!row[3].isEmpty()&&(entity(row)||urls.add(row[3]));
            choices.put(row[0],new Choice(mark,variant,remote,row[4]));
        }
        return choices;
    }
    static int light(int mark,int original){
        if(mark==R.drawable.mark_return)return 0xff7c35c0;
        if(mark==R.drawable.mark_morning)return 0xffff6c16;
        if(mark==R.drawable.mark_road)return 0xff34c03e;
        if(mark==R.drawable.mark_electro)return 0xff4f6c9b;
        if(mark==R.drawable.mark_rap)return 0xff00c7a6;
        if(mark==R.drawable.mark_chill)return 0xff00a899;
        if(mark==R.drawable.mark_alternative)return 0xfff5002e;
        if(mark==R.drawable.mark_alt_en)return 0xfff5002e;
        if(mark==R.drawable.mark_english)return 0xff160ce8;
        if(mark==R.drawable.mark_witch)return 0xff0c41e8;
        if(mark==R.drawable.mark_unfamiliar)return 0xfff56e00;
        if(mark==R.drawable.mark_instrumental)return 0xff5035c0;
        if(mark==R.drawable.mark_dance)return 0xfff56e00;
        if(mark==R.drawable.mark_avantpop)return 0xffdb1a7d;
        if(mark==R.drawable.mark_training)return 0xff4f6c9b;
        if(mark==R.drawable.mark_run)return 0xff4f6c9b;
        if(mark==R.drawable.mark_party)return 0xff00c7a6;
        if(mark==R.drawable.mark_mystic)return 0xffae22c8;
        return original;
    }

    /** Shared by the rail and its passive badge. Opaque preview tiles have
     * artwork baked into all four corners. Do not frame those as icons. */
    static class Remote extends CoverView {
        private boolean photo;
        private Drawable placeholder;
        Remote(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void bind(String[] row,Choice choice,boolean withArt){
            resetBinding();
            setTag(null);
            photo=entity(row);
            placeholder=choice.drawable(getContext());
            super.setImageDrawable(placeholder);
            if(withArt&&choice.remote)Artwork.card(this,row[3],190,photo);
            // Artwork.card sets its sleeve background even on a cache hit.
            // Reapply the station shape after a synchronous decode as well.
            shape(photo&&getDrawable() instanceof BitmapDrawable);
        }
        @Override void pendingImage(){
            // The local motif already belongs to this station. Keep it
            // visible until a usable, transparent icon or portrait arrives.
            if(getDrawable()!=placeholder)super.setImageDrawable(placeholder);
        }
        private void shape(boolean round){
            setBackground(round?Art.rounded(Color.TRANSPARENT,Art.dp(64)):null);
            setClipToOutline(round);
            setScaleType(round?ScaleType.CENTER_CROP:ScaleType.FIT_CENTER);
        }
        static boolean usable(Bitmap b,boolean photo){
            if(b==null||b.isRecycled()||b.getWidth()<4||b.getHeight()<4)return false;
            if(!b.hasAlpha()||b.getConfig()==Bitmap.Config.HARDWARE)return photo;
            int w=b.getWidth(),h=b.getHeight();
            if(!photo&&Color.alpha(b.getPixel(0,0))>224&&Color.alpha(b.getPixel(w-1,0))>224
                    &&Color.alpha(b.getPixel(0,h-1))>224&&Color.alpha(b.getPixel(w-1,h-1))>224)return false;
            // Transparent CDN placeholders and dark masks must not erase the
            // local mark. Sample only at delivery, never during drawing.
            int hits=0;
            for(int y=1;y<24;y+=2)for(int x=1;x<24;x+=2){
                int pixel=b.getPixel(x*w/24,y*h/24);
                int peak=Math.max(Color.red(pixel),Math.max(Color.green(pixel),Color.blue(pixel)));
                if(Color.alpha(pixel)>64&&(photo||peak>72)&&++hits>=5)return true;
            }
            return false;
        }
        @Override public void setImageDrawable(Drawable image){
            super.setImageDrawable(image instanceof Sleeve?placeholder:image);
        }
        @Override public void setImageBitmap(Bitmap bitmap){
            boolean show=usable(bitmap,photo);
            if(show)super.setImageBitmap(bitmap);
            else super.setImageDrawable(placeholder);
            shape(show&&photo);
        }
    }
}
