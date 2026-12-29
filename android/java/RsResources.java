package app.local.yandexmusicbld;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.VectorDrawable;
import android.util.TypedValue;
import java.util.HashMap;

/**
 * Same optional device-local resources as Android RS. Never load code, a font
 * provider, an APK downloaded from the network, or a foreign app's user data.
 * The distributed APK has its own complete set of fallback drawings and fonts.
 */
final class RsResources {
    static final String APP="ru.yandex.music";
    private static volatile RsResources cached;
    private static boolean attempted;
    private final Typeface normal,medium,strong,display,headline;
    private final HashMap<String,Drawable.ConstantState> shapes=new HashMap<>();
    private static Typeface font(Resources res,String name){
        try{
            int id=res.getIdentifier(name,"font",APP);
            if(id==0)return null;
            TypedValue value=new TypedValue();
            res.getValue(id,value,true);
            if(value.string==null)return null;
            String path=value.string.toString();
            if(path.startsWith("res/")&&(path.endsWith(".ttf")||path.endsWith(".otf")))return res.getFont(id);
        }catch(RuntimeException unavailable){/* OS/package variant without this resource. */}
        return null;
    }
    private void symbol(Resources r,String local,String target){
        try{
            int id=r.getIdentifier(target,"drawable",APP);
            if(id==0)return;
            TypedValue value=new TypedValue();r.getValue(id,value,true);
            if(value.string==null||!value.string.toString().endsWith(".xml"))return;
            try(android.content.res.XmlResourceParser xml=r.getXml(id)){
                for(int i=0;i<32;i++){
                    int event=xml.next();
                    if(event==org.xmlpull.v1.XmlPullParser.END_DOCUMENT)return;
                    if(event!=org.xmlpull.v1.XmlPullParser.START_TAG)continue;
                    if(!"vector".equals(xml.getName()))return;
                    Drawable icon=VectorDrawable.createFromXmlInner(r,xml,xml,null);
                    if(icon instanceof VectorDrawable&&icon.getConstantState()!=null)shapes.put(local,icon.getConstantState());
                    return;
                }
            }
        }catch(Exception unavailable){/* Fall back per icon, never switch the entire theme. */}
    }
    private RsResources(Resources r){
        normal=font(r,"ys_text_regular");medium=font(r,"ys_text_medium");strong=font(r,"ys_text_bold");
        display=font(r,"ys_display_bold");headline=font(r,"ym_headline_black_font");
        symbol(r,"search","ic_search_24");symbol(r,"play","ic_play_32");
        symbol(r,"pause","ic_pause_32");symbol(r,"like","ic_like_unactive_24");
        symbol(r,"liked","ic_like_active_24");symbol(r,"burst","ic_android_my_wibe");
        symbol(r,"landing","ic_landing_default");symbol(r,"concert","ic_android_concerts_light_theme_default");
        symbol(r,"collection","ic_android_my_music_test_default");symbol(r,"collapse","ic_arrow_mid_down_24");
        symbol(r,"queue","ui_kit_ic_list_24");symbol(r,"share","ic_share_new_24");
        symbol(r,"playlist","ic_playlist_24");
        symbol(r,"menu","ic_more_24");symbol(r,"dislike","ic_dislike_24");
        symbol(r,"lyrics","ic_tracklyrics_24");symbol(r,"download","ui_kit_ic_download_24");
        symbol(r,"timer","ic_timer_24");symbol(r,"settings","ui_kit_ic_filter_24");
        symbol(r,"plus","ui_kit_ic_add_24");symbol(r,"right","ic_arrow_right_small");
        symbol(r,"check","ui_kit_ic_done_24");symbol(r,"sort","ic_sort_24");
        symbol(r,"explicit","ui_kit_ic_explicit_16");symbol(r,"expand","ui_kit_ic_full_screen_24");
        symbol(r,"listeners","ic_listeners_16");symbol(r,"attention","ui_kit_ic_circle_attention_outline_16");
        symbol(r,"trailer","ic_trailer_24");symbol(r,"chart","ic_chart_crown_20");
        symbol(r,"book","ic_book_24");symbol(r,"kids","ui_kit_ic_kids_24");
        symbol(r,"podcast","ic_podcast_24");symbol(r,"clip","ic_clip_24");
        symbol(r,"bolt","ic_lightning_16");symbol(r,"album","ic_album_24");
        symbol(r,"profile","ui_kit_ic_profile_24");symbol(r,"logout","ic_logout_24");
        symbol(r,"external","ui_kit_ic_open_new_24");
    }
    static synchronized void read(Context app){
        if(attempted)return;
        attempted=true;
        try{
            Resources resources=app.getPackageManager().getResourcesForApplication(APP);
            cached=new RsResources(resources);
        }catch(PackageManager.NameNotFoundException|RuntimeException absent){/* Optional. */}
    }
    static boolean hasFonts(){
        RsResources r=cached;
        return r!=null&&r.normal!=null&&r.strong!=null;
    }
    static Typeface type(int weight,boolean hero){
        RsResources r=cached;
        if(Art.blood)return null;
        if(r==null)return RsFonts.type(weight,hero);
        if(hero&&r.headline!=null)return r.headline;
        if(weight>=780&&r.display!=null)return r.display;
        Typeface match=weight>=640?r.strong:weight>=480?r.medium:r.normal;
        return match!=null?match:RsFonts.type(weight,hero);
    }
    // Original RS Android glyphs. In particular the five player tools
    // use fixed paths and are independent of any installed applications.
    private static int bundled(String id){
        switch(id){
            case "chevron":return R.drawable.rs_chevron;
            case "toTop":return R.drawable.rs_to_top;
            case "prevPage":return R.drawable.rs_prev_page;
            case "landing":return R.drawable.rs_landing;
            case "album":return R.drawable.rs_album;
            case "bolt":return R.drawable.rs_bolt;
            case "book":return R.drawable.rs_book;
            case "burst":return R.drawable.rs_burst;
            case "check":return R.drawable.rs_check;
            case "clip":return R.drawable.rs_clip;
            case "collapse":return R.drawable.rs_collapse;
            case "collection":return R.drawable.rs_collection;
            case "concert":return R.drawable.rs_concert;
            case "devices":return R.drawable.rs_devices;
            case "dislike":return R.drawable.rs_dislike;
            case "download":return R.drawable.rs_download;
            case "external":return R.drawable.rs_external;
            case "explicit":return R.drawable.rs_explicit;
            case "expand":return R.drawable.rs_expand;
            case "listeners":return R.drawable.rs_listeners;
            case "attention":return R.drawable.rs_attention;
            case "trailer":return R.drawable.rs_trailer;
            case "chart":return R.drawable.rs_chart;
            case "kids":return R.drawable.rs_kids;
            case "like":return R.drawable.rs_like;
            case "liked":return R.drawable.rs_liked;
            case "lyrics":return R.drawable.rs_lyrics;
            case "menu":return R.drawable.rs_menu;
            case "next":return R.drawable.rs_next;
            case "pause":return R.drawable.rs_pause;
            case "play":return R.drawable.rs_play;
            case "plus":return R.drawable.rs_plus;
            case "podcast":return R.drawable.rs_podcast;
            case "prev":return R.drawable.rs_prev;
            case "profile":return R.drawable.rs_profile;
            case "playlist":return R.drawable.rs_playlist;
            case "queue":return R.drawable.rs_queue;
            case "right":return R.drawable.rs_right;
            case "search":return R.drawable.rs_search;
            case "settings":return R.drawable.rs_settings;
            case "share":return R.drawable.rs_share;
            case "sort":return R.drawable.rs_sort;
            case "timer":return R.drawable.rs_timer;
            case "tool_lyrics":return R.drawable.rs_tool_lyrics;
            case "tool_quality":return R.drawable.rs_tool_quality;
            case "tool_repeat":return R.drawable.rs_tool_repeat;
            case "tool_repeat_one":return R.drawable.rs_tool_repeat_one;
            case "tool_shuffle":return R.drawable.rs_tool_shuffle;
            case "tool_timer":return R.drawable.rs_tool_timer;
            default:return 0;
        }
    }
    static Drawable symbol(String id){
        if(Art.blood)return null;
        Drawable original=optional(id);
        if(original!=null)return original;
        int local=bundled(id);
        return local==0?null:Core.app.getDrawable(local).mutate();
    }
    private static Drawable optional(String id){
        RsResources r=cached;
        if(r==null||Art.blood)return null;
        Drawable.ConstantState state=r.shapes.get(id);
        if(state==null)return null;
        try{return state.newDrawable().mutate();}catch(RuntimeException unavailable){return null;}
    }
}
