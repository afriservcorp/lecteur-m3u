package app.lecteurm3u;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    /** Liste et position partagées avec le lecteur (évite de copier des milliers de chaînes). */
    static List<Channel> playing = new ArrayList<>();
    static int playingIndex;
    static Channel playingShow;

    private static final long MAX_AGE_MS = 12 * 3600 * 1000L;
    private static final String ALL = "\u0001all", FAVORITES = "\u0001fav", STARTED = "\u0001started";
    private static final String[] ALL_LABELS = {"Toutes les chaînes", "Tous les films", "Toutes les séries"};
    /** Tris proposés par onglet, avec leur libellé complet puis celui du bouton. */
    private static final int[][] SORTS = {
            {Sorter.LIST, Sorter.TITLE},
            {Sorter.LIST, Sorter.ADDED, Sorter.RELEASED, Sorter.RATING, Sorter.TITLE},
            {Sorter.LIST, Sorter.ADDED, Sorter.RELEASED, Sorter.RATING, Sorter.TITLE}};
    private static final String[] SORT_LABELS = {"Ordre du fournisseur", "Ajoutés récemment",
            "Date de sortie (récents d'abord)", "Mieux notés", "Titre (A à Z)"};
    private static final String[] SORT_SHORT = {"Liste", "Ajout", "Sortie", "Note", "A-Z"};
    private static final String[] TAB_LABELS = {"Direct", "Films", "Séries"};
    private static final String[] NOUNS = {" chaînes", " films", " séries"};

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService episodesIo = Executors.newSingleThreadExecutor();
    private final Button[] tabs = new Button[3], cards = new Button[3];
    private int kind = Channel.LIVE;
    private final Map<List<Channel>, List<Channel>> sorted = new IdentityHashMap<>();
    private Button sortButton, resumeButton;
    private Progress progressStore;
    private List<Channel> started = new ArrayList<>();
    private Channel resumeItem;        // dernier film ou dernière série regardés
    private Channel openShow;          // série dont on affiche les épisodes
    private int showRequest;           // ignore la réponse d'une série qu'on a quittée
    private SharedPreferences prefs;
    private File cache;

    private View setup, home, browser, progress;
    private EditText urlField, search;
    private ListView groupList, channelList;
    private TextView status, empty;

    private Catalog catalog = new Catalog(new ArrayList<Channel>());
    private final List<String> groups = new ArrayList<>();
    private List<Channel> shown = new ArrayList<>();
    private String group = ALL;
    private Set<String> favorites;
    private boolean loading, returning;

    private final BaseAdapter groupAdapter = new Rows() {
        @Override public int getCount() { return groups.size(); }
        @Override void bind(TextView t, int i) {
            String g = groups.get(i);
            t.setText((g.equals(ALL) ? ALL_LABELS[kind] : g.equals(FAVORITES) ? "♥ Favoris" : g.equals(STARTED) ? "► En cours" : g) + "  (" + channelsOf(g).size() + ")");
            t.setTextColor(getColorCompat(g.equals(group) ? R.color.accent : R.color.text));
        }
    };

    private final BaseAdapter channelAdapter = new Rows() {
        @Override public int getCount() { return shown.size(); }
        @Override void bind(TextView t, int i) {
            Channel c = shown.get(i);
            t.setText(title(c, i, t));
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        cache = new File(getFilesDir(), "liste3.m3u");
        new File(getFilesDir(), "liste2.m3u").delete();  // cache de la version 1.3, sans notes ni dates
        new File(getFilesDir(), "liste.m3u").delete();   // cache de la version 1.1, sans films ni séries
        favorites = new HashSet<>(prefs.getStringSet("favorites", new HashSet<String>()));

        setup = findViewById(R.id.setup);
        home = findViewById(R.id.home);
        browser = findViewById(R.id.browser);
        progress = findViewById(R.id.progress);
        empty = findViewById(R.id.empty);
        urlField = findViewById(R.id.url);
        search = findViewById(R.id.search);
        groupList = findViewById(R.id.groups);
        channelList = findViewById(R.id.channels);
        status = findViewById(R.id.status);

        int[] ids = {R.id.tab_live, R.id.tab_movies, R.id.tab_series};
        int[] cardIds = {R.id.card_live, R.id.card_movies, R.id.card_series};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            cards[i] = findViewById(cardIds[i]);
            cards[i].setOnClickListener(v -> openSection(k));
            tabs[i] = findViewById(ids[i]);
            tabs[i].setOnClickListener(v -> openTab(k));
        }
        tabs[kind].setSelected(true);
        groupList.setAdapter(groupAdapter);
        channelList.setAdapter(channelAdapter);

        findViewById(R.id.load).setOnClickListener(v -> submitUrl());
        findViewById(R.id.refresh).setOnClickListener(v -> load(savedUrl(), false));
        findViewById(R.id.change).setOnClickListener(v -> showSetup());
        progressStore = Progress.get(this);
        resumeButton = findViewById(R.id.home_resume);
        resumeButton.setOnClickListener(v -> resumeLast());
        sortButton = findViewById(R.id.sort);
        sortButton.setOnClickListener(v -> chooseSort());
        findViewById(R.id.home_refresh).setOnClickListener(v -> load(savedUrl(), false));
        findViewById(R.id.home_change).setOnClickListener(v -> showSetup());
        labelCards();

        groupList.setOnItemClickListener((p, v, i, id) -> {
            group = groups.get(i);
            search.setText("");
            showChannels();
            groupAdapter.notifyDataSetChanged();
            channelList.setSelection(0);
            if (!shown.isEmpty()) channelList.requestFocus();
        });
        channelList.setOnItemClickListener((p, v, i, id) -> {
            if (shown.get(i).kind == Channel.SERIES && openShow == null) {
                openEpisodes(shown.get(i));
                return;
            }
            watch(i, false);
        });
        channelList.setOnItemLongClickListener((p, v, i, id) -> {
            if (openShow == null) toggleFavorite(shown.get(i));
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { showChannels(); }
        });

        if (savedUrl().isEmpty()) showSetup();
        else {
            showHome();
            load(savedUrl(), true);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (returning) {                               // retour du lecteur : on se replace sur la chaîne
            returning = false;
            final Channel last = playingIndex < playing.size() ? playing.get(playingIndex) : null;
            labelResume();
            rebuildGroups();
            if (openShow == null && group.equals(STARTED)) {      // la liste « En cours » a pu changer
                showChannels();
                int at = shown.indexOf(last);
                channelList.requestFocus();
                channelList.setSelection(Math.max(0, at));
            }
            channelAdapter.notifyDataSetChanged();
            if (playing == shown && playingIndex < shown.size()) {
                channelList.requestFocus();
                channelList.setSelection(playingIndex);
            }
        }
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        episodesIo.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (setup.getVisibility() == View.VISIBLE && catalog.size > 0) showHome();
        else if (openShow != null) closeEpisodes();
        else if (browser.getVisibility() == View.VISIBLE && channelList.hasFocus()) groupList.requestFocus();
        else if (browser.getVisibility() == View.VISIBLE) showHome();
        else super.onBackPressed();
    }

    private String savedUrl() { return prefs.getString("url", ""); }

    private void showSetup() {
        home.setVisibility(View.GONE);
        browser.setVisibility(View.GONE);
        setup.setVisibility(View.VISIBLE);
        if (urlField.length() == 0) urlField.setText(savedUrl());
        urlField.requestFocus();
    }

    /** Premier écran : le logo et les trois dossiers Direct, Films et Séries. */
    private void showHome() {
        setup.setVisibility(View.GONE);
        browser.setVisibility(View.GONE);
        home.setVisibility(View.VISIBLE);
        cards[kind].requestFocus();
    }

    private void labelCards() {
        for (int i = 0; i < 3; i++) {
            String count = catalog.size == 0 ? "" : "\n" + catalog.all.get(i).size() + NOUNS[i];
            SpannableString label = new SpannableString(TAB_LABELS[i] + count);
            label.setSpan(new RelativeSizeSpan(1.9f), 0, TAB_LABELS[i].length(), 0);
            cards[i].setText(label);
        }
    }

    private void openSection(int k) {
        if (catalog.size == 0) {
            toast(loading ? "Chargement de la liste en cours, patientez" : "Aucune liste chargée");
            return;
        }
        openTab(k);
        showBrowser();
    }

    private void showBrowser() {
        setup.setVisibility(View.GONE);
        home.setVisibility(View.GONE);
        browser.setVisibility(View.VISIBLE);
        if (shown.isEmpty()) groupList.requestFocus();
        else channelList.requestFocus();
    }

    private void submitUrl() {
        String url = urlField.getText().toString().trim();
        if (url.isEmpty()) return;
        if (!url.contains("://")) url = "http://" + url;
        String low = url.toLowerCase(Locale.ROOT);
        if (!low.startsWith("http://") && !low.startsWith("https://")) {
            toast("L'adresse doit commencer par http:// ou https://");
            return;
        }
        urlField.setText(url);
        load(url, false);
    }

    /** useCache : affiche d'abord la dernière liste connue, puis l'actualise si elle est ancienne. */
    private void load(final String url, final boolean useCache) {
        if (loading) {
            toast("Chargement déjà en cours, patientez");
            return;
        }
        loading = true;
        progress.setVisibility(View.VISIBLE);
        io.execute(() -> {
            boolean displayed = false;
            boolean stale = System.currentTimeMillis() - cache.lastModified() > MAX_AGE_MS;
            if (useCache && cache.exists()) {
                try {
                    List<Channel> cached = Playlist.readCache(cache, url);
                    if (!cached.isEmpty()) {
                        displayed = true;
                        final Catalog c = new Catalog(cached);
                        runOnUiThread(() -> display(c));
                    }
                } catch (Exception ignored) { /* cache illisible : on retélécharge */ }
            }
            String error = null;
            if (!displayed || stale) {
                try {
                    Playlist.Result fresh = Playlist.download(url, cache);
                    final Catalog c = new Catalog(fresh.list);
                    prefs.edit().putString("url", url).apply();
                    runOnUiThread(() -> {
                        display(c);
                        if (fresh.warning != null) toast(fresh.warning);
                    });
                } catch (Exception e) {
                    error = describe(e);
                }
            }
            final String message = error;
            runOnUiThread(() -> {
                loading = false;
                progress.setVisibility(View.GONE);
                if (message != null) {
                    toast("Chargement impossible : " + message);
                    if (catalog.size == 0) showSetup();
                }
            });
        });
    }

    private static String describe(Exception e) {
        if (e instanceof UnknownHostException) return "serveur introuvable, vérifiez l'adresse et la connexion";
        if (e instanceof SocketTimeoutException) return "le serveur ne répond pas";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private void display(Catalog c) {
        if (isFinishing()) return;
        catalog = c;
        sorted.clear();
        labelCards();
        labelResume();
        labelSort();
        rebuildGroups();
        if (openShow == null) showChannels();
        if (setup.getVisibility() == View.VISIBLE) showHome();
    }

    private void openTab(int k) {
        kind = k;
        group = ALL;
        for (int i = 0; i < 3; i++) tabs[i].setSelected(i == k);
        openShow = null;
        showRequest++;
        search.setText("");
        labelSort();
        rebuildGroups();
        showChannels();
        groupList.setSelection(0);
        channelList.setSelection(0);
    }

    private void rebuildGroups() {
        groups.clear();
        groups.add(ALL);
        groups.add(FAVORITES);
        started = kind == Channel.LIVE ? new ArrayList<Channel>() : progressStore.started(catalog.all.get(kind));
        if (!started.isEmpty()) groups.add(STARTED);
        groups.addAll(catalog.groups.get(kind).keySet());
        if (!groups.contains(group)) group = ALL;
        refreshFavorites();
        groupAdapter.notifyDataSetChanged();
    }

    private void watch(int index, boolean resume) {
        playing = shown;
        playingIndex = index;
        playingShow = openShow;
        returning = true;
        startActivity(new Intent(this, PlayerActivity.class).putExtra("resume", resume));
    }

    /** Raccourci de l'accueil : reprend directement le dernier film ou épisode. */
    private void labelResume() {
        List<Channel> movies = progressStore.started(catalog.all.get(Channel.MOVIE));
        List<Channel> shows = progressStore.started(catalog.all.get(Channel.SERIES));
        Channel m = movies.isEmpty() ? null : movies.get(0), s = shows.isEmpty() ? null : shows.get(0);
        resumeItem = m == null ? s : s == null ? m
                : progressStore.of(m).when >= progressStore.of(s).when ? m : s;
        resumeButton.setVisibility(resumeItem == null ? View.GONE : View.VISIBLE);
        if (resumeItem != null) resumeButton.setText("►  Reprendre : " + resumeItem.name + progressLabel(resumeItem));
    }

    private void resumeLast() {
        Channel c = resumeItem;
        if (c == null) return;
        openTab(c.kind);
        group = STARTED;
        showChannels();
        groupAdapter.notifyDataSetChanged();
        showBrowser();
        int at = shown.indexOf(c);
        if (at < 0) return;
        if (c.kind == Channel.SERIES) openEpisodes(c, true);
        else watch(at, true);
    }

    private String progressLabel(Channel c) {
        Progress.Entry e = progressStore.of(c);
        if (e == null) return "";
        if (e.label != null) {
            Matcher m = EPISODE_CODE.matcher(e.label);
            return m.find() ? "   ► " + m.group() : "   ► en cours";
        }
        return e.done() ? "   ✓ vu" : e.duration > 0 ? "   ► " + e.percent() + " %" : "   ► en cours";
    }

    private static final Pattern EPISODE_CODE =
            Pattern.compile("\\bS\\d{1,2}[\\s.\\-]*E\\d{1,4}|\\b\\d{1,2}x\\d{2,3}", Pattern.CASE_INSENSITIVE);

    /** Épisode à proposer : le dernier ouvert ou, s'il est terminé, le suivant. */
    private int nextEpisode(Channel show, List<Channel> episodes) {
        Progress.Entry last = progressStore.of(show);
        if (last == null || last.episode == null) return -1;
        for (int i = 0; i < episodes.size(); i++) {
            if (!Progress.key(episodes.get(i)).equals(last.episode)) continue;
            Progress.Entry e = progressStore.of(episodes.get(i));
            return e != null && e.done() && i + 1 < episodes.size() ? i + 1 : i;
        }
        return -1;
    }

    private void openEpisodes(Channel show) { openEpisodes(show, false); }

    private void openEpisodes(final Channel show, final boolean play) {
        if (show.episodes != null) {
            showEpisodes(show, show.episodes, play);
            return;
        }
        final int request = ++showRequest;
        progress.setVisibility(View.VISIBLE);
        episodesIo.execute(() -> {
            List<Channel> found = Collections.emptyList();
            String error = null;
            try {
                found = Xtream.episodes(show, new File(getCacheDir(), "episodes.json"));
                if (found.isEmpty()) error = "aucun épisode disponible";
            } catch (Exception e) {
                error = describe(e);
            }
            final List<Channel> list = found;
            final String message = error;
            runOnUiThread(() -> {
                if (!loading) progress.setVisibility(View.GONE);
                if (request != showRequest || isFinishing()) return;
                if (message != null) toast(show.name + " : " + message);
                else showEpisodes(show, list, play);
            });
        });
    }

    private void showEpisodes(Channel show, List<Channel> episodes, boolean play) {
        int next = nextEpisode(show, episodes);
        openShow = show;
        shown = episodes;
        channelAdapter.notifyDataSetChanged();
        channelList.requestFocus();
        channelList.setSelection(Math.max(0, next));
        if (play && next >= 0) watch(next, true);
        status.setText(show.name + "  ·  " + episodes.size() + " épisodes  ·  Retour : liste des séries");
    }

    private void closeEpisodes() {
        Channel show = openShow;
        showChannels();
        int at = shown.indexOf(show);
        if (shown.isEmpty()) groupList.requestFocus();
        else {
            channelList.requestFocus();
            channelList.setSelection(Math.max(0, at));
        }
    }

    private List<Channel> favoriteChannels = new ArrayList<>();

    private void refreshFavorites() {
        favoriteChannels = new ArrayList<>();
        for (Channel c : sort(catalog.all.get(kind))) if (favorites.contains(c.url)) favoriteChannels.add(c);
    }

    private List<Channel> channelsOf(String g) {
        if (g.equals(ALL)) return catalog.all.get(kind);
        if (g.equals(FAVORITES)) return favoriteChannels;
        if (g.equals(STARTED)) return started;
        List<Channel> l = catalog.groups.get(kind).get(g);
        return l == null ? new ArrayList<Channel>() : l;
    }

    /** Une recherche porte sur tout l'onglet ; sinon on affiche la catégorie choisie. */
    private void showChannels() {
        openShow = null;
        showRequest++;
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            shown = group.equals(FAVORITES) ? favoriteChannels : group.equals(STARTED) ? started : sort(channelsOf(group));
        } else {
            List<Channel> found = new ArrayList<>();
            for (Channel c : sort(catalog.all.get(kind))) if (c.name.toLowerCase(Locale.ROOT).contains(q)) found.add(c);
            shown = found;
        }
        channelAdapter.notifyDataSetChanged();
        status.setText(catalog.all.get(kind).size() + NOUNS[kind]
                + "  ·  OK : ouvrir  ·  OK maintenu : ajouter ou retirer des favoris");
        empty.setText(catalog.all.get(kind).isEmpty() ? "Cette liste ne contient pas de" + NOUNS[kind] : getString(R.string.empty));
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private int sortMode() { return prefs.getInt("sort" + kind, Sorter.LIST); }

    private List<Channel> sort(List<Channel> source) {
        List<Channel> s = sorted.get(source);
        if (s == null) sorted.put(source, s = Sorter.sort(source, sortMode()));
        return s;
    }

    private void labelSort() { sortButton.setText("Tri : " + SORT_SHORT[sortMode()]); }

    private void chooseSort() {
        final int[] modes = SORTS[kind];
        String[] labels = new String[modes.length];
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            labels[i] = SORT_LABELS[modes[i]];
            if (modes[i] == sortMode()) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Trier " + (kind == Channel.LIVE ? "les chaînes" : kind == Channel.MOVIE ? "les films" : "les séries"))
                .setSingleChoiceItems(labels, checked, (dialog, i) -> {
                    dialog.dismiss();
                    applySort(modes[i]);
                })
                .show();
    }

    private void applySort(int mode) {
        if (!Sorter.hasData(catalog.all.get(kind), mode)) {
            toast("Votre fournisseur ne transmet pas cette information");
            return;
        }
        prefs.edit().putInt("sort" + kind, mode).apply();
        sorted.clear();
        labelSort();
        refreshFavorites();
        showChannels();
        channelList.setSelection(0);
        if (!shown.isEmpty()) channelList.requestFocus();
    }

    /** Titre, puis année si elle n'y figure pas, puis note : la fin reste visible même si le titre est long. */
    private CharSequence title(Channel c, int i, TextView row) {
        String name = (c.kind == Channel.LIVE ? (i + 1) + "   " : "") + c.name;
        SpannableStringBuilder end = new SpannableStringBuilder();
        if (openShow == null) {
            int year = c.released / 10000;
            if (year > 0 && !c.name.contains(String.valueOf(year))) colored(end, "  " + year, R.color.muted);
            if (c.rating > 0) colored(end, "   ★ " + String.format(Locale.FRANCE, "%.1f", c.rating),
                    c.rating >= 7 ? R.color.good : c.rating >= 5 ? R.color.accent : R.color.low);
            if (favorites.contains(c.url)) colored(end, "   ♥", R.color.low);
        }
        String seen = progressLabel(c);
        if (!seen.isEmpty()) colored(end, seen, seen.endsWith("vu") ? R.color.muted : R.color.accent);
        int width = channelList.getWidth() - row.getPaddingLeft() - row.getPaddingRight();
        CharSequence start = width <= 0 ? name : TextUtils.ellipsize(name, row.getPaint(),
                width - row.getPaint().measureText(end.toString()) - 4, TextUtils.TruncateAt.END);
        return new SpannableStringBuilder(start).append(end);
    }

    private void colored(SpannableStringBuilder b, String text, int color) {
        int from = b.length();
        b.append(text);
        b.setSpan(new ForegroundColorSpan(getColorCompat(color)), from, b.length(), 0);
    }

    private void toggleFavorite(Channel c) {
        if (!favorites.remove(c.url)) favorites.add(c.url);
        prefs.edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
        refreshFavorites();
        showChannels();
        groupAdapter.notifyDataSetChanged();
        if (shown.isEmpty()) groupList.requestFocus();
    }

    @SuppressWarnings("deprecation")
    private int getColorCompat(int id) { return getResources().getColor(id); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private abstract class Rows extends BaseAdapter {
        abstract void bind(TextView t, int i);
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) {
            TextView t = (TextView) (old != null ? old : getLayoutInflater().inflate(R.layout.row, parent, false));
            bind(t, i);
            return t;
        }
    }
}
