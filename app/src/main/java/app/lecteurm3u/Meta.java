package app.lecteurm3u;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lecture tolérante des informations du fournisseur, dont le format varie beaucoup. */
final class Meta {
    private static final Pattern DATE = Pattern.compile("((?:19|20)\\d\\d)(?:[-/.](\\d{1,2})[-/.](\\d{1,2}))?");
    private static final Pattern TITLE_YEAR =
            Pattern.compile("[(\\[]((?:19|20)\\d\\d)[)\\]]|\\S\\s*[\\s\\-]((?:19|20)\\d\\d)\\s*$");
    private static final int MAX_YEAR = Calendar.getInstance().get(Calendar.YEAR) + 2;

    private Meta() {}

    /** Note ramenée sur 10 ; 0 si absente. */
    static float rating(String s) {
        if (s == null) return 0;
        try {
            float f = Float.parseFloat(s.trim().replace(',', '.'));
            if (f > 10 && f <= 100) f /= 10;
            return f > 0 && f <= 10 ? Math.round(f * 10) / 10f : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Date au format aaaammjj (mois et jour à 0 si inconnus) ; 0 si absente. */
    static int date(String s) {
        if (s == null) return 0;
        Matcher m = DATE.matcher(s);
        if (!m.find()) return 0;
        int year = Integer.parseInt(m.group(1));
        if (year > MAX_YEAR) return 0;
        return year * 10000 + (m.group(2) == null ? 0
                : Integer.parseInt(m.group(2)) * 100 + Integer.parseInt(m.group(3)));
    }

    static int titleYear(String title) {
        Matcher m = TITLE_YEAR.matcher(title);
        int year = 0;
        while (m.find()) {
            int y = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
            if (y <= MAX_YEAR) year = y;
        }
        return year;
    }

    static long seconds(String s) {
        if (s == null) return 0;
        try {
            long l = Long.parseLong(s.trim());
            return l > 100000000000L ? l / 1000 : Math.max(0, l);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
