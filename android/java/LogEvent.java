package app.local.yandexmusicbld;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Shared by the crash writer, export and on-device preview. No device
 * default timezone or locale is used when matching two different logs. */
final class LogEvent {
    private static DateTimeFormatter format(String pattern){
        return DateTimeFormatter.ofPattern(pattern,Locale.ROOT).withZone(ZoneId.of("Europe/Moscow"));
    }
    static final DateTimeFormatter SHORT=format("HH:mm:ss"),FULL=format("dd.MM.yyyy HH:mm:ss.SSS");
    private static final DateTimeFormatter ISO=format("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    static String time(long stamp){return ISO.format(Instant.ofEpochMilli(stamp));}
    static long timestamp(String line){
        if(line.length()<16||line.charAt(13)!=' ')return 0;
        try{return Long.parseLong(line.substring(0,13));}
        catch(NumberFormatException ignored){return 0;}
    }
    static String field(String row,String name){
        String key=" "+name+"=";
        int pos=row.indexOf(key);if(pos<0)return "";
        pos+=key.length();
        int end=row.indexOf(' ',pos);
        return row.substring(pos,end<0?row.length():end).trim();
    }
    static long number(String row,String name){
        return number(row,name,0);
    }
    static long number(String row,String name,long fallback){
        String value=field(row,name);
        if(value.isEmpty())return fallback;
        try{return Long.parseLong(value);}catch(NumberFormatException bad){return fallback;}
    }
    static boolean failure(String line){
        return line.length()<=LogStore.MAX_ROW&&line.endsWith("\n")&&timestamp(line)>0&&
            (line.startsWith(" crash ",13)||line.startsWith(" process_exit_error ",13))&&
            TraceLine.ROW.matcher(line.substring(14,line.length()-1)).matches();
    }
    // Older Android exit records were written with the restart time in the
    // first column. at_ms is the actual time of the reported failure.
    static long failureTime(String line){
        long recorded=timestamp(line);
        if(!line.startsWith(" process_exit_error ",13))return recorded;
        long at=number(line,"at_ms");
        return at>=1_000_000_000_000L&&at<=recorded?at:recorded;
    }
    static String normalized(String line){
        int utc=line.lastIndexOf(" utc=");
        if(utc<0&&line.contains(" msk="))return line;
        long stamp=failureTime(line);
        if(stamp<=0)return line;
        return stamp+line.substring(13,utc>0?utc:line.length())+" msk="+time(stamp);
    }
    // A route name must be a fixed screen key. Never persist URLs, queue
    // names, title strings, search terms or IDs sent as route arguments.
    static String screenKey(String page){
        if(page==null)return "other";
        if(page.startsWith("landing/"))return "landing";
        if(page.startsWith("tag/"))return "tag";
        return screenName(page).isEmpty()?"other":page;
    }
    static String screenName(String page){
        switch(page){
            case "home":return "Моя волна";
            case "player":return "Плеер";
            case "likes":case "liked":return "Мне нравится";
            case "collection":return "Коллекция";
            case "listing":return "Список треков";
            case "browse":return "Каталог";
            case "overview":return "Обзор";
            case "concerts":return "Концерты";
            case "landing":return "Подборка";
            case "tag":return "Категория";
            case "recent":return "Недавно слушали";
            case "downloads":return "Скачанные";
            case "blocked":return "Дизлайки";
            case "navigation":return "Нижняя панель";
            case "profile":return "Профиль";
            case "profileLinks":return "Ссылки";
            case "album":return "Альбом";
            case "artist":return "Исполнитель";
            case "playlist":return "Плейлист";
            case "search":return "Поиск";
            case "journal":return "Журнал событий";
            case "appearance":return "Оформление";
            case "soundPrefs":case "playback":return "Звук и воспроизведение";
            case "quality":return "Качество звука";
            case "filePrefs":case "storage":return "Загрузки и память";
            case "transfers":return "Загрузки";
            case "settings":return "Настройки";
            case "opt":return "Оптимизация";
            case "equalizer":return "Эквалайзер";
            case "queue":return "Очередь";
            case "updates":case "releaseSettings":case "releaseMore":return "Обновления";
            case "login":return "Вход";
            case "boot":return "Запуск";
            case "about":return "О приложении";
            case "tastePrefs":return "Рекомендации";
            case "lyrics":return "Текст песни";
            case "local":return "На устройстве";
            case "tracks":return "Треки";
            default:return "";
        }
    }
    static boolean javaMatch(String last,long at,int reason){
        return reason==4&&last.startsWith(" crash ",13)&&Math.abs(timestamp(last)-at)<10000;
    }
    private static String exit(String value){
        switch(value){
            case "2":return "Приложение завершено сигналом";
            case "3":return "Недостаточно памяти";
            case "4":return "Сбой Java";
            case "5":return "Сбой нативного кода";
            case "6":return "Приложение не отвечало";
            case "7":return "Ошибка запуска";
            case "9":return "Превышено ограничение ресурсов";
            default:return "Завершение процесса · "+value;
        }
    }
    // Before exception types were recorded the journal stored categories.
    private static String legacyFailure(String reason){
        switch(reason){
            case "null":return "NullPointerException";
            case "memory":return "Недостаточно памяти";
            case "permission":return "Ошибка доступа";
            case "cast":return "ClassCastException";
            case "state":return "IllegalStateException";
            case "argument":return "IllegalArgumentException";
            case "bounds":return "IndexOutOfBoundsException";
            case "linkage":return "Ошибка загрузки кода";
            case "io":return "Ошибка ввода-вывода";
            default:return "Сбой Java";
        }
    }
    static String describe(String row){
        if(!failure(row))return "";
        String[] parts=row.trim().split(" ",4);
        // Android frequently wraps the cause in an ActivityThread exception.
        // Prefer the innermost retained type and sites, falling back only
        // when that cause does not have a frame of the requested kind.
        int cause=row.lastIndexOf(" cause=");
        String root=cause<0?row:row.substring(cause);
        String kind=field(root,"type"),os=field(root,"os"),app=field(root,"at");
        if(os.isEmpty())os=field(row,"os");
        if(app.isEmpty())app=field(row,"at");
        if(kind.isEmpty()){
            if(parts[1].equals("process_exit_error"))kind=exit(parts[2]);
            else kind=legacyFailure(field(root,cause<0?"reason":"cause"));
        }
        String screen=screenName(field(row,"screen")),version=field(row,"version"),build=field(row,"build");
        StringBuilder text=new StringBuilder(FULL.format(Instant.ofEpochMilli(failureTime(row)))).append(" МСК");
        long api=number(row,"api");
        if(api>0)text.append(" · API ").append(api);
        if(!version.isEmpty())text.append(" · ").append(version);
        else if(!build.isEmpty()&&!build.equals("0"))text.append(" · Сборка ").append(build);
        if(!screen.isEmpty())text.append("\n").append(screen);
        text.append("\n").append(kind);
        if(parts[1].equals("process_exit_error")&&(parts[2].equals("2")||parts[2].equals("5"))){
            long status=number(row,"status");
            if(status>0)text.append(" · Сигнал ").append(status);
        }
        if(!os.isEmpty())text.append("\n").append(os);
        if(!app.isEmpty())text.append("\n").append(app);
        return text.toString();
    }
}
