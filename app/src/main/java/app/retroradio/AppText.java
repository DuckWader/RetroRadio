package app.retroradio;

import android.content.Context;
import android.content.res.Resources;

import java.util.Locale;
import java.util.Set;

final class AppText {
    private static final Set<String> RUSSIAN_DEFAULT = Set.of(
            "ru", "be", "uk", "kk", "ky", "uz", "tg", "tk", "az", "hy", "ka", "mo", "tt", "ba", "cv", "os");

    static String language(Context context) {
        String selected = context.getSharedPreferences("retro-radio", Context.MODE_PRIVATE).getString("language", "");
        if ("ru".equals(selected) || "en".equals(selected)) return selected;
        Locale locale = Resources.getSystem().getConfiguration().getLocales().get(0);
        return RUSSIAN_DEFAULT.contains(locale.getLanguage()) || "MD".equals(locale.getCountry()) ? "ru" : "en";
    }

    static String text(Context context, String russian, String english) {
        return "ru".equals(language(context)) ? russian : english;
    }

    static boolean isBlank(String text) {
        return text.codePoints().allMatch(Character::isWhitespace);
    }

    private AppText() {}
}
