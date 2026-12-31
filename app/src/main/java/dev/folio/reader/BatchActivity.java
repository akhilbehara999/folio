package dev.folio.reader;

import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.folio.reader.FileTools.*;

public final class BatchActivity extends StudioActivity {
    private static final String[] MODES={RESIZE,COMPRESS,CONVERT};
    private static final String[] EXT={"jpg","png","pdf"};
    private static final int PICK=430,TREE=431;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final LinkedHashMap<Uri,String> files=new LinkedHashMap<>();
    private int mode,percent=50,quality=72,format;
    private volatile boolean stop;
    private boolean running;
    private ProgressBar progress;
    private TextView status;
    private LinearLayout queue;
    private TextView total;

    static ArrayList<Uri> uris(Intent data){
        LinkedHashSet<Uri> set=new LinkedHashSet<>();
        ClipData clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++)set.add(clip.getItemAt(i).getUri());
        if(data.getData()!=null)set.add(data.getData());
        set.remove(null);
        return new ArrayList<>(set);
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        mode=Math.max(0,Arrays.asList(MODES).indexOf(getIntent().getStringExtra("tool")));
        ArrayList<Uri> inputs=getIntent().getParcelableArrayListExtra("files");
        if(state!=null){
            mode=state.getInt("mode");percent=state.getInt("percent");quality=state.getInt("quality");
            format=state.getInt("format");inputs=state.getParcelableArrayList("files");
        }
        if(inputs!=null&&!inputs.isEmpty())load(inputs);else setup();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        b.putInt("mode",mode);b.putInt("percent",percent);b.putInt("quality",quality);b.putInt("format",format);
        b.putParcelableArrayList("files",new ArrayList<>(files.keySet()));
    }
    private void load(List<Uri> inputs){
        top("Batch processing",FolioIcon.Kind.TOOLS,accent,this::finish);
        add(new ProgressBar(this),48);
        worker.execute(()->{
            Map<Uri,String> names=new LinkedHashMap<>();
            for(Uri uri:inputs){
                if(Thread.currentThread().isInterrupted())return;
                String name="File "+(names.size()+1);
                try(var c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);
                }catch(RuntimeException ignored){}
                names.put(uri,name);
            }
            runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()){files.putAll(names);setup();}});
        });
    }

    private void setup(){
        top("Batch processing",FolioIcon.Kind.TOOLS,accent,this::finish);
        choices(new String[]{"Resize","Compress","Convert"},mode,i->{if(mode!=i){mode=i;setup();}});
        if(mode==0){
            TextView value=text("Scale  ·  "+percent+"%",16,ink,true);
            slider(1,200,percent,n->{percent=n;showValue(value,"Scale",n);});
            text("Each image keeps its proportions.",14,muted,false);
        }else if(mode==1){
            TextView value=text("Quality  ·  "+quality+"%",16,ink,true);
            slider(15,95,quality,n->{quality=n;showValue(value,"Quality",n);});
            note("Only smaller copies are saved. PDF compression flattens pages and removes searchable text, forms and links.");
        }else{
            text("Output format",15,muted,true);
            choices(new String[]{"JPG","PNG","PDF"},format,i->{format=i;setup();});
            text(format==2?"Each image becomes a separate PDF.":"Every PDF page becomes a separate image.",14,muted,false);
        }
        total=text("",16,ink,true);
        button(files.isEmpty()?"Select files":"Add files",()->startActivityForResult(FileToolActivity.picker(MODES[mode]),PICK),files.isEmpty());
        if(!files.isEmpty()){
            button("Choose folder and start",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),TREE),true);
            queue=column();add(queue,-2);
        }
        String count=files.size()+" selected";
        total.setText(count);
        for(var entry:files.entrySet()){
            LinearLayout item=row();
            TextView title=label(entry.getValue(),14,ink,false);
            title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            item.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            TextView remove=label("×",21,muted,true);
            remove.setGravity(Gravity.CENTER);remove.setContentDescription("Remove "+entry.getValue());
            remove.setOnClickListener(v->{files.remove(entry.getKey());setup();});
            item.addView(remove,dp(48),dp(48));queue.addView(item);
        }
        if(!files.isEmpty())button("Clear selection",()->{files.clear();setup();},false);
    }
    private void showValue(TextView v,String caption,int n){
        String value=caption+"  ·  "+n+"%";
        v.setText(value);
    }
    private void slider(int min,int max,int start,java.util.function.IntConsumer change){
        SeekBar bar=new SeekBar(this);
        bar.setMin(min);bar.setMax(max);bar.setProgress(start);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int value,boolean fromUser){change.accept(value);}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        add(bar,48);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(result!=RESULT_OK||data==null||running)return;
        if(code==PICK)load(uris(data));
        if(code==TREE&&data.getData()!=null&&!files.isEmpty())start(data.getData());
    }
    private void cancel(){stop=true;toast("Stopping after the current output");}
    @Override public void onBackPressed(){if(running)cancel();else super.onBackPressed();}
    @Override protected void onDestroy(){stop=true;worker.shutdownNow();super.onDestroy();}

    private void start(Uri tree){
        stop=false;running=true;
        top("Batch processing",FolioIcon.Kind.TOOLS,accent,this::cancel);
        status=text("Preparing files…",16,ink,true);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(files.size());add(progress,16);
        button("Stop processing",this::cancel,false);
        worker.execute(()->{
            ArrayList<String> report=new ArrayList<>();
            int index=0,written=0;
            for(var item:files.entrySet()){
                if(stop)break;
                String name=item.getValue();
                int position=++index;
                runOnUiThread(()->{
                    String line=position+" / "+files.size()+"  ·  "+name;
                    status.setText(line);progress.setProgress(position-1);
                });
                int before=written;
                String problem=null;
                try{
                    File source=File.createTempFile("batch-in",".tmp",getCacheDir());
                    try{
                        try(InputStream in=getContentResolver().openInputStream(item.getKey());OutputStream out=new FileOutputStream(source)){
                            if(in==null)throw new IOException("Could not open file");
                            copy(in,out,LIMIT);
                        }
                        Source s=inspect(source,name,MODES[mode]);
                        String ext=mode==2?EXT[format]:s.ext();
                        if(mode==2&&(ext.equals(s.ext())||ext.equals("jpg")&&s.ext().equals("jpeg")))
                            throw new IOException("Already in this format");
                        int pages=mode==2&&s.pdf()?s.pages():1;
                        for(int page=0;page<pages&&!stop;page++){
                            String suffix=mode==0?"-resized":mode==1?"-compressed":s.pdf()?"-page-"+(page+1):"-converted";
                            String base=name.substring(0,name.lastIndexOf('.')>0?name.lastIndexOf('.'):name.length()).replace('/','_');
                            File output=File.createTempFile("batch-out",".tmp",getCacheDir());
                            try{
                                convert(s,MODES[mode],ext,percent,quality,page,output);
                                save(tree,output,base+suffix+"."+ext,ext);
                                written++;
                            }finally{output.delete();}
                        }
                    }finally{source.delete();}
                }catch(Exception|OutOfMemoryError error){
                    problem=error instanceof IOException && error.getMessage()!=null?error.getMessage():"Could not process file";
                }
                report.add(name+"\n"+(written-before)+" saved"+(problem==null?"":"  ·  "+problem));
            }
            int count=written;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                running=false;
                top(stop?"Batch stopped":"Batch complete",FolioIcon.Kind.TOOLS,accent,this::finish);
                text(count+" outputs saved",21,ink,true);
                text(report.size()+" of "+files.size()+" inputs processed",14,muted,false);
                button("Done",this::finish,true);
                button("Adjust settings",this::setup,false);
                for(String line:report)note(line);
            });
        });
    }

    static void convert(Source s,String mode,String target,int percent,int quality,int page,File output)throws IOException{
        double scale=mode.equals(RESIZE)?percent/100d:1;
        if(mode.equals(CONVERT)&&s.image())scale=Math.min(1,Math.min(16000d/Math.max(s.width(),s.height()),Math.sqrt(16000000d/s.width()/s.height())));
        int w=Math.max(1,(int)Math.round(s.width()*scale)),h=Math.max(1,(int)Math.round(s.height()*scale));
        if(mode.equals(CONVERT)){w=Math.max(1,(int)(s.width()*scale));h=Math.max(1,(int)(s.height()*scale));}
        process(s,mode,target,w,h,mode.equals(COMPRESS)?quality:95,page,output);
    }

    private void save(Uri tree,File output,String name,String ext)throws IOException{
        Uri dir=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        Uri dest=DocumentsContract.createDocument(getContentResolver(),dir,FileToolActivity.mime(ext),name);
        if(dest==null||files.containsKey(dest))throw new IOException("Cannot create a new file here");
        try(InputStream in=new FileInputStream(output);OutputStream out=getContentResolver().openOutputStream(dest,"wt")){
            if(out==null)throw new IOException("Destination not writable");
            copy(in,out,Long.MAX_VALUE);
        }catch(IOException|RuntimeException ex){
            try{DocumentsContract.deleteDocument(getContentResolver(),dest);}catch(Exception ignored){}
            throw ex;
        }
    }
}
