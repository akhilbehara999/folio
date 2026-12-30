package dev.folio.reader;

import androidx.annotation.RequiresApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.widget.Toast;

import java.io.*;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.Executor;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local encrypted copies. Each operation requires a fresh strong biometric. */
@RequiresApi(30)
final class Vault {
    private static final String ALIAS="folio.copies.1";
    private static final int LIMIT=12*1024*1024;
    private final Activity host;
    private final Executor worker;
    private final File dir;
    private File pending;
    private CancellationSignal signal;

    Vault(Activity host,Executor worker){
        this.host=host; this.worker=worker;
        dir=new File(host.getNoBackupFilesDir(),"vault");
    }
    private void tell(String message){
        host.runOnUiThread(()->Toast.makeText(host,message,Toast.LENGTH_LONG).show());
    }
    void close(){if(signal!=null)signal.cancel();}
    void show(){
        if(host.getSystemService(BiometricManager.class).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)!=BiometricManager.BIOMETRIC_SUCCESS){
            tell("Set up a strong biometric in Android settings first.");return;
        }
        File[] files=dir.listFiles(f->f.getName().endsWith(".sealed"));
        if(files==null)files=new File[0];
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        String[] choices=new String[files.length+1];
        choices[0]="Add encrypted copy";
        for(int i=0;i<files.length;i++)choices[i+1]="Restore • "+java.text.DateFormat.getDateTimeInstance().format(files[i].lastModified())+" • "+android.text.format.Formatter.formatShortFileSize(host,files[i].length());
        File[] entries=files;
        new AlertDialog.Builder(host).setTitle("Private copies").setItems(choices,(dialog,i)->{
            if(i==0)new AlertDialog.Builder(host).setTitle("Keep your original")
                .setMessage("Up to 12 MB. Only a copy is encrypted. Uninstalling Folio or changing biometric enrollment can make copies permanently inaccessible. Remember your file extension for restoring.")
                .setPositiveButton("Select file",(d,w)->host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),310))
                .setNegativeButton("Cancel",null).show();
            else{
                pending=entries[i-1];
                new AlertDialog.Builder(host).setTitle("Export unencrypted copy?")
                    .setMessage("Include the original file extension in the new filename.")
                    .setPositiveButton("Choose destination",(d,w)->host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"Restored"),311))
                    .setNegativeButton("Cancel",null).show();
            }
        }).setNegativeButton("Close",null).show();
    }
    private SecretKey key(boolean create)throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        if(!create)throw new IOException();
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG).build());
        return gen.generateKey();
    }
    void authorize(int request,Uri uri){
        File input=request==310?null:pending;
        if(request==311&&input==null){tell("Choose the copy again.");return;}
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            if(input==null)cipher.init(Cipher.ENCRYPT_MODE,key(true));
            else try(DataInputStream in=new DataInputStream(new FileInputStream(input))){
                byte[] iv=new byte[12];in.readFully(iv);
                cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,iv));
            }
            close();signal=new CancellationSignal();
            new BiometricPrompt.Builder(host).setTitle(input==null?"Encrypt private copy":"Restore private copy")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Cancel",host.getMainExecutor(),(d,i)->{}).build()
                .authenticate(new BiometricPrompt.CryptoObject(cipher),signal,host.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback(){
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                            worker.execute(()->transfer(result.getCryptoObject().getCipher(),input,uri));
                        }
                        @Override public void onAuthenticationError(int code,CharSequence message){tell(message.toString());}
                    });
        }catch(Exception e){tell("Vault key unavailable. Check biometric enrollment.");}
    }
    private void transfer(Cipher cipher,File input,Uri uri){
        File temp=null;
        try(InputStream in=input==null?host.getContentResolver().openInputStream(uri):new FileInputStream(input)){
            if(input!=null)new DataInputStream(in).readFully(new byte[12]);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            byte[] buffer=new byte[32768];
            for(int n;(n=in.read(buffer))!=-1;){
                if(data.size()+n>LIMIT+(input==null?0:16)){tell("File exceeds 12 MB.");return;}
                data.write(buffer,0,n);
            }
            byte[] result=cipher.doFinal(data.toByteArray());
            if(input==null){
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
                temp=File.createTempFile("incoming",".part",dir);
                try(FileOutputStream out=new FileOutputStream(temp)){out.write(cipher.getIV());out.write(result);}
                if(!temp.renameTo(new File(dir,UUID.randomUUID()+".sealed")))throw new IOException();
            }else try(OutputStream out=host.getContentResolver().openOutputStream(uri,"wt")){out.write(result);}
            tell(input==null?"Encrypted copy saved":"Copy restored");
        }catch(Exception e){tell("Could not complete the vault operation.");}
        finally{if(temp!=null&&temp.exists())temp.delete();}
    }
}
