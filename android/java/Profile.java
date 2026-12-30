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
    private static int avatarEpoch=-1;
    private static long nextAvatarCheck;
    // Called on the main thread. The account/status response may omit
    // defaultAvatarId, including on devices already signed in before this fix.
    private static void refreshAvatar(){
        int e=Net.epoch;
        if(!Net.signed()||on("offline")||avatarEpoch==e&&android.os.SystemClock.elapsedRealtime()<nextAvatarCheck)return;
        String owner=Net.uid();
        avatarEpoch=e;nextAvatarCheck=Long.MAX_VALUE;
        Net.async(e,()->{
            try{
                String id=Net.decode("accountAvatar",Net.bytes("accountAvatar","",""));
                Net.ui.post(()->{
                    if(e!=Net.epoch||!owner.equals(Net.uid())||!Net.signed())return;
                    nextAvatarCheck=android.os.SystemClock.elapsedRealtime()+600000L;
                    if(!id.isEmpty()&&!id.equals(get("profileIcon"))){
                        put("profileIcon",id);updatePart(UI_AVATAR);
                    }
                });
            }catch(Exception unavailable){
                // Retain a cached photo on transient failures. No credentials,
                // account fields, URLs or server responses enter the log.
                Net.ui.post(()->{
                    if(e==Net.epoch)nextAvatarCheck=android.os.SystemClock.elapsedRealtime()+30000L;
                });
            }
        });
    }
    static void avatar(Main m,FrameLayout holder,int size){
        if(!Net.signed())return;
        refreshAvatar();
        String id=get("profileIcon");
        CoverView photo=m.layer(holder,new CoverView(m){
            @Override public void setImageBitmap(android.graphics.Bitmap bitmap){
                super.setImageBitmap(bitmap);setVisibility(bitmap==null?INVISIBLE:VISIBLE);
            }
            @Override void loaded(android.graphics.Bitmap bitmap){
                boolean first=getVisibility()!=VISIBLE;
                super.loaded(bitmap);
                // Only a late network/disk result needs a reveal. A memory
                // hit is already available in the first frame of the page.
                if(first&&isShown()&&getWidth()>0)RsMotion.reveal(this,0,0);
            }
        },size,size,Gravity.CENTER,0,0);
        // The icon/initial below remains visible until a real bitmap arrives.
        photo.detail();
        photo.setVisibility(View.INVISIBLE);
        m.accountPhoto=photo;
        if(!id.isEmpty())Artwork.avatar(photo,id);
        if(photo.getBackground()==null){
            photo.setClipToOutline(true);
            photo.setBackground(rounded(PANEL,dp(size*.5f)));
        }
    }
    static boolean savingAi(){return saving==Net.epoch;}
    static void fetchRecommendations(){
        refreshAvatar();
        int e=Net.epoch;
        if(!Net.signed()||on("offline")||checked==e||saving==e)return;
        checked=e;int ticket=++revision;
        Net.async(e,()->{
            try{
                String value=Net.decode("accountSettings",Net.bytes("accountSettings","",""));
                Net.ui.post(()->{
                    if(e!=Net.epoch||ticket!=revision||value.isEmpty()||value.equals(get("lessAi")))return;
                    put("lessAi",value);updatePart(UI_RECOMMENDATIONS);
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
        String value=on("lessAi")?"0":"1";updatePart(UI_RECOMMENDATIONS);
        Net.async(e,()->{
            try{
                Net.api("reduceAi","",value);
                Net.ui.post(()->{
                    if(Net.epoch!=e)return;
                    saving=-1;checked=e;put("lessAi",value);updatePart(UI_RECOMMENDATIONS);
                });
            }catch(Exception ex){
                Journal.operation("api_error","reduceAi",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    saving=-1;checked=-1;updatePart(UI_RECOMMENDATIONS);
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
        new RsPrompt(main).setTitle("Компоненты и лицензии").setItems(labels,(d,i)->{
            Main.worker.execute(()->{
                try(BufferedReader text=new BufferedReader(new InputStreamReader(main.getAssets().open(files[i]),StandardCharsets.UTF_8))){
                    StringBuilder body=new StringBuilder();String line;
                    while((line=text.readLine())!=null)body.append(line).append('\n');
                    main.h.post(()->{
                        if(!main.active||main.isDestroyed())return;
                        ScrollView panel=new ScrollView(main);TextView word=main.txt(body.toString(),13,510,PAPER);word.setTextIsSelectable(true);
                        main.inset(word,20,12);panel.addView(word,new FrameLayout.LayoutParams(F,W));
                        new RsPrompt(main).setTitle(labels[i]).setView(panel).setPositiveButton("Закрыть",null).show();
                    });
                }catch(IOException e){main.h.post(()->main.toast("Текст лицензии недоступен"));}
            });
        }).setNegativeButton("Закрыть",null).show();
    }
}
