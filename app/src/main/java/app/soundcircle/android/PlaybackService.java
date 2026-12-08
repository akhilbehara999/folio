package app.soundcircle.android;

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
 * Keeps the room process available when its UI is not visible. The live room and
 * player remain with MainActivity, so clearing it also clears the service.
 * All entry points are called on the main thread.
 */
public final class PlaybackService extends Service {
    private static final String CHANNEL = "sound-circle-playback";
    private static final String TOGGLE = "app.soundcircle.android.TOGGLE_PLAYBACK";
    private static final String END = "app.soundcircle.android.END_PLAYBACK";
    private static final int NOTIFICATION = 1010;
    private static PlaybackService active;
    private static Runnable toggleAction, endAction;
    private static String title = "Waiting for a track";
    private static boolean isPlaying, hasControls;
    private static int roomGeneration;

    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;

    static boolean start(Context context, Runnable toggle, Runnable end) {
        roomGeneration++;
        toggleAction = toggle;
        endAction = end;
        title = "Waiting for a track";
        isPlaying = false;
        hasControls = false;
        if (active != null) {
            active.refresh();
            return true;
        }
        Intent intent = new Intent(context, PlaybackService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
            return true;
        } catch (IllegalStateException | SecurityException e) {
            toggleAction = null;
            endAction = null;
            return false;
        }
    }

    static void update(String track, boolean playing, boolean canControl) {
        if (endAction == null) return;
        String next = track == null || track.trim().isEmpty() ? "Waiting for a track" : track;
        boolean control = canControl && toggleAction != null;
        if (next.equals(title) && playing == isPlaying && control == hasControls) return;
        title = next;
        isPlaying = playing;
        hasControls = control;
        if (active != null) active.refresh();
    }

    static void stop(Context context) {
        // Invalidate pending notification actions before telling Android to stop.
        toggleAction = null;
        endAction = null;
        hasControls = false;
        active = null;
        context.stopService(new Intent(context, PlaybackService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            manager().createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Room playback", NotificationManager.IMPORTANCE_LOW));
        }
        mediaSession = new MediaSession(this, "Sound Circle");
        mediaSession.setSessionActivity(openApp());
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (!isPlaying) toggle(); }
            @Override public void onPause() { if (isPlaying) toggle(); }
            @Override public void onStop() { end(); }
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                if (END.equals(action)) end();
            }
        });
        mediaSession.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        // Old lock-screen actions must never control a newly opened room.
        if (action != null && (endAction == null || intent.getIntExtra("room", -1) != roomGeneration)) {
            if (endAction == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (active != this) {
            setMediaState();
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(NOTIFICATION, notification());
            if (endAction == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            active = this;

            // A guest must be awake to observe a scheduled start, even when the
            // previous track has ended or the room is temporarily paused.
            PowerManager power = getSystemService(PowerManager.class);
            if (power != null) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SoundCircle:RoomPlayback");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        }
        if (TOGGLE.equals(action)) toggle();
        if (END.equals(action)) end();
        return START_NOT_STICKY;
    }

    private static void toggle() { if (hasControls && toggleAction != null) toggleAction.run(); }
    private static void end() { if (endAction != null) endAction.run(); }
    private NotificationManager manager() { return getSystemService(NotificationManager.class); }

    private PendingIntent openApp() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent command(String action, int code) {
        return PendingIntent.getService(this, roomGeneration * 3 + code,
                new Intent(this, PlaybackService.class).setAction(action).putExtra("room", roomGeneration),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void setMediaState() {
        mediaSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Sound Circle").build());
        long controls = PlaybackState.ACTION_STOP;
        if (hasControls) controls |= PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setState(isPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, isPlaying ? 1 : 0)
                .setActions(controls)
                .addCustomAction(END, "Leave room", android.R.drawable.ic_menu_close_clear_cancel)
                .build());
    }

    private Notification notification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        Notification.MediaStyle style = new Notification.MediaStyle().setMediaSession(mediaSession.getSessionToken());
        builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(hasControls ? "Sound Circle • Room controls" : "Sound Circle • Listening")
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openApp())
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(true);
        if (hasControls) {
            int icon = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
            builder.addAction(new Notification.Action.Builder(icon, isPlaying ? "Pause" : "Play", command(TOGGLE, 1)).build());
        }
        builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                "Leave room", command(END, 2)).build());
        style.setShowActionsInCompactView(hasControls ? new int[]{0, 1} : new int[]{0});
        return builder.setStyle(style).build();
    }

    private void refresh() {
        setMediaState();
        manager().notify(NOTIFICATION, notification());
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (active == this) active = null;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (mediaSession != null) mediaSession.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
