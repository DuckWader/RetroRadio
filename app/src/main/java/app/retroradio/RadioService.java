package app.retroradio;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingSimpleBasePlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.session.CacheBitmapLoader;
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

@UnstableApi
public final class RadioService extends MediaSessionService {
    static final String LOCAL = "app.retroradio.LOCAL";
    private static final String TRACK = "track";
    private static final int RADIO_LOOKAHEAD = 48;
    private static final int HISTORY_SIZE = 5;
    private static final SessionCommand LIKE = new SessionCommand("app.retroradio.LIKE", Bundle.EMPTY);
    private static final SessionCommand DISLIKE = new SessionCommand("app.retroradio.DISLIKE", Bundle.EMPTY);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService radioWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService downloadWorker = Executors.newSingleThreadExecutor();
    private final ListeningExecutorService artworkWorker = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
    private final Set<String> pendingDownloads = new HashSet<>();
    private final Set<String> autoAttempted = new HashSet<>();
    private final Set<MediaItem> visitedItems = Collections.newSetFromMap(new IdentityHashMap<>());
    private final LinkedHashSet<String> radioRecentIds = new LinkedHashSet<>();
    private final LinkedHashSet<String> radioRecentGames = new LinkedHashSet<>();
    private String radioSkipTrack;
    private final VizzedCatalog catalog = new VizzedCatalog();
    private final RadioCache eviction = new RadioCache();
    private final PcmMeter meter = new PcmMeter();
    private final LocalBinder binder = new LocalBinder();
    private SimpleCache cache;
    private CacheDataSource.Factory downloadSource;
    private DefaultMediaSourceFactory radioSources;
    private DefaultMediaSourceFactory directSources;
    private ExoPlayer player;
    private MediaSession session;
    private Library library;
    private BetaListening betaListening;
    private FactAnnouncer facts;
    private BetaPreloader betaPreloader;
    private ForwardingSimpleBasePlayer previewSessionPlayer;
    private Runnable syncSession = () -> {};
    private DownloadNotifications downloads;
    private List<String> stations = List.of();
    private boolean radio;
    private enum FeedSource { STATION, RANDOM, RECOMMENDATIONS, BETA, GAMES, TRACK }
    private List<Integer> betaSeeds = List.of();
    private List<Integer> recommendationSeeds = List.of();
    private boolean startingRecommendation;
    private String trackRadioSeed = "";
    private String trackRadioPlatform = "";
    private String trackRadioGame = "";
    private String trackRadioGameId = "";
    private boolean loadingBetaPreview, applyingBeta;
    private MediaItem betaLookahead;
    private FeedSource source = FeedSource.STATION;
    private List<VizzedCatalog.Track> gameQueue = List.of();
    private int nextGame;
    private String loadingGame = "";
    private String recommendationFeedId = "";
    private final LinkedHashSet<String> recommendationSeen = new LinkedHashSet<>();
    private final LinkedHashSet<String> betaShownGames = new LinkedHashSet<>();
    private final List<VizzedCatalog.Track> recommendationAdditions = new ArrayList<>();
    private int recommendationBatch;
    private boolean startingStation;
    private boolean shuffle;
    private boolean loadingRadio;
    private long radioRetryAt;
    private final Runnable retryEndedRadio = this::retryRadioIfWaiting;
    private List<CommandButton> reactionButtons = List.of();
    private boolean destroyed;
    private int generation;
    private int folderGeneration;
    private boolean folderScanning;
    private boolean visualActive;
    private int consecutiveErrors;
    private SleepTimer sleepTimer;
    private Runnable observer;
    private Consumer<String> messages;

    final class LocalBinder extends Binder {
        RadioService service() { return RadioService.this; }
    }

