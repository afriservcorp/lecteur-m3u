package app.lecteurm3u;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Télécharge la liste, la garde en cache, et ne remplace le cache que si elle est valide. */
final class Playlist {
    static final String USER_AGENT = "NezekoIPTv/1.3";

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
            Xtream api = has[Channel.MOVIE] && has[Channel.SERIES] ? null : Xtream.detect(url);
            if (api == null && !(has[Channel.MOVIE] && has[Channel.SERIES])) {
                api = Xtream.detect(finalUrl);
                if (api == null && liveUrl != null) api = Xtream.detect(liveUrl);
            }
            if (api != null) {
                for (int kind : new int[] {Channel.MOVIE, Channel.SERIES}) {
                    if (has[kind]) continue;
                    extra.delete();
                    try {
                        api.export(kind, extra);
                    } catch (IOException e) {
                        warning = (kind == Channel.MOVIE ? "Films" : "Séries") + " indisponibles : " + e.getMessage();
                        continue;
                    }
                    list.addAll(readCache(extra, url));
                    append(extra, tmp);
                }
            }
            if ((cache.exists() && !cache.delete()) || !tmp.renameTo(cache))
                throw new IOException("espace de stockage indisponible");
            return new Result(list, warning);
        } finally {
            tmp.delete();
            extra.delete();
        }
    }

    private static void append(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to, true)) {
            out.write('\n');
            copy(in, out);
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
