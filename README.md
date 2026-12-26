# NissanDash

Android-приложение — приборная панель и диагностика Nissan Consult 1 через USB (OTG + USB-Serial адаптер: FTDI/CH340).

Проект показывает обороты, скорость, температуру, напряжение, передачу, расход/запас хода и suspicion-индикаторы, а также позволяет читать/сбрасывать DTC и смотреть лог обмена по USB.

> Статус: активная разработка / тестирование на автомобиле. Ветка `develop` — основная для новых изменений.

## Возможности
- Подключение к ЭБУ через USB-Serial (`com.github.mik3y:usb-serial-for-android`), 9600 8N1.
- Инициализация Consult 1 (`FF FF EF`) и опрос регистров по схеме **запрос → эхо → поток кадров → остановка**.
- Демо-режим (ХХ / Газ / Езда) для проверки UI без автомобиля.
- Экран DTC: чтение/сброс кодов, справочник описаний.
- Экран LOG: лог обмена USB, копирование и отправка.
- Настройки: бак, остаток топлива, пробег (ODO), размер шин, передаточные числа КПП и главной пары.
- Сохранение состояния в `SharedPreferences`.
- Обновление UI синхронизировано с кадрами экрана (`withFrameNanos`) для плавности.

## Технологии
- Kotlin, Jetpack Compose, Material 3
- Coroutines + `StateFlow`
- Gradle Kotlin DSL, version catalog (`gradle/libs.versions.toml`)
- minSdk 24, targetSdk/compileSdk 36

## Структура
```
app/src/main/java/com/example/nissandash/
  MainActivity.kt      # UI дашборда, состояние, демо-режим
  ConsultManager.kt    # USB, протокол Consult 1, опрос регистров, DTC
  LogManager.kt        # лог в памяти + Logcat
  ui/theme/            # тема, цвета, типографика
app/src/main/res/xml/device_filter.xml  # фильтр USB-устройств (VID FTDI/CH340)
```

## Важное про протокол
Nissan Consult 1 (DDL1) — обмен по принципу «запрос → подтверждение → поток кадров → остановка»:
- инициализация: `FF FF EF` → `10` (на A32: `00 00 10`);
- команда `5A <reg>` возвращает только инвертированное эхо `A5 <reg>`;
- байт `F0` запускает поток кадров `FF <count> <v1..vN>` (до 20 регистров в одном запросе);
- байт `30` останавливает поток (подтверждение `CF`/`FE`), перед каждой новой командой поток останавливают и буфер очищают.

Приложение запрашивает все нужные регистры одним запросом и берёт первый валидный кадр, поэтому частота реальных измерений ограничена скоростью ответа ЭБУ/адаптера, а UI отрисовывается отдельно (до 60 fps) и плавно интерполирует последние известные значения.

Пример лога при успешном подключении:
```
USB drivers found: 1
Device: /dev/bus/usb/001/002 VID:1027 PID:24577
Port opened (9600 8N1)
-> INIT FF FF EF (attempt 1)
<- INIT (1b): 10
ECU init OK
Polling started
-> LIVE 5A 00 5A 01 5A 0B 5A 08 5A 0C F0
<- FRAME FF 05 00 73 00 3A B2 (echo A5 00 A5 01 A5 0B A5 08 A5 0C)
Live: rpm=1437 speed=0 coolant=8 batt=14.2 cycle=...ms
-> DTC D1 F0
<- DTC (2b): FF 02 55 00
```

## Сборка и установка
Нужен Android Studio (или JDK + Android SDK Platform 36).

```powershell
# Windows
$env:JAVA_HOME = "D:\AndroidStudio\jbr"
.\gradlew.bat :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

Установка по Wi-Fi ADB:
```powershell
adb connect <phone-ip>:<port>
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am force-stop com.example.nissandash
adb shell am start -n com.example.nissandash/.MainActivity
```

## Ветки
- `master` — архивная/стабильная ветка (старые версии, не трогается в рамках текущей работы).
- `master-0.0.1` — экспериментальный рефакторинг от 19.12.2026 (архив).
- `develop` — основная ветка активной разработки (этот репозиторий).

## Как прислать лог для диагностики
1. Подключить USB-адаптер к телефону и ЭБУ.
2. В приложении нажать `USB`, дождаться `USB OK`.
3. Открыть `LOG` → `Поделиться` / `Копировать`.
4. Прислать текст лога вместе с тем, что показывает экран.

## Заметки
- `local.properties`, ключи подписи и сгенерированные файлы в `.gitignore` не коммитятся.
- Версия в `app/build.gradle.kts` обновляется при каждом тестовом релизе.
