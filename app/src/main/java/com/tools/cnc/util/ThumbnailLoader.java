package com.tools.cnc.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Decodes and caches the small square thumbnails the file picker shows for image
 * rows.
 *
 * <p>Kept deliberately small: a down-sampled decode ({@code inSampleSize}) off the
 * main thread, an {@link LruCache} bounded by a slice of the heap, and a set of
 * files that failed to decode so a broken/unsupported image (e.g. HEIC below
 * API 28) is not retried every time the row scrolls back into view.</p>
 *
 * <p>Callers must guard against recycled rows: {@link #load} posts its result on
 * the main thread and the adapter compares the view tag before binding it.</p>
 */
public final class ThumbnailLoader {

    private static final int THREAD_COUNT = 2;
    /** Upper bound for the bitmap cache: 12 MB, or an eighth of the heap if smaller. */
    private static final int MAX_CACHE_KB = 12 * 1024;

    public interface Callback {
        /** Called on the main thread; {@code bitmap} is {@code null} when decoding failed. */
        void onResult(@Nullable Bitmap bitmap);
    }

    private static volatile ThumbnailLoader instance;

    private final LruCache<String, Bitmap> cache;
    private final Set<String> failed = Collections.synchronizedSet(new HashSet<>());
    private final ExecutorService executor;
    private final Handler main = new Handler(Looper.getMainLooper());

    private ThumbnailLoader() {
        int heapKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheKb = Math.max(1024, Math.min(MAX_CACHE_KB, heapKb / 8));
        cache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
        executor = Executors.newFixedThreadPool(THREAD_COUNT, runnable -> {
            Thread thread = new Thread(runnable, "file-thumb");
            thread.setDaemon(true);
            return thread;
        });
    }

    public static ThumbnailLoader get() {
        if (instance == null) {
            synchronized (ThumbnailLoader.class) {
                if (instance == null) {
                    instance = new ThumbnailLoader();
                }
            }
        }
        return instance;
    }

    /** Cache key that also changes when the file is overwritten (mtime / size). */
    public static String keyOf(File file) {
        return file.getAbsolutePath() + '#' + file.lastModified() + '#' + file.length();
    }

    /**
     * Loads a thumbnail for {@code file}, at most roughly {@code targetPx} pixels on
     * its shorter side. Cached results (and known failures) answer immediately on
     * the calling thread; a fresh decode runs on a worker and reports to the main
     * thread.
     */
    public void load(File file, int targetPx, Callback callback) {
        if (file == null || !file.isFile()) {
            callback.onResult(null);
            return;
        }
        final String key = keyOf(file);
        Bitmap cached = cache.get(key);
        if (cached != null) {
            callback.onResult(cached);
            return;
        }
        if (failed.contains(key)) {
            callback.onResult(null);
            return;
        }
        executor.execute(() -> {
            Bitmap bitmap = decode(file, targetPx);
            if (bitmap != null) {
                cache.put(key, bitmap);
            } else {
                failed.add(key);
            }
            main.post(() -> callback.onResult(bitmap));
        });
    }

    /**
     * Decodes a down-sampled bitmap. Only ever scales by powers of two relative to
     * the shortest side, which is all a square centre-cropped tile needs: the
     * shortest side is what fills the tile.
     */
    @Nullable
    private static Bitmap decode(File file, int targetPx) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int shortest = Math.min(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (shortest / (sample * 2) >= targetPx) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            // A thumbnail never needs the full 32-bit colour: RGB_565 halves the
            // cache footprint and banding is invisible at 44dp.
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (Throwable t) {
            // OutOfMemoryError / corrupt files: fall back to the type icon.
            return null;
        }
    }
}
