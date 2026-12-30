package app.local.yandexmusicbld;

import java.util.List;
import app.local.yandexmusicbld.Core.Track;

final class SaveSheet {
    private SaveSheet(){}
    static void open(Main host,List<Track> items,long seconds,boolean review){
        if(!host.active||host.isFinishing()||items.isEmpty()||!Net.signed())return;
        RsSavePanel.tracks(host,items,review,seconds);
    }
}
