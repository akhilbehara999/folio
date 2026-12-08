package app.soundcircle.android;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;

final class Player {
    enum Channel { BOTH, LEFT, RIGHT }

    private static final int MAX_ADJUST_MS = 250;
    private static final int CUE_RATE = 16000, CUE_LENGTH_MS = 620;
    private static final int LATE_CUE_MS = 100;
    private final Handler ui;
    private MediaPlayer audio;
    private boolean prepared, seeking;
    private int generation, revision = Integer.MIN_VALUE;
    private long lastSeek;
    private Room.State wanted;
    private long offset;
    private int timingAdjustment;
    private float volume = 1f;
    private boolean muted;
    private Channel channel = Channel.BOTH;
    private AudioTrack cue;
    private long cueStart;

    Player(Handler ui) { this.ui = ui; }
    static long now() { return SystemClock.elapsedRealtime(); }
    boolean ready() { return prepared; }
    int duration() { return prepared ? audio.getDuration() : 0; }
    float volume() { return volume; }
    boolean muted() { return muted; }
    Channel channel() { return channel; }
    int timingAdjustment() { return timingAdjustment; }

    void setVolume(float gain) {
        if (Float.isNaN(gain)) return;
        volume = Math.max(0f, Math.min(1f, gain));
        updateGain();
    }

    void setMuted(boolean value) {
        muted = value;
        // Keep running silently so unmute immediately rejoins the current track.
        updateGain();
    }

    void setChannel(Channel value) {
        if (value == null) return;
        channel = value;
        updateGain();
    }

    void setTimingAdjustment(int millis) {
        int next = Math.max(-MAX_ADJUST_MS, Math.min(MAX_ADJUST_MS, millis));
        if (timingAdjustment == next) return;
        timingAdjustment = next;
        revision = Integer.MIN_VALUE;
        apply();
        if (cue != null && cue.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) scheduleCue();
    }

    private void updateGain() {
        float gain = muted ? 0f : volume;
        // These are Android L/R output gains, not a remix or a device routing request.
        float left = channel == Channel.RIGHT ? 0f : gain;
        float right = channel == Channel.LEFT ? 0f : gain;
        if (prepared && audio != null) audio.setVolume(left, right);
        if (cue != null) cue.setStereoVolume(left, right);
    }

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
            if (request == generation) { prepared = true; updateGain(); onReady.run(); apply(); }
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
        long hostNow = now() + offset - timingAdjustment;
        if (wanted.playing && hostNow < wanted.start) {
            if (audio.isPlaying()) audio.pause();
            if (wanted.revision != revision && !seeking) {
                revision = wanted.revision;
                seek((int)Math.min(wanted.position, duration()));
            }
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
        if (seeking) return;
        revision = wanted.revision;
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

    /** Queue an audible three-click test against this device's monotonic room clock. */
    void testClicks(long localStartMillis) {
        cancelTestClicks();
        cueStart = localStartMillis;
        if (now() - (cueStart + timingAdjustment) > LATE_CUE_MS) return;
        short[] pcm = clickSamples();
        try {
            cue = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(CUE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.length * Short.BYTES)
                    .build();
            if (cue.write(pcm, 0, pcm.length) != pcm.length) {
                cancelTestClicks();
                return;
            }
            updateGain();
            scheduleCue();
        } catch (RuntimeException unavailable) {
            cancelTestClicks();
        }
    }

    private void scheduleCue() {
        ui.removeCallbacks(startCue);
        long delay = cueStart + timingAdjustment - now();
        if (delay < -LATE_CUE_MS) cancelTestClicks();
        else ui.postDelayed(startCue, Math.max(0L, delay));
    }

    private static short[] clickSamples() {
        short[] pcm = new short[CUE_RATE * CUE_LENGTH_MS / 1000 * 2];
        int spacing = CUE_RATE / 4, burst = CUE_RATE * 35 / 1000;
        for (int click = 0; click < 3; click++) {
            for (int i = 0; i < burst; i++) {
                double envelope = Math.min(i / 12.0, 1.0) * (1.0 - i / (double)burst);
                short amplitude = (short)(9500 * envelope * Math.sin(2 * Math.PI * 1150 * i / CUE_RATE));
                int pos = (click * spacing + i) * 2;
                pcm[pos] = amplitude;
                pcm[pos + 1] = amplitude;
            }
        }
        return pcm;
    }

    private void playCue() {
        if (cue == null) return;
        if (now() - (cueStart + timingAdjustment) > LATE_CUE_MS) {
            cancelTestClicks();
            return;
        }
        try {
            cue.play();
            ui.postDelayed(finishCue, CUE_LENGTH_MS + 100);
        } catch (RuntimeException unavailable) {
            cancelTestClicks();
        }
    }
    private final Runnable startCue = this::playCue;
    private final Runnable finishCue = this::cancelTestClicks;

    void cancelTestClicks() {
        ui.removeCallbacks(startCue);
        ui.removeCallbacks(finishCue);
        if (cue != null) cue.release();
        cue = null;
    }

    void silence() {
        wanted = null; ui.removeCallbacks(tick);
        cancelTestClicks();
        if (prepared && audio.isPlaying()) audio.pause();
    }

    void release() {
        generation++; ui.removeCallbacks(tick);
        if (audio != null) audio.release();
        audio = null; wanted = null; prepared = false; seeking = false;
        revision = Integer.MIN_VALUE; lastSeek = 0;
    }
}
