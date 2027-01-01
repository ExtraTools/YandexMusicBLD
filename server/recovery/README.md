# Резервная копия BLD на Ubuntu

**До сброса VPS сохраните архив на другой машине и там проверьте извлечение.** Уточните у хостера, останется ли прежний публичный IPv4. Старые клиенты проверяют IP и точный сертификат. При смене адреса или сертификата для них потребуется новая сборка с новой привязкой.

Утилита работает локально на Linux, без сети. Службы и исходные файлы она не меняет. Команда `extract` создаёт только новый каталог для проверки. Перенос в рабочие каталоги выполняет администратор отдельно.

## 1. Сохранить на VPS

Нужны Python 3.10+, GnuPG 2.2+ с агентом и OpenSSL. Если их нет, установите пакеты Ubuntu `python3 gnupg openssl`. Загрузите проверенный `bld_recovery.py` на VPS. В обычном интерактивном терминале администратора из каталога с этим файлом выполните

```bash
sudo /usr/bin/python3 -I bld_recovery.py backup /root/BLD.tar.gpg
```

Дважды введите длинную уникальную парольную фразу, например шесть случайных слов. Минимум 16 байт UTF-8. Ввод скрыт. Не передавайте пароль в командной строке, переменных окружения, сообщениях или журналах. Сохраните его отдельно в менеджере паролей. При утрате фразы расшифровать копию будет невозможно.

- Выберите новое имя в своём защищённом каталоге. Учитывайте размер всех снимков, отчётов и запас для временных файлов. Одинаковые пакеты, связанные жёсткими ссылками, занимают место один раз.
- На время копирования отложите публикации и переустановку. При перечислении данных берётся краткая разделяемая блокировка. В этот момент приёмник может временно отклонить запрос. Новые отчёты после перечисления попадут в следующую копию. При занятом хранилище или изменении файла повторите операцию.
- Архив появляется после обратного чтения и проверки. Сверьте число отчётов, снимков и файлов релизов. При неожиданно пустом разделе **отложите сброс** и выясните причину.

Для обычного SSH-пользователя с sudo подготовьте доступную этому пользователю копию зашифрованного файла. Команды выполняются в его сеансе на VPS. Каталог должен быть новым.

```bash
mkdir -m 700 "$HOME/bld-export" &&
sudo install -m 600 -o "$(id -u)" /root/BLD.tar.gpg "$HOME/bld-export/BLD.tar.gpg" &&
sha256sum "$HOME/bld-export/BLD.tar.gpg"
```

## 2. Проверить вне VPS

На доверенной машине Linux или в домашнем каталоге WSL2 подготовьте те же пакеты и проверенный скрипт. Скопируйте архив по SFTP или SCP. В примере замените `admin@VPS` своим SSH-адресом. Включать вход по SSH для root не требуется.

```bash
mkdir -m 700 "$HOME/bld-check" &&
cp bld_recovery.py "$HOME/bld-check/" &&
cd "$HOME/bld-check" &&
scp admin@VPS:bld-export/BLD.tar.gpg . &&
chmod 600 BLD.tar.gpg &&
sha256sum BLD.tar.gpg
```

Сравните SHA-256 с результатом на VPS. Затем выполните

```bash
/usr/bin/python3 -I bld_recovery.py verify BLD.tar.gpg &&
/usr/bin/python3 -I bld_recovery.py extract BLD.tar.gpg trial &&
openssl x509 -in trial/etc/bld-diagnostics/server.crt -noout -enddate -checkend 0
```

`verify` полностью проверяет архив без сохранения открытых данных. `extract` повторяет проверку и создаёт `trial` с правами 0700, файлами 0600 и относительной ссылкой `current` при наличии обновлений. Проверяются совпадение ключа и сертификата, IP в сертификате, код привязки при наличии, структура снимков, размеры и SHA-256 пакетов, манифест всех файлов. Утилита позволяет спасти и истёкший сертификат. Срок проверяется последней командой отдельно.

Если проверки прошли, сохраните зашифрованный архив, скрипт и проверенные установщики вне VPS. Внутри `trial` лежат **открытый для чтения закрытый ключ и диагностические журналы**. Используйте защищённый диск. Удалите проверочную распаковку после сверки. При аварийном выключении также проверьте наличие временных `.bld-extract-*` в том же каталоге. Не помещайте архив или распаковку в Git, общий чат или каталог веб-сервера.

## 3. Вручную вернуть BLD на чистую Ubuntu 26.04

Только для новой машины с systemd и прежним публичным IPv4. Не выполняйте эти шаги поверх действующего сервера. До завершения проверки держите внешний TCP 8443 закрытым, сохранив доступ для администрирования. В защищённом каталоге `/root` подготовьте архив, скрипт, проверенный [BLD-VPS.pyz](../README.md) и [bld_updates.py](../updates/README.md) из доверенного релиза. Запускайте следующие блоки по порядку в одной оболочке root (`sudo -i`). Остановитесь при любой ошибке.

