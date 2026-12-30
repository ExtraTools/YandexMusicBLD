# Яндекс Музыка BLD · CBT2

[Изменения и APK](https://github.com/ExtraTools/YandexMusicBLD/releases/tag/v0.1.1cbt2-build4) · [Все выпуски](https://github.com/ExtraTools/YandexMusicBLD/releases) · [Лицензия](LICENSE)

Исходный код 0.1.1cbt2 для Android 8 и новее, ARM64. Код сборки 4. Это архивная предварительная версия. Исправления в последующих выпусках можно посмотреть в [истории версий](https://github.com/ExtraTools/YandexMusicBLD/blob/main/CHANGELOG.md).

## Сборка

Понадобятся Linux x86_64, Bash, Python 3, JDK 21, [Blood 0.0.26](https://github.com/anomalyco/blood/releases), Android SDK 35, Build Tools 35.0.0 и NDK 30.0.16248370. Укажите `ANDROID_HOME` и `ANDROID_NDK_HOME`.

Для сборки с доступом к сети укажите в `RS_ROOT` путь к дереву RS с `crates/core/src/api/client.rs` или передайте параметры своего API-клиента через переменные окружения из [tools/client.py](tools/client.py). Сборка использует собственную локальную подпись. Оригинальный ключ BLD в исходники не входит.

```bash
bash build.sh phone
```

В тестах эмулятора используется имя 0.1.1. При сборке для телефона скрипт автоматически добавляет к имени версии суффикс CBT.

Для локальной проверки без доступа приложения к сети используйте `bash build.sh qa`. Этот вариант предназначен для эмулятора x86_64 и требует FFmpeg. Параметры сетевого клиента ему не нужны.
