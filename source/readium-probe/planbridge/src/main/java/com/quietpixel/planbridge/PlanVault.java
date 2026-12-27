package com.quietpixel.planbridge;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** All provider credentials stored by the network companion only, encrypted under Android Keystore.
 * The reader never receives provider tokens. No cloud backup or export.
 */
final class PlanVault {
    private static final String ALIAS="quiet-read-plan-vault-v1";
    private static final byte[] AAD="quiet-read:plan-vault:v1".getBytes(StandardCharsets.US_ASCII);
    private final Context app;
    private final AtomicFile file;
    private final AtomicFile registration;
    private static final byte[] REG_AAD="quiet-read:registration:v1".getBytes(StandardCharsets.US_ASCII);
    PlanVault(Context context){app=context.getApplicationContext();file=new AtomicFile(new File(app.getNoBackupFilesDir(),"plan-vault.enc"));registration=new AtomicFile(new File(app.getNoBackupFilesDir(),"plan-registration.enc"));}
    UUID hostId(){
        var prefs=app.getSharedPreferences("plan-host",Context.MODE_PRIVATE);
        String saved=prefs.getString("host-id",null);
        if(saved!=null)return UUID.fromString(saved);
        UUID created=UUID.randomUUID();
        if(!prefs.edit().putString("host-id",created.toString()).commit())throw new IllegalStateException("Could not persist host ID");
        return created;
    }
    private SecretKey key(boolean create)throws GeneralSecurityException,IOException{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        if(!create)throw new KeyStoreException("Vault key not found");
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
           .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
           .setRandomizedEncryptionRequired(true).setKeySize(256).build());
        return gen.generateKey();
    }
    synchronized void store(PlanTransport.Session session)throws GeneralSecurityException,IOException{
        JsonObject o=new JsonObject();o.addProperty("subject",session.identity.subject());o.addProperty("email",session.identity.email());
        o.addProperty("registration",session.identity.registration());o.addProperty("idToken",session.idTokenForVault());
        o.addProperty("accessToken",session.accessTokenForVault());o.addProperty("refreshToken",session.refreshTokenForVault());
        o.addProperty("scope",session.scopeForVault());o.addProperty("expiry",session.expiry.getEpochSecond());
        seal(file,AAD,o);
    }
    private void seal(AtomicFile destination,byte[] aad,JsonObject o)throws IOException,GeneralSecurityException{
        byte[] plaintext=o.toString().getBytes(StandardCharsets.UTF_8);
        if(plaintext.length>128*1024)throw new IOException("Vault record too large");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(true));cipher.updateAAD(aad);
        byte[] iv=cipher.getIV(),sealed;
        try{sealed=cipher.doFinal(plaintext);}finally{Arrays.fill(plaintext,(byte)0);}
        if(iv.length!=12)throw new GeneralSecurityException("Unexpected vault IV");
        FileOutputStream out=destination.startWrite();
        try{
            out.write(1);out.write(iv);out.write(sealed);destination.finishWrite(out);
        }catch(IOException|RuntimeException e){destination.failWrite(out);throw e;}
    }
    synchronized PlanTransport.Session load()throws GeneralSecurityException,IOException{
        JsonObject o=open(file,AAD);if(o==null)return null;
        var identity=new PlanIdentity.Identity(o.get("subject").getAsString(),o.get("email").getAsString(),o.get("registration").getAsString());
        return PlanTransport.Session.fromVault(identity,o.get("idToken").getAsString(),o.get("accessToken").getAsString(),
                o.get("refreshToken").getAsString(),o.get("scope").getAsString(),Instant.ofEpochSecond(o.get("expiry").getAsLong()));
    }
    synchronized void remember(PlanIdentity.Identity identity)throws IOException,GeneralSecurityException{
        JsonObject o=new JsonObject();o.addProperty("subject",identity.subject());o.addProperty("email",identity.email());o.addProperty("registration",identity.registration());
        seal(registration,REG_AAD,o);
    }
    synchronized PlanIdentity.Identity remembered()throws IOException,GeneralSecurityException{
        JsonObject o=open(registration,REG_AAD);if(o==null)return null;
        return new PlanIdentity.Identity(o.get("subject").getAsString(),o.get("email").getAsString(),o.get("registration").getAsString());
    }
    private JsonObject open(AtomicFile source,byte[] aad)throws GeneralSecurityException,IOException{
        byte[] data;
        try(FileInputStream in=source.openRead()){data=in.readNBytes(132*1024+1);}
        catch(FileNotFoundException e){if(!source.getBaseFile().exists())return null;throw e;}
        if(data.length<30||data.length>132*1024||data[0]!=1)throw new IOException("Invalid vault record");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,data,1,12));cipher.updateAAD(aad);
        byte[] plain=cipher.doFinal(data,13,data.length-13);
        try{return PlanIdentity.strictObject(new String(plain,StandardCharsets.UTF_8),128*1024);}
        finally{Arrays.fill(plain,(byte)0);}
    }
    synchronized void delete(){file.delete();}
}
