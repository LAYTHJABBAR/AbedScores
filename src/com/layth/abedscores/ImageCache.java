package com.layth.abedscores;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny async logo loader with an in-memory cache. Failures leave a placeholder. */
final class ImageCache {

    private static final int MAX_ENTRIES = 250;
    private static final Map<String, Bitmap> CACHE = new HashMap<>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ColorDrawable PLACEHOLDER = new ColorDrawable(Color.TRANSPARENT);

    private ImageCache() {}

    static void load(final String url, final ImageView view) {
        view.setTag(url);
        if (url == null || url.isEmpty()) {
            view.setImageDrawable(PLACEHOLDER);
            return;
        }
        Bitmap cached;
        synchronized (CACHE) { cached = CACHE.get(url); }
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(PLACEHOLDER);
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap bmp = download(url);
                if (bmp == null) return;
                synchronized (CACHE) {
                    if (CACHE.size() >= MAX_ENTRIES) CACHE.clear();
                    CACHE.put(url, bmp);
                }
                final Bitmap result = bmp;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (url.equals(view.getTag())) view.setImageBitmap(result);
                    }
                });
            }
        });
    }

    private static Bitmap download(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "AbedScores/1.0 (Android)");
            if (conn.getResponseCode() != 200) return null;
            Bitmap full;
            try (InputStream in = conn.getInputStream()) {
                full = BitmapFactory.decodeStream(in);
            }
            if (full == null) return null;
            int max = 128;
            if (full.getWidth() > max || full.getHeight() > max) {
                float scale = Math.min((float) max / full.getWidth(),
                        (float) max / full.getHeight());
                Bitmap scaled = Bitmap.createScaledBitmap(full,
                        Math.max(1, Math.round(full.getWidth() * scale)),
                        Math.max(1, Math.round(full.getHeight() * scale)), true);
                if (scaled != full) full.recycle();
                return scaled;
            }
            return full;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
