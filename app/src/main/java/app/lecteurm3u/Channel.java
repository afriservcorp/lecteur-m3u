package app.lecteurm3u;

final class Channel {
    final String name, group, url, userAgent, referrer;

    Channel(String name, String group, String url, String userAgent, String referrer) {
        this.name = name;
        this.group = group;
        this.url = url;
        this.userAgent = userAgent;
        this.referrer = referrer;
    }
}
