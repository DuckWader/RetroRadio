# Сборка RetroRadio

## Требования

- JDK 21 (проект собирается на Java 17 compatibility).
- Android SDK: platform 36, build-tools 36.0.0.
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

- Индекс рекомендаций собирается `tools/track-analyzer/build-preview-index.py` и публикуется в GitHub Releases репозитория `DuckWader/retroradio-index` (тег `index`).
- Каталог игр: `app/src/preview/assets/mega-catalog.js` (лежит в APK, ~240 КБ).
- Плейлисты сообщества загружаются с API на хостинге при открытии главной; личные плейлисты хранятся на устройстве. Исходники API — `server/playlists-api` (PHP 8 + MySQL), адрес задаётся в `gradle.properties` (`communityApiUrl`).
- Индекс рекомендаций скачивается с GitHub по кнопке (с прогрессом в шторке и на главной); URL задаётся в `gradle.properties` (`betaIndexUrl`).
- `beta-radio.bin` в APK не входит: приложение скачивает его (~38 МБ, формат v2), проверяет размер и SHA-256 и кеширует. Для полностью офлайн-сборки файл можно положить в `app/src/preview/assets`.
- После публикации нового индекса увеличьте `version` в `publish-index.py`; приложение обновит кеш по `betaIndexUrl`.

Когда анализатор закончит новый проход, соберите индекс и `mega-catalog.js`, опубликуйте индекс и замените `mega-catalog.js` в `app/src/preview/assets`, затем пересоберите `store`.

## Проверка перед релизом

1. `.\gradlew.bat :app:lintStoreRelease` — без ошибок.
2. Установить `app-store-release.apk` на чистое устройство.
3. Проверить: запуск, радио, поиск, топы, плейлисты сообщества и личные плейлисты, плеер, скачивание, смену языка.
4. Проверить `versionCode`/`versionName` и подпись:
   ```powershell
   & "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --print-certs app\build\outputs\apk\store\release\app-store-release.apk
   ```
5. Посчитать SHA-256 для релиза:
   ```powershell
   Get-FileHash app\build\outputs\apk\store\release\app-store-release.apk -Algorithm SHA256
   ```
