package com.quietpixel.planbridge;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Private same-signer local IPC; production account selection, device smoke, and lifecycle acceptance pending.
 * This lab supports one active registration. Does not expose raw credentials, URLs other than official auth, or generic network methods.
 */
public final class PlanBridgeService extends Service {
    private final Object lock=new Object();
    private final ExecutorService authWorker=Executors.newSingleThreadExecutor();
    private final PlanTransport transport=new PlanTransport(new PlanTransport.Network(),Clock.systemUTC());
    private PlanVault vault;
    private PlanTransport.Session session;
    private volatile LoopbackCallback pending;
    private long attempt;
    private volatile boolean destroyed;
    private String authState="idle";
    private int requests;
    private List<PlanResponses.Model> modelCache=List.of();
    private long catalogExpires;
    private static final String READER=BuildConfig.READER_PACKAGE;
    private static final String INSTRUCTIONS="Explain the selected words in their immediate context, in no more than three concise sentences. Never reveal a future plot outcome or assert facts not supported by the excerpt. If context is insufficient, say so. Do not summarize the whole book.";
    @Override public void onCreate(){
        super.onCreate();vault=new PlanVault(this);
        try{session=vault.load();}catch(Exception e){authState="vault_unavailable";}
    }
    private void authorizeCaller(){
        int uid=Binder.getCallingUid();
        if(getPackageManager().checkSignatures(uid,android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("Untrusted client");
        String[] names=getPackageManager().getPackagesForUid(uid);
        if(names==null||!Arrays.asList(names).contains(READER))throw new SecurityException("Untrusted reader");
    }
    private static Bundle state(String status){Bundle out=new Bundle();out.putString("status",status);return out;}
    private Bundle statusLocked(){
       Bundle b=state(authState);
       if(session!=null){b.putBoolean("connected",true);b.putBoolean("plan_enabled",session.planEnabled());b.putString("account",session.identity.email());}
       return b;
    }
    private void refreshIfNeeded()throws Exception{
        if(session==null||!session.planEnabled())throw new IllegalStateException("Sign-in required");
        if(session.needsRefresh(Instant.now())){
            var next=transport.refresh(session);
            try{vault.store(next);}catch(Exception e){session=null;vault.delete();throw e;}
            session=next;catalogExpires=0;modelCache=List.of();
        }
        if(!session.planEnabled())throw new IllegalStateException("Plan permission no longer granted");
    }
    private List<PlanResponses.Model> authorizedModels()throws IOException{
        long now=System.nanoTime();
        if(modelCache.isEmpty()||now-catalogExpires>=0){
            modelCache=transport.models(session);catalogExpires=now+Duration.ofMinutes(5).toNanos();
        }
        return modelCache;
    }
    private final IPlanBridge.Stub binder=new IPlanBridge.Stub(){
       @Override public Bundle status(){authorizeCaller();synchronized(lock){return statusLocked();}}
       @Override public Bundle beginSignIn(boolean newAccount){
           authorizeCaller();synchronized(lock){
               if(pending!=null)return state("already_pending");
               if(newAccount&&session!=null)return state("sign_out_first");
               try{
                   var prior=session!=null?session.identity:newAccount?null:vault.remembered();
                   var listener=new LoopbackCallback(vault.hostId(),
                       prior==null?null:prior.registration(),prior==null?null:prior.subject());
                   pending=listener;long id=++attempt;authState="awaiting_browser";
                   authWorker.execute(()->finishAuth(listener,id));
                   Bundle b=state("open_browser");b.putString("authorize_uri",listener.authorizationUri().toString());return b;
               }catch(Exception e){authState="cannot_start";return state(authState);}
           }
       }
       @Override public void cancelSignIn(){
           authorizeCaller();synchronized(lock){cancelLocked();}
       }
       @Override public Bundle models(){
           authorizeCaller();synchronized(lock){
               try{
                   refreshIfNeeded();
                   var models=authorizedModels();Bundle b=state("ok");
                   b.putStringArrayList("slugs",new ArrayList<>(models.stream().map(PlanResponses.Model::slug).toList()));
                   b.putStringArrayList("labels",new ArrayList<>(models.stream().map(PlanResponses.Model::label).toList()));return b;
               }catch(Exception e){return state("not_available");}
           }
       }
       @Override public Bundle explain(String model,String excerpt,String question,boolean explicitConsent){
           authorizeCaller();
           if(!explicitConsent||excerpt==null||excerpt.isBlank()||excerpt.length()>5000||question==null||question.isBlank()||question.length()>400)
               return state("consent_or_excerpt_required");
           synchronized(lock){
               // Conservative lab guard, deliberately no automatic requests or automatic retries.
               if(requests>=10)return state("local_session_limit");
               try{
                   refreshIfNeeded();var available=authorizedModels();requests++;
                   String result=transport.note(session,available,model,INSTRUCTIONS,excerpt,question);
                   Bundle b=state("ok");b.putString("note",result);return b;
               }catch(PlanTransport.HttpFailure e){return state(e.status==429?"plan_limit":"provider_not_available");}
               catch(PlanResponses.InferenceFailure e){return state(e.kind);}
               catch(Exception e){return state("not_available");}
           }
       }
       @Override public Bundle signOut(){
           authorizeCaller();synchronized(lock){
               cancelLocked();boolean revoked=session==null;
               try{if(session!=null){transport.revoke(session);revoked=true;}}catch(Exception ignored){}
               // Always stop local access even if remote revocation couldn't be confirmed.
               session=null;vault.delete();authState="signed_out";catalogExpires=0;modelCache=List.of();
               return state(revoked?"signed_out":"signed_out_remote_unconfirmed");
           }
       }
    };
    private void finishAuth(LoopbackCallback l,long id){
        try{
            var cb=l.await(Duration.ofMinutes(5));
            if(!cb.exchangeAllowed()){synchronized(lock){if(id==attempt)authState="denied";}return;}
            // Do not exchange if a user cancelled while the callback arrived.
            synchronized(lock){if(id!=attempt||destroyed)return;authState="validating";}
            var candidate=transport.exchange(cb,l.nonce(),l.expectedSubject());
            synchronized(lock){
                if(id!=attempt||destroyed){
                    try{transport.revoke(candidate);}catch(Exception ignored){}
                    return;
                }
                try{vault.remember(candidate.identity);vault.store(candidate);}
                catch(Exception e){try{transport.revoke(candidate);}catch(Exception ignored){}throw e;}
                session=candidate;catalogExpires=0;modelCache=List.of();authState=candidate.planEnabled()?"connected":"permission_not_granted";
            }
        }catch(Exception e){synchronized(lock){if(id==attempt)authState="sign_in_failed";}}
        finally{synchronized(lock){if(pending==l)pending=null;}}
    }
    private void cancelLocked(){attempt++;if(pending!=null)try{pending.close();}catch(IOException ignored){}pending=null;authState="idle";}
    @Override public IBinder onBind(Intent i){return binder;}
    @Override public void onDestroy(){
        destroyed=true;
        var l=pending;if(l!=null)try{l.close();}catch(IOException ignored){}
        authWorker.shutdownNow();super.onDestroy();
    }
}
