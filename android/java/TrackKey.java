package app.local.yandexmusicbld;

/** Numeric song IDs and the opaque IDs used for account uploads.
 * Keep these checks identical across download, artwork and queue paths. */
final class TrackKey {
    private TrackKey(){}
    static boolean numeric(String id){
        if(id.isEmpty()||id.length()>22)return false;
        for(int i=0;i<id.length();i++)if(id.charAt(i)<'0'||id.charAt(i)>'9')return false;
        return true;
    }
    // Mirrors musicTrackId in Blood. Never apply this to user IDs or
    // other database keys. Reject URL delimiters and filenames with dots.
    static boolean valid(String id){
        if(numeric(id))return true;
        if(id.length()<16||id.length()>64)return false;
        boolean letter=false,digit=false;
        for(int i=0;i<id.length();i++){
            char c=id.charAt(i);
            if(c=='_'||c=='-'){if(i==0||i+1==id.length())return false;}
            else if(c>='0'&&c<='9')digit=true;
            else if(c>='a'&&c<='z'||c>='A'&&c<='Z')letter=true;
            else return false;
        }
        return letter&&digit;
    }

    static boolean cover(String id){
        return valid(id)||id.startsWith("art-")&&id.matches("art-[0-9a-f]{24}");
    }
    static String completed(String name){
        if(!name.endsWith(".data"))return "";
        String id=name.substring(0,name.length()-5);
        return valid(id)?id:"";
    }
}
