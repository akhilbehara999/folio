package dev.folio.reader;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlaybackTest {
    @Test public void routesByMimeAndExtension(){
        assertEquals("Videos",MediaLibrary.type("Trip.MKV",null));
        assertEquals("Music",MediaLibrary.type("Track.mp3","application/octet-stream"));
        assertEquals("Videos",MediaLibrary.type("File","video/mp4"));
        assertEquals("Music",MediaLibrary.type("File","audio/ogg"));
        assertNull(MediaLibrary.type("slides.pptx",null));
    }
    @Test public void keepsExtensionAndBlocksPaths(){
        assertEquals("Day 1.mp4",MediaLibrary.renamed(" Day 1 ","old.mp4"));
        assertEquals("June.MP3",MediaLibrary.renamed("June.MP3","old.mp3"));
        assertNull(MediaLibrary.renamed("../file","old.mp3"));
        assertNull(MediaLibrary.renamed("   ","old.mp3"));
    }
    @Test public void queueAndTime(){
        assertEquals(2,PlaybackService.nextIndex(0,3,-1));
        assertEquals(0,PlaybackService.nextIndex(2,3,1));
        assertEquals(0,PlaybackService.nextIndex(0,1,1));
        assertEquals("1:01:02",PlayerActivity.time(3662000));
        assertEquals("0:00",PlayerActivity.time(-1));
    }
    @Test public void recentItemsRemainSeparate(){
        Context c=RuntimeEnvironment.getApplication();
        Uri song=Uri.parse("content://test.files/track.mp3"),movie=Uri.parse("content://test.files/clip.mp4");
        MediaLibrary.remember(c,true,movie,new MediaLibrary.Item(movie,"clip.mp4",900));
        MediaLibrary.remember(c,false,song,new MediaLibrary.Item(song,"track.mp3",100));
        MediaLibrary.remember(c,false,song,null);
        assertEquals("[]",MediaLibrary.prefs(c).getString("music",null));
        assertTrue(MediaLibrary.prefs(c).getString("video","").contains("clip.mp4"));
    }
    private void provider()throws Exception{
        File f=File.createTempFile("test-media",".bin",RuntimeEnvironment.getApplication().getCacheDir());
        try(FileOutputStream out=new FileOutputStream(f)){out.write(new byte[80]);}
        OpenTest.Files files=new OpenTest.Files(){
            @Override public AssetFileDescriptor openAssetFile(Uri uri,String mode)throws FileNotFoundException{
                return new AssetFileDescriptor(ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY),0,f.length());
            }
        };
        var info=new android.content.pm.ProviderInfo();info.authority="test.files";info.exported=true;
        files.attachInfo(RuntimeEnvironment.getApplication(),info);
        ShadowContentResolver.registerProviderInternal("test.files",files);
        ShadowMediaPlayer.setMediaInfoProvider(source->new ShadowMediaPlayer.MediaInfo(90000,1));
    }
    private void waitReady(PlaybackService s)throws Exception{
        for(int n=0;n<200&&s.duration==0&&s.error==null;n++){
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20));Thread.sleep(10);
        }
        assertNull(s.error);assertEquals(90000,s.duration);
    }
    @Test public void servicePlayback()throws Exception{
        provider();
        var controller=Robolectric.buildService(PlaybackService.class).create();
        PlaybackService s=controller.get();
        try{
            s.visible=true;
            s.open("tracks",Arrays.asList(Uri.parse("content://test.files/first.mp3"),Uri.parse("content://test.files/second.mp3")),false);
            waitReady(s);
            assertTrue(s.playing);
            s.pause();assertFalse(s.playing);
            s.play();assertTrue(s.playing);
            s.next(1);waitReady(s);assertEquals(1,s.index);
            s.stop();assertFalse(PlaybackService.active);assertNull(PlaybackService.current);
        }finally{controller.destroy();}
    }
    @Test public void audioScreen()throws Exception{screen(false);}
    @Test public void videoScreen()throws Exception{screen(true);}
    private void screen(boolean video)throws Exception{
        provider();
        var controller=Robolectric.buildService(PlaybackService.class).create();
        PlaybackService s=controller.get();
        var app=RuntimeEnvironment.getApplication();
        var inputs=new ArrayList<Uri>();
        inputs.add(Uri.parse("content://test.files/"+(video?"Coast.mp4":"Evening.mp3")));
        Intent intent=new Intent(app,PlayerActivity.class).putExtra("video",video).putExtra("queueId","q")
            .putParcelableArrayListExtra("files",inputs);
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,PlaybackService.class),s.onBind(intent));
        try(var c=Robolectric.buildActivity(PlayerActivity.class,intent).setup()){
            shadowOf(Looper.getMainLooper()).idle();
            waitReady(s);
            View content=c.get().findViewById(android.R.id.content);
            assertNotNull(content);
            String out=System.getenv("FOLIO_PLAYBACK_SNAPSHOTS");
            if(out!=null){
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600));
                int w=720,h=1560;
                content.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
                content.layout(0,0,w,h);
                var bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888);
                content.draw(new android.graphics.Canvas(bitmap));
                try(var stream=new FileOutputStream(new File(out,video?"video.png":"music.png"))){
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream);
                }
            }
            ArrayList<View> actions=new ArrayList<>();
            content.findViewsWithText(actions,"Playback position",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1,actions.size());
            assertEquals(90000,((SeekBar)actions.get(0)).getMax());
            if(video){
                ArrayList<View> toggles=new ArrayList<>();
                content.findViewsWithText(toggles,"Toggle video controls",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                assertEquals(1,toggles.size());
                View toggle=toggles.get(0);
                int click=android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK;
                assertTrue(toggle.performAccessibilityAction(click,null));
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350));
                assertFalse(actions.get(0).isShown());
                assertTrue(toggle.performAccessibilityAction(click,null));
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350));
                assertTrue(actions.get(0).isShown());
                c.pause().stop();assertFalse(s.playing);
            }
        }finally{controller.destroy();}
    }
}
