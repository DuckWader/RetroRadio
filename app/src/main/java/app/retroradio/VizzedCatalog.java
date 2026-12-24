package app.retroradio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class VizzedCatalog {
    static final String HOST = "https://www.vizzed.com";
    static final String USER_AGENT = "RetroRadio/0.1 (Android audio player)";
    static final List<String> SYSTEMS = List.of(
            "snes", "nes", "gba", "gen", "psx", "n64", "32x", "3do", "3ds", "amiga",
            "c64", "dc", "ds", "fds", "gb", "gbc", "gc", "gg", "mame", "movie", "ng", "ngcd",
            "pc", "pcfx", "ps2", "ps3", "ps4", "psp", "psvita", "scd", "sms", "ss", "steam",
            "switch", "tg", "tgcd", "wii", "wiiu", "x360", "xb", "xb1", "xs");
    private static final Pattern PAGE_COUNT = Pattern.compile("Page\\s+\\d+/(\\d+)");
    private static final Pattern ID = Pattern.compile("(?:[?&])id=([0-9]{1,12})(?:[&#]|$)");
    private final Map<String, Integer> radioPageCounts = new ConcurrentHashMap<>();
    private static final int RADIO_BATCH_SIZE = 24;
    private static final int RADIO_PAGE_LIMIT = 100;
    private static final int[] DURATION_BOUNDARIES = {0, 20, 40, 60, 85, 115, 150, 200, 300, 480};
    private static final List<String> RADIO_ORDERS = List.of("date", "dateReleased", "");
    private static final List<String> SYSTEM_NAMES = List.of(
            "SNES", "NES", "Game Boy Advance", "Mega Drive", "PlayStation", "Nintendo 64",
            "Sega 32X", "3DO", "Nintendo 3DS", "Amiga", "Commodore 64", "Sega Dreamcast", "Nintendo DS",
            "Famicom Disk System", "Game Boy", "Game Boy Color", "GameCube", "Sega Game Gear", "Arcade", "Movie",
            "Neo Geo", "Neo Geo CD", "Windows", "PC-FX", "PlayStation 2", "PlayStation 3", "PlayStation 4", "PSP",
            "PlayStation Vita", "Sega CD", "Sega Master System", "Sega Saturn", "Steam", "Nintendo Switch",
            "TurboGrafx-16", "TurboGrafx-CD", "Wii", "Wii U", "Xbox 360", "Xbox", "Xbox One", "Xbox Series X|S");

    static String platformName(String key) {
        int index = SYSTEMS.indexOf(key);
        return index < 0 ? "" : SYSTEM_NAMES.get(index);
    }

    record Track(String id, String title, String game, String gameId, String platform,
                 String artist, int seconds, String audio, String artwork, String rating) {
        Track {
            audio = asciiUrl(audio);
            artwork = asciiUrl(artwork);
        }

        String gameKey() { return platform + "|" + game.trim().toLowerCase(Locale.ROOT); }

        JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("title", title).put("game", game)
                    .put("gameId", gameId).put("platform", platform).put("artist", artist)
                    .put("seconds", seconds).put("audio", audio).put("artwork", artwork).put("rating", rating);
        }

        static Track read(JSONObject object) throws JSONException {
            String id = object.getString("id");
            String audio = object.getString("audio");
            boolean local = id.matches("local-[0-9a-f-]{36}") && audio.isEmpty();
            if (!local && (!id.matches("[0-9]{1,12}") || (!audio.isEmpty() && !isMp3(audio)))) {
                throw new JSONException("Недопустимая ссылка на трек");
            }
            String artwork = object.optString("artwork");
            String rating = object.optString("rating");
            return new Track(id, object.getString("title"), object.optString("game"),
                    object.optString("gameId"), object.optString("platform"),
                    object.optString("artist"), Math.max(0, object.optInt("seconds")), audio,
                    isVizzedUrl(artwork) ? artwork : "", validRating(rating));
        }
    }

    record Page(List<Track> tracks, int pages) {
        JSONObject json() throws JSONException {
            return new JSONObject().put("tracks", toJson(tracks)).put("pages", pages);
        }
    }

    static JSONArray toJson(List<Track> tracks) throws JSONException {
        JSONArray result = new JSONArray();
        for (Track track : tracks) result.put(track.json());
        return result;
    }

    Page search(String query, String platform, String gameId, String exactGame, int page, boolean gamesOnly, boolean composer)
            throws IOException {
        Map<String, Track> tracks = new LinkedHashMap<>();
        if (AppText.isBlank(query) && AppText.isBlank(gameId) && AppText.isBlank(exactGame)) return new Page(List.of(), 1);
        if (gameId.matches("[0-9]+")) return songs(Map.of("game", gameId), page);
        Map<String, String> filters = new LinkedHashMap<>();
        if (SYSTEMS.contains(platform)) filters.put("system", platform);
        if (composer && exactGame.isEmpty()) {
            filters.put("artists", query);
            return songs(filters, page);
        }
        filters.put("games", exactGame.isEmpty() ? query : exactGame);
        if (gamesOnly || !exactGame.isEmpty()) {
            Page byGame = songs(filters, page);
            return new Page(byGame.tracks.stream().filter(track ->
                    exactGame.isEmpty() || exactGame.equalsIgnoreCase(track.game)).collect(Collectors.toList()), byGame.pages);
        }
        Map<String, String> titleFilters = new LinkedHashMap<>(filters);
        titleFilters.remove("games");
        titleFilters.put("title", query);
        IOException failure = null;
        int pages = 1;
        for (Map<String, String> terms : List.of(titleFilters, filters)) {
            try {
                Page result = songs(terms, page);
                pages = Math.max(pages, result.pages);
                for (Track track : result.tracks) tracks.putIfAbsent(track.id, track);
            } catch (IOException error) {
                failure = error;
            }
        }
        if (tracks.isEmpty() && failure != null) throw failure;
        return new Page(List.copyOf(tracks.values()), pages);
    }

    Page top(String platform, int page) throws IOException {
        if (platform.isEmpty()) return songs(Map.of(), page);
        if (!SYSTEMS.contains(platform)) throw new IOException("Неизвестная платформа");
        return songs(Map.of("system", platform), page);
    }

    List<Track> gamePicks(List<String> platforms, int minSeconds, Set<String> skip, Set<String> skipGames,
                          Set<String> shownGames, RadioTaste taste) throws IOException {
        var excluded = new HashSet<>(skipGames);
        excluded.addAll(shownGames);
        var games = new LinkedHashMap<String, Track>();
        for (Track track : radio(platforms, minSeconds, skip, excluded, Set.of(), Map.of(), Set.of(), taste)) {
            games.putIfAbsent(track.gameKey(), track);
        }
        return List.copyOf(games.values());
    }

    List<Track> soundtrack(Track game, int minSeconds, Set<String> rejected) throws IOException {
        var tracks = new LinkedHashMap<String, Track>();
        int pages = 1;
        for (int index = 1; index <= pages; index++) {
            Page page = search("", game.platform, game.gameId, game.game, index, true, false);
            pages = Math.min(RADIO_PAGE_LIMIT, page.pages);
            for (Track track : page.tracks) {
                if (track.gameKey().equals(game.gameKey()) && track.seconds >= minSeconds && !rejected.contains(track.id)) {
                    tracks.putIfAbsent(track.id, track);
                }
            }
        }
        return List.copyOf(tracks.values());
    }

    List<Track> radio(List<String> platforms, int minSeconds, Set<String> skip, Set<String> skipGames,
                      Set<String> recent, Map<String, Integer> queuedGames, Set<String> recentGames,
                      RadioTaste taste) throws IOException {
        List<String> systems = new ArrayList<>(new LinkedHashSet<>(platforms));
        systems.retainAll(SYSTEMS);
        if (systems.isEmpty()) systems.addAll(SYSTEMS);
        Collections.shuffle(systems);
        List<String> preferredSystems = new ArrayList<>(taste.platforms());
        preferredSystems.retainAll(systems);
        Collections.shuffle(preferredSystems);
        if (!preferredSystems.isEmpty()) {
            String preferred = preferredSystems.get(0);
            systems.remove(preferred);
            systems.add(0, preferred);
        }
        Map<String, List<Track>> buckets = new LinkedHashMap<>();
        Map<String, Set<Integer>> sampled = new HashMap<>();
        Set<String> games = new LinkedHashSet<>();
        IOException lastFailure = null;
        int failures = 0;
        int breadth = Math.min(4, systems.size());
        for (int attempt = 0; attempt < 8 && failures < 3; attempt++) {
            String system = systems.get(attempt % breadth);
            try {
                Map<String, String> filters = discoveryFilters(system, minSeconds, attempt < 4);
                Page page = sampleRadioPage(filters, sampled);
                List<Track> bucket = buckets.computeIfAbsent(system, ignored -> new ArrayList<>());
                for (Track track : page.tracks) {
                    String game = track.gameKey();
                    if (!system.equals(track.platform)
                            || !eligibleRadio(track, minSeconds, skip, skipGames, recent, queuedGames)) continue;
                    bucket.add(track);
                    if (!queuedGames.containsKey(game) && !recentGames.contains(game)) games.add(game);
                }
                if (attempt + 1 >= Math.min(2, breadth) && games.size() >= RADIO_BATCH_SIZE) break;
            } catch (IOException error) {
                lastFailure = error;
                failures++;
            }
        }
        List<Track> candidates = alternateBuckets(buckets.values());
        List<List<Track>> composerBuckets = new ArrayList<>();
        if (failures < 3 && !taste.artists().isEmpty()) {
            List<String> artists = new ArrayList<>(taste.artists());
            Collections.shuffle(artists);
            for (String artist : artists.subList(0, Math.min(2, artists.size()))) {
                try {
                    var filters = new LinkedHashMap<String, String>();
                    filters.put("artists", artist);
                    if (minSeconds > 1) filters.put("minduration", Integer.toString(minSeconds - 1));
                    if (platforms.size() == 1) filters.put("system", platforms.get(0));
                    Page page = sampleRadioPage(filters, sampled);
                    List<Track> matches = new ArrayList<>();
                    for (Track track : page.tracks) {
                        if (systems.contains(track.platform) && taste.matchesArtist(track)
                                && !taste.likedIds().contains(track.id)
                                && eligibleRadio(track, minSeconds, skip, skipGames, recent, queuedGames)) {
                            matches.add(track);
                        }
                    }
                    composerBuckets.add(matches);
                } catch (IOException error) {
                    lastFailure = error;
                }
            }
        }
        List<Track> composers = alternateBuckets(composerBuckets);
        if (candidates.isEmpty() && composers.isEmpty() && lastFailure != null) throw lastFailure;
        return mixRadio(blendRadio(candidates, composers), queuedGames, recentGames);
    }

    private static Map<String, String> discoveryFilters(String system, int minSeconds, boolean narrow) {
        var filters = new LinkedHashMap<String, String>();
        filters.put("system", system);
        int lower = minSeconds;
        if (narrow) {
            // Duration ranges expose catalogue entries beyond Vizzed's 100-page limit.
            int first = 0;
            while (first + 1 < DURATION_BOUNDARIES.length && DURATION_BOUNDARIES[first + 1] <= minSeconds) first++;
            int band = ThreadLocalRandom.current().nextInt(first, DURATION_BOUNDARIES.length);
            lower = Math.max(minSeconds, DURATION_BOUNDARIES[band]);
            if (band + 1 < DURATION_BOUNDARIES.length) {
                filters.put("maxduration", Integer.toString(DURATION_BOUNDARIES[band + 1]));
            }
        }
        if (lower > 1) filters.put("minduration", Integer.toString(lower - 1));
        String order = RADIO_ORDERS.get(ThreadLocalRandom.current().nextInt(RADIO_ORDERS.size()));
        if (!order.isEmpty()) filters.put("order", order);
        return filters;
    }

    private Page sampleRadioPage(Map<String, String> filters, Map<String, Set<Integer>> sampled) throws IOException {
        String key = filters.toString();
        Set<Integer> visited = sampled.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
        int number = randomPage(visited, radioPageCounts.getOrDefault(key, RADIO_PAGE_LIMIT));
        if (number == 0) return new Page(List.of(), 1);
        Page page = songs(filters, number);
        int last = Math.min(RADIO_PAGE_LIMIT, Math.max(1, page.pages));
        radioPageCounts.put(key, last);
        if (number > last) {
            number = randomPage(visited, last);
            if (number == 0) return new Page(List.of(), last);
            page = songs(filters, number);
        }
        visited.add(number);
        return page;
    }

    private static boolean eligibleRadio(Track track, int minSeconds, Set<String> skip, Set<String> skipGames,
                                         Set<String> recent, Map<String, Integer> queuedGames) {
        return !skip.contains(track.id) && !skipGames.contains(track.gameKey()) && !recent.contains(track.id)
                && track.seconds >= minSeconds && queuedGames.getOrDefault(track.gameKey(), 0) < 2;
    }

    private static List<Track> alternateBuckets(Collection<List<Track>> buckets) {
        List<Track> tracks = new ArrayList<>();
        int longest = 0;
        for (List<Track> bucket : buckets) {
            Collections.shuffle(bucket);
            longest = Math.max(longest, bucket.size());
        }
        for (int round = 0; round < longest; round++) {
            for (List<Track> bucket : buckets) {
                if (round < bucket.size()) tracks.add(bucket.get(round));
            }
        }
        return tracks;
    }

    private static List<Track> blendRadio(List<Track> discovery, List<Track> composers) {
        List<Track> mixed = new ArrayList<>();
        // Alternate discovery and composer matches for the first half of the batch.
        int limit = Math.min(RADIO_BATCH_SIZE / 2, composers.size());
        for (int i = 0; i < Math.max(discovery.size(), limit); i++) {
            if (i < discovery.size()) mixed.add(discovery.get(i));
            if (i < limit) mixed.add(composers.get(i));
        }
        mixed.addAll(composers.subList(limit, composers.size()));
        return mixed;
    }

    private static int randomPage(Set<Integer> visited, int limit) {
        List<Integer> available = new ArrayList<>(limit);
        for (int page = 1; page <= limit; page++) if (!visited.contains(page)) available.add(page);
        return available.isEmpty() ? 0 : available.get(ThreadLocalRandom.current().nextInt(available.size()));
    }

    static List<Track> mixRadio(List<Track> candidates, Map<String, Integer> queuedGames, Set<String> recentGames) {
        List<Track> mix = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Integer> counts = new HashMap<>(queuedGames);
        for (int pass = 0; pass < 3 && mix.size() < RADIO_BATCH_SIZE; pass++) {
            int limit = pass < 2 ? 1 : 2;
            for (Track track : candidates) {
                String game = track.gameKey();
                if ((pass == 0 && recentGames.contains(game)) || counts.getOrDefault(game, 0) >= limit
                        || !seen.add(track.id)) continue;
                mix.add(track);
                counts.merge(game, 1, Integer::sum);
                if (mix.size() == RADIO_BATCH_SIZE) break;
            }
        }
        return mix;
    }

    private Page songs(Map<String, String> filters, int page) throws IOException {
        StringJoiner parameters = new StringJoiner("&");
        for (Map.Entry<String, String> filter : filters.entrySet()) {
            parameters.add(filter.getKey() + "=" + URLEncoder.encode(filter.getValue(), StandardCharsets.UTF_8.name()));
        }
        if (page > 1) parameters.add("p=" + page);
        String url = HOST + "/videogamemusic/song.php" + (parameters.length() == 0 ? "" : "?" + parameters);
        IOException lastFailure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Document document = Jsoup.connect(url).userAgent(USER_AGENT)
                        .timeout(30000).maxBodySize(3_000_000).get();
                if (!isVizzedUrl(document.location())) throw new IOException("Неожиданный адрес каталога");
                return parse(document, filters.getOrDefault("game", ""));
            } catch (IOException error) {
                lastFailure = error;
                if (attempt == 0) {
                    try { Thread.sleep(250); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw error;
                    }
                }
            }
        }
        throw lastFailure == null ? new IOException("Каталог Vizzed недоступен") : lastFailure;
    }

    static Page parse(Document document, String gameFilter) throws IOException {
        Map<String, Element> metadata = new HashMap<>();
        for (Element row : document.select(".song-row")) {
            Element link = row.selectFirst(".song-col2 a[href]");
            String id = link == null ? "" : queryId(link.absUrl("href"));
            if (!id.isEmpty()) metadata.put(id, row);
        }
        List<Track> tracks = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (Element row : document.select(".awp-playlist-item[data-mp3][data-share]")) {
            String id = queryId(row.absUrl("data-share"));
            String audio = row.absUrl("data-mp3");
            if (id.isEmpty() || !isMp3(audio) || !ids.add(id)) continue;
            String[] parts = new URL(audio).getPath().split("/");
            String platform = parts.length > 2 ? parts[2] : "";
            if (!SYSTEMS.contains(platform)) continue;
            Document artist = Jsoup.parseBodyFragment(row.attr("data-artist"));
            String title = Jsoup.parseBodyFragment(row.attr("data-title")).text();
            String game = elementText(artist.selectFirst("vg"));
            if (title.isEmpty() || game.isEmpty()) continue;
            Element info = metadata.get(id);
            Element gameLink = info == null ? null : info.selectFirst(".song-col3 a[href]");
            String gameId = gameLink == null ? gameFilter : queryId(gameLink.absUrl("href"));
            int seconds = info == null ? 0 : parseDuration(elementText(info.selectFirst(".song-col6")));
            String rating = info == null ? "" : validRating(elementText(info.selectFirst(".song-col7")));
            String artwork = row.absUrl("data-thumb");
            tracks.add(new Track(id, title, game, gameId, platform, elementText(artist.selectFirst("va")),
                    seconds, audio, isVizzedUrl(artwork) ? artwork : "", rating));
        }
        Matcher pages = PAGE_COUNT.matcher(document.text());
        int lastPage = pages.find() ? Integer.parseInt(pages.group(1)) : 1;
        if (tracks.isEmpty() && !document.title().contains("Video Game Music")) {
            throw new IOException("Vizzed вернул неожиданный ответ");
        }
        return new Page(tracks, lastPage);
    }

    static boolean isVizzedUrl(String value) {
        try {
            URL url = new URL(value);
            return "https".equalsIgnoreCase(url.getProtocol())
                    && ("www.vizzed.com".equalsIgnoreCase(url.getHost()) || "vizzed.com".equalsIgnoreCase(url.getHost()))
                    && (url.getPort() == -1 || url.getPort() == 443) && url.getUserInfo() == null;
        } catch (MalformedURLException error) {
            return false;
        }
    }

    private static boolean isMp3(String value) {
        if (!isVizzedUrl(value)) return false;
        try {
            return new URL(value).getPath().toLowerCase(Locale.ROOT).endsWith(".mp3");
        } catch (MalformedURLException error) {
            return false;
        }
    }

    /** Percent-encodes non-ASCII characters (for example "Alien³") so URL and MediaPlayer accept them. */
    private static String asciiUrl(String value) {
        if (AppText.isBlank(value)) return value;
        boolean ascii = true;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7e) {
                ascii = false;
                break;
            }
        }
        if (ascii) return value;
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (byte part : value.getBytes(StandardCharsets.UTF_8)) {
            int code = part & 0xff;
            if (code < 0x80) {
                out.append((char) code);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit(code >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(code & 0x0f, 16)));
            }
        }
        return out.toString();
    }

    private static String queryId(String url) {
        Matcher id = ID.matcher(url);
        return id.find() ? id.group(1) : "";
    }

    private static String validRating(String value) {
        return value.matches("[0-5](?:\\.[0-9]{1,2})?") ? value : "";
    }

    private static int parseDuration(String text) {
        int seconds = 0;
        try {
            for (String part : text.split(":")) seconds = Math.addExact(Math.multiplyExact(seconds, 60), Integer.parseInt(part));
        } catch (NumberFormatException | ArithmeticException error) {
            return 0;
        }
        return seconds;
    }

    private static String elementText(Element element) {
        return element == null ? "" : element.text();
    }
}
