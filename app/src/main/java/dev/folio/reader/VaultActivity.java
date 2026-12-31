package dev.folio.reader;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import dev.folio.reader.FolioIcon.Kind;
import dev.folio.reader.VaultStore.Entry;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.crypto.BadPaddingException;

public class VaultActivity extends StudioActivity {
    private static final int IMPORT=510,EXPORT=511;
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private VaultStore store;
    private byte[] key;
    private int generation;
    private CancellationSignal signal;
    private SharedPreferences attempts;
    private File dir,selected;
    private boolean picker,pinMode;
    private long left;
    private final Runnable expirePicker=()->{
        if(picker){
            clear();
            body.removeAllViews();
        }
    };
    private String question;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        attempts=getSharedPreferences("private-tries",MODE_PRIVATE);
        dir=new File(getNoBackupFilesDir(),"vault");
        load();
    }
    VaultStore openStore(File dir)throws Exception{return VaultStore.open(dir);}
    private void load(){
        task(()->{ VaultStore result=openStore(dir);pinMode=result.usesPin();return result;},v->{store=v;locked();},()->{
            title("Storage unavailable","The device key could not be opened. Keep the app installed and try again.");
            button("Try again",this::load,true);
        });
    }
    private void clear(){
        ++snapshot;
        if(editor!=null){editor.flush();editor=null;}
        closeOverlay();
        thumbs.evictAll();
        category=0;
        query="";
        generation++;
        if(signal!=null)signal.cancel();
        if(key!=null)Arrays.fill(key,(byte)0);
        key=null;
    }
    @Override protected void onStop(){
        super.onStop();
        left=SystemClock.elapsedRealtime();
        if(!picker){clear();body.removeAllViews();}
        else body.postDelayed(expirePicker,120000);
    }
    @Override protected void onStart(){
        super.onStart();
        body.removeCallbacks(expirePicker);
        if(body.getChildCount()==0){
            if(store==null)load();else locked();
        }
    }
    @Override protected void onDestroy(){body.removeCallbacks(expirePicker);clear();super.onDestroy();}
    private Dialog overlay;
    private NoteEditor editor;
    private boolean selectedIsNote;
    private String query="";
    private int category,order;
    private volatile int snapshot;
    private final android.util.LruCache<String,Bitmap> thumbs=new android.util.LruCache<>(4*1024*1024){
        @Override protected int sizeOf(String k,Bitmap b){return b.getByteCount();}
    };
    private static final String[] SORT={"Newest first","Name","Largest first"};
    private SharedPreferences stars(){return getSharedPreferences("vault-stars",MODE_PRIVATE);}
    private boolean starred(Entry e){return stars().getBoolean(e.file().getName(),false);}
    private void closeOverlay(){
        if(overlay!=null){overlay.dismiss();overlay=null;}
    }
    private ImageView icon(Kind kind,String description,Runnable action){
        ImageView v=symbol(kind,ink,22);
        v.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x306e9dff),null,round(Color.WHITE,24)));
        v.setContentDescription(description);
        if(action!=null)v.setOnClickListener(view->action.run());
        return v;
    }
    private void center(View view,int w,int h){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(w),dp(h));
        lp.gravity=Gravity.CENTER_HORIZONTAL;lp.topMargin=dp(16);
        body.addView(view,lp);
    }
    private void resetBody(){
        body.removeAllViews();
        scroll.scrollTo(0,0);
        body.setTranslationY(dp(6));body.setAlpha(.65f);
        body.animate().alpha(1).translationY(0).setDuration(180).start();
    }
    private void title(String heading,String subtitle){
        resetBody();
        LinearLayout nav=row();
        nav.addView(icon(Kind.BACK,"Back",this::finish),dp(48),dp(48));
        nav.addView(label("Private copies",16,ink,true));
        body.addView(nav);
        ImageView emblem=symbol(Kind.LOCK,Color.WHITE,32);
        android.graphics.drawable.GradientDrawable bg=round(0xff376ae7,23);
        bg.setColors(new int[]{0xff71b7ff,0xff4165ec,0xff4635ac});
        bg.setOrientation(android.graphics.drawable.GradientDrawable.Orientation.TL_BR);
        emblem.setBackground(bg);
        if(heading.equals("Welcome back")&&getResources().getConfiguration().screenHeightDp>=680)
            body.addView(new View(this),-1,dp(46));
        center(emblem,68,68);
        text(heading,25,ink,true).setGravity(Gravity.CENTER);
        TextView sub=text(subtitle,14,muted,false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(dp(12),0,dp(12),dp(8));
    }
    @Override void button(String value,Runnable click,boolean primary){
        if(primary){super.button(value,click,true);return;}
        TextView link=label(value,15,accent,true);
        link.setGravity(Gravity.CENTER);
        link.setOnClickListener(v->click.run());
        add(link,48);
    }
    private void showFiles(List<Entry> files){
        resetBody();
        LinearLayout header=row();
        header.addView(icon(Kind.BACK,"Back",this::finish),dp(48),dp(48));
        TextView status=label("  Encrypted",13,light?0xff10644f:0xff71e5c0,true);
        status.setCompoundDrawablesWithIntrinsicBounds(new FolioIcon(Kind.SHIELD,status.getCurrentTextColor(),dp(15)),null,null,null);
        header.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(icon(Kind.PENCIL,"New private note",()->compose(null,new Note())),dp(48),dp(48));
        header.addView(icon(Kind.LOCK,"Lock now",this::locked),dp(48),dp(48));
        header.addView(icon(Kind.MORE,"Vault settings",this::settings),dp(48),dp(48));
        body.addView(header);
        LinearLayout heading=row();
        LinearLayout details=column();
        TextView title=label("Private copies",26,ink,true);
        title.setSingleLine(true);
        title.setAutoSizeTextTypeUniformWithConfiguration(16,26,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        details.addView(title,-1,dp(40));
        long bytes=0;
        for(Entry entry:files)bytes+=entry.bytes();
        details.addView(label(files.size()+(files.size()==1?" file":" files")+"  ·  "+size(bytes),14,muted,false));
        heading.addView(details,new LinearLayout.LayoutParams(0,-2,1));
        TextView plus=label("Add",15,Color.WHITE,true);
        plus.setContentDescription("Add encrypted copy");
        plus.setCompoundDrawablesWithIntrinsicBounds(new FolioIcon(Kind.PLUS,Color.WHITE,dp(18)),null,null,null);
        plus.setCompoundDrawablePadding(dp(6));
        plus.setPadding(dp(16),0,dp(18),0);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(round(0xff3865dd,26));
        plus.setOnClickListener(v->chooseFiles());
        heading.addView(plus,-2,dp(48));
        add(heading,-2);
        if(files.isEmpty()){
            LinearLayout empty=column();
            empty.setBackground(round(card,24));
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(26),dp(36),dp(26),dp(36));
            empty.addView(symbol(Kind.FOLDER,accent,34),dp(66),dp(66));
            TextView caption=label("No private copies yet",19,ink,true);
            caption.setPadding(0,dp(18),0,dp(8));
            empty.addView(caption);
            TextView hint=label("Tap Add to encrypt files up to 12 MB each. Your originals stay where they are.",14,muted,false);
            hint.setGravity(Gravity.CENTER);
            empty.addView(hint);
            add(empty,-2);
        }else{
            LinearLayout search=row();
            search.setBackground(round(card,18));
            search.setPadding(dp(15),0,dp(5),0);
            ImageView glass=symbol(Kind.SEARCH,muted,20);
            glass.setBackground(null);search.addView(glass,dp(22),dp(22));
            EditText field=new EditText(this);
            field.setText(query);field.setHint("Search private files");
            field.setSelection(query.length());
            field.setTextSize(15);field.setTextColor(ink);field.setHintTextColor(muted);
            field.setBackground(null);field.setSingleLine(true);
            field.setPadding(dp(11),0,dp(4),0);
            field.setSaveEnabled(false);
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            search.addView(field,new LinearLayout.LayoutParams(0,-1,1));
            LinearLayout rows=column();
            Runnable refresh=()->renderRows(rows,files);
            search.addView(icon(Kind.SORT,"Sort files",()->{
                LinearLayout sheet=sheet("Sort by");
                for(int i=0;i<SORT.length;i++){
                    int n=i;
                    option(sheet,Kind.SORT,(n==order?"✓  ":"")+SORT[n],false,()->{order=n;refresh.run();});
                }
            }),dp(48),dp(48));
            add(search,52);
            HorizontalScrollView rail=new HorizontalScrollView(this);
            rail.setHorizontalScrollBarEnabled(false);
            LinearLayout filters=row();rail.addView(filters);
            String[] labels={"All files","Starred","Images","Docs"};
            for(int i=0;i<labels.length;i++){
                int n=i;
                TextView chip=label(labels[i],13,ink,true);
                chip.setPadding(dp(10),0,dp(10),0);
                chip.setGravity(Gravity.CENTER);
                chip.setOnClickListener(v->{category=n;selectFilter(filters);refresh.run();});
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(40));
                lp.rightMargin=i==labels.length-1?0:dp(6);filters.addView(chip,lp);
            }
            selectFilter(filters);
            add(rail,-2);
            add(rows,-2);
            field.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){}
                public void afterTextChanged(Editable e){query=e.toString();refresh.run();}
            });
            refresh.run();
        }
        if(Build.VERSION.SDK_INT>=30)legacy();
    }
    private void selectFilter(LinearLayout filters){
        for(int n=0;n<filters.getChildCount();n++){
            TextView chip=(TextView)filters.getChildAt(n);
            chip.setSelected(n==category);
            chip.setBackground(round(n==category?(light?0xffdce8ff:0xff192b50):card,22));
            chip.setTextColor(n==category?accent:muted);
        }
    }
    private void renderRows(LinearLayout rows,List<Entry> files){
        ++snapshot;
        rows.removeAllViews();
        String term=query.trim().toLowerCase(Locale.ROOT);
        List<Entry> sorted=new ArrayList<>(files);
        if(order==1)sorted.sort(Comparator.comparing(Entry::title,String.CASE_INSENSITIVE_ORDER));
        if(order==2)sorted.sort(Comparator.comparingLong(Entry::bytes).reversed());
        for(Entry entry:sorted){
            FilePreview.Format fmt=FilePreview.format(entry.title(),"");
            boolean image=fmt==FilePreview.Format.IMAGE;
            boolean favorite=starred(entry);
            if((category==1&&!favorite)||(category==2&&!image)||(category==3&&image))continue;
            if(!(entry.title()+" "+fmt.label).toLowerCase(Locale.ROOT).contains(term))continue;
            LinearLayout row=row();
            row.setPadding(dp(12),dp(12),dp(3),dp(12));
            row.setBackground(round(card,18));
            Kind kind=switch(fmt){
                case PDF->Kind.PDF;case IMAGE->Kind.IMAGE;case SLIDES->Kind.SLIDES;case SHEET->Kind.SHEET;
                case WORD->Kind.WORD;case BOOK->Kind.BOOK;default->Kind.TEXT;
            };
            int tint=switch(kind){
                case PDF->light?0xffbf373e:0xffff878e;
                case SHEET->light?0xff12734c:0xff64dcb1;
                case SLIDES->light?0xffb35212:0xffffaf64;
                case IMAGE->light?0xff7041b2:0xffc79aff;
                default->accent;
            };
            boolean isNote=entry.title().endsWith(Note.EXT);
            ImageView badge=symbol(isNote?Kind.PENCIL:kind,tint,24);
            row.addView(badge,dp(48),dp(48));
            if(image)thumbnail(entry,badge);
            LinearLayout info=column();info.setPadding(dp(13),0,dp(3),0);
            TextView filename=label(isNote?entry.title().substring(0,entry.title().length()-Note.EXT.length()):entry.title(),15,ink,true);
            filename.setSingleLine(true);filename.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(filename);
            TextView caption=label((favorite?"★  ":"")+(isNote?"Note  ·  ":"")+size(entry.bytes())+"  ·  "+
                android.text.format.DateFormat.getDateFormat(this).format(new Date(entry.file().lastModified())),12,favorite?accent:muted,false);
            caption.setPadding(0,dp(4),0,0);
            info.addView(caption);
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(icon(Kind.MORE,"Options for "+entry.title(),()->actions(entry)),dp(48),dp(48));
            row.setOnClickListener(v->preview(entry));
            row.setOnLongClickListener(v->{actions(entry);return true;});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=dp(9);
            rows.addView(row,lp);
        }
        if(rows.getChildCount()==0){
            TextView empty=label("No matching files",15,muted,false);
            empty.setGravity(Gravity.CENTER);rows.addView(empty,-1,dp(84));
        }
    }
    private void thumbnail(Entry entry,ImageView badge){
        String id=entry.file().getName();
        badge.setClipToOutline(true);
        Bitmap cached=thumbs.get(id);
        if(cached!=null){badge.setScaleType(ImageView.ScaleType.CENTER_CROP);badge.setImageBitmap(cached);return;}
        int ticket=snapshot;
        byte[] session=key;
        IO.execute(()->{
            if(ticket!=snapshot)return;
            try{
                byte[] bytes=store.export(session,entry.file());
                try{
                    Bitmap bitmap=VaultPreview.decode(bytes,180);
                    runOnUiThread(()->{
                        if(ticket!=snapshot||key!=session)return;
                        thumbs.put(id,bitmap);badge.setScaleType(ImageView.ScaleType.CENTER_CROP);badge.setImageBitmap(bitmap);
                    });
                }finally{Arrays.fill(bytes,(byte)0);}
            }catch(Exception ignored){}
        });
    }

    private void chooseFiles(){
        picker=true;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),IMPORT);
    }
    private Dialog secureDialog(boolean full){
        closeOverlay();
        Dialog d=new Dialog(this,full?android.R.style.Theme_Material_NoActionBar:android.R.style.Theme_Material_Dialog_NoActionBar);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        overlay=d;
        return d;
    }
    private LinearLayout sheet(String heading){
        Dialog d=secureDialog(false);
        LinearLayout content=column();
        content.setPadding(dp(18),dp(10),dp(18),dp(20));
        View handle=new View(this);
        handle.setBackground(round(muted,4));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(36),dp(4));
        lp.gravity=Gravity.CENTER_HORIZONTAL;content.addView(handle,lp);
        TextView title=label(heading,18,ink,true);
        title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(8),dp(20),dp(8),dp(14));content.addView(title);
        ScrollView outer=new ScrollView(this);
        outer.setBackground(round(light?Color.WHITE:0xff181d28,26));
        outer.addView(content);d.setContentView(outer);
        d.getWindow().setGravity(Gravity.BOTTOM);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.getWindow().setWindowAnimations(android.R.style.Animation_InputMethod);
        d.show();
        d.getWindow().setLayout(Math.min(dp(560),getResources().getDisplayMetrics().widthPixels-dp(16)),-2);
        return content;
    }
    private void option(LinearLayout container,Kind kind,String title,boolean danger,Runnable run){
        int color=danger?(light?0xffba233b:0xffff8995):ink;
        TextView v=label(title,15,color,true);
        v.setCompoundDrawablesWithIntrinsicBounds(new FolioIcon(kind,danger?color:accent,dp(21)),null,null,null);
        v.setCompoundDrawablePadding(dp(16));v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(10),0,dp(10),0);container.addView(v,-1,dp(52));
        v.setOnClickListener(view->{closeOverlay();run.run();});
    }
    private void settings(){
        LinearLayout menu=sheet("Vault settings");
        option(menu,Kind.LOCK,"Change PIN",false,()->password(false));
        option(menu,Kind.INFO,"Security and storage",false,()->{
            LinearLayout details=sheet("Security and storage");
            details.addView(label("Each encrypted copy can be up to 12 MB. Your originals stay in place. The vault locks when folio leaves the screen, except during the two-minute file picker session. Keep backups before clearing data or uninstalling.",15,muted,false));
        });
    }
    private void actions(Entry entry){
        LinearLayout menu=sheet(entry.title());
        option(menu,Kind.BOOK,"Open privately",false,()->preview(entry));
        option(menu,Kind.STAR,starred(entry)?"Remove star":"Add star",false,()->{
            stars().edit().putBoolean(entry.file().getName(),!starred(entry)).apply();
            library();
        });
        if(!entry.title().endsWith(Note.EXT))option(menu,Kind.PENCIL,"Rename",false,()->rename(entry));
        option(menu,Kind.EXPORT,"Export a copy",false,()->{
            LinearLayout confirm=sheet("Export unencrypted copy?");
            confirm.addView(label("Anyone with access to the destination can read this file.",14,muted,false));
            option(confirm,Kind.EXPORT,"Choose destination",false,()->{
                selected=entry.file();picker=true;selectedIsNote=entry.title().endsWith(Note.EXT);
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(selectedIsNote?"text/markdown":"application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE,selectedIsNote?entry.title().substring(0,entry.title().length()-Note.EXT.length())+".md":entry.title()),EXPORT);
            });
        });
        option(menu,Kind.INFO,"File details",false,()->{
            LinearLayout details=sheet(entry.title());
            details.addView(label(FilePreview.format(entry.title(),"").label+"  ·  "+size(entry.file().length())+" encrypted\nModified "+java.text.DateFormat.getDateTimeInstance().format(new Date(entry.file().lastModified())),15,muted,false));
        });
        option(menu,Kind.TRASH,"Delete",true,()->{
            LinearLayout confirm=sheet("Delete private copy?");
            confirm.addView(label(entry.title()+" will be permanently removed from this vault. Other copies, if any, will stay unchanged.",15,muted,false));
            option(confirm,Kind.TRASH,"Delete permanently",true,()->{
                task(()->{store.delete(entry.file());return true;},v->{
                    stars().edit().remove(entry.file().getName()).apply();
                    thumbs.remove(entry.file().getName());toast("Private copy deleted");library();
                },()->{toast("Could not delete this copy");library();});
            });
            option(confirm,Kind.BACK,"Cancel",false,()->{});
        });
    }
    private void rename(Entry entry){
        LinearLayout content=sheet("Rename private copy");
        EditText field=new EditText(this);field.setText(entry.title());
        field.setTextColor(ink);field.setSingleLine(true);
        field.setSaveEnabled(false);field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setContentDescription("File name");
        int dot=entry.title().lastIndexOf('.');
        field.setSelection(0,dot>0?dot:entry.title().length());content.addView(field,-1,dp(56));
        TextView save=label("Save name",16,Color.WHITE,true);
        save.setGravity(Gravity.CENTER);save.setBackground(round(0xff3865dd,25));
        save.setOnClickListener(v->{
            String name=field.getText().toString().trim();
            if(name.isEmpty()||name.endsWith(Note.EXT)||name.length()>255||name.contains("/")){field.setError("Enter a valid filename");return;}
            closeOverlay();
            byte[] current=key.clone();
            task(()->{try{store.rename(current,entry.file(),name);return true;}finally{Arrays.fill(current,(byte)0);}},
                result->{query="";category=0;library();},()->{toast("Could not rename this copy");library();});
        });
        content.addView(save,-1,dp(50));
        field.requestFocus();
    }
    private void preview(Entry entry){
        if(entry.title().endsWith(Note.EXT)){
            byte[] current=key.clone();
            task(()->{
                try{return store.export(current,entry.file());}finally{Arrays.fill(current,(byte)0);}
            },bytes->{
                try{compose(entry.file(),Note.decode(bytes));}
                catch(Exception e){toast("Could not open note");library();}
                finally{Arrays.fill(bytes,(byte)0);}
            },this::problem);
            return;
        }
        int ticket=++generation;
        byte[] current=key.clone();
        Dialog d=secureDialog(true);
        FrameLayout loading=new FrameLayout(this);loading.setBackgroundColor(surface);
        loading.addView(new ProgressBar(this),new FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER));
        d.setContentView(loading);d.show();
        IO.execute(()->{
            try{
                VaultPreview preview=new VaultPreview(this,IO,entry.title(),store.export(current,entry.file()));
                preview.prepare();
                runOnUiThread(()->{
                    if(ticket!=generation||!d.isShowing()||isFinishing()){preview.close();return;}
                    d.setOnDismissListener(ignore->preview.close());
                    try{preview.show(d);}catch(RuntimeException e){d.dismiss();toast("Preview unavailable");}
                });
            }catch(Exception error){
                runOnUiThread(()->{
                    if(ticket==generation&&d.isShowing()){
                        closeOverlay();
                        LinearLayout message=sheet("Preview unavailable");
                        message.addView(label("Check the file extension and format. You can still export this copy from the file menu.",15,muted,false));
                    }
                });
            }finally{Arrays.fill(current,(byte)0);}
        });
    }
    private void library(){
        ++snapshot;
        byte[] current=key.clone();
        task(()->{
            try{return store.entries(current);}finally{Arrays.fill(current,(byte)0);}
        },this::showFiles,this::problem);
    }
    private EditText field(String prompt,boolean secure){
        TextView caption=text(prompt,14,ink,true);
        EditText e=new EditText(this);
        e.setId(View.generateViewId());
        caption.setLabelFor(e.getId());
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secure?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        e.setTextColor(ink);e.setHintTextColor(muted);
        e.setBackground(null);
        e.setTextSize(16);
        e.setPadding(dp(16),0,dp(16),0);
        LinearLayout group=row();
        group.setBackground(round(card,17));
        group.addView(e,new LinearLayout.LayoutParams(0,-1,1));
        if(secure){
            ImageView eye=icon(Kind.EYE,"Show "+prompt,null);
            eye.setColorFilter(muted);
            eye.setOnClickListener(v->{
                boolean reveal=e.getTransformationMethod()!=null;
                e.setTransformationMethod(reveal?null:android.text.method.PasswordTransformationMethod.getInstance());
                e.setSelection(e.length());
                eye.setContentDescription((reveal?"Hide ":"Show ")+prompt);
                eye.setColorFilter(reveal?accent:muted);
            });
            group.addView(eye,dp(48),dp(48));
        }
        add(group,54);
        return e;
    }
    private static char[] value(EditText e){
        Editable s=e.getText();
        char[] result=new char[s.length()];
        s.getChars(0,s.length(),result,0);
        return result;
    }
    private EditText pinField(String caption){
        EditText pin=field(caption,true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        pin.setLetterSpacing(.4f);
        pin.setTextSize(21);
        return pin;
    }
    void locked(){
        clear();
        if(!store.configured()){password(true);return;}
        title("Welcome back",pinMode?"Enter your four-digit PIN.":"Enter your previous password to switch to a four-digit PIN.");
        EditText password=pinMode?pinField("PIN"):field("Previous password",true);
        button("Unlock",()->verify(password,false),true);
        button(pinMode?"Forgot PIN?":"Forgot password?",()->task(store::question,q->{
            question=q;
            title("Reset PIN","Answer your recovery question to choose a new PIN.");
            note(question);
            EditText answer=field("Your answer",true);
            button("Verify answer",()->verify(answer,true),true);
            button("Back to unlock",this::locked,false);
        },this::problem),false);
    }
    private void verify(EditText input,boolean reset){
        if(!reset&&pinMode&&input.length()!=4){input.setError("Enter four digits");return;}
        long remaining=attempts.getLong("wait",0)-System.currentTimeMillis();
        if(remaining>0){toast("Try again in "+(remaining/1000+1)+" seconds.");return;}
        char[] secret=reset?normalized(input):value(input);
        input.setText(null);
        task(()->{
            try{
                byte[] result=store.unlock(secret,reset);
                attempts.edit().clear().apply();
                return result;
            }catch(BadPaddingException wrong){
                int count=Math.min(10,attempts.getInt("miss",0)+1);
                long delay=count<5?0:30000L<<(count-5);
                attempts.edit().putInt("miss",count).putLong("wait",System.currentTimeMillis()+delay).apply();
                throw wrong;
            }finally{Arrays.fill(secret,(char)0);}
        },result->{
            key=result;
            if(reset||!pinMode)password(false);else afterUnlock();
        },()->{locked();toast(reset?"Answer not accepted. Try recovery again.":"Unlock failed. Try again.");});
    }

    private void compose(File existing,Note note){
        int ticket=generation;
        File[] dest={existing};
        editor=new NoteEditor(this,secureDialog(true),note,true,doc->{
            byte[] data=doc.encode();
            try{
                String name=doc.base()+Note.EXT;
                dest[0]=dest[0]==null?store.add(key,name,data):store.update(key,dest[0],name,data);
            }finally{Arrays.fill(data,(byte)0);}
        },()->{
            if(ticket==generation&&key!=null&&!isFinishing()){
                editor=null;overlay=null;query="";category=0;library();
            }
        });
    }
    private void afterUnlock(){
        Intent intent=getIntent();
        String id=intent.getStringExtra("noteId");
        boolean move=intent.getBooleanExtra("moveNote",false);
        if(intent.getBooleanExtra("newNote",false)){
            intent.removeExtra("newNote");compose(null,new Note());return;
        }
        if(id==null){library();return;}
        intent.removeExtra("noteId");
        byte[] current=key.clone();
        task(()->{
            try{
                File f=Note.file(this,id);
                byte[] data=Files.readAllBytes(f.toPath());
                try{store.add(current,Note.decode(data).base()+Note.EXT,data);}
                finally{Arrays.fill(data,(byte)0);}
                if(move&&f.delete()){
                    getSharedPreferences("pins.notes",MODE_PRIVATE).edit().remove(id).apply();
                    return "Moved to Private copies";
                }
                return "Private copy saved. Local note kept.";
            }finally{Arrays.fill(current,(byte)0);}
        },msg->{toast(msg);library();},()->{toast("Could not copy note");library();});
    }
    private static char[] normalized(EditText field){
        return field.getText().toString().trim().toLowerCase(Locale.ROOT).toCharArray();
    }
    private void password(boolean setup){
        title(setup?"Create a PIN":"Choose a new PIN",
            setup?"Use four digits. Next, set a recovery question.":"Your encrypted copies will stay in place.");
        EditText first=pinField("PIN"),second=pinField("Confirm PIN");
        button(setup?"Continue":"Save PIN",()->{
            if(!first.getText().toString().matches("[0-9]{4}")){first.setError("Enter exactly four digits");return;}
            if(!TextUtils.equals(first.getText(),second.getText())){second.setError("PINs do not match");return;}
            char[] password=value(first);
            first.setText(null);second.setText(null);
            if(setup){recovery(password);return;}
            byte[] current=key.clone();
            task(()->{
                try{store.changePassword(current,password);return true;}
                finally{Arrays.fill(password,(char)0);Arrays.fill(current,(byte)0);}
            },v->{pinMode=true;toast("PIN changed");locked();},this::problem);
        },true);
        if(!setup)button("Cancel",this::locked,false);
    }
    private void recovery(char[] password){
        title("Recovery question","Choose a question that only you can answer. Anyone who knows the answer can reset your PIN.");
        EditText prompt=field("Your question",false);
        prompt.setHint("What was my childhood nickname?");
        EditText answer=field("Secret answer",true);
        EditText confirmation=field("Confirm answer",true);
        note("Use a private phrase of 8 or more characters. Avoid birthdays and public facts. Capitalization does not matter.");
        button("Set up private copies",()->{
            String q=prompt.getText().toString().trim();
            if(q.length()<4){prompt.setError("Enter a question");return;}
            if(answer.getText().toString().trim().length()<8){answer.setError("Use at least 8 characters");return;}
            if(!answer.getText().toString().trim().equalsIgnoreCase(confirmation.getText().toString().trim())){
                confirmation.setError("Answers do not match");return;
            }
            if(answer.getText().toString().trim().equalsIgnoreCase(new String(password))){
                answer.setError("Use a different secret from your PIN");return;
            }
            char[] secret=normalized(answer);
            answer.setText(null);confirmation.setText(null);
            task(()->{
                try{store.create(password,q,secret);return true;}
                finally{Arrays.fill(secret,(char)0);Arrays.fill(password,(char)0);}
            },v->{pinMode=true;toast("PIN and recovery saved");locked();},this::problem);
        },true);
        button("Back",()->{Arrays.fill(password,(char)0);password(true);},false);
    }
    private void importFile(Uri uri,byte[] current)throws Exception{
        String name="Private copy";
        try(var c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);
        }
        try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream buf=new ByteArrayOutputStream()){
            FileTools.copy(in,buf,VaultStore.LIMIT);
            byte[] bytes=buf.toByteArray();
            try{store.add(current,name.endsWith(Note.EXT)?name+".bin":name,bytes);}finally{Arrays.fill(bytes,(byte)0);}
        }
    }
    @Override protected void onActivityResult(int request,int status,Intent data){
        super.onActivityResult(request,status,data);
        picker=false;
        body.removeCallbacks(expirePicker);
        if(key==null||store==null){if(store!=null)locked();return;}
        if(SystemClock.elapsedRealtime()-left>120000 && left!=0){locked();toast("Session expired. Unlock and choose the file again.");return;}
        if(status!=RESULT_OK||data==null||(data.getData()==null&&data.getClipData()==null)){library();return;}
        Uri uri=data.getData();
        Set<Uri> inputs=new LinkedHashSet<>();
        ClipData clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++)inputs.add(clip.getItemAt(i).getUri());
        else inputs.add(uri);
        byte[] current=key.clone();
        task(()->{
            try{
                if(request==IMPORT){
                    int imported=0;
                    for(Uri file:inputs){
                        try{importFile(file,current);imported++;}catch(Exception ignored){}
                    }
                    return imported;
                }else if(request==EXPORT){
                    byte[] bytes=store.export(current,selected);
                    if(selectedIsNote){
                        byte[] original=bytes;
                        try{bytes=Note.decode(original).markdown().getBytes(java.nio.charset.StandardCharsets.UTF_8);}
                        finally{Arrays.fill(original,(byte)0);}
                    }
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){out.write(bytes);}
                    finally{Arrays.fill(bytes,(byte)0);}
                }
                return 1;
            }finally{Arrays.fill(current,(byte)0);}
        },v->{
            if(request==IMPORT){
                category=0;query="";
                toast(v==inputs.size()?(v==1?"Encrypted copy saved":v+" copies saved"):v+" of "+inputs.size()+" saved. Check file access and the 12 MB limit.");
            }else toast("Copy exported");
            library();
        },()->{
            toast(request==IMPORT?"Check file access and the 12 MB limit.":"Could not export this copy.");library();
        });
    }
    @androidx.annotation.RequiresApi(30)
    private void legacy(){
        File[] old=dir.listFiles(f->f.getName().endsWith(".sealed"));
        if(old==null || old.length==0)return;
        if(Arrays.stream(old).allMatch(f->imports().contains(f.getName())))return;
        text("Earlier copies",17,ink,true);
        note("Android requires the original biometric once per copy to import it. New copies use your PIN.");
        for(File f:old){
            if(imports().contains(f.getName()))continue;
            button("Import  ·  "+size(f.length())+"  ·  "+android.text.format.DateFormat.getDateFormat(this).format(new Date(f.lastModified())),()->{
                signal=new CancellationSignal();
                int ticket=generation;
                Vault.authorize(this,f,signal,cipher->{
                    if(ticket!=generation||key==null)return;
                    if(cipher==null){toast("Original biometric key unavailable.");return;}
                    byte[] current=key.clone();
                    task(()->{
                        try{
                            byte[] sealed=Files.readAllBytes(f.toPath());
                            byte[] data=cipher.doFinal(sealed,12,sealed.length-12);
                            try{store.add(current,"Imported "+f.lastModified(),data);}finally{Arrays.fill(data,(byte)0);}
                            imports().edit().putBoolean(f.getName(),true).apply();
                            return true;
                        }finally{Arrays.fill(current,(byte)0);}
                    },v->{toast("Imported. Add the original extension when exporting.");library();},this::problem);
                });
            },false);
        }
    }
    private SharedPreferences imports(){return getSharedPreferences("imported",MODE_PRIVATE);}
    private void problem(){
        clear();
        title("Could not open private copies","Check device storage and try again. Your existing files have not been removed.");
        button("Try again",this::load,true);
    }
    private <T> void task(Callable<T> job,Consumer<T> done,Runnable error){
        int ticket=++generation;
        top("Private copies",FolioIcon.Kind.LOCK,accent,this::finish);
        add(new ProgressBar(this),48);
        IO.execute(()->{
            try{
                T result=job.call();
                runOnUiThread(()->{
                    if(ticket==generation&&!isFinishing())done.accept(result);
                    else if(result instanceof byte[] secret)Arrays.fill(secret,(byte)0);
                });
            }catch(Exception e){runOnUiThread(()->{if(ticket==generation&&!isFinishing())error.run();});}
        });
    }
}
