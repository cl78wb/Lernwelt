package de.tubeplus.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Vordergrund-Dienst, der die App bei Hintergrund-Wiedergabe am Leben hält
 * und eine Medien-Benachrichtigung samt Sperrbildschirm-Steuerung anzeigt.
 */
public class PlaybackService extends Service {

    static final String ACTION_UPDATE = "de.tubeplus.app.UPDATE";
    static final String ACTION_TOGGLE = "de.tubeplus.app.TOGGLE";
    static final String ACTION_NEXT = "de.tubeplus.app.NEXT";
    static final String ACTION_BACK10 = "de.tubeplus.app.BACK10";
    static final String ACTION_STOP = "de.tubeplus.app.STOP";
    static final String EXTRA_PLAYING = "playing";
    static final String EXTRA_TITLE = "title";

    private static final String CHANNEL_ID = "playback";
    private static final int NOTIFICATION_ID = 1;

    static volatile boolean running;

    private MediaSession session;
    private PowerManager.WakeLock wakeLock;
    private boolean playing;
    private String title = "Tube+";

    static void update(Context ctx, boolean playing, String title) {
        Intent i = new Intent(ctx, PlaybackService.class)
                .setAction(ACTION_UPDATE)
                .putExtra(EXTRA_PLAYING, playing)
                .putExtra(EXTRA_TITLE, title);
        try {
            if (running) ctx.startService(i); else ctx.startForegroundService(i);
        } catch (Exception ignored) {
            // z. B. ForegroundServiceStartNotAllowedException, wenn die App gerade im Hintergrund ist
        }
    }

    static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, PlaybackService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Wiedergabe", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        session = new MediaSession(this, "TubePlus");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { MainActivity.control("play()"); }
            @Override public void onPause() { MainActivity.control("pause()"); }
            @Override public void onSkipToNext() { MainActivity.control("next()"); }
            @Override public void onRewind() { MainActivity.control("seek(-10)"); }
            @Override public void onFastForward() { MainActivity.control("seek(10)"); }
            @Override public void onStop() { MainActivity.control("pause()"); stopSelf(); }
        });
        session.setActive(true);

        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubePlus:playback");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_UPDATE.equals(action)) {
            playing = intent.getBooleanExtra(EXTRA_PLAYING, false);
            String t = intent.getStringExtra(EXTRA_TITLE);
            if (t != null && !t.isEmpty()) title = t;
        } else if (ACTION_TOGGLE.equals(action)) {
            MainActivity.control(playing ? "pause()" : "play()");
            playing = !playing;
        } else if (ACTION_NEXT.equals(action)) {
            MainActivity.control("next()");
        } else if (ACTION_BACK10.equals(action)) {
            MainActivity.control("seek(-10)");
        } else if (ACTION_STOP.equals(action)) {
            MainActivity.control("pause()");
            showNotification(); // startForeground muss nach startForegroundService erfolgen
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        showNotification();
        if (playing) wakeLock.acquire(6 * 60 * 60 * 1000L);
        else if (wakeLock.isHeld()) wakeLock.release();
        return START_NOT_STICKY;
    }

    private PendingIntent action(String action, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private android.graphics.drawable.Icon icon(int res) {
        return android.graphics.drawable.Icon.createWithResource(this, res);
    }

    private void showNotification() {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Tube+")
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_REWIND
                        | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build());

        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(playing ? "Wiedergabe läuft" : "Pausiert")
                .setContentIntent(content)
                .setDeleteIntent(action(ACTION_STOP, 4))
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(icon(android.R.drawable.ic_media_rew), "−10 s", action(ACTION_BACK10, 1)).build())
                .addAction(new Notification.Action.Builder(icon(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing ? "Pause" : "Abspielen", action(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(icon(android.R.drawable.ic_media_next), "Weiter", action(ACTION_NEXT, 3)).build())
                .addAction(new Notification.Action.Builder(icon(android.R.drawable.ic_menu_close_clear_cancel), "Stopp", action(ACTION_STOP, 5)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (session != null) session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
