package app.local.yandexmusicbld;

import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

final class Browse {
    final Main host;
    final CatalogPages pages;
    String section="",title="",entity="",entityId="",owner="",term="";
    private List<Entry> cards=new ArrayList<>();
    private final ListRows.Order<Entry> playlists=new ListRows.Order<>();
    void trimOrder(){playlists.clear();}
    List<Entry> playlistRows(List<Entry> items){
        return playlists.apply(items,number("listSort",0),Browse::ordered);
    }
    int catalogTab;
    ArtistPage.Data artist;
    RecordCard record;
    boolean hasRecord(){
        return record!=null&&(entity.equals("album")||entity.equals("playlist")||entity.equals("sharedList")||entity.equals("uuidList"));
    }
    boolean hasArtist(){return artist!=null&&entity.equals("artist")&&artist.id.equals(entityId)&&artist.epoch==Net.epoch;}
    private int revision;
    // The back stack holds only values. In particular no retained listener,
    // view or Runnable can accidentally keep a destroyed Activity alive.
    private final Map<Integer,Cursor> returnStates=new HashMap<>();
    static final class Cursor {
        final String destination,section,term,entity,id,owner,title,query;
        final List<Track> songs;
        final List<Entry> cards;
        final ArtistPage.Data artist;
        final RecordCard record;
        final int first,offset,catalogTab;
        Cursor(Browse b,String page){
            artist=b.artist;record=b.record;catalogTab=b.catalogTab;
            destination=page;section=b.section;term=b.term;entity=b.entity;id=b.entityId;owner=b.owner;title=b.host.heading;
            first=b.host.positions.getOrDefault(page,0);offset=b.host.offsets.getOrDefault(page,0);
            query=b.host.listQueries.getOrDefault(page,"");
            songs=page.equals("browse")?null:new ArrayList<>(results);
            cards=page.equals("listing")?null:b.cards;
        }
        void apply(Browse b){
            if(cards!=null){b.cards=cards;b.section=section;b.term=term;b.catalogTab=catalogTab;}
            if(songs!=null){
                results.clear();results.addAll(songs);
                b.artist=artist;b.record=record;
                b.entity=entity;b.entityId=id;b.owner=owner;b.title=title;b.host.heading=title;
            }
            if(!destination.isEmpty()){
                b.host.positions.put(destination,first);b.host.offsets.put(destination,offset);
                b.host.listQueries.put(destination,query);
            }
        }
    }
    static final class Memory {
        final Cursor active;
        final Map<Integer,Cursor> states;
        Memory(Browse current){active=new Cursor(current,"");states=new HashMap<>(current.returnStates);}
    }
    void restore(Memory state){returnStates.putAll(state.states);state.active.apply(this);}
    void invalidate(){revision++;pages.cancel();}
    void clear(){
        invalidate();trimOrder();returnStates.clear();cards=Collections.emptyList();catalogTab=0;artist=null;record=null;
        entity=entityId=title=owner=section=term="";
        results.clear();host.listQueries.remove("listing");
    }
    void back(int depth){
        invalidate();Cursor restore=returnStates.remove(depth);if(restore!=null)restore.apply(this);
    }
    private void enter(String destination){
        pages.cancel();
        String previous=host.page;
        host.remember();
        if("search".equals(previous))host.hideKeyboard();
        if(host.stack.contains(destination)||previous.equals(destination)){
            returnStates.put(host.stack.size(),new Cursor(this,destination));
        }
        host.stack.push(previous);host.page=destination;
        host.positions.remove(destination);host.offsets.remove(destination);host.listQueries.remove(destination);
    }
    static final class Entry {
        final String type,id,scope,title,sub,cover,modified;
        final Track track;
        Entry(Track t){this(t,0);}
        Entry(Track t,int position){
            type="@track";id=t.id;scope=position>0?Integer.toString(position):"";title=t.title;sub=t.artist;
            cover="";modified="";track=t;
        }
        Entry(String k,String ref,String extra,String name,String hint){
            this(k,ref,extra,name,hint,"");
        }
        Entry(String k,String ref,String extra,String name,String hint,String url){
            this(k,ref,extra,name,hint,url,"");
        }
        Entry(String k,String ref,String extra,String name,String hint,String url,String stamp){
            type=k;id=ref;scope=extra;title=name;sub=hint;cover=url;modified=stamp;track=null;
        }
        static Entry from(String[] v){
            if(v.length<5||v.length>6)return null;
            String name=v[0].equals("station")?Wheel.name(v[1],v[3]):v[3];
            String subtitle=v[0].equals("sharedList")?(v[4].startsWith("@")?v[4].substring(1):v[4].isEmpty()?"":"Треков · "+v[4]):v[4];
            if(v[0].equals("concert"))subtitle=Landing.when(v[2],subtitle);
            return new Entry(v[0],v[1],v[2],name,subtitle,v.length==6?v[5]:"");
        }
        void bind(ImageView picture,int size){
            boolean round=type.equals("artist");
            if(cover.isEmpty()||!Artwork.visible()){
                String key=type+"-"+id+scope;
                if(!key.equals(picture.getTag())){
                    picture.setTag(key);
                    if(Artwork.visible())picture.setImageDrawable(new Sleeve(key));
                    else picture.setImageResource(R.drawable.i_music);
                }
                picture.setClipToOutline(true);picture.setBackground(rounded(0xff351018,dp(round?size:14)));
            }else Artwork.card(picture,cover,size,round);
        }
    }
    Browse(Main host){this.host=host;pages=new CatalogPages(host);}
    boolean unavailable(){
        if(!Net.signed()){host.login();return true;}
        if(on("offline")){host.toast("Включён офлайн-режим");return true;}
        return false;
    }
    static List<Entry> read(String kind,String q)throws Exception{
        return read(kind,q,10);
    }
    static List<Entry> preview(String kind)throws Exception{
        return read(kind,"",1);
    }
    private static List<Entry> read(String kind,String q,int limit)throws Exception{
        List<Entry> entries=new ArrayList<>();
        boolean pages=kind.equals("favoriteAlbums")||kind.equals("favoriteArtists")||kind.equals("books");
        for(int p=0;p<(pages?limit:1);p++){
            boolean byArtist=kind.startsWith("artist")||kind.equals("discography");
            byte[] raw=Net.bytes(kind,byArtist?q:""+p,byArtist?"":q);
            String data=Net.decode(kind,raw);
            int start=entries.size();
            for(String line:data.split("\n")){
                String[] parts=line.split("\t",-1);
                if(kind.equals("playlists")&&(parts.length==3||parts.length==5)){
                    entries.add(new Entry("playlist",parts[0],"",parts[1],call("recordCount","total",parts[2]),
                        parts.length==5?parts[4]:"",parts.length==5?parts[3]:""));
                }else{
                    Entry e=Entry.from(parts);if(e!=null)entries.add(e);
                }
            }
            if(entries.size()-start<100)break;
        }
        return entries;
    }
    void browse(String kind,String q){browse(kind,q,null);}
    void browse(String kind,String q,String tab){
        if(unavailable())return;
        if(kind.startsWith("find")&&q.trim().isEmpty()){host.toast("Введи название в поиске");return;}
        revision++;
        pages.shelf(kind,q,tab,items->{
            if(tab==null)enter("browse");else host.enterTab(tab,"browse");
            accept(kind,q,items);host.draw();
        });
    }
    void accept(String kind,String q,List<Entry> items){
        RsFavorites.fromCollection(kind,items);
        cards=items;section=kind;term=q;catalogTab=kind.equals("shelf")?1:0;
    }
    void reload(){
        int ticket=++revision;String kind=section,q=term;
        host.fetch(kind,q,()->RsCatalog.load(kind,q),items->{
            if(ticket!=revision||!host.page.equals("browse"))return;
            RsFavorites.fromCollection(kind,items);
            cards=items;host.changed();
        });
    }
    void biography(String body){
        invalidate();enter("browse");
        accept("artistBio",body,Collections.emptyList());host.draw();
    }
    void showCards(List<Entry> list,String name){
        invalidate();enter("browse");cards=list;catalogTab=0;section="shelfCards";term=name;host.draw();
    }
    int rank(int i){
        if(!"browse".equals(host.page)||!section.equals("shelfCards")||i<0||i>=cards.size())return 0;
        Entry entry=cards.get(i);
        return entry.track==null||entry.scope.isEmpty()?0:Integer.parseInt(entry.scope);
    }
    void openEntry(Entry e){
        if(host.landing.open(e))return;
        if(e.type.equals("station"))host.wave(e.id,e.title);
        else if(e.type.equals("sharedList")&&e.scope.equals(Net.uid()))listing("playlist",e.id,"",e.title,null,false,e.cover);
        else listing(e.type,e.id,e.scope,e.title,null,false,e.cover);
    }
    static List<Entry> ordered(List<Entry> source,int order){
        if(order!=1&&order!=2||source.size()<2)return source;
        List<Entry> sorted=new ArrayList<>(source);
        if(order==1)sorted.sort((a,b)->b.modified.compareTo(a.modified));
        else{
            java.text.Collator compare=java.text.Collator.getInstance(Locale.forLanguageTag("ru"));
            compare.setStrength(java.text.Collator.PRIMARY);
            sorted.sort((a,b)->compare.compare(a.title,b.title));
        }
        return sorted;
    }
    boolean onDislikes(){return host.page.equals("browse")&&section.equals("dislikes");}
    boolean hiddenTrackList(){return onDislikes()&&catalogTab==0||host.page.equals("listing")&&entity.equals("dislikedTracks");}
    void allowed(String id,boolean artist){
        if(!onDislikes())return;
        List<Entry> kept=new ArrayList<>(cards);
        kept.removeIf(e->e.type.equals(artist?"artist":"@track")&&e.id.equals(id));
        cards=kept;host.changed();
    }
    void render(){
        new RsCatalog(host,this).render(cards);
    }
    boolean extra(Entry e){
            if(e.type.equals("station")&&!section.equals("pins")){
                host.wheel.options(e.id,e.title,section.equals("likedWaves"));return true;
            }
            if(section.equals("pins")){
                new RsPrompt(host).setTitle(e.title).setPositiveButton("Открепить",(d,k)->host.catalog.setPin(false,e.id,e.type.equals("sharedList")?e.scope:e.type)).setNegativeButton("Отмена",null).show();return true;
            }
            if(section.equals("dislikedArtists")||onDislikes()&&e.type.equals("artist")){
                new RsPrompt(host).setTitle(e.title).setPositiveButton("Вернуть в рекомендации",(d,k)->host.catalog.allowArtist(e.id)).setNegativeButton("Отмена",null).show();return true;
            }
            return false;
    }
    void listing(String kind,String id,String scope,String label){listing(kind,id,scope,label,null);}
    void listing(String kind,String id,String scope,String label,String tab){
        listing(kind,id,scope,label,tab,false,"");
    }
    void allTracks(){
        if(hasArtist())listing("artist",entityId,"","Все треки",null,true,"");
    }
    void album(Track track){
        listing("album",track.albumId,"","Альбом",null,false,track.cover);
    }
    private void listing(String kind,String id,String scope,String label,String tab,boolean all,String thumbnail){
        if(unavailable())return;
        boolean profile=kind.equals("artist")&&!all;
        String before=host.page;
        revision++;
        pages.open(kind,id,scope,tab,profile,label,(batch,data)->{
            if(tab!=null)host.enterTab(tab,"listing");
            else if(!before.equals("listing")||!entity.equals(kind)||!entityId.equals(id)||!owner.equals(scope)||hasArtist()!=profile)enter("listing");
            else host.remember();
            record=batch.record;
            if(record!=null&&!thumbnail.isEmpty())record.thumbnail=thumbnail;
            if(data!=null&&!thumbnail.isEmpty()&&data.profile.cover.isEmpty()){
                Entry p=data.profile;
                data.profile=new Entry(p.type,p.id,p.scope,p.title,p.sub,thumbnail);
            }
            entity=kind;entityId=id;title=record==null?label:record.title;owner=scope;
            artist=data;
            if(artist!=null&&!artist.profile.title.isEmpty())title=artist.profile.title;
            results.clear();results.addAll(batch.tracks);host.heading=title;host.draw();
            if(host.entityHero!=null)host.entityHero.loadMarks();
        });
    }
    void related(Track source,List<Track> suggestions){
        enter("listing");entity="similar";entityId=source.id;owner="";title="Похожие треки";
        results.clear();results.addAll(suggestions);host.heading=title;host.draw();
    }
    void localResult(Track t){
        enter("listing");entity="tracks";entityId=t.id;owner="";title=t.title;
        results.clear();results.add(t);host.heading=t.title;host.draw();
    }
    boolean ownList(){return "listing".equals(host.page)&&"playlist".equals(entity)&&entityId.length()>0;}
    void favorite(boolean artist){
        if(unavailable())return;
        String key=entityId;
        ChoiceSheet.showRows(host,title,"like\tВ коллекцию\nunlike\tУбрать из коллекции\n","",action->{
            String op=action+(artist?"Artist":"Album");
            host.fetch(op,key,()->Net.api(op,key,""),ok->{
                if(artist)host.details.cards.favoriteChanged(key,action.equals("like"));
                host.toast(action.equals("like")?"Сохранено":"Убрано из коллекции");
            });
        });
    }
    void tools(){
        if(hasRecord()){record.render(host);return;}
        if(ownList())host.item("listSettings","Управление плейлистом","Название, видимость и удаление","settings");
        else if(entity.equals("album")||entity.equals("artist")){
            boolean artist=entity.equals("artist");
            LinearLayout box=host.add(host.body,host.row(),F,62);host.inset(box,16,6);
            TextView radio=host.add(box,host.button("radio","Волна"),0,46,1);
            radio.setOnClickListener(v->host.wave(entity+":"+entityId,title));
            host.spacer(box,8);
            TextView favorite=host.add(box,host.button("likes","Коллекция"),0,46,1);favorite.setTextColor(PAPER);favorite.setBackground(rounded(PANEL,dp(22)));
            favorite.setOnClickListener(v->favorite(artist));
        }
        if(ownList()||entity.equals("artist")||entity.equals("album")||entity.equals("sharedList")){
            host.item("entityDetails","Ещё",entity.equals("artist")?"Альбомы, похожие исполнители и другие действия":"Поделиться, закрепить и другие действия","menu");
        }
        if(!results.isEmpty())host.item("saveAll","Скачать","Треков · "+results.size(),"download");
    }
    void create(Track add){titleInput(null,"",add);}
    private void titleInput(String kind,String name,Track add){
        EditText e=new EditText(host);e.setSingleLine();e.setText(name);e.setSelection(name.length());
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});e.setHint("Название");
        LinearLayout wrapper=host.col();host.inset(wrapper,20,8);host.add(wrapper,e,F,52);
        android.app.Dialog form=new RsPrompt(host).setTitle(kind==null?"Новый личный плейлист":"Переименовать")
            .setView(wrapper).setPositiveButton(kind==null?"Создать":"Сохранить",null).setNegativeButton("Отмена",null).show();
        form.findViewById(android.R.id.button1).setOnClickListener(v->{
            String value=e.getText().toString().trim();if(value.isEmpty()){e.setError("Нужно название");return;}
            form.dismiss();
            if(kind==null){
                host.fetch("newList","",()->Net.decode("newId",Net.bytes("newList","",value)),id->{
                    if(id.isEmpty()){host.toast("Обнови список плейлистов");return;}
                    if(add!=null)edit(add,id,false);else listing("playlist",id,"",value);
                });
            }else host.fetch("renameList",kind,()->Net.api("renameList",kind,value),ok->{
                title=value;host.heading=value;host.changed();refreshCards();
            });
        });
    }
    private void refreshCards(){
        if(!"playlists".equals(section))return;
        host.fetch("playlists","",()->RsCatalog.load("playlists",""),items->{
            if(!"playlists".equals(section))return;
            RsFavorites.fromCollection("playlists",items);
            cards=items;if("browse".equals(host.page))host.changed();
        });
    }
    void menu(){
        if(!ownList()||unavailable())return;
        String id=entityId,name=title;
        new RsPrompt(host).setTitle(name).setItems(new String[]{"Переименовать","Сделать личным","Открыть доступ по ссылке","Удалить плейлист"},(d,i)->{
            if(i==0){titleInput(id,name,null);return;}
            if(i==3){
                new RsPrompt(host).setTitle("Удалить «"+name+"»?").setMessage("Плейлист исчезнет из твоего аккаунта Яндекса.")
                    .setPositiveButton("Удалить",(dialog,k)->host.fetch("listDelete",id,()->Net.api("listDelete",id,""),ok->{
                        host.toast("Плейлист удалён");if(ownList()&&id.equals(entityId))host.onBackPressed();refreshCards();
                    })).setNegativeButton("Отмена",null).show();
                return;
            }
            String flag=i==1?"private":"public";
            host.fetch("listPrivacy",id,()->Net.api("listPrivacy",id,flag),ok->host.toast(i==1?"Плейлист виден только тебе":"Доступ открыт"));
        }).show();
    }
    void choose(Track t){
        if(unavailable())return;
        RsInfoSheets.addToList(host,t);
    }
    void edit(Track t,String id,boolean remove){
        if(unavailable())return;
        host.fetch("playlistEdit",id,()->{
            String snap=Net.decode("snapshot",Net.bytes("playlist",id,""));
            String[] lines=snap.split("\n"),head=lines[0].split("\t");
            if(head.length!=2)throw new IOException();
            String at=on("addToEnd")?head[1]:"0",album=t.albumId;
            boolean found=false;
            for(int i=1;i<lines.length;i++){
                String[] row=lines[i].split("\t",-1);
                if(row.length==3&&t.id.equals(row[0])){
                    at=row[1];if(!row[2].isEmpty())album=row[2];found=true;break;
                }
            }
            if(!remove&&found)return "Трек уже есть в плейлисте";
            if(remove&&!found)return "Трек уже убран";
            if(album.isEmpty())album="-";
            Net.api(remove?"listRemove":"listAdd",id,head[0]+","+at+","+t.id+","+album);
            return remove?"Трек убран":"Трек добавлен";
        },message->{
            host.toast(message);host.details.cards.invalidateLists();refreshCards();
            if(ownList()&&id.equals(entityId))listing("playlist",id,"",title);
        });
    }

    void tune(){
        if(unavailable())return;
        host.fetch("stationOptions","",()->Net.decode("stationOptions",Net.bytes("stationOptions","","")),options->{
            Map<String,List<String[]>> groups=new LinkedHashMap<>();
            for(String row:options.split("\n")){
                String[] fields=row.split("\t",-1);
                if(fields.length==4)groups.computeIfAbsent(fields[0],x->new ArrayList<>()).add(fields);
            }
            if(groups.isEmpty()){host.toast("У этой волны нет настроек");return;}
            String[] keys=groups.keySet().toArray(new String[0]);String[] titles=new String[keys.length+1];
            for(int i=0;i<keys.length;i++)titles[i]=groups.get(keys[i]).get(0)[1];
            titles[keys.length]="Сбросить настройки";
            new RsPrompt(host).setTitle("Настроить волну").setItems(titles,(d,index)->{
                if(index==keys.length){host.resetWave();return;}
                List<String[]> values=groups.get(keys[index]);String[] names=new String[values.size()];
                LinkedHashSet<String> selected=new LinkedHashSet<>(Arrays.asList(get("waveOptions").split(",")));
                selected.remove("");int current=-1;
                for(int j=0;j<names.length;j++){
                    names[j]=values.get(j)[2];
                    if(selected.remove(values.get(j)[3]))current=j;
                }
                new RsPrompt(host).setTitle(titles[index]).setSingleChoiceItems(names,current,(dia,which)->{
                    dia.dismiss();String seed=values.get(which)[3];
                    if(keys[index].equals("station"))host.wave(seed,names[which]);
                    else{
                        if(!seed.isEmpty())selected.add(seed);
                        List<String> labels=new ArrayList<>();
                        for(List<String[]> group:groups.values())for(String[] option:group)
                            if(!option[3].isEmpty()&&selected.contains(option[3]))labels.add(option[2]);
                        put("waveOptions",String.join(",",selected));
                        host.wave("",String.join(" · ",labels));
                    }
                }).show();
            }).show();
        });
    }
}
