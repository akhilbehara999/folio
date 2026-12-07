package app.soundcircle.android;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;

final class Player {
    private final Handler ui;
    private MediaPlayer audio;
    private boolean prepared, seeking;
    private int generation, revision = Integer.MIN_VALUE;
    private long lastSeek;
    private Room.State wanted;
    private long offset;

    Player(Handler ui) { this.ui = ui; }
    static long now() { return SystemClock.elapsedRealtime(); }
    boolean ready() { return prepared; }
    int duration() { return prepared ? audio.getDuration() : 0; }

    void load(File file, Runnable onReady, Runnable onError) {
        release();
        int request = generation;
        audio = new MediaPlayer();
        audio.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        audio.setOnErrorListener((m,w,e) -> {
            if (request == generation) { release(); onError.run(); }
            return true;
        });
        audio.setOnPreparedListener(m -> {
            if (request == generation) { prepared = true; onReady.run(); apply(); }
        });
        audio.setOnSeekCompleteListener(m -> {
            if (request == generation) { seeking = false; apply(); }
        });
        try { audio.setDataSource(file.getAbsolutePath()); audio.prepareAsync(); }
        catch (IOException | RuntimeException e) { release(); onError.run(); }
    }

    void follow(Room.State state, long clockOffset) {
        wanted = state; offset = clockOffset; apply();
    }

    private void apply() {
        if (!prepared || wanted == null || audio == null) return;
        long hostNow = now() + offset;
        if (wanted.playing && hostNow < wanted.start) {
            if (audio.isPlaying()) audio.pause();
            if (wanted.revision != revision && !seeking) seek((int)wanted.position);
            revision = wanted.revision;
            ui.removeCallbacks(tick);
            ui.postDelayed(tick, wanted.start - hostNow);
            return;
        }
        ui.removeCallbacks(tick);
        long target = wanted.at(hostNow);
        if (!wanted.playing || target >= duration()) {
            if (audio.isPlaying()) audio.pause();
        }
        boolean changed = wanted.revision != revision;
        revision = wanted.revision;
        if (seeking) return;
        if ((changed || now() - lastSeek > 2500) &&
                Math.abs(audio.getCurrentPosition() - Math.min(target, duration())) > (changed ? 45 : 175)) {
            seek((int)Math.min(target, duration()));
            return;
        }
        if (wanted.playing && target < duration() && !audio.isPlaying()) audio.start();
    }

    private void seek(int position) {
        seeking = true; lastSeek = now();
        if (android.os.Build.VERSION.SDK_INT >= 26) audio.seekTo(position, MediaPlayer.SEEK_CLOSEST);
        else audio.seekTo(position);
    }

    private final Runnable tick = this::apply;

    void silence() {
        wanted = null; ui.removeCallbacks(tick);
        if (prepared && audio.isPlaying()) audio.pause();
    }

    void release() {
        generation++; ui.removeCallbacks(tick);
        if (audio != null) audio.release();
        audio = null; wanted = null; prepared = false; seeking = false;
        revision = Integer.MIN_VALUE; lastSeek = 0;
    }
}
