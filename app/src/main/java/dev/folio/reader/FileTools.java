package dev.folio.reader;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import androidx.exifinterface.media.ExifInterface;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

final class FileTools {
    static final String RESIZE="Image resizer", COMPRESS="File compressor", CONVERT="Image converter";
    static final String[] OFFICE={"docx","pptx","xlsx","odt","ods","odp","epub","cbz"};
    static final int LIMIT=160*1024*1024;
    record Source(File file, String ext, int width, int height, int orientation, int pages) {
        boolean pdf(){return ext.equals("pdf");}
        boolean image(){return width>0;}
    }

    static Source inspect(File file, String name, String tool) throws IOException {
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        try(InputStream in=new FileInputStream(file)){
            byte[] header=new byte[1024];
            int n=in.read(header);
            if(n>4 && new String(header,0,n,StandardCharsets.ISO_8859_1).contains("%PDF-")){
                if(RESIZE.equals(tool))throw new IOException("Choose a JPG, PNG or WebP image.");
                try(PdfRenderer pdf=pdf(file)){
                    if(pdf.getPageCount()<1)throw new IOException("Empty PDF");
                    return new Source(file,"pdf",0,0,1,pdf.getPageCount());
                }
            }
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),bounds);
        if(bounds.outWidth>0 && bounds.outHeight>0){
            String type=switch(String.valueOf(bounds.outMimeType)){
                case "image/png" -> "png";
                case "image/jpeg" -> ext.equals("jpeg")?"jpeg":"jpg";
                case "image/webp" -> "webp";
                default -> throw new IOException("Choose a JPG, PNG or WebP still image.");
            };
            if(!isStill(file,type))throw new IOException("Animated images cannot be processed without losing frames.");
            int rotation=1;
            try{rotation=new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);}
            catch(IOException ignored){}
            int w=bounds.outWidth,h=bounds.outHeight;
            return new Source(file,type,rotation>=5?h:w,rotation>=5?w:h,rotation,0);
        }
        if(COMPRESS.equals(tool) && ext.equals("json"))return new Source(file,ext,0,0,1,0);
        if(COMPRESS.equals(tool) && Arrays.asList(OFFICE).contains(ext)){
            try(ZipFile archive=new ZipFile(file)){
                if(archive.size()<1 || archive.size()>10000)throw new IOException("Unsupported document size.");
            }
            return new Source(file,ext,0,0,1,0);
        }
        throw new IOException("Unsupported file. Choose one of the formats listed above.");
    }

    private static boolean isStill(File file,String type)throws IOException{
        if(type.startsWith("jp"))return true;
        try(RandomAccessFile f=new RandomAccessFile(file,"r")){
            if(type.equals("webp")){
                f.seek(12);
                if(f.readInt()!=0x56503858)return true;
                f.seek(20);
                return (f.read()&2)==0;
            }
            f.seek(8);
            while(f.getFilePointer()+8<=f.length()){
                int size=f.readInt(), tag=f.readInt();
                if(tag==0x6163544c || size<0)return false; // acTL
                if(tag==0x49444154)return true; // IDAT
                f.seek(f.getFilePointer()+size+4);
            }
            return false;
        }
    }

    static void dimensions(int w,int h)throws IOException{
        if(w<1||h<1||w>16384||h>16384||(long)w*h>16000000)
            throw new IOException("Use positive dimensions up to 16 megapixels and 16,384 px per side.");
    }

    static Bitmap scaled(Source s,int w,int h)throws IOException{
        dimensions(w,h);
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inMutable=true;
        opts.inSampleSize=1;
        while(s.width/(2*opts.inSampleSize)>=w && s.height/(2*opts.inSampleSize)>=h)
            opts.inSampleSize*=2;
        if((long)s.width*s.height/opts.inSampleSize/opts.inSampleSize>32000000)
            throw new IOException("Choose smaller dimensions for this image.");
        Bitmap b=BitmapFactory.decodeFile(s.file.getPath(),opts);
        if(b==null)throw new IOException("Could not decode the image.");
        if(s.orientation<=1 && w==b.getWidth() && h==b.getHeight())return b;
        try {
            Matrix m=new Matrix();
            switch(s.orientation){
                case 2 -> m.setScale(-1,1);
                case 3 -> m.setRotate(180);
                case 4 -> m.setScale(1,-1);
                case 5 -> {m.setRotate(90);m.postScale(-1,1);}
                case 6 -> m.setRotate(90);
                case 7 -> {m.setRotate(-90);m.postScale(-1,1);}
                case 8 -> m.setRotate(-90);
            }
            RectF box=new RectF(0,0,b.getWidth(),b.getHeight());
            m.mapRect(box);
            m.postTranslate(-box.left,-box.top);
            m.postScale(w/box.width(),h/box.height());
            Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            new Canvas(result).drawBitmap(b,m,new Paint(Paint.FILTER_BITMAP_FLAG));
            return result;
        }finally{b.recycle();}
    }

    private static void encode(Bitmap bitmap,String ext,int quality,OutputStream out)throws IOException{
        Bitmap image=bitmap;
        Bitmap.CompressFormat format=switch(ext){
            case "png" -> Bitmap.CompressFormat.PNG;
            case "webp" -> Bitmap.CompressFormat.WEBP;
            default -> Bitmap.CompressFormat.JPEG;
        };
        if(format==Bitmap.CompressFormat.JPEG && bitmap.hasAlpha()){
            image=Bitmap.createBitmap(bitmap.getWidth(),bitmap.getHeight(),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(image);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(bitmap,0,0,null);
        }
        try{
            if(!image.compress(format,quality,out))throw new IOException("Could not encode image.");
        }finally{if(image!=bitmap)image.recycle();}
    }

    private static void reduceColors(Bitmap b,int q)throws IOException{
        // Android ignores the PNG quality parameter. Reduce RGB precision but retain alpha.
        int mask=q<50?0xfff0f0f0:q<80?0xfff8f8f8:0xfffcfcfc;
        int[] row=new int[b.getWidth()];
        for(int y=0;y<b.getHeight();y++){
            check();
            b.getPixels(row,0,row.length,0,y,row.length,1);
            for(int x=0;x<row.length;x++)row[x]=(row[x]&mask)|((row[x]>>>(q<50?4:q<80?5:6))&~mask);
            b.setPixels(row,0,row.length,0,y,row.length,1);
        }
    }

    static void process(Source s,String tool,String target,int w,int h,int quality,int page,File dest)throws IOException{
        boolean compress=COMPRESS.equals(tool);
        if(s.pdf()){
            try(PdfRenderer pdf=pdf(s.file)){
                if(compress)writePdf(dest,pdf.getPageCount(),(index,writer)->{
                    try(PdfRenderer.Page p=pdf.openPage(index)){
                        Bitmap b=render(p,quality<50?100:quality<80?144:200);
                        try{writer.page(b,p.getWidth(),p.getHeight(),quality);}
                        finally{b.recycle();}
                    }
                });
                else try(PdfRenderer.Page p=pdf.openPage(page);OutputStream out=new FileOutputStream(dest)){
                    Bitmap b=render(p,200);
                    try{encode(b,target,95,out);}finally{b.recycle();}
                }
            }
        }else if(s.image()){
            if(compress){
                double ratio=Math.min(1,(quality<50?1280.:quality<80?2048.:3200.)/Math.max(s.width,s.height));
                w=Math.max(1,(int)Math.round(s.width*ratio));
                h=Math.max(1,(int)Math.round(s.height*ratio));
            }
            Bitmap b=scaled(s,w,h);
            try{
                if(target.equals("pdf"))writePdf(dest,1,(i,writer)->writer.page(b,b.getWidth(),b.getHeight(),95));
                else try(OutputStream out=new FileOutputStream(dest)){
                    if(compress && target.equals("png")){
                        reduceColors(b,quality);
                        encode(b,target,quality,out);
                    }else encode(b,target,quality,out);
                }
            }finally{b.recycle();}
        }else if(s.ext.equals("json"))compactJson(s.file,dest);
        else optimizeDocument(s,dest,quality);
        if(dest.length()==0)throw new IOException("Empty output. Try a different file.");
        if(compress && dest.length()>=s.file.length())
            throw new IOException("This copy would not be smaller. Try a lower quality or keep the original.");
    }

    private static PdfRenderer pdf(File f)throws IOException{
        ParcelFileDescriptor fd=ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
        try{return new PdfRenderer(fd);}
        catch(IOException|RuntimeException ex){fd.close();throw new IOException("Choose a readable, unlocked PDF.",ex);}
    }
    private static Bitmap render(PdfRenderer.Page p,int dpi)throws IOException{
        int w=p.getWidth(), h=p.getHeight();
        if(w<=0||h<=0)throw new IOException("Invalid PDF page.");
        double scale=Math.min(dpi/72., Math.min(6000./Math.max(w,h),Math.sqrt(10000000./w/h)));
        Bitmap b=Bitmap.createBitmap(Math.max(1,(int)Math.round(w*scale)),Math.max(1,(int)Math.round(h*scale)),Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        b.setHasAlpha(false);
        p.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        return b;
    }

    static void check()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    }
    static long copy(InputStream in, OutputStream out,long limit)throws IOException{
        byte[] buffer=new byte[32768];
        long total=0;
        for(int n;(n=in.read(buffer))!=-1;){
            check();
            total+=n;
            if(total>limit)throw new IOException("File exceeds the processing limit.");
            out.write(buffer,0,n);
        }
        return total;
    }

    // Strip only JSON whitespace outside strings. Preserve numeric tokens byte-for-byte.
    private static void compactJson(File input,File dest)throws IOException{
        try(InputStream in=new BufferedInputStream(new FileInputStream(input));
            OutputStream out=new BufferedOutputStream(new FileOutputStream(dest))){
            boolean quoted=false,escaped=false;
            int bytes=0;
            for(int c;(c=in.read())!=-1;){
                if((bytes++ & 32767)==0)check();
                if(c==0)throw new IOException("Choose a UTF-8 JSON file.");
                if(!quoted && (c==' ' || c=='\t' || c=='\n' || c=='\r'))continue;
                out.write(c);
                if(escaped)escaped=false;
                else if(quoted && c=='\\')escaped=true;
                else if(c=='"')quoted=!quoted;
            }
            if(quoted)throw new IOException("Incomplete JSON string.");
        }
    }

    // Preserve the existing document container, paths, relationships and editable text.
    private static void optimizeDocument(Source s,File dest,int q)throws IOException{
        try(ZipFile zip=new ZipFile(s.file);
            ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(dest)))){
            out.setLevel(Deflater.BEST_COMPRESSION);
            long remaining=400L*1024*1024;
            Enumeration<? extends ZipEntry> entries=zip.entries();
            while(entries.hasMoreElements()){
                check();
                ZipEntry e=entries.nextElement();
                String name=e.getName(),key=name.toLowerCase(Locale.ROOT);
                if(key.startsWith("_xmlsignatures/")||key.startsWith("meta-inf/")&&key.contains("signatures"))
                    throw new IOException("Signed documents cannot be changed safely.");
                ZipEntry entry=new ZipEntry(name);
                boolean stored=name.equals("mimetype");
                if(stored){
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(e.getSize());
                    entry.setCrc(e.getCrc());
                }
                out.putNextEntry(entry);
                boolean picture=key.startsWith("word/media/")||key.startsWith("ppt/media/")||
                        key.startsWith("xl/media/")||key.startsWith("pictures/")||
                        s.ext.equals("epub")||s.ext.equals("cbz");
                try(InputStream in=zip.getInputStream(e)){
                    if(picture && key.matches(".*[.](jpg|jpeg|png)") && e.getSize()>8192 && e.getSize()<20000000){
                        File raw=File.createTempFile("media",".tmp",dest.getParentFile());
                        File reduced=File.createTempFile("optimized",".tmp",dest.getParentFile());
                        try{
                            try(OutputStream data=new FileOutputStream(raw)){remaining-=copy(in,data,remaining);}
                            File use=raw;
                            try{
                                Source media=inspect(raw,name,COMPRESS);
                                if(media.image() && media.orientation==1){
                                    process(media,COMPRESS,media.ext,0,0,q,0,reduced);
                                    use=reduced;
                                }
                            }catch(IOException ignored){check();} // Retain original media if it is already optimized.
                            try(InputStream data=new FileInputStream(use)){copy(data,out,LIMIT);}
                        }finally{raw.delete();reduced.delete();}
                    }else remaining-=copy(in,out,remaining);
                }
                out.closeEntry();
            }
        }
    }

    // Stream JPEG-backed PDF pages with an explicit quality setting and bounded bitmap memory.
    private interface PageSource {void write(int i, PdfWriter writer)throws IOException;}
    private static void writePdf(File dest,int pages,PageSource source)throws IOException{
        if(pages<1||pages>1500)throw new IOException("Use a PDF of up to 1,500 pages.");
        try(RandomAccessFile file=new RandomAccessFile(dest,"rw")){
            file.setLength(0);
            PdfWriter writer=new PdfWriter(file,pages);
            for(int i=0;i<pages;i++){
                check();
                source.write(i,writer);
                if(file.length()>LIMIT)throw new IOException("PDF exceeds 160 MB. Try lower quality.");
            }
            writer.finish();
        }
    }
    private static class PdfWriter {
        final RandomAccessFile out;
        final long[] offsets;
        int count;
        PdfWriter(RandomAccessFile out,int pages)throws IOException{
            this.out=out;
            offsets=new long[3+pages*3];
            out.writeBytes("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
            object("<< /Type /Catalog /Pages 2 0 R >>");
            StringBuilder kids=new StringBuilder();
            for(int i=0;i<pages;i++)kids.append(3+i*3).append(" 0 R ");
            object("<< /Type /Pages /Count "+pages+" /Kids ["+kids+"] >>");
        }
        void begin()throws IOException{
            offsets[++count]=out.getFilePointer();
            out.writeBytes(count+" 0 obj\n");
        }
        void object(String body)throws IOException{
            begin();
            out.writeBytes(body+"\nendobj\n");
        }
        void page(Bitmap b,int w,int h,int q)throws IOException{
            int id=count+1;
            object("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+w+" "+h+
                    "] /Resources << /XObject << /I "+(id+2)+" 0 R >> >> /Contents "+(id+1)+" 0 R >>");
            String draw="q "+w+" 0 0 "+h+" 0 0 cm /I Do Q\n";
            object("<< /Length "+draw.length()+" >>\nstream\n"+draw+"endstream");
            ByteArrayOutputStream jpg=new ByteArrayOutputStream();
            encode(b,"jpg",q,jpg);
            begin();
            out.writeBytes("<< /Type /XObject /Subtype /Image /Width "+b.getWidth()+" /Height "+b.getHeight()+
                    " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length "+jpg.size()+" >>\nstream\n");
            out.write(jpg.toByteArray());
            out.writeBytes("\nendstream\nendobj\n");
        }
        void finish()throws IOException{
            long start=out.getFilePointer();
            out.writeBytes("xref\n0 "+offsets.length+"\n0000000000 65535 f \n");
            for(int i=1;i<offsets.length;i++)out.writeBytes(String.format(Locale.ROOT,"%010d 00000 n \n",offsets[i]));
            out.writeBytes("trailer\n<< /Size "+offsets.length+" /Root 1 0 R >>\nstartxref\n"+start+"\n%%EOF\n");
        }
    }
}
