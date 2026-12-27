import java.net.URI;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
public class PlanAuthorizationTest {
  private static int count;
  static void check(boolean p) { count++; if(!p) throw new AssertionError("check " + count); }
  static void reject(Runnable r) { count++; try { r.run(); } catch (IllegalArgumentException | IllegalStateException e) { return; } throw new AssertionError("expected rejection " + count); }
  static Map<String,String> q(PlanAuthorization a) { return PlanAuthorization.parse(a.authorizationUri().getRawQuery()); }
  static String target(PlanAuthorization a, String suffix) { return "/auth/callback?state="+q(a).get("state")+suffix; }
  public static void main(String[] args) {
    UUID host=UUID.randomUUID();
    PlanAuthorization a = new PlanAuthorization(host,1455,null,null);
    var q=q(a); check(a.authorizationUri().toString().startsWith(PlanAuthorization.AUTH+"?"));
    check(q.get("client_id").equals("dynamic_agent_client")); check(q.get("agent_name_hint").equals("Quiet Read"));
    check(q.get("ext_agent_host_id").equals("urn:uuid:"+host));
    check(q.get("redirect_uri").equals("http://127.0.0.1:1455/auth/callback"));
    check(q.get("scope").equals(PlanAuthorization.SCOPE));
    check(q.get("resource").equals(PlanAuthorization.RESOURCE)); check(q.get("response_type").equals("code")); check(q.get("code_challenge_method").equals("S256"));
    check(q.get("nonce").equals(a.nonce()) && !q.get("nonce").equals(q.get("state")));
    var b=new PlanAuthorization(host,1455,null,null); check(!q(b).get("state").equals(q.get("state"))); check(!q(b).get("nonce").equals(a.nonce()));
    reject(()->a.callback("POST",target(a,"&code=abc&client_id=oaiapp_a")));
    reject(()->a.callback("GET","/auth/callback?state=wrong&code=abc&client_id=oaiapp_a"));
    reject(()->a.callback("GET","/auth/callback?state="+q.get("state")+"&state="+q.get("state")+"&code=abc&client_id=oaiapp_a"));
    reject(()->a.callback("GET","http://example.org"+target(a,"&code=abc&client_id=oaiapp_a")));
    reject(()->a.callback("GET",target(a,"&code=abc&client_id=oaiapp_a#frag")));
    var c=a.callback("GET",target(a,"&code=abc%2B123&client_id=oaiapp_a&scope=untrusted"));
    check(c.exchangeAllowed()); check(c.issuedClient().equals("oaiapp_a"));
    var body=PlanAuthorization.parse(c.takeExchangeBody()); check(body.get("grant_type").equals("authorization_code"));
    check(body.get("code").equals("abc+123")); check(body.get("redirect_uri").equals(q.get("redirect_uri")));
    check(body.get("client_id").equals("oaiapp_a")); check(body.get("resource").equals(PlanAuthorization.RESOURCE));
    check(PlanAuthorization.challenge(body.get("code_verifier")).equals(q.get("code_challenge")));
    check(!body.containsKey("client_secret")); reject(()->c.takeExchangeBody()); reject(()->a.callback("GET",target(a,"&code=abc&client_id=oaiapp_a")));
    reject(()->b.callback("GET",target(b,"&code=abc&client_id=dynamic_agent_client")));
    var d=new PlanAuthorization(host,1455,"oaiapp_existing","sub"); check(!q(d).containsKey("agent_name_hint")); check(d.expectedSubject().equals("sub"));
    check(d.callback("GET",target(d,"&code=abc")).issuedClient().equals("oaiapp_existing"));
    var e=new PlanAuthorization(host,1455,"oaiapp_existing","sub"); reject(()->e.callback("GET",target(e,"&code=abc&client_id=oaiapp_other")));
    var denied=new PlanAuthorization(host,1455,null,null); var dc=denied.callback("GET",target(denied,"&error=access_denied&code=unexpected")); check(dc.denied()&&!dc.exchangeAllowed()); reject(()->dc.takeExchangeBody());
    AtomicLong clock=new AtomicLong(); var expired=new PlanAuthorization(host,1455,null,null,clock::get); clock.set(301_000_000_000L); reject(()->expired.callback("GET",target(expired,"&code=abc&client_id=oaiapp_a")));
    var cancelled=new PlanAuthorization(host,1455,null,null); cancelled.cancel(); reject(()->cancelled.callback("GET",target(cancelled,"&code=abc&client_id=oaiapp_a")));
    check(PlanAuthorization.planAllowed(PlanAuthorization.SCOPE,"Bearer")); check(!PlanAuthorization.planAllowed("resource.invoke","Bearer")); check(!PlanAuthorization.planAllowed("chatgpt.tokens.use.direct","Bearer"));
    check(!PlanAuthorization.planAllowed("resource.invoke chatgpt.tokens.use.directish","Bearer")); check(!PlanAuthorization.planAllowed(PlanAuthorization.SCOPE,"Basic"));
    reject(()->new PlanAuthorization(host,1455,"oaiapp_a",null)); reject(()->new PlanAuthorization(host,99,null,null));
    System.out.println("PlanAuthorization: "+count+" checks passed (mock callbacks only)");
  }
}
