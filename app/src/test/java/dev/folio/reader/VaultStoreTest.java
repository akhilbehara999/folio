package dev.folio.reader;

import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class VaultStoreTest {
    @Rule public TemporaryFolder dir=new TemporaryFolder();

    @Test public void migrateExistingPasswordWithoutRewritingFile()throws Exception{
        var device=KeyGenerator.getInstance("AES").generateKey();
        var store=new VaultStore(dir.getRoot(),device);
        byte[] key=new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        // Generate a v1.3 access record with the original unprefixed password field.
        var wrap=VaultStore.class.getDeclaredMethod("wrap",byte[].class,char[].class,String.class);
        wrap.setAccessible(true);
        var type=Class.forName("dev.folio.reader.VaultStore$Access");
        var constructor=type.getDeclaredConstructor(String.class,String.class,String.class);
        constructor.setAccessible(true);
        var save=VaultStore.class.getDeclaredMethod("save",type);
        save.setAccessible(true);
        save.invoke(store,constructor.newInstance("Where?",wrap.invoke(null,key,"old password".toCharArray(),"password"),
            wrap.invoke(null,key,"the seaside".toCharArray(),"recovery")));
        File file=store.add(key,"record.txt","existing".getBytes(StandardCharsets.UTF_8));
        assertFalse(store.usesPin());
        store.changePassword(store.unlock("old password".toCharArray(),false),"0028".toCharArray());
        assertTrue(store.usesPin());
        assertArrayEquals(key,store.unlock("the seaside".toCharArray(),true));
        assertEquals("existing",new String(store.export(store.unlock("0028".toCharArray(),false),file),StandardCharsets.UTF_8));
    }

    @Test public void recoveryKeepsEncryptedCopy()throws Exception{
        var device=KeyGenerator.getInstance("AES").generateKey();
        var store=new VaultStore(dir.getRoot(),device);
        String pass="0123",answer="blue library staircase";
        assertThrows(IllegalArgumentException.class,()->store.create("123".toCharArray(),"q",answer.toCharArray()));
        assertThrows(IllegalArgumentException.class,()->store.create("abcd".toCharArray(),"q",answer.toCharArray()));
        store.create(pass.toCharArray(),"Where did we meet?",answer.toCharArray());
        byte[] key=store.unlock(pass.toCharArray(),false);
        byte[] data="Confidential contents".getBytes(StandardCharsets.UTF_8);
        File copy=store.add(key,"Trip plan.pdf",data);
        byte[] ciphertext=Files.readAllBytes(copy.toPath());
        for(File f:dir.getRoot().listFiles()){
            String raw=new String(Files.readAllBytes(f.toPath()),StandardCharsets.ISO_8859_1);
            for(String secret:new String[]{pass,answer,"Trip plan.pdf","Confidential contents","Where did we meet?"})
                assertFalse(raw.contains(secret));
        }
        var reopened=new VaultStore(dir.getRoot(),device);
        assertEquals("Where did we meet?",reopened.question());
        assertThrows(GeneralSecurityException.class,()->reopened.unlock("wrong answer".toCharArray(),true));
        byte[] recovered=reopened.unlock(answer.toCharArray(),true);
        assertArrayEquals(key,recovered);
        reopened.changePassword(recovered,"5903".toCharArray());
        assertThrows(GeneralSecurityException.class,()->reopened.unlock(pass.toCharArray(),false));
        byte[] active=reopened.unlock("5903".toCharArray(),false);
        assertArrayEquals(ciphertext,Files.readAllBytes(copy.toPath()));
        assertEquals("Trip plan.pdf",reopened.entries(active).get(0).title());
        assertArrayEquals(data,reopened.export(active,copy));
        ciphertext[ciphertext.length-1]^=1;
        Files.write(copy.toPath(),ciphertext);
        assertThrows(GeneralSecurityException.class,()->reopened.export(active,copy));
    }
}
