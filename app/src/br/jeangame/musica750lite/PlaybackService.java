package br.jeangame.musica750lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.database.Cursor;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.audiofx.Equalizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground media playback service: music keeps playing with the screen
 * off / app in background, with notification + lock-screen controls via
 * a platform MediaSession. No internet, no external libraries.
 * The Activity sends commands as intents and listens for state broadcasts;
 * same-process static access is used only for cheap position polling.
 */
public class PlaybackService extends Service {
    static final String ACTION_PLAY = "br.jeangame.musica750lite.PLAY";
    static final String ACTION_TOGGLE = "br.jeangame.musica750lite.TOGGLE";
    static final String ACTION_NEXT = "br.jeangame.musica750lite.NEXT";
    static final String ACTION_PREV = "br.jeangame.musica750lite.PREV";
    static final String ACTION_SEEK = "br.jeangame.musica750lite.SEEK";
    static final String ACTION_SETTINGS = "br.jeangame.musica750lite.SETTINGS";
    static final String ACTION_STOP = "br.jeangame.musica750lite.STOP";

    static final String BROADCAST_STATE = "br.jeangame.musica750lite.STATE";
    static final String BROADCAST_STARTED = "br.jeangame.musica750lite.STARTED";
    static final String BROADCAST_MISSING = "br.jeangame.musica750lite.MISSING";

    private static final String CHANNEL_ID = "playback";
    private static final int NOTIF_ID = 750;

    private static PlaybackService instance;
    static PlaybackService instance() { return instance; }

    static class SrvTrack {
        String id, title, artist, album, fileName, sourceUri;
        long durationMs;
        boolean demo;
        boolean internalCopy;
    }

    private MediaPlayer player;
    private Equalizer equalizer;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean resumeOnFocusGain = false;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private final List<String> queue = new ArrayList<>();
    private String currentId = null;
    private SrvTrack current = null;
    private boolean playing = false;
    private Bitmap currentCover = null;

    // Settings mirrored from the Activity / library.json
    private boolean autoplay = true;
    private boolean shuffle = false;
    private int repeatMode = 0;
    private float volume = 0.85f;
    private int bass = 0;
    private int treble = 0;

