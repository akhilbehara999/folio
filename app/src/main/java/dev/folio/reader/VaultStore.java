package dev.folio.reader;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** The device protects the key envelopes. Either credential unlocks the same random data key. */
final class VaultStore {
    static final int LIMIT=12*1024*1024;
    private static final String ALIAS="folio.private.v2";
    private static final SecureRandom RANDOM=new SecureRandom();
    private final File dir,settings;
    private final SecretKey device;

    static synchronized VaultStore open(File root)throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey device=(SecretKey)keys.getKey(ALIAS,null);
        if(device==null){
            if(new File(root,"access.v2").exists())throw new IOException("Device key unavailable");
            KeyGenerator generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            device=generator.generateKey();
        }
        return new VaultStore(root,device);
    }

    VaultStore(File root,SecretKey key)throws IOException{
        dir=root;
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
        settings=new File(dir,"access.v2");
        device=key;
    }
    boolean configured(){return settings.isFile();}
    private static byte[] random(int size){byte[] b=new byte[size];RANDOM.nextBytes(b);return b;}
    private static SecretKey aes(byte[] key){return new SecretKeySpec(key,"AES");}
    private static SecretKey derive(char[] secret,byte[] salt)throws Exception{
        PBEKeySpec spec=new PBEKeySpec(secret,salt,600000,256);
        try{
            byte[] key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try{return aes(key);}finally{Arrays.fill(key,(byte)0);}
        }finally{spec.clearPassword();}
    }
    private static byte[] seal(SecretKey key,String context,byte[] data)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE,key);
        c.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        byte[] result=new byte[12+c.getOutputSize(data.length)];
        System.arraycopy(c.getIV(),0,result,0,12);
        int n=c.doFinal(data,0,data.length,result,12);
        if(n!=result.length-12)throw new IOException();
        return result;
    }
    private static byte[] unseal(SecretKey key,String context,byte[] data)throws Exception{
        if(data.length<28)throw new IOException();
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,data,0,12));
        c.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(data,12,data.length-12);
    }
    private static String wrap(byte[] key,char[] secret,String purpose)throws Exception{
        byte[] salt=random(16);
        Base64.Encoder enc=Base64.getEncoder();
        return enc.encodeToString(salt)+"."+enc.encodeToString(seal(derive(secret,salt),purpose,key));
    }
    private record Access(String question,String password,String recovery){}
    private Access read()throws Exception{
        byte[] payload=unseal(device,"access.v2",Files.readAllBytes(settings.toPath()));
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(payload))){
            return new Access(in.readUTF(),in.readUTF(),in.readUTF());
        }
    }
    private void save(Access a)throws Exception{
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(buf)){
            out.writeUTF(a.question);out.writeUTF(a.password);out.writeUTF(a.recovery);
        }
        atomic(settings,seal(device,"access.v2",buf.toByteArray()));
    }
    private void atomic(File target,byte[]... parts)throws IOException{
        File temp=File.createTempFile("sealed",".part",dir);
        try{
            try(FileOutputStream out=new FileOutputStream(temp)){
                for(byte[] part:parts)out.write(part);
                out.getFD().sync();
            }
            Files.move(temp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{temp.delete();}
    }
    boolean usesPin()throws Exception{return configured()&&read().password.startsWith("pin:");}
    private static String pinEnvelope(byte[] key,char[] pin)throws Exception{
        if(pin.length!=4)throw new IllegalArgumentException("Enter four digits");
        for(char c:pin)if(c<'0'||c>'9')throw new IllegalArgumentException("Digits only");
        return "pin:"+wrap(key,pin,"password");
    }
    void create(char[] password,String question,char[] answer)throws Exception{
        byte[] key=random(32);
        try{
            Access a=new Access(question,pinEnvelope(key,password),wrap(key,answer,"recovery"));
            synchronized(VaultStore.class){
                if(configured())throw new IOException();
                save(a);
            }
        }finally{Arrays.fill(key,(byte)0);}
    }
    String question()throws Exception{return read().question;}
    byte[] unlock(char[] secret,boolean reset)throws Exception{
        Access a=read();
        String[] parts=(reset?a.recovery:a.password.replaceFirst("^pin:","")).split("[.]");
        Base64.Decoder dec=Base64.getDecoder();
        return unseal(derive(secret,dec.decode(parts[0])),reset?"recovery":"password",dec.decode(parts[1]));
    }
    void changePassword(byte[] key,char[] password)throws Exception{
        Access a=read();
        save(new Access(a.question,pinEnvelope(key,password),a.recovery));
    }
    record Entry(File file,String title){
        long bytes(){return Math.max(0,file.length()-58-title.getBytes(StandardCharsets.UTF_8).length);}
    }
    File add(byte[] key,String name,byte[] bytes)throws Exception{
        return write(key,new File(dir,UUID.randomUUID()+".private"),name,bytes);
    }
    File update(byte[] key,File file,String name,byte[] bytes)throws Exception{
        checkEntry(file);
        return write(key,file,name,bytes);
    }
    private File write(byte[] key,File f,String name,byte[] bytes)throws Exception{
        if(bytes.length>LIMIT)throw new IOException();
        byte[] title=seal(aes(key),"name:"+f.getName(),name.getBytes(StandardCharsets.UTF_8));
        if(title.length>4096)throw new IOException();
        atomic(f,new byte[]{(byte)(title.length>>8),(byte)title.length},title,seal(aes(key),f.getName(),bytes));
        return f;
    }
    List<Entry> entries(byte[] key)throws Exception{
        File[] files=dir.listFiles(f->f.getName().endsWith(".private"));
        if(files==null)throw new IOException();
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        List<Entry> result=new ArrayList<>();
        for(File f:files){
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
                byte[] title=new byte[in.readUnsignedShort()];
                in.readFully(title);
                result.add(new Entry(f,new String(unseal(aes(key),"name:"+f.getName(),title),StandardCharsets.UTF_8)));
            }catch(GeneralSecurityException|IOException e){result.add(new Entry(f,"Unreadable copy"));}
        }
        return result;
    }
    private void checkEntry(File f)throws IOException{
        if(!dir.equals(f.getParentFile())||!f.getName().endsWith(".private")||!f.isFile())
            throw new IOException("Copy unavailable");
    }
    void delete(File f)throws IOException{
        checkEntry(f);
        Files.delete(f.toPath());
    }
    void rename(byte[] key,File f,String name)throws Exception{
        checkEntry(f);
        if(name.trim().isEmpty()||name.contains("/")||name.length()>255)throw new IOException();
        byte[] title=seal(aes(key),"name:"+f.getName(),name.trim().getBytes(StandardCharsets.UTF_8));
        // Replace just the authenticated name. Preserve the original encrypted payload.
        try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
            int len=in.readUnsignedShort();
            if(in.skipBytes(len)!=len||f.length()>LIMIT+4200||f.length()<len+30)throw new IOException();
            byte[] body=new byte[(int)f.length()-len-2];
            in.readFully(body);
            atomic(f,new byte[]{(byte)(title.length>>8),(byte)title.length},title,body);
        }
    }
    byte[] export(byte[] key,File f)throws Exception{
        checkEntry(f);
        try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
            int len=in.readUnsignedShort();
            if(in.skipBytes(len)!=len || f.length()>LIMIT+4200)throw new IOException();
            byte[] body=new byte[(int)f.length()-2-len];
            in.readFully(body);
            return unseal(aes(key),f.getName(),body);
        }
    }
}
