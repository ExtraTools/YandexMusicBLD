<p align="center">
  <img src="docs/brand/cover-0.1.2.webp" width="100%" alt="YandexMusicBLD · Alpha 0.1.2">
</p>

<p align="center">
  <strong>Независимый клиент Яндекс Музыки для Android на языке Blood</strong><br>
  Слушай «Мою волну», скачивай треки или добавляй музыку с телефона.
</p>

<p align="center">
  <a href="https://github.com/ExtraTools/YandexMusicBLD/releases/download/v0.1.2-build15/YandexMusicBLD-0.1.2-arm64-v8a.apk"><img src="docs/brand/android-0.1.2.webp" width="100%" alt="Скачать APK 0.1.2 · Android 8+ · ARM64 · 4,6 МБ"></a>
</p>

<p align="center">
  <a href="https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.2-build15">Релиз 0.1.2</a> ·
  <a href="docs/ANDROID.md">Установка</a> ·
  <a href="CHANGELOG.md">История версий</a>
</p>

**Обновление с 0.1.1, 0.1.0 и всех CBT.** Открой «Обновления» → «Проверить обновления» или скачай APK и нажми «Обновить» в системном окне Android. Сборку 15 можно установить сразу поверх прежней версии.

## Что нового в 0.1.2

**Меньше повторных загрузок.** Перемотка использует уже загруженные фрагменты. После временного сбоя приложение продолжит скачивание с места обрыва, если источник и файл остались прежними.

**Плеер и обложки.** При смене песни плеер сохраняет кнопки и шкалу времени. Для обложек разных размеров клиент повторно использует готовые изображения.

**Скачанная музыка.** Если во время прослушивания ты скачал точную копию потока, плеер продолжит с телефона. При повторе песни он снова проверит наличие файла на устройстве.

[Сравнение с 0.1.1 и условия замеров](docs/RESULTS.md) · [Все изменения](CHANGELOG.md)

<p align="center">
  <a href="docs/screens/home.png"><img src="docs/screens/home.png" width="31%" alt="Моя волна"></a>
  <a href="docs/screens/player.png"><img src="docs/screens/player.png" width="31%" alt="Плеер"></a>
  <a href="docs/screens/signal.png"><img src="docs/screens/signal.png" width="31%" alt="Параметры звука"></a>
</p>
<p align="center">
  <sub>Тестовые данные · Главная из 0.1.1, плеер и качество из 0.1.0</sub>
</p>

## Первый запуск

- **Свои треки.** Открой «Коллекция» → «На устройстве» → «Добавить музыку». Выбери песни или папку.
- **Каталог Яндекса.** В профиле нажми «Войти через Яндекс» и введи код на [ya.ru/device](https://ya.ru/device). Для каталога нужны подходящая подписка и доступ к сервису в твоём регионе.

<details>
<summary><b>Бета-версии и архив</b></summary>

В [истории версий](CHANGELOG.md) собраны все десять тестовых сборок от CBT1 до [CBT10 P1](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.1cbt10p1-build13). После CBT4 вышла сразу CBT6. В приложении без сети доступна история основных выпусков.

[Выпуск 0.1.1](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.1-build14) · [Выпуск 0.1.0](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.0-build2) · [Все выпуски](https://github.com/ExtraTools/YandexMusicBLD/releases)

</details>

<details>
<summary><b>Как сообщить об ошибке</b></summary>

1. Открой «Профиль» → «Настройки» → [«Журнал событий»](docs/LOGS.md). На экране видно до 100 событий. «Сохранить TXT» выгружает весь сохранившийся журнал.
2. Для [сообщения об ошибке](https://github.com/ExtraTools/YandexMusicBLD/issues/new) укажи версию Android, время сбоя по Москве и шаги для повтора. Прикладывай только нужные строки без личных данных.
3. Если [настроен сервер](server/README.md), кнопка «Отправить журнал» передаст весь журнал, включая прошлые сеансы. Проверь адрес получателя, подтверди отправку и сохрани номер отчёта. Лимит после сжатия — 100 МБ.

</details>

---

[Что проверено](docs/RESULTS.md) · [Сборка](docs/BUILD.md) · [Тесты](docs/QA.md) · [Авторы](docs/CREDITS.md) · [GPL-3.0](LICENSE)

Проект не связан с Яндексом.
