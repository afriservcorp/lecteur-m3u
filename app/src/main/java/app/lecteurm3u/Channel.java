package app.lecteurm3u;

import java.util.List;

final class Channel {
    static final int LIVE = 0, MOVIE = 1, SERIES = 2;

    final String name, group, url, userAgent, referrer;
    final int kind;
    /** Épisodes d'une série lue dans la liste M3U ; null pour tout le reste. */
    List<Channel> episodes;

    Channel(String name, String group, String url, String userAgent, String referrer, int kind) {
        this.name = name;
        this.group = group;
        this.url = url;
        this.userAgent = userAgent;
        this.referrer = referrer;
        this.kind = kind;
    }
}