Сначала извлеките архив и верните прежнюю привязку. Первый запуск установщика без этих файлов создаст другую пару.

```bash
set -eu
cd /root
umask 077
/usr/bin/python3 -I bld_recovery.py extract BLD.tar.gpg restored
s=/root/restored
keys="$s/etc/bld-diagnostics"
dest=/etc/bld-diagnostics
test ! -e "$dest"
test ! -L "$dest"
openssl x509 -in "$keys/server.crt" -noout -checkend 0
install -d -m 700 "$dest"
install -m 600 "$keys/server.key" "$keys/receiver-ip" "$dest/"
install -m 644 "$keys/server.crt" "$dest/"
if test -f "$keys/pair.txt"; then
    install -m 600 "$keys/pair.txt" "$dest/"
fi
/usr/bin/python3 -I BLD-VPS.pyz "$(cat "$dest/receiver-ip")" >/dev/null
cmp "$keys/server.crt" "$dest/server.crt"
```

Штатный установщик создаст служебного пользователя и заново установит конфигурацию Nginx и systemd. Для данных диагностики используйте нового владельца и сохраните время файлов. Штатная очистка удаляет отчёты старше семи дней. Если возвращать журналы в рабочую систему не требуется, пропустите этот блок.

```bash
if test -d "$s/var/lib/bld-diagnostics"; then
    systemctl stop bld-diagnostics-clean.timer bld-diagnostics-clean.service bld-diagnostics.service
    reports=/var/lib/bld-diagnostics
    test -z "$(find "$reports" -mindepth 1 -print -quit)"
    find "$s/var/lib/bld-diagnostics" -maxdepth 1 -type f -name '*.txt.gz' \
        -exec install -p -m 600 -o bld-diagnostics -g bld-diagnostics -t "$reports" -- {} +
    systemctl start bld-diagnostics.service bld-diagnostics-clean.timer
fi
```

Для обновлений сначала восстановите снимки и ссылку, затем подключите выдачу. Копирование сохраняет жёсткие ссылки. Публичные файлы читает Nginx, а `state.json` остаётся у root.

```bash
updates=/var/lib/bld-updates
if test -d "$s$updates"; then
    test ! -e "$updates"
    test ! -L "$updates"
    cp -aT -- "$s$updates" "$updates"
    find "$updates" -type d -exec chmod 755 {} +
    find "$updates" -type f ! -name state.json -exec chmod 644 {} +
    /usr/bin/python3 -I bld_updates.py install
    /usr/local/sbin/bld-updates verify
fi
nginx -t
systemctl is-active --quiet nginx
systemctl is-active --quiet bld-diagnostics.service
systemctl is-active --quiet bld-diagnostics-clean.timer
```

Если до переноса работал BLD Live, выполните `/usr/local/sbin/bld-updates enable-live` и `/usr/local/sbin/bld-updates live-status`. Локальные объявления хранятся в снимках. Служба сама создаст каталог DynamicUser и заново заполнит публичный кэш. После проверки откройте входящий TCP 8443, проверьте доступ из клиента и уберите открытые копии из рабочего каталога. Сохраните зашифрованный резерв отдельно.

## Границы и проверка самой утилиты

- Копируются известные пути BLD в `/etc/bld-diagnostics`, `/opt/bld-diagnostics`, `/etc/nginx/conf.d`, `/etc/bld-updates.d`, `/etc/systemd/system`, команда `/usr/local/sbin/bld-updates`, отчёты `/var/lib/bld-diagnostics/*.txt.gz`, снимки `/var/lib/bld-updates`, при наличии `/var/lib/bld-live/feed.json`. Для каталогов состояния допустима ссылка systemd только на одноимённый каталог в `/var/lib/private`.
- Профили пользователей, чужие сайты, MCP, туннели, токены этих служб, SSH и общесистемные настройки в перечень не входят. Не размещайте посторонние секреты внутри файлов BLD. Скрипт не выполняет код из архива и не применяет сохранённые UID и GID.
- Формат — GNU tar в GnuPG symmetric AES-256 с проверкой целостности MDC. Манифест SHA-256 зашифрован вместе с содержимым. Лимиты комплекта — 64 ГиБ и 100 000 записей. Архив рассчитан на доверенные собственные резервные копии.
- Из исходников запустите `/usr/bin/python3 -I -B server/recovery/test_recovery.py` обычным пользователем. Тесты создают временную структуру с синтетическим TLS, сверяют распаковку, отказ при порче или подмене ссылок, ввод пароля через терминал и откат штатного хранилища обновлений. Сеть и работающие сервисы не используются.
