package br.jeangame.musica750lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_PICK_AUDIO = 750;
    private static final int REQ_EXPORT = 751;
    private static final int REQ_NOTIF = 752;
    private static final int REQ_MEDIA = 753;
    private static final int REQ_MIGRATION_MEDIA = 754;
    private static final String FAVORITES_ID = "pl_favorites";
    private static final String STUDIO_ID = "pl_studio";

    static class Track {
        String id, title, artist, album, fileName;
        String sourceUri = "", sourceName = "";
        long durationMs, addedAt, sourceSize;
        int playCount;
        boolean demo;
        boolean internalCopy;
        boolean migrationChecked;
    }

    static class Playlist {
        String id, name;
        List<String> trackIds = new ArrayList<>();
        boolean system;
    }

    private final List<Track> tracks = new ArrayList<>();
    private final List<Playlist> playlists = new ArrayList<>();
    private final List<String> history = new ArrayList<>();
    private final List<String> queue = new ArrayList<>();

    private String view = "home";
    private String libraryTab = "songs";
    private String activePlaylistId = null;
    private String currentId = null;
    private String searchQuery = "";
    private boolean playing = false;
    private boolean shield = false;

    private boolean autoplay = true;
    private boolean shuffle = false;
    private boolean lightTheme = false;
    private String colorTheme = "blue"; // white or blue
    private String language = "pt";
    private int repeatMode = 0; // 0 off, 1 one, 2 all
    private float volume = 0.85f;
    private int bass = 0;
    private int treble = 0;
    private boolean migrationPromptedV17 = false;
    private boolean migrationRunning = false;
    private boolean cleanupRunning = false;
    private long lastCleanupAt = 0;

    private FrameLayout content;
    private LinearLayout libraryList;
    private String exportTrackId = null;
    private String miniTrackId = null;
    private boolean miniPlaying = false;
    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (PlaybackService.BROADCAST_STARTED.equals(intent.getAction())) {
                String id = intent.getStringExtra("trackId");
                Track t = trackById(id);
                if (t != null) {
                    t.playCount++;
                    history.remove(t.id);
                    history.add(0, t.id);
                    if (history.size() > 50) history.subList(50, history.size()).clear();
                    saveLibrary();
                }
                currentId = id;
                playing = true;
                render();
            } else if (PlaybackService.BROADCAST_MISSING.equals(intent.getAction())) {
                // v1.8: the service already skipped/stopped silently; just
                // drop the deleted song from the library, no toast.
                String missingId = intent.getStringExtra("trackId");
                if (missingId != null) {
                    Set<String> gone = new HashSet<>();
                    gone.add(missingId);
                    removeTracksSilently(gone, false);
                }
            } else if (PlaybackService.BROADCAST_STATE.equals(intent.getAction())) {
                currentId = intent.getStringExtra("trackId");
                playing = intent.getBooleanExtra("playing", false);
                render();
            }
        }
    };
    private LinearLayout miniBar;
    private LinearLayout navBar;
    private SeekBar playerSeek;
    private TextView playerTime;
    private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if ("player".equals(view)) updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CoverCache.init(this);
        loadLibrary();
        IntentFilter filter = new IntentFilter();
        filter.addAction(PlaybackService.BROADCAST_STATE);
        filter.addAction(PlaybackService.BROADCAST_STARTED);
        filter.addAction(PlaybackService.BROADCAST_MISSING);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(playbackReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(playbackReceiver, filter);
        }
        syncFromService();
        requestNotificationPermission();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg());
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        miniBar = new LinearLayout(this);
        root.addView(miniBar, new LinearLayout.LayoutParams(-1, -2));
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(navBar, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(root);
        render();
        handler.post(ticker);
        handleIncomingIntent(getIntent());
        maybeMigrateInternalCopies(false);
        scheduleCleanup(true);
    }

    @Override protected void onResume() {
        super.onResume();
        String beforeId = currentId;
        boolean beforePlaying = playing;
        syncFromService();
        if (content != null && (!java.util.Objects.equals(beforeId, currentId) || beforePlaying != playing)) {
            render();
        }
        // Returning to the app (e.g. after deleting a song in Files):
        // quietly drop library entries whose original is gone.
        scheduleCleanup(false);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(ticker);
        try { unregisterReceiver(playbackReceiver); } catch (Exception ignored) {}
        // Playback lives in PlaybackService: closing the screen does not stop the music.
        super.onDestroy();
    }

    private void syncFromService() {
        PlaybackService svc = PlaybackService.instance();
        if (svc != null) {
            currentId = svc.currentId();
            playing = svc.isPlaying();
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            } catch (Exception ignored) {}
        }
    }

    @Override public void onBackPressed() {
        if (shield) return;
        if (!"home".equals(view)) { view = "home"; render(); }
        else super.onBackPressed();
    }

    // ---------- colors / ui helpers ----------
    private String tr(String pt, String en, String es) {
        if ("en".equals(language)) return en;
        if ("es".equals(language)) return es;
        return pt;
    }

    private boolean whiteTheme() { return "white".equals(colorTheme); }
    private int bg() { return whiteTheme() ? 0xFFFFFFFF : 0xFF071B3A; }
    private int surface() { return whiteTheme() ? 0xFFF2F7FF : 0xFF0D2B57; }
    private int elevated() { return whiteTheme() ? 0xFFDCEBFF : 0xFF16407A; }
    private int fg() { return whiteTheme() ? 0xFF0B2A52 : 0xFFFFFFFF; }
    private int muted() { return whiteTheme() ? 0xFF55708F : 0xFFB9D2F2; }
    private int accent() { return whiteTheme() ? 0xFF1677FF : 0xFF6FB7FF; }
    private int beige() { return 0xFFD8C7B0; }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold, boolean serif) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(serif ? Typeface.SERIF : Typeface.DEFAULT, Typeface.BOLD);
        else if (serif) t.setTypeface(Typeface.SERIF);
        return t;
    }

    private Button button(String s, int bgColor, int fgColor) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(15);
        b.setBackground(rounded(bgColor, 14));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        return b;
    }

    private LinearLayout column(int pad) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        return l;
    }

    private ScrollView scroll(View child) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(child, new ViewGroup.LayoutParams(-1, -2));
        return s;
    }

    private void addSpace(LinearLayout parent, int h) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(-1, dp(h)));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- rendering ----------
    private void render() {
        content.removeAllViews();
        playerSeek = null; playerTime = null;
        View screen;
        if ("library".equals(view)) screen = libraryScreen();
        else if ("player".equals(view)) screen = playerScreen();
        else if ("profile".equals(view)) screen = profileScreen();
        else if ("settings".equals(view)) screen = settingsScreen();
        else screen = homeScreen();
        content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        renderMini();
        renderNav();
        if (shield) showShield();
        if ("library".equals(view)) scheduleCleanup(false);
    }

    private void renderNav() {
        // Lobby optimization: build the nav buttons once, only recolor on render.
        navBar.setBackgroundColor(bg());
        String[][] items = {{"home", "⌂\n" + tr("Início", "Home", "Inicio")}, {"library", "♫\n" + tr("Biblioteca", "Library", "Biblioteca")}, {"player", "◉\n" + tr("Tocando", "Playing", "Reproduciendo")}, {"profile", "○\n" + tr("Perfil", "Profile", "Perfil")}, {"settings", "⚙\n" + tr("Ajustes", "Settings", "Ajustes")}};
        if (navBar.getChildCount() != items.length) {
            navBar.removeAllViews();
            for (String[] item : items) {
                Button b = button(item[1], bg(), muted());
                b.setTextSize(12);
                b.setTag(item[0]);
                final String target = item[0];
                b.setOnClickListener(v -> {
                    view = target;
                    render();
                    if ("library".equals(target)) scheduleCleanup(true);
                });
                navBar.addView(b, new LinearLayout.LayoutParams(0, -1, 1f));
            }
        }
        for (int i = 0; i < navBar.getChildCount(); i++) {
            Button b = (Button) navBar.getChildAt(i);
            b.setTextColor(view.equals(b.getTag()) ? accent() : muted());
        }
    }

    private void renderMini() {
        Track t = currentTrack();
        if (t == null || "player".equals(view)) {
            miniBar.setVisibility(View.GONE);
            miniTrackId = null;
            return;
        }
        // Skip rebuilding when nothing changed.
        if (miniBar.getVisibility() == View.VISIBLE
                && t.id.equals(miniTrackId) && playing == miniPlaying
                && miniBar.getChildCount() > 0) return;
        miniTrackId = t.id;
        miniPlaying = playing;
        miniBar.removeAllViews();
        miniBar.setVisibility(View.VISIBLE);
        miniBar.setOrientation(LinearLayout.HORIZONTAL);
        miniBar.setGravity(Gravity.CENTER_VERTICAL);
        miniBar.setPadding(dp(14), dp(8), dp(10), dp(8));
        miniBar.setBackground(rounded(elevated(), 0));
        CoverView miniCover = new CoverView(this);
        miniCover.setTrack(t, 96);
        miniCover.setOnClickListener(v -> { view = "player"; render(); });
        LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        coverLp.setMargins(0, 0, dp(10), 0);
        miniBar.addView(miniCover, coverLp);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(t.title, 15, fg(), true, false));
        labels.addView(text(t.artist, 12, muted(), false, false));
        labels.setOnClickListener(v -> { view = "player"; render(); });
        miniBar.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        Button play = button(playing ? "❚❚" : "▶", fg(), bg());
        play.setOnClickListener(v -> togglePlay());
        miniBar.addView(play, new LinearLayout.LayoutParams(dp(56), dp(48)));
    }

    private View homeScreen() {
        LinearLayout page = column(18);

        LinearLayout hero = column(20);
        hero.setBackground(rounded(surface(), 26));
        hero.addView(text("75.0 FM · LITE", 11, accent(), true, false));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(text("Música750", 38, fg(), true, true));
        titleRow.addView(text("  Lite", 15, accent(), true, false));
        hero.addView(titleRow);
        hero.addView(text(tr("Suas músicas, leve e offline.", "Your music, light and offline.", "Tu música, ligera y sin internet."), 14, muted(), false, false));
        addSpace(hero, 14);
        Playlist fav = playlistById(FAVORITES_ID);
        int favCount = fav == null ? 0 : tracksOf(fav).size();
        LinearLayout stats = new LinearLayout(this);
        stats.addView(homeStat(String.valueOf(tracks.size()), tr("músicas", "songs", "canciones")), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(homeStat(String.valueOf(playlists.size()), "playlists"), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(homeStat(String.valueOf(favCount), tr("favoritos", "favorites", "favoritos")), new LinearLayout.LayoutParams(0, -2, 1f));
        hero.addView(stats);
        page.addView(hero);

        Track current = currentTrack();
        List<Track> recents = recentTracks();
        Track continueTrack = current != null ? current : (recents.isEmpty() ? null : recents.get(0));
        if (continueTrack != null) {
            addSpace(page, 16);
            LinearLayout cont = new LinearLayout(this);
            cont.setOrientation(LinearLayout.HORIZONTAL);
            cont.setGravity(Gravity.CENTER_VERTICAL);
            cont.setPadding(dp(14), dp(12), dp(12), dp(12));
            cont.setBackground(rounded(elevated(), 20));
            CoverView cover = new CoverView(this);
            cover.setTrack(continueTrack, 96);
            LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(dp(56), dp(56));
            coverLp.setMargins(0, 0, dp(12), 0);
            cont.addView(cover, coverLp);
            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(tr("Continuar ouvindo", "Continue listening", "Seguir escuchando"), 12, accent(), true, false));
            labels.addView(text(continueTrack.title, 16, fg(), true, false));
            labels.addView(text(continueTrack.artist, 12, muted(), false, false));
            cont.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
            Button play = button(current != null && playing ? "❚❚" : "▶", accent(), 0xFFFFFFFF);
            play.setTextSize(18);
            play.setOnClickListener(v -> {
                if (current != null) togglePlay();
                else playTrack(continueTrack.id, idsOf(tracks));
            });
            cont.addView(play, new LinearLayout.LayoutParams(dp(58), dp(54)));
            cont.setOnClickListener(v -> { view = "player"; render(); });
            page.addView(cont);
        }

        addSpace(page, 16);
        LinearLayout quick1 = new LinearLayout(this);
        Button playAllBtn = button(tr("▶ Tocar tudo", "▶ Play all", "▶ Reproducir todo"), accent(), 0xFFFFFFFF);
        playAllBtn.setOnClickListener(v -> {
            shuffle = false; saveLibrary();
            if (!tracks.isEmpty()) playTrack(tracks.get(0).id, idsOf(tracks));
            else toast(tr("Envie músicas primeiro.", "Add music first.", "Agrega música primero."));
        });
        Button shuffleBtn = button(tr("⇄ Aleatório", "⇄ Shuffle", "⇄ Aleatorio"), elevated(), fg());
        shuffleBtn.setOnClickListener(v -> {
            if (tracks.isEmpty()) { toast(tr("Envie músicas primeiro.", "Add music first.", "Agrega música primero.")); return; }
            shuffle = true; saveLibrary();
            Track pick = tracks.get(new java.util.Random().nextInt(tracks.size()));
            playTrack(pick.id, idsOf(tracks));
        });
        quick1.addView(playAllBtn, quickLp(true));
        quick1.addView(shuffleBtn, quickLp(false));
        page.addView(quick1);
        addSpace(page, 8);
        LinearLayout quick2 = new LinearLayout(this);
        Button favBtn = button(tr("♥ Favoritos", "♥ Favorites", "♥ Favoritos"), elevated(), fg());
        favBtn.setOnClickListener(v -> {
            view = "library"; libraryTab = "playlists"; activePlaylistId = FAVORITES_ID; render();
        });
        Button libBtn = button(tr("♫ Biblioteca", "♫ Library", "♫ Biblioteca"), elevated(), fg());
        libBtn.setOnClickListener(v -> { view = "library"; libraryTab = "songs"; activePlaylistId = null; render(); });
        quick2.addView(favBtn, quickLp(true));
        quick2.addView(libBtn, quickLp(false));
        page.addView(quick2);

        addSpace(page, 16);
        LinearLayout addCard = column(16);
        addCard.setBackground(rounded(surface(), 20));
        addCard.addView(text(tr("Adicionar músicas", "Add music", "Agregar música"), 18, fg(), true, true));
        addCard.addView(text(tr("Escolha os arquivos do celular. Fica tudo offline.", "Choose files from your phone. Everything stays offline.", "Elige archivos del celular. Todo queda sin internet."), 13, muted(), false, false));
        addSpace(addCard, 12);
        LinearLayout addRow = new LinearLayout(this);
        Button chooseFiles = button(tr("Escolher arquivos", "Choose files", "Elegir archivos"), accent(), 0xFFFFFFFF);
        chooseFiles.setOnClickListener(v -> pickAudio());
        Button scan = button(tr("Pegar do celular", "Get from phone", "Obtener del celular"), elevated(), fg());
        scan.setOnClickListener(v -> scanPhoneMusic());
        addRow.addView(chooseFiles, quickLp(true));
        addRow.addView(scan, quickLp(false));
        addCard.addView(addRow);
        page.addView(addCard);

        if (!recents.isEmpty()) {
            addSpace(page, 22);
            page.addView(text(tr("Ouvidas recentemente", "Recently played", "Escuchadas recientemente"), 21, fg(), true, true));
            List<String> recentIds = idsOf(recents);
            for (int i = 0; i < Math.min(3, recents.size()); i++) page.addView(trackRow(recents.get(i), recentIds));
        }

        addSpace(page, 22);
        page.addView(text("Playlists", 21, fg(), true, true));
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        java.util.Set<String> knownIds = new java.util.HashSet<>();
        for (Track t : tracks) knownIds.add(t.id);
        for (Playlist pl : playlists) {
            int c = 0;
            for (String id : pl.trackIds) if (knownIds.contains(id)) c++;
            counts.put(pl.id, c);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < Math.min(6, playlists.size()); i++) {
            Playlist pl = playlists.get(i);
            row.addView(playlistCard(pl, counts.get(pl.id)));
        }
        hs.addView(row);
        page.addView(hs);

        if (!tracks.isEmpty()) {
            addSpace(page, 22);
            page.addView(text(tr("Todas as músicas", "All songs", "Todas las canciones"), 21, fg(), true, true));
            List<String> allIds = idsOf(tracks);
            for (int i = 0; i < Math.min(4, tracks.size()); i++) page.addView(trackRow(tracks.get(i), allIds));
            Button seeAll = button(tr("Ver todas na Biblioteca", "See all in Library", "Ver todas en Biblioteca"), elevated(), fg());
            seeAll.setOnClickListener(v -> { view = "library"; libraryTab = "songs"; activePlaylistId = null; render(); });
            page.addView(seeAll);
        }
        return scroll(page);
    }

    private LinearLayout.LayoutParams quickLp(boolean first) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        lp.setMargins(first ? 0 : dp(4), 0, first ? dp(4) : 0, 0);
        return lp;
    }

    private View homeStat(String value, String label) {
        LinearLayout box = column(10);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(rounded(elevated(), 16));
        box.addView(text(value, 22, fg(), true, true));
        box.addView(text(label, 11, muted(), false, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(3), 0, dp(3), 0);
        box.setLayoutParams(lp);
        return box;
    }

    private View libraryScreen() {
        LinearLayout page = column(16);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(text(tr("Biblioteca", "Library", "Biblioteca"), 28, fg(), true, true));
        titleRow.addView(text("  Lite", 13, accent(), true, false));
        page.addView(titleRow);
        page.addView(text(tracks.size() + tr(" músicas · leve e offline", " songs · light and offline", " canciones · ligera y sin internet"), 12, muted(), false, false));
        addSpace(page, 12);
        LinearLayout searchRow = new LinearLayout(this);
        final EditText search = new EditText(this);
        search.setHint(tr("Buscar título, artista, álbum", "Search title, artist, album", "Buscar título, artista, álbum"));
        search.setText(searchQuery);
        search.setTextColor(fg());
        search.setHintTextColor(muted());
        search.setSingleLine(true);
        search.setBackground(rounded(surface(), 12));
        search.setPadding(dp(12), dp(8), dp(12), dp(8));
        searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1f));
        Button clearSearch = button(tr("Limpar", "Clear", "Limpiar"), elevated(), fg());
        clearSearch.setOnClickListener(v -> {
            searchQuery = "";
            search.setText("");
            fillLibraryList();
        });
        searchRow.addView(clearSearch, new LinearLayout.LayoutParams(-2, dp(46)));
        page.addView(searchRow);
        // Live search: rebuild only the list below, keeping focus/keyboard.
        final Runnable[] pendingSearch = new Runnable[1];
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence cs, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                searchQuery = e.toString().trim();
                if (pendingSearch[0] != null) handler.removeCallbacks(pendingSearch[0]);
                pendingSearch[0] = () -> fillLibraryList();
                handler.postDelayed(pendingSearch[0], 220);
            }
        });
        addSpace(page, 12);

        LinearLayout tabs = new LinearLayout(this);
        String[][] tabItems = {{"songs", tr("Músicas", "Songs", "Canciones")}, {"playlists", "Playlists"}, {"recents", tr("Recentes", "Recent", "Recientes")}};
        for (String[] item : tabItems) {
            Button b = button(item[1], item[0].equals(libraryTab) ? accent() : elevated(), item[0].equals(libraryTab) ? 0xFFFFFFFF : fg());
            final String tab = item[0];
            b.setOnClickListener(v -> { libraryTab = tab; activePlaylistId = null; render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            tabs.addView(b, lp);
        }
        page.addView(tabs);
        addSpace(page, 14);

        libraryList = new LinearLayout(this);
        libraryList.setOrientation(LinearLayout.VERTICAL);
        page.addView(libraryList);
        fillLibraryList();
        return scroll(page);
    }

    private String normalize(String value) {
        if (value == null) return "";
        String n = Normalizer.normalize(value, Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private void fillLibraryList() {
        if (libraryList == null) return;
        LinearLayout page = libraryList;
        page.removeAllViews();
        if (activePlaylistId != null) {
            Playlist p = playlistById(activePlaylistId);
            if (p != null) {
                Button back = button("‹ Playlists", bg(), accent());
                back.setOnClickListener(v -> { activePlaylistId = null; render(); });
                page.addView(back);
                page.addView(text(p.name, 26, fg(), true, true));
                List<Track> list = tracksOf(p);
                page.addView(text(list.size() + tr(" faixas", " songs", " canciones"), 13, muted(), false, false));
                if (list.isEmpty()) page.addView(text(tr("Playlist vazia. Use ⋯ numa música para adicionar.", "Empty playlist. Use ⋯ on a song to add it.", "Lista vacía. Usa ⋯ en una canción para agregarla."), 14, muted(), false, false));
                for (Track t : list) page.addView(trackRow(t, idsOf(list)));
                if (!p.system) {
                    addSpace(page, 16);
                    Button del = button(tr("Excluir playlist", "Delete playlist", "Eliminar lista"), elevated(), 0xFFFF8A80);
                    del.setOnClickListener(v -> confirm(tr("Excluir esta playlist?", "Delete this playlist?", "¿Eliminar esta lista?"), () -> {
                        playlists.remove(p); activePlaylistId = null; saveLibrary(); render();
                    }));
                    page.addView(del);
                }
                return;
            }
        }

        if ("playlists".equals(libraryTab)) {
            Button create = button(tr("+ Nova playlist", "+ New playlist", "+ Nueva lista"), fg(), bg());
            create.setOnClickListener(v -> promptPlaylistName(name -> {
                Playlist p = new Playlist();
                p.id = "pl_" + UUID.randomUUID().toString();
                p.name = name;
                playlists.add(p);
                saveLibrary(); render();
            }));
            page.addView(create);
            addSpace(page, 12);
            for (Playlist p : playlists) {
                if (!searchQuery.isEmpty() && !normalize(p.name).contains(normalize(searchQuery))) continue;
                LinearLayout card = column(16);
                card.setBackground(rounded(surface(), 18));
                card.addView(text(p.name, 18, fg(), true, true));
                card.addView(text(tracksOf(p).size() + tr(" faixas", " songs", " canciones"), 13, muted(), false, false));
                card.setOnClickListener(v -> { activePlaylistId = p.id; render(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.setMargins(0, 0, 0, dp(10));
                page.addView(card, lp);
            }
        } else {
            List<Track> list = "recents".equals(libraryTab) ? recentTracks() : new ArrayList<>(tracks);
            if (!searchQuery.isEmpty()) {
                String q = normalize(searchQuery);
                List<Track> filtered = new ArrayList<>();
                for (Track t : list) {
                    if (normalize(t.title + " " + t.artist + " " + t.album).contains(q)) filtered.add(t);
                }
                list = filtered;
            }
            if (list.isEmpty()) {
                String emptyMsg = !searchQuery.isEmpty()
                        ? "Nada encontrado para \"" + searchQuery + "\"."
                        : ("recents".equals(libraryTab) ? tr("Nada tocado ainda.", "Nothing played yet.", "Nada reproducido todavía.") : tr("Sua biblioteca está vazia. Envie músicas para começar.", "Your library is empty. Add music to start.", "Tu biblioteca está vacía. Agrega música para empezar."));
                page.addView(text(emptyMsg, 15, muted(), false, false));
                addSpace(page, 14);
                Button add = button(tr("Enviar minhas músicas", "Add my music", "Agregar mi música"), fg(), bg());
                add.setOnClickListener(v -> pickAudio());
                page.addView(add);
            }
            for (Track t : list) page.addView(trackRow(t, idsOf(list)));
        }
    }

    private View playerScreen() {
        LinearLayout page = column(20);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(tr("Tocando agora", "Now playing", "Reproduciendo ahora"), 18, fg(), true, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        Button shieldBtn = button("🛡", bg(), muted());
        shieldBtn.setOnClickListener(v -> { shield = true; render(); });
        top.addView(shieldBtn, new LinearLayout.LayoutParams(dp(52), dp(44)));
        page.addView(top, new LinearLayout.LayoutParams(-1, -2));
        addSpace(page, 18);

        Track t = currentTrack();
        CoverView cover = new CoverView(this);
        if (t != null) cover.setTrack(t, 384);
        int size = Math.min(getResources().getDisplayMetrics().widthPixels - dp(84), dp(300));
        page.addView(cover, new LinearLayout.LayoutParams(size, size));
        addSpace(page, 14);
        if (t == null) {
            page.addView(text(tr("Nenhuma faixa selecionada", "No song selected", "Ninguna canción seleccionada"), 22, fg(), true, true));
            page.addView(text(tr("Escolha uma música na biblioteca.", "Choose a song in the library.", "Elige una canción en la biblioteca."), 14, muted(), false, false));
            addSpace(page, 16);
            Button go = button(tr("Abrir biblioteca", "Open library", "Abrir biblioteca"), fg(), bg());
            go.setOnClickListener(v -> { view = "library"; render(); });
            page.addView(go);
            return scroll(page);
        }
        TextView song = text(t.title, 27, fg(), true, true);
        song.setGravity(Gravity.CENTER);
        page.addView(song);
        TextView artist = text(t.artist + " · " + t.album, 14, muted(), false, false);
        artist.setGravity(Gravity.CENTER);
        page.addView(artist);
        addSpace(page, 12);

        playerSeek = new SeekBar(this);
        playerSeek.setMax((int) Math.max(1, t.durationMs));
        playerSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser && playerTime != null) {
                    playerTime.setText(fmt(progress) + " / " + fmt(s.getMax()));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                if (PlaybackService.instance() == null) return;
                Intent seek = commandIntent(PlaybackService.ACTION_SEEK);
                seek.putExtra("pos", s.getProgress());
                startPlaybackService(seek);
            }
        });
        page.addView(playerSeek, new LinearLayout.LayoutParams(-1, -2));
        playerTime = text("0:00 / " + fmt(t.durationMs), 12, muted(), false, false);
        page.addView(playerTime);
        addSpace(page, 10);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        Button prev = button("|◀", bg(), fg()); prev.setTextSize(18);
        prev.setOnClickListener(v -> prevTrack());
        Button back10 = button("-10", elevated(), fg()); back10.setTextSize(15);
        back10.setOnClickListener(v -> seekBy(-10000));
        Button play = button(playing ? "❚❚" : "▶", fg(), bg()); play.setTextSize(24);
        play.setOnClickListener(v -> togglePlay());
        Button forward10 = button("+10", elevated(), fg()); forward10.setTextSize(15);
        forward10.setOnClickListener(v -> seekBy(10000));
        Button next = button("▶|", bg(), fg()); next.setTextSize(18);
        next.setOnClickListener(v -> nextTrack());
        controls.addView(prev, new LinearLayout.LayoutParams(dp(56), dp(60)));
        controls.addView(back10, new LinearLayout.LayoutParams(dp(58), dp(60)));
        controls.addView(play, new LinearLayout.LayoutParams(dp(76), dp(68)));
        controls.addView(forward10, new LinearLayout.LayoutParams(dp(58), dp(60)));
        controls.addView(next, new LinearLayout.LayoutParams(dp(56), dp(60)));
        page.addView(controls);
        addSpace(page, 8);

        page.addView(text(tr("Volume", "Volume", "Volumen"), 13, muted(), false, false));
        SeekBar vol = new SeekBar(this);
        vol.setMax(100);
        vol.setProgress(Math.round(volume * 100));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) { volume = p / 100f; sendSettings(); }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { saveLibrary(); }
        });
        page.addView(vol, new LinearLayout.LayoutParams(-1, -2));
        updateProgress();
        return scroll(page);
    }

    private void seekBy(int deltaMs) {
        PlaybackService svc = PlaybackService.instance();
        if (svc == null) return;
        int target = Math.max(0, svc.positionMs() + deltaMs);
        if (svc.durationMs() > 0) target = Math.min(target, svc.durationMs());
        Intent seek = commandIntent(PlaybackService.ACTION_SEEK);
        seek.putExtra("pos", target);
        startPlaybackService(seek);
        if (playerSeek != null) playerSeek.setProgress(target);
        if (playerTime != null) playerTime.setText(fmt(target) + " / " + fmt(svc.durationMs()));
    }

    private View profileScreen() {
        LinearLayout page = column(18);
        page.addView(text(tr("Perfil", "Profile", "Perfil"), 30, fg(), true, true));
        addSpace(page, 12);
        LinearLayout card = column(20);
        card.setBackground(rounded(surface(), 20));
        card.addView(text("750", 11, accent(), true, false));
        card.addView(text("Música750", 30, fg(), true, true));
        card.addView(text("1.6 · offline", 13, muted(), false, false));
        page.addView(card);
        addSpace(page, 20);
        page.addView(text(tr("Estatísticas", "Statistics", "Estadísticas"), 20, fg(), true, true));
        long listenedMs = 0;
        Track most = null;
        for (Track t : tracks) {
            listenedMs += (long) t.playCount * t.durationMs;
            if (most == null || t.playCount > most.playCount) most = t;
        }
        LinearLayout stats = new LinearLayout(this);
        stats.addView(statBox(tr("Músicas", "Songs", "Canciones"), String.valueOf(tracks.size())), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(statBox(tr("Minutos", "Minutes", "Minutos"), String.valueOf(listenedMs / 60000)), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(statBox("Playlists", String.valueOf(playlists.size())), new LinearLayout.LayoutParams(0, -2, 1f));
        page.addView(stats);
        if (most != null && most.playCount > 0) {
            addSpace(page, 18);
            page.addView(text(tr("Mais ouvida", "Most played", "Más escuchada"), 16, muted(), true, false));
            page.addView(trackRow(most, idsOf(tracks)));
        }
        addSpace(page, 20);
        page.addView(text(tr("Histórico", "History", "Historial"), 20, fg(), true, true));
        List<Track> recents = recentTracks();
        if (recents.isEmpty()) page.addView(text(tr("Seu histórico aparece aqui depois de ouvir.", "Your history appears here after listening.", "Tu historial aparece aquí después de escuchar."), 14, muted(), false, false));
        for (Track t : recents) page.addView(trackRow(t, idsOf(recents)));
        if (!history.isEmpty()) {
            Button clear = button(tr("Limpar histórico", "Clear history", "Limpiar historial"), elevated(), fg());
            clear.setOnClickListener(v -> { history.clear(); saveLibrary(); render(); });
            page.addView(clear);
        }
        return scroll(page);
    }

    private View statBox(String label, String value) {
        LinearLayout box = column(12);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(rounded(surface(), 14));
        box.addView(text(value, 24, fg(), true, true));
        box.addView(text(label, 11, muted(), false, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(3), dp(6), dp(3), 0);
        box.setLayoutParams(lp);
        return box;
    }

    private View settingsScreen() {
        LinearLayout page = column(18);
        page.addView(text(tr("Ajustes", "Settings", "Ajustes"), 30, fg(), true, true));
        addSpace(page, 16);

        page.addView(text(tr("Cor", "Color", "Color"), 18, fg(), true, true));
        LinearLayout themeRow = new LinearLayout(this);
        Button white = button(tr("Branco", "White", "Blanco"), whiteTheme() ? accent() : elevated(), whiteTheme() ? 0xFFFFFFFF : fg());
        white.setOnClickListener(v -> { colorTheme = "white"; lightTheme = true; saveLibrary(); recreateRoot(); });
        Button blue = button(tr("Azul", "Blue", "Azul"), !whiteTheme() ? accent() : elevated(), !whiteTheme() ? 0xFFFFFFFF : fg());
        blue.setOnClickListener(v -> { colorTheme = "blue"; lightTheme = false; saveLibrary(); recreateRoot(); });
        LinearLayout.LayoutParams whiteLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        whiteLp.setMargins(0, 0, dp(4), 0);
        LinearLayout.LayoutParams blueLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        blueLp.setMargins(dp(4), 0, 0, 0);
        themeRow.addView(white, whiteLp);
        themeRow.addView(blue, blueLp);
        page.addView(themeRow);
        addSpace(page, 20);

        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(dp(16), dp(12), dp(16), dp(12));
        autoRow.setBackground(rounded(surface(), 16));
        LinearLayout autoLabels = new LinearLayout(this);
        autoLabels.setOrientation(LinearLayout.VERTICAL);
        autoLabels.addView(text(tr("Reprodução automática", "Autoplay", "Reproducción automática"), 15, fg(), true, false));
        autoLabels.addView(text(tr("Toca a próxima faixa ao terminar.", "Plays the next song when one ends.", "Reproduce la siguiente canción al terminar."), 12, muted(), false, false));
        autoRow.addView(autoLabels, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(autoplay);
        sw.setOnCheckedChangeListener((b, checked) -> { autoplay = checked; saveLibrary(); sendSettings(); });
        autoRow.addView(sw);
        page.addView(autoRow);
        addSpace(page, 20);

        page.addView(text(tr("Idioma", "Language", "Idioma"), 18, fg(), true, true));
        LinearLayout languageRow = new LinearLayout(this);
        String[][] languages = {{"pt", "Português"}, {"en", "English"}, {"es", "Español"}};
        for (String[] item : languages) {
            final String code = item[0];
            Button lang = button(item[1], code.equals(language) ? fg() : elevated(),
                    code.equals(language) ? bg() : muted());
            lang.setOnClickListener(v -> { language = code; saveLibrary(); recreateRoot(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            languageRow.addView(lang, lp);
        }
        page.addView(languageRow);
        addSpace(page, 22);

        LinearLayout about = column(18);
        about.setBackground(rounded(surface(), 18));
        about.addView(text("Música750 Lite", 21, fg(), true, true));
        about.addView(text("1.6", 12, accent(), false, false));
        about.addView(text(tr("Criador: Jean e Muse IA", "Creator: Jean and Muse AI", "Creador: Jean y Muse IA"), 15, fg(), true, false));
        addSpace(about, 10);
        about.addView(text(tr("Bem-vindo ao Música750!", "Welcome to Música750!", "¡Bienvenido a Música750!"), 16, fg(), true, false));
        about.addView(text(tr(
                "Foram 8 meses buscando, e hoje achei.\n\nOlá pessoal, vocês estão prontos pra essa nova era? O recomeço é agora, a nossa comunidade me espera. Minha jornada começou quando decidi não parar mais.",
                "It was 8 months of searching, and today I found it.\n\nHello everyone, are you ready for this new era? The restart is now, our community is waiting for me. My journey began when I decided not to stop anymore.",
                "Fueron 8 meses buscando, y hoy lo encontré.\n\nHola a todos, ¿están listos para esta nueva era? El nuevo comienzo es ahora, nuestra comunidad me espera. Mi viaje comenzó cuando decidí no parar más."), 14, muted(), false, false));
        addSpace(about, 10);
        about.addView(text(tr("Player local, offline e sem anúncios. Suas músicas ficam neste aparelho.", "Local player, offline and without ads. Your music stays on this device.", "Reproductor local, sin internet y sin anuncios. Tu música se queda en este dispositivo."), 14, muted(), false, false));
        page.addView(about);
        return scroll(page);
    }

    private void recreateRoot() {
        // Rebuild with new colors without restarting playback.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg());
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        miniBar = new LinearLayout(this);
        root.addView(miniBar, new LinearLayout.LayoutParams(-1, -2));
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(navBar, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(root);
        render();
    }

    private View eqRow(String label, int value, boolean isBass) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(8), 0, 0);
        final TextView labelView = text(label + "  " + (value > 0 ? "+" : "") + value + " dB", 14, fg(), false, false);
        row.addView(labelView);
        SeekBar seek = new SeekBar(this);
        seek.setMax(24);
        seek.setProgress(value + 12);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                int v = p - 12;
                if (isBass) bass = v; else treble = v;
                labelView.setText(label + "  " + (v > 0 ? "+" : "") + v + " dB");
                sendSettings();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { saveLibrary(); }
        });
        row.addView(seek);
        return row;
    }

    private View playlistCard(Playlist p, int count) {
        LinearLayout card = column(12);
        card.setBackground(rounded(surface(), 20));
        CoverView cover = new CoverView(this);
        for (String id : p.trackIds) {
            Track first = trackById(id);
            if (first != null) { cover.setTrack(first, 96); break; }
        }
        card.addView(cover, new LinearLayout.LayoutParams(dp(104), dp(104)));
        card.addView(text(p.name, 15, fg(), true, false));
        card.addView(text(count + tr(" faixas", " songs", " canciones"), 12, muted(), false, false));
        card.setOnClickListener(v -> {
            view = "library"; libraryTab = "playlists"; activePlaylistId = p.id; render();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(128), -2);
        lp.setMargins(0, 0, dp(12), 0);
        card.setLayoutParams(lp);
        return card;
    }

    private View trackRow(final Track t, final List<String> contextQueue) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(4), dp(8));
        boolean current = t.id.equals(currentId);
        row.setBackground(rounded(current ? elevated() : bg(), 14));
        CoverView cover = new CoverView(this);
        cover.setTrack(t, 96);
        row.addView(cover, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, dp(6), 0);
        labels.addView(text((current && playing ? "▶ " : "") + t.title, 15, fg(), true, false));
        labels.addView(text(t.artist + " · " + fmt(t.durationMs), 12, muted(), false, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        Button fav = button(isFavorite(t.id) ? "♥" : "♡", bg(), isFavorite(t.id) ? 0xFFFF8A80 : muted());
        fav.setOnClickListener(v -> { toggleFavorite(t.id); render(); });
        row.addView(fav, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button more = button("⋯", bg(), muted());
        more.setOnClickListener(v -> trackMenu(t));
        row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(48)));
        row.setOnClickListener(v -> {
            if (t.id.equals(currentId)) togglePlay();
            else playTrack(t.id, contextQueue);
        });
        row.setOnLongClickListener(v -> { trackMenu(t); return true; });
        return row;
    }

    private void showShield() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xF20C0C0E);
        LinearLayout box = column(24);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(text("🛡", 44, accent(), true, false));
        box.addView(text("Modo escudo ligado", 24, fg(), true, true));
        box.addView(text("Protege contra toques acidentais.", 14, muted(), false, false));
        addSpace(box, 18);
        final Button unlock = button("Segure para desbloquear", fg(), bg());
        final long[] downAt = {0};
        unlock.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                downAt[0] = System.currentTimeMillis();
                unlock.setText("Segurando…");
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                if (System.currentTimeMillis() - downAt[0] >= 1100) {
                    shield = false;
                    render();
                } else unlock.setText("Segure para desbloquear");
                return true;
            }
            return false;
        });
        box.addView(unlock);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        overlay.addView(box, lp);
        content.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---------- dialogs / menus ----------
    private interface NameCallback { void onName(String name); }
    private interface Action { void run(); }

    private void promptPlaylistName(final NameCallback cb) {
        final EditText input = new EditText(this);
        input.setHint("Nome da playlist");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this)
                .setTitle("Nova playlist")
                .setView(input)
                .setPositiveButton("Criar", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) cb.onName(name);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirm(String message, final Action action) {
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton("Excluir", (d, w) -> action.run())
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void trackMenu(final Track t) {
        String[] options = {
                isFavorite(t.id) ? "Remover dos Favoritos" : "Adicionar aos Favoritos",
                "Adicionar à playlist",
                "Enviar música",
                "Salvar cópia no celular",
                "Detalhes",
                "Remover da biblioteca"
        };
        new AlertDialog.Builder(this)
                .setTitle(t.title)
                .setItems(options, (d, which) -> {
                    if (which == 0) { toggleFavorite(t.id); render(); }
                    else if (which == 1) choosePlaylist(t);
                    else if (which == 2) shareTrack(t);
                    else if (which == 3) exportTrack(t);
                    else if (which == 4) showDetails(t);
                    else confirm("Remover esta música da biblioteca?", () -> deleteTrack(t));
                })
                .show();
    }

    private void choosePlaylist(final Track t) {
        List<String> names = new ArrayList<>();
        for (Playlist p : playlists) names.add(p.name);
        names.add(tr("+ Nova playlist", "+ New playlist", "+ Nueva lista"));
        new AlertDialog.Builder(this)
                .setTitle("Adicionar à playlist")
                .setItems(names.toArray(new CharSequence[0]), (d, which) -> {
                    if (which == playlists.size()) {
                        promptPlaylistName(name -> {
                            Playlist p = new Playlist();
                            p.id = "pl_" + UUID.randomUUID().toString();
                            p.name = name;
                            p.trackIds.add(t.id);
                            playlists.add(p);
                            saveLibrary();
                            toast("Adicionada a " + name);
                            render();
                        });
                    } else {
                        Playlist p = playlists.get(which);
                        if (!p.trackIds.contains(t.id)) p.trackIds.add(t.id);
                        saveLibrary();
                        toast("Adicionada a " + p.name);
                        render();
                    }
                })
                .show();
    }

    private void showDetails(Track t) {
        String storage = t.demo ? "Demo do app"
                : (t.sourceUri != null && !t.sourceUri.isEmpty()
                        ? "Arquivo original do celular (sem cópia no app)"
                        : "Cópia guardada no app (original não encontrado)");
        String msg = "Título: " + t.title + "\nArtista: " + t.artist + "\nÁlbum: " + t.album
                + "\nDuração: " + fmt(t.durationMs) + "\nReproduções: " + t.playCount
                + "\nGuardada: " + storage;
        new AlertDialog.Builder(this).setTitle("Detalhes").setMessage(msg).setPositiveButton("Fechar", null).show();
    }

    private String mimeFor(Track t) {
        if (t.sourceUri != null && !t.sourceUri.isEmpty()) {
            String mime = null;
            try { mime = getContentResolver().getType(Uri.parse(t.sourceUri)); } catch (Exception ignored) {}
            if (mime != null && mime.startsWith("audio/")) return mime;
            String name = t.sourceName == null ? "" : t.sourceName.toLowerCase(Locale.ROOT);
            if (name.endsWith(".mp3")) return "audio/mpeg";
            if (name.endsWith(".m4a") || name.endsWith(".aac")) return "audio/mp4";
            if (name.endsWith(".wav")) return "audio/wav";
            if (name.endsWith(".ogg") || name.endsWith(".opus")) return "audio/ogg";
            if (name.endsWith(".flac")) return "audio/flac";
            return "audio/*";
        }
        return getContentResolver().getType(ShareProvider.uriFor(t.fileName));
    }

    private void shareTrack(Track t) {
        Uri uri;
        if (t.sourceUri != null && !t.sourceUri.isEmpty()
                && !t.internalCopy && !hasInternalFile(t)) {
            // Deleted original: leave the library silently, no toast.
            final Track snap = snapshotOf(t);
            new Thread(() -> {
                int result;
                try { result = checkSource(snap); }
                catch (Exception e) { result = SRC_AMBIGUOUS; }
                final int r = result;
                handler.post(() -> {
                    if (r == SRC_MISSING) {
                        Set<String> gone = new HashSet<>();
                        gone.add(t.id);
                        removeTracksSilently(gone, true);
                    } else if (trackById(t.id) != null) {
                        shareTrackNow(t);
                    }
                });
            }).start();
            return;
        }
        shareTrackNow(t);
    }

    private void shareTrackNow(Track t) {
        Uri uri;
        if (t.sourceUri != null && !t.sourceUri.isEmpty()) {
            uri = Uri.parse(t.sourceUri);
        } else {
            File f = new File(new File(getFilesDir(), "tracks"), t.fileName);
            if (!f.exists()) { toast("Arquivo não encontrado."); return; }
            uri = ShareProvider.uriFor(t.fileName);
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mimeFor(t));
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, t.title);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "Enviar música"));
        } catch (Exception e) {
            toast("Nenhum app para enviar.");
        }
    }

    private void exportTrack(Track t) {
        String ext = extensionOf(t.sourceName != null && !t.sourceName.isEmpty() ? t.sourceName : t.fileName);
        if (ext.isEmpty()) ext = ".mp3";
        String safeTitle = t.title.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (safeTitle.isEmpty()) safeTitle = "musica";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mimeFor(t));
        intent.putExtra(Intent.EXTRA_TITLE, safeTitle + ext);
        exportTrackId = t.id;
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (Exception e) {
            toast("Nenhum seletor de arquivos encontrado.");
        }
    }

    // ---------- playback ----------
    private Track currentTrack() { return trackById(currentId); }
    private Track trackById(String id) {
        if (id == null) return null;
        for (Track t : tracks) if (t.id.equals(id)) return t;
        return null;
    }
    private Playlist playlistById(String id) {
        if (id == null) return null;
        for (Playlist p : playlists) if (p.id.equals(id)) return p;
        return null;
    }
    private List<Track> tracksOf(Playlist p) {
        List<Track> out = new ArrayList<>();
        for (String id : p.trackIds) {
            Track t = trackById(id);
            if (t != null) out.add(t);
        }
        return out;
    }
    private List<String> idsOf(List<Track> list) {
        List<String> out = new ArrayList<>();
        for (Track t : list) out.add(t.id);
        return out;
    }
    private List<Track> recentTracks() {
        List<Track> out = new ArrayList<>();
        for (String id : history) {
            Track t = trackById(id);
            if (t != null && !out.contains(t)) out.add(t);
            if (out.size() >= 10) break;
        }
        return out;
    }
    private boolean isFavorite(String trackId) {
        Playlist fav = playlistById(FAVORITES_ID);
        return fav != null && fav.trackIds.contains(trackId);
    }
    private void toggleFavorite(String trackId) {
        Playlist fav = playlistById(FAVORITES_ID);
        if (fav == null) return;
        if (fav.trackIds.contains(trackId)) fav.trackIds.remove(trackId);
        else fav.trackIds.add(trackId);
        saveLibrary();
    }

    private Intent commandIntent(String action) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        intent.putExtra("autoplay", autoplay);
        intent.putExtra("shuffle", shuffle);
        intent.putExtra("repeatMode", repeatMode);
        intent.putExtra("volume", volume);
        intent.putExtra("bass", bass);
        intent.putExtra("treble", treble);
        return intent;
    }

    private void startPlaybackService(Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception e) {
            try { startService(intent); } catch (Exception ignored) {}
        }
    }

    private void sendSettings() {
        if (PlaybackService.instance() == null) return;
        startPlaybackService(commandIntent(PlaybackService.ACTION_SETTINGS));
    }

    // ---------- v1.8 automatic cleanup of deleted originals ----------
    // A song whose original file was deleted/moved leaves the library,
    // playlists, recents, favorites and queue by itself, silently.
    // Internal copies (unique, kept by the v1.7 migration) are never
    // removed here, and an ambiguous permission error keeps the song.
    private static final int SRC_OK = 0;
    private static final int SRC_MISSING = 1;
    private static final int SRC_AMBIGUOUS = 2;

    private boolean hasInternalFile(Track t) {
        return t.fileName != null && !t.fileName.isEmpty()
                && new File(new File(getFilesDir(), "tracks"), t.fileName).exists();
    }

    /** Background-thread check of one track's original. */
    private int checkSource(Track t) {
        if (t.demo || t.internalCopy || hasInternalFile(t)) return SRC_OK;
        if (t.sourceUri == null || t.sourceUri.isEmpty()) return SRC_MISSING;
        Uri uri;
        try { uri = Uri.parse(t.sourceUri); } catch (Exception e) { return SRC_AMBIGUOUS; }
        String scheme = uri.getScheme();
        if ("file".equals(scheme)) {
            String path = uri.getPath();
            return (path != null && new File(path).exists()) ? SRC_OK : SRC_MISSING;
        }
        if ("media".equals(uri.getAuthority())) {
            // MediaStore row gone = file deleted from the phone.
            Cursor c = null;
            try {
                c = getContentResolver().query(uri,
                        new String[]{MediaStore.Audio.Media._ID}, null, null, null);
                if (c == null) return SRC_AMBIGUOUS;
                if (!c.moveToFirst()) return SRC_MISSING;
            } catch (SecurityException e) {
                return SRC_AMBIGUOUS; // permission revoked: file may still exist
            } catch (Exception e) {
                return SRC_AMBIGUOUS;
            } finally {
                if (c != null) c.close();
            }
            // Row may be stale after a move: confirm the bytes open.
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) return SRC_AMBIGUOUS;
                int first = in.read();
                in.close();
                return first >= 0 ? SRC_OK : SRC_MISSING;
            } catch (FileNotFoundException e) {
                return SRC_MISSING;
            } catch (Exception e) {
                return SRC_AMBIGUOUS;
            }
        }
        // SAF / shared content URI: try to open one byte, never copy it.
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return SRC_AMBIGUOUS;
            int first = in.read();
            in.close();
            return first >= 0 ? SRC_OK : SRC_MISSING;
        } catch (FileNotFoundException e) {
            return SRC_MISSING;
        } catch (SecurityException e) {
            // Access expired or was revoked. Only call it missing when a
            // query confirms there is no row/document anymore.
            Cursor c = null;
            try {
                c = getContentResolver().query(uri,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && !c.moveToFirst()) return SRC_MISSING;
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
            return SRC_AMBIGUOUS;
        } catch (Exception e) {
            return SRC_AMBIGUOUS;
        }
    }

    private Track snapshotOf(Track t) {
        Track s = new Track();
        s.id = t.id; s.fileName = t.fileName; s.sourceUri = t.sourceUri;
        s.demo = t.demo; s.internalCopy = t.internalCopy;
        return s;
    }

    private void scheduleCleanup(boolean force) {
        if (cleanupRunning || tracks.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastCleanupAt < 10000) return;
        cleanupRunning = true;
        lastCleanupAt = now;
        final List<Track> snapshot = new ArrayList<>();
        for (Track t : tracks) snapshot.add(snapshotOf(t));
        new Thread(() -> {
            final Set<String> gone = new HashSet<>();
            for (Track t : snapshot) {
                try {
                    if (checkSource(t) == SRC_MISSING) gone.add(t.id);
                } catch (Exception ignored) {}
            }
            handler.post(() -> {
                cleanupRunning = false;
                if (!gone.isEmpty()) removeTracksSilently(gone, true);
            });
        }).start();
    }

    /**
     * Remove deleted songs everywhere, with no toast. When the removed
     * song is the current one and handleCurrent is true, skip silently
     * to the next song still in the queue (or stop if none is left).
     * Internal files are never deleted here.
     */
    private void removeTracksSilently(Set<String> ids, boolean handleCurrent) {
        if (ids == null || ids.isEmpty()) return;
        boolean currentGone = currentId != null && ids.contains(currentId);
        String nextId = null;
        List<String> remainingQueue = new ArrayList<>();
        for (String qid : queue) if (!ids.contains(qid)) remainingQueue.add(qid);
        if (currentGone && handleCurrent) {
            int idx = queue.indexOf(currentId);
            for (int i = idx + 1; i < queue.size(); i++) {
                if (!ids.contains(queue.get(i)) && trackById(queue.get(i)) != null) {
                    nextId = queue.get(i);
                    break;
                }
            }
        }
        List<Track> removed = new ArrayList<>();
        for (Track t : tracks) if (ids.contains(t.id)) removed.add(t);
        if (removed.isEmpty()) return;
        for (Track t : removed) {
            CoverCache.evict(t.id);
            if (t.sourceUri != null && !t.sourceUri.isEmpty() && !t.internalCopy && !t.demo) {
                releasePersistedPermissionIfUnused(t);
            }
            tracks.remove(t);
            history.remove(t.id);
            queue.remove(t.id);
            for (Playlist p : playlists) p.trackIds.remove(t.id);
        }
        saveLibrary();
        if (currentGone && handleCurrent) {
            if (nextId != null) {
                playTrack(nextId, remainingQueue);
                return;
            }
            if (PlaybackService.instance() != null) {
                startPlaybackService(commandIntent(PlaybackService.ACTION_STOP));
            }
            currentId = null;
            playing = false;
        } else if (currentGone) {
            // The service already skipped/stopped; its next state
            // broadcast sets the real current track.
            currentId = null;
            playing = false;
        }
        if (content != null) render();
    }

    private void playTrack(String id, List<String> contextQueue) {
        Track t = trackById(id);
        if (t == null) return;
        final List<String> context = new ArrayList<>();
        if (contextQueue != null && contextQueue.contains(id)) context.addAll(contextQueue);
        else context.add(id);
        // Internal/demo songs need no check; originals are verified off
        // the UI thread first so a deleted song is dropped silently and
        // playback skips to the next valid one in this list.
        if (t.demo || t.internalCopy || hasInternalFile(t)
                || t.sourceUri == null || t.sourceUri.isEmpty()) {
            startPlay(id, context);
            return;
        }
        final Track first = snapshotOf(t);
        new Thread(() -> {
            Set<String> gone = new HashSet<>();
            String candidate = id;
            Track candidateSnap = first;
            while (candidate != null) {
                int result;
                try { result = checkSource(candidateSnap); }
                catch (Exception e) { result = SRC_AMBIGUOUS; }
                if (result != SRC_MISSING) break;
                gone.add(candidate);
                int idx = context.indexOf(candidate);
                candidate = null;
                for (int i = idx + 1; i < context.size(); i++) {
                    Track next = trackById(context.get(i));
                    if (next != null && !gone.contains(next.id)) {
                        candidate = next.id;
                        candidateSnap = snapshotOf(next);
                        break;
                    }
                }
            }
            final String toPlay = candidate;
            handler.post(() -> {
                boolean wasCurrent = currentId != null && gone.contains(currentId);
                if (!gone.isEmpty()) removeTracksSilently(gone, false);
                if (toPlay == null && wasCurrent
                        && PlaybackService.instance() != null) {
                    startPlaybackService(commandIntent(PlaybackService.ACTION_STOP));
                }
                if (toPlay != null && trackById(toPlay) != null) {
                    List<String> cleaned = new ArrayList<>();
                    for (String qid : context) if (!gone.contains(qid)) cleaned.add(qid);
                    startPlay(toPlay, cleaned);
                } else if (content != null) {
                    render();
                }
            });
        }).start();
    }

    private void startPlay(String id, List<String> contextQueue) {
        queue.clear();
        queue.addAll(contextQueue);
        currentId = id;
        playing = true;
        Intent intent = commandIntent(PlaybackService.ACTION_PLAY);
        intent.putExtra("trackId", id);
        intent.putStringArrayListExtra("queue", new ArrayList<>(queue));
        startPlaybackService(intent);
        render();
    }

    private void togglePlay() {
        Track t = currentTrack();
        if (t == null) {
            if (!tracks.isEmpty()) playTrack(tracks.get(0).id, idsOf(tracks));
            return;
        }
        if (PlaybackService.instance() == null) {
            playTrack(t.id, queue.contains(t.id) ? queue : idsOf(tracks));
            return;
        }
        playing = !playing;
        startPlaybackService(commandIntent(PlaybackService.ACTION_TOGGLE));
        render();
    }

    private void nextTrack() {
        if (currentTrack() == null || PlaybackService.instance() == null) { togglePlay(); return; }
        startPlaybackService(commandIntent(PlaybackService.ACTION_NEXT));
    }

    private void prevTrack() {
        if (currentTrack() == null || PlaybackService.instance() == null) { togglePlay(); return; }
        startPlaybackService(commandIntent(PlaybackService.ACTION_PREV));
    }

    private void updateProgress() {
        if (playerSeek == null) return;
        PlaybackService svc = PlaybackService.instance();
        Track t = currentTrack();
        int pos = svc != null ? svc.positionMs() : 0;
        int dur = svc != null ? svc.durationMs() : (t != null ? (int) t.durationMs : 0);
        if (dur > 0) playerSeek.setMax(dur);
        playerSeek.setProgress(Math.min(pos, Math.max(0, dur)));
        if (playerTime != null) playerTime.setText(fmt(pos) + " / " + fmt(dur));
    }

    private String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void deleteTrack(Track t) {
        if (t.id.equals(currentId)) {
            if (PlaybackService.instance() != null) {
                startPlaybackService(commandIntent(PlaybackService.ACTION_STOP));
            }
            currentId = null;
            playing = false;
        }
        CoverCache.evict(t.id);
        if (t.sourceUri == null || t.sourceUri.isEmpty() || t.internalCopy || t.demo) {
            File f = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } else {
            releasePersistedPermissionIfUnused(t);
        }
        tracks.remove(t);
        history.remove(t.id);
        queue.remove(t.id);
        for (Playlist p : playlists) p.trackIds.remove(t.id);
        saveLibrary();
        render();
    }

    // ---------- import ----------

    private void scanPhoneMusic() {
        String permission = Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_AUDIO"
                : "android.permission.READ_EXTERNAL_STORAGE";
        if (checkSelfPermission(permission)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toast("Toque em Permitir para ele achar suas músicas.");
            try { requestPermissions(new String[]{permission}, REQ_MEDIA); }
            catch (Exception ignored) {}
            return;
        }
        toast("Procurando músicas no celular…");
        new Thread(() -> {
            migrateInternalCopiesSync(true);
            int added = 0, already = 0, failed = 0;
            Cursor cursor = null;
            try {
                String[] projection = {
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.DISPLAY_NAME,
                        MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.DURATION,
                        MediaStore.Audio.Media.SIZE
                };
                cursor = getContentResolver().query(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        MediaStore.Audio.Media.DURATION + " > 10000",
                        null,
                        MediaStore.Audio.Media.DATE_ADDED + " DESC");
                if (cursor != null) {
                    int idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                    int nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
                    int titleIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                    int durIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                    while (cursor.moveToNext()) {
                        String name = cursor.getString(nameIdx);
                        String title = cursor.getString(titleIdx);
                        long duration = cursor.getLong(durIdx);
                        Uri uri = Uri.withAppendedPath(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                String.valueOf(cursor.getLong(idIdx)));
                        if (alreadyHaveUri(uri) || alreadyHave(title, name, duration)) { already++; continue; }
                        if (importOne(uri)) added++; else failed++;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (cursor != null) cursor.close();
            }
            final int a = added, old = already, f = failed;
            runOnUiThread(() -> {
                saveLibrary();
                view = "library"; libraryTab = "songs"; activePlaylistId = null;
                render();
                if (a > 0) toast(a == 1 ? "1 música nova adicionada" : a + " músicas novas adicionadas");
                else if (old > 0) toast("Nenhuma música nova. Já estão no app.");
                else toast(f > 0 ? "Não consegui pegar as músicas." : "Nenhuma música encontrada.");
            });
        }).start();
    }

    private boolean alreadyHave(String title, String displayName, long durationMs) {
        String wantedTitle = normalize(title == null ? "" : title);
        String wantedFile = normalize(cleanTitle(displayName));
        synchronized (tracks) {
            for (Track t : tracks) {
                if (t.demo) continue;
                String existing = normalize(t.title);
                boolean sameName = (!wantedTitle.isEmpty() && wantedTitle.equals(existing))
                        || (!wantedFile.isEmpty() && wantedFile.equals(existing));
                boolean sameDuration = durationMs <= 0 || t.durationMs <= 0
                        || Math.abs(durationMs - t.durationMs) <= 3000;
                if (sameName && sameDuration) return true;
            }
        }
        return false;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA) {
            if (grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                scanPhoneMusic();
            } else {
                toast("Sem permissão ele não acha as músicas.");
            }
        } else if (requestCode == REQ_MIGRATION_MEDIA) {
            if (grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                maybeMigrateInternalCopies(true);
            } else {
                toast("Sem permissão, as cópias ficam guardadas no app por segurança.");
            }
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_VIEW.equals(action)
                && !Intent.ACTION_SEND.equals(action)
                && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        final List<Uri> uris = new ArrayList<>();
        try {
            if (intent.getData() != null) uris.add(intent.getData());
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) uris.add((Uri) stream);
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) uris.addAll(streams);
            ClipData clip = intent.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null && !uris.contains(uri)) uris.add(uri);
                }
            }
        } catch (Exception ignored) {}
        if (uris.isEmpty()) return;
        toast("Adicionando música sem copiar…");
        new Thread(() -> {
            int added = 0;
            for (Uri uri : uris) if (importOne(uri)) added++;
            final int a = added;
            runOnUiThread(() -> {
                saveLibrary();
                view = "library"; libraryTab = "songs"; activePlaylistId = null;
                render();
                toast(a == 1 ? "1 música adicionada" : a + " músicas adicionadas");
            });
        }).start();
    }

    private void pickAudio() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_AUDIO);
        } catch (Exception e) {
            toast("Nenhum seletor de arquivos encontrado.");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXPORT) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Track t = trackById(exportTrackId);
            exportTrackId = null;
            if (t == null) return;
            final Uri dest = data.getData();
            final File src = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
            final String sourceUri = t.sourceUri;
            toast("Salvando cópia…");
            new Thread(() -> {
                boolean ok = false;
                try {
                    InputStream in = sourceUri != null && !sourceUri.isEmpty()
                            ? getContentResolver().openInputStream(Uri.parse(sourceUri))
                            : new FileInputStream(src);
                    if (in == null) throw new Exception("missing source");
                    OutputStream out = getContentResolver().openOutputStream(dest);
                    if (out != null) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        out.close();
                        ok = true;
                    }
                    in.close();
                } catch (Exception ignored) {}
                final boolean done = ok;
                runOnUiThread(() -> toast(done ? "Cópia salva no celular." : "Não consegui salvar."));
            }).start();
            return;
        }
        if (requestCode != REQ_PICK_AUDIO || resultCode != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        toast("Adicionando músicas sem copiar…");
        new Thread(() -> {
            int added = 0, skipped = 0;
            for (Uri uri : uris) {
                if (importOne(uri)) added++; else skipped++;
            }
            final int a = added, s = skipped;
            runOnUiThread(() -> {
                saveLibrary();
                view = "library"; libraryTab = "songs"; activePlaylistId = null;
                render();
                toast(a == 1 ? "1 música adicionada" : a + " músicas adicionadas" + (s > 0 ? " · " + s + " ignorados" : ""));
            });
        }).start();
    }

    private boolean importOne(Uri uri) {
        try {
            ContentResolver resolver = getContentResolver();
            String displayName = queryDisplayName(uri);
            String mime = null;
            try { mime = resolver.getType(uri); } catch (Exception ignored) {}
            if (mime != null && !mime.startsWith("audio/") && !looksLikeAudio(displayName)) return false;
            if (alreadyHaveUri(uri)) return false;

            // Verify the original can be opened, but never copy its bytes.
            InputStream probe = resolver.openInputStream(uri);
            if (probe == null) return false;
            probe.close();
            takePersistableReadPermission(uri);
            long sourceSize = querySize(uri);

            Track t = new Track();
            t.id = "t_" + UUID.randomUUID().toString();
            t.fileName = "";
            t.sourceUri = uri.toString();
            t.sourceName = displayName;
            t.sourceSize = sourceSize;
            t.internalCopy = false;
            t.migrationChecked = true;
            t.addedAt = System.currentTimeMillis();
            t.title = cleanTitle(displayName);
            t.artist = "Artista desconhecido";
            t.album = "Álbum desconhecido";
            readMetadata(uri, t);
            synchronized (tracks) {
                for (Track existing : tracks) {
                    if (uri.toString().equals(existing.sourceUri)) return false;
                }
                tracks.add(t);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void readMetadata(Uri uri, Track t) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(this, uri);
            String title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (title != null && !title.trim().isEmpty()) t.title = title.trim();
            if (artist != null && !artist.trim().isEmpty()) t.artist = artist.trim();
            if (album != null && !album.trim().isEmpty()) t.album = album.trim();
            if (dur != null) t.durationMs = Long.parseLong(dur);
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    private boolean alreadyHaveUri(Uri uri) {
        if (uri == null) return false;
        String value = uri.toString();
        synchronized (tracks) {
            for (Track t : tracks) if (value.equals(t.sourceUri)) return true;
        }
        return false;
    }

    private void takePersistableReadPermission(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // MediaStore URIs use the media permission; some shared URIs
            // only grant temporary access. The original is still not copied.
        }
    }

    private void releasePersistedPermissionIfUnused(Track removed) {
        if (removed.sourceUri == null || removed.sourceUri.isEmpty()) return;
        synchronized (tracks) {
            for (Track t : tracks) {
                if (t != removed && removed.sourceUri.equals(t.sourceUri)) return;
            }
        }
        try {
            getContentResolver().releasePersistableUriPermission(
                    Uri.parse(removed.sourceUri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
    }

    private long querySize(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return 0;
    }

    // ---------- v1.7 safe migration: internal copies -> original URIs ----------
    private List<Track> internalCopyCandidates(boolean forceRetry) {
        List<Track> out = new ArrayList<>();
        synchronized (tracks) {
            for (Track t : tracks) {
                if (t.demo) continue;
                if (t.sourceUri != null && !t.sourceUri.isEmpty()) continue;
                if (!forceRetry && t.migrationChecked) continue;
                File f = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
                if (f.isFile() && f.length() > 0) out.add(t);
            }
        }
        return out;
    }

    private boolean hasMediaPermission() {
        String permission = Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_AUDIO"
                : "android.permission.READ_EXTERNAL_STORAGE";
        return checkSelfPermission(permission)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void maybeMigrateInternalCopies(boolean forceRetry) {
        if (migrationRunning) return;
        List<Track> candidates = internalCopyCandidates(forceRetry);
        if (candidates.isEmpty()) return;
        if (!hasMediaPermission()) {
            if (migrationPromptedV17) return;
            migrationPromptedV17 = true;
            saveLibrary();
            new AlertDialog.Builder(this)
                    .setTitle("Liberar espaço das músicas?")
                    .setMessage("As músicas antigas foram copiadas para dentro do app. "
                            + "Com permissão, eu procuro o arquivo original no celular e só apago a cópia "
                            + "se for exatamente a mesma música. Se não achar, a cópia fica guardada.")
                    .setPositiveButton("Permitir", (d, w) -> {
                        String permission = Build.VERSION.SDK_INT >= 33
                                ? "android.permission.READ_MEDIA_AUDIO"
                                : "android.permission.READ_EXTERNAL_STORAGE";
                        try { requestPermissions(new String[]{permission}, REQ_MIGRATION_MEDIA); }
                        catch (Exception ignored) {}
                    })
                    .setNegativeButton("Depois", null)
                    .show();
            return;
        }
        migrationRunning = true;
        toast("Procurando os originais para liberar espaço…");
        new Thread(() -> {
            MigrationResult result = migrateInternalCopiesSync(forceRetry);
            migrationRunning = false;
            runOnUiThread(() -> {
                render();
                if (result.checked > 0) showMigrationResult(result);
            });
        }).start();
    }

    private static class MigrationResult {
        int checked, migrated, retained;
        long freedBytes;
    }

    private static class MediaCandidate {
        Uri uri;
        String name;
        long size;
        String hash;
    }

    /** Blocking. Only deletes an internal copy after an exact SHA-256 match. */
    private synchronized MigrationResult migrateInternalCopiesSync(boolean forceRetry) {
        MigrationResult result = new MigrationResult();
        List<Track> candidates = internalCopyCandidates(forceRetry);
        if (candidates.isEmpty() || !hasMediaPermission()) return result;

        Map<Long, List<MediaCandidate>> bySize = new HashMap<>();
        Cursor cursor = null;
        try {
            String[] projection = {
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.SIZE
            };
            cursor = getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection, null, null, null);
            if (cursor != null) {
                int idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
                int sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE);
                while (cursor.moveToNext()) {
                    MediaCandidate c = new MediaCandidate();
                    c.uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            String.valueOf(cursor.getLong(idIdx)));
                    c.name = cursor.getString(nameIdx);
                    c.size = cursor.isNull(sizeIdx) ? 0 : cursor.getLong(sizeIdx);
                    if (c.size <= 0) c.size = querySize(c.uri);
                    if (c.size > 0) {
                        List<MediaCandidate> list = bySize.get(c.size);
                        if (list == null) { list = new ArrayList<>(); bySize.put(c.size, list); }
                        list.add(c);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }

        for (Track t : candidates) {
            result.checked++;
            File internal = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
            long internalSize = internal.length();
            MediaCandidate match = null;
            try {
                String internalHash = sha256(internal);
                List<MediaCandidate> sameSize = bySize.get(internalSize);
                if (internalHash != null && sameSize != null) {
                    for (MediaCandidate c : sameSize) {
                        if (alreadyHaveUri(c.uri)) continue;
                        if (c.hash == null) c.hash = sha256(c.uri);
                        if (internalHash.equals(c.hash)) { match = c; break; }
                    }
                }
            } catch (Exception ignored) {}

            if (match == null) {
                t.internalCopy = true;
                t.migrationChecked = true;
                result.retained++;
                continue;
            }

            // Save the original URI first and verify it opens before deleting.
            String oldFileName = t.fileName;
            t.sourceUri = match.uri.toString();
            t.sourceName = match.name == null ? t.title : match.name;
            t.sourceSize = match.size;
            t.internalCopy = false;
            t.migrationChecked = true;
            saveLibrary();
            boolean originalOk = false;
            try {
                InputStream in = getContentResolver().openInputStream(match.uri);
                if (in != null) { originalOk = in.read() >= 0; in.close(); }
            } catch (Exception ignored) {}
            if (!originalOk) {
                t.sourceUri = "";
                t.sourceName = "";
                t.sourceSize = 0;
                t.fileName = oldFileName;
                t.internalCopy = true;
                saveLibrary();
                result.retained++;
                continue;
            }
            if (internal.delete()) {
                t.fileName = "";
                result.migrated++;
                result.freedBytes += internalSize;
            } else {
                // Original is linked; keep the internal file as a fallback.
                t.internalCopy = true;
                result.retained++;
            }
            saveLibrary();
        }
        saveLibrary();
        return result;
    }

    private void showMigrationResult(MigrationResult result) {
        String freed = result.freedBytes >= 1024 * 1024
                ? String.format(Locale.ROOT, "%.1f MB", result.freedBytes / 1048576.0)
                : String.format(Locale.ROOT, "%.0f KB", result.freedBytes / 1024.0);
        String msg = "Liberado: " + freed + "\n"
                + "Músicas ligadas ao original: " + result.migrated + "\n"
                + "Cópias mantidas no app: " + result.retained
                + (result.retained > 0
                        ? "\n\nMantive as que não achei o original igualzinho, para não perder nenhuma música."
                        : "");
        new AlertDialog.Builder(this)
                .setTitle("Espaço liberado")
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show();
    }

    private String sha256(File file) {
        try {
            InputStream in = new FileInputStream(file);
            String hash = sha256(in);
            in.close();
            return hash;
        } catch (Exception e) {
            return null;
        }
    }

    private String sha256(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            String hash = sha256(in);
            in.close();
            return hash;
        } catch (Exception e) {
            return null;
        }
    }

    private String sha256(InputStream in) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) digest.update(buf, 0, n);
        StringBuilder out = new StringBuilder();
        for (byte b : digest.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return cursor.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return "Faixa sem título";
    }

    private boolean looksLikeAudio(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".m4a") || n.endsWith(".ogg")
                || n.endsWith(".flac") || n.endsWith(".aac") || n.endsWith(".opus");
    }

    private String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        String ext = name.substring(dot).toLowerCase(Locale.ROOT);
        return ext.length() <= 6 ? ext : "";
    }

    private String cleanTitle(String name) {
        if (name == null || name.trim().isEmpty()) return "Faixa sem título";
        String s = name.trim();
        int dot = s.lastIndexOf('.');
        if (dot > 0) s = s.substring(0, dot);
        return s.replace('_', ' ').trim();
    }

    // ---------- persistence + demo tracks ----------
    private File libraryFile() { return new File(getFilesDir(), "library.json"); }

    private void loadLibrary() {
        try {
            File f = libraryFile();
            if (!f.exists()) {
                seedDemoLibrary();
                saveLibrary();
                return;
            }
            String json = new String(readAll(new FileInputStream(f)), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("tracks");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Track t = new Track();
                    t.id = o.optString("id");
                    t.title = o.optString("title", "Faixa sem título");
                    t.artist = o.optString("artist", "Artista desconhecido");
                    t.album = o.optString("album", "Álbum desconhecido");
                    t.fileName = o.optString("fileName");
                    t.sourceUri = o.optString("sourceUri");
                    t.sourceName = o.optString("sourceName");
                    t.sourceSize = o.optLong("sourceSize");
                    t.durationMs = o.optLong("durationMs");
                    t.addedAt = o.optLong("addedAt");
                    t.playCount = o.optInt("playCount");
                    t.demo = o.optBoolean("demo");
                    t.internalCopy = o.optBoolean("internalCopy", t.sourceUri.isEmpty() && !t.demo);
                    t.migrationChecked = o.optBoolean("migrationChecked");
                    boolean hasOriginal = t.sourceUri != null && !t.sourceUri.isEmpty();
                    boolean hasInternal = t.fileName != null && !t.fileName.isEmpty()
                            && new File(new File(getFilesDir(), "tracks"), t.fileName).exists();
                    if (hasOriginal || hasInternal) tracks.add(t);
                }
            }
            JSONArray pls = root.optJSONArray("playlists");
            if (pls != null) {
                for (int i = 0; i < pls.length(); i++) {
                    JSONObject o = pls.getJSONObject(i);
                    Playlist p = new Playlist();
                    p.id = o.optString("id");
                    p.name = o.optString("name");
                    p.system = o.optBoolean("system");
                    JSONArray ids = o.optJSONArray("trackIds");
                    if (ids != null) for (int j = 0; j < ids.length(); j++) p.trackIds.add(ids.optString(j));
                    playlists.add(p);
                }
            }
            JSONArray hist = root.optJSONArray("history");
            if (hist != null) for (int i = 0; i < hist.length(); i++) history.add(hist.optString(i));
            JSONObject s = root.optJSONObject("settings");
            if (s != null) {
                autoplay = s.optBoolean("autoplay", true);
                shuffle = s.optBoolean("shuffle", false);
                lightTheme = s.optBoolean("lightTheme", false);
                colorTheme = s.optString("colorTheme", lightTheme ? "white" : "blue");
                if (!"white".equals(colorTheme) && !"blue".equals(colorTheme)) colorTheme = "blue";
                language = s.optString("language", "pt");
                repeatMode = s.optInt("repeatMode", 0);
                volume = (float) s.optDouble("volume", 0.85);
                bass = s.optInt("bass", 0);
                treble = s.optInt("treble", 0);
                migrationPromptedV17 = s.optBoolean("migrationPromptedV17");
            }
            ensureSystemPlaylists();
        } catch (Exception e) {
            tracks.clear(); playlists.clear(); history.clear();
            seedDemoLibrary();
            saveLibrary();
        }
    }

    private void ensureSystemPlaylists() {
        if (playlistById(FAVORITES_ID) == null) {
            Playlist fav = new Playlist();
            fav.id = FAVORITES_ID; fav.name = "Favoritos"; fav.system = true;
            playlists.add(0, fav);
        }
        if (playlistById(STUDIO_ID) == null) {
            Playlist studio = new Playlist();
            studio.id = STUDIO_ID; studio.name = "Estúdio 750"; studio.system = true;
            for (Track t : tracks) if (t.demo) studio.trackIds.add(t.id);
            playlists.add(studio);
        }
    }

    private synchronized void saveLibrary() {
        try {
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            synchronized (tracks) {
                for (Track t : tracks) {
                    JSONObject o = new JSONObject();
                    o.put("id", t.id); o.put("title", t.title); o.put("artist", t.artist);
                    o.put("album", t.album); o.put("fileName", t.fileName);
                    o.put("sourceUri", t.sourceUri == null ? "" : t.sourceUri);
                    o.put("sourceName", t.sourceName == null ? "" : t.sourceName);
                    o.put("sourceSize", t.sourceSize);
                    o.put("durationMs", t.durationMs); o.put("addedAt", t.addedAt);
                    o.put("playCount", t.playCount); o.put("demo", t.demo);
                    o.put("internalCopy", t.internalCopy);
                    o.put("migrationChecked", t.migrationChecked);
                    arr.put(o);
                }
            }
            root.put("tracks", arr);
            JSONArray pls = new JSONArray();
            for (Playlist p : playlists) {
                JSONObject o = new JSONObject();
                o.put("id", p.id); o.put("name", p.name); o.put("system", p.system);
                o.put("trackIds", new JSONArray(p.trackIds));
                pls.put(o);
            }
            root.put("playlists", pls);
            root.put("history", new JSONArray(history));
            JSONObject s = new JSONObject();
            s.put("autoplay", autoplay); s.put("shuffle", shuffle); s.put("lightTheme", lightTheme); s.put("colorTheme", colorTheme); s.put("language", language);
            s.put("repeatMode", repeatMode); s.put("volume", volume); s.put("bass", bass); s.put("treble", treble);
            s.put("migrationPromptedV17", migrationPromptedV17);
            root.put("settings", s);
            FileOutputStream out = new FileOutputStream(libraryFile());
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
    }

    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private void seedDemoLibrary() {
        String[][] demos = {
                {"Frequência 750", "Ambient"},
                {"Noite no Estúdio", "Lo-fi"},
                {"Linha do Tempo", "Groove"}
        };
        Playlist fav = new Playlist();
        fav.id = FAVORITES_ID; fav.name = "Favoritos"; fav.system = true;
        Playlist studio = new Playlist();
        studio.id = STUDIO_ID; studio.name = "Estúdio 750"; studio.system = true;
        playlists.add(fav);
        playlists.add(studio);
        for (int i = 0; i < demos.length; i++) {
            try {
                String id = "demo_" + (i + 1);
                String fileName = id + ".wav";
                File dir = new File(getFilesDir(), "tracks");
                if (!dir.exists()) dir.mkdirs();
                writeDemoWav(new File(dir, fileName), i);
                Track t = new Track();
                t.id = id;
                t.title = demos[i][0];
                t.artist = "Estúdio 750";
                t.album = "Sessões Lite";
                t.fileName = fileName;
                t.internalCopy = true;
                t.migrationChecked = true;
                t.durationMs = 8000;
                t.addedAt = System.currentTimeMillis();
                t.demo = true;
                tracks.add(t);
                studio.trackIds.add(id);
            } catch (Exception ignored) {}
        }
    }

    private void writeDemoWav(File file, int kind) throws Exception {
        int sr = 22050;
        int seconds = 8;
        int n = sr * seconds;
        double[] left = new double[n];
        double[] right = new double[n];
        if (kind == 0) {
            double[][] chords = {{220, 261.63, 329.63}, {174.61, 220, 261.63}, {196, 246.94, 293.66}, {164.81, 196, 246.94}};
            int bar = n / chords.length;
            for (int c = 0; c < chords.length; c++) {
                for (int i = 0; i < bar; i++) {
                    double e = Math.min(1, Math.min(i / (0.08 * bar), (bar - i) / (0.2 * bar))) * 0.16;
                    double l = 0, r = 0;
                    for (double f : chords[c]) {
                        l += Math.sin(2 * Math.PI * f * (c * bar + i) / sr) * e;
                        r += Math.sin(2 * Math.PI * f * 1.003 * (c * bar + i) / sr) * e;
                    }
                    left[c * bar + i] = l;
                    right[c * bar + i] = r;
                }
            }
        } else if (kind == 1) {
            double[] scale = {220, 246.94, 261.63, 293.66, 329.63, 349.23, 392, 440};
            int[] pattern = {0, 2, 4, 2, 5, 4, 3, 2, 0, 4, 7, 5, 4, 2, 1, 0};
            int step = (int) (sr * 0.32);
            for (int i = 0; i < n; i++) {
                double drone = Math.sin(2 * Math.PI * 110 * i / sr) * 0.07;
                left[i] = drone; right[i] = drone;
            }
            for (int p = 0; p < pattern.length; p++) {
                int start = (int) (sr * 0.25) + p * step;
                int len = (int) (sr * 0.55);
                double f = scale[pattern[p]];
                for (int i = 0; i < len && start + i < n; i++) {
                    double s = Math.sin(2 * Math.PI * f * i / sr) * Math.exp(-i / (sr * 0.22)) * 0.28;
                    if (p % 2 == 0) left[start + i] += s; else right[start + i] += s;
                    left[start + i] += s * 0.35;
                    right[start + i] += s * 0.35;
                }
            }
        } else {
            int beat = (int) (sr * 60.0 / 96.0);
            double[] bassNotes = {98, 98, 87.31, 110};
            Random random = new Random(750);
            for (int b = 0; b * beat < n; b++) {
                int start = b * beat;
                for (int i = 0; i < beat && start + i < n; i++) {
                    double t = i / (double) sr;
                    double kick = Math.sin(2 * Math.PI * 140 * Math.exp(-t * 18) * t) * Math.exp(-t * 8) * 0.45;
                    left[start + i] += kick;
                    right[start + i] += kick;
                    if (b % 2 == 1 && i < sr * 0.04) {
                        double hat = (random.nextDouble() * 2 - 1) * Math.exp(-i / (sr * 0.012)) * 0.08;
                        left[start + i] += hat;
                        right[start + i] += hat * 0.7;
                    }
                    if (b % 4 == 0) {
                        double note = bassNotes[(b / 4) % bassNotes.length];
                        double bassTone = Math.sin(2 * Math.PI * note * i / sr) * Math.exp(-t * 2.2) * 0.22;
                        left[start + i] += bassTone;
                        right[start + i] += bassTone;
                    }
                }
            }
        }
        BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(file));
        int dataSize = n * 4;
        writeAscii(out, "RIFF"); writeIntLE(out, 36 + dataSize); writeAscii(out, "WAVE");
        writeAscii(out, "fmt "); writeIntLE(out, 16); writeShortLE(out, 1); writeShortLE(out, 2);
        writeIntLE(out, sr); writeIntLE(out, sr * 4); writeShortLE(out, 4); writeShortLE(out, 16);
        writeAscii(out, "data"); writeIntLE(out, dataSize);
        for (int i = 0; i < n; i++) {
            writeShortLE(out, clamp16(left[i]));
            writeShortLE(out, clamp16(right[i]));
        }
        out.close();
    }

    private int clamp16(double v) {
        v = Math.max(-1, Math.min(1, v));
        return (int) (v < 0 ? v * 0x8000 : v * 0x7fff);
    }
    private void writeAscii(OutputStream out, String s) throws Exception { out.write(s.getBytes(StandardCharsets.US_ASCII)); }
    private void writeIntLE(OutputStream out, int v) throws Exception {
        out.write(v & 0xff); out.write((v >> 8) & 0xff); out.write((v >> 16) & 0xff); out.write((v >> 24) & 0xff);
    }
    private void writeShortLE(OutputStream out, int v) throws Exception {
        out.write(v & 0xff); out.write((v >> 8) & 0xff);
    }

    // ---------- cover art ----------
    class CoverView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap bitmap = null;
        private String coverTrackId = null;

        CoverView(Activity activity) { super(activity); }

        void setTrack(final Track t, int sizePx) {
            if (t == null) return;
            coverTrackId = t.id;
            CoverCache.Callback cb = bmp -> {
                if (t.id.equals(coverTrackId)) {
                    bitmap = bmp;
                    invalidate();
                }
            };
            Bitmap cached;
            if (t.sourceUri != null && !t.sourceUri.isEmpty()) {
                cached = CoverCache.getAsync(t.id, Uri.parse(t.sourceUri), sizePx, cb);
            } else {
                File f = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
                cached = CoverCache.getAsync(t.id, f, sizePx, cb);
            }
            if (cached != null) bitmap = cached;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f;
            if (bitmap != null && !bitmap.isRecycled()) {
                Path clip = new Path();
                clip.addRoundRect(new RectF(0, 0, w, h), r * 0.18f, r * 0.18f, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clip);
                int side = Math.min(bitmap.getWidth(), bitmap.getHeight());
                int sx = (bitmap.getWidth() - side) / 2;
                int sy = (bitmap.getHeight() - side) / 2;
                canvas.drawBitmap(bitmap,
                        new Rect(sx, sy, sx + side, sy + side),
                        new RectF(0, 0, w, h), paint);
                canvas.restore();
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(whiteTheme() ? 0xFFDCEBFF : 0xFF0D2B57);
            canvas.drawRoundRect(0, 0, w, h, r * 0.18f, r * 0.18f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(r * 0.16f);
            paint.setColor(0xFF526870);
            canvas.drawCircle(cx, cy, r * 0.72f, paint);
            paint.setStrokeWidth(r * 0.045f);
            paint.setColor(beige());
            canvas.drawCircle(cx, cy, r * 0.42f, paint);
            paint.setStrokeWidth(r * 0.055f);
            canvas.drawLine(cx - r * 0.48f, cy + r * 0.28f, cx + r * 0.12f, cy - r * 0.42f, paint);
            canvas.drawLine(cx + r * 0.12f, cy - r * 0.42f, cx + r * 0.38f, cy + r * 0.52f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFE8DCC8);
            canvas.drawCircle(cx, cy, r * 0.11f, paint);
        }
    }
}
