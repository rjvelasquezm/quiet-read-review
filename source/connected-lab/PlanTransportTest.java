import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import com.google.gson.*;
public class PlanTransportTest{
 static int n;
 static void check(boolean b){if(!b)throw new AssertionError("check "+(n+1));n++;}
 static String tokens(String id,String access,String refresh,String scope){
   JsonObject o=new JsonObject();o.addProperty("id_token",id);o.addProperty("access_token",access);o.addProperty("refresh_token",refresh);o.addProperty("scope",scope);o.addProperty("token_type","Bearer");o.addProperty("expires_in",3600);return o.toString();}
 static void bad(Run run)throws Exception{n++;try{run.go();}catch(IllegalStateException|IllegalArgumentException|IOException e){return;}throw new AssertionError("expected rejection "+n);}
 interface Run{void go()throws Exception;}
 static class Mock implements PlanTransport.Exchange{
   String raw,jwks,refreshRaw,modelJson="{\"models\":[{\"slug\":\"mock\",\"display_name\":\"Mock\",\"visibility\":\"list\"}]}";
   String stream="data: {\"type\":\"response.output_text.delta\",\"delta\":\"A clear explanation.\"}\n\ndata: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n";
   List<String> endpoints=new ArrayList<>();boolean revoked;
   @Override public <T>T run(String url,String method,String bearer,String ct,byte[] body,PlanTransport.Decoder<T> decoder)throws IOException{
      endpoints.add(url);String data="";
      if(body!=null)data=new String(body,StandardCharsets.UTF_8);
      String response;
      switch(url){
        case PlanIdentity.DISCOVERY -> {check(bearer==null);var o=new JsonObject();o.addProperty("issuer",PlanIdentity.ISSUER);o.addProperty("jwks_uri",PlanIdentity.JWKS);o.addProperty("revocation_endpoint",PlanIdentity.REVOKE);o.addProperty("authorization_endpoint",PlanAuthorization.AUTH);o.addProperty("token_endpoint",PlanAuthorization.TOKEN);var a=new JsonArray();a.add("RS256");o.add("id_token_signing_alg_values_supported",a);response=o.toString();}
        case PlanIdentity.JWKS -> {check(bearer==null);response=jwks;}
        case PlanAuthorization.TOKEN -> {
           check(bearer==null);var map=PlanAuthorization.parse(data);
           check(map.get("client_id").equals(PlanIdentityTest.CLIENT));check(map.get("resource").equals(PlanAuthorization.RESOURCE));
           if(map.get("grant_type").equals("authorization_code")){check(map.get("code").equals("mock"));check(map.containsKey("code_verifier"));response=raw;}
           else {check(map.get("grant_type").equals("refresh_token"));check(map.get("refresh_token").equals("refresh-original"));check(!map.containsKey("scope"));response=refreshRaw;}
        }
        case PlanResponses.MODELS -> {check(bearer.startsWith("access-"));response=modelJson;}
        case PlanResponses.RESPONSES -> {check(bearer.equals("access-replaced"));var o=PlanResponses.parse(data);check(!o.get("store").getAsBoolean());check(o.get("stream").getAsBoolean());response=stream;}
        case PlanIdentity.REVOKE -> {check(bearer==null);var m=PlanAuthorization.parse(data);check(m.get("token").equals("refresh-replaced"));check(m.get("token_type_hint").equals("refresh_token"));check(m.get("client_id").equals(PlanIdentityTest.CLIENT));revoked=true;response="";}
        default -> throw new AssertionError("unexpected endpoint");
      }
      return decoder.read(new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8)));
   }
 }
 static PlanAuthorization.Callback authorize(PlanAuthorization a){
   var state=PlanAuthorization.parse(a.authorizationUri().getRawQuery()).get("state");
   return a.callback("GET","/auth/callback?state="+state+"&code=mock&client_id="+PlanIdentityTest.CLIENT);
 }
 public static void main(String[] args)throws Exception{
   var now=PlanIdentityTest.NOW;var clock=Clock.fixed(now,ZoneOffset.UTC);
   var auth=new PlanAuthorization(UUID.randomUUID(),1455,null,null);
   var cb=authorize(auth);
   KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);var kp=gen.generateKeyPair();
   var claims=PlanIdentityTest.claims();claims.addProperty("nonce",auth.nonce());
   String token=PlanIdentityTest.make(kp,"{\"alg\":\"RS256\",\"kid\":\"test\"}",claims.toString());
   Mock mock=new Mock();mock.jwks=PlanIdentityTest.keys(kp);
   mock.raw=tokens(token,"access-original","refresh-original",PlanAuthorization.SCOPE);
   mock.refreshRaw=tokens(token,"access-replaced","refresh-replaced",PlanAuthorization.SCOPE);
   var transport=new PlanTransport(mock,clock);
   var session=transport.exchange(cb,auth.nonce(),null);
   check(session.planEnabled());check(session.identity.subject().equals("person-a"));check(!session.needsRefresh(now));check(session.needsRefresh(now.plusSeconds(3590)));check(!session.toString().contains("access-original"));
   check(transport.models(session).size()==1);
   var refreshed=transport.refresh(session);check(refreshed.planEnabled());check(refreshed.identity.equals(session.identity));check(refreshed.refreshTokenForVault().equals("refresh-replaced"));
   var models=transport.models(refreshed);check(transport.note(refreshed,models,"mock","Keep it short","An excerpt","Explain?").equals("A clear explanation."));
   transport.revoke(refreshed);check(mock.revoked);
   bad(()->transport.note(refreshed,models,"other","x","excerpt","Question?"));
   var later=new PlanTransport(mock,Clock.fixed(now.plusSeconds(3600),ZoneOffset.UTC));bad(()->later.models(refreshed));
   int before=mock.endpoints.size();
   var alt=new PlanAuthorization(UUID.randomUUID(),1455,null,null);claims.addProperty("nonce",alt.nonce());String altToken=PlanIdentityTest.make(kp,"{\"alg\":\"RS256\",\"kid\":\"test\"}",claims.toString());
   mock.raw=tokens(altToken,"access-original","refresh-original","openid profile email");
   var identityOnly=transport.exchange(authorize(alt),alt.nonce(),null);
   check(!identityOnly.planEnabled());bad(()->transport.models(identityOnly));check(mock.endpoints.size()==before+3);
   bad(()->new PlanTransport.Network().run("https://evil.invalid","GET",null,null,null,InputStream::readAllBytes));
   check(!mock.endpoints.contains("https://evil.invalid"));
   System.out.println("PlanTransport: "+n+" mocked end-to-end checks passed");
 }
}
