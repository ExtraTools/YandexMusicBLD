<p align="center">
  <a href="https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.1.2-build23"><img src="docs/brand/sound-0.2.1.webp" width="100%" alt="Яндекс Музыка BLD 0.2.1 · Качество звука"></a>
</p>

<p align="center">
  <strong>Независимый клиент Яндекс Музыки для Windows, Linux и Android на языке Blood</strong><br>
  Слушай «Мою волну», ищи альбомы и открывай музыку с устройства.
</p>

## 0.2.1 FIX2 · Плавный переход

На Android плеер продолжает готовить переходы, даже если у затихающего трека оборвалась связь. В разделе «Звук» журнала видны план перехода и время до отключения первого трека. На ПК обновлены номер сборки и история версий.

## Что исправлено в 0.2.1 FIX

На Android можно оставить экономию включённой. BLD подготовит следующий трек к началу плавного перехода. Для музыки из сети включи предзагрузку в настройках воспроизведения. Если выбрано «Только по Wi-Fi», это ограничение сохранится.

При перемотке FLAC в MP4 плеер использует таблицу кадров. Если сеть недоступна, BLD проверит, есть ли готовая копия в кэше. На ПК обновлены номер сборки и история версий.

## Что появилось в 0.2.1

В мини-плеере видно, какой формат играет сейчас. Удерживай мини-плеер на Android или нажми на метку формата на ПК, чтобы узнать частоту, число каналов и другие параметры записи. BLD читает FLAC внутри MP4 и проверяет старые копии MP3. Доступность звука без потерь зависит от трека и подписки.

На ПК появились плавные переходы, выбор аудиовыхода, микшер и журнал событий. На Android можно поднять песню в очереди скачивания. На обеих платформах в экономном режиме можно отдельно оставить анимацию, обложки и предзагрузку.

[Изменения](CHANGELOG.md) · [Инструкция для ПК](desktop/README.md) · [Инструкция для телефона](docs/ANDROID.md)

## Скачать · Сборка 23

| Платформа | Файлы | Как установить |
|---|---|---|
| Windows 10 и 11 · x64 | [Установщик](https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.2.1.2-build23/YandexMusicBLD-0.2.1.2-Windows-x64-Setup.exe) · [Переносимая версия](https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/921c8dc3b47a2e34539b7a77929cf314d42c1e25/desktop/YandexMusicBLD-0.2.1.2-Windows-x64-Portable.zip) | [Windows](desktop/README.md) |
| Linux · x86_64 | [Пакет DEB](https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.2.1.2-build23/yamusic-bld_0.2.1.2-23_amd64.deb) · [Архив tar.gz](https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/921c8dc3b47a2e34539b7a77929cf314d42c1e25/desktop/YandexMusicBLD-0.2.1.2-Linux-x86_64.tar.gz) | [Linux](desktop/packaging/linux/README.md) |
| Android 8+ · ARM64 | [APK для телефона](https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.2.1.2-build23/YandexMusicBLD-0.2.1.2-arm64-v8a.apk) | [Android](docs/ANDROID.md) |

[Страница выпуска](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.1.2-build23) · [История версий](CHANGELOG.md) · [Сборка из исходников](docs/BUILD.md)

## Живые новости

Пока BLD открыт, новости появляются сами. Можно продолжать слушать музыку. Если связь оборвётся, лента обновится при подключении. Прочитанные новости сохраняются в списке. Получение объявлений можно отключить в настройках.

## Музыка на компьютере

Перетащи папку с музыкой в окно BLD. Треки с компьютера можно слушать без интернета и входа в аккаунт. Чтобы открыть «Мою волну», лайки и плейлисты, войди через Яндекс ID.

- В поиске есть треки, исполнители, альбомы и плейлисты.
- В плеере можно открыть очередь, текст трека и эквалайзер. Для мини-плеера нажми **Ctrl + M**.
- Жидкий металл реагирует на музыку. Движение можно отключить в настройках.