    @Override public void onCreate() {
        super.onCreate();
        library = new Library(this);
        downloads = new DownloadNotifications(this);
        cache = new SimpleCache(new File(getCacheDir(), "radio-audio"), eviction,
                new StandaloneDatabaseProvider(this));
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(VizzedCatalog.USER_AGENT).setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
                .setContentTypePredicate(type -> type == null || !type.toLowerCase(java.util.Locale.ROOT).contains("text/html"));
        DefaultDataSource.Factory upstream = new DefaultDataSource.Factory(this, http);
        CacheDataSource.Factory cachedSource = new CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        downloadSource = new CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
                .setCacheWriteDataSinkFactory(null).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        radioSources = new DefaultMediaSourceFactory(cachedSource);
        directSources = new DefaultMediaSourceFactory(upstream);
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput,
                                                         boolean enableAudioTrackPlaybackParams) {
                return new DefaultAudioSink.Builder(context).setAudioProcessors(new AudioProcessor[]{meter}).build();
            }
        };
        player = new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(directSources).build();
        sleepTimer = new SleepTimer(this, main, player, library.sleepResetOnMotion(), () -> {
            if (facts != null) facts.cancel(false);
            message("Таймер сна остановил воспроизведение");
            changed();
        }, this::changed);
        player.setAudioAttributes(AudioAttributes.DEFAULT, true);
        player.setHandleAudioBecomingNoisy(true);
        player.setWakeMode(C.WAKE_MODE_LOCAL);
        if ("preview".equals(BuildConfig.FLAVOR) || "store".equals(BuildConfig.FLAVOR)) {
            betaListening = new BetaListening(this, player);
            betaPreloader = new BetaPreloader(cachedSource, main, this::changed);
            player.addListener(betaListening);
            facts = new FactAnnouncer(this, player, main, () -> { syncSession.run(); changed(); });
            player.addListener(facts);
            facts.configure(library.factsEnabled(),AppText.language(this));
        }
        player.setPreloadConfiguration(new ExoPlayer.PreloadConfiguration(5_000_000));
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                if (item == betaLookahead) betaLookahead = null;
                VizzedCatalog.Track track = current();
                if (item != null) visitedItems.add(item);
                if (radioSkipTrack != null && (item == null || !radioSkipTrack.equals(item.mediaId))) {
                    radioSkipTrack = null;
                }
                eviction.playingKey = track == null ? "" : track.audio();
                boolean newBetaPreview = source == FeedSource.BETA && item != null && !applyingBeta && !startingStation;
                if (newBetaPreview) {
                    generation++;
                    loadingRadio = false;
                }
                if (radio) {
                    if (track != null) {
                        remember(radioRecentIds, track.id(), 120);
                        remember(radioRecentGames, track.gameKey(), 30);
                    }
                    int version = generation;
                    main.post(() -> {
                        if (!radio || destroyed || generation != version) return;
                        int before = player.getCurrentMediaItemIndex();
                        if (newBetaPreview) {
                            // A return to history must not turn previously played songs into a fixed queue.
                            for (int i = player.getMediaItemCount() - 1; i > before; i--) {
                                if (visitedItems.contains(player.getMediaItemAt(i))) player.removeMediaItem(i);
                            }
                        }
                        int retained = 0;
                        for (int i = before - 1; i >= 0; i--) {
                            if (visitedItems.contains(player.getMediaItemAt(i)) && ++retained == HISTORY_SIZE) {
                                if (i > 0) player.removeMediaItems(0, i);
                                break;
                            }
                        }
                        if (newBetaPreview) refreshBeta();
                    });
                }
                if (radio && source != FeedSource.BETA
                        && player.getMediaItemCount() - player.getCurrentMediaItemIndex() < 5) requestRadio(false);
            }

            @Override public void onEvents(Player source, Player.Events events) {
                if (events.size() == 1 && events.contains(Player.EVENT_VOLUME_CHANGED)) return;
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    Set<MediaItem> items = Collections.newSetFromMap(new IdentityHashMap<>());
                    for (int i = 0; i < source.getMediaItemCount(); i++) items.add(source.getMediaItemAt(i));
                    visitedItems.retainAll(items);
                }
                if (source.isPlaying()) consecutiveErrors = 0;
                if (betaPreloader != null) betaPreloader.prepare(nextBetaItem());
                if (radio && source.getPlayWhenReady() && source.getPlaybackState() == Player.STATE_ENDED) requestRadio(false);
                maybeAutoDownload();
                changed();
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (facts != null) facts.cancel(true);
                Log.w("RetroRadio", "Playback failed: " + error.getErrorCodeName(), error);
                VizzedCatalog.Track track = current();
                if (track != null && player.getCurrentMediaItem().localConfiguration != null
                        && "content".equals(player.getCurrentMediaItem().localConfiguration.uri.getScheme())
                        && error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
                    try {
                        library.forget(track.id(), player.getCurrentMediaItem().localConfiguration.uri);
                        player.replaceMediaItem(player.getCurrentMediaItemIndex(), item(track));
                        player.prepare();
                        return;
                    } catch (JSONException ignored) {
                        // Fall back to the normal error state.
                    }
                }
                if (radio && (player.hasNextMediaItem() || source == FeedSource.BETA) && ++consecutiveErrors <= 4) {
                    if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem();
                        player.prepare();
                    } else if (track != null) skipDislikedTrack(track.id());
                } else {
                    player.pause();
                    String detail = switch (error.errorCode) {
                        case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Vizzed не ответил вовремя.";
                        case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Нет соединения с аудиосервером Vizzed.";
                        case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                             PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> "Vizzed не отдал аудиофайл.";
                        default -> "Ошибка плеера (" + error.errorCode + ").";
                    };
                    message("Не удалось воспроизвести трек. " + detail);
                }
            }
        });
        PendingIntent activity = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (facts != null) previewSessionPlayer = new ForwardingSimpleBasePlayer(player) {
            { syncSession = this::invalidateState; }
            @Override protected State getState() {
                State state = super.getState();
                if (facts.active()) state = state.buildUpon().setPlayWhenReady(true,
                        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build();
                if (source != FeedSource.BETA) return state;
                return state.buildUpon().setAvailableCommands(state.availableCommands.buildUpon()
                        .add(COMMAND_SEEK_TO_NEXT).add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build()).build();
            }

            @Override protected ListenableFuture<?> handleSeek(int index, long positionMs, int command) {
                facts.cancel(true);
                if (source == FeedSource.BETA && (command == COMMAND_SEEK_TO_NEXT || command == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) {
                    nextTrack();
                    return Futures.immediateVoidFuture();
                }
                return super.handleSeek(index, positionMs, command);
            }

            @Override protected ListenableFuture<?> handleSetPlayWhenReady(boolean play) {
                facts.cancel(false);
                return super.handleSetPlayWhenReady(play);
            }

            @Override protected ListenableFuture<?> handleStop() {
                facts.cancel(false);
                return super.handleStop();
            }
        };
        Player sessionPlayer = previewSessionPlayer == null ? player : previewSessionPlayer;
        session = new MediaSession.Builder(this, sessionPlayer).setSessionActivity(activity)
                .setBitmapLoader(new CacheBitmapLoader(new NotificationArtwork(library, artworkWorker)))
                .setCallback(new MediaSession.Callback() {
                    @Override public MediaSession.ConnectionResult onConnect(MediaSession mediaSession,
                                                                            MediaSession.ControllerInfo controller) {
                        if (!controller.isTrusted() && !getPackageName().equals(controller.getPackageName())) {
                            return MediaSession.ConnectionResult.reject();
                        }
                        Player.Commands commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                                .buildUpon().remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build();
                        return new MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession)
                                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                                        .buildUpon().add(LIKE).add(DISLIKE).build())
                                .setAvailablePlayerCommands(commands).build();
                    }

                    @Override public ListenableFuture<SessionResult> onCustomCommand(MediaSession mediaSession,
                            MediaSession.ControllerInfo controller, SessionCommand command, Bundle args) {
                        if (!LIKE.equals(command) && !DISLIKE.equals(command)) {
                            return Futures.immediateFuture(new SessionResult(SessionError.ERROR_NOT_SUPPORTED));
                        }
                        VizzedCatalog.Track track = current();
                        if (track == null) return Futures.immediateFuture(new SessionResult(SessionError.ERROR_INVALID_STATE));
                        try {
                            react(track, LIKE.equals(command));
                            changed();
                            return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
                        } catch (JSONException error) {
                            return Futures.immediateFuture(new SessionResult(SessionError.ERROR_IO));
                        }
                    }
                }).build();
        // The in-app player binds through LOCAL, so Media3 does not register this session through onGetSession.
        addSession(session);
        refreshFolder();
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controller) { return session; }

    @Override public IBinder onBind(Intent intent) {
        return LOCAL.equals(intent.getAction()) ? binder : super.onBind(intent);
    }

    void observe(Runnable observer, Consumer<String> messages) {
        this.observer = observer;
        if (observer != null && facts != null) facts.configure(library.factsEnabled(),AppText.language(this));
        this.messages = messages;
        meter.enabled = observer != null && visualActive;
    }

    void refreshDownloadNotification() { downloads.refresh(); }
    byte[] offlineArtwork(String id) { return library.artwork(id); }
    Uri downloadFolderLocation() { return library.directory().pickerLocation(); }

    void setVisualActive(boolean active) {
        visualActive = active;
        meter.enabled = observer != null && active;
    }

    JSONObject state() throws JSONException {
        JSONArray queue = new JSONArray();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            Bundle bundle = player.getMediaItemAt(i).mediaMetadata.extras;
            queue.put(new JSONObject(bundle.getString(TRACK)));
        }
        JSONArray upcoming = new JSONArray();
        JSONArray history = new JSONArray();
        Timeline timeline = player.getCurrentTimeline();
        if (!timeline.isEmpty()) {
            int index = player.getCurrentMediaItemIndex();
            int previous = index;
            List<Integer> preceding = new ArrayList<>(HISTORY_SIZE);
            while (preceding.size() < HISTORY_SIZE) {
                previous = timeline.getPreviousWindowIndex(previous, Player.REPEAT_MODE_OFF, player.getShuffleModeEnabled());
                if (previous == C.INDEX_UNSET) break;
                if (visitedItems.contains(player.getMediaItemAt(previous))) preceding.add(previous);
            }
            Collections.reverse(preceding);
            for (int slot : preceding) history.put(slot);
            for (int i = 1; i < timeline.getWindowCount(); i++) {
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.getShuffleModeEnabled());
                if (index == C.INDEX_UNSET) break;
                upcoming.put(index);
            }
        }
        return library.snapshot().put("queue", queue).put("upcoming", upcoming)
                .put("preloadStatus", betaPreloader == null ? "" : betaPreloader.status(nextBetaItem()))
                .put("factEntry", facts == null ? JSONObject.NULL : facts.entry())
                .put("history", history)
                .put("language", AppText.language(this)).put("version", BuildConfig.VERSION_NAME)
                .put("index", Math.max(0, player.getCurrentMediaItemIndex()))
                .put("factsEnabled", facts != null && library.factsEnabled())
                .put("playing", player.isPlaying()).put("wantsPlay", (player.getPlayWhenReady() || facts != null && facts.active())
                        && player.getPlaybackState() != Player.STATE_ENDED)
                .put("buffering", player.getPlaybackState() == Player.STATE_BUFFERING)
                .put("repeat", player.getRepeatMode()).put("shuffle", shuffle)
                .put("radio", radio).put("station", radio && source == FeedSource.STATION)
                .put("gameQueue", radio && source == FeedSource.GAMES)
                .put("loadingGame", loadingGame)
                .put("moreGames", source == FeedSource.GAMES && nextGame < gameQueue.size())
                .put("betaRadio", source == FeedSource.BETA)
                .put("betaRevision", betaListening == null ? 0 : betaListening.revision())
                .put("recommendationFeedId", recommendationFeedId).put("recommendationBatch", recommendationBatch)
                .put("recommendationAdditions", VizzedCatalog.toJson(recommendationAdditions))
                .put("startingStation", startingStation).put("loadingRadio", loadingRadio).put("deadline", sleepTimer.deadline())
                .put("sleepMinutes", sleepTimer.minutes()).put("sleepResetOnMotion", library.sleepResetOnMotion())
                .put("pendingDownloads", new JSONArray(pendingDownloads));
    }

    JSONObject progress() throws JSONException {
        JSONObject result = new JSONObject().put("position", Math.max(0, player.getCurrentPosition()))
                .put("duration", Math.max(0, player.getDuration()));
        if (visualActive && player.isPlaying()) result.put("pcm", meter.current());
        return result;
    }

    void command(String action, JSONObject payload) throws JSONException {
        switch (action) {
            case "play" -> start(parseTracks(payload.getJSONArray("tracks")), payload.optInt("index"));
            case "playGames" -> {
                List<VizzedCatalog.Track> games = parseTracks(payload.getJSONArray("games"));
                if (games.isEmpty()) return;
                resetQueue(false);
                source = FeedSource.GAMES;
                gameQueue = List.copyOf(games);
                loadingGame = games.get(0).gameKey();
                requestGame(true);
            }
            case "playRadioList" -> {
                List<VizzedCatalog.Track> tracks = parseTracks(payload.getJSONArray("tracks"));
                if (tracks.isEmpty()) return;
                int index = Math.max(0, Math.min(payload.optInt("index"), tracks.size() - 1));
                VizzedCatalog.Track selected = tracks.get(index);
                MediaItem previous = player.getCurrentMediaItem();
                if (source == FeedSource.BETA && previous != null && !previous.mediaId.equals(selected.id())) betaListening.manualSkip();
                resetQueue(true);
                boolean beta = betaListening != null && payload.optBoolean("beta");
                source = beta ? FeedSource.BETA : payload.optBoolean("personalized") ? FeedSource.RECOMMENDATIONS : FeedSource.RANDOM;
                if (beta) {
                    tracks = List.of(selected);
                    index = 0;
                    betaSeeds = readSeeds(payload.optJSONArray("seeds"));
                    betaListening.selected(tracks.get(0).id());
                }
                if (beta || source == FeedSource.RECOMMENDATIONS) {
                    recommendationFeedId = payload.optString("feedId");
                    JSONArray shown = payload.optJSONArray("shown");
                    if (shown != null) for (int i = 0; i < Math.min(shown.length(), 240); i++) {
                        recommendationSeen.add(shown.optString(i));
                    }
                    for (VizzedCatalog.Track track : tracks) remember(recommendationSeen, track.id(), 740);
                }
                stations = platformList(payload.optJSONArray("platforms"));
                play(tracks, index);
            }
            case "trackRadio" -> startTrackRadio(payload);
            case "moreRadio" -> {
                if (radio && source != FeedSource.BETA && player.getMediaItemCount() - player.getCurrentMediaItemIndex() - 1 < RADIO_LOOKAHEAD) requestRadio(false);
            }
            case "refreshBeta" -> {
                if (source == FeedSource.BETA) {
                    for (var track : recommendationAdditions) {
                        remember(recommendationSeen, track.id(), 240);
                        remember(betaShownGames, track.gameKey(), 180);
                    }
                    refreshBeta();
                }
            }
            case "playDownloads" -> {
                List<VizzedCatalog.Track> tracks = library.savedTracks();
                String id = payload.optString("id");
                for (int i = 0; i < tracks.size(); i++) {
                    if (id.equals(tracks.get(i).id())) {
                        start(tracks, i);
                        break;
                    }
                }
            }
            case "radio" -> startRadio(payload.optJSONArray("platforms"));
            case "recommendationRadio" -> startRecommendationRadio(payload);
            case "radioFilter" -> setRadioFilter(payload.optJSONArray("platforms"));
            case "toggle" -> {
                if (player.getMediaItemCount() == 0) return;
                if (facts != null && facts.active()) {
                    facts.cancel(false);
                } else if (radioSkipTrack != null) {
                    toggleWaitingRadio();
                } else if (radio && hasMoreRadio() && player.getPlaybackState() == Player.STATE_ENDED) {
                    player.play();
                    requestRadio(false);
                } else if (player.getPlaybackState() == Player.STATE_ENDED) {
                    player.seekToDefaultPosition(0);
                    player.play();
                } else if (player.getPlayWhenReady()) player.pause();
                else {
                    if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
                    player.play();
                }
            }
            case "seek" -> { if (facts != null) facts.cancel(true); player.seekTo(Math.max(0, payload.getLong("position"))); }
            case "prev" -> { if (facts != null) facts.cancel(true); player.seekToPreviousMediaItem(); }
            case "next" -> nextTrack();
            case "jump" -> {
                int index = payload.getInt("index");
                if (validIndex(index)) {
                    player.seekToDefaultPosition(index);
                    player.play();
                }
            }
            case "repeat" -> player.setRepeatMode(Math.max(0, Math.min(2, payload.getInt("mode"))));
            case "shuffle" -> {
                shuffle = payload.getBoolean("enabled");
                if (radio) {
                    if (shuffle) shuffleRadioQueue();
                } else player.setShuffleModeEnabled(shuffle);
            }
            case "move" -> {
                int from = payload.getInt("from");
                int to = payload.getInt("to");
                if (validIndex(from) && validIndex(to)) player.moveMediaItem(from, to);
            }
            case "remove" -> {
                int index = payload.getInt("index");
                if (validIndex(index)) {
                    if (source == FeedSource.BETA && index > player.getCurrentMediaItemIndex()) {
                        remember(recommendationSeen, player.getMediaItemAt(index).mediaId, 240);
                    }
                    player.removeMediaItem(index);
                    if (source == FeedSource.BETA && player.getMediaItemCount() > 0) refreshBeta();
                }
            }
            case "enqueue", "playNext" -> {
                MediaSource track = directSources.createMediaSource(item(VizzedCatalog.Track.read(payload.getJSONObject("track"))));
                int insertion = action.equals("playNext") ? Math.min(player.getMediaItemCount(),
                        player.getCurrentMediaItemIndex() + 1) : player.getMediaItemCount();
                player.addMediaSource(insertion, track);
                if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
            }
            case "like", "dislike" -> react(VizzedCatalog.Track.read(payload.getJSONObject("track")), action.equals("like"));
            case "likeGame", "dislikeGame" -> {
                VizzedCatalog.Track track = VizzedCatalog.Track.read(payload.getJSONObject("track"));
                if (track.audio().isEmpty() || AppText.isBlank(track.game())) return;
                boolean positive = action.equals("likeGame");
                boolean on = library.toggleGame(track, positive);
                if (radio && source != FeedSource.RECOMMENDATIONS && source != FeedSource.GAMES) refreshRadio();
                else if (radio && !positive && on) removeUpcomingGame(track.gameKey());
                message(positive ? (on ? "Игра добавлена в лайки" : "Игра убрана из лайков")
                        : (on ? "Игра исключена из радио" : "Дизлайк игры снят"));
            }
            case "save" -> download(VizzedCatalog.Track.read(payload.getJSONObject("track")), false);
            case "delete" -> delete(payload.getString("id"));
            case "short" -> {
                library.setFilterShort(payload.getBoolean("enabled"));
                if (radio && source != FeedSource.GAMES) refreshRadio();
            }
            case "shortSeconds" -> {
                library.setShortSeconds(Math.min(3600, Math.max(1, payload.getInt("seconds"))));
                if (radio && source != FeedSource.GAMES && library.filterShort()) refreshRadio();
            }
            case "language" -> {
                String language = payload.getString("language");
                if (language.equals("en") || language.equals("ru")) library.setLanguage(language);
                if (facts != null) facts.configure(library.factsEnabled(),AppText.language(this));
                downloads.refresh();
            }
            case "interestingFacts" -> {
                library.setFactsEnabled(payload.getBoolean("enabled"));
                if (facts != null) facts.configure(library.factsEnabled(),AppText.language(this));
            }
            case "refreshFolder" -> refreshFolder();
            case "defaultFolder" -> scanFolder(null, true);
            case "autoDownload" -> {
                library.setAutoDownload(payload.getBoolean("enabled"));
                autoAttempted.clear();
                maybeAutoDownload();
            }
            case "sleep" -> sleepTimer.start(Math.min(120, Math.max(0, payload.getInt("minutes"))));
            case "sleepResetOnMotion" -> {
                boolean enabled = payload.getBoolean("enabled");
                library.setSleepResetOnMotion(enabled);
                sleepTimer.setResetOnMotion(enabled);
            }
            default -> throw new JSONException("Неизвестная команда");
        }
        changed();
    }

    private void start(List<VizzedCatalog.Track> tracks, int index) throws JSONException {
        if (tracks.isEmpty()) return;
        if (betaListening != null && index >= 0 && index < tracks.size()) betaListening.selected(tracks.get(index).id());
        resetQueue(false);
        play(tracks, Math.max(0, Math.min(index, tracks.size() - 1)));
    }

    private void resetQueue(boolean station) {
        if (facts != null) facts.cancel(false);
        radio = station;
        source = FeedSource.STATION;
        gameQueue = List.of();
        nextGame = 0;
        loadingGame = "";
        recommendationFeedId = "";
        betaSeeds = List.of();
        trackRadioSeed = "";
        trackRadioPlatform = "";
        trackRadioGame = "";
        trackRadioGameId = "";
        recommendationSeen.clear();
        betaShownGames.clear();
        recommendationAdditions.clear();
        recommendationBatch++;
        visitedItems.clear();
        radioSkipTrack = null;
        startingStation = false;
        startingRecommendation = false;
        recommendationSeeds = List.of();
        loadingRadio = false;
        loadingBetaPreview = false;
        betaLookahead = null;
        radioRetryAt = 0;
        main.removeCallbacks(retryEndedRadio);
        generation++;
        player.setShuffleModeEnabled(!station && shuffle);
    }

    private void play(List<VizzedCatalog.Track> tracks, int index) throws JSONException {
        player.setMediaSources(sources(tracks), index, 0);
        player.prepare();
        player.play();
    }

    private void startTrackRadio(JSONObject payload) throws JSONException {
        VizzedCatalog.Track seed = VizzedCatalog.Track.read(payload.getJSONObject("track"));
        List<String> systems = new ArrayList<>(platformList(payload.optJSONArray("platforms")));
        if (!seed.platform().isEmpty() && !systems.contains(seed.platform())) systems.add(seed.platform());
        stations = List.copyOf(systems);
        startingStation = true;
        loadingRadio = true;
        generation++;
        changed();
        radioWorker.execute(() -> {
            if (destroyed) return;
            List<VizzedCatalog.Track> rows;
            try {
                trackRadioSeed = seed.id();
                trackRadioPlatform = seed.platform();
                trackRadioGame = seed.game();
                trackRadioGameId = seed.gameId();
                rows = trackRadioBatch(radioFilters(stations, true), Set.of());
            } catch (RuntimeException error) {
                main.post(() -> {
                    loadingRadio = false;
                    startingStation = false;
                    message("Не удалось собрать радио по треку");
                    changed();
                });
                return;
            }
            List<VizzedCatalog.Track> result = rows;
            main.post(() -> applyTrackRadio(seed, result));
        });
    }

    private void applyTrackRadio(VizzedCatalog.Track seed, List<VizzedCatalog.Track> rows) {
        if (destroyed) return;
        loadingRadio = false;
        startingStation = false;
        try {
            resetQueue(false);
            trackRadioSeed = seed.id();
            trackRadioPlatform = seed.platform();
            trackRadioGame = seed.game();
            trackRadioGameId = seed.gameId();
            source = FeedSource.TRACK;
            radio = true;
            shuffle = false;
            player.setShuffleModeEnabled(false);
            if (betaListening != null) betaListening.selected(seed.id());
            List<VizzedCatalog.Track> queue = new ArrayList<>(rows.size() + 1);
            queue.add(seed);
            for (VizzedCatalog.Track track : rows) {
                if (!track.id().equals(seed.id())) queue.add(track);
            }
            play(queue, 0);
            message("Радио по треку включено");
        } catch (JSONException error) {
            message("Не удалось добавить треки");
        }
        changed();
    }

    /** Builds a sound-similarity queue for the current track radio seed. */
    private List<VizzedCatalog.Track> trackRadioBatch(RadioFilters filters, Set<String> existing) {
        List<VizzedCatalog.Track> rows = new ArrayList<>();
        try {
            rows.addAll(BetaRadio.load(this).similar(trackRadioSeed, filters, 24));
        } catch (IOException ignored) {
            // The live catalogue fallback below still gives a playable queue.
        }
        if (rows.size() < 8 && !AppText.isBlank(trackRadioGame)) {
            try {
                VizzedCatalog.Page page = catalog.search("", trackRadioPlatform,
                        trackRadioGameId, trackRadioGame, 1, false, false);
                Set<String> ids = new HashSet<>();
                for (VizzedCatalog.Track track : rows) ids.add(track.id());
                for (VizzedCatalog.Track track : page.tracks()) {
                    if (!track.id().equals(trackRadioSeed) && ids.add(track.id())) rows.add(track);
                }
            } catch (IOException ignored) {
                // Keep the sound-similarity rows.
            }
        }
        rows.removeIf(track -> existing.contains(track.id()) || track.id().equals(trackRadioSeed));
        if (rows.isEmpty()) {
            try {
                rows.addAll(catalog.radio(filters.platforms(), filters.minSeconds(), filters.rejected(),
                        filters.rejectedGames(), new HashSet<>(), new HashMap<>(), existing, filters.taste()));
            } catch (IOException ignored) {
                // The player keeps the current queue.
            }
        }
        return rows;
    }

    private void startRadio(JSONArray platforms) {
        if (radio && source == FeedSource.STATION) {
            setRadioFilter(platforms);
            if (radioSkipTrack != null) {
                toggleWaitingRadio();
            } else if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED) {
                player.pause();
            } else if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.play();
                refreshRadio();
            } else {
                if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
                player.play();
            }
            return;
        }
        stations = platformList(platforms);
        loadingGame = "";
        generation++;
        loadingRadio = false;
        radioRetryAt = 0;
        requestRadio(true);
    }

    private void react(VizzedCatalog.Track track, boolean positive) throws JSONException {
        if (positive) {
            boolean on = library.toggleLike(track);
            message(on ? "Добавлено в лайки" : "Убрано из лайков");
            if (on) maybeAutoDownload();
            if (source == FeedSource.BETA) refreshBeta();
            return;
        }
        boolean on = library.toggleDislike(track);
        if (on) {
            if (radio) removeUpcoming(Set.of(track.id()));
            if (source == FeedSource.RECOMMENDATIONS) refreshRadio();
            if (player.getCurrentMediaItem() != null && track.id().equals(player.getCurrentMediaItem().mediaId)) {
                if (betaListening != null) betaListening.explicitDislike();
                skipDislikedTrack(track.id());
                message("Убрано из рекомендаций радио");
                return;
            }
        }
        if (source == FeedSource.BETA) refreshBeta();
        message(on ? "Убрано из рекомендаций радио" : "Дизлайк снят");
    }

    private void nextTrack() {
        if (facts != null) facts.cancel(true);
        if (source == FeedSource.BETA && radioSkipTrack != null) return;
        if (source == FeedSource.BETA) betaListening.manualSkip();
        if (radio && (source == FeedSource.BETA || !player.hasNextMediaItem()) && hasMoreRadio()) {
            VizzedCatalog.Track track = current();
            if (track != null) skipDislikedTrack(track.id());
        } else player.seekToNextMediaItem();
    }

    private void skipDislikedTrack(String id) {
        if (facts != null) facts.cancel(true);
        Timeline timeline = player.getCurrentTimeline();
        int index = player.getCurrentMediaItemIndex();
        int repeat = !radio && player.getRepeatMode() == Player.REPEAT_MODE_ALL
                ? Player.REPEAT_MODE_ALL : Player.REPEAT_MODE_OFF;
        int next = timeline.getNextWindowIndex(index, repeat, player.getShuffleModeEnabled());
        while (next != C.INDEX_UNSET && next != index) {
            if (!id.equals(player.getMediaItemAt(next).mediaId)) {
                player.seekToDefaultPosition(next);
                return;
            }
            next = timeline.getNextWindowIndex(next, repeat, player.getShuffleModeEnabled());
        }
        if (radio) {
            radioSkipTrack = id;
            player.stop();
            if (source == FeedSource.BETA) refreshBeta();
            else requestRadio(false);
        } else {
            player.pause();
        }
    }

    private void toggleWaitingRadio() {
        boolean resume = !player.getPlayWhenReady();
        player.setPlayWhenReady(resume);
        if (resume) {
            radioRetryAt = 0;
            requestRadio(false);
        }
    }

    private void setRadioFilter(JSONArray platforms) {
        List<String> selection = platformList(platforms);
        if (new HashSet<>(stations).equals(new HashSet<>(selection))) return;
        stations = selection;
        if (startingStation) {
            generation++;
            loadingRadio = false;
            if (startingRecommendation) {
                startingStation = false;
                startingRecommendation = false;
                startRecommendationRadio(selection, recommendationSeeds);
            } else {
                requestRadio(true);
            }
        } else if (radio && source != FeedSource.GAMES) refreshRadio();
    }

    /** Starts the adaptive recommendation radio, replacing the previous queue. */
    private void startRecommendationRadio(JSONObject payload) throws JSONException {
        if (betaListening == null) {
            startRadio(payload.optJSONArray("platforms"));
            return;
        }
        List<String> systems = new ArrayList<>(platformList(payload.optJSONArray("platforms")));
        if (systems.isEmpty()) systems.addAll(VizzedCatalog.SYSTEMS);
        startRecommendationRadio(systems, readSeeds(payload.optJSONArray("seeds")));
    }

    private void startRecommendationRadio(List<String> systems, List<Integer> seeds) {
        List<String> requested = List.copyOf(systems);
        List<Integer> requestedSeeds = List.copyOf(seeds);
        stations = requested;
        recommendationSeeds = requestedSeeds;
        startingStation = true;
        startingRecommendation = true;
        loadingRadio = true;
        generation++;
        int version = generation;
        RadioFilters filters = radioFilters(requested, true);
        Map<String,Double> signals = betaSignals();
        Set<String> recent = new HashSet<>(radioRecentIds);
        Set<String> recentGames = new HashSet<>(radioRecentGames);
        changed();
        radioWorker.execute(() -> {
            if (destroyed) return;
            List<VizzedCatalog.Track> rows = new ArrayList<>();
            boolean indexLoaded = false;
            try {
                BetaRadio index = BetaRadio.load(this);
                indexLoaded = true;
                rows.addAll(index.batch(filters, requestedSeeds, signals, recent, recentGames, Set.of(), ""));
                var missing = new LinkedHashSet<>(filters.platforms());
                missing.removeAll(index.platforms());
                if (rows.isEmpty() || !missing.isEmpty()) {
                    addLiveTracks(rows, missing.isEmpty() ? filters.platforms() : List.copyOf(missing),
                            filters, recent, recentGames);
                }
            } catch (IOException | RuntimeException error) {
                Log.w("RetroRadio", "Recommendation index is unavailable", error);
            }
            if (rows.isEmpty()) addLiveTracks(rows, requested, filters, recent, recentGames);
            List<VizzedCatalog.Track> batch = rows;
            boolean recommended = indexLoaded && !batch.isEmpty();
            main.post(() -> applyRecommendationRadio(version, batch, recommended));
        });
    }

    private void addLiveTracks(List<VizzedCatalog.Track> rows, List<String> targets, RadioFilters filters,
                               Set<String> recent, Set<String> recentGames) {
        try {
            var extra = catalog.radio(targets, filters.minSeconds(), filters.rejected(), filters.rejectedGames(),
                    recent, Map.of(), recentGames, filters.taste());
            var seen = new HashSet<String>();
            for (var row : rows) seen.add(row.id());
            for (var row : extra) if (seen.add(row.id())) rows.add(row);
        } catch (IOException | RuntimeException ignored) {
            // Keep whatever the index produced.
        }
    }

    private void applyRecommendationRadio(int version, List<VizzedCatalog.Track> rows, boolean recommended) {
        if (version != generation || destroyed) return;
        loadingRadio = false;
        startingStation = false;
        startingRecommendation = false;
        if (rows.isEmpty()) {
            message("Для выбранных платформ треки не найдены");
            changed();
            return;
        }
        VizzedCatalog.Track first = rows.get(0);
        List<Integer> seeds = recommendationSeeds;
        try {
            resetQueue(true);
            if (recommended) source = FeedSource.BETA;
            betaSeeds = recommended ? seeds : List.of();
            shuffle = false;
            player.setShuffleModeEnabled(false);
            if (recommended && betaListening != null) betaListening.selected(first.id());
            play(List.of(first), 0);
        } catch (JSONException error) {
            message("Не удалось добавить треки");
        }
        changed();
    }

    private void refreshRadio() {
        if (startingStation) return;
        int afterCurrent = player.getCurrentMediaItemIndex() + 1;
        if (afterCurrent < player.getMediaItemCount()) player.removeMediaItems(afterCurrent, player.getMediaItemCount());
        if (source == FeedSource.BETA) {
            refreshBeta();
            return;
        }
        generation++;
        loadingRadio = false;
        radioRetryAt = 0;
        requestRadio(false);
    }

    private void refreshBeta() {
        if (startingStation) return;
        generation++;
        loadingRadio = false;
        radioRetryAt = 0;
        boolean preview = radioSkipTrack == null && player.getPlaybackState() != Player.STATE_ENDED;
        requestRadio(false, preview);
    }

    private void requestRadio(boolean replace) {
        requestRadio(replace, false);
    }

    private void requestRadio(boolean replace, boolean preview) {
        if (source == FeedSource.BETA && !replace) {
            if (applyingBeta || startingStation) return;
            if (!preview && radioSkipTrack == null && player.getPlaybackState() != Player.STATE_ENDED) return;
            if (!preview && loadingRadio && loadingBetaPreview) {
                generation++;
                loadingRadio = false;
            }
        }
        if (loadingRadio || destroyed) return;
        long wait = radioRetryAt - SystemClock.elapsedRealtime();
        if (wait > 0) {
            if (radioWaitingForTracks()) {
                main.removeCallbacks(retryEndedRadio);
                main.postDelayed(retryEndedRadio, wait);
            }
            return;
        }
        if (!replace && source == FeedSource.GAMES) {
            requestGame(false);
            return;
        }
        loadingRadio = true;
        loadingBetaPreview = preview;
        startingStation = replace;
        int version = generation;
        List<String> systems = stations;
        RadioFilters filters = radioFilters(systems, replace || source != FeedSource.RANDOM);
        Set<String> existing = new HashSet<>();
        Map<String, Integer> queuedGames = new HashMap<>();
        if (!replace) for (int i = Math.max(0, player.getCurrentMediaItemIndex()); i < player.getMediaItemCount(); i++) {
            VizzedCatalog.Track track = trackOf(player.getMediaItemAt(i));
            if (track == null) continue;
            existing.add(track.id());
            queuedGames.merge(track.gameKey(), 1, Integer::sum);
        }
        Set<String> recent = new HashSet<>(radioRecentIds);
        recent.addAll(existing);
        boolean beta = !replace && source == FeedSource.BETA;
        boolean trackRadio = !replace && source == FeedSource.TRACK;
        boolean recommendations = !replace && (beta || source == FeedSource.RECOMMENDATIONS);
        if (recommendations) recent.addAll(recommendationSeen);
        Set<String> recentGames = new HashSet<>(radioRecentGames);
        List<Integer> seeds = betaSeeds;
        Map<String,Double> signals = beta ? betaSignals() : Map.of();
        String seedTrack = trackRadio ? trackRadioSeed : beta ? currentTrackId() : "";
        if (beta) {
            recentGames.addAll(queuedGames.keySet());
            recentGames.addAll(betaShownGames);
        }
        changed();
        radioWorker.execute(() -> {
            try {
                List<VizzedCatalog.Track> rows;
                if (trackRadio) {
                    rows = trackRadioBatch(filters, existing);
                } else if (beta) {
                    BetaRadio index = BetaRadio.load(this);
                    rows = index.batch(filters, seeds, signals, recent, recentGames, existing, seedTrack);
                    // A platform can be missing from the beta index (for example one
                    // fetched by the playlist editor). Fill the gap from the live
                    // catalogue instead of returning silence.
                    var missing = new LinkedHashSet<>(filters.platforms());
                    missing.removeAll(index.platforms());
                    if (rows.isEmpty() || !missing.isEmpty()) {
                        var extra = catalog.radio(missing.isEmpty() ? filters.platforms() : List.copyOf(missing),
                                filters.minSeconds(), filters.rejected(), filters.rejectedGames(),
                                recent, queuedGames, recentGames, filters.taste());
                        if (rows.isEmpty()) rows = extra;
                        else {
                            var merged = new ArrayList<>(rows);
                            var seen = new HashSet<String>();
                            for (var row : merged) seen.add(row.id());
                            for (var row : extra) if (seen.add(row.id())) merged.add(row);
                            rows = merged;
                        }
                    }
                } else {
                    rows = catalog.radio(systems, filters.minSeconds(), filters.rejected(),
                            filters.rejectedGames(), recent, queuedGames, recentGames, filters.taste());
                }
                if (rows.isEmpty() && !recommendations && recent.size() > existing.size()) {
                    rows = catalog.radio(systems, filters.minSeconds(), filters.rejected(), filters.rejectedGames(),
                            existing, queuedGames, recentGames, filters.taste());
                }
                List<VizzedCatalog.Track> batch = rows;
                main.post(() -> applyRadio(version, replace, batch));
            } catch (Exception error) {
                main.post(() -> {
                    if (version != generation || destroyed) return;
                    loadingRadio = false;
                    startingStation = false;
                    delayRadioRetry();
                    message(beta ? "Не удалось прочитать базу рекомендаций." : "Каталог Vizzed недоступен. Попробуй снова.");
                    changed();
                });
            }
        });
    }

    private boolean hasMoreRadio() {
        return source != FeedSource.GAMES || nextGame < gameQueue.size() || loadingRadio;
    }

    private void requestGame(boolean first) {
        if (nextGame >= gameQueue.size()) return;
        loadingRadio = true;
        int version = generation;
        int start = nextGame;
        List<VizzedCatalog.Track> games = gameQueue;
        int minSeconds = library.filterShort() ? library.shortSeconds() : 0;
        Set<String> rejected = library.rejected();
        Set<String> rejectedGames = library.rejectedGames();
        changed();
        radioWorker.execute(() -> {
            int cursor = start;
            try {
                List<VizzedCatalog.Track> rows = List.of();
                while (cursor < games.size() && rows.isEmpty()) {
                    VizzedCatalog.Track game = games.get(cursor++);
                    if (!rejectedGames.contains(game.gameKey())) rows = catalog.soundtrack(game, minSeconds, rejected);
                }
                int next = cursor;
                List<VizzedCatalog.Track> soundtrack = rows;
                main.post(() -> applyGame(version, first, next, soundtrack));
            } catch (IOException error) {
                main.post(() -> {
                    if (version != generation || destroyed) return;
                    loadingRadio = false;
                    loadingGame = "";
                    delayRadioRetry();
                    message("Каталог Vizzed недоступен. Попробуй снова.");
                    changed();
                });
            }
        });
    }

    private void applyGame(int version, boolean first, int next, List<VizzedCatalog.Track> soundtrack) {
        if (version != generation || destroyed) return;
        nextGame = next;
        loadingRadio = false;
        Set<String> rejected = library.rejected();
        Set<String> rejectedGames = library.rejectedGames();
        int minSeconds = library.filterShort() ? library.shortSeconds() : 0;
        List<VizzedCatalog.Track> tracks = new ArrayList<>(soundtrack);
        tracks.removeIf(track -> track.seconds() < minSeconds || rejected.contains(track.id())
                || rejectedGames.contains(track.gameKey()));
        if (tracks.isEmpty()) {
            if (nextGame < gameQueue.size()) requestGame(first);
            else if (first) {
                loadingGame = "";
                message("Треки не найдены");
            }
        } else if (first) {
            loadingGame = "";
            try {
                radio = true;
                visitedItems.clear();
                player.setShuffleModeEnabled(false);
                play(tracks, 0);
            } catch (JSONException error) {
                radio = false;
                message("Не удалось добавить треки");
            }
        } else {
            applyRadio(version, false, tracks);
        }
        changed();
    }

    private void applyRadio(int version, boolean replace, List<VizzedCatalog.Track> batch) {
        if (version != generation || destroyed) return;
        loadingRadio = false;
        startingStation = false;
        Set<String> disliked = library.rejected();
        Set<String> dislikedGames = library.rejectedGames();
        List<VizzedCatalog.Track> tracks = new ArrayList<>(batch);
        tracks.removeIf(track -> disliked.contains(track.id()) || dislikedGames.contains(track.gameKey()));
        boolean beta = !replace && source == FeedSource.BETA;
        if (beta) {
            recommendationAdditions.clear();
            int firstSuggestion = loadingBetaPreview || tracks.isEmpty() ? 0 : 1;
            recommendationAdditions.addAll(tracks.subList(firstSuggestion, tracks.size()));
            recommendationBatch++;
            if (loadingBetaPreview) {
                loadingBetaPreview = false;
                try { queueBetaLookahead(tracks); }
                catch (JSONException error) { message("Не удалось добавить треки"); }
                changed();
                return;
            }
            if (!tracks.isEmpty()) tracks = tracks.subList(0, 1);
        }
        applyingBeta = beta;
        try {
            if (tracks.isEmpty()) {
                delayRadioRetry();
                if (replace) message("Для выбранных платформ треки не найдены");
            } else if (replace || player.getMediaItemCount() == 0) {
                if (replace) {
                    resetQueue(true);
                    source = FeedSource.STATION;
                }
                play(tracks, 0);
            } else {
                boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
                boolean skip = radioSkipTrack != null;
                int firstNew = player.getMediaItemCount();
                player.addMediaSources(sources(tracks));
                if (!recommendationFeedId.isEmpty() && !beta) {
                    for (VizzedCatalog.Track track : tracks) remember(recommendationSeen, track.id(), 740);
                    recommendationAdditions.addAll(tracks);
                    int excess = recommendationAdditions.size() - 240;
                    if (excess > 0) recommendationAdditions.subList(0, excess).clear();
                    recommendationBatch++;
                }
                if (skip || (ended && (beta || player.getPlayWhenReady()))) {
                    radioSkipTrack = null;
                    player.seekToDefaultPosition(firstNew);
                    player.prepare();
                    if (beta) {
                        // The advance that rescued an empty queue also needs a real successor.
                        queueBetaLookahead(recommendationAdditions);
                    }
                }
            }
        } catch (JSONException error) {
            if (radioSkipTrack != null) player.pause();
            message("Не удалось добавить треки");
        } finally {
            applyingBeta = false;
        }
        changed();
    }

    private void queueBetaLookahead(List<VizzedCatalog.Track> ranked) throws JSONException {
        int first = player.getCurrentMediaItemIndex() + 1;
        if (first == 0 || ranked.isEmpty()) return;
        int old = C.INDEX_UNSET;
        for (int i = first; i < player.getMediaItemCount(); i++) {
            if (player.getMediaItemAt(i) == betaLookahead) { old = i; break; }
        }
        // Explicit queue entries keep their order and already supply the player's lookahead.
        if (old == C.INDEX_UNSET && first < player.getMediaItemCount()) return;
        MediaSource next = radioSources.createMediaSource(item(ranked.get(0)));
        betaLookahead = next.getMediaItem();
        if (old == C.INDEX_UNSET) player.addMediaSource(next);
        else {
            player.addMediaSource(old,next);
            player.removeMediaItem(old + 1);
        }
    }

    private MediaItem nextBetaItem() {
        int index = player.getCurrentMediaItemIndex() + 1;
        return source == FeedSource.BETA && validIndex(index) ? player.getMediaItemAt(index) : null;
    }

    private void delayRadioRetry() {
        radioRetryAt = SystemClock.elapsedRealtime() + 8000;
        if (radioWaitingForTracks()) {
            main.removeCallbacks(retryEndedRadio);
            main.postDelayed(retryEndedRadio, 8000);
        }
    }

    private boolean radioWaitingForTracks() {
        return !destroyed && radio && hasMoreRadio() && player.getPlayWhenReady()
                && (player.getPlaybackState() == Player.STATE_ENDED || radioSkipTrack != null);
    }

    private void retryRadioIfWaiting() {
        if (radioWaitingForTracks()) requestRadio(false);
    }

    private static void remember(LinkedHashSet<String> history, String key, int limit) {
        history.remove(key);
        history.add(key);
        if (history.size() > limit) history.remove(history.iterator().next());
    }

    private void removeUpcoming(Set<String> ids) {
        for (int i = player.getMediaItemCount() - 1; i > player.getCurrentMediaItemIndex(); i--) {
            if (ids.contains(player.getMediaItemAt(i).mediaId)) player.removeMediaItem(i);
        }
    }

    private void removeUpcomingGame(String game) {
        for (int i = player.getMediaItemCount() - 1; i > player.getCurrentMediaItemIndex(); i--) {
            VizzedCatalog.Track track = trackOf(player.getMediaItemAt(i));
            if (track != null && game.equals(track.gameKey())) player.removeMediaItem(i);
        }
    }

    private void shuffleRadioQueue() {
        int first = player.getCurrentMediaItemIndex() + 1;
        List<Integer> order = new ArrayList<>();
        for (int index = first; index < player.getMediaItemCount(); index++) order.add(index);
        List<Integer> shuffled = new ArrayList<>(order);
        Collections.shuffle(shuffled);
        for (int offset = 0; offset < shuffled.size(); offset++) {
            int from = order.indexOf(shuffled.get(offset));
            if (from != offset) {
                player.moveMediaItem(first + from, first + offset);
                order.add(offset, order.remove(from));
            }
        }
    }

    private List<MediaSource> sources(List<VizzedCatalog.Track> tracks) throws JSONException {
        List<MediaSource> result = new ArrayList<>();
        for (VizzedCatalog.Track track : tracks) {
            result.add((radio ? radioSources : directSources).createMediaSource(item(track)));
        }
        return result;
    }

    private MediaItem item(VizzedCatalog.Track track) throws JSONException {
        Bundle extras = new Bundle();
        extras.putString(TRACK, track.json().toString());
        Uri saved = library.localUri(track.id());
        if (saved == null && track.audio().isEmpty()) throw new JSONException("Local MP3 is unavailable");
        List<String> details = new ArrayList<>();
        for (String part : List.of(track.game(), VizzedCatalog.platformName(track.platform()), track.artist())) {
            if (!AppText.isBlank(part)) details.add(part);
        }
        MediaMetadata.Builder metadata = new MediaMetadata.Builder().setTitle(track.title())
                .setArtist(String.join(" · ", details)).setAlbumTitle(track.game())
                .setExtras(extras);
        if (saved != null) metadata.setArtworkUri(NotificationArtwork.localUri(track));
        else if (!track.artwork().isEmpty()) metadata.setArtworkUri(Uri.parse(track.artwork()));
        return new MediaItem.Builder().setUri(saved == null ? Uri.parse(track.audio()) : saved)
                .setMediaId(track.id()).setMediaMetadata(metadata.build()).build();
    }

    private VizzedCatalog.Track current() {
        return trackOf(player.getCurrentMediaItem());
    }

    String currentTrackId() {
        VizzedCatalog.Track track = current();
        return track == null ? "" : track.id();
    }

    static VizzedCatalog.Track trackOf(MediaItem item) {
        if (item == null || item.mediaMetadata.extras == null) return null;
        try {
            return VizzedCatalog.Track.read(new JSONObject(item.mediaMetadata.extras.getString(TRACK)));
        } catch (JSONException error) {
            return null;
        }
    }

    private void maybeAutoDownload() {
        if (!library.autoDownload() || !player.isPlaying()) return;
        VizzedCatalog.Track track = current();
        if (track != null && library.isLiked(track.id()) && !library.isSaved(track.id())
                && autoAttempted.add(track.id())) download(track, true);
    }

    private void download(VizzedCatalog.Track track, boolean automatic) {
        if (track.audio().isEmpty()) return;
        if (library.isSaved(track.id())) {
            if (!automatic) message("Трек уже скачан");
            return;
        }
        if (!pendingDownloads.add(track.id())) return;
        downloads.enqueue(track.id(), track.title());
        Library.Directory destination = library.directory();
        changed();
        downloadWorker.execute(() -> {
            try {
                main.post(() -> downloads.update(track.id(), 0, -1));
                Library.Download download = library.write(track, destination, downloadSource,
                        (written, total) -> main.post(() -> downloads.update(track.id(), written, total)));
                main.post(() -> {
                    pendingDownloads.remove(track.id());
                    try {
                        library.commit(download);
                        downloads.finish(track.id(), true);
                        message(automatic ? "Трек автоматически сохранён" : "Трек сохранён в Загрузках");
                    } catch (JSONException ignored) {
                        downloads.finish(track.id(), false);
                        message("Не удалось обновить список загрузок");
                    }
                    changed();
                });
            } catch (Exception error) {
                main.post(() -> {
                    pendingDownloads.remove(track.id());
                    downloads.finish(track.id(), false);
                    message("Не удалось скачать трек");
                    changed();
                });
            }
        });
    }

    private void delete(String id) {
        Uri uri = library.localUri(id);
        if (uri == null || !pendingDownloads.add(id)) return;
        downloadWorker.execute(() -> {
            try {
                library.delete(uri);
                main.post(() -> {
                    pendingDownloads.remove(id);
                    try { library.forget(id, uri); } catch (JSONException ignored) {}
                    message("Трек удалён из Загрузок");
                    changed();
                });
            } catch (Exception error) {
                main.post(() -> {
                    pendingDownloads.remove(id);
                    message("Не удалось удалить файл");
                    changed();
                });
            }
        });
    }

    void chooseFolder(Uri tree) { scanFolder(tree, true); }

    private void refreshFolder() { scanFolder(library.directory().tree(), false); }

    private void scanFolder(Uri tree, boolean choose) {
        if (!choose && folderScanning) return;
        folderScanning = true;
        int request = ++folderGeneration;
        var known = library.knownDownloads();
        downloadWorker.execute(() -> {
            try {
                Library.Directory folder = tree == null ? library.accessibleDefaultDirectory() : library.describe(tree);
                List<Library.Download> files = library.scan(folder, known);
                main.post(() -> {
                    if (destroyed || request != folderGeneration) return;
                    folderScanning = false;
                    try {
                        library.selectDirectory(folder, files);
                        if (choose) message("Папка загрузок выбрана");
                        changed();
                    } catch (JSONException error) {
                        message("Не удалось обновить список загрузок");
                    }
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (destroyed || request != folderGeneration) return;
                    folderScanning = false;
                    if (choose) message("Нет доступа к выбранной папке");
                });
            }
        });
    }

    private boolean validIndex(int index) { return index >= 0 && index < player.getMediaItemCount(); }

    private static List<VizzedCatalog.Track> parseTracks(JSONArray data) throws JSONException {
        List<VizzedCatalog.Track> tracks = new ArrayList<>();
        for (int i = 0; i < Math.min(data.length(), 500); i++) tracks.add(VizzedCatalog.Track.read(data.getJSONObject(i)));
        return tracks;
    }

    record RadioFilters(List<String> platforms, int minSeconds, Set<String> rejected, Set<String> rejectedGames,
                        RadioTaste taste) {}

    RadioFilters radioFilters(JSONArray platforms, boolean personalized) {
        return radioFilters(platformList(platforms), personalized);
    }

    static List<Integer> readSeeds(JSONArray data) {
        var seeds = new LinkedHashSet<Integer>();
        if (data != null) for (int i = 0; i < data.length(); i++) seeds.add(data.optInt(i,-1));
        return List.copyOf(seeds);
    }

    Map<String,Double> betaSignals() {
        var result = new HashMap<String,Double>();
        if (betaListening != null) {
            JSONObject scores = betaListening.scores();
            var keys = scores.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                result.put(id,scores.optDouble(id,0));
            }
        }
        return result;
    }

    private RadioFilters radioFilters(List<String> platforms, boolean personalized) {
        return new RadioFilters(platforms, library.filterShort() ? library.shortSeconds() : 0,
                library.rejected(), library.rejectedGames(), personalized ? library.radioTaste() : RadioTaste.RANDOM);
    }

    private static List<String> platformList(JSONArray array) {
        List<String> items = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            String item = array.optString(i);
            if (VizzedCatalog.SYSTEMS.contains(item)) items.add(item);
        }
        return items;
    }

    private void changed() {
        if (destroyed) return;
        if (session != null) {
            VizzedCatalog.Track track = current();
            List<CommandButton> buttons = track == null ? List.of() : List.of(
                    reactionButton(true, library.isLiked(track.id())), reactionButton(false, library.isDisliked(track.id())));
            if (!buttons.equals(reactionButtons)) {
                reactionButtons = buttons;
                session.setMediaButtonPreferences(buttons);
            }
        }
        if (observer != null) observer.run();
    }

    private CommandButton reactionButton(boolean positive, boolean selected) {
        CommandButton.Builder button = positive
                ? new CommandButton.Builder(selected ? CommandButton.ICON_HEART_FILLED : CommandButton.ICON_HEART_UNFILLED)
                : new CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(selected
                        ? R.drawable.ic_media_heart_slash_filled : R.drawable.ic_media_heart_slash);
        String label = positive
                ? (selected ? AppText.text(this, "Убрать лайк", "Remove like") : AppText.text(this, "Лайк", "Like"))
                : (selected ? AppText.text(this, "Убрать дизлайк", "Remove dislike") : AppText.text(this, "Дизлайк", "Dislike"));
        return button.setDisplayName(label).setSessionCommand(positive ? LIKE : DISLIKE)
                .setSlots(positive ? CommandButton.SLOT_BACK_SECONDARY : CommandButton.SLOT_FORWARD_SECONDARY,
                        CommandButton.SLOT_OVERFLOW).build();
    }
    private void message(String message) { if (messages != null && !destroyed) messages.accept(message); }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (facts != null) facts.cancel(false);
        sleepTimer.start(0);
        generation++;
        radio = false;
        loadingRadio = false;
        startingStation = false;
        player.clearMediaItems();
        pauseAllPlayersAndStopSelf();
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (facts != null) facts.close();
        if (betaPreloader != null) betaPreloader.close();
        sleepTimer.start(0);
        downloads.stop();
        main.removeCallbacksAndMessages(null);
        radioWorker.shutdownNow();
        downloadWorker.shutdownNow();
        session.release();
        artworkWorker.shutdownNow();
        player.release();
        cache.release();
        super.onDestroy();
    }
}
