package app.local.yandexmusicbld;

import android.content.SharedPreferences;

final class PreferenceDefaults {
    private PreferenceDefaults(){}

    static void apply(SharedPreferences prefs){
        SharedPreferences.Editor defaults=null;
        for(String k:new String[]{"motion","transitions","covers","autonext","autowave","resume","diagnostics","seamless","preload",
                                   "checkOnOpen","alerts","announcements","autoStage","checks"}){
            if(prefs.contains(k))continue;
            if(defaults==null)defaults=prefs.edit();
            boolean enabled=!"autoStage".equals(k);
            // Older profiles may only have some of the compact update switches.
            // Never replace an explicit background-job choice from Advanced.
            if("checks".equals(k))enabled="1".equals(prefs.getString("checkOnOpen","1"))&&
                ("1".equals(prefs.getString("alerts","1"))||"1".equals(prefs.getString("autoStage","0")));
            defaults.putString(k,enabled?"1":"0");
        }
        if(defaults!=null)defaults.apply();
    }
}
