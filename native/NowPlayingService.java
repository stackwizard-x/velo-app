package com.velo.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class NowPlayingService extends Service {
    static NowPlayingService svc;
    static final String CH = "velo_playback";
    private MediaSession session;
    private String title = "Velo";
    private String sub = "";
    private boolean playing = true;
    private PowerManager.WakeLock wl;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        svc = this;
        wl = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velo:play");
        wl.setReferenceCounted(false);
        session = new MediaSession(this, "Velo");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { VeloMedia.emit("play"); }
            @Override public void onPause() { VeloMedia.emit("pause"); }
            @Override public void onSkipToNext() { VeloMedia.emit("next"); }
            @Override public void onSkipToPrevious() { VeloMedia.emit("prev"); }
        });
        session.setActive(true);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CH, "Playback", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i == null ? null : i.getAction();
        if ("PREV".equals(a) || "TOGGLE".equals(a) || "NEXT".equals(a)) {
            VeloMedia.emit(a.toLowerCase());
            return START_NOT_STICKY;
        }
        if (i != null && i.hasExtra("title")) {
            title = i.getStringExtra("title");
            sub = i.getStringExtra("sub");
            playing = i.getBooleanExtra("playing", true);
        }
        syncLock();
        Notification n = build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(1, n);
        }
        return START_NOT_STICKY;
    }

    void show(String t, String s, boolean p) {
        title = t;
        sub = s;
        playing = p;
        syncLock();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, build());
    }

    private void syncLock() {
        if (playing) {
            if (!wl.isHeld()) wl.acquire();
        } else if (wl.isHeld()) {
            wl.release();
        }
    }

    private PendingIntent act(String a, int code) {
        Intent i = new Intent(this, NowPlayingService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification build() {
        PlaybackState.Builder pb = new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f);
        session.setPlaybackState(pb.build());
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(sub)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", act("PREV", 1))
            .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", act("TOGGLE", 2))
            .addAction(android.R.drawable.ic_media_next, "Next", act("NEXT", 3))
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        Intent li = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (li != null) {
            b.setContentIntent(PendingIntent.getActivity(this, 0, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        return b.build();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        svc = null;
        if (wl != null && wl.isHeld()) wl.release();
        if (session != null) session.release();
        super.onDestroy();
    }
}
