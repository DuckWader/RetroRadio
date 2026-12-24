package app.retroradio;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedDispatcher;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.util.UnstableApi;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class MainActivity extends Activity {
    private static final String UI = "file:///android_asset/index.html";
    private static final String OFFLINE_ARTWORK = "https://offline.retroradio.invalid/artwork/";
    private static final int NOTIFICATION_PERMISSION = 1302;
    private static final int DOWNLOAD_FOLDER = 1303;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService requests = Executors.newFixedThreadPool(3);
    private final VizzedCatalog catalog = new VizzedCatalog();
    private PlaylistRepository playlistRepository;
    private WebView view;
    private FrameLayout content;
    private volatile RadioService radio;
    private boolean pageReady;
    private boolean visible;
    private boolean bound;
    private boolean visualActive;
    private boolean fullscreen;
    private int previousOrientation;
    private final BetaIndexDownloader.Listener indexListener = status -> publish("index", status);

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            radio = ((RadioService.LocalBinder) binder).service();
            radio.setVisualActive(visualActive);
            observe();
            publishState();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            radio = null;
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        playlistRepository = new PlaylistRepository(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
        view = new WebView(this);
        view.setBackgroundColor(Color.rgb(25, 22, 38));
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = new FrameLayout(this);
        content.setBackgroundColor(Color.rgb(25, 22, 38));
        content.addView(view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ViewCompat.setOnApplyWindowInsetsListener(content, (target, insets) -> {
            Insets safe = fullscreen ? Insets.NONE : insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            target.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            if (fullscreen) {
                Insets cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
                publish("fullInsets", new JSONArray().put(cutout.top).put(cutout.right).put(cutout.bottom).put(cutout.left));
            }
            return WindowInsetsCompat.CONSUMED;
        });
        setContentView(content);
        WindowCompat.getInsetsController(getWindow(), content).setAppearanceLightNavigationBars(false);
        configureWebView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        bound = bindService(new Intent(this, RadioService.class).setAction(RadioService.LOCAL),
                connection, BIND_AUTO_CREATE);
        view.loadUrl(UI);
    }

    private void configureWebView() {
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        view.addJavascriptInterface(new Bridge(), "RetroAndroid");
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                return !UI.equals(request.getUrl().toString());
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("file:///android_asset/") || url.startsWith("data:")) return null;
                if (!request.isForMainFrame() && "GET".equals(request.getMethod()) && url.startsWith(OFFLINE_ARTWORK)) {
                    String id = url.substring(OFFLINE_ARTWORK.length());
                    RadioService service = radio;
                    if (service != null && id.matches("[0-9]{1,12}|local-[0-9a-f-]{36}")) {
                        byte[] image = service.offlineArtwork(id);
                        if (image != null) {
                            return new WebResourceResponse("image/jpeg", null, new ByteArrayInputStream(image));
                        }
                    }
                    return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", java.util.Map.of(),
                            new ByteArrayInputStream(new byte[0]));
                }
                if (!request.isForMainFrame() && VizzedCatalog.isVizzedUrl(url)) {
                    String path = request.getUrl().getPath();
                    if (path != null && path.startsWith("/videogames/")
                            && path.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(png|jpg|jpeg|webp|gif)$")) {
                        return null;
                    }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", java.util.Map.of(),
                        new ByteArrayInputStream(new byte[0]));
            }

            @Override public void onPageStarted(WebView webView, String url, android.graphics.Bitmap favicon) {
                if (UI.equals(url)) pageReady = false;
            }

            @Override public void onPageFinished(WebView webView, String url) {
                if (!UI.equals(url)) return;
                webView.evaluateJavascript("typeof window.retroEvent === 'function'", ready -> {
                    if (isFinishing() || isDestroyed()) return;
                    if ("true".equals(ready)) {
                        pageReady = true;
                        publishState();
                    } else {
                        new AlertDialog.Builder(MainActivity.this).setTitle("RetroRadio")
                                .setMessage(AppText.text(MainActivity.this,
                                        "Интерфейс не запустился. Обнови Android System WebView или Chrome и открой приложение снова.",
                                        "The interface could not start. Update Android System WebView or Chrome and reopen the app."))
                                .setPositiveButton(android.R.string.ok, (dialog, which) -> finish()).show();
                    }
                });
            }
        });
    }

    private void goBack() {
        if (!pageReady) {
            moveTaskToBack(true);
            return;
        }
        view.evaluateJavascript("window.retroBack()", result -> {
            if (!"true".equals(result)) moveTaskToBack(true);
        });
    }

    @SuppressLint("GestureBackNavigation") // API 33 and newer use the dispatcher registered in onCreate.
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { goBack(); }

    private final class Bridge {
        @JavascriptInterface public void send(String message) {
            if (message == null || message.length() > 800_000) return;
            main.post(() -> handleMessage(message));
        }

        @JavascriptInterface public String indexCatalog() {
            return BetaIndexStore.catalog(MainActivity.this);
        }
    }

    private void handleMessage(String message) {
        if (isDestroyed()) return;
        try {
            JSONObject data = new JSONObject(message);
            String command = data.getString("command");
            if (command.equals("playlists")) {
                playlists(data);
            } else if (command.equals("search") || command.equals("top") || command.equals("recommendations")
                    || command.equals("random") || command.equals("gamePicks")
                    || ("preview".equals(BuildConfig.FLAVOR) || "store".equals(BuildConfig.FLAVOR))
                            && command.equals("betaBatch")) {
                catalogue(command, data);
            } else if (command.equals("showKeyboard")) {
                if (view.requestFocus()) {
                    var keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class);
                    if (keyboard != null) keyboard.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            } else if (command.equals("sync")) {
                publishState();
            } else if (command.equals("downloadIndex")) {
                requestDownloadNotifications();
                BetaIndexDownloader.start(this);
                publishIndexStatus();
            } else if (command.equals("visualActive")) {
                visualActive = data.optBoolean("enabled");
                if (radio != null) radio.setVisualActive(visualActive);
            } else if (command.equals("fullscreen")) {
                setFullscreen(data.optBoolean("enabled"));
            } else if (command.equals("chooseFolder")) {
                var picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                            radio == null ? Library.defaultPickerLocation() : radio.downloadFolderLocation());
                }
                startActivityForResult(picker, DOWNLOAD_FOLDER);
            } else if (command.equals("openSource")) {
                var link = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.vizzed.com/videogamemusic/"))
                        .addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(Intent.createChooser(link, AppText.text(this, "Открыть Vizzed", "Open Vizzed")));
            } else if (command.equals("openGithub")) {
                var link = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DuckWader/RetroRadio"))
                        .addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(Intent.createChooser(link, AppText.text(this, "Открыть GitHub", "Open GitHub")));
            } else if (radio != null) {
                if (command.equals("save") || (command.equals("autoDownload") && data.optBoolean("enabled"))) {
                    requestDownloadNotifications();
                }
                radio.command(command, data);
            } else {
                publish("message", "Плеер запускается. Попробуй ещё раз.");
            }
        } catch (JSONException | IllegalStateException | android.content.ActivityNotFoundException error) {
            publish("message", "Не удалось выполнить действие");
        }
    }

    private void setFullscreen(boolean enabled) {
        if (fullscreen == enabled) return;
        fullscreen = enabled;
        int background = enabled ? Color.rgb(16, 15, 27) : Color.rgb(25, 22, 38);
        content.setBackgroundColor(background);
        view.setBackgroundColor(background);
        content.requestApplyInsets();
        if (enabled) {
            previousOrientation = getRequestedOrientation();
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            setRequestedOrientation(previousOrientation);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), content);
        if (enabled) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != DOWNLOAD_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        int readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            if ((data.getFlags() & readWrite) != readWrite) throw new SecurityException();
            getContentResolver().takePersistableUriPermission(uri, readWrite);
            if (radio != null) radio.chooseFolder(uri);
        } catch (SecurityException error) {
            publish("message", "Нет доступа к выбранной папке");
        }
    }

    private void requestDownloadNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        var preferences = getSharedPreferences("retro-radio", MODE_PRIVATE);
        if (preferences.getBoolean("askedForDownloadNotifications", false)) return;
        preferences.edit().putBoolean("askedForDownloadNotifications", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_PERMISSION) {
            if (radio != null) radio.refreshDownloadNotification();
            BetaIndexDownloader.refreshNotification(this);
        }
    }

    private void playlists(JSONObject data) {
        int token = data.optInt("token");
        String op = data.optString("op");
        requests.execute(() -> {
            JSONObject response = playlistRepository.execute(op, data);
            try {
                response.put("op", op);
                response.put("token", token);
            } catch (JSONException ignored) {}
            main.post(() -> publish("playlists", response));
        });
    }

    private void catalogue(String command, JSONObject data) {
        int token = data.optInt("token");
        int page = Math.max(1, data.optInt("page", 1));
        String platform = data.optString("platform");
        String query = data.optString("query");
        if (query.length() > 200) return;
        boolean gamePicks = command.equals("gamePicks");
        boolean beta = command.equals("betaBatch");
        boolean personalized = command.equals("recommendations") || gamePicks || beta;
        boolean discovery = personalized || command.equals("random");
        RadioService.RadioFilters filters = discovery && radio != null
                ? radio.radioFilters(data.optJSONArray("platforms"), personalized) : null;
        var signals = beta && radio != null ? radio.betaSignals() : java.util.Map.<String,Double>of();
        String seedTrack = beta && radio != null ? radio.currentTrackId() : "";
        requests.execute(() -> {
            JSONObject response = new JSONObject();
            try {
                response.put("token", token);
                VizzedCatalog.Page result;
                if (discovery) {
                    if (filters == null) throw new IllegalStateException("Radio service unavailable");
                    var recent = new java.util.HashSet<String>();
                    var games = new java.util.HashMap<String, Integer>();
                    JSONArray excluded = data.optJSONArray("shown");
                    if (excluded != null) for (int i = 0; i < Math.min(240, excluded.length()); i++) {
                        JSONArray pair = excluded.optJSONArray(i);
                        if (pair == null) continue;
                        recent.add(pair.optString(0));
                        games.merge(pair.optString(1), 1, Integer::sum);
                    }
                    BetaRadio index = null;
                    if (BetaIndexDownloader.ready(this)) {
                        try { index = BetaRadio.load(this); }
                        catch (Exception error) { Log.w("RetroRadio", "Local index unavailable", error); }
                    }
                    boolean useLocal = index != null;
                    if (useLocal && !beta && !filters.platforms().isEmpty()) {
                        boolean covered = false;
                        for (String item : filters.platforms()) {
                            if (index.platforms().contains(item)) { covered = true; break; }
                        }
                        if (!covered) useLocal = false;
                    }
                    java.util.List<VizzedCatalog.Track> rows;
                    RadioService.RadioFilters activeFilters = filters;
                    if (useLocal) {
                        if (activeFilters.platforms().isEmpty()) {
                            activeFilters = new RadioService.RadioFilters(java.util.List.copyOf(index.platforms()),
                                    activeFilters.minSeconds(), activeFilters.rejected(),
                                    activeFilters.rejectedGames(), activeFilters.taste());
                        }
                        rows = index.batch(activeFilters, RadioService.readSeeds(data.optJSONArray("seeds")),
                                signals, recent, games.keySet(), java.util.Set.of(), seedTrack);
                        if (gamePicks) {
                            var unique = new java.util.ArrayList<VizzedCatalog.Track>();
                            var seenGames = new java.util.HashSet<String>();
                            for (var row : rows) if (seenGames.add(row.gameKey())) unique.add(row);
                            rows = unique;
                        }
                        if (beta) {
                            // Platforms missing from the beta index (for example catalogues
                            // fetched by the playlist editor) play from the live catalogue.
                            var missing = new java.util.LinkedHashSet<>(activeFilters.platforms());
                            missing.removeAll(index.platforms());
                            if (rows.isEmpty() || !missing.isEmpty()) {
                                var extra = catalog.radio(missing.isEmpty() ? activeFilters.platforms() : java.util.List.copyOf(missing),
                                        activeFilters.minSeconds(), activeFilters.rejected(), activeFilters.rejectedGames(),
                                        recent, games, java.util.Set.of(), activeFilters.taste());
                                if (rows.isEmpty()) {
                                    rows = extra;
                                } else {
                                    var merged = new java.util.ArrayList<>(rows);
                                    var seen = new java.util.HashSet<String>();
                                    for (var row : merged) seen.add(row.id());
                                    for (var row : extra) if (seen.add(row.id())) merged.add(row);
                                    rows = merged;
                                }
                            }
                        }
                    } else {
                        rows = gamePicks
                                ? catalog.gamePicks(activeFilters.platforms(), activeFilters.minSeconds(), activeFilters.rejected(),
                                activeFilters.rejectedGames(), games.keySet(), activeFilters.taste())
                                : catalog.radio(activeFilters.platforms(), activeFilters.minSeconds(), activeFilters.rejected(),
                                activeFilters.rejectedGames(), recent, games, java.util.Set.of(), activeFilters.taste());
                    }
                    result = new VizzedCatalog.Page(rows, rows.isEmpty() ? page : page + 1);
                } else {
                    String gameId = data.optString("gameId");
                    String exactGame = data.optString("game");
                    boolean gamesOnly = data.optBoolean("games");
                    boolean composer = data.optBoolean("composer");
                    BetaRadio index = null;
                    if (command.equals("search") && BetaIndexDownloader.ready(this) && !composer
                            && (!gameId.matches("[0-9]+") || !exactGame.isEmpty())) {
                        try { index = BetaRadio.load(this); }
                        catch (Exception error) { Log.w("RetroRadio", "Local index unavailable", error); }
                    }
                    if (index != null) {
                        result = index.search(query, platform, exactGame, page, gamesOnly);
                    } else {
                        result = command.equals("top") ? catalog.top(platform, page)
                                : catalog.search(query, platform, gameId, exactGame, page, gamesOnly, composer);
                    }
                }
                response.put("page", page).put("result", result.json());
            } catch (Exception error) {
                Log.w("RetroRadio", "Catalogue " + command + " failed", error);
                try { response.put("error", beta ? "Не удалось прочитать базу рекомендаций." : "Vizzed недоступен. Проверь интернет и попробуй ещё раз."); }
                catch (JSONException ignored) {}
            }
            main.post(() -> publish("catalog", response));
        });
    }

    private void observe() {
        if (radio != null) radio.observe(visible ? this::scheduleState : null,
                visible ? message -> publish("message", message) : null);
    }

    private void scheduleState() {
        main.removeCallbacks(sendState);
        main.post(sendState);
    }

    private final Runnable sendState = this::publishState;

    private void publishState() {
        if (radio == null || !pageReady) return;
        try {
            JSONObject state = radio.state();
            state.put("authorName", PlaylistStore.authorName(this));
            state.put("indexReady", BetaIndexDownloader.ready(this));
            state.put("indexDownloading", BetaIndexDownloader.downloading());
            state.put("indexProgress", BetaIndexDownloader.progress());
            publish("state", state);
        } catch (JSONException error) {
            publish("message", "Не удалось прочитать состояние плеера");
        }
    }

    private void publishIndexStatus() {
        if (!pageReady) return;
        try {
            publish("index", BetaIndexDownloader.status(this));
        } catch (JSONException ignored) {}
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (pageReady && radio != null) {
                try { publish("progress", radio.progress()); }
                catch (JSONException ignored) {}
            }
            main.postDelayed(this, visualActive ? 33 : 200);
        }
    };

    private void publish(String event, Object value) {
        if (pageReady && !isDestroyed()) {
            String data = value instanceof String text ? JSONObject.quote(text) : value.toString();
            view.evaluateJavascript("window.retroEvent(" + JSONObject.quote(event) + "," + data + ")", null);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        BetaIndexDownloader.addListener(indexListener);
        observe();
        publishState();
        main.post(tick);
    }

    @Override protected void onStop() {
        visible = false;
        BetaIndexDownloader.removeListener(indexListener);
        observe();
        main.removeCallbacks(tick);
        super.onStop();
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        requests.shutdownNow();
        if (radio != null) radio.observe(null, null);
        if (bound) unbindService(connection);
        view.removeJavascriptInterface("RetroAndroid");
        view.destroy();
        super.onDestroy();
    }
}
