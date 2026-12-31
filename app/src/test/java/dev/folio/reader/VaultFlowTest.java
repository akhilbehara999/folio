package dev.folio.reader;

import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import javax.crypto.KeyGenerator;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="w360dp-h750dp-xhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class VaultFlowTest {
    public static class TestScreen extends VaultActivity {
        @Override VaultStore openStore(File dir)throws Exception {
            // Substitute only the hardware-backed key unavailable on the host.
            return new VaultStore(dir,KeyGenerator.getInstance("AES").generateKey());
        }
    }
    private View root;
    private View find(View node,String name,List<EditText> inputs){
        if(node instanceof EditText input)inputs.add(input);
        if(node instanceof TextView label && name.contentEquals(label.getText()))return node;
        if(node instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),name,inputs);
            if(child!=null)return child;
        }
        return null;
    }
    private void click(String action,String... data)throws Exception{
        for(int i=0;i<1000;i++){
            shadowOf(Looper.getMainLooper()).idle();
            List<EditText> inputs=new ArrayList<>();
            View button=find(root,action,inputs);
            if(button!=null){
                for(int j=0;j<data.length;j++)inputs.get(j).setText(data[j]);
                button.performClick();
                return;
            }
            Thread.sleep(15);
        }
        fail("Missing action "+action);
    }
    @Test public void setupRecoverLock()throws Exception{
        try(var c=Robolectric.buildActivity(TestScreen.class).setup()){
            root=c.get().getWindow().getDecorView();
            assertTrue((c.get().getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            click("Continue","0931","0931");
            click("Set up private copies","Where was it?","The Skylight","the skylight");
            click("Forgot PIN?");
            click("Verify answer","THE SKYLIGHT");
            click("Save PIN","0526","0526");
            click("Unlock","0526");
            manage(c.get());
            description("New private note").performClick();
            var modal=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            View page=modal.getWindow().getDecorView();
            assertTrue((modal.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            List<EditText> fields=new ArrayList<>();
            find(page,"absent",fields);
            fields.get(0).setText("Journal");
            fields.get(1).setText("Private draft");
            find(page,"+ Task",new ArrayList<>()).performClick();
            find(page,"Done",new ArrayList<>()).performClick();
            ((View)description("Options for Journal.folio-note").getParent()).performClick();
            for(int i=0;i<300;i++){
                shadowOf(Looper.getMainLooper()).idle();
                page=org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
                if(find(page,"Private draft",new ArrayList<>())!=null)break;
                Thread.sleep(15);
            }
            assertNotNull(find(page,"Private draft",new ArrayList<>()));
            find(page,"Done",new ArrayList<>()).performClick();
            description("Lock now").performClick();
            Note sample=new Note();
            sample.title="Local project";
            File source=Note.file(c.get(),UUID.randomUUID().toString());
            sample.write(source);
            c.get().getIntent().putExtra("noteId",source.getName());
            click("Unlock","0526");
            description("Options for Local project.folio-note");
            assertTrue(source.isFile());
            description("Lock now").performClick();
            sample.title="Move project";sample.write(source);
            c.get().getIntent().putExtra("noteId",source.getName()).putExtra("moveNote",true);
            click("Unlock","0526");
            description("Options for Move project.folio-note");
            assertFalse(source.exists());
            description("Lock now").performClick();
            shot(c.get(),"unlock");
            assertNotNull(find(root,"Forgot PIN?",new ArrayList<>()));
        }
    }
    private View description(String name)throws Exception{
        for(int i=0;i<400;i++){
            shadowOf(Looper.getMainLooper()).idle();
            var matches=new ArrayList<View>();
            root.findViewsWithText(matches,name,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            if(!matches.isEmpty())return matches.get(0);
            Thread.sleep(20);
        }
        throw new AssertionError(name);
    }
    private void shot(TestScreen screen,String file)throws Exception{
        String out=System.getenv("FOLIO_SNAPSHOTS");
        if(out==null)return;
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        View v=screen.scroll;
        int w=720,h=1500;
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        v.layout(0,0,w,h);
        screen.body.animate().cancel();
        screen.body.setAlpha(1);
        screen.body.setTranslationY(0);
        var bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888);
        v.draw(new android.graphics.Canvas(bitmap));
        try(var stream=new java.io.FileOutputStream(new File(out,file+".png"))){
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream);
        }
    }
    private void manage(TestScreen a)throws Exception{
        var resolver=shadowOf(a.getContentResolver());
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("test.files",new OpenTest.Files());
        var intent=new android.content.Intent();
        android.content.ClipData clip=null;
        for(String name:new String[]{"numbers.xlsx","formatted-word.docx","formatted-slides.pptx","pages.pdf","Weekend notes.txt"}){
            var uri=android.net.Uri.parse("content://test.files/"+android.net.Uri.encode(name));
            resolver.registerInputStreamSupplier(uri,()->name.endsWith("txt")?
                new java.io.ByteArrayInputStream("Vault-only text".getBytes()):getClass().getResourceAsStream("/"+name));
            if(clip==null)clip=android.content.ClipData.newRawUri("files",uri);
            else clip.addItem(new android.content.ClipData.Item(uri));
        }
        intent.setClipData(clip);
        description("Add encrypted copy").performClick();
        a.onActivityResult(510,android.app.Activity.RESULT_OK,intent);
        var options=description("Options for Weekend notes.txt");
        shot(a,"vault");
        ((View)options.getParent()).performClick();
        var dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        var view=dialog.getWindow().getDecorView();
        for(int n=0;n<200&&find(view,"Vault-only text",new ArrayList<>())==null;n++){
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(20);
        }
        assertNotNull(find(view,"Vault-only text",new ArrayList<>()));
        assertTrue((dialog.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
        dialog.dismiss();
        assertFalse(a.getSharedPreferences("library",0).getString("history","").contains("Weekend notes"));
        options.performClick();
        OpenTest.choose("Rename");
        View sheet=org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
        ArrayList<EditText> fields=new ArrayList<>();
        View save=find(sheet,"Save name",fields);
        fields.get(0).setText("Plans.txt");save.performClick();
        description("Options for Plans.txt").performClick();
        OpenTest.choose("Add star");
        description("Options for Plans.txt");
        click("Starred");
        assertNull(find(root,"pages.pdf",new ArrayList<>()));
        description("Options for Plans.txt").performClick();
        OpenTest.choose("Delete");
        OpenTest.choose("Cancel");
        description("Options for Plans.txt").performClick();
        OpenTest.choose("Delete");
        OpenTest.choose("Delete permanently");
        description("Lock now");
        click("All files");
        assertNull(find(root,"Plans.txt",new ArrayList<>()));
        assertNotNull(find(root,"pages.pdf",new ArrayList<>()));
    }
}
