package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class Profile {
    private static int checked=-1,saving=-1,revision;
    static boolean savingAi(){return saving==Net.epoch;}
    static void fetchRecommendations(){
        int e=Net.epoch;
        if(!Net.signed()||on("offline")||checked==e||saving==e)return;
        checked=e;int ticket=++revision;
        Net.async(e,()->{
            try{
                String value=Net.decode("accountSettings",Net.bytes("accountSettings","",""));
                Net.ui.post(()->{
                    if(e!=Net.epoch||ticket!=revision||value.isEmpty()||value.equals(get("lessAi")))return;
                    put("lessAi",value);update();
                });
            }catch(Exception ex){
                Journal.operation("api_error","accountSettings",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{if(e==Net.epoch&&ticket==revision)checked=-1;});
            }
        });
    }
    static void reduceAi(Main main){
        if(!Net.signed()){main.login();return;}
        if(on("offline")){main.toast("Чтобы изменить настройку аккаунта, выйди из офлайн-режима");return;}
        if(savingAi())return;
        int e=Net.epoch;
        saving=e;revision++;
        String value=on("lessAi")?"0":"1";update();
        Net.async(e,()->{
            try{
                Net.api("reduceAi","",value);
                Net.ui.post(()->{
                    if(Net.epoch!=e)return;
                    saving=-1;checked=e;put("lessAi",value);update();
                });
            }catch(Exception ex){
                Journal.operation("api_error","reduceAi",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    saving=-1;checked=-1;update();
                    Toast.makeText(app,"Не удалось изменить настройку. "+Net.explain(ex),Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
    static void shortcuts(Main main){
        String[] ids={"equalizer","storage","updates"};
        String[] titles={"Эквалайзер","Память","Обновления"};
        String[] icons={"wave","album","download"};
        LinearLayout row=main.add(main.body,main.row(),F,100);main.inset(row,14,7);
        for(int i=0;i<ids.length;i++){
            if(i>0)main.spacer(row,7);
            LinearLayout tile=main.add(row,main.col(),0,F,1);tile.setGravity(Gravity.CENTER);
            tile.setBackground(rounded(PANEL,dp(16)));main.hit(tile,ids[i],titles[i]);
            main.add(tile,new Art(main,icons[i],MARK,23),44,36);
            TextView word=main.add(tile,main.one(titles[i],12,740,PAPER),F,25);
            word.setGravity(Gravity.CENTER);
            word.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        }
    }
    static void open(Main main,String uri){
        try{
            Uri page=Uri.parse(uri);if(!"https".equals(page.getScheme()))return;
            main.startActivity(new Intent(Intent.ACTION_VIEW,page).addCategory(Intent.CATEGORY_BROWSABLE));
        }catch(ActivityNotFoundException e){main.toast("Нет браузера для ссылки");}
    }
    static void licenses(Main main){
        String[] labels={"YandexMusicBLD и RS · GPLv3","Blood · MIT","Компоненты Blood","Unicode","Manrope · OFL","Java-WebSocket · MIT","SLF4J · MIT"};
        String[] files={"GPL-3.0.txt","LICENSE-Blood.txt","Blood-notices.txt","UNICODE-LICENSE.txt","OFL.txt","LICENSE-Java-WebSocket.txt","LICENSE-slf4j.txt"};
        new AlertDialog.Builder(main).setTitle("Компоненты и лицензии").setItems(labels,(d,i)->{
            Main.worker.execute(()->{
                try(BufferedReader text=new BufferedReader(new InputStreamReader(main.getAssets().open(files[i]),StandardCharsets.UTF_8))){
                    StringBuilder body=new StringBuilder();String line;
                    while((line=text.readLine())!=null)body.append(line).append('\n');
                    main.h.post(()->{
                        if(!main.active||main.isDestroyed())return;
                        ScrollView panel=new ScrollView(main);TextView word=main.txt(body.toString(),13,510,PAPER);word.setTextIsSelectable(true);
                        main.inset(word,20,12);panel.addView(word,new FrameLayout.LayoutParams(F,W));
                        new AlertDialog.Builder(main).setTitle(labels[i]).setView(panel).setPositiveButton("Закрыть",null).show();
                    });
                }catch(IOException e){main.h.post(()->main.toast("Текст лицензии недоступен"));}
            });
        }).setNegativeButton("Закрыть",null).show();
    }
}
