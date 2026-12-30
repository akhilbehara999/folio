package dev.folio.reader;

import androidx.annotation.RequiresApi;
import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import java.io.*;
import java.security.KeyStore;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** Read-only bridge for copies created before password support. */
@RequiresApi(30)
final class Vault {
    static void authorize(Activity host,File legacy,CancellationSignal signal,Consumer<Cipher> done){
        try{
            KeyStore store=KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv=new byte[12];
            try(DataInputStream in=new DataInputStream(new FileInputStream(legacy))){in.readFully(iv);}
            cipher.init(Cipher.DECRYPT_MODE,store.getKey("folio.copies.1",null),new GCMParameterSpec(128,iv));
            new BiometricPrompt.Builder(host).setTitle("Import older private copy")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Cancel",host.getMainExecutor(),(d,i)->{}).build()
                .authenticate(new BiometricPrompt.CryptoObject(cipher),signal,host.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback(){
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                            done.accept(result.getCryptoObject().getCipher());
                        }
                        @Override public void onAuthenticationError(int code,CharSequence message){
                            if(!signal.isCanceled())done.accept(null);
                        }
                    });
        }catch(Exception e){done.accept(null);}
    }
}
