package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.Build;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;
import org.json.*;
import static app.local.yandexmusicbld.Core.*;

// Networking only runs while the user is using the device sheet. No background
// account takeover, playlist replacement or remote play on application launch.
final class Devices {
    private static final String DIRECTORY="wss://ynison.music.yandex.ru/redirector.YnisonRedirectService/GetRedirectToYnison";
    private static final String PLAYER="/ynison_state.YnisonStateService/PutYnisonState";
    private static final int CAP=3800000;
    private static volatile int preferredId;
    private final Main host;
    private final String own;
    private int ticket;
    Devices(Main activity){
        host=activity;
        if(!prefs.contains("endpoint"))put("endpoint",UUID.randomUUID().toString().replace("-",""));
        own=get("endpoint");
    }
    private static final class Socket extends WebSocketClient {
        private final ArrayBlockingQueue<String> data=new ArrayBlockingQueue<>(8);
        Socket(String address,String token,JSONObject protocol)throws Exception{
            super(new URI(address),new Draft_6455(Collections.emptyList(),CAP),headers(token,protocol),9000);
            setConnectionLostTimeout(22);
        }
        private static Map<String,String> headers(String token,JSONObject protocol)throws IOException{
            String auth="Bearer, v2, "+protocol.toString();
            if(token.indexOf('\r')>=0||token.indexOf('\n')>=0||auth.length()>16384)throw new IOException();
            Map<String,String> headers=new LinkedHashMap<>();
            headers.put("Sec-WebSocket-Protocol",auth);
            headers.put("Origin","https://music.yandex.ru");
            headers.put("Authorization","OAuth "+token);
            return headers;
        }
        public void onOpen(ServerHandshake response){}
        public void onError(Exception ex){data.offer("");}
        public void onClose(int code,String reason,boolean remote){data.offer("");}
        public void onMessage(String raw){
            if(raw.length()<=CAP&&data.offer(raw))return;
            close(1009);
        }
        void begin()throws Exception{
            Net.guard();
            if(!connectBlocking(12,TimeUnit.SECONDS))throw new SocketTimeoutException();
        }
        String receive(int stage)throws Exception{
            String raw=data.poll(12,TimeUnit.SECONDS);
            if(raw==null)throw new SocketTimeoutException();
            if(raw.isEmpty()||raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>CAP)throw new IOException();
            JSONObject body=new JSONObject(raw);
            try{DeviceReply.validate(body,stage);}
            catch(DeviceReply.Refusal refusal){
                Journal.event("device_reply_error",refusal.code,new TraceLine().n("stage",stage)
                    .n("state",body.has("player_state")?1:0).n("devices",body.has("devices")?1:0));
                throw refusal;
            }
            return raw;
        }
    }
    interface Link<T>{T run(Socket link,String raw)throws Exception;}
    private <T> T connect(boolean control,Link<T> body)throws Exception{
        Net.guard();
        String access=Net.access();
        JSONObject meta=new JSONObject().put("app_name","YandexMusicBLD").put("type",2);
        String endpoint=control?own+"-ctl":own;
        JSONObject protocol=new JSONObject().put("Ynison-Device-Id",endpoint).put("Ynison-Device-Info",meta.toString());
        Socket first=new Socket(DIRECTORY,access,protocol);
        JSONObject reply;
        try{first.begin();reply=new JSONObject(first.receive(DeviceReply.DIRECTORY));}finally{first.close();}
        String server=reply.getString("host");
        if(server.indexOf('\n')>=0||server.indexOf('\r')>=0||server.indexOf('\t')>=0||
                !call("device","action","server","host",server).equals("ok"))throw new IOException();
        String address="wss://"+server+PLAYER;
        URI checked=new URI(address);
        if(checked.getUserInfo()!=null||checked.getHost()==null||!server.equals(checked.getRawAuthority())||
            !(checked.getHost().endsWith(".yandex.ru")||checked.getHost().endsWith(".yandex.net")))throw new IOException();
        protocol.put("Ynison-Redirect-Ticket",reply.getString("redirect_ticket"));
        protocol.put("Ynison-Session-Id",reply.getString("session_id"));
        Socket next=new Socket(address,access,protocol);
        try{
            next.begin();Net.guard();
            next.send(call("device","action","hello","own",own,"observer",control?0:1,"version",Updates.name()));
            String state=next.receive(DeviceReply.STATE);Net.guard();
            return body.run(next,state);
        }finally{next.close();}
    }
    static final class State{
        String active="";
        final LinkedHashMap<String,String> options=new LinkedHashMap<>();
        final HashMap<String,String> types=new HashMap<>();
        boolean remote(){return options.containsKey(active);}
    }
    State parse(String raw){
        State state=new State();
        for(String row:call("device","action","devices","json",raw,"own",own).split("\n")){
            String[] f=row.split("\t",-1);
            if(f.length==2&&f[0].equals("@active"))state.active=f[1];
            if(f.length==4&&f[0].equals("device")){
                state.options.put(f[1],f[2]);state.types.put(f[1],f[3]);
            }
        }
        return state;
    }
    void open(){
        new RsDevices(host,this).show(Net.signed()&&!on("offline"));
    }
    // A snapshot must never request the controller role or change the queue.
    void snapshot(RsDevices panel){
        int rev=++ticket,epoch=Net.epoch;
        long begun=android.os.SystemClock.elapsedRealtime();
        Journal.operation("api_start","devices",0);
        Net.async(epoch,()->{
            State data=null;
            try{
                data=connect(false,(socket,raw)->parse(raw));
                Journal.operation("api_success_ms","devices",(int)(android.os.SystemClock.elapsedRealtime()-begun));
            }catch(Exception ex){
                Journal.error("api_error","devices",ex,begun);
            }
            State state=data;
            Net.ui.post(()->{if(rev==ticket&&epoch==Net.epoch&&!host.isDestroyed())panel.ready(state);});
        });
    }
    void target(String key){
        if(!Net.signed()||on("offline")){host.toast("Проверь подключение к Яндекс Музыке");return;}
        if(key.isEmpty())resume();else sendHere(key);
    }
    private static AudioDeviceInfo[] available(){
        return app.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS);
    }
    static boolean route(MediaPlayer player){
        int id=preferredId;
        // AudioRouting existed earlier, but MediaPlayer only implements it
        // since Android 9. On Oreo leave the system route untouched.
        if(Build.VERSION.SDK_INT<28){preferredId=0;return id==0;}
        if(id==0)return player.setPreferredDevice(null);
        for(AudioDeviceInfo out:available())if(out.getId()==id)return player.setPreferredDevice(out);
        return false;
    }
    static void resetRoute(){preferredId=0;}
    static boolean removed(AudioDeviceInfo[] removed){
        if(preferredId!=0)for(AudioDeviceInfo out:removed)if(preferredId==out.getId()){
            resetRoute();return true;
        }
        return false;
    }
    static boolean override(){return preferredId!=0;}
    void local(){
        if(Build.VERSION.SDK_INT<28){
            host.toast("На Android 8 выход звука выбирает система");
            return;
        }
        ArrayList<String> labels=new ArrayList<>();ArrayList<Integer> ids=new ArrayList<>();
        labels.add("Автоматически");ids.add(0);
        int selected=0;
        try{
            for(AudioDeviceInfo d:available()){
                String kind;
                switch(d.getType()){
                    case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:kind="Динамик";break;
                    case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:case 26:case 27:kind="Bluetooth";break;
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET:case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:kind="Наушники";break;
                    case AudioDeviceInfo.TYPE_USB_DEVICE:case AudioDeviceInfo.TYPE_USB_HEADSET:kind="USB";break;
                    case AudioDeviceInfo.TYPE_HDMI:kind="HDMI";break;
                    default:continue;
                }
                if(d.getId()==preferredId)selected=ids.size();
                ids.add(d.getId());labels.add(kind+(d.getProductName()==null?"":"  ·  "+d.getProductName()));
            }
        }catch(SecurityException ignored){}
        new RsPrompt(host).setTitle("Вывод звука").setSingleChoiceItems(labels.toArray(new String[0]),selected,(dialog,i)->{
            dialog.dismiss();preferredId=ids.get(i);
            if(Playback.self!=null&&!Playback.self.route()){preferredId=0;host.toast("Устройство недоступно");}
        }).setNegativeButton("Отмена",null).show();
    }
    private String queueMessage(long time){
        if(current()==null||current().local())return "";
        // Send the canonical order plus a permutation, without asking another
        // device to reshuffle the queue. Local documents have no transferable ID.
        ArrayList<Track> portable=new ArrayList<>();
        int at=0;
        for(int i=Math.max(0,index-500);i<Math.min(queue.size(),index+1000);i++){
            Track t=queue.get(i);if(t.local())continue;
            if(i<index)at++;
            portable.add(t);
        }
        StringJoiner ids=new StringJoiner(","),shuffle=new StringJoiner(",");
        ArrayList<Integer> positions=new ArrayList<>(portable.size());
        for(int i=0;i<portable.size();i++)positions.add(i);
        if(on("shuffle")&&!on("wave")&&positions.size()>1){
            positions.sort(Comparator.comparingInt(i->{
                int rank=portable.get(i).queueRank;
                return rank<0?Integer.MAX_VALUE:rank;
            }));
            int[] order=new int[positions.size()];
            for(int i=0;i<positions.size();i++)order[positions.get(i)]=i;
            for(int slot:order)shuffle.add(Integer.toString(slot));
            at=order[at];
        }
        for(int slot:positions){
            Track t=portable.get(slot);
            ids.add(t.id+(Store.numeric(t.albumId)?":"+t.albumId:""));
        }
        return call("device","action","send","own",own,"time",time,"at",at,"ids",ids.toString(),"order",shuffle.toString(),
            "playing",Playback.playing()?1:0,"repeat",get("repeat"),"wave",get("wave"),"station",get("station"),
            "position",Playback.elapsed(),"length",Playback.duration());
    }
    private void sendHere(String key){
        int rev=++ticket;Track chosen=current();long stamp=System.currentTimeMillis();
        if(chosen!=null&&chosen.local()){host.toast("Файлы с телефона доступны только на нём");return;}
        String message=queueMessage(stamp);
        host.fetch("handoff","",()->connect(true,(socket,raw)->{
            State s=parse(raw);if(!s.options.containsKey(key))throw new IOException();
            if(!message.isEmpty()&&(s.active.isEmpty()||s.active.equals(own))){
                Net.guard();socket.send(message);socket.receive(DeviceReply.COMMAND);
            }
            String cmd=call("device","action","move","own",own,"target",key,"time",stamp+1);
            if(cmd.isEmpty())throw new IOException();
            Net.guard();socket.send(cmd);socket.receive(DeviceReply.COMMAND);return s.options.get(key);
        }),name->{
            if(rev!=ticket)return;
            if(Playback.playing()&&current()==chosen)Playback.self.pause();
            host.toast("Выбрано устройство · "+name);
        });
    }
    private static final class Resume{
        final List<Track> tracks=new ArrayList<>();
        int index,position;
        boolean shuffle;
        String seed,repeat;
    }
    private void resume(){
        host.toast("Запрашиваем очередь…");
        int rev=++ticket;
        host.fetch("resume","",()->{
            String raw=connect(false,(socket,json)->call("device","action","resume","own",own,"json",json));
            String[] f=raw.split("\t",-1);
            if(f.length!=6&&f.length!=7)return null;
            String[] ids=f[5].split(",");
            int item=Integer.parseInt(f[0]);Resume result=new Resume();
            int[] ranks=new int[ids.length];
            result.shuffle=f.length==7;
            if(result.shuffle){
                String[] order=f[6].split(",");
                if(order.length!=ids.length)return null;
                String[] list=ids.clone();int selected=-1;
                for(int i=0;i<ids.length;i++){
                    int slot=Integer.parseInt(order[i]);
                    if(slot<0||slot>=ids.length)return null;
                    ids[i]=list[slot];ranks[i]=slot;
                    if(slot==item)selected=i;
                }
                if(selected<0)return null;
                item=selected;
            }
            result.position=(int)Math.min(Integer.MAX_VALUE,Long.parseLong(f[1]));
            result.seed=f[4];result.repeat=f[3];
            int begin=Math.max(0,item-1000),end=Math.min(ids.length,item+1000);
            if(!result.seed.isEmpty()){begin=item;end=item+1;}
            HashMap<String,Track> map=new HashMap<>();
            for(int i=begin;i<end;i+=100){
                String keys=String.join(",",Arrays.copyOfRange(ids,i,Math.min(end,i+100)));
                for(Track t:Net.batch("tracks",keys,"").tracks)map.put(t.id,t);
            }
            if(!map.containsKey(ids[item]))return null;
            for(int i=begin;i<end;i++){
                Track t=map.get(ids[i]);if(t==null)continue;
                if(i==item)result.index=result.tracks.size();
                result.tracks.add(t.atRank(result.shuffle?ranks[i]:i));
            }
            return result;
        },(Resume result)->{
            if(rev!=ticket||!host.active)return;
            if(result==null){host.toast("Нет доступной очереди на другом устройстве");return;}
            Track t=result.tracks.get(result.index);
            new RsPrompt(host).setTitle("Продолжить здесь?").setMessage(t.title+"  ·  "+clock(result.position))
                .setPositiveButton("Слушать",(dialog,i)->{
                    put("repeat",result.repeat);put("station",result.seed);put("session","");
                    boolean radio=!result.seed.isEmpty();
                    if(!radio)put("shuffle",result.shuffle?"1":"0");
                    Core.selectOrdered(result.tracks,result.index,radio,result.position,call("origin","radio",radio?1:0),true);
                }).setNegativeButton("Отмена",null).show();
        });
    }
}
