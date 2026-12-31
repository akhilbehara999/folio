package dev.folio.reader;

import android.app.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LibraryTest {
    private View find(View node,String text){
        if(node instanceof TextView v&&text.contentEquals(v.getText()))return v;
        if(text.contentEquals(String.valueOf(node.getContentDescription())))return node;
        if(node instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View v=find(group.getChildAt(i),text);if(v!=null)return v;
        }
        return null;
    }
    private View root(Activity a){return a.getWindow().getDecorView();}
    private void layout(Activity a,String name)throws Exception{
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(550));
        View v=a.findViewById(android.R.id.content);
        int w=720,h=1560;
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        v.layout(0,0,w,h);
        String out=System.getenv("FOLIO_LIBRARY_SNAPSHOTS");
        if(out==null)return;
        var bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888);
        v.draw(new android.graphics.Canvas(bitmap));
        try(var stream=new java.io.FileOutputStream(new java.io.File(out,name+".png"))){
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream);
        }
    }
    @Test public void sessionArtworkStaysSmall(){
        var b=android.graphics.Bitmap.createBitmap(1200,600,android.graphics.Bitmap.Config.ARGB_8888);
        var small=PlaybackService.preview(b);
        assertEquals(256,small.getWidth());
        assertEquals(128,small.getHeight());
        assertNull(PlaybackService.preview(null));
    }
    @Test public void closedPdfDoesNotSubmitWork(){
        var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
        pool.shutdownNow();
        var list=new PdfList(RuntimeEnvironment.getApplication(),i->{throw new AssertionError();},1,0,pool,i->{},()->{});
        assertNotNull(list.getAdapter().getView(0,null,list));
    }
    @Test public void settingsAndPolicy()throws Exception{
        try(var c=Robolectric.buildActivity(SettingsActivity.class).setup()){
            var a=c.get();View v=root(a);
            find(v,"Light").performClick();
            assertEquals(1,a.getSharedPreferences("library",0).getInt("theme",0));
            find(v,"Resume videos").performClick();
            assertFalse(a.getSharedPreferences("library",0).getBoolean("resume_video",true));
            layout(a,"settings");
            find(v,"Privacy policy").performClick();
            assertNotNull(find(v,"Media access"));
            find(v,"Akhil Behara  ↗  Portfolio").performClick();
            Intent opened=shadowOf(a).getNextStartedActivity();
            assertEquals(SettingsActivity.PORTFOLIO,opened.getDataString());
            a.onBackPressed();assertNotNull(find(root(a),"Theme"));
        }
    }
    @Test public void filesInPairs()throws Exception{
        try(var c=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=c.get();
            find(root(a),"Files").performClick();layout(a,"files");
            View left=find(root(a),"Music"),right=find(root(a),"Videos");
            assertNotNull(left);assertNotNull(right);
            assertSame(left.getParent().getParent(),right.getParent().getParent());
            assertTrue(left.getHeight()>0);
            assertNotNull(find(root(a),"Batch processing"));
            find(root(a),"Settings").performClick();
            assertEquals(SettingsActivity.class.getName(),shadowOf(a).getNextStartedActivity().getComponent().getClassName());
        }
    }
    private Intent library(boolean video){
        return new Intent(RuntimeEnvironment.getApplication(),MediaLibrary.class).putExtra("tool",video?"Videos":"Music");
    }
    @Test public void deniedKeepsPicker(){
        var app=RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(MediaLibrary.permission(false));
        MediaLibrary.prefs(app).edit().putBoolean("asked"+MediaLibrary.permission(false),true).apply();
        try(var c=Robolectric.buildActivity(MediaLibrary.class,library(false)).setup()){
            var a=c.get();
            assertNotNull(find(root(a),"Allow audio access"));
            find(root(a),"Open individual files").performClick();
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,shadowOf(a).getNextStartedActivity().getAction());
        }
    }
    private void indexed(boolean video)throws Exception{
        Application app=RuntimeEnvironment.getApplication();
        if(video)shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        else shadowOf(app).grantPermissions(MediaLibrary.permission(false));
        ShadowContentResolver.registerProviderInternal("media",new OpenTest.Files(){
            @Override public Cursor query(Uri uri,String[] cols,String sel,String[] args,String order){
                MatrixCursor c=new MatrixCursor(cols);
                String ext=video?".mp4":".mp3";
                String folder=video?"Camera":"Favourites";
                String base=video?"DCIM/":"Music/";
                c.addRow(new Object[]{7,"Sunset"+ext,8000,122000,video?folder:"Travel",base+folder+"/","external_primary"});
                c.addRow(new Object[]{9,"Clip"+ext,8000,90000,video?"WhatsApp Video":"Road",video?"WhatsApp/Media/WhatsApp Video/":"Podcasts/","external_primary"});
                c.addRow(new Object[]{8,"Night drive"+ext,9000,199000,video?folder:"Road",base+folder+"/","external_primary"});
                c.addRow(new Object[]{11,"Movie"+ext,9000,200000,"Download","Download/","external_primary"});
                c.addRow(new Object[]{12,"Old"+ext,5000,19000,folder,"Backup/"+folder+"/","external_primary"});
                return c;
            }
        });
        try(var c=Robolectric.buildActivity(MediaLibrary.class,library(video)).setup()){
            MediaLibrary a=c.get();String name=video?"Sunset.mp4":"Sunset.mp3";
            String folder=video?"Camera":"Favourites",ext=video?".mp4":".mp3";
            for(int i=0;i<200&&find(root(a),folder)==null;i++){
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20));Thread.sleep(10);
            }
            layout(a,video?"videos":"music");
            if(video)assertNotNull(find(root(a),"Manage selected videos"));
            assertNotNull(find(root(a),"4 folders"));
            assertNull(find(root(a),name));
            assertNotNull(find(root(a),video?"WhatsApp Video":"Podcasts"));
            ((View)find(root(a),folder).getParent().getParent()).performClick();
            layout(a,video?"camera":"favourites");
            assertNotNull(find(root(a),"Night drive"+ext));
            assertNull(find(root(a),"Old"+ext));
            assertNull(find(root(a),"Clip"+ext));
            EditText query=(EditText)find(root(a),"");
            query.setText(video?"Night":"Road");
            layout(a,video?"video-search":"artist-search");
            assertNotNull(find(root(a),"Night drive"+ext));
            assertNull(find(root(a),"Clip"+ext));
            assertNull(find(root(a),name));
            query.setText("");
            layout(a,video?"camera":"favourites");
            View v=find(root(a),name);assertNotNull(v);
            ((View)v.getParent().getParent()).performClick();
            Intent open=shadowOf(a).getNextStartedActivity();
            assertEquals(PlayerActivity.class.getName(),open.getComponent().getClassName());
            assertEquals(video,open.getBooleanExtra("video",!video));
            ArrayList<Uri> files=open.getParcelableArrayListExtra("files");
            assertEquals(2,files.size());
            assertEquals("7",files.get(0).getLastPathSegment());
            assertEquals("8",files.get(1).getLastPathSegment());
            a.onBackPressed();layout(a,video?"folders":"music-folders");
            assertNotNull(find(root(a),"4 folders"));
            find(root(a),video?"All videos":"All music").performClick();
            layout(a,video?"all-videos":"all-music");
            assertNotNull(find(root(a),"Clip"+ext));
            assertNotNull(find(root(a),name));
            find(root(a),"Back").performClick();layout(a,video?"folders":"music-folders");
            assertNotNull(find(root(a),"4 folders"));
        }
    }
    @Test public void indexedMusic()throws Exception{indexed(false);}
    @Test public void selectedVideos()throws Exception{indexed(true);}
    @Test public void notesOverview()throws Exception{
        Application app=RuntimeEnvironment.getApplication();
        String[] titles={"Weekend in Kyoto","Design review","Books to read"};
        for(int i=0;i<3;i++){
            Note note=new Note();note.title=titles[i];
            note.blocks.get(0).text=new String[]{"Pick up rail passes and check in near the river.","Review the new icons and simplify the navigation.","The Left Hand of Darkness · The Dispossessed"}[i];
            if(i==0){
                note.blocks.add(new Note.Block(Note.Style.Task,"Reserve a room",true));
                note.blocks.add(new Note.Block(Note.Style.Task,"Pack bags",false));
            }
            var file=Note.file(app,java.util.UUID.randomUUID().toString());
            note.write(file);
            if(i==0)app.getSharedPreferences("pins.notes",0).edit().putBoolean(file.getName(),true).apply();
        }
        try(var c=Robolectric.buildActivity(NotesActivity.class).setup()){
            var a=c.get();
            waitFor(a,titles[0]);layout(a,"notes");
            assertNotNull(find(root(a),"1 / 2 done"));
            assertNotNull(find(root(a),"Pinned"));
            ((EditText)find(root(a),"")).setText("icons");
            assertNotNull(find(root(a),titles[1]));assertNull(find(root(a),titles[0]));
        }
    }
    private void waitFor(Activity a,String text)throws Exception{
        for(int i=0;i<200&&find(root(a),text)==null;i++){
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20));Thread.sleep(10);
        }
        assertNotNull(text,find(root(a),text));
    }
    @Test public void moveMusic()throws Exception{moveFile(false);}
    @Test public void moveVideo()throws Exception{moveFile(true);}
    private void moveFile(boolean video)throws Exception{
        Application app=RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(MediaLibrary.permission(video));
        String file=video?"Clip.mp4":"Song.mp3";
        var path=new java.util.concurrent.atomic.AtomicReference<>("Download/");
        ShadowContentResolver.registerProviderInternal("media",new OpenTest.Files(){
            @Override public Cursor query(Uri uri,String[] cols,String sel,String[] args,String order){
                MatrixCursor c=new MatrixCursor(cols);
                c.addRow(new Object[]{7,file,8000,122000,"Artist",path.get(),"external_primary"});
                return c;
            }
            @Override public int update(Uri uri,ContentValues values,String where,String[] args){
                assertEquals("7",uri.getLastPathSegment());
                path.set(values.getAsString("relative_path"));return 1;
            }
        });
        try(var c=Robolectric.buildActivity(MediaLibrary.class,library(video)).setup()){
            var a=c.get();
            waitFor(a,"Download");
            find(root(a),"＋ New folder").performClick();
            var dialog=(AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
            var input=(EditText)find(dialog.getWindow().getDecorView(),"");
            input.setText("../bad");dialog.getButton(-1).performClick();assertTrue(dialog.isShowing());
            input.setText("Weekend");dialog.getButton(-1).performClick();
            waitFor(a,"Weekend");
            assertNotNull(find(root(a),video?"0 videos":"0 tracks"));
            find(root(a),video?"All videos":"All music").performClick();
            waitFor(a,file);
            find(root(a),"Options for "+file).performClick();
            var popup=org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
            var menu=popup.getMenu();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(menu,"performItemAction",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(MenuItem.class,menu.getItem(1)),
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class,0));
            var chooser=(AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
            chooser.getListView().performItemClick(null,1,1);
            for(int i=0;i<200&&path.get().equals("Download/");i++)Thread.sleep(10);
            assertEquals((video?"Movies":"Music")+"/folio/Weekend/",path.get());
            a.onBackPressed();waitFor(a,"1 folder");layout(a,video?"custom-video":"custom-music");
            ((View)find(root(a),"Weekend").getParent().getParent()).performClick();
            waitFor(a,file);
            assertFalse(MediaLibrary.prefs(app).contains(video?"folders.audio":"folders.video"));
        }
    }
}
