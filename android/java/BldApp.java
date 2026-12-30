package app.local.yandexmusicbld;

import android.app.Application;

/** Install the last-resort crash writer before loading native code or UI. */
public final class BldApp extends Application {
    @Override public void onCreate(){
        super.onCreate();
        Journal.install(this);
    }
}
