# RetroRadio

Android-плеер и интернет-радио для саундтреков из ретро-игр. Интерфейс — WebView, плеер и загрузки — нативный Android-сервис.

**Статус:** бета. Для тестов собирается preview-вариант `app.retroradio.preview`, для магазина — `store` с package `app.retroradio`.

## Возможности

- Радио из саундтреков: очередь, лайки, дизлайки, пропуски, история.
- 40+ платформ: NES, SNES, Mega Drive, PlayStation, Game Boy, Amiga, C64 и другие.
- Поиск по трекам, играм и композиторам.
- Топы треков по платформам.
- Плейлисты сообщества с авторами и лайками; личные плейлисты хранятся на устройстве.
- Полноэкранный плеер, очередь, повтор, перемешивание, таймер сна.
- Визуализации: спектр, осциллограф, «звуковой цветок» и другие эффекты.
- Скачивание треков в папку `Music/RetroRadio`.
- Рекомендации на основе звуковой похожести и реакций (beta).
- Русский и английский интерфейс.

## Сборка

Требования:

- JDK 21;
- Android SDK с build-tools 36.0.0 и platform 36;
- переменная `ANDROID_HOME` или `local.properties` с `sdk.dir`.

Debug-сборка preview:

```powershell
.\gradlew.bat :app:assemblePreviewDebug
```

APK: `app/build/outputs/apk/preview/debug/app-preview-debug.apk`.

Release-сборка, подпись и подготовка к RuStore описаны в [docs/BUILD.md](docs/BUILD.md).

## Структура

```
app/                    Android-приложение
  src/main/             общий код и ресурсы
  src/preview/          preview-флейвор и бета-UI
tools/track-analyzer/   анализ треков и сборка индекса рекомендаций
tools/playlist-editor/  настольный редактор подборок
server/playlists-api/   PHP 8 + MySQL API плейлистов сообщества и модерация
store/                  описания, скриншоты и материалы для магазинов
docs/                   сборка и релизы
```

## Индекс и плейлисты

Индекс рекомендаций (`beta-radio.bin`) и каталог платформ собираются анализатором и публикуются в GitHub Releases отдельного репозитория `DuckWader/retroradio-index` (тег `index`). Приложение скачивает их при запуске и кеширует, поэтому APK остаётся небольшим. URL задаются в `gradle.properties` (`betaIndexUrl`).

Плейлисты сообщества хранятся на собственном хостинге (PHP 8 + MySQL, исходники в `server/playlists-api`): публичные плейлисты, лайки и жалобы обрабатывает API, личные плейлисты остаются на устройстве. Адрес API задаётся в `gradle.properties` (`communityApiUrl`), по умолчанию — `https://retroradio.ifree.page/api/index.php`. Модерация доступна в `admin.php`. Пароль администратора и параметры БД задаются в `config.php` на хостинге (шаблон — `server/playlists-api/config.example.php`, реальный `config.php` в репозиторий не попадает). Схема БД — `server/playlists-api/schema.sql`.

Инструменты:

- `tools/track-analyzer` — анализ аудио, сборка `beta-radio.bin` и публикация индекса (см. `tools/track-analyzer/PUBLISHING.txt`);
- `tools/playlist-editor` — редактор подборок и экспорт `playlists.json`.

## Данные и права

Приложение воспроизводит и скачивает музыку из каталога [Vizzed](https://www.vizzed.com). Права на композиции принадлежат их авторам и правообладателям. Проект не связан с Vizzed, Sega, Nintendo, Sony и другими упомянутыми компаниями. Названия платформ и игр используются только для описания совместимости и каталога.

Перед публикацией в магазинах приложений убедитесь, что у вас есть права на распространение контента. Подробнее — в [docs/RELEASE.md](docs/RELEASE.md).

## Обратная связь

GitHub: https://github.com/DuckWader/RetroRadio

---

# RetroRadio (English)

Android player and internet radio for retro game soundtracks. The UI is a WebView; playback and downloads run in a native Android service.

**Status:** beta. The preview build `app.retroradio.preview` is for testing; the `store` build uses the production package `app.retroradio`.

## Features

- Soundtrack radio with queue, likes, dislikes, skips and history.
- 40+ platforms: NES, SNES, Mega Drive, PlayStation, Game Boy, Amiga, C64 and more.
- Search by track, game and composer.
- Platform track charts.
- Community playlists with authors and likes; private playlists stay on the device.
- Full-screen player with queue, repeat, shuffle and sleep timer.
- Visualizers: spectrum, oscilloscope, sound flower and more.
- Track downloads to `Music/RetroRadio`.
- Sound-similarity and reaction-based recommendations (beta).
- Russian and English UI.

## Build

Requirements: JDK 21, Android SDK 36, and `ANDROID_HOME` or `local.properties`.

```powershell
.\gradlew.bat :app:assemblePreviewDebug
```

See [docs/BUILD.md](docs/BUILD.md) for release signing and RuStore preparation.

## Content rights

The app streams and downloads music from the [Vizzed](https://www.vizzed.com) catalog. Music rights belong to their respective authors and rights holders. This project is not affiliated with Vizzed, Sega, Nintendo, Sony or any other company mentioned. Platform and game names are used only to describe compatibility and the catalog.

Make sure you have the rights to distribute the content before publishing the app in any store. See [docs/RELEASE.md](docs/RELEASE.md).
