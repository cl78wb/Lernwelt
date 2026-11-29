package de.tubeplus.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Lädt Videos/Audio im Hintergrund herunter und speichert sie unter Download/Tube+. */
public class DownloadService extends Service {

    private static final String CHANNEL_ID = "downloads";
    private static final int FG_ID = 100;
    private static final long CHUNK = 10L * 1024 * 1024; // in 10-MB-Stücken laden (vermeidet Drosselung)
    private static final AtomicInteger NEXT_ID = new AtomicInteger(200);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicInteger pending = new AtomicInteger();
    private NotificationManager nm;
    private PowerManager.WakeLock wakeLock;

    static void start(Context ctx, String title, YtExtractor.Option o) {
        Intent i = new Intent(ctx, DownloadService.class)
                .putExtra("title", title)
                .putExtra("videoUrl", o.videoUrl)
                .putExtra("videoSize", o.videoSize)
                .putExtra("audioUrl", o.audioUrl)
                .putExtra("audioSize", o.audioSize)
                .putExtra("audioOnly", o.audioOnly)
                .putExtra("ua", o.userAgent);
        ctx.startForegroundService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubePlus:download");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(final Intent intent, int flags, int startId) {
        Notification fg = progress("Download wird vorbereitet …", "", 0, true).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(FG_ID, fg, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(FG_ID, fg);
        if (intent == null) { stopIfIdle(); return START_NOT_STICKY; }

        pending.incrementAndGet();
        wakeLock.acquire(3 * 60 * 60 * 1000L);
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    runJob(intent);
                } finally {
                    if (pending.decrementAndGet() == 0) stopIfIdle();
                }
            }
        });
        return START_NOT_STICKY;
    }

    private void stopIfIdle() {
        if (pending.get() > 0) return;
        if (wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void runJob(Intent in) {
        String title = in.getStringExtra("title");
        String safe = title == null ? "video" : title.replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", "_").trim();
        if (safe.length() > 120) safe = safe.substring(0, 120);
        if (safe.isEmpty()) safe = "video";
        String videoUrl = in.getStringExtra("videoUrl");
        String audioUrl = in.getStringExtra("audioUrl");
        boolean audioOnly = in.getBooleanExtra("audioOnly", false);
        String ua = in.getStringExtra("ua");
        long vSize = in.getLongExtra("videoSize", 0), aSize = in.getLongExtra("audioSize", 0);
        int notifId = NEXT_ID.incrementAndGet();
        File dir = new File(getCacheDir(), "dl");
        dir.mkdirs();
        File v = new File(dir, notifId + "_v.mp4"), a = new File(dir, notifId + "_a.m4a"), out = new File(dir, notifId + "_out.mp4");
        try {
            long total = (videoUrl != null ? vSize : 0) + (audioUrl != null ? aSize : 0);
            Progress p = new Progress(notifId, safe, total);
            String ext, mime;
            if (audioOnly) {
                download(audioUrl, aSize, ua, a, p);
                p.text("Wird gespeichert …");
                File result = remux(new File[]{a}, out) ? out : a;
                ext = ".m4a"; mime = "audio/mp4";
                save(result, safe + ext, mime, notifId);
            } else if (audioUrl == null) {
                download(videoUrl, vSize, ua, v, p);
                ext = ".mp4"; mime = "video/mp4";
                save(v, safe + ext, mime, notifId);
            } else {
                download(videoUrl, vSize, ua, v, p);
                download(audioUrl, aSize, ua, a, p);
                p.text("Bild und Ton werden zusammengefügt …");
                if (!remux(new File[]{v, a}, out)) throw new Exception("Zusammenfügen fehlgeschlagen");
                ext = ".mp4"; mime = "video/mp4";
                save(out, safe + ext, mime, notifId);
            }
        } catch (Exception e) {
            nm.notify(notifId, new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Download fehlgeschlagen")
                    .setContentText(safe + ": " + e.getMessage())
                    .setStyle(new Notification.BigTextStyle().bigText(safe + "\n" + e.getMessage()))
                    .build());
        } finally {
            v.delete(); a.delete(); out.delete();
        }
    }

    // ---------- Herunterladen in Stücken ----------

    private final class Progress {
        final int id; final String title; long total; long done; long lastUpdate;
        Progress(int id, String title, long total) { this.id = id; this.title = title; this.total = total; }
        void add(long n) {
            done += n;
            long now = System.currentTimeMillis();
            if (now - lastUpdate < 700) return;
            lastUpdate = now;
            int pct = total > 0 ? (int) (done * 100 / total) : 0;
            String t = String.format(java.util.Locale.GERMANY, "%.1f / %.1f MB", done / 1048576.0, total / 1048576.0);
            nm.notify(FG_ID, progress(title, t, pct, total <= 0).build());
        }
        void text(String s) { nm.notify(FG_ID, progress(title, s, 100, true).build()); }
    }

    private Notification.Builder progress(String title, String text, int pct, boolean indeterminate) {
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, pct, indeterminate);
    }

    private void download(String url, long size, String ua, File dest, Progress p) throws Exception {
        try (OutputStream os = new FileOutputStream(dest)) {
            long pos = 0;
            byte[] buf = new byte[65536];
            while (true) {
                long end = pos + CHUNK - 1;
                if (size > 0 && end >= size) end = size - 1;
                HttpURLConnection con = null;
                int tries = 0;
                while (true) {
                    try {
                        con = (HttpURLConnection) new URL(url).openConnection();
                        con.setConnectTimeout(15000);
                        con.setReadTimeout(30000);
                        if (ua != null) con.setRequestProperty("User-Agent", ua);
                        con.setRequestProperty("Range", "bytes=" + pos + "-" + end);
                        int code = con.getResponseCode();
                        if (code == 416) { con.disconnect(); return; } // Ende erreicht
                        if (code != 200 && code != 206) throw new Exception("HTTP " + code);
                        break;
                    } catch (Exception e) {
                        if (con != null) con.disconnect();
                        if (++tries >= 4) throw e;
                        Thread.sleep(1500L * tries);
                    }
                }
                if (size <= 0) {
                    String cr = con.getHeaderField("Content-Range"); // bytes a-b/total
                    if (cr != null && cr.contains("/")) {
                        try {
                            size = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim());
                            p.total += size;
                        } catch (NumberFormatException ignored) {}
                    }
                }
                long got = 0;
                try (InputStream is = con.getInputStream()) {
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        got += n;
                        p.add(n);
                    }
                } finally {
                    con.disconnect();
                }
                pos += got;
                if (con.getResponseCode() == 200 || got == 0) return; // Server hat alles am Stück geschickt
                if (size > 0 && pos >= size) return;
            }
        }
    }

    // ---------- Zusammenfügen (DASH -> normale MP4/M4A) ----------

    private boolean remux(File[] inputs, File out) {
        MediaMuxer muxer = null;
        MediaExtractor[] ex = new MediaExtractor[inputs.length];
        try {
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] dst = new int[inputs.length];
            for (int i = 0; i < inputs.length; i++) {
                ex[i] = new MediaExtractor();
                ex[i].setDataSource(inputs[i].getAbsolutePath());
                if (ex[i].getTrackCount() < 1) return false;
                ex[i].selectTrack(0);
                MediaFormat f = ex[i].getTrackFormat(0);
                dst[i] = muxer.addTrack(f);
            }
            muxer.start();
            ByteBuffer buf = ByteBuffer.allocate(8 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (int i = 0; i < inputs.length; i++) {
                while (true) {
                    int n = ex[i].readSampleData(buf, 0);
                    if (n < 0) break;
                    info.offset = 0;
                    info.size = n;
                    info.presentationTimeUs = ex[i].getSampleTime();
                    info.flags = (ex[i].getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    muxer.writeSampleData(dst[i], buf, info);
                    ex[i].advance();
                }
            }
            muxer.stop();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            for (MediaExtractor e : ex) if (e != null) e.release();
            if (muxer != null) try { muxer.release(); } catch (Exception ignored) {}
        }
    }

    // ---------- Speichern unter Download/Tube+ ----------

    private void save(File src, String name, String mime, int notifId) throws Exception {
        Uri uri;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Tube+");
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("Speichern nicht möglich");
            try (InputStream is = new FileInputStream(src); OutputStream os = cr.openOutputStream(uri)) {
                copy(is, os);
            }
            cv.clear();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, cv, null, null);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Tube+");
            dir.mkdirs();
            File dest = new File(dir, name);
            try (InputStream is = new FileInputStream(src); OutputStream os = new FileOutputStream(dest)) {
                copy(is, os);
            }
            MediaScannerConnection.scanFile(this, new String[]{dest.getAbsolutePath()}, new String[]{mime}, null);
            uri = null;
        }

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Download fertig")
                .setContentText(name + " – in Download/Tube+")
                .setAutoCancel(true);
        if (uri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            b.setContentIntent(PendingIntent.getActivity(this, notifId, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        nm.notify(notifId, b.build());
        final String msg = "Gespeichert: Download/Tube+/" + name;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() { Toast.makeText(DownloadService.this, msg, Toast.LENGTH_LONG).show(); }
        });
    }

    private static void copy(InputStream is, OutputStream os) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
