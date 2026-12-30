package app.local.yandexmusicbld;

import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Album, spoken series or playlist. Holds no Activity or View references. */
final class RecordCard {
    final String title,label,line,credit,artist,cover,description,publisher,restriction,likeCount;
    boolean showAbout;
    // Keep only the address of the tapped card. The normal bounded image
    // cache owns the bitmap and can release it under memory pressure.
    String thumbnail="";
    RecordCard(String[] parts){
        title=parts[1];label=parts[2];line=parts[3];credit=parts[4];
        artist=parts[5];cover=parts[6];description=parts[7];publisher=parts.length>8?parts[8]:"";restriction=parts.length>9?parts[9]:"";
        likeCount=parts.length>10?parts[10]:"";
    }
    RecordCard(RecordCard source){
        title=source.title;label=source.label;line=source.line;credit=source.credit;
        artist=source.artist;cover=source.cover;description=source.description;
        publisher=source.publisher;restriction=source.restriction;likeCount=source.likeCount;
    }
    boolean spoken(){return label.equals("Подкаст")||label.equals("Сказка")||label.equals("Аудиокнига");}
    String about(){
        java.util.List<String> lines=new java.util.ArrayList<>();
        String plain=description;
        if(plain.indexOf('<')>=0||plain.indexOf('&')>=0){
            // Convert markup to plain text. Android's null ImageGetter cannot load external images.
            plain=android.text.Html.fromHtml(plain,android.text.Html.FROM_HTML_MODE_COMPACT).toString().replace("\ufffc","").trim();
        }
        if(!plain.isEmpty())lines.add(plain);
        if(!credit.isEmpty())lines.add((credit.contains(", ")?"Чтецы: ":"Чтец: ")+credit);
        if(!publisher.isEmpty())lines.add(publisher);
        if(!restriction.isEmpty())lines.add(restriction);
        return lines.isEmpty()?"Описания пока нет.":TextUtils.join("\n\n",lines);
    }
    void art(Main h,ImageView image,int size){
        Browse b=h.browse;
        Track match=null;
        if("album".equals(b.entity)&&Artwork.visible()&&!results.isEmpty()){
            Track now=current();
            for(Track entry:results){
                if(now!=null&&now.id.equals(entry.id)&&!now.cover.isEmpty()){match=now;break;}
                if(match==null&&!entry.cover.isEmpty())match=entry;
            }
        }
        // The mini-player, the album header and the radio tile normally
        // refer to the same picture. Keep the same cache and disk identity.
        if(match!=null&&(cover.isEmpty()||ArtKey.family(cover).equals(ArtKey.family(match.cover)))){
            Artwork.show(image,match,size);
            if(!thumbnail.isEmpty())Artwork.preview(image,thumbnail);
            return;
        }
        String address=cover.isEmpty()?thumbnail:cover;
        if(address.isEmpty()&&!results.isEmpty())address=results.get(0).cover;
        new Browse.Entry(b.entity,b.entityId,b.owner,title,credit,address).bind(image,size);
        if(!thumbnail.isEmpty())Artwork.preview(image,thumbnail);
        if(match!=null)Artwork.preview(image,match);
    }
    void details(Main h){
        ChoiceSheet.Frame sheet=new ChoiceSheet.Frame(h,title);
        int width=Math.min(300,Math.max(164,Math.min(h.viewport(false)-84,h.viewport(true)/2)));
        CoverView image=h.add(sheet.list,new CoverView(h),width,width);
        ((LinearLayout.LayoutParams)image.getLayoutParams()).gravity=Gravity.CENTER;
        art(h,image,400);
        String subtitle=credit.isEmpty()?line:line+" · "+credit;
        TextView info=h.add(sheet.list,h.txt(subtitle,15,730,PAPER),F,W);h.inset(info,7,16);
        if(!description.isEmpty()){
            TextView note=h.add(sheet.list,h.txt(description,15,540,DIM),F,W);
            h.inset(note,7,4);note.setLineSpacing(dp(3),1f);note.setTextIsSelectable(true);
        }
        sheet.present(null);
    }
    void listFavorite(Main h){
        Browse b=h.browse;if(b.unavailable())return;
        if(b.entity.equals("album")){b.favorite(false);return;}
        String id=b.entityId,owner=b.ownList()?Net.uid():b.owner;
        if(!Store.numeric(owner)){h.toast("Нет данных о владельце плейлиста");return;}
        ChoiceSheet.showRows(h,title,"likeList\tВ коллекцию\nunlikeList\tУбрать из коллекции\n","",action->
            h.fetch(action,id,()->Net.api(action,id,owner),ok->h.toast(action.equals("likeList")?"Сохранено":"Убрано из коллекции")));
    }
    void render(Main h){
        if(h.entityHero!=null){h.entityHero.render();return;}
        Browse b=h.browse;
        LinearLayout row=h.add(h.body,h.row(),F,W);h.inset(row,17,10);
        int size=Math.min(134,Math.max(84,h.viewport(false)/3));
        CoverView image=h.add(row,new CoverView(h),size,size);art(h,image,300);
        h.hit(image,"","Обложка и описание");image.setOnClickListener(v->details(h));h.spacer(row,15);
        LinearLayout right=h.add(row,h.col(),0,W,1);
        h.add(right,h.one(line,13,740,MARK),F,23);
        TextView name=h.add(right,h.txt(title,23,840,PAPER),F,W);
        name.setMaxLines(3);name.setEllipsize(TextUtils.TruncateAt.END);
        name.setOnClickListener(v->details(h));
        if(!credit.isEmpty()){
            TextView artistName=h.add(right,h.one(credit,14,610,DIM),F,39);
            if(!artist.isEmpty()){
                h.hit(artistName,"","Исполнитель, "+credit);
                artistName.setOnClickListener(v->b.listing("artist",artist,"",credit));
            }
        }
        String controls=call("recordTools","entity",b.entity,"label",label,
            "about",description.isEmpty()?0:1,"tracks",h.visible.isEmpty()?0:1);
        if(controls.isEmpty())return;
        LinearLayout shelf=h.add(h.body,h.row(),F,56);h.inset(shelf,14,3);
        for(String step:controls.split("\n")){
            String[] v=step.split("\t",-1);
            if(v.length!=2)continue;
            String title=v[1];
            switch(v[0]){
                case "radio":{
                    String seed=b.entity.equals("album")?"album:"+b.entityId:
                        "playlist:"+(b.ownList()?Net.uid():b.owner)+":"+b.entityId;
                    TextView wave=h.add(shelf,h.button("",title),0,44,1);
                    wave.setTextSize(14);wave.setOnClickListener(t->h.wave(seed,b.title));h.spacer(shelf,5);
                    break;
                }
                case "details":{
                    TextView info=h.add(shelf,h.button("",title),0,44,1);
                    info.setTextSize(14);info.setOnClickListener(t->details(h));h.spacer(shelf,5);break;
                }
                case "edit":h.add(shelf,h.icon("settings","listSettings",title,PAPER,21),44,48);break;
                case "heart":{
                    Art like=h.add(shelf,h.icon("like","",title,PAPER,21),44,48);
                    like.setOnClickListener(t->listFavorite(h));break;
                }
                case "download":h.add(shelf,h.icon("download","saveAll",title,PAPER,21),44,48);break;
                case "menu":h.add(shelf,h.icon("menu","entityDetails",title,PAPER,21),44,48);break;
            }
        }
    }
}
