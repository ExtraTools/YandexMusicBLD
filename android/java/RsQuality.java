package app.local.yandexmusicbld;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;

/** Shared current-source card and four mutually exclusive quality options. */
final class RsQuality {
    private final Main m;
    private final LinearLayout body;
    private final RsPanel sheet;
    private final java.util.Map<String,Option> options=new java.util.LinkedHashMap<>();
    private final LinearLayout currentSource;
    private TextView source,value,badge,detail,now;
    private Track shown;
    private boolean opening;
    private String previous="";
    RsQuality(Main host,LinearLayout content,RsPanel panel){
        m=host;body=content;sheet=panel;
        currentSource=m.add(body,m.col(),F,W);
        currentSource.setVisibility(View.GONE);
        String active=get("quality");
        for(String row:call("qualityOptions","quality",active).split("\n")){
            String[] spec=row.split("\t",-1);
            if(spec.length>=5&&spec[0].equals("item"))choice(spec,active);
        }
        refresh();
    }
    void refresh(){
        String active="quality:"+get("quality");
        for(java.util.Map.Entry<String,Option> entry:options.entrySet())
            entry.getValue().select(active.equals(entry.getKey()));
        Track track=current();
        String spec=track==null?"":Playback.signal(track,"signalTile");
        boolean pending=track!=null&&Playback.opening(track);
        if(track==shown&&spec.equals(previous)&&pending==opening)return;
        previous=spec;shown=track;opening=pending;
        int was=currentSource.getVisibility();
        if(track==null)currentSource.setVisibility(View.GONE);
        else{
            String[] parts=spec.split("\t",-1);
            if(parts.length==5){
                if(value==null)buildCard();
                bind(parts,track);
                currentSource.setVisibility(View.VISIBLE);
            }
        }
        if(was!=currentSource.getVisibility()&&sheet!=null&&sheet.dialog.isShowing())sheet.fit();
    }
    /** Identical radio rows for streaming and downloads. Selection can be
     * previewed without replacing the panel, losing focus or scroll position. */
    static final class Option {
        final LinearLayout row;
        private final View mark;
        private final String description;
        private boolean bound;
        Option(Main m,LinearLayout body,String name,String hint,String amount,boolean active){
            row=m.add(body,m.row(),F,W);
            // The dot is centered against the whole text block. Android's
            // baseline pass would measure the weighted block a second time.
            row.setBaselineAligned(false);
            m.inset(row,12,12);
            row.setMinimumHeight(dp(68));row.setFocusable(true);
            row.setForeground(new RippleDrawable(ColorStateList.valueOf(LINE),null,rounded(-1,dp(18))));
            FrameLayout dot=m.add(row,new FrameLayout(m),22,22);
            mark=m.layer(dot,new Art(m,"check",0xff111111,16),22,22,0,0,0);
            LinearLayout lines=m.add(row,m.col(),0,W,1);
            ((LinearLayout.LayoutParams)lines.getLayoutParams()).leftMargin=dp(12);
            if(amount.isEmpty())m.add(lines,m.txt(name,16,600,PAPER),F,W);
            else{
                // Only the download sheet has a file size on the right.
                LinearLayout heading=m.add(lines,m.row(),F,W);
                m.add(heading,m.txt(name,16,600,PAPER),0,W,1);
                TextView bytes=m.add(heading,m.one(amount,14,600,PAPER),W,W);
                ((LinearLayout.LayoutParams)bytes.getLayoutParams()).leftMargin=dp(6);
            }
            if(!hint.isEmpty()){
                TextView subtitle=m.add(lines,m.txt(hint,14,400,DIM),F,W);
                ((LinearLayout.LayoutParams)subtitle.getLayoutParams()).topMargin=dp(3);
            }
            description=name+". "+hint+(amount.isEmpty()?"":" "+amount);
            row.setAccessibilityDelegate(new View.AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View view,android.view.accessibility.AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(view,info);
                    info.setClassName("android.widget.RadioButton");info.setCheckable(true);info.setChecked(view.isSelected());
                }
            });
            select(active);
        }
        void select(boolean on){
            if(bound&&row.isSelected()==on)return;
            boolean animate=bound&&row.isShown()&&RsStrip.effects();
            if(bound){
                mark.animate().cancel();mark.setAlpha(1f);mark.setScaleX(1f);mark.setScaleY(1f);
            }
            bound=true;
            row.setSelected(on);
            row.setContentDescription(description+(on?". Выбрано":""));
            row.setBackground(on?panel(SELECTED,18,(MARK&0x00ffffff)|0x40000000):rounded(Color.TRANSPARENT,dp(18)));
            android.graphics.drawable.GradientDrawable edge=new android.graphics.drawable.GradientDrawable();
            edge.setCornerRadius(dp(11));
            if(on)edge.setColor(ACCENT);else edge.setStroke(Math.max(1,dp(1.5f)),DIM);
            ((View)mark.getParent()).setBackground(edge);
            mark.setVisibility(on?View.VISIBLE:View.INVISIBLE);
            if(animate&&on){
                mark.setScaleX(.72f);mark.setScaleY(.72f);mark.setAlpha(.38f);
                mark.animate().alpha(1).scaleX(1).scaleY(1).setDuration(175).setInterpolator(RsMotion.MOVE).start();
            }
        }
    }
    private void choice(String[] spec,String key){
        String id=spec[1];
        if(!options.isEmpty())m.spacer(body,4);
        Option option=new Option(m,body,spec[2],spec[3],"",id.equals("quality:"+key));
        options.put(id,option);
        option.row.setOnClickListener(v->{
            if(!option.row.isSelected()&&m.active&&!m.isFinishing())m.act(id);
        });
    }
    // A decoder may report format, then sample rate and depth in separate
    // callbacks. Leave the card height, option rows and focus untouched.
    private void bind(String[] a,Track track){
        String codec=a[0].startsWith("save:")||a[0].startsWith("Формат пока")?"Аудио":a[0];
        String headline=!a[4].isEmpty()?a[4]:codec;
        java.util.ArrayList<String> metrics=new java.util.ArrayList<>();
        if(!a[1].isEmpty())metrics.add(a[1]);
        for(String field:a[3].split("  ·  ")){
            if(field.isEmpty())continue;
            if(field.endsWith("кбит/с")&&headline.equals(codec))headline=field;
            else metrics.add(field);
        }
        // Keep the source useful even on players that only report a codec.
        String foot=metrics.isEmpty()?track.title+(track.artist.isEmpty()?"":" · "+track.artist):String.join(" · ",metrics);
        boolean known=!"Аудио".equals(codec);
        source.setText(a[2]);
        now.setText(opening?"Подготовка звука":known?"Текущий трек":"Выбранный трек");
        value.setText(known?headline:track.title);
        if(!known)foot=opening?"Определяем качество…":"Качество появится при запуске";
        badge.setVisibility(known&&!headline.equals(codec)?View.VISIBLE:View.GONE);
        badge.setText(codec);
        detail.setText(foot);detail.setContentDescription(foot);
    }
    private void buildCard(){
        boolean oled=on("amoled");
        int row=m.lineBox(21),foot=m.lineBox(26);
        FrameLayout tile=m.add(currentSource,new RsLibrary.Rounded(m),F,114+row-21+foot-26);
        tile.setBackground(rounded(oled?0xff090909:0xff17151e,dp(20)));
        tile.setClipToOutline(true);
        if(!oled)m.layer(tile,new Glow(m),F,F,0,0,0);
        LinearLayout content=m.layer(tile,m.col(),F,F,0,0,0);
        m.inset(content,16,0);m.spacer(content,12);
        LinearLayout header=m.add(content,m.row(),F,row);
        m.add(header,new SignalMark(m,ACCENT),16,15);m.spacer(header,7);
        now=m.add(header,m.one("",14,610,WHITE),0,F,1);
        now.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,TypedValue.COMPLEX_UNIT_DIP);
        source=m.add(header,m.one("",13,500,0xdaffffff),W,F);
        m.spacer(content,4);
        LinearLayout format=m.add(content,m.row(),F,39);
        value=m.add(format,m.one("",28,820,ACCENT),0,F,1);
        value.setAutoSizeTextTypeUniformWithConfiguration(14,28,1,TypedValue.COMPLEX_UNIT_DIP);
        badge=m.add(format,m.one("",12,750,WHITE),W,25);
        ((LinearLayout.LayoutParams)badge.getLayoutParams()).leftMargin=dp(8);
        badge.setMaxWidth(dp(86));badge.setGravity(Gravity.CENTER);m.inset(badge,10,0);
        badge.setBackground(panel(0x18ffffff,13,0x24ffffff));
        badge.setAutoSizeTextTypeUniformWithConfiguration(10,12,1,TypedValue.COMPLEX_UNIT_DIP);
        detail=m.add(content,m.one("",14,520,0xe6ffffff),F,foot);
        detail.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(currentSource,4);
        m.add(currentSource,m.one("Качество для следующих треков",14,600,DIM),F,40);
        m.spacer(currentSource,4);
    }
    private static final class Glow extends View {
        final Paint paint=new Paint();
        Glow(Main m){
            super(m);
            paint.setShader(new RadialGradient(0,0,1,new int[]{0x9efa6923,0x63bd1d7f,0x005513ad},
                new float[]{0,.16f/.57f,1},Shader.TileMode.CLAMP));
        }
        @Override public void onDraw(Canvas c){
            c.translate(getWidth(),0);c.scale(.80610173f*getWidth(),.80610173f*getHeight());
            c.drawCircle(0,0,1,paint);
        }
    }
}
