package app.lecteurm3u;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Télécharge la liste, la garde en cache, et ne remplace le cache que si elle est valide. */
final class Playlist {
    static final String USER_AGENT = "NezekoIPTv/" + BuildInfo.VERSION;

    private Playlist() {}

    static List<Channel> readCache(File cache, String url) throws IOException {
        try (Reader r = new InputStreamReader(new FileInputStream(cache), StandardCharsets.UTF_8)) {
            return M3uParser.parse(r, url);
        }
    }

    /** Résultat d'un chargement ; warning est renseigné si films ou séries n'ont pas pu être lus. */
    static final class Result {
        final List<Channel> list;
        final String warning;
        Result(List<Channel> list, String warning) { this.list = list; this.warning = warning; }
    }

    static Result download(String url, File cache) throws IOException {
        File tmp = new File(cache.getPath() + ".tmp");
        File extra = new File(cache.getPath() + ".vod");
        try {
            String finalUrl = fetch(url, tmp);
            List<Channel> list = readCache(tmp, url);
            if (list.isEmpty()) throw new IOException("aucune chaîne trouvée à cette adresse");

            boolean[] has = new boolean[3];
            String liveUrl = null;
            for (Channel c : list) {
                has[c.kind] = true;
                if (liveUrl == null && c.kind == Channel.LIVE) liveUrl = c.url;
            }
            String warning = null;
            Xtream api = Xtream.detect(url);
            if (api == null) api = Xtream.detect(finalUrl);
            if (api == null && liveUrl != null) api = Xtream.detect(liveUrl);
            if (api != null) {
                for (int kind : new int[] {Channel.MOVIE, Channel.SERIES}) {
                    extra.delete();
                    try {
                        api.export(kind, extra);
                    } catch (IOException e) {
                        // Déjà présents dans la liste : il ne manquera que les notes et les dates.
                        if (!has[kind])
                            warning = (kind == Channel.MOVIE ? "Films" : "Séries") + " indisponibles : " + e.getMessage();
                        continue;
                    }
                    List<Channel> found = readCache(extra, url);
                    if (has[kind]) enrich(list, found, kind);
                    else list.addAll(found);
                }
            }
            write(list, tmp);
            if ((cache.exists() && !cache.delete()) || !tmp.renameTo(cache))
                throw new IOException("espace de stockage indisponible");
            return new Result(list, warning);
        } finally {
            tmp.delete();
            extra.delete();
        }
    }

    /** Reporte notes et dates du serveur sur les titres déjà présents dans la liste M3U. */
    static void enrich(List<Channel> list, List<Channel> info, int kind) {
        Map<String, Channel> byKey = new HashMap<>();
        for (Channel c : info) {
            byKey.put(Sorter.plain(c.name), c);
            if (kind == Channel.MOVIE) byKey.put(fileId(c.url), c);
        }
        for (Channel c : list) {
            if (c.kind != kind) continue;
            Channel m = kind == Channel.MOVIE ? byKey.get(fileId(c.url)) : null;
            if (m == null) m = byKey.get(Sorter.plain(kind == Channel.SERIES ? Catalog.showTitle(c.name) : c.name));
            if (m != null) c.fill(m.added, m.released, m.rating);
        }
    }

    /** « .../movie/u/p/123.mkv » -> « id:123 ». */
    private static String fileId(String url) {
        int slash = url.lastIndexOf('/'), dot = url.indexOf('.', slash);
        return "id:" + url.substring(slash + 1, dot < 0 ? url.length() : dot);
    }

    private static void write(List<Channel> list, File dest) throws IOException {
        try (Writer w = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(dest), StandardCharsets.UTF_8), 32 * 1024)) {
            w.write("#EXTM3U\n");
            for (Channel c : list) {
                w.write("#EXTINF:-1");
                if (c.added > 0) w.write(" x-added=\"" + c.added + "\"");
                if (c.released > 0) w.write(" x-released=\"" + c.released / 10000
                        + (c.released % 10000 == 0 ? "" : "-" + c.released / 100 % 100 + "-" + c.released % 100) + "\"");
                if (c.rating > 0) w.write(" x-rating=\"" + c.rating + "\"");
                w.write(" group-title=\"" + c.group + "\"," + c.name + "\n");
                if (c.userAgent != null) w.write("#EXTVLCOPT:http-user-agent=" + c.userAgent + "\n");
                if (c.referrer != null) w.write("#EXTVLCOPT:http-referrer=" + c.referrer + "\n");
                w.write(c.url + "\n");
            }
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    /** Renvoie l'adresse finale après redirections. */
    static String fetch(String address, File dest) throws IOException {
        URL url = new URL(address);
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            try {
                c.setInstanceFollowRedirects(false);  // géré ici : http <-> https compris
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", USER_AGENT);
                int code = c.getResponseCode();
                String location = c.getHeaderField("Location");
                if (code >= 300 && code < 400 && location != null) {
                    url = new URL(url, location);
                    if (!url.getProtocol().startsWith("http")) throw new IOException("redirection refusée");
                    continue;
                }
                if (code != 200) throw new IOException("le serveur a répondu " + code);
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
                    copy(in, out);
                }
                return url.toString();
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("trop de redirections");
    }
}
