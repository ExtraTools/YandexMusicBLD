package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The device selector from sheets.slint. Only explicit row selection
 * requests playback transfer. Local audio routing remains available offline. */
final class RsDevices {
    private final Main m;
    private final Devices devices;
    private final RsPanel sheet;
    private final int epoch=Net.epoch;
    private final String origin;
    RsDevices(Main host,Devices model){
        m=host;devices=model;origin=m.page;
        sheet=new RsPanel(host,"Слушать на устройстве","Свернуть список устройств");
        // The title spans the sheet. Use the drag handle as a close button.
        FrameLayout top=(FrameLayout)sheet.label.getParent();
        sheet.collapse.setVisibility(View.GONE);
        sheet.label.getLayoutParams().width=dp(sheet.width-32);
        sheet.label.setAutoSizeTextTypeUniformWithConfiguration(15,22,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        sheet.label.setTypeface(type(700));
        top.setContentDescription("Свернуть список устройств");
        top.setOnClickListener(v->sheet.dialog.dismiss());
        sheet.dialog.setOnDismissListener(d->{if(m.options==d)m.options=null;});
    }
    private boolean valid(){
        return m.options==sheet.dialog&&sheet.dialog.isShowing()&&!m.isDestroyed()&&!m.isFinishing()
            &&epoch==Net.epoch&&origin.equals(m.page);
    }
    void show(boolean online){
        if(m.options!=null)m.options.dismiss();
        m.options=sheet.dialog;
        draw(new Devices.State(),online?"Ищем устройства…":"",false);
        sheet.present();
        if(online)devices.snapshot(this);
    }
    void ready(Devices.State state){
        if(!valid())return;
        if(state==null)draw(new Devices.State(),"Не удалось получить список устройств. Повторить",true);
        else draw(state,state.options.isEmpty()?"Открой Яндекс Музыку на другом устройстве":"",false);
        sheet.size(true);
    }
    private void draw(Devices.State state,String info,boolean retry){
        LinearLayout content=sheet.content;
        content.removeAllViews();
        m.spacer(content,2);
        LinearLayout group=m.add(content,m.col(),F,W);
        group.setBackground(rounded(Main.mix(SHEET,PAPER,.075f),dp(18)));
        group.setClipToOutline(true);
        boolean remote=state.remote();
        item(group,"Этот телефон",remote?"Перенести воспроизведение":"Текущее устройство",!remote,()->{
            if(remote)devices.target("");else devices.local();
        });
        for(String key:state.options.keySet()){
            m.add(group,new View(m),F,1).setBackgroundColor(LINE);
            boolean selected=key.equals(state.active);
            item(group,state.options.get(key),state.types.get(key),selected,()->{
                if(!selected)devices.target(key);
            });
        }
        if(!info.isEmpty()){
            TextView hint=m.add(content,m.txt(info,14,500,retry?MARK:DIM),F,W);
            hint.setGravity(Gravity.CENTER);hint.setMinHeight(dp(70));m.inset(hint,8,7);
            if(retry){
                m.hit(hint,"",info);
                hint.setOnClickListener(v->{
                    if(!valid())return;
                    draw(new Devices.State(),"Ищем устройства…",false);
                    sheet.size(true);devices.snapshot(this);
                });
            }
        }
    }
    private void item(LinearLayout group,String title,String subtitle,boolean selected,Runnable action){
        FrameLayout row=m.add(group,new FrameLayout(m),F,64);
        if(selected)row.setBackgroundColor(SELECTED);
        m.hit(row,"",title+". "+subtitle);row.setFocusable(true);row.setSelected(selected);
        m.layer(row,new Art(m,"devices",selected?MARK:PAPER,24),24,24,Gravity.START,16,20);
        int width=sheet.width-24;
        TextView name=m.layer(row,m.one(title,16,500,PAPER),width-96,24,Gravity.START,52,10);
        TextView note=m.layer(row,m.one(subtitle,13,450,DIM),width-96,20,Gravity.START,52,33);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if(selected)m.layer(row,new Art(m,"check",MARK,24),24,24,Gravity.START,width-40,20);
        row.setOnClickListener(v->{
            if(!valid()||!m.active)return;
            sheet.dialog.dismiss();action.run();
        });
    }
}
