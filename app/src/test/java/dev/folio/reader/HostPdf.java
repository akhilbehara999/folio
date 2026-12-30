package dev.folio.reader;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;

// Host JVM lacks Android's PDFium and raw file descriptor API. Only replace
// the OS rasterizer, keeping Folio's file loading, routing and JPEG encoding.
@Implements(PdfRenderer.class)
public class HostPdf {
    private PDDocument document;
    @Implementation protected void __constructor__(ParcelFileDescriptor fd) throws IOException {
        try(var in=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
            document=Loader.loadPDF(in.readAllBytes());
        }
    }
    @Implementation protected int getPageCount(){return document.getNumberOfPages();}
    @Implementation protected void close() throws IOException {document.close();}
    @Implementation protected PdfRenderer.Page openPage(int index){
        PdfRenderer.Page result=Shadow.newInstanceOf(PdfRenderer.Page.class);
        Page shadow=Shadow.extract(result);
        shadow.index=index;shadow.document=document;
        return result;
    }
    @Implements(PdfRenderer.Page.class)
    public static class Page {
        private int index;
        private PDDocument document;
        @Implementation protected int getWidth(){return (int)document.getPage(index).getMediaBox().getWidth();}
        @Implementation protected int getHeight(){return (int)document.getPage(index).getMediaBox().getHeight();}
        @Implementation protected void close(){}
        @Implementation protected void render(Bitmap bitmap,Rect clip,Matrix matrix,int mode) throws IOException {
            // Android's compile classpath excludes java.desktop, available on the test JVM.
            try {
                var renderer=new org.apache.pdfbox.rendering.PDFRenderer(document);
                Object image=renderer.getClass().getMethod("renderImage",int.class,float.class)
                    .invoke(renderer,index,Math.max((bitmap.getWidth()+1f)/getWidth(),(bitmap.getHeight()+1f)/getHeight()));
                int width=bitmap.getWidth(),height=bitmap.getHeight();
                int[] pixels=(int[])image.getClass().getMethod("getRGB",int.class,int.class,int.class,int.class,
                        int[].class,int.class,int.class).invoke(image,0,0,width,height,null,0,width);
                bitmap.setPixels(pixels,0,width,0,0,width,height);
            }catch(ReflectiveOperationException e){throw new IOException(e);}
        }
    }
}
