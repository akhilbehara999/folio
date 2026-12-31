package dev.folio.reader;

import android.animation.*;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.*;
import dev.folio.reader.FolioIcon.Kind;

public final class PlayerActivity extends StudioActivity implements ServiceConnection {
    private PlaybackService service;
    private boolean bound,visible,video,wide,dragging,fill,hidden;
    private final Runnable refresh=this::render;
    private FrameLayout frame,artBox;
    private LinearLayout controls;
    private SurfaceView movie;
    private ImageView cover,play,repeat,shuffle;
    private TextView title,artist,elapsed,total,rate,fit,feedback;
    private SeekBar seek,volume;
    private Bitmap displayed;
    private String lastTrack;
    private int tint=0xff442445;
    private ValueAnimator colorFade;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable hide=()->{if(video&&service!=null&&service.playing&&!dragging)chrome(false);};
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            if(!visible||service==null)return;
            if(!dragging){
                int t=service.position();seek.setProgress(t);elapsed.setText(time(t));
            }
            if(volume!=null&&!volume.isPressed())volume.setProgress(getSystemService(AudioManager.class).getStreamVolume(AudioManager.STREAM_MUSIC));
            main.postDelayed(this,400);
        }
    };
    static String time(int ms){
        int sec=Math.max(0,ms)/1000;
        return sec>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",sec/3600,sec/60%60,sec%60)
            :String.format(Locale.ROOT,"%d:%02d",sec/60,sec%60);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);setVolumeControlStream(AudioManager.STREAM_MUSIC);
        video=getIntent().getBooleanExtra("video",false);
        bound=bindService(new Intent(this,PlaybackService.class),this,BIND_AUTO_CREATE);
        if(!bound){toast("Playback service unavailable");finish();}
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        if(service!=null)connect();
    }
    @Override public void onServiceConnected(ComponentName n,IBinder binder){
        service=((PlaybackService.Connection)binder).service();connect();
    }
    private void connect(){
        Intent intent=getIntent();
        ArrayList<Uri> inputs=intent.getParcelableArrayListExtra("files");
        service.observer=null;
        service.visible=visible;
        if(inputs!=null){
            service.open(intent.getStringExtra("queueId"),inputs,intent.getBooleanExtra("video",false));
            service.labels=intent.getStringArrayListExtra("labels");
        }
        if(service.queue.isEmpty()){finish();return;}
        video=service.video;layout();service.observer=refresh;render();
        main.removeCallbacks(tick);tick.run();
    }
    @Override public void onServiceDisconnected(ComponentName name){
        main.removeCallbacksAndMessages(null);
        service=null;finish();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        if(service!=null){
            if(service.queue.isEmpty()||service.video!=video){finish();return;}
            service.visible=true;service.observer=refresh;render();main.removeCallbacks(tick);tick.run();
        }
    }
    @Override protected void onStop(){
        visible=false;main.removeCallbacks(tick);main.removeCallbacks(hide);
        if(service!=null&&service.observer==refresh){
            service.visible=false;
            if(video)service.pause();else service.scheduleTimeout();
        }
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(service!=null&&service.observer==refresh){service.observer=null;if(video)service.stop();}
        if(bound)unbindService(this);
        main.removeCallbacksAndMessages(null);
        if(colorFade!=null)colorFade.cancel();
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(service!=null){layout();render();}
    }
    private void layout(){
        wide=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        hidden=dragging=false;displayed=null;lastTrack=null;
        if(colorFade!=null)colorFade.cancel();
        frame=video?new VideoFrame():new FrameLayout(this);frame.setBackgroundColor(Color.BLACK);
        controls=column();controls.setFitsSystemWindows(true);
        frame.addView(controls,-1,-1);
        LinearLayout header=row();
        header.setPadding(dp(8),0,dp(8),0);
        header.addView(icon(Kind.BACK,"Back",this::finish),dp(48),dp(48));
        title=single("",video?16:23,true);
        artist=single("",15,false);
        TextView heading=video?title:single("NOW PLAYING",12,true);
        if(!video){heading.setGravity(Gravity.CENTER);heading.setLetterSpacing(.15f);}
        header.addView(heading,weight());
        header.addView(icon(Kind.MORE,"Playback options",this::options),dp(48),dp(48));
        controls.addView(header,-1,dp(54));
        elapsed=single("0:00",12,false);total=single("0:00",12,false);
        seek=new SeekBar(this);
        if(!video){
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        }
        seek.setContentDescription("Playback position");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;main.removeCallbacks(hide);}
            public void onProgressChanged(SeekBar s,int value,boolean user){if(user)elapsed.setText(time(value));}
            public void onStopTrackingTouch(SeekBar s){dragging=false;service.seek(s.getProgress());schedule();}
        });
        play=icon(Kind.PLAY,"Play",()->{if(service.playing)service.pause();else service.play();});
        rate=action("1×",this::speeds);
        if(video)videoLayout(header);else audioLayout();
        setContentView(frame);
        frame.setAlpha(0);frame.animate().alpha(1).setDuration(240).start();
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(v==frame&&(r-l!=or-ol||b-t!=ob-ot))resize();
        });
        frame.post(this::resize);
    }
    private LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,-2,1);}
    private LinearLayout.LayoutParams stretch(){return new LinearLayout.LayoutParams(-1,0,1);}
    private TextView single(String text,int size,boolean bold){
        TextView v=label(text,size,bold?Color.WHITE:0xffddd9e4,bold);
        v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.END);return v;
    }
    private TextView action(String text,Runnable click){
        TextView v=single(text,14,true);v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(48));v.setMinWidth(dp(48));
        v.setOnClickListener(x->{press(x);click.run();schedule();});return v;
    }
    private ImageView icon(Kind kind,String description,Runnable click){
        ImageView v=new ImageView(this);v.setContentDescription(description);
        v.setImageDrawable(new FolioIcon(kind,Color.WHITE,dp(25)));v.setScaleType(ImageView.ScaleType.CENTER);
        v.setOnClickListener(x->{press(x);click.run();schedule();});return v;
    }
    private void press(View v){
        v.setScaleX(.86f);v.setScaleY(.86f);
        v.animate().scaleX(1).scaleY(1).setDuration(210).setInterpolator(new DecelerateInterpolator()).start();
    }
    private void audioLayout(){
        background(tint);
        LinearLayout panel=wide?row():column();
        panel.setPadding(dp(20),0,dp(20),dp(6));
        controls.addView(panel,stretch());
        artBox=new FrameLayout(this);
        cover=new ImageView(this);cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setContentDescription("Album artwork");
        cover.setBackground(round(0xff392448,23));cover.setClipToOutline(true);cover.setElevation(dp(9));
        artBox.addView(cover,new FrameLayout.LayoutParams(dp(80),dp(80),Gravity.CENTER));
        panel.addView(artBox,wide?new LinearLayout.LayoutParams(0,-1,1):stretch());
        LinearLayout deck=column();deck.setGravity(Gravity.CENTER_VERTICAL);
        if(wide)deck.setPadding(dp(20),0,0,0);
        title.setPadding(dp(6),dp(6),0,0);artist.setPadding(dp(6),0,0,dp(4));
        deck.addView(title);deck.addView(artist);
        deck.addView(seek,-1,dp(40));
        LinearLayout clock=row();clock.setPadding(dp(10),0,dp(10),0);
        clock.addView(elapsed,weight());clock.addView(total);deck.addView(clock);
        LinearLayout transport=row();transport.setGravity(Gravity.CENTER);
        shuffle=icon(Kind.SHUFFLE,"Shuffle",()->{service.shuffle=!service.shuffle;render();});
        repeat=icon(Kind.REPEAT,"Repeat track",()->{service.repeat=!service.repeat;render();});
        transport.addView(shuffle,weightIcon());
        transport.addView(icon(Kind.REWIND,"Previous",()->service.next(-1)),weightIcon());
        play.setBackground(round(0x28ffffff,40));
        transport.addView(play,dp(64),dp(64));
        transport.addView(icon(Kind.SKIP,"Next",()->service.next(1)),weightIcon());
        transport.addView(repeat,weightIcon());
        deck.addView(transport,-1,dp(wide?68:88));
        LinearLayout sound=row();AudioManager audio=getSystemService(AudioManager.class);
        volume=new SeekBar(this);volume.setContentDescription("Media volume");
        volume.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffe1d9ed));
        volume.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffe1d9ed));
        volume.setMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volume.setProgress(audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        volume.setEnabled(!audio.isVolumeFixed());
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar v,int n,boolean user){
                if(user)try{audio.setStreamVolume(AudioManager.STREAM_MUSIC,n,0);}catch(SecurityException ignored){}
            }
            public void onStartTrackingTouch(SeekBar v){}
            public void onStopTrackingTouch(SeekBar v){}
        });
        sound.addView(rate,dp(48),dp(48));
        sound.addView(icon(Kind.VOLUME,"Volume",()->audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_SAME,AudioManager.FLAG_SHOW_UI)),dp(48),dp(48));
        sound.addView(volume,weight());
        sound.addView(icon(Kind.QUEUE,"Play queue",this::queue),dp(48),dp(48));
        deck.addView(sound);
        ScrollView scrollDeck=new ScrollView(this);scrollDeck.setFillViewport(true);scrollDeck.addView(deck);
        panel.addView(scrollDeck,wide?new LinearLayout.LayoutParams(0,-1,1.2f):new LinearLayout.LayoutParams(-1,0,1));
        cover.setOnClickListener(v->play.performClick());
    }
    private LinearLayout.LayoutParams weightIcon(){return new LinearLayout.LayoutParams(0,dp(52),1);}
    private void videoLayout(LinearLayout header){
        movie=new SurfaceView(this);
        frame.addView(movie,0,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        movie.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder h){if(service!=null&&movie.getHolder()==h&&service.video)service.surface(h.getSurface());}
            public void surfaceDestroyed(SurfaceHolder h){if(service!=null&&service.observer==refresh&&movie.getHolder()==h)service.surface(null);}
            public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
        });
        header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xcb000000,0x00000000}));
        LinearLayout center=row();center.setGravity(Gravity.CENTER);
        TextView back=action("−10 s",()->skip(-10000)),forward=action("+10 s",()->skip(10000));
        for(View v:new View[]{back,play,forward}){
            int n=dp(v==play?68:54);
            v.setBackground(round(0x88000000,40));
            var lp=new LinearLayout.LayoutParams(n,n);lp.setMargins(dp(10),0,dp(10),0);center.addView(v,lp);
        }
        controls.addView(center,stretch());
        LinearLayout deck=column();deck.setPadding(dp(16),dp(5),dp(16),dp(4));
        deck.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xee000000,0x40000000}));
        artist.setGravity(Gravity.CENTER);deck.addView(artist);
        LinearLayout clock=row();
        clock.addView(elapsed);clock.addView(seek,new LinearLayout.LayoutParams(0,dp(44),1));clock.addView(total);
        deck.addView(clock);
        LinearLayout tools=row();tools.addView(rate,weightIcon());
        fit=action("Fit",()->{fill=!fill;fit.setText(fill?"Fill":"Fit");resize();});
        tools.addView(fit,weightIcon());
        tools.addView(icon(Kind.ROTATE,"Rotate",()->setRequestedOrientation(wide?ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)),weightIcon());
        tools.addView(icon(Kind.QUEUE,"Play queue",this::queue),weightIcon());
        tools.addView(icon(Kind.SKIP,"Next video",()->service.next(1)),weightIcon());
        deck.addView(tools);controls.addView(deck);
        feedback=single("",16,true);feedback.setBackground(round(0xb0000000,20));
        feedback.setPadding(dp(16),dp(10),dp(16),dp(10));feedback.setAlpha(0);
        frame.addView(feedback,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
    }
    private final class VideoFrame extends FrameLayout {
        private final GestureDetector gestures;
        VideoFrame(){
            super(PlayerActivity.this);
            setContentDescription("Toggle video controls");
            setOnClickListener(v->chrome(hidden));
            gestures=new GestureDetector(getContext(),new GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent e){return true;}
                @Override public boolean onSingleTapConfirmed(MotionEvent e){return performClick();}
                @Override public boolean onDoubleTap(MotionEvent e){
                    if(service!=null)skip(e.getX()>getWidth()/2f?10000:-10000);
                    return true;
                }
            });
        }
        // GestureDetector confirms single taps asynchronously. Its callback invokes
        // performClick above so double-tap seeking never toggles the controls.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e){return gestures.onTouchEvent(e);}
        @Override public boolean performClick(){return super.performClick();}
    }
    private void skip(int delta){
        service.seek(service.position()+delta);
        feedback.setText(delta>0?"+10 seconds":"−10 seconds");
        feedback.setAlpha(1);feedback.animate().alpha(0).setStartDelay(350).setDuration(260).start();
    }
    private void schedule(){main.removeCallbacks(hide);if(video&&!hidden)main.postDelayed(hide,3400);}
    private void chrome(boolean show){
        hidden=!show;
        controls.animate().cancel();
        controls.setVisibility(View.VISIBLE);
        controls.animate().alpha(show?1:0).setDuration(190).withEndAction(()->{if(hidden)controls.setVisibility(View.INVISIBLE);}).start();
        getWindow().getDecorView().setSystemUiVisibility(show?0:View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        schedule();
    }
    private void resize(){
        if(service==null||frame==null)return;
        if(video){
            if(service.width<=0||service.height<=0)return;
            float x=(float)frame.getWidth()/service.width,y=(float)frame.getHeight()/service.height;
            float scale=fill?Math.max(x,y):Math.min(x,y);
            if(scale>0)movie.setLayoutParams(new FrameLayout.LayoutParams(Math.round(service.width*scale),Math.round(service.height*scale),Gravity.CENTER));
        }else{
            int n=Math.min(dp(480),Math.min(artBox.getWidth(),artBox.getHeight())-dp(20));
            if(n>0)cover.setLayoutParams(new FrameLayout.LayoutParams(n,n,Gravity.CENTER));
        }
    }
    private void background(int c){
        tint=c;
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{c,0xff211b30,0xff0a0910}));
    }
    private void art(){
        String id=service.queueId+"-"+service.index;
        if(id.equals(lastTrack)&&displayed==service.artwork)return;
        lastTrack=id;displayed=service.artwork;
        int color=0xff722c53;
        if(displayed==null){
            cover.setScaleType(ImageView.ScaleType.CENTER);
            cover.setImageDrawable(new FolioIcon(Kind.MUSIC,0xfff7d8f4,dp(76)));
            GradientDrawable wash=new GradientDrawable(GradientDrawable.Orientation.TR_BL,new int[]{0xfffb7f85,0xff9c397a,0xff343479});
            wash.setCornerRadius(dp(23));cover.setBackground(wash);
        }else{
            cover.setBackground(round(0xff17131c,23));cover.setScaleType(ImageView.ScaleType.CENTER_CROP);cover.setImageBitmap(displayed);
            Bitmap sample=Bitmap.createScaledBitmap(displayed,1,1,true);
            float[] hsv=new float[3];Color.colorToHSV(sample.getPixel(0,0),hsv);
            hsv[1]=Math.max(.32f,hsv[1]);hsv[2]=.53f;color=Color.HSVToColor(hsv);
        }
        if(colorFade!=null)colorFade.cancel();
        colorFade=ValueAnimator.ofArgb(tint,color);colorFade.setDuration(510);
        colorFade.addUpdateListener(a->background((int)a.getAnimatedValue()));colorFade.start();
        cover.setAlpha(.5f);cover.setTranslationY(dp(12));
        cover.animate().alpha(1).translationY(0).setDuration(360).start();
    }
    private void render(){
        if(service==null||isDestroyed())return;
        if(service.queue.isEmpty()){finish();return;}
        title.setText(service.title);
        String status=service.error!=null?service.error:service.artist;
        artist.setText(status);artist.setSingleLine(service.error==null);
        artist.setVisibility(video&&service.error==null&&service.duration>0?View.GONE:View.VISIBLE);
        seek.setMax(service.duration);seek.setEnabled(service.duration>0);total.setText(time(service.duration));
        rate.setText(service.speed==1?"1×":service.speed+"×");
        play.setImageDrawable(new FolioIcon(service.playing?Kind.PAUSE:Kind.PLAY,Color.WHITE,dp(34)));
        play.setContentDescription(service.playing?"Pause":"Play");
        frame.setKeepScreenOn(video&&service.playing);
        if(video){
            if(!service.playing&&hidden)chrome(true);
            schedule();
        }else{
            art();float scale=service.playing?1f:.84f;
            cover.animate().scaleX(scale).scaleY(scale).setDuration(350).setInterpolator(new DecelerateInterpolator()).start();
            shuffle.setSelected(service.shuffle);repeat.setSelected(service.repeat);
            shuffle.setAlpha(service.shuffle?1f:.52f);repeat.setAlpha(service.repeat?1f:.52f);
            shuffle.setBackground(service.shuffle?round(0x44ffffff,26):null);
            repeat.setBackground(service.repeat?round(0x44ffffff,26):null);
        }
        resize();
    }
    private void speeds(){
        String[] labels={"0.5×","0.75×","1×","1.25×","1.5×","1.75×","2×"};
        new AlertDialog.Builder(this).setTitle("Playback speed").setSingleChoiceItems(labels,Math.round(service.speed*4)-2,
            (d,i)->{service.setSpeed(.5f+.25f*i);d.dismiss();}).show();
    }
    private void queue(){
        String[] names=new String[service.queue.size()];
        for(int i=0;i<names.length;i++){
            String path=service.queue.get(i).getLastPathSegment();
            String label=service.labels!=null&&i<service.labels.size()?service.labels.get(i):null;
            names[i]=i==service.index?service.title:label!=null?label:path==null?"Track "+(i+1):path.substring(path.lastIndexOf('/')+1);
        }
        new AlertDialog.Builder(this).setTitle("Play queue").setSingleChoiceItems(names,service.index,(d,i)->{
            service.jump(i);d.dismiss();
        }).show();
    }
    private void options(){
        var menu=new AlertDialog.Builder(this).setTitle(service.title);
        String[] items={"Play queue","Playback speed",service.repeat?"Repeat off":"Repeat one","Stop playback"};
        menu.setItems(items,(d,i)->{
            switch(i){
                case 0 -> queue();
                case 1 -> speeds();
                case 2 -> {service.repeat=!service.repeat;render();}
                case 3 -> service.stop();
            }
        }).show();
    }
}
