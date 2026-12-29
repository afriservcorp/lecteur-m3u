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
    static final String USER_AGENT = "NezekoIPTv/1.1";

    private Playlist() {}

    static List<Channel> readCache(File cache, String url) throws IOException {
        try (Reader r = new InputStreamReader(new FileInputStream(cache), StandardCharsets.UTF_8)) {
            return M3uParser.parse(r, url);
        }
    }

    static List<Channel> download(String url, File cache) throws IOException {
        File tmp = new File(cache.getPath() + ".tmp");
        try {
            fetch(url, tmp);
            List<Channel> list = readCache(tmp, url);
            if (list.isEmpty()) throw new IOException("aucune chaîne trouvée à cette adresse");
            if ((cache.exists() && !cache.delete()) || !tmp.renameTo(cache))
                throw new IOException("espace de stockage indisponible");
            return list;
        } finally {
            tmp.delete();
        }
    }

    private static void fetch(String address, File dest) throws IOException {
        URL url = new URL(address);
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            try {
                c.setInstanceFollowRedirects(false);  // géré ici : http <-> https compris
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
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
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                return;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("trop de redirections");
    }
}
