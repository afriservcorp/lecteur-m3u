package app.lecteurm3u;

import java.util.List;

final class Channel {
    static final int LIVE = 0, MOVIE = 1, SERIES = 2;

    final String name, group, url, userAgent, referrer;
    final int kind;
    /** Épisodes d'une série lue dans la liste M3U ; null pour tout le reste. */
    List<Channel> episodes;

    long added;      // date d'ajout, en secondes ; 0 = inconnue
    int released;    // date de sortie aaaammjj ; 0 = inconnue
    float rating;    // note sur 10 ; 0 = inconnue
    String sortKey;

    Channel(String name, String group, String url, String userAgent, String referrer, int kind) {
        this.name = name;
        this.group = group;
        this.url = url;
        this.userAgent = userAgent;
        this.referrer = referrer;
        this.kind = kind;
    }

    /** Complète les informations manquantes sans écraser celles déjà connues. */
    void fill(long added, int released, float rating) {
        if (this.added == 0) this.added = added;
        if (this.released % 10000 == 0 && released != 0) this.released = released;
        if (this.rating == 0) this.rating = rating;
    }
}
