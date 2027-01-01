# Авторы и компоненты

YandexMusicBLD — независимый клиент для Android, Windows и Linux. Он основан на [YandexMusicRS](https://github.com/ExtraTools/YandexMusicRS/tree/v2.3.2-build32) и работе авторов [SpolzerMod/yamusic-rs](https://github.com/SpolzerMod/yamusic-rs). Copyright © 2026 Spolzer. Проект распространяется на условиях [GPL-3.0-only](../LICENSE). [Исходники этой версии](https://github.com/ExtraTools/YandexMusicBLD/tree/v0.1.0-build2) и [инструкция по сборке](BUILD.md) доступны публично.

В Alpha 0.1.0 от 29 декабря 2026 года правила работы приложения и описания экранов перенесены на Blood. Добавлены нативный мост, слой Android, отдельные пакет и канал обновлений. Из RS перенесены оформление, векторные значки, фон обновлений и атлас цифр. Адаптированы эффект «Моей волны» и чтение патчей YMP1. [Генератор цифрового атласа](https://github.com/ExtraTools/YandexMusicRS/blob/v2.3.2-build32/tools/update-digits.py) использует шрифт Manrope.

В 0.2.0 к общим модулям Blood добавились интерфейс ПК и адаптеры Win32 и X11. Для звука используются miniaudio и stb_vorbis, для изображений и текста — stb_image и stb_truetype. В пакетах ПК лицензии находятся в каталоге licenses.

| Компонент | Условия |
|---|---|
| [Blood](https://github.com/anomalyco/blood) | [Лицензия](../android/assets/LICENSE-Blood.txt) и [уведомления о стороннем коде](../android/assets/Blood-notices.txt) |
| Unicode | [Лицензия](../android/assets/UNICODE-LICENSE.txt) |
| [miniaudio](https://github.com/mackron/miniaudio) и stb_vorbis | [Лицензии аудиобиблиотек](../desktop/src/audio/THIRD_PARTY.audio.txt) |
| [stb](https://github.com/nothings/stb) | [Лицензия](../desktop/vendor/LICENSE) |
| Manrope | [SIL Open Font License 1.1](../android/assets/OFL.txt) |
| Java-WebSocket | [Лицензия](../android/assets/LICENSE-Java-WebSocket.txt) |
| SLF4J | [Лицензия](../android/assets/LICENSE-slf4j.txt) |

Встроенный шрифт — Manrope. В темах RS приложение может использовать доступные ресурсы установленного клиента. При входе в аккаунт через безлимитную сеть оно также может получить шрифты с music.yandex.ru. До использования проверяются формат и контрольные суммы. Удалённые шрифты в APK и архив исходников не входят.

Приложение не связано с Яндексом. Названия сервисов и права на музыку, тексты и обложки принадлежат соответствующим правообладателям. Лицензия исходного кода не распространяется на каталог сервиса.
