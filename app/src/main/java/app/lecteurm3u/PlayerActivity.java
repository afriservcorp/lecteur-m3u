package app.lecteurm3u;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class PlayerActivity extends Activity implements Player.Listener {
    private static final int MAX_RETRIES = 4;
    private static final int HIDE_MS = 6000;
    private static final String[] ASPECTS = {"Ajustée", "Zoom", "Étirée"};
    private static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final int[] BOOSTS = {100, 125, 150, 200, 300};
    private static final String[] SIZES = {"Petite", "Normale", "Grande", "Très grande"};
    private static final float[] SIZE_FACTORS = {0.75f, 1f, 1.35f, 1.7f};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideInfo = () -> this.info.setVisibility(View.GONE);
    private final Runnable retry = () -> { if (this.player != null) this.player.prepare(); };

    private final Runnable hideControls = this::hideControls;
    private final Runnable commitSeek = this::commitSeek;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateControls();
            handler.postDelayed(this, 500);
        }
    };

    private View root, buffering, controls, seekRow, rew, ff;
    private SubtitleView subtitles;
    private TextView title, detail, position, duration;
    private SeekBar seekBar;
    private ImageButton playButton, prevButton, nextButton;
    private Button subsButton, subsOptions, audioButton, aspectButton, speedButton;
    private SharedPreferences settings;
    private long pendingSeek = -1;     // position visée tant que l'on fait défiler
    private long pausedAt;
    private AlertDialog openDialog;
    private boolean announced, dialogOpen;
    private float speed = 1f;
    private final Booster booster = new Booster();
    private boolean decodeDolby;       // son Dolby décodé ici plutôt que confié à la télé
    private boolean rawAudio;          // le son part tel quel vers la télé : aucun réglage possible
    private long restartAt = -1;
    private Button volumeButton;
    private TextView stats;
    private double fps;                // cadence mesurée ; 0 = pas encore connue
    private boolean modeTried, waitingScreen, software;
    private String decoder = "";
    private int stalls, underruns;
    private long lastSeek, watchStart, bandwidth;
    private final Runnable statsTick = new Runnable() {
        @Override public void run() {
            updateStats();
            handler.postDelayed(this, 1000);
        }
    };
    private final Runnable screenReady = this::screenReady;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            if (!waitingScreen) return;
            handler.removeCallbacks(screenReady);
            handler.postDelayed(screenReady, 700);       // le temps que la télé se resynchronise
        }
    };
    private SurfaceView surface;
    private TextView info;
    private ExoPlayer player;
    private DefaultHttpDataSource.Factory http;
    private List<Channel> list;
    private int retries;
    private boolean forcedHls;
    private float ratio;
    private Progress progress;
    private Channel show;              // série à laquelle appartiennent les épisodes lus
    private boolean askResume;
    private final Runnable autosave = new Runnable() {
        @Override public void run() {
            // Enregistrement régulier : une coupure de courant ne fait perdre que quelques secondes.
            if (player != null && player.isPlaying() && pendingSeek < 0) savePosition();
            handler.postDelayed(this, 10000);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = MainActivity.playing;
        if (list.isEmpty()) { finish(); return; }
        setContentView(R.layout.player);
        progress = Progress.get(this);
        show = MainActivity.playingShow;
        askResume = state == null && !getIntent().getBooleanExtra("resume", false);
        root = findViewById(R.id.root);
        surface = findViewById(R.id.surface);
        buffering = findViewById(R.id.buffering);
        info = findViewById(R.id.info);
        settings = getSharedPreferences("player", MODE_PRIVATE);
        bindControls();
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
        createPlayer();
        info.setVisibility(View.GONE);
        buffering.setVisibility(View.GONE);
        handler.postDelayed(autosave, 10000);
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).registerDisplayListener(displayListener, handler);
        if (settings.getBoolean("stats", false)) showStats();
        long at = progress.position(current());
        if (askResume && at > 0) askResume(at);
        else play();
    }

    private void createPlayer() {
        booster.gain = settings.getInt("boost", 100) / 100f;
        decodeDolby = booster.gain > 1f && canDecodeDolby();
        rawAudio = false;
        player = new ExoPlayer.Builder(this, renderers())
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .setLoadControl(loadControl())
                .setWakeMode(C.WAKE_MODE_NETWORK)        // Wi-Fi maintenu à pleine puissance pendant la lecture
                .build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        player.setVideoSurfaceView(surface);
        player.addListener(this);
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onAudioTrackInitialized(EventTime time, AudioSink.AudioTrackConfig config) {
                rawAudio = config.encoding != C.ENCODING_PCM_16BIT;
            }

            @Override public void onVideoDecoderInitialized(EventTime time, String name, long at, long ms) {
                decoder = name;
                String n = name.toLowerCase(Locale.ROOT);
                software = n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("c2.google.");
            }

            @Override public void onAudioUnderrun(EventTime time, int size, long sizeMs, long sinceMs) { underruns++; }

            @Override public void onBandwidthEstimate(EventTime time, int ms, long bytes, long bitrate) {
                if (ms > 0 && bytes > 0) bandwidth = bitrate;
            }
        });
    }

    /**
     * Réserve remplie par vagues (30 à 60 s) : avec le réglage d'origine, le serveur est lu au compte-gouttes
     * et certains finissent par ralentir la connexion. Après une coupure, on attend 8 s d'avance pour ne pas
     * enchaîner les micro-arrêts. Taille limitée, la Fire TV ayant peu de mémoire.
     */
    private static DefaultLoadControl loadControl() {
        long bytes = Math.max(32L << 20, Math.min(100L << 20, Runtime.getRuntime().maxMemory() / 3));
        return new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30000, 60000, 2500, 8000)
                .setTargetBufferBytes((int) bytes)
                .build();
    }

    // ---------------------------------------------------------------- Fluidité

    private void watchFrames() {
        fps = 0;
        modeTried = false;
        stalls = 0;
        underruns = 0;
        watchStart = System.currentTimeMillis();
        final Smooth.Meter meter = new Smooth.Meter();
        final ExoPlayer current = player;
        final boolean[] done = {false};
        player.setVideoFrameMetadataListener((timeUs, releaseNs, format, media) -> {
            if (done[0]) return;
            double found = meter.add(timeUs);
            if (found <= 0) return;
            done[0] = true;
            handler.post(() -> {
                if (player != current) return;
                fps = found;
                matchScreen();
            });
        });
    }

    private boolean matchEnabled() { return settings.getBoolean("matchScreen", true); }

    /** Un film à 24 images/s ou une chaîne à 25 ou 50 saccade sur un écran à 60 Hz : on demande à la télé une fréquence adaptée. */
    private void matchScreen() {
        if (Build.VERSION.SDK_INT < 23 || !matchEnabled() || modeTried || fps <= 0) return;
        modeTried = true;
        Display display = getWindowManager().getDefaultDisplay();
        Display.Mode now = display.getMode();
        List<Display.Mode> same = new ArrayList<>();
        for (Display.Mode m : display.getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight()) same.add(m);
        double[] rates = new double[same.size()];
        for (int i = 0; i < rates.length; i++) rates[i] = same.get(i).getRefreshRate();
        int best = Smooth.bestRate(rates, now.getRefreshRate(), fps);
        if (best < 0) return;
        // La télé devient noire un instant : la vidéo attend.
        if (player.getPlayWhenReady()) {
            waitingScreen = true;
            player.setPlayWhenReady(false);
            handler.postDelayed(screenReady, 3000);
        }
        setScreenMode(same.get(best).getModeId());
    }

    private void setScreenMode(int id) {
        if (Build.VERSION.SDK_INT < 23) return;
        WindowManager.LayoutParams p = getWindow().getAttributes();
        if (p.preferredDisplayModeId == id) return;
        p.preferredDisplayModeId = id;
        getWindow().setAttributes(p);
    }

    private void screenReady() {
        handler.removeCallbacks(screenReady);
        if (!waitingScreen) return;
        waitingScreen = false;
        if (player != null) player.setPlayWhenReady(true);
    }

    private void showInfos() {
        boolean on = stats.getVisibility() == View.VISIBLE;
        List<String> labels = new ArrayList<>();
        labels.add(on ? "Masquer le diagnostic" : "Afficher le diagnostic");
        labels.add("Adapter l'écran à la cadence de la vidéo : " + (matchEnabled() ? "oui" : "non"));
        choose("Fluidité de lecture", labels, -1, i -> {
            if (i == 0) {
                settings.edit().putBoolean("stats", !on).apply();
                if (on) hideStats();
                else showStats();
            } else {
                settings.edit().putBoolean("matchScreen", !matchEnabled()).apply();
                modeTried = false;
                if (matchEnabled()) matchScreen();
                else setScreenMode(0);
            }
        });
    }

    private void showStats() {
        handler.removeCallbacks(statsTick);
        stats.setVisibility(View.VISIBLE);
        statsTick.run();
    }

    private void hideStats() {
        handler.removeCallbacks(statsTick);
        stats.setVisibility(View.GONE);
    }

    private void updateStats() {
        if (player == null) return;
        Format v = player.getVideoFormat(), a = player.getAudioFormat();
        DecoderCounters c = player.getVideoDecoderCounters();
        if (c != null) c.ensureUpdated();
        int lost = c == null ? 0 : c.droppedBufferCount, shown = c == null ? 0 : c.renderedOutputBufferCount;
        double seconds = Math.min((System.currentTimeMillis() - watchStart) / 1000.0, fps > 0 ? (shown + lost) / fps : 1e9);
        double hz = getWindowManager().getDefaultDisplay().getRefreshRate();
        boolean heavy = false;
        for (Tracks.Group g : player.getCurrentTracks().getGroups())
            if (g.getType() == C.TRACK_TYPE_VIDEO && !g.isSupported()) heavy = true;
        String text = "NEZEKO " + BuildInfo.VERSION + "  ·  " + Build.MODEL + "  ·  Android " + Build.VERSION.RELEASE
                + "\nVidéo : " + (v == null ? "?" : codec(v.sampleMimeType) + " " + v.width + "x" + v.height)
                + (fps > 0 ? "  ·  " + Smooth.number(fps) + " images/s" : "")
                + "\nDécodeur : " + decoder + (software ? " (logiciel)" : "")
                + "\nÉcran : " + Smooth.number(hz) + " Hz" + rates()
                + "\nImages perdues : " + lost + " sur " + (shown + lost)
                + "\nRéserve : " + player.getTotalBufferedDuration() / 1000 + " s  ·  Coupures : " + stalls
                + "  ·  Débit : " + Smooth.number(bandwidth / 1e6) + " Mb/s"
                + "\nAudio : " + (a == null ? "?" : codec(a.sampleMimeType) + " " + a.channelCount + " canaux")
                + (rawAudio ? " (direct)" : "") + "  ·  Ruptures : " + underruns
                + "\n\n" + Smooth.verdict(stalls, seconds < 30 ? 0 : Math.max(0, lost - 10) * 60 / seconds, heavy, software,
                        fps, hz, seconds);
        set(stats, text);
    }

    private String rates() {
        if (Build.VERSION.SDK_INT < 23) return "";
        StringBuilder b = new StringBuilder("  ·  possibles :");
        Display.Mode now = getWindowManager().getDefaultDisplay().getMode();
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes())
            if (m.getPhysicalHeight() == now.getPhysicalHeight()) b.append(' ').append(Smooth.number(m.getRefreshRate()));
        return b.toString();
    }

    private static String codec(String mime) {
        if (mime == null) return "?";
        switch (mime) {
            case MimeTypes.VIDEO_H264: return "H.264";
            case MimeTypes.VIDEO_H265: return "H.265";
            case MimeTypes.AUDIO_AC3: return "Dolby";
            case MimeTypes.AUDIO_E_AC3: return "Dolby+";
            default: return mime.substring(mime.indexOf('/') + 1);
        }
    }

    @SuppressWarnings("deprecation")
    private DefaultRenderersFactory renderers() {
        DefaultRenderersFactory factory = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floatOutput, boolean trackParams) {
                DefaultAudioSink.Builder b = decodeDolby
                        ? new DefaultAudioSink.Builder().setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                        : new DefaultAudioSink.Builder(context);
                return b.setAudioProcessors(new AudioProcessor[] {new BoostProcessor(booster)}).build();
            }
        };
        // Décodage sur un fil séparé : moins d'images perdues sur les appareils modestes.
        factory.forceEnableMediaCodecAsynchronousQueueing();
        factory.setEnableDecoderFallback(true);
        return factory;
    }

    private static boolean canDecodeDolby() {
        try {
            return !MediaCodecUtil.getDecoderInfos(MimeTypes.AUDIO_AC3, false, false).isEmpty()
                    && !MediaCodecUtil.getDecoderInfos(MimeTypes.AUDIO_E_AC3, false, false).isEmpty();
        } catch (MediaCodecUtil.DecoderQueryException e) {
            return false;
        }
    }

    private void chooseVolume() {
        List<String> labels = new ArrayList<>();
        int checked = 0;
        for (int i = 0; i < BOOSTS.length; i++) {
            labels.add(BOOSTS[i] == 100 ? "Normal (100 %)" : BOOSTS[i] + " %");
            if (BOOSTS[i] == settings.getInt("boost", 100)) checked = i;
        }
        choose("Amplification du volume", labels, checked, i -> {
            settings.edit().putInt("boost", BOOSTS[i]).apply();
            booster.gain = BOOSTS[i] / 100f;
            if (BOOSTS[i] == 100 || !rawAudio) return;
            if (!canDecodeDolby()) {
                toast("Le son Dolby de cette vidéo est géré par la télé : l'amplification n'agit pas dessus");
                return;
            }
            // Le son partait en Dolby vers la télé : on relance au même endroit en le décodant ici.
            boolean playing = player.getPlayWhenReady();
            restartAt = live() ? -1 : player.getCurrentPosition();
            savePosition();
            TrackSelectionParameters tracks = player.getTrackSelectionParameters();
            player.release();
            createPlayer();
            player.setTrackSelectionParameters(tracks);
            player.setPlaybackSpeed(live() ? 1f : speed);
            watchFrames();
            start();
            player.setPlayWhenReady(playing);
        });
    }

    private void askResume(long at) {
        openDialog = new AlertDialog.Builder(this)
                .setTitle(current().name)
                .setItems(new String[] {"Reprendre à " + time(at), "Revoir depuis le début"}, (d, i) -> {
                    askResume = false;
                    openDialog = null;
                    if (i == 1) progress.clear(current());
                    if (player != null) play();
                })
                .setOnCancelListener(d -> finish())
                .create();
        openDialog.show();
    }

    /** Avant onStop : la liste, qui réapparaît entre les deux, affiche ainsi l'avancement à jour. */
    @Override protected void onPause() {
        if (player != null) savePosition();
        super.onPause();
    }

    @Override protected void onStop() {
        if (openDialog != null) openDialog.dismiss();
        if (controls != null) hideControls();
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(displayListener);
        waitingScreen = false;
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
        commitSeek();
        long at = player.getCurrentPosition(), total = player.getDuration();
        progress.save(current(), show, at, total);
        if (show != null && at > total * 0.95 && MainActivity.playingIndex == list.size() - 1) progress.finish(show);
    }

    private Channel current() { return list.get(MainActivity.playingIndex); }

    private void play() {
        retries = 0;
        askResume = false;
        forcedHls = false;
        announced = false;
        pendingSeek = -1;
        pausedAt = 0;
        ratio = 0;
        subtitles.setCues(new ArrayList<>());
        player.setTrackSelectionParameters(trackDefaults());
        player.setPlaybackSpeed(live() ? 1f : speed);
        watchFrames();
        start();
        showInfo(null);
        if (controls.getVisibility() == View.VISIBLE) showControls(null);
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
        player.setMediaItem(item.build(), c.kind == Channel.LIVE ? C.TIME_UNSET
                : restartAt >= 0 ? restartAt : Math.max(0, progress.position(c)));
        restartAt = -1;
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
        long resume = live() ? 0 : progress.position(c);
        if (error == null && !announced && resume > 0) detail += "\nReprise à " + time(resume) + "  ·  touche Précédent : revenir au début";
        String text = (live() ? (MainActivity.playingIndex + 1) + "   " : "") + c.name + "\n" + detail;
        info.setText(text);
        if (error != null) hideControls();
        if (controls.getVisibility() == View.VISIBLE) {
            updateControls();
            return;
        }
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
        if (state == Player.STATE_BUFFERING && announced && player.getPlayWhenReady()
                && System.currentTimeMillis() - lastSeek > 5000) stalls++;
        if (state == Player.STATE_READY) {
            retries = 0;
            if (!announced) showInfo(null);
            announced = true;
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
        int mode = settings.getInt("aspect", 0);
        ViewGroup.LayoutParams p = surface.getLayoutParams();
        if (mode == 2) {
            p.width = w;
            p.height = h;
        } else if (ratio > (float) w / h == (mode == 0)) {   // le zoom remplit l'écran et rogne les bords
            p.width = w;
            p.height = Math.round(w / ratio);
        } else {
            p.width = Math.round(h * ratio);
            p.height = h;
        }
        surface.setLayoutParams(p);
    }

    // ---------------------------------------------------------------- Barre de commandes

    private void bindControls() {
        subtitles = findViewById(R.id.subtitles);
        subtitles.setStyle(new CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
        applySubtitleSize();
        controls = findViewById(R.id.controls);
        seekRow = findViewById(R.id.seek_row);
        title = findViewById(R.id.title);
        detail = findViewById(R.id.detail);
        position = findViewById(R.id.position);
        duration = findViewById(R.id.duration);
        seekBar = findViewById(R.id.seek);
        rew = findViewById(R.id.rew);
        ff = findViewById(R.id.ff);
        playButton = findViewById(R.id.play);
        prevButton = findViewById(R.id.prev);
        nextButton = findViewById(R.id.next);
        subsButton = findViewById(R.id.subs);
        subsOptions = findViewById(R.id.subs_options);
        audioButton = findViewById(R.id.audio);
        aspectButton = findViewById(R.id.aspect);
        speedButton = findViewById(R.id.speed);
        volumeButton = findViewById(R.id.volume);
        stats = findViewById(R.id.stats);
        findViewById(R.id.infos).setOnClickListener(v -> showInfos());
        volumeButton.setOnClickListener(v -> chooseVolume());

        root.setOnClickListener(v -> {
            if (controls.getVisibility() == View.VISIBLE) hideControls();
            else showControls(playButton);
        });
        root.setFocusable(false);
        playButton.setOnClickListener(v -> togglePause());
        rew.setOnClickListener(v -> seekBy(-10000));
        ff.setOnClickListener(v -> seekBy(10000));
        prevButton.setOnClickListener(v -> previous());
        nextButton.setOnClickListener(v -> change(1));
        subsButton.setOnClickListener(v -> toggleSubtitles());
        subsOptions.setOnClickListener(v -> chooseSubtitles());
        audioButton.setOnClickListener(v -> chooseAudio());
        aspectButton.setOnClickListener(v -> {
            settings.edit().putInt("aspect", (settings.getInt("aspect", 0) + 1) % ASPECTS.length).apply();
            fitVideo();
            updateControls();
        });
        speedButton.setOnClickListener(v -> chooseSpeed());
        seekBar.setOnKeyListener((v, key, e) -> {
            boolean left = key == KeyEvent.KEYCODE_DPAD_LEFT, right = key == KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER;
            if (!left && !right && !ok) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (ok) {
                    if (e.getRepeatCount() == 0) togglePause();
                } else seekBy(left ? -step(e) : step(e));
            }
            return true;
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int value, boolean fromUser) {
                if (fromUser && player != null && seekable()) seekTo(player.getDuration() * value / 1000);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
    }

    private void showControls(View focus) {
        if (player == null) return;
        info.setVisibility(View.GONE);
        boolean live = live();
        seekRow.setVisibility(live ? View.GONE : View.VISIBLE);
        rew.setVisibility(live ? View.GONE : View.VISIBLE);
        ff.setVisibility(live ? View.GONE : View.VISIBLE);
        speedButton.setVisibility(live ? View.GONE : View.VISIBLE);
        nextButton.setVisibility(current().kind == Channel.MOVIE ? View.GONE : View.VISIBLE);
        controls.setVisibility(View.VISIBLE);
        updateControls();
        if (focus != null) focus.requestFocus();
        else if (controls.findFocus() == null) playButton.requestFocus();
        // Les sous-titres remontent au-dessus de la barre.
        controls.post(() -> {
            if (controls.getVisibility() == View.VISIBLE)
                subtitles.setTranslationY(-Math.max(0, controls.getHeight() - controls.getPaddingTop()));
        });
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 500);
        keepControls();
    }

    private void hideControls() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(hideControls);
        controls.setVisibility(View.GONE);
        subtitles.setTranslationY(0);
    }

    /** Relance le délai de masquage ; la barre reste affichée en pause ou pendant un choix. */
    private void keepControls() {
        handler.removeCallbacks(hideControls);
        if (controls.getVisibility() == View.VISIBLE && !dialogOpen && player != null && player.getPlayWhenReady())
            handler.postDelayed(hideControls, HIDE_MS);
    }

    /** Ne redessine que ce qui a changé. */
    private static void set(TextView view, CharSequence text) {
        if (!text.toString().contentEquals(view.getText())) view.setText(text);
    }

    private void updateControls() {
        if (player == null) return;
        Channel c = current();
        set(title, (live() ? (MainActivity.playingIndex + 1) + "   " : "") + c.name);
        StringBuilder d = new StringBuilder(live() ? "En direct  ·  " + c.group : c.group);
        int lines = player.getVideoSize().height;
        if (lines > 0) d.append("  ·  ").append(lines).append("p");
        long total = player.getDuration();
        if (!live() && total != C.TIME_UNSET && total > 0) {
            long at = pendingSeek >= 0 ? pendingSeek : player.getCurrentPosition();
            set(position, time(at));
            set(duration, "-" + time(Math.max(0, total - at)));
            seekBar.setProgress((int) (at * 1000 / total));
            seekBar.setSecondaryProgress((int) (player.getBufferedPosition() * 1000 / total));
            long end = System.currentTimeMillis() + (long) ((total - at) / speed);
            d.append("  ·  Durée ").append(time(total)).append("  ·  Fin à ").append(new SimpleDateFormat("HH:mm", Locale.FRANCE).format(new Date(end)));
        }
        set(detail, d);
        playButton.setImageResource(player.getPlayWhenReady() ? R.drawable.ic_pause : R.drawable.ic_play);
        String subs = selectedLabel(C.TRACK_TYPE_TEXT), audio = selectedLabel(C.TRACK_TYPE_AUDIO);
        set(subsButton, "Sous-titres : " + (subs == null ? "non" : "oui"));
        set(audioButton, "Audio" + (audio == null ? "" : " : " + audio));
        set(subsOptions, "Langue et taille");
        set(aspectButton, "Image : " + ASPECTS[settings.getInt("aspect", 0)]);
        set(volumeButton, "Volume : " + settings.getInt("boost", 100) + " %");
        set(speedButton, "Vitesse : " + speedLabel(speed));
    }

    private static String speedLabel(float s) {
        return (s == Math.round(s) ? String.valueOf(Math.round(s)) : String.valueOf(s).replace('.', ',')) + "x";
    }

    // ---------------------------------------------------------------- Sous-titres et audio

    private static final class Track {
        Tracks.Group group;
        int index;
        String label, language;
        boolean selected, captions;
    }

    private List<Track> tracks(int type) {
        List<Track> out = new ArrayList<>();
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                Track t = new Track();
                t.group = g;
                t.index = i;
                t.language = f.language == null || f.language.equals("und") ? null : f.language;
                t.selected = g.isTrackSelected(i);
                t.captions = MimeTypes.APPLICATION_CEA608.equals(f.sampleMimeType)
                        || MimeTypes.APPLICATION_CEA708.equals(f.sampleMimeType);
                String name = t.language == null ? "" : Locale.forLanguageTag(t.language).getDisplayLanguage(Locale.FRENCH);
                if (!name.isEmpty()) name = name.substring(0, 1).toUpperCase(Locale.FRENCH) + name.substring(1);
                else name = t.captions ? "Codés (CC)" : "Piste " + (out.size() + 1);
                t.label = name;
                out.add(t);
            }
        }
        return out;
    }

    private static String fullLabel(Track t) {
        Format f = t.group.getTrackFormat(t.index);
        StringBuilder b = new StringBuilder(t.label);
        if (f.label != null && !f.label.isEmpty() && !f.label.equalsIgnoreCase(t.label)) b.append("  ·  ").append(f.label);
        if (f.channelCount == 6) b.append("  ·  5.1");
        else if (f.channelCount == 8) b.append("  ·  7.1");
        if ((f.selectionFlags & C.SELECTION_FLAG_FORCED) != 0) b.append("  ·  forcés");
        return b.toString();
    }

    private String selectedLabel(int type) {
        for (Track t : tracks(type)) if (t.selected) return t.label;
        return null;
    }

    private boolean subtitlesOn() { return settings.getBoolean("subs", false); }

    private TrackSelectionParameters trackDefaults() {
        return player.getTrackSelectionParameters().buildUpon()
                .clearOverrides()
                .setPreferredAudioLanguage(settings.getString("audioLang", "fr"))
                .setPreferredTextLanguage(settings.getString("subsLang", "fr"))
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesOn())
                .build();
    }

    private void select(Track t, int type) {
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(type, false)
                .setOverrideForType(new TrackSelectionOverride(t.group.getMediaTrackGroup(), t.index))
                .build());
    }

    @Override public void onTracksChanged(Tracks tracks) {
        // Sous-titres demandés mais pas dans la langue préférée : on prend la première piste disponible.
        if (player != null && subtitlesOn() && selectedLabel(C.TRACK_TYPE_TEXT) == null) {
            Track best = null;
            for (Track t : tracks(C.TRACK_TYPE_TEXT)) if (best == null || best.captions && !t.captions) best = t;
            if (best != null) select(best, C.TRACK_TYPE_TEXT);
        }
        if (controls.getVisibility() == View.VISIBLE) updateControls();
    }

    @Override public void onCues(CueGroup group) { subtitles.setCues(group.cues); }

    private void setSubtitles(boolean on) {
        settings.edit().putBoolean("subs", on).apply();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on).build());
        if (!on) subtitles.setCues(new ArrayList<>());
    }

    private void toggleSubtitles() {
        if (tracks(C.TRACK_TYPE_TEXT).isEmpty()) {
            toast("Cette vidéo ne contient pas de sous-titres");
            return;
        }
        setSubtitles(!subtitlesOn());
        updateControls();
    }

    private void chooseSubtitles() {
        final List<Track> tracks = tracks(C.TRACK_TYPE_TEXT);
        List<String> labels = new ArrayList<>();
        int checked = -1;
        for (Track t : tracks) {
            if (t.selected) checked = labels.size();
            labels.add(fullLabel(t));
        }
        labels.add("Taille du texte : " + SIZES[settings.getInt("subsSize", 1)]);
        choose(tracks.isEmpty() ? "Aucun sous-titre dans cette vidéo" : "Sous-titres", labels, checked, i -> {
            if (i == tracks.size()) {
                chooseSubtitleSize();
                return;
            }
            Track t = tracks.get(i);
            settings.edit().putBoolean("subs", true).apply();
            if (t.language != null) settings.edit().putString("subsLang", t.language).apply();
            select(t, C.TRACK_TYPE_TEXT);
        });
    }

    private void chooseSubtitleSize() {
        choose("Taille des sous-titres", Arrays.asList(SIZES), settings.getInt("subsSize", 1), i -> {
            settings.edit().putInt("subsSize", i).apply();
            applySubtitleSize();
        });
    }

    private void applySubtitleSize() {
        subtitles.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * SIZE_FACTORS[settings.getInt("subsSize", 1)]);
    }

    private void chooseAudio() {
        final List<Track> tracks = tracks(C.TRACK_TYPE_AUDIO);
        if (tracks.isEmpty()) {
            toast("Aucune piste audio lisible");
            return;
        }
        List<String> labels = new ArrayList<>();
        int checked = -1;
        for (Track t : tracks) {
            if (t.selected) checked = labels.size();
            labels.add(fullLabel(t));
        }
        choose("Piste audio", labels, checked, i -> {
            Track t = tracks.get(i);
            if (t.language != null) settings.edit().putString("audioLang", t.language).apply();
            select(t, C.TRACK_TYPE_AUDIO);
        });
    }

    private void chooseSpeed() {
        List<String> labels = new ArrayList<>();
        int checked = 2;
        for (int i = 0; i < SPEEDS.length; i++) {
            labels.add(SPEEDS[i] == 1f ? "Normale" : speedLabel(SPEEDS[i]));
            if (SPEEDS[i] == speed) checked = i;
        }
        choose("Vitesse de lecture", labels, checked, i -> {
            speed = SPEEDS[i];
            player.setPlaybackSpeed(speed);
        });
    }

    private interface Choice { void pick(int index); }

    private void choose(String heading, List<String> labels, int checked, Choice choice) {
        dialogOpen = true;
        keepControls();
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(heading)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, i) -> {
                    d.dismiss();
                    if (player != null) choice.pick(i);
                    updateControls();
                })
                .create();
        openDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (openDialog != d) return;      // un second choix (la taille) a pris le relais
            openDialog = null;
            dialogOpen = false;
            keepControls();
        });
        dialog.show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------------------------------------------------------------- Télécommande

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        keepControls();
        int key = event.getKeyCode();
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER;
        if (ok && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (controls != null && controls.getVisibility() == View.VISIBLE) hideControls();
        else super.onBackPressed();
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (player == null) return super.onKeyDown(key, event);
        boolean first = event.getRepeatCount() == 0;
        switch (key) {
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (first) change(1);
                return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (first) change(-1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                if (first) previous();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (first) togglePause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                setPlaying(true);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                setPlaying(false);
                return true;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                finish();
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seekBy(-step(event));
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekBy(step(event));
                return true;
            case KeyEvent.KEYCODE_CAPTIONS:
                if (first) toggleSubtitles();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (first) showControls(subsButton);
                return true;
            default:
        }
        // Barre affichée : les flèches servent à s'y déplacer.
        if (controls.getVisibility() == View.VISIBLE) return super.onKeyDown(key, event);
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!first) return true;
                if (live()) zap(key == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
                else if (player.getPlayerError() != null) change(key == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
                else showControls(playButton);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (player.getPlayerError() != null) togglePause();
                else {
                    if (!live()) togglePause();
                    showControls(playButton);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (live()) showControls(playButton);
                else {
                    showControls(seekBar);
                    seekBy(key == KeyEvent.KEYCODE_DPAD_LEFT ? -step(event) : step(event));
                }
                return true;
            default:
                return super.onKeyDown(key, event);
        }
    }

    /** Chaîne ou épisode voisin ; sans effet pendant un film. */
    private void change(int step) {
        int next = MainActivity.playingIndex + step;
        if (live()) zap(step);
        else if (current().kind == Channel.SERIES && next >= 0 && next < list.size()) zap(step);
        else if (current().kind == Channel.SERIES) toast(step > 0 ? "C'est le dernier épisode" : "C'est le premier épisode");
    }

    /** Comme sur un lecteur classique : retour au début, ou élément précédent si l'on y est déjà. */
    private void previous() {
        if (live()) zap(-1);
        else if (current().kind == Channel.SERIES && MainActivity.playingIndex > 0 && player.getCurrentPosition() < 10000) zap(-1);
        else {
            pendingSeek = -1;
            handler.removeCallbacks(commitSeek);
            lastSeek = System.currentTimeMillis();
            player.seekTo(0);
            updateControls();
        }
    }

    private void togglePause() {
        if (player.getPlayerError() != null) {
            savePosition();
            play();
        } else setPlaying(!player.getPlayWhenReady());
    }

    private void setPlaying(boolean playing) {
        if (waitingScreen) {                  // l'utilisateur a repris la main pendant le changement d'écran
            waitingScreen = false;
            handler.removeCallbacks(screenReady);
        }
        if (playing == player.getPlayWhenReady()) return;
        if (!playing) {
            pausedAt = System.currentTimeMillis();
            player.pause();
            showControls(null);
        } else if (live() && System.currentTimeMillis() - pausedAt > 10000) {
            start();                          // après une longue pause, on revient au direct
        } else player.play();
        root.setKeepScreenOn(playing);
        updateControls();
        keepControls();
    }

    /** Touche maintenue : on avance de plus en plus vite. */
    private static long step(KeyEvent e) {
        int n = e.getRepeatCount();
        return n > 30 ? 60000 : n > 8 ? 30000 : 10000;
    }

    private boolean seekable() {
        return !live() && player.isCurrentMediaItemSeekable() && player.getDuration() != C.TIME_UNSET;
    }

    private void seekBy(long delta) {
        if (!seekable()) return;
        if (controls.getVisibility() != View.VISIBLE) showControls(seekBar);
        seekTo((pendingSeek >= 0 ? pendingSeek : player.getCurrentPosition()) + delta);
    }

    /** Le curseur suit tout de suite ; la vidéo ne saute qu'une fois la touche relâchée. */
    private void seekTo(long target) {
        pendingSeek = Math.max(0, Math.min(player.getDuration() - 2000, target));
        handler.removeCallbacks(commitSeek);
        handler.postDelayed(commitSeek, 400);
        updateControls();
    }

    private void commitSeek() {
        handler.removeCallbacks(commitSeek);
        if (player != null && pendingSeek >= 0) {
            lastSeek = System.currentTimeMillis();
            player.seekTo(pendingSeek);
        }
        pendingSeek = -1;
    }
}
