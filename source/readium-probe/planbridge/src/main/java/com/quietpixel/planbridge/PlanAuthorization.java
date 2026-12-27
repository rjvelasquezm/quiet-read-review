package com.quietpixel.planbridge;

import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.function.LongSupplier;

/** Public-client authorization transaction, deliberately independent of Android UI/credential storage.
 * No network I/O, no credentials or logging. A verified token response is a separate boundary. */
public final class PlanAuthorization {
    public static final String AUTH = "https://auth.openai.com/api/accounts/authorize";
    public static final String TOKEN = "https://auth.openai.com/api/accounts/oauth/token";
    public static final String RESOURCE = "https://api.openai.com/v1";
    public static final String DYNAMIC = "dynamic_agent_client";
    public static final String SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct";
    private static final SecureRandom RNG = new SecureRandom();
    private static final Duration TIMEOUT = Duration.ofMinutes(5);
    private final String hostId, clientId, redirect, nonce, state, verifier, expectedSubject;
    private final LongSupplier nanoClock;
    private final long started;
    private boolean finished;

    public PlanAuthorization(UUID host, int port, String registeredClient, String subject) {
        this(host, port, registeredClient, subject, System::nanoTime);
    }
    PlanAuthorization(UUID host, int port, String registeredClient, String subject, LongSupplier nanoClock) {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid callback port");
        if ((registeredClient == null) != (subject == null)) throw new IllegalArgumentException("Account binding incomplete");
        if (registeredClient != null && (!validIssuedId(registeredClient) || subject.isBlank()))
            throw new IllegalArgumentException("Invalid saved registration");
        this.hostId = "urn:uuid:" + Objects.requireNonNull(host);
        this.clientId = registeredClient == null ? DYNAMIC : registeredClient;
        this.expectedSubject = subject;
        this.redirect = "http://127.0.0.1:" + port + "/auth/callback";
        this.nonce = random(); this.state = random(); this.verifier = random();
        this.nanoClock = nanoClock; this.started = nanoClock.getAsLong();
    }
    private static String random() {
        byte[] bytes = new byte[32]; RNG.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    static String challenge(String verifier) {
        try { return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))); }
        catch (Exception e) { throw new IllegalStateException("PKCE unavailable", e); }
    }
    private static boolean validIssuedId(String x) { return x != null && x.length() <= 256 && x.matches("oaiapp_[A-Za-z0-9_-]+"); }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String form(Map<String,String> data) {
        StringJoiner out = new StringJoiner("&");
        data.forEach((k,v) -> out.add(enc(k) + "=" + enc(v)));
        return out.toString();
    }
    public URI authorizationUri() {
        Map<String,String> q = new LinkedHashMap<>();
        q.put("client_id", clientId); q.put("ext_agent_host_id",hostId);
        if (DYNAMIC.equals(clientId)) q.put("agent_name_hint","Quiet Read");
        q.put("response_type","code"); q.put("redirect_uri",redirect); q.put("scope",SCOPE);
        q.put("resource",RESOURCE); q.put("nonce",nonce); q.put("state",state);
        q.put("code_challenge_method","S256"); q.put("code_challenge",challenge(verifier));
        return URI.create(AUTH + "?" + form(q));
    }
    public String redirectUri() { return redirect; }
    public String nonce() { return nonce; }
    public String expectedSubject() { return expectedSubject; }
    public synchronized void cancel() { finished = true; }
    /** A wrong state or unsolicited request never consumes a legitimate attempt. */
    public synchronized Callback callback(String method, String requestTarget) {
        if (finished || nanoClock.getAsLong()-started >= TIMEOUT.toNanos()) {
            finished = true; throw new IllegalStateException("Authorization attempt closed");
        }
        if (!"GET".equals(method) || requestTarget == null || requestTarget.length() > 8192)
            throw new IllegalArgumentException("Invalid callback request");
        // origin-form only; never allow an alternate host, fragment or path.
        URI target = URI.create(requestTarget);
        if (target.isAbsolute() || target.getRawAuthority() != null || target.getRawFragment() != null
                || !"/auth/callback".equals(target.getRawPath()))
            throw new IllegalArgumentException("Invalid callback path");
        Map<String,String> q = parse(target.getRawQuery());
        String actual = q.get("state");
        if (actual == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.US_ASCII),
                actual.getBytes(StandardCharsets.UTF_8))) throw new IllegalArgumentException("Invalid authorization state");
        finished = true;
        if (q.containsKey("iss") && !PlanIdentity.ISSUER.equals(q.get("iss"))) throw new IllegalArgumentException("Incorrect authorization issuer");
        if (q.containsKey("error")) return new Callback(null,null,"access_denied".equals(q.get("error")));
        String issued = q.get("client_id");
        if (DYNAMIC.equals(clientId)) {
            if (!validIssuedId(issued)) throw new IllegalArgumentException("Missing issued client ID");
        } else {
            if (issued != null && !clientId.equals(issued)) throw new IllegalArgumentException("Registration changed");
            issued = clientId;
        }
        String code = q.get("code");
        if (code == null || code.isBlank() || code.length() > 4096)
            throw new IllegalArgumentException("Missing authorization code");
        return new Callback(issued, code, false);
    }
    public final class Callback {
        private final String issuedClient, code;
        private final boolean denied;
        private boolean exchanged;
        private Callback(String issuedClient, String code, boolean denied) {
            this.issuedClient=issuedClient; this.code=code; this.denied=denied;
        }
        public boolean denied() { return denied; }
        public boolean exchangeAllowed() { return code != null && !exchanged; }
        public String issuedClient() { return issuedClient; }
        /** Call once; never repeat an authorization-code exchange after failure. */
        public synchronized String takeExchangeBody() {
            if (!exchangeAllowed()) throw new IllegalStateException("No exchangeable code");
            exchanged = true;
            Map<String,String> data = new LinkedHashMap<>();
            data.put("grant_type","authorization_code"); data.put("client_id",issuedClient);
            data.put("code",code); data.put("code_verifier",verifier);
            data.put("redirect_uri",redirect); data.put("resource",RESOURCE);
            return form(data);
        }
    }
    static Map<String,String> parse(String raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        Map<String,String> data = new HashMap<>();
        for (String entry : raw.split("&",-1)) {
            int eq = entry.indexOf('=');
            if (eq < 1) throw new IllegalArgumentException("Invalid callback parameter");
            String k=URLDecoder.decode(entry.substring(0,eq),StandardCharsets.UTF_8),
                   v=URLDecoder.decode(entry.substring(eq+1),StandardCharsets.UTF_8);
            if (data.putIfAbsent(k,v) != null) throw new IllegalArgumentException("Duplicate callback parameter");
        }
        return data;
    }
    /** Only the token response's scope is authoritative; callback scope is never used. */
    public static boolean planAllowed(String grantedScope, String tokenType) {
        if (grantedScope == null || !"Bearer".equalsIgnoreCase(tokenType)) return false;
        var scopes = new HashSet<>(Arrays.asList(grantedScope.trim().split("\\s+")));
        return scopes.contains("resource.invoke") && scopes.contains("chatgpt.tokens.use.direct");
    }
}
