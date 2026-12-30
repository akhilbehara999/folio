package dev.folio.reader;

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
    private boolean picker;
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
        task(()->openStore(dir),v->{store=v;locked();},()->{
            title("Storage unavailable","The device key could not be opened. Keep the app installed and try again.");
            button("Try again",this::load,true);
        });
    }
    private void clear(){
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
    private void title(String heading,String subtitle){
        top("Private copies",FolioIcon.Kind.LOCK,accent,this::finish);
        text(heading,22,ink,true);
        text(subtitle,14,muted,false);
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
        e.setBackground(round(card,16));
        e.setTextSize(16);
        e.setPadding(dp(16),0,dp(16),0);
        add(e,52);
        return e;
    }
    private static char[] value(EditText e){
        Editable s=e.getText();
        char[] result=new char[s.length()];
        s.getChars(0,s.length(),result,0);
        return result;
    }
    private void locked(){
        clear();
        if(!store.configured()){password(true);return;}
        title("Welcome back","Enter your password to view encrypted copies on this device.");
        EditText password=field("Password",true);
        button("Unlock",()->verify(password,false),true);
        button("Forgot password?",()->task(store::question,q->{
            question=q;
            title("Reset password","Answer your recovery question to choose a new password.");
            note(question);
            EditText answer=field("Your answer",true);
            button("Verify answer",()->verify(answer,true),true);
            button("Back to unlock",this::locked,false);
        },this::problem),false);
    }
    private void verify(EditText input,boolean reset){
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
            if(reset)password(false);else library();
        },()->{locked();toast(reset?"Answer not accepted. Try recovery again.":"Password not accepted. Try again.");});
    }

    private static char[] normalized(EditText field){
        return field.getText().toString().trim().toLowerCase(Locale.ROOT).toCharArray();
    }
    private void password(boolean setup){
        title(setup?"Create a password":"Choose a new password",
            setup?"Use at least 8 characters. Next, add a recovery question.":"Your copies will stay encrypted and accessible with your new password.");
        EditText first=field("Password",true),second=field("Confirm password",true);
        button(setup?"Continue":"Save password",()->{
            if(first.length()<8){first.setError("Use at least 8 characters");return;}
            if(!TextUtils.equals(first.getText(),second.getText())){second.setError("Passwords do not match");return;}
            char[] password=value(first);
            first.setText(null);second.setText(null);
            if(setup){recovery(password);return;}
            byte[] current=key.clone();
            task(()->{
                try{store.changePassword(current,password);return true;}
                finally{Arrays.fill(password,(char)0);Arrays.fill(current,(byte)0);}
            },v->{toast("Password changed");locked();},this::problem);
        },true);
        if(!setup)button("Cancel",this::locked,false);
    }
    private void recovery(char[] password){
        title("Recovery question","Choose a question that only you can answer. Anyone who knows the answer can reset your password.");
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
                answer.setError("Use a different secret from your password");return;
            }
            char[] secret=normalized(answer);
            answer.setText(null);confirmation.setText(null);
            task(()->{
                try{store.create(password,q,secret);return true;}
                finally{Arrays.fill(secret,(char)0);Arrays.fill(password,(char)0);}
            },v->{toast("Password and recovery saved");locked();},this::problem);
        },true);
        button("Back",()->{Arrays.fill(password,(char)0);password(true);},false);
    }
    private void library(){
        byte[] current=key.clone();
        task(()->{
            try{return store.entries(current);}finally{Arrays.fill(current,(byte)0);}
        },entries->{
            title("Your vault","Encrypted on this device  ·  12 MB per file");
            button("Add encrypted copy",()->{
                picker=true;
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT);
            },true);
            if(entries.isEmpty())note("Add a copy to get started. The original stays in its current location.");
            for(VaultStore.Entry e:entries){
                TextView item=text(e.title()+"\n"+size(e.file().length())+"  ·  Export",15,ink,true);
                item.setPadding(dp(16),dp(16),dp(16),dp(16));
                item.setBackground(round(card,18));
                item.setOnClickListener(v->{
                    title("Export unencrypted copy?",e.title());
                    note("Anyone with access to the destination can read this file.");
                    button("Choose destination",()->{
                        selected=e.file();
                        picker=true;
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,e.title()),EXPORT);
                    },true);
                    button("Cancel",this::library,false);
                });
            }
            if(Build.VERSION.SDK_INT>=30)legacy();
            button("Change password",()->password(false),false);
            button("Lock now",this::locked,false);
            note("Uninstalling folio or clearing app data removes private copies. Keep a separate backup.");
        },this::problem);
    }
    @Override protected void onActivityResult(int request,int status,Intent data){
        super.onActivityResult(request,status,data);
        picker=false;
        body.removeCallbacks(expirePicker);
        if(key==null||store==null){if(store!=null)locked();return;}
        if(SystemClock.elapsedRealtime()-left>120000 && left!=0){locked();toast("Session expired. Unlock and choose the file again.");return;}
        if(status!=RESULT_OK||data==null||data.getData()==null){library();return;}
        Uri uri=data.getData();
        byte[] current=key.clone();
        task(()->{
            try{
                if(request==IMPORT){
                    String name="Private copy";
                    try(var c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                        if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);
                    }
                    try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream buf=new ByteArrayOutputStream()){
                        FileTools.copy(in,buf,VaultStore.LIMIT);
                        byte[] bytes=buf.toByteArray();
                        try{store.add(current,name,bytes);}finally{Arrays.fill(bytes,(byte)0);}
                    }
                }else if(request==EXPORT){
                    byte[] bytes=store.export(current,selected);
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){out.write(bytes);}
                    finally{Arrays.fill(bytes,(byte)0);}
                }
                return true;
            }finally{Arrays.fill(current,(byte)0);}
        },v->{toast(request==IMPORT?"Encrypted copy saved":"Copy exported");library();},()->{
            toast(request==IMPORT?"Check file access and the 12 MB limit.":"Could not export this copy.");library();
        });
    }
    @androidx.annotation.RequiresApi(30)
    private void legacy(){
        File[] old=dir.listFiles(f->f.getName().endsWith(".sealed"));
        if(old==null || old.length==0)return;
        if(Arrays.stream(old).allMatch(f->imports().contains(f.getName())))return;
        text("Earlier copies",17,ink,true);
        note("Android requires the original biometric once per copy to import it. New copies use only your password.");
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