[Клавиши управления и форматы](desktop/README.md#первое-прослушивание)

## Музыка на телефоне

На телефоне открой «Обновления» и нажми «Проверить обновления» или установи APK поверх предыдущей версии. Для перехода с 0.2.1 FIX доступен [патч 22 → 23](https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/921c8dc3b47a2e34539b7a77929cf314d42c1e25/patches/YandexMusicBLD-22-to-23.ympatch). Открой его через шестерёнку в «Обновлениях». Для других версий используй полный APK.

На Android 10 и новее новые треки по умолчанию сохраняются в `Music/BLD`. Плеер читает тот же файл, который можно открыть в другом приложении. [Как устроены папки](docs/ANDROID.md#куда-сохраняются-треки).

<p align="center">
  <a href="docs/screens/home.png"><img src="docs/screens/home.png" width="31%" alt="Моя волна"></a>
  <a href="docs/screens/player-0.2.1.png"><img src="docs/screens/player-0.2.1.png" width="31%" alt="Плеер"></a>
  <a href="docs/screens/signal-0.2.1.png"><img src="docs/screens/signal-0.2.1.png" width="31%" alt="Параметры звука"></a>
</p>
<p align="center">
  <sub>Тестовые данные · Главная из 0.1.1, плеер и качество из 0.2.1</sub>
</p>

### Первый запуск на Android

- **Свои треки.** Открой «Коллекция» → «На устройстве» → «Добавить музыку». Выбери песни или папку.
- **Каталог Яндекса.** В профиле нажми «Войти через Яндекс» и введи код на [ya.ru/device](https://ya.ru/device). Для каталога нужны подходящая подписка и доступ к сервису в твоём регионе.

<details>
<summary><b>Бета-версии и архив</b></summary>

В [истории версий](CHANGELOG.md) собраны все десять тестовых сборок от CBT1 до [CBT10 P1](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.1cbt10p1-build13). После CBT4 вышла сразу CBT6. В приложении без сети доступна история основных выпусков.

[Выпуск 0.2.1 FIX](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.1.1-build22) · [Выпуск 0.2.1](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.1-build21) · [Выпуск 0.2.0 FIX2](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.0.2-build20) · [Выпуск 0.2.0 FIX](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.0.1-build19) · [Выпуск 0.2.0](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.2.0-build18) · [Выпуск 0.1.3](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.3-build17) · [Выпуск 0.1.2](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.2-build15) · [Выпуск 0.1.1](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.1-build14) · [Выпуск 0.1.0](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.0-build2) · [Все выпуски](https://github.com/ExtraTools/YandexMusicBLD/releases)

</details>

<details>
<summary><b>Как сообщить об ошибке</b></summary>

На ПК открой «Настройки» → «Журнал». Сохрани TXT или подтверди отправку и скопируй номер отчёта. В [сообщении об ошибке](https://github.com/ExtraTools/YandexMusicBLD/issues/new) укажи систему, версию BLD, источник музыки и шаги для повтора. Скрой персональные данные.

На Android доступны подробные журналы.

1. Открой «Профиль» → «Настройки» → [«Журнал событий»](docs/LOGS.md). На экране видно до 100 событий. «Сохранить TXT» выгружает весь сохранившийся журнал.
2. Для [сообщения об ошибке](https://github.com/ExtraTools/YandexMusicBLD/issues/new) укажи версию Android, время сбоя по Москве и шаги для повтора. Прикладывай только нужные строки без личных данных.
3. Если [настроен сервер](server/README.md), кнопка «Отправить журнал» передаст весь журнал, включая прошлые сеансы. Проверь адрес получателя, подтверди отправку и сохрани номер отчёта. Лимит после сжатия — 100 МБ.

</details>

---

[Что проверено](docs/RESULTS.md) · [Сборка](docs/BUILD.md) · [Тесты](docs/QA.md) · [Авторы](docs/CREDITS.md) · [GPL-3.0](LICENSE)

Проект не связан с Яндексом.
