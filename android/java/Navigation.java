package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class Navigation {
    private final Main host;
    Navigation(Main activity){host=activity;}
    private String previous,entries,lastChosen="";
    private boolean changing;
    // A transitioning page keeps its live bar until its last frame. Only
    // detached, content-independent phone bars can be used again.
    private final ArrayList<PhoneBar> idle=new ArrayList<>(2);
    void trim(){idle.clear();}
    final class PhoneBar extends LinearLayout {
        final String model=entries,tab=host.tab,palette=Art.paletteKey();
        final boolean home=host.page.equals("home");
        final int cell=dp(64);
        PhoneBar(){
            super(host);
            setGravity(Gravity.CENTER_VERTICAL);
            if(home)setBackgroundColor(0xff030105);
        }
        boolean matches(){
            return model.equals(entries)&&tab.equals(host.tab)&&home==host.page.equals("home")&&
                palette.equals(Art.paletteKey())&&cell==dp(64);
        }
        void retire(){
            if(getParent()!=null||isAttachedToWindow()||!model.equals(entries)||host.isFinishing())return;
            for(int i=0;i<getChildCount();i++){
                FrameLayout button=(FrameLayout)getChildAt(i);
                button.setPressed(false);
                button.jumpDrawablesToCurrentState();
                if(button.isSelected()){
                    View glyph=button.getChildAt(0);
                    glyph.animate().cancel();glyph.setScaleX(1f);glyph.setScaleY(1f);
                }
            }
            if(idle.size()==2)idle.remove(0);
            idle.add(this);
        }
    }
    private void select(View glyph){
        glyph.setScaleX(.84f);glyph.setScaleY(.84f);
        glyph.animate().scaleX(1).scaleY(1).setDuration(180).setInterpolator(RsStrip.EASE).start();
    }
    private boolean restore(){
        for(int i=idle.size()-1;i>=0;i--){
            PhoneBar row=idle.get(i);
            if(!row.matches())continue;
            idle.remove(i);
            host.add(host.root,row,F,64);
            if(changing)for(int j=0;j<row.getChildCount();j++){
                FrameLayout cell=(FrameLayout)row.getChildAt(j);
                if(cell.isSelected())select(cell.getChildAt(0));
            }
            return true;
        }
        return false;
    }
    private int linkOffset;
    private void scroll(ScrollView pane,int y){
        if(pane!=host.scroll||!"settings".equals(host.page))return;
        if(!RsStrip.effects())
            pane.scrollTo(0,y);
        else pane.smoothScrollTo(0,y);
    }
    void raise(){
        ScrollView pane=host.scroll;
        Art arrow=host.add(host.header,host.icon("toTop","","В начало настроек",PAPER,24),48,48);
        arrow.setVisibility(View.INVISIBLE);
        arrow.setOnClickListener(v->scroll(pane,0));
        pane.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            int visibility=y>dp(108)?View.VISIBLE:View.INVISIBLE;
            if(arrow.getVisibility()!=visibility)arrow.setVisibility(visibility);
            if(pane==host.scroll){
                if(y>dp(1)&&oldY<=dp(1)){
                    android.graphics.drawable.ColorDrawable rule=new android.graphics.drawable.ColorDrawable(LINE);
                    android.graphics.drawable.LayerDrawable line=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{rule});
                    line.setLayerHeight(0,Math.max(1,dp(1)));line.setLayerGravity(0,Gravity.BOTTOM|Gravity.FILL_HORIZONTAL);
                    host.header.setForeground(line);
                }else if(y<=dp(1)&&oldY>dp(1))host.header.setForeground(null);
            }
        });
    }
    void jumps(String[] steps){
        ScrollView pane=host.scroll;
        LinearLayout body=host.body;
        HorizontalScrollView bar=host.add(body,new HorizontalScrollView(host),F,W);
        bar.setHorizontalScrollBarEnabled(false);bar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bar.setClipToPadding(false);host.inset(bar,16,4);
        LinearLayout links=host.row();bar.addView(links);
        for(int i=1;i+1<steps.length;i+=2){
            String key=steps[i],name=steps[i+1];
            if(i!=1)host.spacer(links,6);
            TextView link=host.add(links,host.one(name,14,685,PAPER),W,W);
            link.setGravity(Gravity.CENTER);host.inset(link,14,9);link.setMinimumHeight(dp(40));
            link.setBackground(rounded(PANEL,dp(20)));host.hit(link,"","К разделу «"+name+"»");
            link.setOnClickListener(view->{
                View section=body.findViewWithTag("section:"+key);
                View row=section!=null?section:body.findViewWithTag("jump:"+key);
                if(row!=null){
                    android.graphics.Rect bounds=new android.graphics.Rect();
                    row.getDrawingRect(bounds);
                    body.offsetDescendantRectToMyCoords(row,bounds);
                    scroll(pane,Math.max(0,bounds.top-(section==null?dp(59):0)));
                }
            });
        }
        if(linkOffset>0)Gestures.firstLayout(bar,()->{if(host.scroll==pane)bar.scrollTo(linkOffset,0);});
        bar.setOnScrollChangeListener((v,x,y,oldX,oldY)->{if(host.scroll==pane)linkOffset=x;});
    }
    void settle(){lastChosen=host.tab;}
    void draw(){
        changing=!lastChosen.isEmpty()&&!lastChosen.equals(host.tab)&&RsStrip.effects();
        lastChosen=host.tab;
        String raw=get("tabs");
        if(!raw.equals(previous)){trim();entries=call("tabs","tabs",raw);previous=raw;}
        boolean side=host.sideNav();
        if(!side&&restore())return;
        List<String[]> extra=new ArrayList<>();
        String[] parts=entries.split("\n");
        LinearLayout row=side?host.add(host.root,host.col(),88,F):host.add(host.root,new PhoneBar(),F,64);
        if(side){
            row.setGravity(Gravity.CENTER);
            boolean home=host.page.equals("home");
            row.setBackgroundColor(home?0xff030105:PANEL);
            android.graphics.drawable.GradientDrawable edge=rounded(home?0x1affffff:LINE,0);
            edge.setSize(dp(1),dp(host.viewport(true)));
            row.setForegroundGravity(Gravity.END|Gravity.FILL_VERTICAL);
            row.setForeground(edge);
        }
        int cells=Math.min(5,parts.length);
        boolean active=false;
        for(String line:parts){
            String[] v=line.split("\t",-1);
            if(v.length!=4)continue;
            boolean selected=host.tab.equals(v[1]);
            if(v[0].equals("extra")){
                active|=selected;
                extra.add(v);
            }else mark(row,v[2],glyph(v[1],v[3]),selected,cells).setOnClickListener(vw->open(v[1],v[2]));
        }
        if(extra.isEmpty())return;
        View more=mark(row,"Ещё","menu",active,cells);more.setTag("nav-extra");
        more.setOnClickListener(v->moreTabs(extra));
    }
    static String glyph(String id,String fallback){
        switch(id){
            case "home":return "nav_wave";
            case "overview":return "nav_overview";
            case "concerts":return "nav_concert";
            case "collection":return "nav_collection";
            case "likes":return "nav_heart";
            case "history":return "nav_history";
            case "playlists":return "playlist";
            case "favoriteArtists":return "listeners";
            default:return fallback;
        }
    }
    private void moreTabs(List<String[]> extra){
        if(!host.active||host.isFinishing())return;
        if(host.options!=null)host.options.dismiss();
        String origin=host.page,order=get("tabs");
        int epoch=Net.epoch;
        RsPanel p=new RsPanel(host,"Ещё","Закрыть");
        p.headingLeft();
        ((View)p.label.getParent()).getLayoutParams().height=dp(62);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)p.label.getLayoutParams();
        lp.topMargin=dp(24);lp.height=dp(36);lp.width=dp(p.width-40);
        p.label.setLayoutParams(lp);
        p.label.setTextSize(24);p.label.setTypeface(type(800));
        p.label.setTooltipText("Настроить нижнюю панель");
        p.label.setOnLongClickListener(v->{p.dialog.dismiss();host.go("navigation");return true;});
        p.content.setPadding(dp(8),0,dp(8),dp(14));
        for(String[] item:extra){
            String key=item[1],name=key.equals("likes")?"Мне нравится":key.equals("favoriteArtists")?"Любимые исполнители":item[2];
            boolean active=host.tab.equals(key);
            LinearLayout row=host.add(p.content,host.row(),F,56);
            host.inset(row,14,0);host.hit(row,"",name);row.setSelected(active);
            if(active)row.setBackground(rounded(SELECTED,dp(16)));
            host.add(row,new Art(host,glyph(key,item[3]),active?MARK:PAPER,24),24,24);
            host.spacer(row,16);
            host.add(row,host.one(name,16,active?700:500,PAPER),0,F,1);
            row.setOnClickListener(v->{
                if(host.options!=p.dialog||!p.dialog.isShowing())return;
                p.dialog.dismiss();
                if(host.active&&host.page.equals(origin)&&Net.epoch==epoch&&order.equals(get("tabs")))open(key,name);
            });
        }
        host.options=p.dialog;
        p.dialog.setOnDismissListener(d->{if(host.options==p.dialog)host.options=null;});
        p.present();
    }
    private View mark(LinearLayout row,String label,String icon,boolean selected,int count){
        boolean rail=host.sideNav(),home=host.page.equals("home");
        int cell=rail?Math.min(60,host.viewport(true)/count):64;
        FrameLayout button=rail?host.add(row,new FrameLayout(host),80,cell):
            host.add(row,new FrameLayout(host),0,F,1);
        // Keep the entire cell as the hit target. The floating glyph has no
        // backing plate at rest, even for the current destination.
        int tint=selected?(home||!light?ACCENT:PAPER):(home?0xff929298:DIM);
        int size=rail?24:28;
        int gravity=rail?Gravity.TOP|Gravity.CENTER_HORIZONTAL:Gravity.CENTER;
        int y=rail?Math.max(0,(cell-48)/2):0;
        String face=selected&&icon.equals("nav_heart")?"liked":icon;
        Art symbol=host.layer(button,new Art(host,face,tint,size),size,size,gravity,0,y);
        symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.RippleDrawable ripple=new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x28000000|(tint&0x00ffffff)),null,rounded(WHITE,dp(22)));
        View press=host.layer(button,new View(host),44,44,Gravity.CENTER,0,0);
        press.setBackground(ripple);press.setDuplicateParentStateEnabled(true);
        if(selected&&changing)select(symbol);
        // Wide-screen side rails have room for labels. A compact phone bar
        // exposes the same names to TalkBack and mouse/keyboard users.
        if(rail&&cell>=44){
            TextView text=host.layer(button,host.one(label,12,selected?700:500,tint),
                F,16,gravity,0,y+27);
            text.setGravity(Gravity.CENTER);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            text.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        }
        button.setContentDescription(label);button.setSelected(selected);
        button.setFocusable(true);
        button.setOnLongClickListener(v->{host.go("navigation");return true;});
        return button;
    }
    void open(String id,String title){
        Journal.operation("tab",id,0);
        if(id.equals(host.tab)&&host.stack.isEmpty()&&!host.page.equals("settings")&&
            (host.page.equals(id)||host.page.equals("listing")||host.page.equals("browse"))){
            if(host.list!=null){
                // Keep a second tap bounded even at the end of a large library.
                if(!RsStrip.effects())host.list.setSelectionFromTop(0,0);
                else host.list.smoothScrollToPositionFromTop(0,0,270);
            }else if(RsStrip.effects())host.scroll.smoothScrollTo(0,0);
            else host.scroll.scrollTo(0,0);
            return;
        }
        switch(id){
            case "blocked":host.browse.browse("dislikes","",id);break;
            case "history":host.browse.browse("timeline","",id);break;
            case "playlists":case "favoriteArtists":case "favoriteAlbums":host.browse.browse(id,"",id);break;
            default:host.switchTab(id);break;
        }
    }
    void edit(String id,String direction){
        String updated=call("editTabs","tabs",get("tabs"),"id",id,"direction",direction);
        if(updated.isEmpty())return;
        if(!direction.equals("reset")&&updated.equals(get("tabs"))){host.toast("Оставь хотя бы один раздел");return;}
        put("tabs",updated);host.changed();
    }
}