    // ---- cheap same-process state for the UI ----
    String currentId() { return currentId; }
    boolean isPlaying() { return playing; }
    int positionMs() {
        if (player == null) return 0;
        try { return player.getCurrentPosition(); } catch (Exception e) { return 0; }
    }
    int durationMs() {
        if (player == null) return current != null ? (int) current.durationMs : 0;
        try { return player.getDuration(); } catch (Exception e) { return 0; }
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        CoverCache.init(this);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        createChannel();
        session = new MediaSession(this, "Musica750Lite");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { stopPlayback(); }
        });
        session.setActive(true);
        loadSettingsFromLibrary();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            if (current == null) stopSelf();
            return START_NOT_STICKY;
        }
        applySettingsExtras(intent);
        ensureForeground();
        String action = intent.getAction();
        if (ACTION_PLAY.equals(action)) {
            String id = intent.getStringExtra("trackId");
            ArrayList<String> q = intent.getStringArrayListExtra("queue");
            queue.clear();
            if (q != null && !q.isEmpty()) queue.addAll(q);
            else if (id != null) queue.add(id);
            if (!playFrom(id)) stopPlayback();
        } else if (ACTION_TOGGLE.equals(action)) {
            if (player == null && current != null) startTrack(current, false);
            else if (playing) pause();
            else resume();
        } else if (ACTION_NEXT.equals(action)) {
            step(1);
        } else if (ACTION_PREV.equals(action)) {
            prev();
        } else if (ACTION_SEEK.equals(action)) {
            seekTo(intent.getIntExtra("pos", 0));
        } else if (ACTION_SETTINGS.equals(action)) {
            applyVolume();
            applyEq();
            updateNotification();
        } else if (ACTION_STOP.equals(action)) {
            stopPlayback();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        releasePlayer();
        if (session != null) { session.setActive(false); session.release(); session = null; }
        abandonFocus();
        io.shutdownNow();
        super.onDestroy();
    }

    // Keep playing when the app is swiped from recents.
    @Override public void onTaskRemoved(Intent rootIntent) { /* foreground service stays */ }

    // ---------- library lookup (read-only; Activity owns writes) ----------
    private Map<String, SrvTrack> loadTracks() {
        Map<String, SrvTrack> map = new HashMap<>();
        try {
            File f = new File(getFilesDir(), "library.json");
            if (!f.exists()) return map;
            JSONObject root = new JSONObject(new String(readAll(f), StandardCharsets.UTF_8));
            JSONArray arr = root.optJSONArray("tracks");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    SrvTrack t = new SrvTrack();
                    t.id = o.optString("id");
                    t.title = o.optString("title", "Faixa sem título");
                    t.artist = o.optString("artist", "Artista desconhecido");
                    t.album = o.optString("album", "");
                    t.fileName = o.optString("fileName");
                    t.sourceUri = o.optString("sourceUri");
                    t.durationMs = o.optLong("durationMs");
                    t.demo = o.optBoolean("demo");
                    t.internalCopy = o.optBoolean("internalCopy",
                            t.sourceUri.isEmpty() && !t.demo);
                    map.put(t.id, t);
                }
            }
        } catch (Exception ignored) {}
        return map;
    }

    private void loadSettingsFromLibrary() {
        try {
            File f = new File(getFilesDir(), "library.json");
            if (!f.exists()) return;
            JSONObject root = new JSONObject(new String(readAll(f), StandardCharsets.UTF_8));
            JSONObject s = root.optJSONObject("settings");
            if (s != null) {
                autoplay = s.optBoolean("autoplay", true);
                shuffle = s.optBoolean("shuffle", false);
                repeatMode = s.optInt("repeatMode", 0);
                volume = (float) s.optDouble("volume", 0.85);
                bass = s.optInt("bass", 0);
                treble = s.optInt("treble", 0);
            }
        } catch (Exception ignored) {}
    }

    private byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private SrvTrack resolve(String id) {
        if (id == null) return null;
        return loadTracks().get(id);
    }

    private void applySettingsExtras(Intent intent) {
        if (intent.hasExtra("autoplay")) autoplay = intent.getBooleanExtra("autoplay", autoplay);
        if (intent.hasExtra("shuffle")) shuffle = intent.getBooleanExtra("shuffle", shuffle);
        if (intent.hasExtra("repeatMode")) repeatMode = intent.getIntExtra("repeatMode", repeatMode);
        if (intent.hasExtra("volume")) volume = intent.getFloatExtra("volume", volume);
        if (intent.hasExtra("bass")) bass = intent.getIntExtra("bass", bass);
        if (intent.hasExtra("treble")) treble = intent.getIntExtra("treble", treble);
    }

    // ---------- v1.8 deleted-original handling ----------
    // Confirmed-missing songs are dropped from the queue and reported
    // to the Activity for silent library removal; playback skips to
    // the next valid song with no error toast. Ambiguous permission
    // errors keep the song.
    private boolean isConfirmedMissing(SrvTrack t) {
        File internal = new File(new File(getFilesDir(), "tracks"),
                t.fileName == null ? "" : t.fileName);
        if (t.demo || t.internalCopy || internal.exists()) return false;
        if (t.sourceUri == null || t.sourceUri.isEmpty()) return true;
        Uri uri;
        try { uri = Uri.parse(t.sourceUri); } catch (Exception e) { return false; }
        if ("file".equals(uri.getScheme())) {
            String path = uri.getPath();
            return path == null || !new File(path).exists();
        }
        if ("media".equals(uri.getAuthority())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(uri,
                        new String[]{MediaStore.Audio.Media._ID}, null, null, null);
                if (c == null) return false;
                if (!c.moveToFirst()) return true;
            } catch (Exception e) {
                return false;
            } finally {
                if (c != null) c.close();
            }
            // Row may be stale after a move: confirm the bytes open.
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) return false;
                int first = in.read();
                in.close();
                return first < 0;
            } catch (FileNotFoundException e) {
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return false;
            int first = in.read();
            in.close();
            return first < 0;
        } catch (FileNotFoundException e) {
            return true;
        } catch (SecurityException e) {
            Cursor c = null;
            try {
                c = getContentResolver().query(uri,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                return c != null && !c.moveToFirst();
            } catch (Exception ignored) {
                return false;
            } finally {
                if (c != null) c.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private void broadcastMissing(String trackId) {
        Intent i = new Intent(BROADCAST_MISSING);
        i.setPackage(getPackageName());
        i.putExtra("trackId", trackId);
        sendBroadcast(i);
    }

    /** Play id, or silently skip forward in the queue past deleted songs. */
    private boolean playFrom(String id) {
        int start = Math.max(0, queue.indexOf(id));
        Set<String> tried = new HashSet<>();
        for (int n = 0; n < queue.size(); n++) {
            String candidateId = queue.get((start + n) % queue.size());
            if (!tried.add(candidateId)) continue;
            SrvTrack t = resolve(candidateId);
            if (t == null) {
                queue.remove(candidateId);
                broadcastMissing(candidateId);
                n--;
                continue;
            }
            if (startTrack(t, true)) return true;
            if (!queue.contains(candidateId)) n--; // missing: already dropped
            else return false; // ambiguous failure: keep song, stay paused
        }
        return false;
    }

    // ---------- playback ----------
    private boolean startTrack(SrvTrack t, boolean countPlay) {
        try {
            releasePlayer();
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            File f = new File(new File(getFilesDir(), "tracks"), t.fileName == null ? "" : t.fileName);
            if (t.sourceUri != null && !t.sourceUri.isEmpty()) {
                player.setDataSource(this, Uri.parse(t.sourceUri));
            } else {
                player.setDataSource(f.getAbsolutePath());
            }
            player.prepare();
            if (t.durationMs <= 0) t.durationMs = player.getDuration();
            applyVolume();
            applyEq();
            player.setOnCompletionListener(mp -> onEnded());
            player.setOnErrorListener((mp, what, extra) -> {
                // File deleted while playing: skip silently to the next
                // valid song; any other error just pauses, no toast.
                final SrvTrack failed = current;
                playing = false;
                releasePlayer();
                if (failed == null) { broadcastState(); return true; }
                io.execute(() -> {
                    boolean missing = isConfirmedMissing(failed);
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (missing) {
                            int idx = queue.indexOf(failed.id);
                            String nextId = queue.size() > 1 && idx >= 0
                                    ? queue.get((idx + 1) % queue.size()) : null;
                            queue.remove(failed.id);
                            broadcastMissing(failed.id);
                            if (nextId == null || !playFrom(nextId)) stopPlayback();
                        } else {
                            updateSession();
                            broadcastState();
                        }
                    });
                });
                return true;
            });
            requestFocus();
            player.start();
            current = t;
            currentId = t.id;
            playing = true;
            currentCover = null;
            loadCoverAsync(t, f);
            updateSession();
            updateNotification();
            broadcastState();
            if (countPlay) {
                Intent started = new Intent(BROADCAST_STARTED);
                started.setPackage(getPackageName());
                started.putExtra("trackId", t.id);
                sendBroadcast(started);
            }
            return true;
        } catch (Exception e) {
            playing = false;
            releasePlayer();
            if (isConfirmedMissing(t)) {
                queue.remove(t.id);
                if (t.id.equals(currentId)) { current = null; currentId = null; }
                broadcastMissing(t.id);
            } else {
                current = t;
                currentId = t.id;
                updateSession();
                broadcastState();
            }
            return false;
        }
    }

    private void loadCoverAsync(final SrvTrack t, final File f) {
        io.execute(() -> {
            Bitmap bmp = (t.sourceUri != null && !t.sourceUri.isEmpty())
                    ? CoverCache.loadSync(t.id, Uri.parse(t.sourceUri), 256)
                    : CoverCache.loadSync(t.id, f, 256);
            if (bmp != null && t.id.equals(currentId)) {
                currentCover = bmp;
                updateSession();
                updateNotification();
            }
        });
    }

    private void resume() {
        if (player == null) {
            if (current != null && !startTrack(current, false)
                    && !queue.contains(currentId)) {
                // Current song was deleted: skip to the next valid one.
                if (queue.isEmpty() || !playFrom(queue.get(0))) stopPlayback();
            }
            return;
        }
        try {
            requestFocus();
            player.start();
            playing = true;
        } catch (Exception e) {
            if (current != null) {
                if (!startTrack(current, false) && !queue.contains(currentId)
                        && (queue.isEmpty() || !playFrom(queue.get(0)))) {
                    stopPlayback();
                }
                return;
            }
        }
        updateSession();
        updateNotification();
        broadcastState();
    }

    private void pause() {
        if (player != null) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        playing = false;
        updateSession();
        updateNotification();
        broadcastState();
    }

    private void seekTo(int pos) {
        if (player == null) return;
        try { player.seekTo(Math.max(0, pos)); } catch (Exception ignored) {}
        updateSession();
        broadcastState();
    }

    private void prev() {
        if (player != null && positionMs() > 3000) { seekTo(0); return; }
        step(-1);
    }

    private void step(int dir) {
        if (queue.isEmpty()) return;
        int idx = queue.indexOf(currentId);
        if (idx < 0) idx = 0;
        Set<String> tried = new HashSet<>();
        if (currentId != null) tried.add(currentId);
        Random r = shuffle ? new Random() : null;
        while (tried.size() < queue.size()) {
            int next;
            if (r != null && queue.size() > 1) {
                do { next = r.nextInt(queue.size()); }
                while (tried.contains(queue.get(next)));
            } else {
                next = Math.floorMod(idx + dir, queue.size());
                if (tried.contains(queue.get(next))) {
                    // Walked the whole queue; only the current song is left.
                    if (queue.size() == 1) {
                        SrvTrack only = resolve(queue.get(next));
                        if (only != null && startTrack(only, true)) return;
                        if (!queue.isEmpty()) return;
                        stopPlayback();
                    }
                    return;
                }
            }
            String candidateId = queue.get(next);
            tried.add(candidateId);
            SrvTrack t = resolve(candidateId);
            if (t == null) {
                queue.remove(candidateId);
                broadcastMissing(candidateId);
                if (queue.isEmpty()) { stopPlayback(); return; }
                idx = Math.min(idx, queue.size() - 1);
                continue;
            }
            if (startTrack(t, true)) return;
            if (!queue.contains(candidateId)) {
                // Deleted song dropped; keep stepping in the same direction.
                if (queue.isEmpty()) { stopPlayback(); return; }
                idx = Math.min(next, queue.size() - 1);
                if (dir < 0) idx = Math.floorMod(next, queue.size());
                continue;
            }
            return; // ambiguous failure: song kept, stay paused
        }
        if (queue.isEmpty()) stopPlayback();
    }

    private void onEnded() {
        if (repeatMode == 1 && player != null) {
            try {
                player.seekTo(0);
                player.start();
                playing = true;
                updateSession();
                updateNotification();
                broadcastState();
                return;
            } catch (Exception ignored) {}
        }
        if (autoplay || repeatMode == 2) step(1);
        else pause();
    }

    private void stopPlayback() {
        releasePlayer();
        playing = false;
        current = null;
        currentId = null;
        currentCover = null;
        abandonFocus();
        updateSession();
        broadcastState();
        stopForeground(true);
        stopSelf();
    }

    private void releasePlayer() {
        if (equalizer != null) {
            try { equalizer.release(); } catch (Exception ignored) {}
            equalizer = null;
        }
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
    }

    private void applyVolume() {
        if (player != null) {
            try { player.setVolume(volume, volume); } catch (Exception ignored) {}
        }
    }

    private void applyEq() {
        if (player == null) return;
        try {
            if (equalizer == null) {
                equalizer = new Equalizer(0, player.getAudioSessionId());
                equalizer.setEnabled(true);
            }
            short bands = equalizer.getNumberOfBands();
            short[] range = equalizer.getBandLevelRange();
            for (short b = 0; b < bands; b++) {
                int db = b < bands / 2 ? bass : treble;
                int level = Math.max(range[0], Math.min(range[1], db * 100));
                equalizer.setBandLevel(b, (short) level);
            }
        } catch (Exception ignored) {}
    }

    // ---------- audio focus ----------
    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (playing) { resumeOnFocusGain = true; pause(); }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocusGain) { resumeOnFocusGain = false; resume(); }
        }
    };

    private void requestFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                    .build())
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {}
    }

    private void abandonFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {}
    }

    // ---------- media session + notification ----------
    private void updateSession() {
        if (session == null) return;
        if (current != null) {
            MediaMetadata.Builder md = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, current.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, current.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs());
            if (currentCover != null) {
                md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, currentCover);
                md.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, currentCover);
            }
            session.setMetadata(md.build());
        }
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_STOP;
        int state = playing ? PlaybackState.STATE_PLAYING
                : (current != null ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_STOPPED);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, positionMs(), playing ? 1f : 0f)
                .build());
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Reprodução", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Controles da música tocando");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent i = new Intent(this, PlaybackService.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    /** startForegroundService() obliges us to call startForeground() quickly,
        even for commands that end up not playing anything. */
    private void ensureForeground() {
        if (current != null) { updateNotification(); return; }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle("Música750 Lite")
                .setOnlyAlertOnce(true);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, b.build(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, b.build());
            }
        } catch (Exception ignored) {}
    }

    private void updateNotification() {
        if (current == null) return;
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open, piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(current.title)
                .setContentText(current.artist)
                .setContentIntent(contentIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(playing)
                .addAction(R.drawable.ic_prev, "Anterior", serviceIntent(ACTION_PREV, 1))
                .addAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        playing ? "Pausar" : "Tocar", serviceIntent(ACTION_TOGGLE, 2))
                .addAction(R.drawable.ic_next, "Próxima", serviceIntent(ACTION_NEXT, 3))
                .addAction(R.drawable.ic_close, "Fechar", serviceIntent(ACTION_STOP, 4));
        if (currentCover != null) b.setLargeIcon(currentCover);
        if (session != null) {
            b.setStyle(new Notification.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2));
        }
        Notification notification = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } catch (Exception e) {
            // If foreground start is refused (rare), still post the notification.
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                try { nm.notify(NOTIF_ID, notification); } catch (Exception ignored) {}
            }
        }
    }

    private void broadcastState() {
        Intent i = new Intent(BROADCAST_STATE);
        i.setPackage(getPackageName());
        i.putExtra("trackId", currentId);
        i.putExtra("playing", playing);
        sendBroadcast(i);
    }
}
