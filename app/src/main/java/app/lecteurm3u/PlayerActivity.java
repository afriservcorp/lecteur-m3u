package app.lecteurm3u;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class PlayerActivity extends Activity implements Player.Listener {
    private static final int MAX_RETRIES = 4;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideInfo = () -> this.info.setVisibility(View.GONE);
    private final Runnable retry = () -> { if (this.player != null) this.player.prepare(); };

    private View root, buffering;
    private SurfaceView surface;
    private TextView info;
    private ExoPlayer player;
    private DefaultHttpDataSource.Factory http;
    private List<Channel> list;
    private int retries;
    private boolean forcedHls;
    private float ratio;
    private SharedPreferences positions;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = MainActivity.playing;
        if (list.isEmpty()) { finish(); return; }
        setContentView(R.layout.player);
        positions = getSharedPreferences("positions", MODE_PRIVATE);
        root = findViewById(R.id.root);
        surface = findViewById(R.id.surface);
        buffering = findViewById(R.id.buffering);
        info = findViewById(R.id.info);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) root.post(this::fitVideo);
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (list.isEmpty()) return;
        http = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage("fr").build());
        player.setVideoSurfaceView(surface);
        player.addListener(this);
        play();
    }

    @Override protected void onStop() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            savePosition();
            player.release();
            player = null;
        }
        super.onStop();
    }

    private boolean live() { return current().kind == Channel.LIVE; }

    /** Films et épisodes reprennent là où ils ont été arrêtés. */
    private void savePosition() {
        if (live() || player.getDuration() == C.TIME_UNSET) return;
        long at = player.getCurrentPosition(), total = player.getDuration();
        if (at < 60000 || at > total * 0.95) positions.edit().remove(current().url).apply();
        else positions.edit().putLong(current().url, at).apply();
    }

    private Channel current() { return list.get(MainActivity.playingIndex); }

    private void play() {
        retries = 0;
        forcedHls = false;
        start();
        showInfo(null);
    }

    private void start() {
        handler.removeCallbacks(retry);
        Channel c = current();
        http.setUserAgent(c.userAgent != null ? c.userAgent : Playlist.USER_AGENT);
        Map<String, String> headers = new HashMap<>();
        if (c.referrer != null) headers.put("Referer", c.referrer);
        http.setDefaultRequestProperties(headers);
        MediaItem.Builder item = new MediaItem.Builder().setUri(c.url);
        if (forcedHls) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        player.setMediaItem(item.build(), c.kind == Channel.LIVE ? C.TIME_UNSET : positions.getLong(c.url, C.TIME_UNSET));
        player.prepare();
        player.play();
    }

    private void zap(int step) {
        savePosition();
        int n = list.size();
        MainActivity.playingIndex = ((MainActivity.playingIndex + step) % n + n) % n;
        play();
    }

    private void showInfo(String error) {
        Channel c = current();
        String detail = error != null ? error : c.group;
        if (error == null && !live() && player != null && player.getDuration() != C.TIME_UNSET)
            detail = (player.getPlayWhenReady() ? "" : "Pause  ·  ")
                    + time(player.getCurrentPosition()) + " / " + time(player.getDuration());
        String text = (live() ? (MainActivity.playingIndex + 1) + "   " : "") + c.name + "\n" + detail;
        info.setText(text);
        info.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideInfo);
        if (error == null) handler.postDelayed(hideInfo, 4000);
    }

    private static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    @Override public void onPlaybackStateChanged(int state) {
        buffering.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
        if (state == Player.STATE_READY) {
            retries = 0;
            showInfo(null);
        }
        if (state == Player.STATE_ENDED && !live()) {
            // Fin d'un épisode : on enchaîne. Fin d'un film : retour à la liste.
            if (current().kind == Channel.SERIES && MainActivity.playingIndex + 1 < list.size()) handler.post(() -> zap(1));
            else finish();
        }
    }

    @Override public void onPlayerError(PlaybackException e) {
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition();
            player.prepare();
            return;
        }
        // Flux HLS dont l'adresse ne se termine pas par .m3u8
        if (e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && !forcedHls) {
            forcedHls = true;
            start();
            return;
        }
        boolean network = e.errorCode >= 2000 && e.errorCode < 3000;
        if (network && retries < MAX_RETRIES) {
            retries++;
            buffering.setVisibility(View.VISIBLE);
            showInfo("Connexion interrompue, nouvel essai " + retries + "/" + MAX_RETRIES);
            handler.postDelayed(retry, 1500L * retries);
            return;
        }
        buffering.setVisibility(View.GONE);
        showInfo("Lecture impossible (" + e.getErrorCodeName() + "). OK : réessayer  ·  Haut/Bas : autre chaîne");
    }

    @Override public void onVideoSizeChanged(VideoSize v) {
        if (v.width == 0 || v.height == 0) return;
        ratio = v.width * v.pixelWidthHeightRatio / v.height;
        fitVideo();
    }

    private void fitVideo() {
        int w = root.getWidth(), h = root.getHeight();
        if (ratio <= 0 || w == 0 || h == 0) return;
        ViewGroup.LayoutParams p = surface.getLayoutParams();
        if (ratio > (float) w / h) {
            p.width = w;
            p.height = Math.round(w / ratio);
        } else {
            p.width = Math.round(h * ratio);
            p.height = h;
        }
        surface.setLayoutParams(p);
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (player == null) return super.onKeyDown(key, event);
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (event.getRepeatCount() == 0) change(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (event.getRepeatCount() == 0) change(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (event.getRepeatCount() > 0) return true;
                if (player.getPlayerError() != null) {
                    savePosition();
                    play();
                } else if (!live()) togglePause();
                else if (!player.isPlaying() && player.getPlaybackState() == Player.STATE_READY) player.play();
                else showInfo(null);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                togglePause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                player.play();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                player.pause();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seek(-step(event));
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seek(step(event));
                return true;
            default:
                return super.onKeyDown(key, event);
        }
    }

    /** Haut/Bas : chaîne ou épisode suivant ; sans effet pendant un film, pour ne pas le quitter par erreur. */
    private void change(int step) {
        int next = MainActivity.playingIndex + step;
        if (live()) zap(step);
        else if (current().kind == Channel.SERIES && next >= 0 && next < list.size()) zap(step);
        else showInfo(null);
    }

    private void togglePause() {
        player.setPlayWhenReady(!player.getPlayWhenReady());
        showInfo(null);
    }

    /** Touche maintenue : on avance de plus en plus vite. */
    private static long step(KeyEvent e) {
        int n = e.getRepeatCount();
        return n > 30 ? 60000 : n > 8 ? 30000 : 10000;
    }

    /** Avance/recul uniquement pour les vidéos, pas pour le direct. */
    private void seek(long delta) {
        long duration = player.getDuration();
        if (player.isCurrentMediaItemLive() || !player.isCurrentMediaItemSeekable() || duration == C.TIME_UNSET) return;
        player.seekTo(Math.max(0, Math.min(duration, player.getCurrentPosition() + delta)));
        showInfo(null);
    }
}
