# Сборка RetroRadio

## Требования

- JDK 21 (проект собирается на Java 17 compatibility).
- Android SDK: platform 36, build-tools 36.0.0.
- Git LFS: `beta-radio.bin` хранится через LFS. После клонирования выполните `git lfs pull`.
- `ANDROID_HOME` или `local.properties` с `sdk.dir=...`.

## Debug / preview

```powershell
.\gradlew.bat :app:assemblePreviewDebug
```

APK: `app/build/outputs/apk/preview/debug/app-preview-debug.apk`.

Это тестовая сборка: package `app.retroradio.preview`, debug-подпись, ставится рядом с основной.

## Публичная сборка

В проекте есть флейвор `store`:

- package `app.retroradio`;
- label `RetroRadio`;
- minSdk 24, targetSdk 36;
- ассеты берутся из `src/preview/assets` (индекс и beta-UI), но без preview-манифеста.

Версия задаётся в `app/build.gradle` в блоке `store` (`versionCode`, `versionName`). Перед каждым релизом увеличивайте `versionCode`.

```powershell
.\gradlew.bat :app:assembleStoreDebug     # быстрая проверка
.\gradlew.bat :app:assembleStoreRelease   # APK для RuStore
.\gradlew.bat :app:bundleStoreRelease     # AAB, если нужен
```

Результаты:

- `app/build/outputs/apk/store/release/app-store-release.apk`
- `app/build/outputs/bundle/storeRelease/app-store-release.aab`

Без `keystore.properties` release-сборка будет неподписанной. Для магазина нужна подпись.

## Ключ подписи

Ключ создаётся один раз. **Сделайте резервную копию**: потеря ключа не даст выпускать обновления с тем же package.

```powershell
New-Item -ItemType Directory -Force .keys | Out-Null
keytool -genkeypair -v `
  -keystore .keys\retroradio-release.jks `
  -alias retroradio `
  -keyalg RSA -keysize 4096 -validity 10000
```

`keytool` лежит в JDK 21. Пароли надёжные, храните отдельно от репозитория.

Скопируйте `keystore.properties.example` в `keystore.properties` и заполните:

```
storeFile=.keys/retroradio-release.jks
storePassword=...
keyAlias=retroradio
keyPassword=...
```

`keystore.properties`, `.keys/`, `*.jks` уже в `.gitignore`. Не коммитьте ключ и пароли.

## Индекс и подборки

- Индекс рекомендаций: `app/src/preview/assets/beta-radio.bin`.
- Каталог игр: `app/src/preview/assets/mega-catalog.js`.
- Подборки: скачиваются с GitHub, URL задаётся в `gradle.properties` (`playlistsUrl`).
- Удалённый индекс: `betaIndexUrl` в `gradle.properties`. Пока пусто — используется встроенный индекс. После публикации индекса можно указать URL релиза.

Когда анализатор закончит новый проход, замените `beta-radio.bin` и `mega-catalog.js` в `app/src/preview/assets`, затем пересоберите `store`.

## Проверка перед релизом

1. `.\gradlew.bat :app:lintStoreRelease` — без ошибок.
2. Установить `app-store-release.apk` на чистое устройство.
3. Проверить: запуск, радио, поиск, топы, подборки, плеер, скачивание, смену языка.
4. Проверить `versionCode`/`versionName` и подпись:
   ```powershell
   & "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --print-certs app\build\outputs\apk\store\release\app-store-release.apk
   ```
5. Посчитать SHA-256 для релиза:
   ```powershell
   Get-FileHash app\build\outputs\apk\store\release\app-store-release.apk -Algorithm SHA256
   ```
