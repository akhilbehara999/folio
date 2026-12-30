package dev.folio.reader;

import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.exifinterface.media.ExifInterface;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.zip.*;

import static dev.folio.reader.FilePreview.Format;
import static dev.folio.reader.FolioIcon.Kind;

/** Isolated reader. No content URIs, history entries, tabs or shared reading state. */
final class VaultPreview implements AutoCloseable {
    private final VaultActivity host;
    private final Executor worker;
    private final String name;
    private final Format format;
    private byte[] data;
    private Bitmap image;
    private PdfRenderer pdf;
    private List<FilePreview.Page> pages;
    private String text;
    private int index,count=1;
    private ReaderWebView web;
    private PdfList list;
    private LinearLayout bar;
    private TextView counter;
    private FrameLayout frame;
    private volatile boolean closed;

    VaultPreview(VaultActivity host,Executor worker,String name,byte[] data){
        this.host=host;
        this.worker=worker;
        this.name=name;
        this.data=data;
        format=FilePreview.format(name,"");
    }

    void prepare()throws Exception{
        try{
            switch(format){
                case IMAGE -> image=decode(data,2400);
                case PDF -> {
                    // Unlink both handles before writing any private bytes. Android closes
                    // the anonymous file even if the process dies while rendering.
                    File tmp=File.createTempFile("vault",".tmp",host.getCacheDir());
                    ParcelFileDescriptor fd=ParcelFileDescriptor.open(tmp,ParcelFileDescriptor.MODE_READ_ONLY);
                    try{
                        try(FileOutputStream out=new FileOutputStream(tmp)){
                            if(!tmp.delete())throw new IOException();
                            out.write(data);
                        }
                        pdf=new PdfRenderer(fd);
                        count=pdf.getPageCount();
                    }catch(Exception e){fd.close();throw e;}
                    finally{tmp.delete();}
                }
                case TEXT -> text=new String(data,StandardCharsets.UTF_8);
                case SLIDES,WORD -> new MemoryParts(data,format);
                case BOOK,SHEET -> {
                    if(FilePreview.delimited(name,"")){
                        pages=Collections.singletonList(FilePreview.delimited(new ByteArrayInputStream(data),name,""));
                    }else{
                        MemoryParts zip=new MemoryParts(data,format);
                        pages=name.toLowerCase(Locale.ROOT).matches(".*[.](zip|cbz|odt|odp|ods)")
                            ?FilePreview.archive(zip,name):FilePreview.officeOrBook(zip,format);
                    }
                    count=pages.size();
                }
                default -> throw new IOException();
            }
            if(count<1)throw new IOException();
            if(format!=Format.WORD&&format!=Format.SLIDES)wipe();
        }catch(Exception|OutOfMemoryError e){close();throw new IOException(e);}
    }

