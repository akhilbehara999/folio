package dev.folio.reader;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ToolFlowTest {
    private View find(View v,String label){
        if(v instanceof TextView text && label.contentEquals(text.getText()))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View match=find(group.getChildAt(i),label);
            if(match!=null)return match;
        }
        return null;
    }
    private View await(View v,String label)throws Exception{
        for(int i=0;i<150;i++){
            shadowOf(Looper.getMainLooper()).idle();
            View result=find(v,label);
            if(result!=null)return result;
            Thread.sleep(20);
        }
        throw new AssertionError("Missing "+label);
    }
    @Test public void localNotesEditor()throws Exception{
        try(var c=Robolectric.buildActivity(NotesActivity.class).setup()){
            View root=c.get().getWindow().getDecorView();
            await(root,"＋  New note").performClick();
            var dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            View page=dialog.getWindow().getDecorView();
            await(page,"+ Task").performClick();
            var checks=new java.util.ArrayList<View>();
            page.findViewsWithText(checks,"Completed",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1,checks.size());
            ((CheckBox)checks.get(0)).setChecked(true);
            await(page,"Done").performClick();
            await(root,"Untitled");
            assertTrue(Note.read(Note.dir(c.get()).listFiles()[0]).blocks.get(1).checked);
        }
    }
    @Test public void resizeSaveThroughAndroidPicker()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        ShadowContentResolver.registerProviderInternal("test.files",new OpenTest.Files());
        Uri input=Uri.parse("content://test.files/photo.png");
        Uri output=Uri.parse("content://test.files/photo-40x30.png");
        ByteArrayOutputStream image=new ByteArrayOutputStream(),result=new ByteArrayOutputStream();
        Bitmap.createBitmap(80,60,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,image);
        shadowOf(app.getContentResolver()).registerInputStreamSupplier(input,()->new ByteArrayInputStream(image.toByteArray()));
        shadowOf(app.getContentResolver()).registerOutputStreamSupplier(output,()->result);
        Intent intent=new Intent(app,FileToolActivity.class).putExtra("tool",FileTools.RESIZE);
        try(var controller=Robolectric.buildActivity(FileToolActivity.class,intent).setup()){
            FileToolActivity a=controller.get();
            View root=a.getWindow().getDecorView();
            a.onActivityResult(400,Activity.RESULT_OK,new Intent().setData(input));
            await(root,"50%").performClick();
            assertNotNull(find(root,"40"));
            assertNotNull(find(root,"30"));
            await(root,"Resize image").performClick();
            await(root,"Save a copy").performClick();
            a.onActivityResult(401,Activity.RESULT_OK,new Intent().setData(output));
            await(root,"Saved");
            Bitmap actual=BitmapFactory.decodeByteArray(result.toByteArray(),0,result.size());
            assertEquals(40,actual.getWidth());
            assertEquals(30,actual.getHeight());
        }
    }
}
