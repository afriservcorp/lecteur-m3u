package app.lecteurm3u;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Lecture ligne à ligne : aucune copie complète du fichier en mémoire. */
final class M3uParser {
    static final String NO_GROUP = "Sans catégorie";

    private M3uParser() {}

    static List<Channel> parse(Reader source, String baseUrl) throws IOException {
        List<Channel> out = new ArrayList<>();
        Map<String, String> groupPool = new HashMap<>();
        String name = null, group = null, ua = null, ref = null, added = null, released = null, rating = null;
        BufferedReader in = new BufferedReader(source, 32 * 1024);
        String line;
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.startsWith("\uFEFF")) line = line.substring(1).trim();
            if (line.isEmpty()) continue;

            if (line.startsWith("#EXT-X-")) {
                // L'adresse est elle-même un flux HLS, pas une liste de chaînes.
                out.clear();
                out.add(new Channel("Flux direct", NO_GROUP, baseUrl, null, null, Channel.LIVE));
                return out;
            }
            if (starts(line, "#EXTINF")) {
                String low = line.toLowerCase(Locale.ROOT);
                name = title(line);
                if (name.isEmpty()) name = attr(line, low, "tvg-name");
                String g = attr(line, low, "group-title");
                if (g != null) group = g;
                ua = attr(line, low, "user-agent");
                added = attr(line, low, "x-added");
                released = attr(line, low, "x-released");
                rating = attr(line, low, "x-rating");
                if (rating == null) rating = attr(line, low, " rating");
            } else if (starts(line, "#EXTGRP:")) {
                if (group == null) group = line.substring(8).trim();
            } else if (starts(line, "#EXTVLCOPT:")) {
                String opt = line.substring(11).trim();
                if (starts(opt, "http-user-agent=")) ua = opt.substring(16).trim();
                else if (starts(opt, "http-referrer=")) ref = opt.substring(14).trim();
            } else if (line.charAt(0) != '#') {
                String url = line;
                int bar = url.indexOf('|');           // http://...|User-Agent=x&Referer=y
                if (bar > 0) {
                    for (String p : url.substring(bar + 1).split("&")) {
                        if (starts(p, "user-agent=")) ua = decode(p.substring(11));
                        else if (starts(p, "referer=")) ref = decode(p.substring(8));
                    }
                    url = url.substring(0, bar).trim();
                }
                url = resolve(baseUrl, url);
                if (url != null) {
                    String g = group == null || group.isEmpty() ? NO_GROUP : group;
                    String shared = groupPool.get(g);
                    if (shared == null) groupPool.put(g, shared = g);
                    String n = name == null || name.isEmpty() ? "Chaîne " + (out.size() + 1) : name;
                    Channel c = new Channel(n, shared, url, ua, ref, kind(url, n));
                    if (c.kind != Channel.LIVE) {
                        c.fill(Meta.seconds(added), Meta.date(released), Meta.rating(rating));
                        if (c.released == 0) c.released = Meta.titleYear(Catalog.showTitle(n)) * 10000;
                    }
                    out.add(c);
                }
                name = group = ua = ref = added = released = rating = null;
            }
        }
        return out;
    }

    /** Films et séries se reconnaissent au chemin de l'adresse ou au type de fichier. */
    static int kind(String url, String name) {
        if (Xtream.isShow(url) || url.contains("/series/")) return Channel.SERIES;
        if (url.contains("/movie/")) return Channel.MOVIE;
        if (url.contains("/live/")) return Channel.LIVE;
        int end = url.length();
        for (char stop : new char[] {'?', '#'}) {
            int i = url.indexOf(stop);
            if (i >= 0 && i < end) end = i;
        }
        String ext = url.substring(url.lastIndexOf('.', end - 1) + 1, end).toLowerCase(Locale.ROOT);
        switch (ext) {
            case "mp4": case "mkv": case "avi": case "mov": case "m4v": case "webm": case "wmv": case "flv":
                return Catalog.isEpisode(name) ? Channel.SERIES : Channel.MOVIE;
            default:
                return Channel.LIVE;
        }
    }

    private static boolean starts(String s, String prefix) {
        return s.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    /** Texte après la première virgule hors guillemets. */
    private static String title(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (c == ',' && !quoted) return line.substring(i + 1).trim();
        }
        int last = line.lastIndexOf(',');             // guillemets mal fermés
        return last < 0 ? "" : line.substring(last + 1).trim();
    }

    private static String attr(String line, String low, String key) {
        int i = low.indexOf(key + "=\"");
        if (i < 0) return null;
        int start = i + key.length() + 2;
        int end = line.indexOf('"', start);
        return end < 0 ? null : line.substring(start, end).trim();
    }

    private static String decode(String s) {
        try {
            return java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String resolve(String base, String url) {
        if (url.contains("://")) return url;
        try {
            return URI.create(base).resolve(url).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
