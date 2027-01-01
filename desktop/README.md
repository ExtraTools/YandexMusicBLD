# Яндекс Музыка BLD для ПК

[![Яндекс Музыка BLD 0.2.0 FIX2](../docs/brand/fix2-0.2.0.webp)](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.0.2-build20)

В **0.2.0 FIX2** (0.2.0.2, сборка 20) изменились настройки обновлений на Android. В Windows и Linux обновился только номер версии.

| Система | Установка | Без установки |
|---|---|---|
| Windows 10 и 11, x64 | [Установщик](https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.2.0.2-build20/YandexMusicBLD-0.2.0.2-Windows-x64-Setup.exe) | [Архив ZIP](https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/6e14a078519e0fe7d9ddb7294a7e567aa9e66c8d/desktop/YandexMusicBLD-0.2.0.2-Windows-x64-Portable.zip) |
| Linux x86_64 | [Пакет DEB](https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.2.0.2-build20/yamusic-bld_0.2.0.2-20_amd64.deb) | [Архив tar.gz](https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/6e14a078519e0fe7d9ddb7294a7e567aa9e66c8d/desktop/YandexMusicBLD-0.2.0.2-Linux-x86_64.tar.gz) |

**На Windows** установщик добавляет приложение в профиль текущего пользователя. Если выбрал ZIP, распакуй его целиком и запусти `YandexMusicBLD.exe`. Папки `assets` и `licenses` должны оставаться рядом с ним. В этом выпуске у EXE нет подписи Authenticode. Сверить SHA-256 можно командой `Get-FileHash .\YandexMusicBLD-0.2.0.2-Windows-x64-Setup.exe` и по списку контрольных сумм на странице выпуска.

**На Linux** открой каталог с пакетом и выполни `sudo apt install ./yamusic-bld_0.2.0.2-20_amd64.deb`. Для переносимой версии распакуй архив и запусти `./yamusic-bld`. Нужны glibc 2.34+, X11 или XWayland, libcurl с OpenSSL, OpenSSL 3 и PulseAudio, PipeWire с поддержкой PulseAudio или ALSA. Для входа нужен работающий Secret Service и libsecret. [Зависимости и ярлык](packaging/linux/README.md).

## Первое прослушивание

Открой папку с MP3, FLAC, WAV или Ogg Vorbis. Плеер подхватит обложки и теги. Свою музыку можно слушать без аккаунта. Для синхронного текста положи рядом с треком одноимённый файл LRC.

Для доступа к каталогу выбери вход через Яндекс ID. Открой [ya.ru/device](https://ya.ru/device) и введи код со своего экрана. Доступность «Моей волны», лайков, плейлистов и полноразмерных треков зависит от подписки, региона и прав на запись. Если в каталоге нет подходящего MP3 или FLAC, трек может оказаться недоступен.

На главной металл реагирует на звучание трека. В настройках можно выбрать тему и отключить движение. Обновления ведут на страницу выпуска для ручной установки. [Версия на телефоне](../docs/ANDROID.md) синхронизирована с ПК, их библиотеки и профили хранятся отдельно.

| Клавиши | Действие |
|---|---|
| Ctrl + O | Выбрать папку с музыкой |
| Ctrl + F | Перейти к поиску |
| Пробел | Воспроизвести или поставить на паузу |
| Ctrl + ← или → | Сменить трек |
| ← или → | Перемотать на пять секунд |
| ↑ или ↓ | Изменить громкость |
| Ctrl + M | Переключить мини-плеер |
| Ctrl + , | Открыть настройки |
| F11 | Переключить полноэкранный режим |

## Данные

Настройки, индекс и временные файлы лежат в `%LOCALAPPDATA%\YandexMusicBLD` на Windows, в `$XDG_DATA_HOME/yamusic-bld` и `$XDG_CACHE_HOME/yamusic-bld` на Linux. По умолчанию Linux использует `~/.local/share` и `~/.cache`. Эти пути общие для установленной и переносимой копий пользователя. Данные авторизации защищены DPAPI в Windows и системным хранилищем секретов в Linux. Выход из профиля выполняй в приложении.

Новости приходят в открытое окно BLD. Если ты печатаешь, читаешь другую новость или включил мини-плеер, новая карточка подождёт. Когда приложение свёрнуто, вернись в основное окно.

При доступном зеркале клиент сначала проверяет там обновления и новости. Резервный канал использует GitHub. Новости фильтруются по платформе, версии и сроку действия. Непрочитанные сообщения доступны из меню, даже если ты закрыл первое всплывающее окно. [Как настроить сервер](../server/updates/README.md).

## Сборка

Собирается из корня этого репозитория в Linux x86_64. Используются общие модули `blood/`, экранная логика `desktop/blood/` и нативные адаптеры C в `desktop/src/`. У приложения нет зависимости от браузерного движка. За интерфейс отвечают Win32 и X11, за декодирование и воспроизведение — miniaudio и stb_vorbis.

Нужны Blood 0.0.26 со стандартной библиотекой, Clang, LLD и llvm-ar, Python 3 с Pillow и fonttools, компилятор C, librsvg и Cairo. Для Linux установи заголовки X11, libcurl и OpenSSL. Для Windows подготовь x64 MSVC CRT и Windows SDK в формате xwin с каталогами `crt/include`, `crt/lib/x86_64`, `sdk/include/{ucrt,shared,um}` и `sdk/lib/{um,ucrt}/x86_64`. Для ресурсов и установщика потребуются llvm-rc, llvm-cvtres и NSIS.

В `RS_ROOT` укажи [исходники RS](https://github.com/ExtraTools/YandexMusicRS/tree/v2.3.2-build32) с публичными параметрами клиента, либо задай пять переменных `BLD_OAUTH_CLIENT_ID`, `BLD_OAUTH_CLIENT_SECRET`, `BLD_ANDROID_CLIENT`, `BLD_ANDROID_APP_CLIENT` и `BLD_SIGN_KEY`. Эти параметры встраиваются в клиент. Личные токены, пароли и закрытые ключи сюда передавать нельзя. Сборка использует готовые определения и не запускает сборщик RS.

```bash
export RS_ROOT=/path/to/YandexMusicRS
export BLD_OUT="$PWD/build/desktop"
cd desktop
python3 build.py linux --check
python3 build.py linux --test
python3 build.py linux
python3 packaging/linux/package.py 0.2.0.2 20 "$BLD_OUT/linux/dist" "$BLD_OUT/packages" --smoke

export SDK=/path/to/xwin
python3 build.py windows
python3 packaging/windows/package.py 0.2.0.2 20 "$BLD_OUT/windows/dist" "$BLD_OUT/packages" "$BLD_OUT/windows/rc"
```

Исполняемые файлы появятся в `$BLD_OUT/{linux,windows}/dist`, пакеты в `$BLD_OUT/packages`. Для сборки со своим зеркалом до компиляции задай `BLD_MIRROR_ORIGIN` с HTTPS и `BLD_MIRROR_CERT` с путём к открытому PEM-сертификату сервера. Для IP-адреса сертификат обязателен.

[Автономные проверки интерфейса и звука](tests/gui_service/README.md) · [Интерфейс сервиса](tools/API.md) · [Лицензии](../docs/CREDITS.md)
