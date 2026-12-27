import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import com.google.gson.*;
public class PlanIdentityTest{
 static int n;
 static void check(boolean ok){n++;if(!ok)throw new AssertionError("check "+n);}
 interface Run{void run()throws Exception;}
 static void bad(Run r)throws Exception{n++;try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("expected failure "+n);}
 static final Instant NOW=Instant.ofEpochSecond(1800000000);
 static final String CLIENT="oaiapp_test",NONCE="test_nonce";
 static String b64(byte[] b){return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
 static String b64(String s){return b64(s.getBytes(StandardCharsets.UTF_8));}
 static byte[] positive(BigInteger b){byte[] a=b.toByteArray();return a[0]==0?Arrays.copyOfRange(a,1,a.length):a;}
 static String make(KeyPair kp,String header,String body)throws Exception{
   String input=b64(header)+"."+b64(body);Signature s=Signature.getInstance("SHA256withRSA");s.initSign(kp.getPrivate());s.update(input.getBytes(StandardCharsets.US_ASCII));return input+"."+b64(s.sign());
 }
 static JsonObject claims(){JsonObject p=new JsonObject();p.addProperty("iss",PlanIdentity.ISSUER);p.addProperty("aud",CLIENT);p.addProperty("nonce",NONCE);p.addProperty("sub","person-a");p.addProperty("email","mock@example.invalid");p.addProperty("iat",NOW.getEpochSecond()-20);p.addProperty("exp",NOW.getEpochSecond()+300);return p;}
 static String keys(KeyPair kp){RSAPublicKey pub=(RSAPublicKey)kp.getPublic();return "{\"keys\":[{\"kid\":\"test\",\"alg\":\"RS256\",\"kty\":\"RSA\",\"use\":\"sig\",\"n\":\""+b64(positive(pub.getModulus()))+"\",\"e\":\""+b64(positive(pub.getPublicExponent()))+"\"}]}";}
 public static void main(String[] args)throws Exception{
   KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);KeyPair kp=gen.generateKeyPair(),rogue=gen.generateKeyPair();
   String jwks=keys(kp),header="{\"alg\":\"RS256\",\"kid\":\"test\"}",token=make(kp,header,claims().toString());
   var id=PlanIdentity.verify(token,jwks,CLIENT,NONCE,"person-a",NOW);check(id.subject().equals("person-a"));check(id.registration().equals(CLIENT));
   bad(()->PlanIdentity.verify(token,jwks,CLIENT,NONCE,"person-b",NOW));
   bad(()->PlanIdentity.verify(token,jwks,CLIENT,"wrong",null,NOW));
   bad(()->PlanIdentity.verify(token,jwks,"oaiapp_other",NONCE,null,NOW));
   bad(()->PlanIdentity.verify(token,keys(rogue),CLIENT,NONCE,null,NOW));
   bad(()->PlanIdentity.verify(token,jwks,CLIENT,NONCE,null,NOW.plusSeconds(301)));
   bad(()->PlanIdentity.verify(make(kp,header.replace("RS256","none"),claims().toString()),jwks,CLIENT,NONCE,null,NOW));
   bad(()->PlanIdentity.verify(make(kp,"{\"alg\":\"RS256\",\"kid\":\"test\",\"jku\":\"https://evil.invalid/jwks\"}",claims().toString()),jwks,CLIENT,NONCE,null,NOW));
   bad(()->PlanIdentity.verify(make(kp,header,claims().toString().replace("\"sub\":","\"sub\":\"duplicate\",\"sub\":")),jwks,CLIENT,NONCE,null,NOW));
   var newer=claims();newer.addProperty("iat",NOW.getEpochSecond()+1000);bad(()->PlanIdentity.verify(make(kp,header,newer.toString()),jwks,CLIENT,NONCE,null,NOW));
   var multi=claims();var ar=new JsonArray();ar.add(CLIENT);ar.add("other");multi.add("aud",ar);bad(()->PlanIdentity.verify(make(kp,header,multi.toString()),jwks,CLIENT,NONCE,null,NOW)); multi.addProperty("azp",CLIENT);
   check(PlanIdentity.verify(make(kp,header,multi.toString()),jwks,CLIENT,NONCE,null,NOW).subject().equals("person-a"));
   var dis=new JsonObject();dis.addProperty("issuer",PlanIdentity.ISSUER);dis.addProperty("jwks_uri",PlanIdentity.JWKS);dis.addProperty("revocation_endpoint",PlanIdentity.REVOKE);dis.addProperty("authorization_endpoint",PlanAuthorization.AUTH);dis.addProperty("token_endpoint",PlanAuthorization.TOKEN);var alg=new JsonArray();alg.add("RS256");dis.add("id_token_signing_alg_values_supported",alg);PlanIdentity.verifyDiscovery(dis.toString());check(true);
   dis.addProperty("jwks_uri","https://evil.invalid/keys");bad(()->PlanIdentity.verifyDiscovery(dis.toString()));
   System.out.println("PlanIdentity: "+n+" signature/claims/discovery checks passed, synthetic RSA keys");
 }
}
