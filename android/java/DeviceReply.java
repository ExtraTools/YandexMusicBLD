package app.local.yandexmusicbld;

import java.io.IOException;
import org.json.*;

// A server frame can carry both a state and a default-valued error field.
// Only a positively identified payload may use an empty error object. Never
// accept a nonzero error or treat an error-only frame as a successful transfer.
final class DeviceReply {
    static final int DIRECTORY=1, STATE=2, COMMAND=3;
    private DeviceReply(){}
    static final class Refusal extends IOException {
        final int code,stage;
        Refusal(int stage,int code){this.stage=stage;this.code=code;}
        String hint(){
            switch(code){
                case 7:case 16:case 401:case 403:return "Сервис отклонил доступ к устройствам. Проверь аккаунт и подписку";
                case 8:case 14:case 429:case 503:return "Сервис устройств временно недоступен. Попробуй позже";
                default:return "Не удалось связаться с устройствами Яндекс Музыки";
            }
        }
    }
    // Never log message, arbitrary strings, identifiers or redirect tickets.
    private static int status(Object value){
        if(value==null||value==JSONObject.NULL||Boolean.FALSE.equals(value))return 0;
        if(value instanceof Number&&((Number)value).doubleValue()==0)return 0;
        if(!(value instanceof String||value instanceof Number))return -1;
        switch(value.toString().trim()){
            case "":case "OK":case "0":return 0;
            case "INVALID_ARGUMENT":return 3;
            case "PERMISSION_DENIED":return 7;
            case "RESOURCE_EXHAUSTED":return 8;
            case "UNAVAILABLE":return 14;
            case "UNAUTHENTICATED":return 16;
            case "400":case "401":case "403":case "404":case "409":case "429":
            case "500":case "502":case "503":case "504":return Integer.parseInt(value.toString().trim());
            default:
                String code=value.toString().trim();
                if(code.matches("[1-9]|1[0-6]"))return Integer.parseInt(code);
                return -1;
        }
    }
    static void validate(JSONObject body,int stage)throws Refusal{
        boolean state=body.optJSONArray("devices")!=null||body.optJSONObject("player_state")!=null;
        boolean redirect=body.optString("host","").length()>0&&body.has("redirect_ticket")&&body.has("session_id");
        boolean payload=stage==STATE?state:stage==DIRECTORY?redirect:state||!body.optString("rid","").isEmpty();
        Object error=body.opt("error");
        if(error!=null&&error!=JSONObject.NULL){
            int code;
            if(error instanceof JSONObject){
                JSONObject details=(JSONObject)error;
                code=status(details.opt("code"));
                if(code==0&&(!details.optString("message","").trim().isEmpty()||
                        details.length()>(details.has("code")?1:0)+(details.has("message")?1:0)))code=-1;
            }else code=status(error);
            if(code!=0||!payload)throw new Refusal(stage,code==0?-1:code);
        }
        if(stage!=COMMAND&&!payload)throw new Refusal(stage,-2);
    }
}
