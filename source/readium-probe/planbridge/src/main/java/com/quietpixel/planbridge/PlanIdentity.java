package com.quietpixel.planbridge;

import java.io.*;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.util.*;
import com.google.gson.*;
import com.google.gson.stream.*;

/** Narrow RS256 OIDC verifier for OpenAI's published discovery metadata. No token logging.
 * Caller must retrieve JWKS from official HTTPS endpoint, never from JWT header or book data.
 */
public final class PlanIdentity {
    public static final String ISSUER="https://auth.openai.com";
    public static final String DISCOVERY=ISSUER+"/.well-known/openid-configuration";
    public static final String JWKS=ISSUER+"/.well-known/jwks.json";
    public static final String REVOKE=ISSUER+"/api/accounts/oauth/revoke";
    public record Identity(String subject,String email,String registration){}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("ID token verification failed");}
    public static void verifyDiscovery(String json){
        var o=strictObject(json,128*1024);
        if(!ISSUER.equals(str(o,"issuer"))||!JWKS.equals(str(o,"jwks_uri"))||!REVOKE.equals(str(o,"revocation_endpoint"))
           ||!PlanAuthorization.AUTH.equals(str(o,"authorization_endpoint"))||!PlanAuthorization.TOKEN.equals(str(o,"token_endpoint")))
            throw bad();
        var alg=o.getAsJsonArray("id_token_signing_alg_values_supported");
        if(alg==null||!alg.asList().contains(new JsonPrimitive("RS256")))throw bad();
    }
    public static Identity verify(String compact,String jwks,String clientId,String nonce,String expectedSubject,Instant now) {
        if(compact==null||compact.length()>32768||nonce==null||nonce.isBlank()||clientId==null||!clientId.startsWith("oaiapp_"))throw bad();
        try{
            String[] parts=compact.split("\\.",-1);
            if(parts.length!=3)throw bad();
            JsonObject header=strictObject(new String(decode(parts[0]),StandardCharsets.UTF_8),8192);
            if(!"RS256".equals(str(header,"alg"))||header.has("jku")||header.has("x5u")||header.has("jwk")||header.has("crit"))throw bad();
            String kid=str(header,"kid");if(kid==null||kid.isBlank()||kid.length()>256)throw bad();
            JsonArray keys=strictObject(jwks,128*1024).getAsJsonArray("keys");
            if(keys==null||keys.size()>100)throw bad();
            JsonObject selected=null;
            for(var entry:keys){
                var key=entry.getAsJsonObject();
                if(!kid.equals(str(key,"kid")))continue;
                if(selected!=null)throw bad();selected=key;
            }
            if(selected==null||!"RSA".equals(str(selected,"kty")))throw bad();
            if(selected.has("alg")&&!"RS256".equals(str(selected,"alg")))throw bad();
            if(selected.has("use")&&!"sig".equals(str(selected,"use")))throw bad();
            if(selected.has("key_ops")&&!selected.getAsJsonArray("key_ops").asList().contains(new JsonPrimitive("verify")))throw bad();
            BigInteger n=new BigInteger(1,decode(str(selected,"n"))),e=new BigInteger(1,decode(str(selected,"e")));
            if(n.bitLength()<2048||n.bitLength()>8192||e.compareTo(BigInteger.valueOf(3))<0||!e.testBit(0)||e.bitLength()>32)throw bad();
            PublicKey key=KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n,e));
            Signature signature=Signature.getInstance("SHA256withRSA");signature.initVerify(key);
            signature.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
            if(!signature.verify(decode(parts[2])))throw bad();
            JsonObject payload=strictObject(new String(decode(parts[1]),StandardCharsets.UTF_8),24576);
            if(!ISSUER.equals(str(payload,"iss"))||!nonce.equals(str(payload,"nonce")))throw bad();
            JsonElement aud=payload.get("aud");
            boolean multiple=false,match=false;
            if(aud!=null&&aud.isJsonPrimitive()&&aud.getAsJsonPrimitive().isString())match=clientId.equals(aud.getAsString());
            else if(aud!=null&&aud.isJsonArray()){
                var array=aud.getAsJsonArray();multiple=array.size()!=1;
                for(var a:array){if(!a.isJsonPrimitive()||!a.getAsJsonPrimitive().isString())throw bad();match|=clientId.equals(a.getAsString());}
            }
            if(!match||((multiple||payload.has("azp"))&&!clientId.equals(str(payload,"azp"))))throw bad();
            long exp=longClaim(payload,"exp"),iat=longClaim(payload,"iat"),time=now.getEpochSecond();
            if(exp<=time||iat>time+60||iat<time-600||exp<=iat)throw bad();
            if(payload.has("nbf")&&longClaim(payload,"nbf")>time+60)throw bad();
            String sub=str(payload,"sub"),email=str(payload,"email");
            if(sub==null||sub.isBlank()||sub.length()>512||expectedSubject!=null&&!expectedSubject.equals(sub))throw bad();
            if(email==null||email.length()>512)email="";
            return new Identity(sub,email,clientId);
        }catch(GeneralSecurityException|RuntimeException ex){throw bad();}
    }
    private static long longClaim(JsonObject o,String k){
        var v=o.get(k);if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber()||!v.getAsString().matches("[0-9]{1,16}"))throw bad();
        return Long.parseLong(v.getAsString());
    }
    private static String str(JsonObject o,String k){var v=o.get(k);return v!=null&&v.isJsonPrimitive()&&v.getAsJsonPrimitive().isString()?v.getAsString():null;}
    static byte[] decode(String s){
        if(s==null||s.isBlank()||s.length()>32768||!s.matches("[A-Za-z0-9_-]+"))throw bad();
        return Base64.getUrlDecoder().decode(s);
    }
    /** Strict duplicate-free JSON with bounded recursion. */
    static JsonObject strictObject(String s,int max){
        if(s==null||s.length()>max)throw bad();
        try(var reader=new JsonReader(new StringReader(s))){
            reader.setStrictness(Strictness.STRICT);
            JsonElement object=read(reader,0);
            if(reader.peek()!=JsonToken.END_DOCUMENT||!object.isJsonObject())throw bad();return object.getAsJsonObject();
        }catch(IOException|RuntimeException e){throw bad();}
    }
    private static JsonElement read(JsonReader r,int depth)throws IOException{
        if(depth>20)throw bad();
        return switch(r.peek()){
            case BEGIN_OBJECT -> {
                r.beginObject();JsonObject out=new JsonObject();
                while(r.hasNext()){String k=r.nextName();if(out.has(k))throw bad();out.add(k,read(r,depth+1));}
                r.endObject();yield out;
            }
            case BEGIN_ARRAY -> {
                r.beginArray();JsonArray out=new JsonArray();while(r.hasNext())out.add(read(r,depth+1));r.endArray();yield out;
            }
            case STRING -> new JsonPrimitive(r.nextString());
            case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(r.nextString()));
            case BOOLEAN -> new JsonPrimitive(r.nextBoolean());
            case NULL -> {r.nextNull();yield JsonNull.INSTANCE;}
            default -> throw bad();
        };
    }
}