    static Bitmap decode(byte[] bytes,int limit)throws IOException{
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
        opts.inSampleSize=1;
        while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>limit)opts.inSampleSize*=2;
        opts.inJustDecodeBounds=false;
        Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
        if(bitmap==null)throw new IOException();
        try{
            ExifInterface exif=new ExifInterface(new ByteArrayInputStream(bytes));
            Matrix matrix=new Matrix();
            if(exif.isFlipped())matrix.setScale(-1,1);
            matrix.postRotate(exif.getRotationDegrees());
            if(!matrix.isIdentity())return Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),matrix,true);
        }catch(IOException ignored){}
        return bitmap;
    }

    private static final class MemoryParts implements FilePreview.Parts {
        final Map<String,byte[]> parts=new LinkedHashMap<>();
        MemoryParts(byte[] data,Format format)throws IOException{
            boolean office=format==Format.WORD||format==Format.SLIDES;
            int remaining=office?140*1024*1024:24*1024*1024;
            try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(data))){
                byte[] buffer=new byte[16384];
                for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                    if(parts.size()>=4000)throw new IOException();
                    ByteArrayOutputStream out=new ByteArrayOutputStream();
                    int length=0;
                    for(int n;(n=zip.read(buffer))!=-1;){
                        remaining-=n;length+=n;
                        if(remaining<0||length>48*1024*1024)throw new IOException();
                        if(!office)out.write(buffer,0,n);
                    }
                    parts.put(entry.getName(),out.toByteArray());
                }
            }
            if(office&&!parts.containsKey(format==Format.SLIDES?"ppt/presentation.xml":"word/document.xml"))throw new IOException();
        }
        public ZipEntry getEntry(String name){return parts.containsKey(name)?new ZipEntry(name):null;}
        public InputStream getInputStream(ZipEntry entry){return new ByteArrayInputStream(parts.get(entry.getName()));}
        public Enumeration<ZipEntry> entries(){
            List<ZipEntry> list=new ArrayList<>();
            for(String name:parts.keySet())list.add(new ZipEntry(name));
            return Collections.enumeration(list);
        }
    }

    private ImageView action(Kind kind,String label,Runnable click){
        ImageView v=host.symbol(kind,host.ink,20);
        v.setBackground(null);
        v.setContentDescription(label);
        v.setOnClickListener(view->click.run());
        return v;
    }
    void show(Dialog window){
        LinearLayout root=host.column();
        root.setBackgroundColor(host.surface);
        root.setFitsSystemWindows(true);
        LinearLayout header=host.row();
        int touch=host.dp(48);
        header.addView(action(Kind.BACK,"Close preview",window::dismiss),touch,touch);
        TextView title=host.label(name,16,host.ink,true);
        title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(action(Kind.LOCK,"Lock now",host::locked),touch,touch);
        root.addView(header,-1,host.dp(62));
        frame=new FrameLayout(host);
        root.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        bar=host.row();bar.setGravity(Gravity.CENTER);
        bar.setBackground(host.round(host.card,26));
        bar.addView(action(Kind.PREVIOUS,"Previous",()->move(-1)),touch,touch);
        counter=host.label("",14,host.ink,true);counter.setGravity(Gravity.CENTER);
        bar.addView(counter,host.dp(98),touch);
        bar.addView(action(Kind.NEXT,"Next",()->move(1)),touch,touch);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        lp.gravity=Gravity.CENTER_HORIZONTAL;lp.setMargins(0,host.dp(8),0,host.dp(10));
        root.addView(bar,lp);
        window.setContentView(root);
        window.show();
        window.getWindow().setLayout(-1,-1);
        switch(format){
            case IMAGE -> frame.addView(new ZoomPageView(host,new BitmapDrawable(host.getResources(),image),name,i->{},()->{}));
            case PDF -> {
                list=new PdfList(host,this::page,count,0,worker,i->{index=i;update();},()->{});
                frame.addView(list);
            }
            case TEXT -> {
                ScrollView scroll=new ScrollView(host);
                TextView content=host.label(text,16,host.ink,false);
                content.setPadding(host.dp(20),host.dp(14),host.dp(20),host.dp(32));
                content.setLineSpacing(host.dp(6),1);
                scroll.addView(content);frame.addView(scroll);
            }
            case WORD,SLIDES -> {
                Runnable error=()->{if(!closed){window.dismiss();host.toast("Preview unavailable for this document.");}};
                web=OfficeViewer.create(host,null,data,format==Format.SLIDES,0,this::move,()->{},
                    (i,n)->{if(!closed){index=i;count=n;update();}},error,error);
                frame.addView(web);
            }
            default -> {
                web=new ReaderWebView(host,false,this::move,()->{});
                web.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
                web.setWebViewClient(new WebViewClient(){
                    @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
                    @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail d){window.dismiss();return true;}
                });
                frame.addView(web);html();
            }
        }
        update();
    }
    private Bitmap page(int i)throws IOException{
        if(closed)throw new IOException();
        try(PdfRenderer.Page p=pdf.openPage(i)){
            float scale=1600f/Math.max(p.getWidth(),p.getHeight());
            Bitmap b=Bitmap.createBitmap(Math.max(1,Math.round(scale*p.getWidth())),Math.max(1,Math.round(scale*p.getHeight())),Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            p.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return b;
        }
    }
    private void html(){
        String markup="<meta name='viewport' content='width=device-width'><style>body{padding:12px;font:16px/1.55 sans-serif;color:#172140}table{border-collapse:collapse}td,th{border:1px solid #ccd6e1;padding:8px;white-space:nowrap}tr:nth-child(even){background:#edf3fb}</style>"+pages.get(index).html();
        web.loadData(android.util.Base64.encodeToString(markup.getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP),"text/html","base64");
    }
    private void move(int delta){
        int next=index+delta;
        if(closed||next<0||next>=count)return;
        if(list!=null)list.setSelection(next);
        else if(pages!=null){index=next;html();update();}
        else web.evaluateJavascript("window.folioGoToPage("+next+")",null);
    }
    private void update(){
        bar.setVisibility(count>1?View.VISIBLE:View.GONE);
        counter.setText(host.getString(R.string.page_counter,index+1,count));
        bar.getChildAt(0).setAlpha(index>0?1:.3f);
        bar.getChildAt(2).setAlpha(index<count-1?1:.3f);
    }
    private void wipe(){if(data!=null)Arrays.fill(data,(byte)0);data=null;}
    @Override public void close(){
        if(closed)return;
        closed=true;
        if(web!=null){
            frame.removeView(web);
            web.destroy();
        }
        if(pdf!=null)worker.execute(pdf::close);
        wipe();
    }
}
