package dev.folio.reader;

import android.graphics.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.apache.pdfbox.Loader;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static dev.folio.reader.FileTools.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,shadows={HostPdf.class,HostPdf.Page.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FileToolsTest {
    @Rule public TemporaryFolder dir=new TemporaryFolder();
    private File picture(Bitmap.CompressFormat format)throws Exception{
        Bitmap b=Bitmap.createBitmap(384,256,Bitmap.Config.ARGB_8888);
        int[] pixels=new int[384*256];
        Random random=new Random(4);
        for(int i=0;i<pixels.length;i++)pixels[i]=0xff000000|random.nextInt();
        pixels[0]=0;
        b.setPixels(pixels,0,384,0,0,384,256);
        File file=dir.newFile();
        try(OutputStream out=new FileOutputStream(file)){assertTrue(b.compress(format,100,out));}
        b.recycle();
        return file;
    }

    @Test public void batchSelectionAndScale()throws Exception{
        var first=android.net.Uri.parse("content://demo/1");
        var second=android.net.Uri.parse("content://demo/2");
        var clip=android.content.ClipData.newRawUri("files",first);
        clip.addItem(new android.content.ClipData.Item(second));
        var data=new android.content.Intent().setData(first);
        data.setClipData(clip);
        assertEquals(Arrays.asList(first,second),BatchActivity.uris(data));
        for(var item:BatchActivity.uris(data)){
            File raw=picture(Bitmap.CompressFormat.PNG),out=dir.newFile();
            BatchActivity.convert(inspect(raw,"in.png",RESIZE),RESIZE,"png",50,90,0,out);
            Bitmap b=BitmapFactory.decodeFile(out.getPath());
            assertEquals(192,b.getWidth());assertEquals(128,b.getHeight());b.recycle();
        }
    }

    @Test public void noteRoundTrip()throws Exception{
        Note n=new Note();
        n.title="Résumé";
        n.blocks.get(0).text="Paragraph";
        n.blocks.add(new Note.Block(Note.Style.Task,"Ship",true));
        n.blocks.add(new Note.Block(Note.Style.Quote,"Two\nlines",false));
        File file=dir.newFile();n.write(file);
        assertEquals(n.markdown(),Note.read(file).markdown());
        n.title="Revision";n.write(file);
        String md=Note.read(file).markdown();
        assertTrue(md.startsWith("# Revision"));
        assertTrue(md.contains("- [x] Ship"));
        assertTrue(md.contains("> Two\n> lines"));
    }

    @Test public void compactJsonWithoutChangingValues()throws Exception{
        File raw=dir.newFile(),result=dir.newFile();
        String value="{ \"id\" : 1234567890123456789, \"name\" : \"One  Two\" }";
        try(FileWriter w=new FileWriter(raw)){w.write(value);}
        process(inspect(raw,"data.json",COMPRESS),COMPRESS,"json",0,0,95,0,result);
        assertEquals("{\"id\":1234567890123456789,\"name\":\"One  Two\"}",new String(java.nio.file.Files.readAllBytes(result.toPath())));
    }

    @Test public void resizeAndConvert()throws Exception{
        File raw=picture(Bitmap.CompressFormat.PNG);
        Source s=inspect(raw,"in.png",RESIZE);
        assertEquals(384,s.width());
        File image=dir.newFile();
        process(s,RESIZE,"png",96,64,95,0,image);
        Bitmap result=BitmapFactory.decodeFile(image.getPath());
        assertEquals(96,result.getWidth());
        assertEquals(64,result.getHeight());
        process(s,CONVERT,"jpeg",384,256,95,0,image);
        Source jpeg=inspect(image,"out.jpeg",CONVERT);
        assertEquals("jpeg",jpeg.ext());
        File converted=dir.newFile();
        process(jpeg,CONVERT,"png",384,256,95,0,converted);
        assertEquals("png",inspect(converted,"out.png",CONVERT).ext());
        assertThrows(IOException.class,()->dimensions(5000,5000));
    }

    @Test public void pdfRoundTripAndCompression()throws Exception{
        File raw=picture(Bitmap.CompressFormat.PNG);
        Source s=inspect(raw,"in.png",CONVERT);
        File pdf=dir.newFile();
        process(s,CONVERT,"pdf",384,256,95,0,pdf);
        try(var doc=Loader.loadPDF(pdf)){
            assertEquals(1,doc.getNumberOfPages());
            assertEquals(384f,doc.getPage(0).getMediaBox().getWidth(),0);
        }
        Source rendered=inspect(pdf,"out.pdf",CONVERT);
        for(String ext:new String[]{"png","jpg","jpeg"}){
            File result=dir.newFile();
            process(rendered,CONVERT,ext,0,0,95,0,result);
            assertEquals(ext,inspect(result,"page."+ext,CONVERT).ext());
        }
        File smaller=dir.newFile();
        process(rendered,COMPRESS,"pdf",0,0,18,0,smaller);
        assertTrue(smaller.length()<pdf.length());
        assertEquals(1,inspect(smaller,"copy.pdf",CONVERT).pages());
    }

    @Test public void multipage()throws Exception{
        File input=dir.newFile();
        try(InputStream in=getClass().getResourceAsStream("/pages.pdf");OutputStream out=new FileOutputStream(input)){
            copy(in,out,LIMIT);
        }
        Source s=inspect(input,"pages.pdf",CONVERT);
        assertEquals(2,s.pages());
        File page=dir.newFile();
        process(s,CONVERT,"jpg",0,0,95,1,page);
        assertEquals("jpg",inspect(page,"2.jpg",CONVERT).ext());
        assertThrows(IOException.class,()->process(s,COMPRESS,"pdf",0,0,90,0,dir.newFile()));
    }

    @Test public void fileSizeAndDocumentIntegrity()throws Exception{
        for(String ext:new String[]{"png","jpg"}){
            File input=picture(ext.equals("png")?Bitmap.CompressFormat.PNG:Bitmap.CompressFormat.JPEG);
            Source s=inspect(input,"a."+ext,COMPRESS);
            File compressed=dir.newFile();
            process(s,COMPRESS,ext,0,0,35,0,compressed);
            assertTrue(compressed.length()<input.length());
            assertEquals(384,inspect(compressed,"output."+ext,COMPRESS).width());
            if(ext.equals("png"))assertEquals(0,Color.alpha(BitmapFactory.decodeFile(compressed.getPath()).getPixel(0,0)));
        }
        File fixture=dir.newFile();
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(fixture))){
            out.putNextEntry(new ZipEntry("word/document.xml"));
            out.write("<doc>Keep this text</doc>".getBytes());
            out.putNextEntry(new ZipEntry("word/media/image1.jpg"));
            try(InputStream in=new FileInputStream(picture(Bitmap.CompressFormat.JPEG))){copy(in,out,LIMIT);}
        }
        File result=dir.newFile();
        process(inspect(fixture,"a.docx",COMPRESS),COMPRESS,"docx",0,0,30,0,result);
        assertTrue(result.length()<fixture.length());
        try(ZipFile zip=new ZipFile(result)){
            assertEquals("<doc>Keep this text</doc>",new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes()));
            assertNotNull(BitmapFactory.decodeStream(zip.getInputStream(zip.getEntry("word/media/image1.jpg"))));
        }
    }
}
