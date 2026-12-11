# Store tooling

Вспомогательные скрипты для материалов магазина.

## Скриншоты

`capture-screenshots.js` подключается к запущенному debug-приложению на телефоне через Chrome DevTools Protocol и снимает экраны в `store/screenshots/phone/`.

Требования:

- Android-телефон с установленной preview/debug-сборкой;
- включённая отладка WebView (в debug-сборке включена);
- `adb` из Android SDK;
- Node.js и Playwright.

Шаги:

```powershell
# 1. Запустить приложение и узнать pid
adb shell am start -n app.retroradio.preview/app.retroradio.MainActivity
adb shell pidof app.retroradio.preview

# 2. Пробросить devtools-порт
adb forward tcp:9229 localabstract:webview_devtools_remote_<PID>

# 3. Снять скриншоты (из корня проекта)
$env:CDP_URL = "http://127.0.0.1:9229"
node tools/store/capture-screenshots.js
```

Переменные:

- `CDP_URL` — по умолчанию `http://127.0.0.1:9229`.
- `OUT_DIR` — по умолчанию `store/screenshots/phone`.
- `ADB` — путь к `adb`, нужен только для закрытия клавиатуры при поиске.

Скрипт снимает: главную с подборками, список треков, плеер, платформы, поиск, топы, настройки. Новогоднее оформление отключается, чтобы скриншоты были актуальны круглый год.

После изменения интерфейса плеера скриншоты нужно переснять и обновить `store/README.md`.
