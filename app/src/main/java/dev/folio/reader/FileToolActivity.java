package dev.folio.reader;

import static dev.folio.reader.FolioIcon.Kind;
import android.content.Intent;
import android.graphics.*;

import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.webkit.MimeTypeMap;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

import static dev.folio.reader.FileTools.*;

public final class FileToolActivity extends StudioActivity {
    private static final int PICK=400, SAVE=401, FOLDER=402;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String tool,name,target,outputName;
    private Uri original;
    private Source source;
    private File input,output;
    private boolean busy;
    private int quality=72;
    private EditText width,height,page;
    private CheckBox locked,all;
    private TextView message;
    private boolean linking;
    private Bitmap thumbnail;
    private int lastWidth,lastHeight;
    private boolean keepRatio=true;
    private int lastPage=1;
    private boolean reviewing;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        tool=getIntent().getStringExtra("tool");
        header();
        if(state==null)pick();
        else {
            original=state.getParcelable("original");
            String path=state.getString("source");
            if(path!=null && new File(path).isFile()){
                input=new File(path);
                name=state.getString("name");
                target=state.getString("target");
                outputName=state.getString("outputName");
                String result=state.getString("result");
                if(result!=null)output=new File(result);
                try{source=inspect(input,name,tool);options();}
                catch(Exception ex){failure(ex);}
            }else choose();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putParcelable("original",original);
        if(source!=null)state.putString("source",source.file().getPath());
        if(output!=null)state.putString("result",output.getPath());
        state.putString("name",name);
        state.putString("target",target);
        state.putString("outputName",outputName);
    }

