package app.local.yandexmusicbld;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Only the first sessions in /music-history contain full models.
 * Load just the source cards used by the day view. Track details are
 * needed only for a session without a known source. No library writes. */
final class RsHistory {
    private static final int LIMIT=1000, BATCH=200;
    private static final class Missing {
        final JSONObject request;
        final List<JSONObject> refs=new ArrayList<>();
        Missing(String type,Object item)throws JSONException{
            request=new JSONObject().put("type",type).put("data",new JSONObject().put("itemId",item));
        }
    }
    private static String key(String type,Object id){return type+"\n"+String.valueOf(id);}
    private static boolean collect(Map<String,Missing> missing,JSONObject obj)throws JSONException{
        if(obj==null)return false;
        String t=obj.optString("type","");
        if(!t.equals("wave")&&!t.equals("album")&&!t.equals("playlist")&&!t.equals("artist")&&!t.equals("track"))return false;
        JSONObject data=obj.optJSONObject("data");
        if(data==null)return false;
        if(data.optJSONObject("fullModel")!=null)return true;
        Object ref=data.opt("itemId");
        if(ref==null||ref==JSONObject.NULL||ref.toString().length()>400)return false;
        String k=key(t,ref);
        Missing item=missing.get(k);
        if(item==null){item=new Missing(t,ref);missing.put(k,item);}
        item.refs.add(data);
        return true;
    }
    static List<Browse.Entry> read()throws Exception{
        byte[] raw=Net.bytes("history","","");
        JSONObject parsed=new JSONObject(new String(raw,StandardCharsets.UTF_8));
        JSONObject root=parsed.optJSONObject("result");
        if(root==null)root=parsed;
        JSONArray dates=root.optJSONArray("historyTabs");
        if(dates==null)throw new IOException();
        Map<String,Missing> missing=new LinkedHashMap<>();
        int left=LIMIT;
        for(int i=0;i<dates.length()&&left>0;i++){
            JSONObject day=dates.optJSONObject(i);
            JSONArray sessions=day==null?null:day.optJSONArray("items");
            if(sessions==null)continue;
            for(int j=0;j<sessions.length()&&left>0;j++){
                JSONObject group=sessions.optJSONObject(j);
                JSONArray songs=group==null?null:group.optJSONArray("tracks");
                if(songs==null||songs.length()==0)continue;
                left-=Math.min(left,songs.length());
                if(!collect(missing,group.optJSONObject("context")))collect(missing,songs.optJSONObject(0));
            }
        }
        if(!missing.isEmpty()){
            List<Missing> all=new ArrayList<>(missing.values());
            int count=0;
            for(int i=0;i<all.size();i+=BATCH){
                Net.guard();
                JSONArray entries=new JSONArray();
                for(int j=i;j<Math.min(all.size(),i+BATCH);j++)entries.put(all.get(j).request);
                String body=new JSONObject().put("items",entries).toString();
                try{
                    byte[] data=Net.bytes("historyItems","",body);
                    JSONObject response=new JSONObject(new String(data,StandardCharsets.UTF_8));
                    JSONObject wrapped=response.optJSONObject("result");
                    JSONArray items=(wrapped==null?response:wrapped).optJSONArray("items");
                    if(items==null)break;
                    for(int j=0;j<items.length();j++){
                        JSONObject item=items.optJSONObject(j);
                        JSONObject fields=item==null?null:item.optJSONObject("data");
                        if(fields==null||fields.optJSONObject("fullModel")==null)continue;
                        Missing row=missing.get(key(item.optString("type"),fields.opt("itemId")));
                        if(row==null)continue;
                        for(JSONObject ref:row.refs)ref.put("fullModel",fields.getJSONObject("fullModel"));
                        count+=row.refs.size();
                    }
                }catch(Net.Status failure){
                    if(failure.code==401||failure.code==403)throw failure;
                    break;
                }catch(IOException|JSONException partial){Net.guard();break;}
            }
            if(count>0)raw=root.toString().getBytes(StandardCharsets.UTF_8);
            Journal.operation("history_hydrated","timeline",count);
        }
        return RsCatalog.parse(Net.decode("timeline",raw),"");
    }
}
