package com.quietpixel.planbridge;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/** Local-only OAuth listener. Created before authorization URL; no callback data reflected or logged.
 * Own this in a lifecycle-scoped controller, run await() on a worker, close on cancellation.
 */
public final class LoopbackCallback implements AutoCloseable {
    private final ServerSocket server;
    private final PlanAuthorization transaction;
    private volatile boolean closed;
    public LoopbackCallback(UUID hostId, String clientId, String subject) throws IOException {
        server = new ServerSocket();
        try {
            server.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),0),4);
            if (server.getLocalPort()<1024) throw new IOException("Unexpected callback port");
            transaction = new PlanAuthorization(hostId,server.getLocalPort(),clientId,subject);
        } catch (IOException | RuntimeException e) {
            server.close(); throw e;
        }
    }
    public URI authorizationUri() { return transaction.authorizationUri(); }
    public String nonce() { return transaction.nonce(); }
    public String expectedSubject() { return transaction.expectedSubject(); }
    public int port() { return server.getLocalPort(); }
    public PlanAuthorization.Callback await(Duration duration) throws IOException {
        if (duration.isZero() || duration.isNegative() || duration.compareTo(Duration.ofMinutes(5))>0)
            throw new IllegalArgumentException("Invalid callback deadline");
        long start = System.nanoTime(), cap=duration.toNanos();
        try {
            while (!closed) {
                long remaining=cap-(System.nanoTime()-start);
                if(remaining<=0) throw new SocketTimeoutException("Authorization timed out");
                server.setSoTimeout((int)Math.max(1,Math.min(remaining/1_000_000,500)));
                Socket conn;
                try { conn=server.accept(); } catch (SocketTimeoutException e) { continue; }
                try (conn) {
                    conn.setSoTimeout(500);
                    if (!conn.getInetAddress().isLoopbackAddress()) continue;
                    var input=new BufferedInputStream(conn.getInputStream());
                    long requestDeadline=System.nanoTime()+Math.min(remaining,2_000_000_000L);
                    try {
                        String line=readLine(input,8192,requestDeadline);
                        String[] parts=line.split(" ",-1);
                        if(parts.length != 3 || (!"HTTP/1.1".equals(parts[2]) && !"HTTP/1.0".equals(parts[2])))
                            throw new IllegalArgumentException("Invalid HTTP request");
                        String expectedHost="127.0.0.1:"+port();
                        String seenHost=null; int total=0;
                        for(int i=0;i<48;i++) {
                            String h=readLine(input,2048,requestDeadline);
                            total+=h.length(); if(total>8192) throw new IllegalArgumentException("Headers too long");
                            if(h.isEmpty()) break;
                            int colon=h.indexOf(':'); if(colon<=0) throw new IllegalArgumentException("Invalid header");
                            if(h.substring(0,colon).equalsIgnoreCase("Host")){
                                if(seenHost!=null) throw new IllegalArgumentException("Duplicate host");
                                seenHost=h.substring(colon+1).trim();
                            }
                            if(i==47) throw new IllegalArgumentException("Too many headers");
                        }
                        if(!expectedHost.equals(seenHost)) throw new IllegalArgumentException("Unexpected host");
                        PlanAuthorization.Callback result=transaction.callback(parts[0],parts[1]);
                        try { respond(conn,200,"Return to Quiet Read to continue."); } catch (IOException ignored) {}
                        return result;
                    } catch (IllegalArgumentException | SocketTimeoutException e) {
                        try { respond(conn,400,"This request was not accepted."); } catch (IOException ignored) {}
                    } catch (EOFException ignored) {
                        // Browser probes and abandoned connections cannot complete the attempt.
                    }
                }
            }
            throw new IOException("Authorization cancelled");
        } finally { close(); }
    }
    private static String readLine(InputStream in,int max,long deadline) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int i=0;i<max;i++){
            if(System.nanoTime()>deadline) throw new SocketTimeoutException("Callback request timeout");
            int ch=in.read();
            if(ch < 0) throw new EOFException();
            if(ch=='\n'){
                byte[] bytes=out.toByteArray();
                if(bytes.length==0||bytes[bytes.length-1]!='\r') throw new IllegalArgumentException("Invalid line ending");
                return new String(bytes,0,bytes.length-1,StandardCharsets.US_ASCII);
            }
            if(ch>127 || (ch<32&&ch!='\r'&&ch!='\t')) throw new IllegalArgumentException("Invalid HTTP byte");
            out.write(ch);
        }
        throw new IllegalArgumentException("Callback line too long");
    }
    private static void respond(Socket conn,int code,String body) throws IOException {
        byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
        String status=code==200?"OK":"Bad Request";
        String h="HTTP/1.1 "+code+" "+status+"\r\nContent-Type: text/plain; charset=utf-8\r\n"
             +"Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
             +"Content-Security-Policy: default-src 'none'\r\nConnection: close\r\nContent-Length: "+bytes.length+"\r\n\r\n";
        OutputStream out=conn.getOutputStream(); out.write(h.getBytes(StandardCharsets.US_ASCII));out.write(bytes);out.flush();
    }
    @Override public void close() throws IOException { closed=true;transaction.cancel();server.close(); }
}
