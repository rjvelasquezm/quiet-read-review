package com.quietpixel.planbridge;

import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import com.google.gson.*;

/** Official HTTPS endpoints exclusively. Test transport is injected; production never accepts URLs from prompt data.
 * Credentials live outside this class; callers serialize refresh and atomically persist replacements.
 */
public final class PlanTransport {
    public interface Exchange {
        <T> T run(String endpoint,String method,String bearer,String contentType,byte[] body,Decoder<T> decoder)throws IOException;
    }
    @FunctionalInterface public interface Decoder<T>{T read(InputStream body)throws IOException;}
    public static final class Network implements Exchange {
        @Override public <T>T run(String endpoint,String method,String bearer,String ct,byte[] body,Decoder<T> decoder)throws IOException{
            if(!Set.of(PlanIdentity.DISCOVERY,PlanIdentity.JWKS,PlanIdentity.REVOKE,PlanAuthorization.TOKEN,PlanResponses.MODELS,PlanResponses.RESPONSES).contains(endpoint))
                throw new IllegalArgumentException("Endpoint not permitted");
            boolean oauth=endpoint.equals(PlanAuthorization.TOKEN)||endpoint.equals(PlanIdentity.REVOKE);
            boolean inference=endpoint.equals(PlanResponses.RESPONSES), catalog=endpoint.equals(PlanResponses.MODELS);
            if(!method.equals(oauth||inference?"POST":"GET"))throw new IllegalArgumentException("Incorrect method");
            if(inference||catalog)validateBearer(bearer);else if(bearer!=null)throw new IllegalArgumentException("Unexpected bearer");
            HttpsURLConnection c=(HttpsURLConnection)URI.create(endpoint).toURL().openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(12000);c.setUseCaches(false);
            c.setRequestMethod(method);c.setRequestProperty("Accept",inference?"text/event-stream":"application/json");
            if(bearer!=null)c.setRequestProperty("Authorization","Bearer "+bearer);
            try{
                if(body!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type",ct);
                    c.setFixedLengthStreamingMode(body.length);try(OutputStream out=c.getOutputStream()){out.write(body);}}
                int status=c.getResponseCode();
                if(status<200||status>=300)throw new HttpFailure(status);
                String type=c.getContentType();
                if(inference&&(type==null||!type.toLowerCase(Locale.ROOT).startsWith("text/event-stream")))throw new IOException("Expected streaming response");
                try(InputStream in=c.getInputStream()){return decoder.read(in);}
            }finally{c.disconnect();}
        }
    }
    public static class HttpFailure extends IOException {
        public final int status;
        HttpFailure(int status){super("Provider request was not accepted ("+status+")");this.status=status;}
    }
    public static final class Session{
        public final PlanIdentity.Identity identity;
        private final String idToken,accessToken,refreshToken,scope;
        public final Instant expiry;
        private Session(PlanIdentity.Identity identity,String id,String access,String refresh,String scope,Instant expiry){
            this.identity=identity;this.idToken=id;this.accessToken=access;this.refreshToken=refresh;this.scope=scope;this.expiry=expiry;
        }
        public boolean planEnabled(){return PlanAuthorization.planAllowed(scope,"Bearer");}
        public boolean needsRefresh(Instant now){return !now.plusSeconds(60).isBefore(expiry);}
        // No toString override, no data class/record with token fields; storage adapter must encrypt.
        String idTokenForVault(){return idToken;}
        String accessTokenForVault(){return accessToken;}
        String refreshTokenForVault(){return refreshToken;}
        String scopeForVault(){return scope;}
        static Session fromVault(PlanIdentity.Identity identity,String id,String access,String refresh,String scope,Instant expiry){
            validateBearer(access);validateBearer(refresh);
            if(identity.subject().isBlank()||!identity.registration().matches("oaiapp_[A-Za-z0-9_-]+")||id.isBlank()||scope.length()>4096)
                throw new IllegalArgumentException("Invalid persisted session");
            return new Session(identity,id,access,refresh,scope,expiry);
        }
    }
    private final Exchange network;
    private final Clock clock;
    public PlanTransport(Exchange network,Clock clock){this.network=Objects.requireNonNull(network);this.clock=Objects.requireNonNull(clock);}
    private String get(String url,String bearer)throws IOException{
        return network.run(url,"GET",bearer,null,null,PlanTransport::readSmall);
    }
    private String post(String url,String bearer,String ct,String body)throws IOException{
        return network.run(url,"POST",bearer,ct,body.getBytes(StandardCharsets.UTF_8),PlanTransport::readSmall);
    }
    public Session exchange(PlanAuthorization.Callback cb,String nonce,String expectedSubject)throws IOException{
        // Only after user-initiated successful OAuth callback. Do not exchange on denial.
        String raw=post(PlanAuthorization.TOKEN,null,"application/x-www-form-urlencoded",cb.takeExchangeBody());
        JsonObject o=PlanIdentity.strictObject(raw,128*1024);
        String id=required(o,"id_token");
        PlanIdentity.verifyDiscovery(get(PlanIdentity.DISCOVERY,null));
        var identity=PlanIdentity.verify(id,get(PlanIdentity.JWKS,null),cb.issuedClient(),nonce,expectedSubject,clock.instant());
        return session(o,identity,id,null);
    }
    public Session refresh(Session current)throws IOException{
        if(!current.planEnabled())throw new IllegalStateException("Plan authorization not granted");
        String form=encoded(Map.of("grant_type","refresh_token","client_id",current.identity.registration(),"refresh_token",current.refreshToken,"resource",PlanAuthorization.RESOURCE));
        JsonObject o=PlanIdentity.strictObject(post(PlanAuthorization.TOKEN,null,"application/x-www-form-urlencoded",form),128*1024);
        // Refresh request is tied to existing validated registration; never silently adopt an ID token with different subject.
        // Initial lab deliberately retains the validated ID token from sign-in rather than trusting any refresh ID token.
        return session(o,current.identity,current.idToken,current);
    }
    public void revoke(Session current)throws IOException{
        PlanIdentity.verifyDiscovery(get(PlanIdentity.DISCOVERY,null));
        String form=encoded(Map.of("token",current.refreshToken,"token_type_hint","refresh_token","client_id",current.identity.registration()));
        post(PlanIdentity.REVOKE,null,"application/x-www-form-urlencoded",form);
    }
    private Session session(JsonObject o,PlanIdentity.Identity identity,String id,Session old){
        String access=required(o,"access_token"),refresh=required(o,"refresh_token"),
               scope=o.has("scope")?required(o,"scope"):old==null?"":old.scope;
        String type=required(o,"token_type");
        if(!type.equalsIgnoreCase("Bearer"))throw new IllegalArgumentException("Invalid token type");
        validateBearer(access);validateBearer(refresh);
        JsonElement expires=o.get("expires_in");
        if(expires==null||!expires.isJsonPrimitive()||!expires.getAsJsonPrimitive().isNumber()||!expires.getAsString().matches("[0-9]{1,8}"))
            throw new IllegalArgumentException("Invalid token expiry");
        long seconds=expires.getAsLong();
        if(seconds<=0||seconds>86400)throw new IllegalArgumentException("Invalid token expiry");
        return new Session(identity,id,access,refresh,scope,clock.instant().plusSeconds(seconds));
    }
    public List<PlanResponses.Model> models(Session session)throws IOException{
        requireActive(session);return PlanResponses.catalog(get(PlanResponses.MODELS,session.accessToken));
    }
    /** User must have opted in and reviewed usage-credit limits; UI controls source scope and confirms passage.
     * The transport never purchases credits, never retries inference, and never falls back to another billing route.
     */
    public String note(Session session,List<PlanResponses.Model> catalog,String selected,String rules,String passage,String question)throws IOException{
        requireActive(session);String body=PlanResponses.request(catalog,selected,rules,passage,question);
        return network.run(PlanResponses.RESPONSES,"POST",session.accessToken,"application/json",body.getBytes(StandardCharsets.UTF_8),
           in->PlanResponses.readCompleted(in,Duration.ofMinutes(2)));
    }
    private void requireActive(Session s){if(s==null||!s.planEnabled()||s.needsRefresh(clock.instant()))throw new IllegalStateException("Plan connection is not available");}
    private static String required(JsonObject o,String k){
        var v=o.get(k);if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString()||v.getAsString().isBlank())throw new IllegalArgumentException("Missing token response field");
        return v.getAsString();
    }
    private static void validateBearer(String b){
        if(b==null||b.length()>32768||!b.matches("[A-Za-z0-9._~+/=-]+"))throw new IllegalArgumentException("Invalid token");
    }
    private static String encoded(Map<String,String> values){
        StringJoiner s=new StringJoiner("&");values.forEach((k,v)->s.add(URLEncoder.encode(k,StandardCharsets.UTF_8)+"="+URLEncoder.encode(v,StandardCharsets.UTF_8)));return s.toString();
    }
    private static String readSmall(InputStream in)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buf=new byte[4096];long start=System.nanoTime();
        for(int n;(n=in.read(buf))>=0;){
            if(bytes.size()+n>256*1024||System.nanoTime()-start>15_000_000_000L)throw new IOException("Response limit exceeded");
            bytes.write(buf,0,n);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
