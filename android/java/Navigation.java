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
    private int linkOffset;
    private void scroll(ScrollView pane,int y){
        if(pane!=host.scroll||!"settings".equals(host.page))return;
        if(!on("transitions")||on("eco")||!android.animation.ValueAnimator.areAnimatorsEnabled())
            pane.scrollTo(0,y);
        else pane.smoothScrollTo(0,y);
    }
    void raise(){
        ScrollView pane=host.scroll;
        Art arrow=host.add(host.header,host.icon(blood?"back":"toTop","","В начало настроек",PAPER,blood?22:24),48,48);
        if(blood)arrow.setRotation(90);
        arrow.setVisibility(View.INVISIBLE);
        arrow.setOnClickListener(v->scroll(pane,0));
        pane.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            int visibility=y>dp(blood?24:108)?View.VISIBLE:View.INVISIBLE;
            if(arrow.getVisibility()!=visibility)arrow.setVisibility(visibility);
            if(!blood&&pane==host.scroll){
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
        bar.setClipToPadding(false);host.inset(bar,blood?17:16,blood?3:4);
        LinearLayout links=host.row();bar.addView(links);
        for(int i=1;i+1<steps.length;i+=2){
            String key=steps[i],name=steps[i+1];
            if(i!=1)host.spacer(links,blood?7:6);
            TextView link=host.add(links,host.one(name,14,685,PAPER),W,W);
            link.setGravity(Gravity.CENTER);host.inset(link,blood?15:14,blood?12:9);link.setMinimumHeight(dp(blood?44:40));
            link.setBackground(rounded(PANEL,dp(blood?26:20)));host.hit(link,"","К разделу «"+name+"»");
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
        if(linkOffset>0)bar.post(()->{if(host.scroll==pane)bar.scrollTo(linkOffset,0);});
        bar.setOnScrollChangeListener((v,x,y,oldX,oldY)->{if(host.scroll==pane)linkOffset=x;});
    }
    void settle(){lastChosen=host.tab;}
    void draw(){
        changing=!lastChosen.isEmpty()&&!lastChosen.equals(host.tab)&&!blood&&RsStrip.effects();
        lastChosen=host.tab;
        String raw=get("tabs");
        if(!raw.equals(previous)){entries=call("tabs","tabs",raw);previous=raw;}
        List<String[]> extra=new ArrayList<>();
        String[] parts=entries.split("\n");
        boolean side=host.sideNav();
        LinearLayout row=side?host.add(host.root,host.col(),88,F):host.add(host.root,host.row(),F,blood?62:64);
        if(side){
            row.setGravity(Gravity.CENTER);
            boolean home=host.page.equals("home");
            row.setBackgroundColor(home?0xff030105:host.page.equals("testing")?RsTesting.BACK:PANEL);
            android.graphics.drawable.GradientDrawable edge=rounded(home?0x1affffff:LINE,0);
            edge.setSize(dp(1),dp(host.viewport(true)));
            row.setForegroundGravity(Gravity.END|Gravity.FILL_VERTICAL);
            row.setForeground(edge);
        }else if(!blood&&host.page.equals("home"))row.setBackgroundColor(0xff030105);
        int cells=Math.min(5,parts.length);
        boolean active=false;
        for(String line:parts){
            String[] v=line.split("\t",-1);
            if(v.length!=4)continue;
            boolean selected=host.tab.equals(v[1]);
            if(v[0].equals("extra")){
                active|=selected;
                extra.add(v);
            }else mark(row,v[2],blood?v[3]:glyph(v[1],v[3]),selected,cells).setOnClickListener(vw->open(v[1],v[2]));
        }
        if(extra.isEmpty())return;
        View more=mark(row,"Ещё","menu",active,cells);more.setTag("nav-extra");
        more.setOnClickListener(v->{
            if(!blood){moreTabs(extra);return;}
            String[] labels=new String[extra.size()];
            int selected=-1;
            for(int i=0;i<extra.size();i++){
                labels[i]=extra.get(i)[2];
                if(host.tab.equals(extra.get(i)[1]))selected=i;
            }
            new RsPrompt(host).setTitle("Ещё")
                .setSingleChoiceItems(labels,selected,(d,i)->{d.dismiss();open(extra.get(i)[1],labels[i]);})
                .setNeutralButton("Настроить",(d,i)->host.go("navigation")).show();
        });
    }
    static String glyph(String id,String fallback){
        switch(id){
            case "history":return "timer";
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
        if(!blood)return rsMark(row,label,icon,selected,count);
        LinearLayout button=host.sideNav()?host.add(row,host.col(),F,Math.min(76,host.viewport(true)/count)):host.add(row,host.col(),0,F,1);
        button.setGravity(Gravity.CENTER);
        host.hit(button,"",label);button.setSelected(selected);
        boolean over=!blood&&host.page.equals("home");
        if(!blood&&icon.equals("wave"))icon="burst";
        int accent=selected?ON_ACCENT:over?0xffb4b4bf:DIM;
        Art mark=host.add(button,new Art(host,icon,accent,blood?22:24),blood?52:56,blood?30:32);
        if(selected)mark.setBackground(primaryFill(dp(18)));
        host.spacer(button,3);
        int tint=over?selected?WHITE:0xffb4b4bf:selected?PAPER:DIM;
        TextView text=host.add(button,host.one(label,blood?11:12,selected?790:540,tint),F,blood?W:16);
        text.setGravity(Gravity.CENTER);
        if(count>3)text.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setOnLongClickListener(v->{host.go("navigation");return true;});
        return button;
    }
    private View rsMark(LinearLayout row,String label,String icon,boolean selected,int count){
        boolean rail=host.sideNav(),home=host.page.equals("home"),silk=host.page.equals("testing");
        int cell=rail?Math.min(60,host.viewport(true)/count):64;
        int span=rail?80:Math.max(1,host.contentWidth()/count);
        FrameLayout button=rail?host.add(row,new FrameLayout(host),80,cell):
            host.add(row,new FrameLayout(host),0,F,1);
        int tint=home||silk?selected?WHITE:0xbfffffff:selected?PAPER:DIM;
        int y=Math.max(0,Math.min(5,(cell-54)/2));
        int width=Math.max(20,Math.min(56,span-4));
        int center=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
        View background=host.layer(button,new View(host),selected?width:Math.min(width,32),32,center,0,y);
        android.graphics.drawable.StateListDrawable capsule=new android.graphics.drawable.StateListDrawable();
        capsule.addState(new int[]{android.R.attr.state_pressed},rounded(selected?(silk?0xffba0923:0xffffda00):((tint&0xffffff)|0x24_000000),dp(16)));
        capsule.addState(new int[0],rounded(selected?(silk?0xffe00021:ACCENT):0,dp(16)));background.setDuplicateParentStateEnabled(true);
        background.setBackground(capsule);
        if(selected&&changing){
            background.setScaleX(Math.min(1,32f/width));
            background.animate().scaleX(1).setDuration(200).setInterpolator(RsStrip.EASE).start();
        }
        host.layer(button,new Art(host,"wave".equals(icon)?"burst":icon,selected?(silk?WHITE:0xff141414):tint,24),24,24,center,0,y+4);
        TextView text=host.layer(button,host.one(label,Math.max(10,Math.min(12,span/6.1f)),selected?700:500,tint),
            F,16,center,0,Math.max(0,Math.min(39,cell-18)));
        text.setGravity(Gravity.CENTER);text.setAutoSizeTextTypeUniformWithConfiguration(9,Math.max(10,Math.min(12,Math.round(span/6.1f))),1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        button.setContentDescription(label);button.setSelected(selected);
        button.setOnLongClickListener(v->{host.go("navigation");return true;});
        return button;
    }
    void open(String id,String title){
        Journal.operation("tab",id,0);
        if(id.equals(host.tab)&&host.stack.isEmpty()&&!host.page.equals("settings")&&
            (host.page.equals(id)||host.page.equals("listing")||host.page.equals("browse"))){
            if(host.list!=null)host.list.smoothScrollToPosition(0);
            else host.scroll.smoothScrollTo(0,0);
            return;
        }
        switch(id){
            case "blocked":if(blood)host.switchTab(id);else host.browse.browse("dislikes","",id);break;
            case "history":if(blood)host.browse.listing("history","","",title,id);else host.browse.browse("timeline","",id);break;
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
    void choice(String[] f){
        LinearLayout row=host.add(host.body,host.row(),F,58);host.inset(row,13,0);
        boolean included=f[4].equals("1");
        host.add(row,new Art(host,f[3],included?MARK:DIM,22),39,48);
        TextView text=host.add(row,host.one(f[2],15,720,PAPER),0,F,1);
        LinearLayout controls=host.add(row,host.row(),W,F);
        if(included){
            for(int i=0;i<2;i++){
                if(f[i+5].equals("1")){
                    boolean up=i==0;
                    Art a=host.add(controls,host.icon("right","",(up?"Выше, ":"Ниже, ")+f[2],DIM,19),44,48);
                    a.setRotation(up?-90:90);a.setOnClickListener(v->edit(f[1],up?"up":"down"));
                }else host.spacer(controls,44);
            }
        }
        CheckBox check=host.add(controls,new CheckBox(host),46,48);
        check.setChecked(included);check.setContentDescription(f[2]);
        check.setOnClickListener(v->{check.setChecked(included);edit(f[1],"toggle");});
        text.setOnClickListener(v->check.performClick());
        row.setOnClickListener(v->check.performClick());
    }
}
