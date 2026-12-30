package dev.folio.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.function.IntFunction;

final class PdfPrint extends PrintDocumentAdapter {
    private final String title;
    private final File source;
    private final int count;
    private final Executor executor;
    private final IntFunction<String> strokes;

    PdfPrint(String title, File source, int count, Executor executor, IntFunction<String> strokes) {
        this.title=title;
        this.source=source;
        this.count=count;
        this.executor=executor;
        this.strokes=strokes;
    }

    @Override public void onLayout(PrintAttributes previous, PrintAttributes current,
            CancellationSignal cancel, LayoutResultCallback result, Bundle extras) {
        if(cancel.isCanceled()) { result.onLayoutCancelled(); return; }
        result.onLayoutFinished(new PrintDocumentInfo.Builder(title)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(),true);
    }

    private static void overlay(Canvas canvas, String marks) throws Exception {
        JSONArray list=new JSONArray(marks);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for(int i=0;i<list.length();i++){
            JSONObject stroke=list.getJSONObject(i);
            boolean highlight="highlight".equals(stroke.getString("mode"));
            paint.setStrokeWidth(highlight?20:3);
            paint.setColor(highlight?0x73ffdc00:0xff2058e8);
            JSONArray points=stroke.getJSONArray("points");
            Path path=new Path();
            for(int j=0;j<points.length();j++){
                String[] pair=points.getString(j).split(",");
                float x=Float.parseFloat(pair[0]), y=Float.parseFloat(pair[1]);
                if(j==0)path.moveTo(x,y);else path.lineTo(x,y);
            }
            canvas.drawPath(path,paint);
        }
    }

    @Override public void onWrite(PageRange[] ranges, ParcelFileDescriptor target,
            CancellationSignal cancel, WriteResultCallback result) {
        executor.execute(()->{
            ArrayList<PageRange> written=new ArrayList<>();
            PdfDocument out=new PdfDocument(); try(
                var stream=new ParcelFileDescriptor.AutoCloseOutputStream(target)){
                for(int i=0;i<count;i++){
                    if(cancel.isCanceled()){result.onWriteCancelled();return;}
                    boolean selected=false;
                    for(PageRange r:ranges)if(r.getStart()<=i&&i<=r.getEnd())selected=true;
                    if(!selected)continue;
                    Bitmap bitmap=MainActivity.pageBitmap(source,i,1600);
                    int w=Math.max(1,bitmap.getWidth()/2),h=Math.max(1,bitmap.getHeight()/2);
                    PdfDocument.Page page=out.startPage(new PdfDocument.PageInfo.Builder(w,h,i+1).create());
                    try{
                        Canvas canvas=page.getCanvas();
                        canvas.drawBitmap(bitmap,null,new android.graphics.Rect(0,0,w,h),null);
                        canvas.scale(w/1000f,h/1000f);
                        overlay(canvas,strokes.apply(i));
                    }finally{out.finishPage(page);bitmap.recycle();}
                    written.add(new PageRange(i,i));
                }
                if(cancel.isCanceled()){result.onWriteCancelled();return;}
                out.writeTo(stream);
            }catch(Exception e){result.onWriteFailed("Could not print this PDF.");return;}
            finally{out.close();}
            result.onWriteFinished(written.toArray(new PageRange[0]));
        });
    }
}
