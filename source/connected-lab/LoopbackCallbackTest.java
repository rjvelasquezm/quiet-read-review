import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
public class LoopbackCallbackTest {
  static int n;
  static void check(boolean p){n++;if(!p)throw new AssertionError("check "+n);}
  static String get(int port,String target,String host) throws IOException{
    try(Socket s=new Socket("127.0.0.1",port)){
      s.setSoTimeout(3000);
      String req="GET "+target+" HTTP/1.1\r\nHost: "+host+"\r\n\r\n";
      s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));s.getOutputStream().flush();
      return new String(s.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
    }
  }
  public static void main(String[] args) throws Exception{
    var ex=Executors.newSingleThreadExecutor();
    try(var listener=new LoopbackCallback(UUID.randomUUID(),null,null)){
      var q=PlanAuthorization.parse(listener.authorizationUri().getRawQuery());
      int port=listener.port();check(q.get("redirect_uri").equals("http://127.0.0.1:"+port+"/auth/callback"));
      var pending=ex.submit(()->listener.await(Duration.ofSeconds(10)));
      String path="/auth/callback?state="+q.get("state")+"&code=synthetic-secret&client_id=oaiapp_mock";
      check(get(port,path,"example.org").startsWith("HTTP/1.1 400"));
      check(get(port,"/favicon.ico","127.0.0.1:"+port).startsWith("HTTP/1.1 400"));
      check(get(port,"/auth/callback?state=wrong","127.0.0.1:"+port).startsWith("HTTP/1.1 400"));
      String answer=get(port,path,"127.0.0.1:"+port);
      check(answer.startsWith("HTTP/1.1 200"));check(!answer.contains("synthetic-secret"));check(answer.contains("Cache-Control: no-store"));
      var result=pending.get(2,TimeUnit.SECONDS);check(result.exchangeAllowed());
      check(PlanAuthorization.parse(result.takeExchangeBody()).get("code").equals("synthetic-secret"));
      try{get(port,path,"127.0.0.1:"+port);throw new AssertionError("listener stayed open");}catch(ConnectException e){check(true);}
    }finally{ex.shutdownNow();}
    System.out.println("LoopbackCallback: "+n+" real local socket checks passed");
  }
}
