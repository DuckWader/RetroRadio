package app.retroradio;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Reads structured statements about the matching release, never arbitrary web text. */
final class GameFacts {
    record Fact(String key, String text) {}
    private record Credit(String property, String ru, String en) {}
    private static final List<Credit> CREDITS = List.of(
            new Credit("P144", "В основу игры «%s» легло произведение «%s».", "%s is based on %s."),
            new Credit("P86", "Над музыкой для игры «%s» работал композитор %s.", "The music credits for %s include %s."),
            new Credit("P3080", "Среди художников игры «%s» — %s.", "The artists of %s include %s."),
            new Credit("P287", "Среди дизайнеров игры «%s» — %s.", "The designers of %s include %s."),
            new Credit("P170", "Среди создателей игры «%s» — %s.", "The creators of %s include %s."),
            new Credit("P178", "В разработке игры «%s» участвовала студия %s.", "%s was developed by %s."));

    static boolean supported(VizzedCatalog.Track track) {
        return track != null && !track.game().trim().isEmpty() && !platform(track.platform()).isEmpty();
    }

    private static String platform(String key) {
        return switch (key) {
            case "gen" -> "Q10676";
            case "nes" -> "Q172742";
            case "snes" -> "Q183259";
            case "3do" -> "Q229429";
            case "3ds" -> "Q203597";
            case "amiga" -> "Q100047";
            case "c64" -> "Q99775";
            case "gb" -> "Q186437";
            case "gba" -> "Q188642";
            case "gbc" -> "Q203992";
            default -> "";
        };
    }

    private static JSONObject query(String... params) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Lookup cancelled");
        String body = Jsoup.connect("https://www.wikidata.org/w/api.php")
                .userAgent("RetroRadio/0.2 (Android game music radio; app.retroradio.preview)")
                .ignoreContentType(true).timeout(10000).maxBodySize(2 * 1024 * 1024)
                .data("format", "json").data(params).execute().body();
        return new JSONObject(body);
    }

    private static Set<String> values(JSONObject claims, String property) {
        Set<String> ids = new LinkedHashSet<>();
        JSONArray rows = claims.optJSONArray(property);
        if (rows == null) return ids;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || "deprecated".equals(row.optString("rank"))) continue;
            JSONObject snak = row.optJSONObject("mainsnak");
            JSONObject data = snak == null ? null : snak.optJSONObject("datavalue");
            JSONObject value = data == null ? null : data.optJSONObject("value");
            if (value != null && value.optString("id").matches("Q[0-9]+")) ids.add(value.optString("id"));
        }
        return ids;
    }

    static List<Fact> lookup(VizzedCatalog.Track track, String language, Consumer<Fact> fallback) throws Exception {
        String title = track.game().replaceFirst(", (The|A|An)$", "").trim();
        if (!title.equals(track.game().trim())) {
            String original = track.game().trim();
            title = original.substring(original.lastIndexOf(", ") + 2) + " " + title;
        }
        if (!supported(track) || title.length() > 180 || title.contains("|")) return List.of();
        // Exact English Wikipedia titles (including redirects) distinguish games from namesakes.
        String system = track.platform().equals("gen") ? "Sega Genesis" : VizzedCatalog.platformName(track.platform());
        String titles = String.join("|", title, title+" (video game)", title+" ("+system+" video game)",
                title+" ("+system+" game)");
        JSONObject games = query("action","wbgetentities","sites","enwiki","titles",titles,
                "props","claims","redirects","yes").getJSONObject("entities");
        var exact = factsFrom(games, track, language, title, fallback);
        if (!exact.isEmpty()) return exact;
        // Many entries have a year in the Wikipedia title or an alternative regional title.
        JSONArray hits = query("action","wbsearchentities","search",title,"language","en","limit","8")
                .getJSONArray("search");
        var ids = new ArrayList<String>();
        String normalized = normalizedTitle(title);
        for (int i=0; i<hits.length(); i++) {
            JSONObject hit = hits.getJSONObject(i);
            JSONObject match = hit.optJSONObject("match");
            if (normalized.equals(normalizedTitle(hit.optString("label")))
                    || match != null && normalized.equals(normalizedTitle(match.optString("text")))) ids.add(hit.getString("id"));
        }
        if (ids.isEmpty()) return List.of();
        return factsFrom(query("action","wbgetentities","ids",String.join("|",ids),"props","claims")
                .getJSONObject("entities"),track,language,title,fallback);
    }

    private static String normalizedTitle(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+","");
    }

    private static List<Fact> factsFrom(JSONObject games, VizzedCatalog.Track track, String language,
                                        String title, Consumer<Fact> fallback) throws Exception {
        var keys = games.keys();
        while (keys.hasNext()) {
            String gameId = keys.next();
            JSONObject claims = games.getJSONObject(gameId).optJSONObject("claims");
            if (claims == null || !values(claims,"P400").contains(platform(track.platform()))) continue;
            Fact release = releaseFact(gameId, title, claims.optJSONArray("P577"), language);
            if (release != null) fallback.accept(release);
            Set<String> people = new LinkedHashSet<>();
            for (var credit : CREDITS) people.addAll(values(claims,credit.property()));
            var selected = new ArrayList<>(people);
            if (selected.size() > 45) selected.subList(45,selected.size()).clear();
            var result = new ArrayList<Fact>();
            if (!selected.isEmpty()) {
                JSONObject labels = query("action","wbgetentities","ids",String.join("|",selected),
                        "props","labels","languages",language.equals("ru") ? "ru|en" : "en").getJSONObject("entities");
                for (var credit : CREDITS) for (String id : values(claims,credit.property())) {
                    JSONObject entity = labels.optJSONObject(id);
                    JSONObject names = entity == null ? null : entity.optJSONObject("labels");
                    if (names == null) continue;
                    JSONObject name = names.optJSONObject(language);
                    if (name == null) name = names.optJSONObject("en");
                    if (name == null || name.optString("value").isEmpty()) continue;
                    result.add(new Fact(gameId+"/"+credit.property()+"/"+id, String.format(Locale.ROOT,
                            language.equals("ru") ? credit.ru() : credit.en(), title, name.getString("value"))));
                }
            }
            if (release != null) result.add(release);
            return result;
        }
        return List.of();
    }

    private static Fact releaseFact(String id, String title, JSONArray dates, String lang) {
        // Use the earliest documented release year, across regions.
        int year = Integer.MAX_VALUE;
        if (dates != null) for (int i=0; i<dates.length(); i++) {
            JSONObject row = dates.optJSONObject(i);
            if (row == null || "deprecated".equals(row.optString("rank"))) continue;
            JSONObject snak = row.optJSONObject("mainsnak");
            JSONObject data = snak == null ? null : snak.optJSONObject("datavalue");
            JSONObject value = data == null ? null : data.optJSONObject("value");
            if (value == null || value.optInt("precision") < 9) continue;
            String time = value.optString("time");
            if (time.matches("\\+[12][0-9]{3}-.*")) year = Math.min(year,Integer.parseInt(time.substring(1,5)));
        }
        if (year == Integer.MAX_VALUE) return null;
        return new Fact(id+"/release",lang.equals("ru") ? "Игра «"+title+"» вышла в "+year+" году."
                : title+" was released in "+year+".");
    }
}
