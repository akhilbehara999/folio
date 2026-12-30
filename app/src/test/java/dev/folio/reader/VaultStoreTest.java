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

    @Test public void recoveryKeepsEncryptedCopy()throws Exception{
        var device=KeyGenerator.getInstance("AES").generateKey();
        var store=new VaultStore(dir.getRoot(),device);
        String pass="independent password",answer="blue library staircase";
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
        reopened.changePassword(recovered,"a brand new secret".toCharArray());
        assertThrows(GeneralSecurityException.class,()->reopened.unlock(pass.toCharArray(),false));
        byte[] active=reopened.unlock("a brand new secret".toCharArray(),false);
        assertArrayEquals(ciphertext,Files.readAllBytes(copy.toPath()));
        assertEquals("Trip plan.pdf",reopened.entries(active).get(0).title());
        assertArrayEquals(data,reopened.export(active,copy));
        ciphertext[ciphertext.length-1]^=1;
        Files.write(copy.toPath(),ciphertext);
        assertThrows(GeneralSecurityException.class,()->reopened.export(active,copy));
    }
}
