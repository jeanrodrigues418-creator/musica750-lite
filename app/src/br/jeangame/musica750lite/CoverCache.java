package br.jeangame.musica750lite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Embedded cover art with a tiny memory LRU + on-disk thumbnail cache.
 * Thumbnails are decoded sampled (never full-size) so RAM stays low.
 * Art is read from the original URI (or a retained internal copy) on
 * first display, then cached as a small thumbnail only.
 */
final class CoverCache {
    interface Callback { void onCover(Bitmap bitmap); }

    private static Context appContext;
    // Hard cap ~1 MB of thumbnails total, whatever the mix of sizes.
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private static final Set<String> NO_COVER = new HashSet<>();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private CoverCache() {}

    static synchronized void init(Context context) {
        if (appContext == null) appContext = context.getApplicationContext();
    }

    private static File cacheFile(String trackId, int sizePx) {
        File dir = new File(appContext.getCacheDir(), "covers");
        if (!dir.exists()) dir.mkdirs();
        String safe = trackId.replaceAll("[^A-Za-z0-9_.-]", "_");
        return new File(dir, safe + "_" + sizePx + ".jpg");
    }

    private static File noCoverFile(String trackId) {
        File dir = new File(appContext.getCacheDir(), "covers");
        if (!dir.exists()) dir.mkdirs();
        String safe = trackId.replaceAll("[^A-Za-z0-9_.-]", "_");
        return new File(dir, safe + ".none");
    }

    /** Returns cached bitmap immediately or null; loads async and calls back on main thread. */
    static Bitmap getAsync(final String trackId, final File audioFile, final int sizePx, final Callback cb) {
        if (trackId == null || audioFile == null || appContext == null) return null;
        String key = trackId + "_" + sizePx;
        Bitmap hit = MEM.get(key);
        if (hit != null) return hit;
        synchronized (NO_COVER) { if (NO_COVER.contains(trackId)) return null; }
        IO.execute(() -> {
            Bitmap bmp = loadSync(trackId, audioFile, sizePx);
            if (bmp != null) {
                MEM.put(key, bmp);
                MAIN.post(() -> cb.onCover(bmp));
            }
        });
        return null;
    }

    static Bitmap getAsync(final String trackId, final Uri audioUri, final int sizePx, final Callback cb) {
        if (trackId == null || audioUri == null || appContext == null) return null;
        String key = trackId + "_" + sizePx;
        Bitmap hit = MEM.get(key);
        if (hit != null) return hit;
        synchronized (NO_COVER) { if (NO_COVER.contains(trackId)) return null; }
        IO.execute(() -> {
            Bitmap bmp = loadSync(trackId, audioUri, sizePx);
            if (bmp != null) {
                MEM.put(key, bmp);
                MAIN.post(() -> cb.onCover(bmp));
            }
        });
        return null;
    }

    static Bitmap loadSync(String trackId, Uri audioUri, int sizePx) {
        if (trackId == null || audioUri == null || appContext == null) return null;
        String key = trackId + "_" + sizePx;
        Bitmap hit = MEM.get(key);
        if (hit != null) return hit;
        try {
            File cached = cacheFile(trackId, sizePx);
            if (cached.exists() && cached.length() > 0) {
                Bitmap bmp = BitmapFactory.decodeFile(cached.getAbsolutePath());
                if (bmp != null) { MEM.put(key, bmp); return bmp; }
            }
            if (noCoverFile(trackId).exists()) {
                synchronized (NO_COVER) { NO_COVER.add(trackId); }
                return null;
            }
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            byte[] art;
            try {
                mmr.setDataSource(appContext, audioUri);
                art = mmr.getEmbeddedPicture();
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
            if (art == null || art.length == 0) {
                try { noCoverFile(trackId).createNewFile(); } catch (Exception ignored) {}
                synchronized (NO_COVER) { NO_COVER.add(trackId); }
                return null;
            }
            Bitmap bmp = decodeSampled(art, sizePx);
            if (bmp == null) return null;
            try {
                FileOutputStream out = new FileOutputStream(cached);
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out);
                out.close();
            } catch (Exception ignored) {}
            MEM.put(key, bmp);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    /** Blocking load (disk cache -> embedded art). Call off the UI thread when possible. */
    static Bitmap loadSync(String trackId, File audioFile, int sizePx) {
        if (trackId == null || audioFile == null || appContext == null) return null;
        String key = trackId + "_" + sizePx;
        Bitmap hit = MEM.get(key);
        if (hit != null) return hit;
        try {
            File cached = cacheFile(trackId, sizePx);
            if (cached.exists() && cached.length() > 0) {
                Bitmap bmp = BitmapFactory.decodeFile(cached.getAbsolutePath());
                if (bmp != null) { MEM.put(key, bmp); return bmp; }
            }
            if (noCoverFile(trackId).exists()) {
                synchronized (NO_COVER) { NO_COVER.add(trackId); }
                return null;
            }
            if (!audioFile.exists()) return null;
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            byte[] art;
            try {
                mmr.setDataSource(audioFile.getAbsolutePath());
                art = mmr.getEmbeddedPicture();
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
            if (art == null || art.length == 0) {
                try { noCoverFile(trackId).createNewFile(); } catch (Exception ignored) {}
                synchronized (NO_COVER) { NO_COVER.add(trackId); }
                return null;
            }
            Bitmap bmp = decodeSampled(art, sizePx);
            if (bmp == null) return null;
            // Persist thumbnail so next launch is instant and cheap.
            try {
                FileOutputStream out = new FileOutputStream(cached);
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out);
                out.close();
            } catch (Exception ignored) {}
            MEM.put(key, bmp);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap decodeSampled(byte[] data, int targetPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int sample = 1;
        int w = bounds.outWidth, h = bounds.outHeight;
        while (w / (sample * 2) >= targetPx && h / (sample * 2) >= targetPx) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565; // half the RAM of ARGB_8888
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        if (bmp == null) return null;
        // Center-crop to square, capped at target size.
        int side = Math.min(bmp.getWidth(), bmp.getHeight());
        int x = (bmp.getWidth() - side) / 2;
        int y = (bmp.getHeight() - side) / 2;
        Bitmap square = Bitmap.createBitmap(bmp, x, y, side, side);
        if (square != bmp) bmp.recycle();
        if (side > targetPx) {
            Bitmap scaled = Bitmap.createScaledBitmap(square, targetPx, targetPx, true);
            if (scaled != square) square.recycle();
            return scaled;
        }
        return square;
    }

    static void evict(String trackId) {
        if (trackId == null || appContext == null) return;
        synchronized (NO_COVER) { NO_COVER.remove(trackId); }
        IO.execute(() -> {
            for (int size : new int[]{96, 256, 384}) {
                try { cacheFile(trackId, size).delete(); } catch (Exception ignored) {}
            }
            try { noCoverFile(trackId).delete(); } catch (Exception ignored) {}
        });
    }
}
