package app.lecteurm3u;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Avancement de lecture des films et épisodes, et dernier épisode ouvert de chaque série. */
final class Progress {
    static final long MIN_MS = 30000;
    private static final int MAX_ENTRIES = 1000;

    static final class Entry {
        long position, duration, when;   // position < 0 : vu en entier
        String episode, label;           // pour une série : clé et nom du dernier épisode

        boolean done() { return position < 0; }
        int percent() { return duration <= 0 ? 0 : (int) Math.max(1, Math.min(99, position * 100 / duration)); }
    }

    private static Progress instance;

    private final SharedPreferences store, old;
    private final Map<String, Entry> entries = new HashMap<>();

    static synchronized Progress get(Context c) {
        if (instance == null) instance = new Progress(c.getApplicationContext());
        return instance;
    }

    private Progress(Context c) {
        store = c.getSharedPreferences("progress", Context.MODE_PRIVATE);
        old = c.getSharedPreferences("positions", Context.MODE_PRIVATE);   // versions 1.2 à 1.6
        for (Map.Entry<String, ?> e : store.getAll().entrySet()) {
            Entry x = parse(String.valueOf(e.getValue()));
            if (x != null) entries.put(e.getKey(), x);
        }
        prune();
    }

    /** Clé indépendante des identifiants, pour survivre à un changement de mot de passe ou de serveur. */
    static String key(Channel c) {
        if (c.episodes != null) return "show/" + c.url;
        int i = c.url.indexOf("series_id=");
        if (Xtream.isShow(c.url) && i > 0) return "show/" + c.url.substring(i + 10);
        boolean movie = c.url.contains("/movie/");
        if (!movie && !c.url.contains("/series/")) return c.url;
        int slash = c.url.lastIndexOf('/'), dot = c.url.indexOf('.', slash);
        return (movie ? "movie/" : "episode/") + c.url.substring(slash + 1, dot < 0 ? c.url.length() : dot);
    }

    Entry of(Channel c) {
        if (c.kind == Channel.LIVE) return null;
        Entry e = entries.isEmpty() ? null : entries.get(key(c));
        if (e == null && old.contains(c.url)) {
            e = new Entry();
            e.position = old.getLong(c.url, 0);
        }
        return e;
    }

    long position(Channel c) {
        Entry e = of(c);
        return e == null || e.done() ? 0 : e.position;
    }

    void save(Channel c, Channel show, long position, long duration) {
        if (position < MIN_MS) {
            clear(c);
        } else {
            Entry e = new Entry();
            e.position = position > duration * 0.95 ? -1 : position;
            e.duration = duration;
            put(key(c), e);
        }
        if (show != null) {
            Entry s = new Entry();
            s.episode = key(c);
            s.label = c.name;
            put(key(show), s);
        }
    }

    void clear(Channel c) {
        remove(key(c));
        if (old.contains(c.url)) old.edit().remove(c.url).apply();
    }

    /** Dernier épisode terminé : la série n'est plus « en cours ». */
    void finish(Channel show) { remove(key(show)); }

    /** Titres commencés et non terminés, du plus récent au plus ancien. */
    List<Channel> started(List<Channel> source) {
        final Map<Channel, Long> when = new HashMap<>();
        List<Channel> out = new ArrayList<>();
        if (entries.isEmpty() && old.getAll().isEmpty()) return out;
        for (Channel c : source) {
            Entry e = of(c);
            if (e == null || e.done()) continue;
            when.put(c, e.when);
            out.add(c);
        }
        Collections.sort(out, (a, b) -> Long.compare(when.get(b), when.get(a)));
        return out;
    }

    private void put(String key, Entry e) {
        e.when = System.currentTimeMillis();
        entries.put(key, e);
        store.edit().putString(key, e.position + "|" + e.duration + "|" + e.when
                + (e.episode == null ? "" : "|" + e.episode + "|" + e.label)).apply();
    }

    private void remove(String key) {
        if (entries.remove(key) != null) store.edit().remove(key).apply();
    }

    static Entry parse(String s) {
        String[] p = s.split("\\|", 5);
        if (p.length < 3) return null;
        try {
            Entry e = new Entry();
            e.position = Long.parseLong(p[0]);
            e.duration = Long.parseLong(p[1]);
            e.when = Long.parseLong(p[2]);
            if (p.length == 5) {
                e.episode = p[3];
                e.label = p[4];
            }
            return e;
        } catch (NumberFormatException x) {
            return null;
        }
    }

    private void prune() {
        if (entries.size() <= MAX_ENTRIES) return;
        List<String> keys = new ArrayList<>(entries.keySet());
        Collections.sort(keys, (a, b) -> Long.compare(entries.get(a).when, entries.get(b).when));
        SharedPreferences.Editor edit = store.edit();
        for (String k : keys.subList(0, keys.size() - MAX_ENTRIES * 4 / 5)) {
            entries.remove(k);
            edit.remove(k);
        }
        edit.apply();
    }
}
