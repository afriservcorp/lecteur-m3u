package app.lecteurm3u;

import android.util.JsonReader;
import android.util.JsonToken;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Beaucoup de fournisseurs ne mettent que le direct dans la liste M3U et exposent films et séries
 * par une API (player_api.php), avec les mêmes identifiants. On les demande au même serveur.
 */
final class Xtream {
    private static final String SHOW_ACTION = "action=get_series_info&series_id=";
    private static final Pattern HOST = Pattern.compile("^(https?://[^/?#]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYLIST_PATH =
            Pattern.compile("^(https?://[^/?#]+)/playlist/([^/?#]+)/([^/?#]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIVE_PATH = Pattern.compile(
            "^(https?://[^/?#]+)/(?:live/)?([^/?#]+)/([^/?#]+)/\\d+(?:\\.\\w+)?$", Pattern.CASE_INSENSITIVE);

    private final String host, user, pass;

    private Xtream(String host, String user, String pass) {
        this.host = host;
        this.user = user;
        this.pass = pass;
    }

    /** Déduit l'accès de l'adresse de la liste ou, à défaut, de celle d'une chaîne. */
    static Xtream detect(String url) {
        Matcher h = HOST.matcher(url);
        String u = param(url, "username"), p = param(url, "password");
        if (h.find() && u != null && p != null) return new Xtream(h.group(1), u, p);
        Matcher m = PLAYLIST_PATH.matcher(url);
        if (!m.find()) {
            m = LIVE_PATH.matcher(url);
            if (!m.find()) return null;
        }
        return new Xtream(m.group(1), decode(m.group(2)), decode(m.group(3)));
    }

    static boolean isShow(String url) { return url.contains(SHOW_ACTION); }

    private String api() {
        return host + "/player_api.php?username=" + encode(user) + "&password=" + encode(pass) + "&";
    }

    /** Écrit films ou séries au format M3U, pour réutiliser le même cache et le même lecteur de liste. */
    void export(int kind, File dest) throws IOException {
        boolean movies = kind == Channel.MOVIE;
        File json = new File(dest.getPath() + ".json");
        try {
            final Map<String, String> categories = new HashMap<>();
            try {
                Playlist.fetch(api() + "action=" + (movies ? "get_vod_categories" : "get_series_categories"), json);
                readArray(json, o -> categories.put(o.get("category_id"), o.get("category_name")));
            } catch (IOException | RuntimeException ignored) { /* sans catégories, on garde les titres */ }

            Playlist.fetch(api() + "action=" + (movies ? "get_vod_streams" : "get_series"), json);
            try (Writer w = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(dest, true), StandardCharsets.UTF_8), 32 * 1024)) {
                readArray(json, o -> {
                    String id = o.get(movies ? "stream_id" : "series_id");
                    if (id == null) return;
                    String group = categories.get(o.get("category_id"));
                    String url = movies
                            ? host + "/movie/" + encode(user) + "/" + encode(pass) + "/" + id + "."
                                    + extension(o.get("container_extension"))
                            : api() + SHOW_ACTION + id;
                    String rating = o.get("rating");
                    if (Meta.rating(rating) == 0 && Meta.rating(o.get("rating_5based")) > 0)
                        rating = String.valueOf(Meta.rating(o.get("rating_5based")) * 2);
                    w.write("#EXTINF:-1 x-added=\"" + clean(o.get(movies ? "added" : "last_modified"))
                            + "\" x-released=\"" + clean(first(o, "releaseDate", "release_date", "releasedate", "year"))
                            + "\" x-rating=\"" + clean(rating)
                            + "\" group-title=\"" + clean(group) + "\"," + clean(o.get("name")) + "\n" + url + "\n");
                });
            }
        } finally {
            json.delete();
        }
    }

    static List<Channel> episodes(Channel show, File tmp) throws IOException {
        Xtream x = detect(show.url);
        if (x == null) throw new IOException("adresse de série invalide");
        List<Channel> out = new ArrayList<>();
        try {
            Playlist.fetch(show.url, tmp);
            try (JsonReader r = open(tmp)) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) throw new IOException("réponse inattendue du serveur");
                r.beginObject();
                while (r.hasNext()) {
                    if (r.nextName().equals("episodes")) x.readEpisodes(r, show, out);
                    else r.skipValue();
                }
            } catch (RuntimeException e) {
                throw new IOException("réponse illisible du serveur");
            }
        } finally {
            tmp.delete();
        }
        return out;
    }

    /** « episodes » est tantôt {"1":[...],"2":[...]}, tantôt [[...],[...]]. */
    private void readEpisodes(JsonReader r, Channel show, List<Channel> out) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.BEGIN_ARRAY) {
            r.beginArray();
            while (r.hasNext()) readEpisodes(r, show, out);
            r.endArray();
        } else if (t == JsonToken.BEGIN_OBJECT) {
            Map<String, String> o = new HashMap<>();
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                if (r.peek() == JsonToken.BEGIN_ARRAY) readEpisodes(r, show, out);
                else o.put(key, scalar(r));
            }
            r.endObject();
            String id = o.get("id");
            if (id == null) return;
            String title = o.get("title");
            String label = "S" + pad(o.get("season")) + " E" + pad(o.get("episode_num"))
                    + (title == null || title.isEmpty() ? "" : "   " + title);
            out.add(new Channel(label, show.name,
                    host + "/series/" + encode(user) + "/" + encode(pass) + "/" + id + "."
                            + extension(o.get("container_extension")), null, null, Channel.SERIES));
        } else {
            r.skipValue();
        }
    }

    private interface Row { void accept(Map<String, String> o) throws IOException; }

    private static void readArray(File f, Row row) throws IOException {
        try (JsonReader r = open(f)) {
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw new IOException("réponse inattendue du serveur");
            r.beginArray();
            Map<String, String> o = new HashMap<>();
            while (r.hasNext()) {
                o.clear();
                r.beginObject();
                while (r.hasNext()) o.put(r.nextName(), scalar(r));
                r.endObject();
                row.accept(o);
            }
        } catch (RuntimeException e) {
            throw new IOException("réponse illisible du serveur");
        }
    }

    private static JsonReader open(File f) throws IOException {
        JsonReader r = new JsonReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
        r.setLenient(true);
        return r;
    }

    private static String scalar(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.STRING || t == JsonToken.NUMBER) return r.nextString();
        r.skipValue();
        return null;
    }

    private static String first(Map<String, String> o, String... keys) {
        for (String k : keys) {
            String v = o.get(k);
            if (v != null && Meta.date(v) > 0) return v;
        }
        return null;
    }

    private static String extension(String e) { return e == null || e.isEmpty() ? "mp4" : e; }

    private static String pad(String n) { return n == null ? "?" : n.length() < 2 ? "0" + n : n; }

    private static String clean(String s) {
        return s == null ? "" : s.replace('"', '\'').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String param(String url, String key) {
        int q = url.indexOf('?');
        if (q < 0) return null;
        for (String p : url.substring(q + 1).split("&"))
            if (p.startsWith(key + "=")) return decode(p.substring(key.length() + 1));
        return null;
    }

    private static String decode(String s) {
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }
}
