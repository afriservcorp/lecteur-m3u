package app.lecteurm3u;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Tris possibles. Un titre sans l'information demandée passe toujours en fin de liste. */
final class Sorter {
    static final int LIST = 0, ADDED = 1, RELEASED = 2, RATING = 3, TITLE = 4;

    private Sorter() {}

    static List<Channel> sort(List<Channel> source, int mode) {
        if (mode == LIST || source.size() < 2) return source;
        List<Channel> out = new ArrayList<>(source);
        if (mode == TITLE) {
            for (Channel c : out) if (c.sortKey == null) c.sortKey = plain(c.name);
            Collections.sort(out, (a, b) -> a.sortKey.compareTo(b.sortKey));
            return out;
        }
        Comparator<Channel> added = (a, b) -> Long.compare(b.added, a.added);
        Comparator<Channel> released = (a, b) -> Integer.compare(b.released, a.released);
        Comparator<Channel> rating = (a, b) -> Float.compare(b.rating, a.rating);
        Collections.sort(out, mode == ADDED ? added : mode == RELEASED ? then(released, added) : then(rating, released));
        return out;
    }

    static boolean hasData(List<Channel> source, int mode) {
        if (mode == LIST || mode == TITLE) return true;
        for (Channel c : source)
            if (mode == ADDED ? c.added > 0 : mode == RELEASED ? c.released > 0 : c.rating > 0) return true;
        return false;
    }

    private static Comparator<Channel> then(Comparator<Channel> first, Comparator<Channel> second) {
        return (a, b) -> {
            int r = first.compare(a, b);
            return r != 0 ? r : second.compare(a, b);
        };
    }

    /** Minuscules sans accents ni ponctuation. */
    static String plain(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(n.length());
        boolean space = false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                if (space && b.length() > 0) b.append(' ');
                space = false;
                b.append(c);
            } else if (Character.getType(c) != Character.NON_SPACING_MARK) space = true;
        }
        return b.toString();
    }
}
