package app.local.yandexmusicbld;

import android.app.AlertDialog;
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
    private String previous,entries;
    private int linkOffset;
    private void scroll(ScrollView pane,int y){
        if(pane!=host.scroll||!"settings".equals(host.page))return;
        if(!on("transitions")||on("eco")||!android.animation.ValueAnimator.areAnimatorsEnabled())
            pane.scrollTo(0,y);
        else pane.smoothScrollTo(0,y);
    }
    void raise(){
        ScrollView pane=host.scroll;
        Art arrow=host.add(host.header,host.icon("back","","В начало настроек",PAPER,22),46,46);
        arrow.setRotation(90);arrow.setVisibility(View.INVISIBLE);
        arrow.setOnClickListener(v->scroll(pane,0));
        pane.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            int visibility=y>dp(24)?View.VISIBLE:View.INVISIBLE;
            if(arrow.getVisibility()!=visibility)arrow.setVisibility(visibility);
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
            if(i!=1)host.spacer(links,7);
            TextView link=host.add(links,host.one(name,14,685,PAPER),W,W);
            link.setGravity(Gravity.CENTER);host.inset(link,blood?15:14,blood?12:9);link.setMinimumHeight(dp(blood?44:40));
            link.setBackground(rounded(blood||light?PANEL:0xff0d0d10,dp(26)));host.hit(link,"","К разделу «"+name+"»");
            link.setOnClickListener(view->{
                View row=body.findViewWithTag("jump:"+key);
                if(row!=null){
                    android.graphics.Rect bounds=new android.graphics.Rect();
                    row.getDrawingRect(bounds);
                    body.offsetDescendantRectToMyCoords(row,bounds);
                    scroll(pane,Math.max(0,bounds.top-dp("appearance".equals(key)&&!blood?165:59)));
                }
            });
        }
        if(linkOffset>0)bar.post(()->{if(host.scroll==pane)bar.scrollTo(linkOffset,0);});
        bar.setOnScrollChangeListener((v,x,y,oldX,oldY)->{if(host.scroll==pane)linkOffset=x;});
    }
    void draw(){
        String raw=get("tabs");
        if(!raw.equals(previous)){entries=call("tabs","tabs",raw);previous=raw;}
        List<String[]> extra=new ArrayList<>();
        String[] parts=entries.split("\n");
        boolean side=host.sideNav();
        LinearLayout row=side?host.add(host.root,host.col(),88,F):host.add(host.root,host.row(),F,blood?62:64);
        if(side)row.setGravity(Gravity.CENTER);
        if(!blood&&host.page.equals("home"))row.setBackgroundColor(0xff030105);
        int cells=Math.min(5,parts.length);
        boolean active=false;
        for(String line:parts){
            String[] v=line.split("\t",-1);
            if(v.length!=4)continue;
            boolean selected=host.tab.equals(v[1]);
            if(v[0].equals("extra")){
                active|=selected;
                extra.add(v);
            }else mark(row,v[2],v[3],selected,cells).setOnClickListener(vw->open(v[1],v[2]));
        }
        if(!extra.isEmpty())mark(row,"Ещё","menu",active,cells).setOnClickListener(v->{
            String[] labels=new String[extra.size()];
            int selected=-1;
            for(int i=0;i<extra.size();i++){
                labels[i]=extra.get(i)[2];
                if(host.tab.equals(extra.get(i)[1]))selected=i;
            }
            new AlertDialog.Builder(host).setTitle("Ещё")
                .setSingleChoiceItems(labels,selected,(d,i)->{d.dismiss();open(extra.get(i)[1],labels[i]);})
                .setNeutralButton("Настроить",(d,i)->host.go("navigation")).show();
        });
    }
    private LinearLayout mark(LinearLayout row,String label,String icon,boolean selected,int count){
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
    void open(String id,String title){
        Journal.operation("tab",id,0);
        if(id.equals(host.tab)&&host.stack.isEmpty()&&!host.page.equals("settings")&&
            (host.page.equals(id)||host.page.equals("listing")||host.page.equals("browse"))){
            if(host.list!=null)host.list.smoothScrollToPosition(0);
            else host.scroll.smoothScrollTo(0,0);
            return;
        }
        switch(id){
            case "history":host.browse.listing("history","","",title,id);break;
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
