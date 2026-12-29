package app.local.yandexmusicbld;

import android.app.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class CatalogActions {
    private final Main host;
    private LinearLayout chips;
    private int sequence;
    private String previous="";
    private List<String> options=Collections.emptyList();
    CatalogActions(Main parent){host=parent;}
    private final class Menu {
        String title;
        ArrayList<String> names=new ArrayList<>();
        ArrayList<Runnable> actions=new ArrayList<>();
        Menu(String name){title=name;}
        Menu item(String label,Runnable task){names.add(label);actions.add(task);return this;}
        void open(){
            if(!host.active)return;
            StringBuilder rows=new StringBuilder();
            for(int i=0;i<names.size();i++)rows.append(i).append('\t').append(names.get(i)).append('\n');
            ChoiceSheet.showRows(host,title,rows.toString(),"",id->actions.get(Integer.parseInt(id)).run());
        }
    }
    void more(String action){
        if(host.browse.unavailable())return;
        switch(action){
            case "blocked":
                if(!blood){host.browse.browse("dislikes","");break;}
                new Menu("Не рекомендовать")
                    .item("Скрытые треки",()->host.listing("dislikedTracks","","Скрытые треки"))
                    .item("Скрытые исполнители",()->host.browse.browse("dislikedArtists","")).open();
                break;
            case "podcastMenu":
                new Menu("Подкасты и книги")
                    .item("Продолжить слушать",()->host.act("shelfRecent"))
                    .item("Моя полка",()->host.act("shelf"))
                    .item("Новые выпуски",()->host.act("episodes"))
                    .item("Понравившиеся подкасты",()->host.act("books")).open();
                break;
            case "discover":
                Menu discover=new Menu("Открыть музыку")
                    .item("Обзор",()->host.go("overview")).item("Концерты",()->host.go("concerts"))
                    .item("Чарт",()->host.act("chart"))
                    .item("Подборки",()->host.act("mixes"))
                    .item("Новые плейлисты",()->host.act("newLists"))
                    .item("Можно было пропустить",()->host.act("missed"));
                if(!on("private"))discover.item("История поиска",()->host.act("recentSearch"));
                discover.open();break;
            case "clearSearch":
                new RsPrompt(host).setTitle("Очистить историю поиска?")
                    .setMessage("Все запросы в этом аккаунте Яндекса будут удалены.")
                    .setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,i)->
                    host.fetch("clearSearch","",()->Net.api("clearSearch","",""),ok->{
                        host.toast("История поиска очищена");
                        if("browse".equals(host.page)&&"recentSearch".equals(host.browse.section))host.onBackPressed();
                    })).show();
                break;
        }
    }
    void setPin(boolean add,String id,String kind){
        if(host.browse.unavailable())return;
        String action=add?"pin":"unpin";
        host.fetch(action,id,()->Net.api(action,id,kind),ok->{
            host.toast(add?"Закреплено":"Откреплено");
            if(host.page.equals("browse")&&host.browse.section.equals("pins"))host.browse.reload();
        });
    }
    void allowArtist(String id){
        host.fetch("undislikeArtist",id,()->Net.api("undislikeArtist",id,""),ok->{
            RsFavorites.remember("muted",id,"",false);
            host.toast("Исполнитель снова в рекомендациях");
            if(host.browse.onDislikes())host.browse.allowed(id,true);
            else if(host.page.equals("browse")&&host.browse.section.equals("dislikedArtists"))host.browse.reload();
        });
    }
    private void mutate(String action,String id,String query,String feedback){
        if(host.browse.unavailable())return;
        host.fetch(action,id,()->Net.api(action,id,query),ok->{
            if(action.equals("likeArtist")||action.equals("unlikeArtist")||action.equals("dislikeArtist"))
                host.details.cards.favoriteChanged(id,action.equals("likeArtist"));
            String type=action.equals("dislikeArtist")?"muted":action.endsWith("Artist")?"artist":
                action.endsWith("Album")?"album":"list";
            RsFavorites.remember(type,id,query,!action.startsWith("unlike"));
            host.rsLibrary.invalidate(type);
            if(type.equals("list"))host.details.cards.invalidateLists();
            updateTransport();
            host.toast(feedback);
        });
    }
    void biography(){
        if(host.browse.unavailable())return;
        if(!blood&&host.browse.hasArtist()&&!host.browse.artist.bio.isEmpty()){
            host.browse.biography(host.browse.artist.bio);return;
        }
        String id=host.browse.entityId,name=host.browse.title;
        host.fetch("artistInfo",id,()->Net.decode("artistInfo",Net.bytes("artistInfo",id,"")),s->{
            if("listing".equals(host.page)&&"artist".equals(host.browse.entity)&&id.equals(host.browse.entityId))details(name,s);
        });
    }
    void hideArtist(String id){
        mutate("dislikeArtist",id,"","Исполнитель скрыт из рекомендаций");
    }
    void share(){
        Browse b=host.browse;
        String link=call("share","kind",b.entity,"id",b.entityId,"uid",b.ownList()?Net.uid():b.owner);
        if(link.isEmpty()){host.toast("Нет ссылки для этого раздела");return;}
        host.share(link,b.title);
    }
    private int previewTicket;
    private String pendingPreview="";
    void trailer(){
        Browse b=host.browse;
        if(b.unavailable())return;
        String kind=b.entity,id=b.entityId,owner=b.owner,name=b.title;
        String scope=kind.equals("playlist")?Net.uid():owner;
        boolean list=kind.equals("playlist")||kind.equals("sharedList");
        if(list&&!Store.numeric(scope)){host.toast("Трейлер недоступен");return;}
        String endpoint=list?"listTrailer":kind+"Trailer";
        String identity=endpoint+"/"+scope+"/"+id;
        if(pendingPreview.equals(identity))return;
        pendingPreview=identity;
        int ticket=++previewTicket,epoch=Net.epoch;
        long before=playRevision;
        Net.async(epoch,()->{
            List<Track> tracks;
            try{tracks=Net.batch(endpoint,id,list?scope:"").tracks;}
            catch(Exception e){
                Journal.operation("api_error",endpoint,e instanceof Net.Status?((Net.Status)e).code:-1);
                tracks=Collections.emptyList();
            }
            List<Track> ready=tracks;
            Net.ui.post(()->{
                if(ticket!=previewTicket)return;
                pendingPreview="";
                if(!host.active||epoch!=Net.epoch||before!=playRevision||on("offline")||!host.page.equals("listing")
                    ||!b.entityId.equals(id)||!b.entity.equals(kind)||!b.owner.equals(owner))return;
                if(ready.isEmpty()){host.toast("Трейлер недоступен");return;}
                String from=call("origin","page","listing","kind",kind,"id",id,"owner",owner,"uid",scope,"heading","Трейлер · "+name);
                selectPreview(ready,from);
            });
        });
    }
    void details(){
        Browse b=host.browse;
        if(b.unavailable())return;
        String kind=b.entity,id=b.entityId,owner=b.owner,name=b.title;
        Menu menu=new Menu(name);
        if(host.entityHero!=null&&b.ownList())menu.item("Управление плейлистом",()->host.act("listSettings"));
        if(host.entityHero!=null&&!b.hasArtist())menu.item("Поиск по списку",()->host.act("listFilter")).item("Сортировка",()->host.act("sort")).item("Перемешать",()->host.act("random"));
        boolean list=kind.equals("playlist")||kind.equals("sharedList");
        String scope=list?(kind.equals("playlist")?Net.uid():owner):kind;
        if("artist".equals(kind)){
            menu.item("Волна по исполнителю",()->host.wave("artist:"+id));
            menu.item("Об исполнителе",this::biography)
                .item("Дискография",()->b.browse("discography",id))
                .item("Альбомы",()->b.browse("artistAlbums",id))
                .item("Участие в сборниках",()->b.browse("artistAlso",id))
                .item("Похожие исполнители",()->b.browse("artistFriends",id))
                .item("Знакомые треки",()->host.listing("familiar",id,"Знакомые треки"))
                .item("Не рекомендовать",()->mutate("dislikeArtist",id,"","Исполнитель скрыт из рекомендаций"))
                .item("Вернуть в рекомендации",()->allowArtist(id));
        }
        if(kind.equals("album"))menu.item("Волна по альбому",()->host.wave("album:"+id));
        if(kind.equals("playlist"))menu.item("Волна по плейлисту",()->host.wave("playlist:"+scope+":"+id));
        if("sharedList".equals(kind)&&Store.numeric(scope)){
            menu.item("Добавить в коллекцию",()->mutate("likeList",id,scope,"Добавлено в коллекцию"))
                .item("Убрать из коллекции",()->mutate("unlikeList",id,scope,"Убрано из коллекции"))
                .item("Волна по плейлисту",()->host.wave("playlist:"+scope+":"+id));
        }
        if((!list&&!kind.equals("uuidList"))||Store.numeric(scope)){
            menu.item("Трейлер",this::trailer)
                .item("Закрепить",()->setPin(true,id,scope))
                .item("Открепить",()->setPin(false,id,scope));
        }
        menu.item("Поделиться",this::share).open();
    }
    private void details(String title,String rows){
        if(!host.active)return;
        if(rows.trim().isEmpty()){host.toast("Нет дополнительных сведений");return;}
        ScrollView scroll=new ScrollView(host);
        LinearLayout form=host.col();host.inset(form,22,10);scroll.addView(form);
        for(String row:rows.split("\n")){
            String[] fields=row.split("\t",-1);
            if(fields.length!=2||fields[1].trim().isEmpty())continue;
            host.add(form,host.txt(fields[0],13,660,DIM),F,23);
            TextView part=host.add(form,host.txt(fields[1],16,600,PAPER),F,W);part.setTextIsSelectable(true);
            host.spacer(form,12);
        }
        new RsPrompt(host).setTitle(title).setView(scroll).setPositiveButton("Готово",null).show();
    }
    void people(Track t){
        if(t==null||t.local()||host.browse.unavailable())return;
        String from=host.page;
        int ticket=++peopleRequest;
        host.fetch("people",t.id,()->performers(t),people->{
            if(!host.active||ticket!=peopleRequest||!from.equals(host.page))return;
            if(people.isEmpty()){host.toast("Нет сведений об исполнителях");return;}
            if(!blood&&RsInfoSheets.artists(host,people))return;
            ScrollView scroll=new ScrollView(host);LinearLayout content=host.col();
            host.inset(content,10,9);scroll.addView(content);
            android.app.Dialog dialog=new RsPrompt(host).setTitle(t.title).setView(scroll).setNegativeButton("Закрыть",null).create();
            for(Browse.Entry e:people){
                LinearLayout line=host.add(content,host.row(),F,68);host.inset(line,9,6);
                ImageView art=host.add(line,new CoverView(host),48,48);e.bind(art,144);
                host.spacer(line,12);LinearLayout text=host.add(line,host.col(),0,W,1);
                host.add(text,host.one(e.title,15,760,PAPER),F,23);
                host.add(text,host.one(e.type.equals("artist")?"Исполнитель":"Альбом",13,540,DIM),F,21);
                line.setOnClickListener(v->{dialog.dismiss();host.browse.openEntry(e);});
                Art more=host.add(line,new Art(host,"menu",DIM,23),44,48);
                more.setContentDescription("Действия · "+e.title);
                more.setOnClickListener(v->{dialog.dismiss();peopleMenu(e);});
            }
            dialog.show();
        });
    }
    private int peopleRequest;
    static List<Browse.Entry> performers(Track t)throws Exception{
        String rows=Net.decode("people",Net.bytes("tracks",t.id,""));
        LinkedHashMap<String,Browse.Entry> result=new LinkedHashMap<>();
        for(String line:rows.split("\n")){
            Browse.Entry e=Browse.Entry.from(line.split("\t",-1));
            if(e!=null&&Store.numeric(e.id))result.putIfAbsent(e.type+"/"+e.id,e);
        }
        if(!t.artistId.isEmpty()&&result.isEmpty())result.put("first",new Browse.Entry("artist",t.artistId,"",t.artist,"Исполнитель"));
        return new ArrayList<>(result.values());
    }
    void peopleMenu(Browse.Entry person){
        String actions=call("peopleMenu","type",person.type,"id",person.id);
        Menu menu=new Menu(person.title);
        for(String row:actions.split("\n")){
            String[] part=row.split("\t");if(part.length!=2)continue;
            String task=part[0];
            menu.item(part[1],()->{
                switch(task){
                    case "open":host.browse.openEntry(person);break;
                    case "station":host.wave(person.type+":"+person.id);break;
                    case "discography":case "artistFriends":host.browse.browse(task,person.id);break;
                    case "likeArtist":case "likeAlbum":mutate(task,person.id,"","В коллекции");break;
                    case "unlikeArtist":case "unlikeAlbum":mutate(task,person.id,"","Убрано из коллекции");break;
                    case "dislikeArtist":mutate(task,person.id,"","Исполнитель скрыт из рекомендаций");break;
                    case "allowArtist":allowArtist(person.id);break;
                    case "share":host.share(call("share","kind",person.type,"id",person.id),person.title);break;
                }
            });
        }
        if(!menu.names.isEmpty())menu.open();
    }
    void credits(Track t){
        if(host.browse.unavailable())return;
        host.fetch("credits",t.id,()->{
            String info="",credits="";
            Exception first=null;
            try{credits=Net.decode("credits",Net.bytes("credits",t.id,""));}catch(Exception ex){first=ex;}
            try{info=Net.decode("trackInfo",Net.bytes("trackInfo",t.id,t.albumId));}catch(Exception ex){if(first!=null)throw first;}
            return info.isEmpty()?credits:"Описание\t"+info+"\n"+credits;
        },s->details(t.title,s));
    }
    void detachSuggestions(){chips=null;sequence++;}
    void reset(){detachSuggestions();previous="";options=Collections.emptyList();}
    void suggestionList(LinearLayout view){
        chips=view;
        String text=host.query.trim();
        if(previous.equals(text)&&!options.isEmpty()){drawSuggestions(options);return;}
        drawSuggestions(Collections.emptyList());
        if(text.isEmpty())suggest(text);
    }
    void suggest(String term){
        if(!Net.signed()||on("offline")||on("private")||chips==null||term.length()>200||term.contains("://")||(!blood&&!term.isEmpty()))return;
        if(previous.equals(term)&&!options.isEmpty()){drawSuggestions(options);return;}
        int request=++sequence,e=Net.epoch;
        Net.async(e,()->{
            try{
                String kind=term.isEmpty()?"queries":"queriesFor";
                String data=Net.decode(kind,Net.bytes(kind,"",term));
                LinkedHashSet<String> unique=new LinkedHashSet<>();
                for(String item:data.split("\n"))if(!item.trim().isEmpty()&&!item.trim().equalsIgnoreCase(term)&&unique.size()<9)unique.add(item.trim());
                Net.ui.post(()->{
                    if(e!=Net.epoch||host.isDestroyed()||!host.page.equals("search")||!term.equals(host.query.trim())||sequence!=request||on("private"))return;
                    suggestions(term,new ArrayList<>(unique));
                });
            }catch(Exception ex){Journal.event("suggest_error",1);}
        });
    }
    void suggestions(String term,List<String> items){
        previous=term;options=items;drawSuggestions(options);
    }
    private void drawSuggestions(List<String> labels){
        if(chips==null)return;
        chips.removeAllViews();
        View scroller=(View)chips.getParent();
        scroller.setVisibility(labels.isEmpty()?View.GONE:View.VISIBLE);scroller.scrollTo(0,0);
        for(String value:labels){
            TextView v;
            if(blood){
                v=host.add(chips,host.one(value,14,610,DIM),W,42);host.inset(v,10,2);
                v.setMaxWidth(dp(230));
            }else{
                boolean first=chips.getChildCount()==0;
                View rule=host.add(chips,new View(host),1,48);
                if(!first)rule.setBackgroundColor((PAPER&0xffffff)|0x14000000);
                v=host.add(chips,host.txt(value,17,500,PAPER),207,72);
                v.setMaxLines(2);v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                v.setGravity(Gravity.TOP|Gravity.START);v.setPadding(dp(11),dp(12),dp(4),dp(12));
                host.spacer(chips,12);
            }
            v.setOnClickListener(t->{
                if(host.search==null||!host.page.equals("search"))return;
                host.search.setText(value);host.search.setSelection(host.search.length());
                if(!blood){
                    host.hideKeyboard();host.h.removeCallbacks(host.searchRequest);
                    host.searchRequest.run();
                }
            });
        }
    }
}