    private void pick(){
        List<String> types=new ArrayList<>(Arrays.asList("image/jpeg","image/png","image/webp"));
        if(!tool.equals(RESIZE))types.add("application/pdf");
        if(tool.equals(COMPRESS)){
            types.add("application/json");
            for(String ext:OFFICE)types.add(mime(ext));
        }
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,types.toArray(new String[0]));
        startActivityForResult(picker,PICK);
    }

    private static String mime(String ext){
        String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return type==null?"application/octet-stream":type;
    }

    @Override protected void onActivityResult(int code,int status,Intent data){
        super.onActivityResult(code,status,data);
        if(status!=RESULT_OK||data==null||data.getData()==null){
            if(code==PICK && source==null)finish();
            else if(code==FOLDER && source!=null)options();
            return;
        }
        Uri uri=data.getData();
        if(code==PICK){
            clearFiles();
            source=null;
            lastWidth=lastHeight=0;
            lastPage=1;
            reviewing=false;
            thumbnail=null;
            target=null;
            original=uri;
            run("Reading file…",()->{
                name="file";
                try(var c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null && c.moveToFirst() && !c.isNull(0))name=c.getString(0);
                }
                input=File.createTempFile("folio-in", ".tmp",getCacheDir());
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(input)){
                    if(in==null)throw new IOException("Cannot open this file.");
                    copy(in,out,LIMIT);
                }
                source=inspect(input,name,tool);
                if(source.image()){
                    double scale=Math.min(1,480./Math.max(source.width(),source.height()));
                    try{thumbnail=scaled(source,Math.max(1,(int)(source.width()*scale)),Math.max(1,(int)(source.height()*scale)));}
                    catch(IOException ignored){}
                }
            },this::options);
        }else if(source==null){
            header(); choose();
        }else if(code==SAVE){
            if(uri.equals(original)){failure(new IOException("Choose a new destination."));return;}
            run("Saving copy…",()->save(output,uri),()->done(outputName));
        }else if(code==FOLDER){
            run("Exporting pages…",()->exportPages(uri),()->done(source.pages()+" pages"));
        }
    }

    private void save(File file,Uri uri)throws IOException{
        if(file==null||!file.isFile()||file.length()==0)throw new IOException("Prepare the copy again.");
        try(InputStream in=new FileInputStream(file);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
            if(out==null)throw new IOException("Cannot write to this location.");
            copy(in,out,Long.MAX_VALUE);
        }
    }

    private void exportPages(Uri tree)throws IOException{
        Uri folder=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        for(int i=0;i<source.pages();i++){
            check();
            int index=i;
            runOnUiThread(()->message.setText(getString(R.string.export_progress,index+1,source.pages())));
            File temp=File.createTempFile("folio-page",".tmp",getCacheDir());
            try{
                process(source,tool,target,0,0,95,i,temp);
                Uri result=DocumentsContract.createDocument(getContentResolver(),folder,mime(target),base()+"-"+(i+1)+"."+target);
                if(result==null)throw new IOException("Could not create page "+(i+1));
                save(temp,result);
            }finally{temp.delete();}
        }
    }

    private void done(String result){
        header();
        reviewing=false;
        text("Saved",23,ink,true);
        text(result,15,muted,false);
        button("Choose another file",this::pick,true);
        button("Done",this::finish,false);
    }

    private void header(){
        Kind icon=tool.equals(RESIZE)?Kind.RESIZE:tool.equals(CONVERT)?Kind.CONVERT:Kind.COMPRESS;
        int tint=tool.equals(RESIZE)?accent:tool.equals(CONVERT)?(light?0xff7443bc:0xffc7a5ff):(light?0xff007862:0xff67e3be);
        top(tool,icon,tint,this::finish);
    }

    private void choose(){
        text(switch(tool){
            case RESIZE -> "JPG, PNG or WebP";
            case CONVERT -> "JPG, PNG, WebP or PDF";
            default -> "JPG, PNG, WebP, PDF, DOCX, PPTX, XLSX, ODT, ODS, ODP, EPUB, CBZ or JSON";
        },14,muted,false);
        button("Choose a file",this::pick,true);
    }

    private void options(){
        header();
        String info=source.image()?source.width()+" × "+source.height()+" px":source.pdf()?source.pages()+" pages":source.ext().toUpperCase(Locale.ROOT);
        reviewing=false;
        LinearLayout file=row();
        file.setBackground(round(card,22));
        file.setPadding(dp(12),dp(12),dp(12),dp(12));
        ImageView image=symbol(source.pdf()?Kind.PDF:source.image()?Kind.IMAGE:Kind.WORD,accent,28);
        if(thumbnail!=null){
            image.setImageBitmap(thumbnail);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setClipToOutline(true);
        }
        file.addView(image,dp(68),dp(68));
        LinearLayout detail=column();
        detail.setPadding(dp(14),0,0,0);
        TextView filename=label(name,15,ink,true);
        filename.setMaxLines(2);
        filename.setEllipsize(TextUtils.TruncateAt.END);
        detail.addView(filename);
        detail.addView(label(info+"  ·  "+size(input.length()),13,muted,false));
        file.addView(detail,new LinearLayout.LayoutParams(0,-2,1));
        add(file,-2);
        if(target==null)target=source.ext();
        switch(tool){
            case RESIZE -> resizeOptions();
            case COMPRESS -> compressionOptions();
            case CONVERT -> conversionOptions();
        }
        button(tool.equals(COMPRESS)?"Compress file":tool.equals(RESIZE)?"Resize image":"Convert file",this::prepare,true);
        button("Change file",this::pick,false);
    }

    private void resizeOptions(){
        text("Dimensions",17,ink,true);
        LinearLayout fields=row();
        width=dimension(fields,"Width · px",lastWidth==0?source.width():lastWidth);
        TextView times=label("×",20,muted,false);
        times.setGravity(Gravity.CENTER);
        fields.addView(times,dp(32),-2);
        height=dimension(fields,"Height · px",lastHeight==0?source.height():lastHeight);
        add(fields,-2);
        locked=checkBox("Keep aspect ratio",keepRatio);
        link(width,height,(double)source.height()/source.width());
        link(height,width,(double)source.width()/source.height());
        locked.setOnCheckedChangeListener((v,on)->{if(on)width.setText(width.getText().toString());});
        text("Quick scale",14,muted,true);
        choices(new String[]{"25%","50%","75%","100%"},lastWidth==0?3:-1,i->{
            linking=true;
            width.setText(String.valueOf(Math.max(1,Math.round(source.width()*(i+1)/4f))));
            height.setText(String.valueOf(Math.max(1,Math.round(source.height()*(i+1)/4f))));
            linking=false;
        });
        text("Up to 16 megapixels. The copy keeps its image format.",13,muted,false);
    }

    private EditText dimension(LinearLayout fields,String title,int value){
        LinearLayout col=column();
        col.setBackground(round(card,18));
        col.setPadding(dp(13),dp(10),dp(13),dp(6));
        col.addView(label(title,13,muted,true));
        EditText edit=new EditText(this);
        edit.setContentDescription(title);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        edit.setText(String.valueOf(value));
        edit.setSelectAllOnFocus(true);
        edit.setTextSize(22);
        edit.setTextColor(ink);
        edit.setBackground(null);
        col.addView(edit,-1,dp(48));
        fields.addView(col,new LinearLayout.LayoutParams(0,-2,1));
        return edit;
    }

    private void link(EditText a,EditText b,double ratio){
        a.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(linking||!locked.isChecked()||s.length()==0)return;
                linking=true;
                b.setText(String.valueOf(Math.max(1,Math.round(Integer.parseInt(s.toString())*ratio))));
                linking=false;
            }
        });
    }

    private void compressionOptions(){
        if(source.ext().equals("json")){
            text("Remove extra whitespace while preserving string values and numbers.",15,muted,false);
            return;
        }
        TextView label=text(getString(R.string.image_quality,quality),17,ink,true);
        SeekBar slider=new SeekBar(this);
        slider.setMin(15);slider.setMax(95);slider.setProgress(quality);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int q,boolean user){quality=q; label.setText(getString(R.string.image_quality,q));}
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        slider.setThumbTintList(android.content.res.ColorStateList.valueOf(accent));
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        add(slider,48);
        choices(new String[]{"Small","Balanced","Detailed"},-1,i->slider.setProgress(new int[]{35,72,90}[i]));
        text("Lower quality usually makes a smaller file.",14,muted,false);
        note(source.pdf()?"Pages become images. Text search, links, forms and digital signatures will be lost.":
            source.image()?"Large images may be downscaled. PNG colors may change. Image metadata is removed.":
            "Optimizes embedded pictures and document data. Text-only files may already be small.");
    }

    private void conversionOptions(){
        List<String> formats=new ArrayList<>(Arrays.asList("jpg","jpeg","png","pdf"));
        formats.remove(source.ext());
        if(!formats.contains(target))target=formats.get(0);
        text("Output format",15,muted,true);
        choices(formats.stream().map(s->s.toUpperCase(Locale.ROOT)).toArray(String[]::new),
                formats.indexOf(target),i->target=formats.get(i));
        if(source.pdf()){
            page=number("Page number  ·  1–"+source.pages(),lastPage);
            all=checkBox("Export every page to a folder",false);
            all.setOnCheckedChangeListener((v,on)->page.setEnabled(!on));
            text("Each page is exported as a separate image.",14,muted,false);
        }else note("JPG and JPEG are equivalent. Transparent areas appear white in JPEG and PDF. Maximum size is 16 MP.");
    }

    private void prepare(){
        if(tool.equals(CONVERT)&&source.pdf()&&all.isChecked()){
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),FOLDER);
            return;
        }
        int w=source.width(),h=source.height(),index=0;
        try{
            if(tool.equals(RESIZE)){
                w=Integer.parseInt(width.getText().toString());
                h=Integer.parseInt(height.getText().toString());
                dimensions(w,h);
            }
            if(source.pdf()&&tool.equals(CONVERT)){
                index=Integer.parseInt(page.getText().toString())-1;
                if(index<0||index>=source.pages())throw new IOException("Enter a page from 1 to "+source.pages());
            }
        }catch(NumberFormatException ex){toast("Enter a whole number.");return;}
        catch(IOException ex){toast(ex.getMessage());return;}
        if(tool.equals(CONVERT)&&source.image()){
            double scale=Math.min(1,Math.min(16000./Math.max(w,h),Math.sqrt(16000000./w/h)));
            w=Math.max(1,(int)(w*scale));
            h=Math.max(1,(int)(h*scale));
        }
        lastWidth=w;lastHeight=h;lastPage=index+1;
        if(locked!=null)keepRatio=locked.isChecked();
        int x=w,y=h,p=index;
        String suffix=tool.equals(RESIZE)?"-"+x+"x"+y:tool.equals(COMPRESS)?"-compressed":source.pdf()?"-page-"+(p+1):"-converted";
        outputName=base()+suffix+"."+target;
        run("Preparing copy…",()->{
            if(output!=null)output.delete();
            output=File.createTempFile("folio-out",".tmp",getCacheDir());
            process(source,tool,target,x,y,tool.equals(COMPRESS)?quality:95,p,output);
        },this::preview);
    }

    private String base(){
        int dot=name.lastIndexOf('.');
        return (dot>0?name.substring(0,dot):name).replace('/','_');
    }
    @Override public void onBackPressed(){
        if(reviewing&&!busy)options();
        else super.onBackPressed();
    }
    private void preview(){
        header();
        reviewing=true;
        text("Ready to save",19,ink,true);
        if(!target.equals("pdf")&&(source.image()||source.pdf())){
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(output.getPath(),opts);
            int w=opts.outWidth,h=opts.outHeight;
            opts.inSampleSize=1;
            while(Math.max(w,h)/opts.inSampleSize>900)opts.inSampleSize*=2;
            opts.inJustDecodeBounds=false;
            ImageView image=new ImageView(this);
            image.setImageBitmap(BitmapFactory.decodeFile(output.getPath(),opts));
            image.setBackground(round(card,18));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            add(image,185);
            text(w+" × "+h+" px",14,muted,false);
        }
        text(outputName,17,ink,true);
        LinearLayout sizes=row();
        sizes.setBackground(round(card,18));
        sizes.setPadding(dp(16),dp(14),dp(16),dp(14));
        for(boolean original:new boolean[]{true,false}){
            LinearLayout side=column();
            side.addView(label(original?"Original":"New copy",13,muted,false));
            side.addView(label(size(original?input.length():output.length()),18,original?ink:accent,true));
            sizes.addView(side,new LinearLayout.LayoutParams(0,-2,1));
        }
        add(sizes,-2);
        if(tool.equals(COMPRESS)){
            long saved=input.length()-output.length();
            text(size(saved)+" saved  ·  "+String.format(Locale.getDefault(),"%.1f%%",100.*saved/input.length()),15,muted,false);
        }
        button("Save a copy",()->startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(mime(target)).putExtra(Intent.EXTRA_TITLE,outputName),SAVE),true);
        button("Adjust settings",this::options,false);
    }

    private interface Work {void execute()throws Exception;}
    private void run(String title,Work work,Runnable next){
        if(busy)return;
        busy=true;
        header();
        add(new ProgressBar(this),46);
        message=text(title,16,muted,false);
        worker.submit(()->{
            try{
                work.execute();
                runOnUiThread(()->{busy=false;if(!isFinishing()&&!isDestroyed())next.run();});
            }catch(Exception|OutOfMemoryError e){
                runOnUiThread(()->{busy=false;if(!isFinishing()&&!isDestroyed())failure(e);});
            }
        });
    }
    private void failure(Throwable ex){
        header();
        String reason=ex instanceof IOException?ex.getMessage():null;
        text(ex instanceof OutOfMemoryError?"Not enough memory. Try smaller dimensions.":
                reason==null?"Could not process the file. Check access and storage space.":reason,16,ink,false);
        if(source!=null)button("Adjust settings",this::options,false);
        choose();
    }

    private void clearFiles(){
        if(input!=null)input.delete();
        if(output!=null)output.delete();
        input=output=null;
    }
    @Override protected void onDestroy(){
        worker.shutdownNow();
        if(isFinishing())clearFiles();
        super.onDestroy();
    }

    private void choices(String[] labels,int selected,java.util.function.IntConsumer change){
        LinearLayout row=new LinearLayout(this);
        add(row,50);
        for(int i=0;i<labels.length;i++){
            int index=i;
            TextView chip=label(labels[i],14,ink,true);
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);
            if(i>0)params.leftMargin=dp(6);
            row.addView(chip,params);
            chip.setBackground(round(i==selected?0xff3864da:card,18));
            chip.setTextColor(i==selected?Color.WHITE:ink);
            chip.setOnClickListener(v->{
                for(int j=0;j<row.getChildCount();j++){
                    TextView item=(TextView)row.getChildAt(j);
                    item.setBackground(round(index==j?0xff3864da:card,18));
                    item.setTextColor(index==j?Color.WHITE:ink);
                }
                change.accept(index);
            });
        }
    }

    private CheckBox checkBox(String value,boolean checked){
        CheckBox box=new CheckBox(this);
        box.setText(value);box.setTextColor(ink);box.setTextSize(15);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));
        box.setChecked(checked);
        add(box,-2);
        box.setMinHeight(dp(48));
        return box;
    }
    private EditText number(String prompt,int value){
        TextView title=text(prompt,14,muted,true);
        EditText field=new EditText(this);
        field.setId(View.generateViewId());
        title.setLabelFor(field.getId());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        field.setText(String.valueOf(value));
        field.setTextColor(ink);
        field.setSelectAllOnFocus(true);
        field.setBackground(round(card,16));
        field.setPadding(dp(15),0,dp(15),0);
        add(field,52);
        return field;
    }
}
