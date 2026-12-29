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
    private String previous="";
    private final RsPanel sheet;
    RsQuality(Main host,LinearLayout content,RsPanel panel){
        m=host;body=content;sheet=panel;
        refresh();
    }
    void refresh(){
        Track track=current();
        String spec=track==null?"":Playback.signal(track,"signalTile");
        String active=get("quality"),next=active+"\n"+spec;
        if(next.equals(previous))return;
        previous=next;body.removeAllViews();
        if(track!=null&&(!Playback.formatFor(track).isEmpty()||track.local())){
            String[] parts=spec.split("\t",-1);
            if(parts.length==5){
                card(parts);
                m.spacer(body,4);
                m.add(body,m.one("Предпочитаемое качество",14,600,DIM),F,40);
            }
        }
        for(String row:call("qualityOptions","quality",active).split("\n")){
            String[] specRow=row.split("\t",-1);
            if(specRow.length>=5&&specRow[0].equals("item"))choice(specRow,active);
        }
        if(sheet!=null&&sheet.dialog.isShowing())sheet.size(true);
    }
    private void choice(String[] spec,String key){
        String id=spec[1],name=spec[2],hint=spec[3];
        boolean active=id.equals("quality:"+key);
        if(body.getChildCount()>0)m.spacer(body,4);
        LinearLayout row=m.add(body,m.row(),F,W);
        m.inset(row,12,12);
        row.setMinimumHeight(dp(68));row.setSelected(active);
        row.setContentDescription(name+". "+hint+(active?". Выбрано":""));
        row.setBackground(active?panel(SELECTED,18,(MARK&0x00ffffff)|0x40000000):rounded(Color.TRANSPARENT,dp(18)));
        row.setForeground(new RippleDrawable(ColorStateList.valueOf(LINE),null,rounded(-1,dp(18))));
        if(active){
            Art mark=m.add(row,new Art(m,"check",0xff111111,16),22,22);
            mark.setBackground(rounded(ACCENT,dp(11)));
        }else{
            View empty=m.add(row,new View(m),22,22);
            android.graphics.drawable.GradientDrawable edge=new android.graphics.drawable.GradientDrawable();
            edge.setCornerRadius(dp(11));edge.setStroke(dp(1.5f),DIM);
            empty.setBackground(edge);
        }
        m.spacer(row,12);
        LinearLayout lines=m.add(row,m.col(),0,W,1);
        m.add(lines,m.txt(name,16,600,PAPER),F,W);
        m.spacer(lines,3);
        m.add(lines,m.txt(hint,14,450,DIM),F,W);
        row.setOnClickListener(v->{
            if(active||!m.active||m.isFinishing())return;
            m.act(id);
            if(sheet!=null)refresh();
        });
    }
    private void card(String[] a){
        boolean oled=on("amoled");
        boolean info=!a[3].isEmpty();
        FrameLayout tile=m.add(body,new RsLibrary.Rounded(m),F,132);
        tile.setBackground(rounded(oled?0xff090909:0xff17151e,dp(18)));
        tile.setClipToOutline(true);
        if(!oled)m.layer(tile,new Glow(m),F,F,0,0,0);
        LinearLayout content=m.layer(tile,m.col(),F,F,0,0,0);
        m.inset(content,16,0);m.spacer(content,13);
        LinearLayout header=m.add(content,m.row(),F,22);
        m.add(header,new Art(m,"wave",ACCENT,16),16,16);m.spacer(header,7);
        TextView now=m.add(header,m.one("Сейчас играет",14,610,WHITE),0,F,1);
        now.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,TypedValue.COMPLEX_UNIT_DIP);
        m.add(header,m.one(a[2],13,500,0xdaffffff),W,F);
        m.spacer(content,5);
        LinearLayout format=m.add(content,m.row(),F,41);
        TextView codec=m.add(format,m.one(a[0],32,820,ACCENT),W,F);codec.setMaxWidth(dp(145));
        codec.setAutoSizeTextTypeUniformWithConfiguration(16,32,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(format,10);
        TextView rate=m.add(format,m.one(a[1],21,720,WHITE),0,F,1);
        rate.setAutoSizeTextTypeUniformWithConfiguration(12,21,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(content,8);
        m.add(content,new View(m),F,1).setBackgroundColor(0x21ffffff);
        LinearLayout last=m.add(content,m.row(),F,40);
        TextView detail=m.add(last,m.one(info?a[3]:"Параметры пока неизвестны",14,500,0xe6ffffff),0,F,1);
        detail.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,TypedValue.COMPLEX_UNIT_DIP);
        if(!a[4].isEmpty()){
            m.spacer(last,4);
            TextView mark=m.add(last,m.one(a[4],12,610,0xe6ffffff),W,F);
            mark.setMaxWidth(dp(84));
            mark.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,TypedValue.COMPLEX_UNIT_DIP);
        }
    }
    private static final class Glow extends View {
        final Paint paint=new Paint();
        Glow(Main m){
            super(m);
            paint.setShader(new RadialGradient(0,0,1,new int[]{0x9efa6923,0x63bd1d7f,0x005513ad},
                new float[]{0,.281f,1},Shader.TileMode.CLAMP));
        }
        @Override public void onDraw(Canvas c){
            c.translate(getWidth(),0);c.scale(1.14f*getWidth(),.805f*getHeight());
            c.drawCircle(0,0,1,paint);
        }
    }
}
