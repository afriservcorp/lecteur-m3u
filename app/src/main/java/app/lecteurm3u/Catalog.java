package app.lecteurm3u;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Range la liste en trois sections (direct, films, séries) et regroupe les épisodes par série. */
final class Catalog {
    private static final Pattern EPISODE = Pattern.compile(
            "^(.*?)[\\s\\-._|:(\\[]*\\b(?:S\\d{1,2}[\\s.\\-]*E\\d{1,4}|\\d{1,2}x\\d{2,3})\\b.*$",
            Pattern.CASE_INSENSITIVE);

    final List<List<Channel>> all = new ArrayList<>();
    final List<Map<String, List<Channel>>> groups = new ArrayList<>();
    final int size;

    Catalog(List<Channel> source) {
        for (int i = 0; i < 3; i++) {
            all.add(new ArrayList<Channel>());
            groups.add(new LinkedHashMap<String, List<Channel>>());
        }
        size = source.size();
        Map<String, Channel> shows = new HashMap<>();
        for (Channel c : source) {
            if (c.kind != Channel.SERIES || Xtream.isShow(c.url)) {
                add(c);
                continue;
            }
            String title = showTitle(c.name);
            String key = "serie:" + c.group + "/" + title.toLowerCase(Locale.ROOT);
            Channel show = shows.get(key);
            if (show == null) {
                show = new Channel(title, c.group, key, null, null, Channel.SERIES);
                show.episodes = new ArrayList<>();
                shows.put(key, show);
                add(show);
            }
            show.episodes.add(c);
            show.fill(0, c.released, c.rating);
            show.added = Math.max(show.added, c.added);
        }
    }

    /** « Ma série S01 E02 » -> « Ma série ». */
    static String showTitle(String name) {
        Matcher m = EPISODE.matcher(name);
        return m.matches() && !m.group(1).trim().isEmpty() ? m.group(1).trim() : name;
    }

    static boolean isEpisode(String name) { return EPISODE.matcher(name).matches(); }

    private void add(Channel c) {
        all.get(c.kind).add(c);
        Map<String, List<Channel>> g = groups.get(c.kind);
        List<Channel> l = g.get(c.group);
        if (l == null) g.put(c.group, l = new ArrayList<>());
        l.add(c);
    }
}
