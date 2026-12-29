# Zombie World — настройка сервера и клиентов

## 1. Как поднять сервер (Windows, ПК 32 ГБ ОЗУ)

1. Убедись, что установлена **Java 17 (64-bit)**:  
   https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64
2. Создай отдельную пустую папку под сервер (например, `C:\mc-server\zombie-world`).
3. Скопируй туда файл **`setup-server.bat`** из этого репозитория и запусти его.
   - Скрипт работает **идемпотентно** (не трогает `world/`, `ops.json`, `whitelist.json`, `banned-*.json`, а перед первой правкой существующих `server.properties` / `eula.txt` / `user_jvm_args.txt` создаёт `.bak`).
   - Автоматически проверяет Java 17, скачивает `packwiz-installer-bootstrap.jar` (`v0.0.3`), ставит Forge `1.20.1-47.4.10`, синхронизирует серверные моды (`-s server`), выставляет:
     - `user_jvm_args.txt`: `-Xms8G -Xmx10G` + флаги G1GC
     - `eula.txt`: `eula=true`
     - `server.properties`: `online-mode=false`, `server-port=25565`, `enable-command-block=false`, и (если ещё не заданы) `view-distance=8`, `simulation-distance=6`
     - `start-server.bat`: синхронизация `packwiz -s server` → копирование только **недостающих** файлов из `defaultconfigs/` в `world/serverconfig/` (без перезаписи ручных правок) → запуск `run.bat nogui`.
4. При первом запуске **`start-server.bat`** обязательно разреши доступ для **Java** в **Брандмауэре Windows** (порт `25565`).
5. В дальнейшем всегда запускай сервер через **`start-server.bat`**.

> При желании дополнительно выставь `max-players=3`, `white-list=true`, `difficulty=normal`, `allow-flight=true` (удобно для `Immersive Aircraft`). Файлы состояния мира (`world/`, `server.properties`, `whitelist.json`, `ops.json`, `logs/`, `*.bak`) **не перезаписываются** `packwiz`.
>
> Если мессенджер/браузер блокирует `.bat`, используй текстовые копии **`setup-client.txt`** / **`setup-server.txt`** — просто скачай и переименуй `.txt` → `.bat` перед запуском.

---

## 2. ВАЖНО про Lost Cities

> **НЕ включай Lost Cities вручную при создании мира!**

В базе Cursed Walking v3.3 генерация Lost Cities уже прописана в `config/lostcities/common.toml` (`dimensionsWithProfiles`). Повторное включение вручную сломает генерацию мира.

*(На Этапе 1, когда перейдём на гибрид с основной скачанной картой, измерение Lost Cities будет вынесено отдельно от `minecraft:overworld`.)*

---

## 3. Подключение игроков через `setup-client.bat` (быстрый способ)

1. Скачай и запусти **`setup-client.bat`** из этого репозитория (скрипт сам проверит Java 17, лаунчер, создаст/обновит инстанс `Zombie World` с автообновлением `packwiz` и напомнит про Tailscale; существующие миры и настройки не трогает).
2. Перезапусти лаунчер и в настройках инстанса → **Java** выстави ОЗУ (на **8 ГБ ОЗУ** клиенте — **4500–5120 МБ** / 4.5–5 ГБ, прорисовка `6–8` чанков).
3. Нажми **Играть** — при первом запуске `packwiz` сам скачает все моды и конфиги.

### Ручная настройка в ElyPrismLauncher / FreesmLauncher

1. Создай новый инстанс: **Minecraft `1.20.1` + Forge `47.4.10`**.
2. В настройках инстанса → **Java**: на **8 ГБ ОЗУ** клиенте максимум **4.5–5 ГБ** (`4608`–`5120 МБ`).
3. Положи `packwiz-installer-bootstrap.jar` в папку `.minecraft` инстанса (взять с [GitHub Releases](https://github.com/packwiz/packwiz-installer-bootstrap/releases/download/v0.0.3/packwiz-installer-bootstrap.jar)).
4. В настройках инстанса → **Custom commands** → **Pre-launch command** вставь:

```text
"$INST_JAVA" -jar packwiz-installer-bootstrap.jar https://raw.githubusercontent.com/Mikhailtops/zombie-world-modpack/main/pack.toml
```

*(Опциональная тяжёлая графика — `Distant Horizons`, `Oculus`, `Iris & Oculus Search`, `Euphoria Patches`, `Colorwheel`, `Colorwheel Patcher`, `Complementary Shaders` — помечена как `optional = true, default = false`: по умолчанию она **не ставится** на слабые ПК, при желании её можно включить в окне установщика `packwiz`.)*
