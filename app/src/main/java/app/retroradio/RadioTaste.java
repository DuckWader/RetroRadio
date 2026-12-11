package app.retroradio;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

record RadioTaste(List<String> artists, List<String> platforms, Set<String> likedIds) {
    static final RadioTaste RANDOM = new RadioTaste(List.of(), List.of(), Set.of());

    static RadioTaste from(List<VizzedCatalog.Track> tracks, List<VizzedCatalog.Track> games) {
        Map<String, Integer> artistCounts = new LinkedHashMap<>();
        Map<String, Integer> platformCounts = new LinkedHashMap<>();
        Set<String> likedIds = tracks.stream().map(VizzedCatalog.Track::id).collect(Collectors.toSet());
        for (VizzedCatalog.Track track : tracks) {
            for (String artist : names(track.artist())) artistCounts.merge(artist, 1, Integer::sum);
            platformCounts.merge(track.platform(), 1, Integer::sum);
        }
        for (VizzedCatalog.Track game : games) platformCounts.merge(game.platform(), 1, Integer::sum);
        return new RadioTaste(top(artistCounts, 6), top(platformCounts, 4), likedIds);
    }

    private static List<String> top(Map<String, Integer> counts, int limit) {
        return counts.entrySet().stream().filter(entry -> !entry.getKey().isEmpty())
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).limit(limit)
                .map(Map.Entry::getKey).collect(Collectors.toList());
    }

    boolean matchesArtist(VizzedCatalog.Track track) {
        return names(track.artist()).stream().anyMatch(artists::contains);
    }

    private static List<String> names(String credit) {
        return Arrays.stream(credit.split("[;,]")).map(String::trim).map(name -> name.toLowerCase(Locale.ROOT))
                .filter(name -> !name.isEmpty() && name.length() <= 100 && !name.equals("unknown")
                        && !name.equals("various artists") && !name.equals("n/a"))
                .distinct().collect(Collectors.toList());
    }
}
