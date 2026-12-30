package dev.folio.reader;

import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import android.app.Dialog;
import android.os.Looper;
import java.io.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,shadows={HostPdf.class,HostPdf.Page.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class VaultPreviewTest {
    private View child(View view,Class<?> type){
        if(type.isInstance(view))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View match=child(group.getChildAt(i),type);
            if(match!=null)return match;
        }
        return null;
    }
    @Test public void privateFormats()throws Exception{
        try(var controller=Robolectric.buildActivity(VaultFlowTest.TestScreen.class).setup()){
            VaultActivity host=controller.get();
            for(String name:new String[]{"pages.pdf","numbers.xlsx","story.epub","formatted-word.docx","formatted-slides.pptx","photo.png"}){
                byte[] data;
                if(name.equals("photo.png")){
                    var bytes=new ByteArrayOutputStream();
                    Bitmap.createBitmap(80,60,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,bytes);
                    data=bytes.toByteArray();
                }else try(InputStream stream=getClass().getResourceAsStream("/"+name)){data=stream.readAllBytes();}
                Dialog d=new Dialog(host);
                try(VaultPreview preview=new VaultPreview(host,Runnable::run,name,data)){
                    preview.prepare();
                    preview.show(d);
                    shadowOf(Looper.getMainLooper()).idle();
                    View root=d.getWindow().getDecorView();
                    if(name.endsWith(".pdf"))assertEquals(2,((PdfList)child(root,PdfList.class)).getCount());
                    else if(name.endsWith(".png"))assertNotNull(child(root,ZoomPageView.class));
                    else {
                        ReaderWebView web=(ReaderWebView)child(root,ReaderWebView.class);
                        assertNotNull(name,web);
                        assertFalse(web.getSettings().getAllowFileAccess());
                        if(name.endsWith(".docx")||name.endsWith(".pptx")){
                            var response=OpenTest.resource(web,"https://folio.invalid/office/document");
                            assertArrayEquals(data,response.getData().readAllBytes());
                        }
                    }
                }finally{d.dismiss();}
                assertArrayEquals(new byte[data.length],data);
            }
        }
    }
}
