package dev.folio.reader;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import android.view.Surface;
import java.util.*;
import java.util.concurrent.*;

public final class PlaybackService extends Service {
    static boolean active;
    static Uri current;
    final class Connection extends Binder { PlaybackService service(){return PlaybackService.this;} }
    private final Connection connection=new Connection();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private Surface surface;
    private boolean ready,wanted,restore,foreground,finished;
    private volatile int generation;
    String queueId,title="",artist="",error;
    List<Uri> queue=Collections.emptyList();
    int index,duration,width,height;
    float speed=1;
    List<String> labels;
    Bitmap artwork;
    private Bitmap sessionArt;
    boolean playing,video,repeat,shuffle,visible;
    Runnable observer;
    private final ArrayDeque<Integer> previous=new ArrayDeque<>();
    private final Runnable timeout=()->{if(!playing&&!visible)stop();};
    private final BroadcastReceiver noisy=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction()))pause();}
    };
    private static final String CHANNEL="playback";
    @Override public IBinder onBind(Intent i){return connection;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&intent.getAction()!=null){
            if(!foreground){stopSelf();return START_NOT_STICKY;}
            switch(intent.getAction()){
                case "toggle" -> {if(playing)pause();else play();}
                case "prev" -> next(-1);
                case "next" -> next(1);
                case "stop" -> stop();
            }
        }
        return START_NOT_STICKY;
    }
    @Override public void onCreate(){
        super.onCreate();
        audio=getSystemService(AudioManager.class);
        session=new MediaSession(this,"folio");
        session.setCallback(new MediaSession.Callback(){
            @Override public void onPlay(){play();}
            @Override public void onPause(){pause();}
            @Override public void onStop(){stop();}
            @Override public void onSkipToNext(){next(1);}
            @Override public void onSkipToPrevious(){next(-1);}
            @Override public void onSeekTo(long ms){seek((int)Math.min(Integer.MAX_VALUE,ms));}
        });
        var filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,filter,RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy,filter);
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"Playback",NotificationManager.IMPORTANCE_LOW));
    }
    void open(String id,List<Uri> files,boolean movie){
        if(files.isEmpty()||Objects.equals(id,queueId))return;
        clear();
        queueId=id;queue=new ArrayList<>(files);video=movie;speed=1;
        repeat=false;shuffle=false;previous.clear();
        load(0);
    }
    private void load(int n){
        if(n<0||n>=queue.size())return;
        releaseTrack();
        index=n;current=queue.get(n);error=null;artwork=null;
        sessionArt=null;title=video?"Video":"Music";artist="Opening…";duration=width=height=0;
        wanted=true;finished=false;active=!video;
        int ticket=generation;
        Uri source=current;
        AudioAttributes attrs=attributes();
        notifyUi();
        worker.execute(()->{
            if(ticket!=generation)return;
            MediaLibrary.persist(this,source);
            var file=MediaLibrary.describe(this,source);
            MediaPlayer candidate;
            try{candidate=new MediaPlayer();}
            catch(RuntimeException e){main.post(()->{if(ticket==generation)fail();});return;}
            try{
                candidate.setAudioAttributes(attrs);
                candidate.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                try(var fd=getContentResolver().openAssetFileDescriptor(source,"r")){
                    if(fd==null)throw new java.io.IOException();
                    candidate.setDataSource(fd);
                }
            }catch(Exception ex){
                candidate.release();main.post(()->{if(ticket==generation)fail();});return;
            }
            main.post(()->{
                if(ticket!=generation){candidate.release();return;}
                title=file.name();artist=video?"Video":"Local audio";
                player=candidate;
                player.setOnErrorListener((p,what,extra)->{if(player==p)fail();return true;});
                player.setOnVideoSizeChangedListener((p,w,h)->{if(player==p){width=w;height=h;notifyUi();}});
                player.setOnCompletionListener(p->{if(player==p)complete();});
                player.setOnPreparedListener(p->{
                    if(p!=player)return;
                    try{duration=Math.max(0,p.getDuration());}catch(IllegalStateException e){fail();return;}
                    ready=true;
                    MediaLibrary.remember(this,video,source,file);
                    if(video&&getSharedPreferences("library",MODE_PRIVATE).getBoolean("resume_video",true)){
                        int pos=MediaLibrary.prefs(this).getInt("pos"+source,0);
                        if(pos>0&&pos<duration-3000)seek(pos);
                    }
                    // Duration is available even when the video surface is still being created.
                    update();
                    if(wanted)play();
                });
                try{
                    if(video&&surface!=null&&surface.isValid())player.setSurface(surface);
                    player.prepareAsync();notifyUi();
                }catch(RuntimeException e){fail();}
            });
            if(ticket==generation&&attrs.getContentType()==AudioAttributes.CONTENT_TYPE_MUSIC)metadata(ticket,source);
        });
    }
    private void metadata(int ticket,Uri uri){
        MediaMetadataRetriever meta;
        try{meta=new MediaMetadataRetriever();}catch(RuntimeException e){return;}
        try{
            meta.setDataSource(this,uri);
            String name=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String by=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            Bitmap cover=decode(meta.getEmbeddedPicture());
            Bitmap small=preview(cover);
            main.post(()->{
                if(ticket!=generation||queue.isEmpty())return;
                if(name!=null&&!name.trim().isEmpty())title=name.substring(0,Math.min(512,name.length()));
                if(by!=null&&!by.trim().isEmpty())artist=by.substring(0,Math.min(512,by.length()));
                artwork=cover;sessionArt=small;update();
            });
        }catch(Exception|OutOfMemoryError ignored){}
        finally{try{meta.release();}catch(Exception ignored){}}
    }
    // Keep lock-screen metadata well below the Android Binder transaction limit.
    static Bitmap preview(Bitmap cover){
        if(cover==null)return null;
        int w=cover.getWidth(),h=cover.getHeight();
        double ratio=256d/Math.max(w,h);
        return ratio>=1?cover:Bitmap.createScaledBitmap(cover,Math.max(1,(int)(w*ratio)),Math.max(1,(int)(h*ratio)),true);
    }
    static Bitmap decode(byte[] data){
        if(data==null||data.length>16*1024*1024)return null;
        var o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(data,0,data.length,o);
        o.inSampleSize=1;
        while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>768)o.inSampleSize*=2;
        o.inJustDecodeBounds=false;
        return BitmapFactory.decodeByteArray(data,0,data.length,o);
    }
    private AudioAttributes attributes(){
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(video?AudioAttributes.CONTENT_TYPE_MOVIE:AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }
    void surface(Surface s){
        surface=s;
        if(video&&player!=null)try{player.setSurface(s);}catch(RuntimeException e){fail();}
        if(video&&ready&&wanted&&s!=null&&!playing)play();
    }
    void play(){
        if(queue.isEmpty())return;
        wanted=true;
        if(error!=null){load(index);return;}
        if(!ready||playing||video&&(!visible||surface==null||!surface.isValid()))return;
        try{
            if(!video&&!foreground){
                if(!visible){wanted=false;return;}
                startService(new Intent(this,PlaybackService.class));
                startForeground(37,notification());foreground=true;
            }
            if(focus==null)focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes()).setOnAudioFocusChangeListener(this::focusChanged,main).build();
            if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                wanted=false;artist="Audio focus unavailable";update();scheduleTimeout();return;
            }
            if(finished){finished=false;player.seekTo(0);}
            player.start();playing=true;restore=false;
            main.removeCallbacks(timeout);
            applySpeed();update();
        }catch(RuntimeException e){fail();}
    }
    private void focusChanged(int state){
        if(state==AudioManager.AUDIOFOCUS_GAIN){
            if(restore)play();
        }else if(state==AudioManager.AUDIOFOCUS_LOSS)pause();
        else if(playing){pauseInternal(false);restore=true;}
    }
    void pause(){pauseInternal(true);}
    private void pauseInternal(boolean abandon){
        wanted=false;restore=false;
        if(playing&&player!=null)try{player.pause();}catch(RuntimeException e){fail();return;}
        playing=false;savePosition();
        if(abandon)abandonFocus();
        update();scheduleTimeout();
    }
    void scheduleTimeout(){
        main.removeCallbacks(timeout);
        if(!playing&&foreground)main.postDelayed(timeout,600000);
    }
    private void abandonFocus(){
        if(focus!=null){audio.abandonAudioFocusRequest(focus);focus=null;}
    }
    int position(){
        try{return ready?Math.max(0,player.getCurrentPosition()):0;}catch(RuntimeException e){return 0;}
    }
    void seek(int ms){
        if(!ready||duration==0)return;
        finished=false;
        try{player.seekTo(Math.min(duration,Math.max(0,ms)),MediaPlayer.SEEK_CLOSEST_SYNC);}
        catch(RuntimeException e){fail();return;}
        int ticket=generation;
        main.postDelayed(()->{if(ticket==generation){savePosition();update();}},350);
    }
    void setSpeed(float value){speed=value;if(playing)applySpeed();update();}
    private void applySpeed(){

        try{
            PlaybackParams params=player.getPlaybackParams();
            if(params.getSpeed()!=speed)player.setPlaybackParams(params.setSpeed(speed));
        }
        catch(RuntimeException ignored){speed=1;}
    }
    void next(int direction){
        if(queue.isEmpty())return;
        if(direction<0&&position()>3000){seek(0);return;}
        int n=nextIndex(index,queue.size(),direction);
        if(shuffle&&queue.size()>1){
            if(direction>0)n=nextIndex(index,queue.size(),1+new Random().nextInt(queue.size()-1));
            else if(!previous.isEmpty())n=previous.pop();
        }
        if(direction>0){previous.push(index);if(previous.size()>100)previous.removeLast();}
        load(n);
    }
    static int nextIndex(int index,int size,int direction){return Math.floorMod(index+direction,size);}
    void jump(int i){if(i>=0&&i<queue.size())load(i);}
    private void complete(){
        finished=true;playing=false;savePosition();
        if(repeat){play();return;}
        if(getSharedPreferences("library",MODE_PRIVATE).getBoolean("play_next",true)&&(index+1<queue.size()||shuffle&&queue.size()>1)){next(1);return;}
        pause();
    }
    private void savePosition(){
        if(ready&&video&&current!=null)MediaLibrary.prefs(this).edit().putInt("pos"+current,finished?0:position()).apply();
    }
    private void notifyUi(){if(observer!=null)observer.run();}
    private void update(){
        if(queue.isEmpty())return;
        session.setActive(ready);
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE|
            PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|
            PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_STOP)
            .setState(playing?PlaybackState.STATE_PLAYING:ready?PlaybackState.STATE_PAUSED:PlaybackState.STATE_BUFFERING,
                position(),playing?speed:0).build());
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,artist).putLong(MediaMetadata.METADATA_KEY_DURATION,duration)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,sessionArt).build());
        // Refresh the existing foreground media notification with the same ID.
        if(foreground){
            try{startForeground(37,notification());}
            catch(IllegalStateException|SecurityException e){fail();return;}
        }
        notifyUi();
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,PlayerActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),PendingIntent.FLAG_IMMUTABLE);
        session.setSessionActivity(open);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText(artist).setContentIntent(open).setOnlyAlertOnce(true)
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2))
            .addAction(action("Previous",android.R.drawable.ic_media_previous,"prev"))
            .addAction(action(playing?"Pause":"Play",playing?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,"toggle"))
            .addAction(action("Next",android.R.drawable.ic_media_next,"next"))
            .addAction(action("Stop",android.R.drawable.ic_menu_close_clear_cancel,"stop"))
            .setDeleteIntent(command("stop")).setOngoing(playing).build();
    }
    private PendingIntent command(String action){
        return PendingIntent.getService(this,0,new Intent(this,PlaybackService.class).setAction(action),PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification.Action action(String name,int icon,String action){
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,icon),name,command(action)).build();
    }
    private void releaseTrack(){
        generation++;savePosition();
        if(player!=null){player.release();player=null;}
        playing=ready=wanted=restore=false;
    }
    private void endSession(){
        abandonFocus();session.setActive(false);active=false;current=null;
        main.removeCallbacks(timeout);
        if(foreground){foreground=false;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    }
    private void fail(){
        releaseTrack();endSession();
        error="Unable to play. Check file access or try another codec.";notifyUi();
    }
    private void clear(){
        releaseTrack();endSession();queue=Collections.emptyList();queueId=null;
        labels=null;artwork=null;sessionArt=null;surface=null;error=null;
    }
    void stop(){clear();notifyUi();}
    @Override public void onDestroy(){
        clear();worker.shutdownNow();session.release();unregisterReceiver(noisy);super.onDestroy();
    }
}
