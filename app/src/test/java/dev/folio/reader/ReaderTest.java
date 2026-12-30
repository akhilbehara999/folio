package dev.folio.reader;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.view.MotionEvent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class ReaderTest {
    private View find(View v,String text){
        if(v instanceof TextView t && text.contentEquals(t.getText()))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View result=find(group.getChildAt(i),text);
            if(result!=null)return result;
        }
        return null;
    }
    @Test public void libraryNavigation(){
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity main=controller.get();
            View root=main.getWindow().getDecorView();
            for(String item:new String[]{"folio","Browse files","PDF","Word","Slides","Sheets","EPUB","Images","Text"})
                assertNotNull(item,find(root,item));
            find(root,"Files").performClick();
            for(String title:new String[]{"Image resizer","File compressor","Image converter"})assertNotNull(find(root,title));
            for(String title:new String[]{"Browse device and cloud","Private copies","Recent files"})assertNull(find(root,title));
            find(root,"Saved").performClick();
            assertNotNull(find(root,"Add favorites from the file menu."));
            main.onBackPressed();
            assertNotNull(find(root,"Browse files"));
        }
    }
    @Test public void gestures(){
        PageSwipe swipe=new PageSwipe(1);
        swipe.track(MotionEvent.obtain(0,0,0,200,100,0),true);
        assertEquals(1,swipe.track(MotionEvent.obtain(0,200,1,40,102,0),true));
        swipe.track(MotionEvent.obtain(0,0,0,200,100,0),true);
        assertEquals(0,swipe.track(MotionEvent.obtain(0,200,1,201,5,0),true));
        swipe.track(MotionEvent.obtain(0,0,0,200,100,0),false);
        assertEquals(0,swipe.track(MotionEvent.obtain(0,200,1,42,100,0),true));
    }
}
