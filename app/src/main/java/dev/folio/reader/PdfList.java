package dev.folio.reader;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.File;
import java.util.concurrent.Executor;
import java.util.function.IntConsumer;

/** Independent vertical reader for devices where the interactive renderer fails. */
@SuppressLint("ViewConstructor")
final class PdfList extends ListView {
    private final int count;
    interface PageSource { Bitmap load(int index)throws Exception; }
    private final PageSource source;
    private final Executor worker;
    private boolean fit;
    private boolean ready;
    private final android.util.LruCache<Integer,Bitmap> cache=new android.util.LruCache<>(16*1024*1024){
        @Override protected int sizeOf(Integer key,Bitmap value){return value.getByteCount();}
    };
    private final BaseAdapter pages=new BaseAdapter(){
        @Override public int getCount(){return count;}
        @Override public Integer getItem(int index){return index;}
        @Override public long getItemId(int index){return index;}
        @Override public View getView(int index,View recycled,ViewGroup parent){
            ImageView image=recycled instanceof ImageView existing?existing:new ImageView(getContext());
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackgroundColor(Color.WHITE);
            image.setContentDescription(getResources().getString(R.string.pdf_page,index+1));
            if(Integer.valueOf(index).equals(image.getTag()) && image.getDrawable()==null)return image;
            image.setTag(index);
            Bitmap bitmap=cache.get(index);
            bind(image,bitmap);
            if(bitmap==null)try{worker.execute(()->{
                try{
                    Bitmap loaded=source.load(index);
                    post(()->{
                        if(!isAttachedToWindow())return;
                        cache.put(index,loaded);
                        if(Integer.valueOf(index).equals(image.getTag()))bind(image,loaded);
                    });
                }catch(Exception|OutOfMemoryError error){
                    cache.evictAll();
                    post(()->{if(isAttachedToWindow()&&Integer.valueOf(index).equals(image.getTag()))
                        image.setImageResource(android.R.drawable.ic_dialog_alert);});
                }
            });}catch(java.util.concurrent.RejectedExecutionException closed){
                // A final layout may arrive after the owning reader has closed.
                image.setTag(null);
            }
            return image;
        }
    };
    private void bind(ImageView image,Bitmap bitmap){
        int w=Math.max(1,getWidth());
        int h=bitmap==null?w*4/3:Math.round(w*(float)bitmap.getHeight()/bitmap.getWidth());
        if(fit)h=Math.min(h,getHeight());
        image.setImageBitmap(bitmap);
        if(image.getLayoutParams()==null||image.getLayoutParams().height!=h)
            image.setLayoutParams(new AbsListView.LayoutParams(-1,Math.max(1,h)));
    }
    PdfList(Context context,File file,int total,int start,Executor executor,IntConsumer changed,Runnable tap){
        this(context,index->MainActivity.pageBitmap(file,index,1460),total,start,executor,changed,tap);
    }
    PdfList(Context context,PageSource file,int total,int start,Executor executor,IntConsumer changed,Runnable tap){
        super(context);
        count=total;source=file;worker=executor;
        setDividerHeight(10);
        setAdapter(pages);
        setSelection(start);
        setOnItemClickListener((p,v,i,id)->tap.run());
        setOnScrollListener(new OnScrollListener(){
            public void onScrollStateChanged(AbsListView list,int state){}
            public void onScroll(AbsListView list,int first,int visible,int total){
                if(ready&&visible>0)changed.accept(first);
            }
        });
        post(()->ready=true);
    }
    void setFit(boolean whole){fit=whole;pages.notifyDataSetChanged();}
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(oldW>0&&w>0)post(pages::notifyDataSetChanged);
    }
}
