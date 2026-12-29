package app.lecteurm3u;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    /** Liste et position partagées avec le lecteur (évite de copier des milliers de chaînes). */
    static List<Channel> playing = new ArrayList<>();
    static int playingIndex;

    private static final long MAX_AGE_MS = 12 * 3600 * 1000L;
    private static final String ALL = "Toutes les chaînes", FAVORITES = "★ Favoris";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private File cache;

    private View setup, browser, progress, empty;
    private EditText urlField, search;
    private ListView groupList, channelList;
    private TextView status;

    private List<Channel> all = new ArrayList<>();
    private final Map<String, List<Channel>> byGroup = new LinkedHashMap<>();
    private final List<String> groups = new ArrayList<>();
    private List<Channel> shown = new ArrayList<>();
    private String group = ALL;
    private Set<String> favorites;
    private boolean loading, returning;

    private final BaseAdapter groupAdapter = new Rows() {
        @Override public int getCount() { return groups.size(); }
        @Override void bind(TextView t, int i) {
            String g = groups.get(i);
            t.setText(g + "  (" + channelsOf(g).size() + ")");
            t.setTextColor(getColorCompat(g.equals(group) ? R.color.accent : R.color.text));
        }
    };

    private final BaseAdapter channelAdapter = new Rows() {
        @Override public int getCount() { return shown.size(); }
        @Override void bind(TextView t, int i) {
            Channel c = shown.get(i);
            t.setText((i + 1) + "   " + c.name + (favorites.contains(c.url) ? "   ★" : ""));
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        cache = new File(getFilesDir(), "liste.m3u");
        favorites = new HashSet<>(prefs.getStringSet("favorites", new HashSet<String>()));

        setup = findViewById(R.id.setup);
        browser = findViewById(R.id.browser);
        progress = findViewById(R.id.progress);
        empty = findViewById(R.id.empty);
        urlField = findViewById(R.id.url);
        search = findViewById(R.id.search);
        groupList = findViewById(R.id.groups);
        channelList = findViewById(R.id.channels);
        status = findViewById(R.id.status);

        groupList.setAdapter(groupAdapter);
        channelList.setAdapter(channelAdapter);

        findViewById(R.id.load).setOnClickListener(v -> submitUrl());
        findViewById(R.id.refresh).setOnClickListener(v -> load(savedUrl(), false));
        findViewById(R.id.change).setOnClickListener(v -> showSetup());

        groupList.setOnItemClickListener((p, v, i, id) -> {
            group = groups.get(i);
            search.setText("");
            showChannels();
            groupAdapter.notifyDataSetChanged();
            channelList.setSelection(0);
            if (!shown.isEmpty()) channelList.requestFocus();
        });
        channelList.setOnItemClickListener((p, v, i, id) -> {
            playing = shown;
            playingIndex = i;
            returning = true;
            startActivity(new Intent(this, PlayerActivity.class));
        });
        channelList.setOnItemLongClickListener((p, v, i, id) -> {
            toggleFavorite(shown.get(i));
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { showChannels(); }
        });

        if (savedUrl().isEmpty()) showSetup();
        else load(savedUrl(), true);
    }

    @Override protected void onResume() {
        super.onResume();
        if (returning) {                               // retour du lecteur : on se replace sur la chaîne
            returning = false;
            if (playing == shown && playingIndex < shown.size()) {
                channelList.requestFocus();
                channelList.setSelection(playingIndex);
            }
        }
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (setup.getVisibility() == View.VISIBLE && !all.isEmpty()) showBrowser();
        else if (browser.getVisibility() == View.VISIBLE && channelList.hasFocus()) groupList.requestFocus();
        else super.onBackPressed();
    }

    private String savedUrl() { return prefs.getString("url", ""); }

    private void showSetup() {
        browser.setVisibility(View.GONE);
        setup.setVisibility(View.VISIBLE);
        if (urlField.length() == 0) urlField.setText(savedUrl());
        urlField.requestFocus();
    }

    private void showBrowser() {
        setup.setVisibility(View.GONE);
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
                        runOnUiThread(() -> display(cached));
                    }
                } catch (Exception ignored) { /* cache illisible : on retélécharge */ }
            }
            String error = null;
            if (!displayed || stale) {
                try {
                    List<Channel> fresh = Playlist.download(url, cache);
                    prefs.edit().putString("url", url).apply();
                    runOnUiThread(() -> display(fresh));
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
                    if (all.isEmpty()) showSetup();
                }
            });
        });
    }

    private static String describe(Exception e) {
        if (e instanceof UnknownHostException) return "serveur introuvable, vérifiez l'adresse et la connexion";
        if (e instanceof SocketTimeoutException) return "le serveur ne répond pas";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private void display(List<Channel> list) {
        if (isFinishing()) return;
        all = list;
        byGroup.clear();
        for (Channel c : list) {
            List<Channel> l = byGroup.get(c.group);
            if (l == null) byGroup.put(c.group, l = new ArrayList<>());
            l.add(c);
        }
        rebuildGroups();
        if (!groups.contains(group)) group = ALL;
        showChannels();
        groupAdapter.notifyDataSetChanged();
        status.setText(list.size() + " chaînes  ·  OK : regarder  ·  OK maintenu : ajouter ou retirer des favoris");
        if (browser.getVisibility() != View.VISIBLE) showBrowser();
    }

    private void rebuildGroups() {
        groups.clear();
        groups.add(ALL);
        groups.add(FAVORITES);
        groups.addAll(byGroup.keySet());
        refreshFavorites();
    }

    private List<Channel> favoriteChannels = new ArrayList<>();

    private void refreshFavorites() {
        favoriteChannels = new ArrayList<>();
        for (Channel c : all) if (favorites.contains(c.url)) favoriteChannels.add(c);
    }

    private List<Channel> channelsOf(String g) {
        if (g.equals(ALL)) return all;
        if (g.equals(FAVORITES)) return favoriteChannels;
        List<Channel> l = byGroup.get(g);
        return l == null ? new ArrayList<Channel>() : l;
    }

    /** Une recherche porte sur toutes les chaînes ; sinon on affiche la catégorie choisie. */
    private void showChannels() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            shown = channelsOf(group);
        } else {
            List<Channel> found = new ArrayList<>();
            for (Channel c : all) if (c.name.toLowerCase(Locale.ROOT).contains(q)) found.add(c);
            shown = found;
        }
        channelAdapter.notifyDataSetChanged();
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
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
