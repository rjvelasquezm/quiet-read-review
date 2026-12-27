package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.quietpixel.planbridge.IPlanBridge
import kotlinx.coroutines.*

/** The book renderer retains no INTERNET permission. Optional AI uses a local same-signer companion.
 * No worker starts automatically, and only explicitly selected excerpts cross the private link.
 */
internal class ReaderPlanLink(private val activity:FragmentActivity,private val paper:()->ReaderStyle.Paper={ReaderStyle.Paper.PAPER}) {
    private val packageName=BuildConfig.BRIDGE_PACKAGE
    private val serviceName="com.quietpixel.planbridge.PlanBridgeService"
    private var bridge:IPlanBridge?=null
    private var connecting:CompletableDeferred<IPlanBridge?>?=null
    private var bound=false
    private var closed=false
    private var active:Job?=null
    private val prefs=activity.getSharedPreferences("reader-plan-ui",Context.MODE_PRIVATE)
    private val connection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            if(closed||name.packageName!=packageName)return
            bridge=IPlanBridge.Stub.asInterface(binder)
            connecting?.complete(bridge)
        }
        override fun onServiceDisconnected(name:ComponentName){bridge=null;connecting?.complete(null)}
        override fun onBindingDied(name:ComponentName){bridge=null;connecting?.complete(null)}
        override fun onNullBinding(name:ComponentName){connecting?.complete(null)}
    }
    fun isInstalled():Boolean=runCatching{
        val pm=activity.packageManager
        pm.getPackageInfo(packageName,0)
        pm.checkSignatures(activity.packageName,packageName)==PackageManager.SIGNATURE_MATCH
    }.getOrDefault(false)
    private suspend fun connect():IPlanBridge?{
        if(closed||!isInstalled())return null
        bridge?.let{return it}
        if(!bound){
            connecting=CompletableDeferred()
            bound=runCatching{activity.bindService(Intent().setComponent(ComponentName(packageName,serviceName)),connection,Context.BIND_AUTO_CREATE)}.getOrDefault(false)
            if(!bound)connecting?.complete(null)
        }
        return withTimeoutOrNull(2500){connecting?.await()}
    }
    private fun run(work:suspend CoroutineScope.()->Unit){
        if(active?.isActive==true){message("Reading AI","Another request is already running.");return}
        active=activity.lifecycleScope.launch{
            try{work()}catch(e:CancellationException){throw e}catch(e:Exception){message("Reading AI","The optional connection is unavailable. Your book remains offline.") }
        }
    }
    private fun message(title:String,body:String){
        if(activity.isFinishing||activity.isDestroyed||closed)return
        QuietDialogs.builder(activity,paper()).setTitle(title).setMessage(body).setPositiveButton("Back",null).show()
    }
    private fun usage(){
        if(!closed)activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")))
    }
    fun openSettings()=run{
        val svc=connect()
        if(svc==null){message("Optional reading AI","Quiet Read works entirely offline. The optional, separately installed AI Link is not available in this build. The book renderer never receives a network permission.");return@run}
        val status=withContext(Dispatchers.IO){svc.status()}
        val enabled=status.getBoolean("plan_enabled")
        val account=status.getString("account").orEmpty()
        val caption=if(enabled)"Using ChatGPT plan · "+account+"\nPreferred model: "+(prefs.getString("model_label",null)?:"Choose on first use") else if(status.getBoolean("connected"))"Signed in as "+account+". Plan usage was not granted." else "Connect your ChatGPT account to use eligible plan allowance directly in the reader. Only explicitly selected passages are sent."
        if(activity.isDestroyed)return@run
        QuietDialogs.builder(activity,paper()).setTitle("Reading AI").setMessage(caption)
          .setPositiveButton(if(enabled)"Choose model" else "Continue with ChatGPT"){_,_->if(!enabled)startSignIn()else choosePreferred(svc)}
          .setNeutralButton("Manage usage"){_,_->usage()}
          .apply{if(status.getBoolean("connected"))setNegativeButton("Sign out"){_,_->signOut()}else setNegativeButton("Cancel",null)}
          .show()
    }
    private fun startSignIn()=run{
        val svc=connect()?:return@run
        val response=withContext(Dispatchers.IO){svc.beginSignIn(false)}
        val raw=response.getString("authorize_uri")
        if(response.getString("status")!="open_browser"||raw==null){message("Reading AI","Could not start sign-in.");return@run}
        val uri=Uri.parse(raw)
        if(uri.scheme!="https"||uri.host!="auth.openai.com"||uri.path!="/api/accounts/authorize"){withContext(Dispatchers.IO){svc.cancelSignIn()};return@run}
        // Official system-browser consent only. No embedded login, tokens, passwords or copied cookies.
        activity.startActivity(Intent(Intent.ACTION_VIEW,uri))
        repeat(150){
            delay(2000)
            val s=withContext(Dispatchers.IO){svc.status()}
            when(s.getString("status")){
                "connected"->{message("You're using your ChatGPT plan","Eligible AI requests use your plan or any credits enabled in ChatGPT settings. Before sending a passage, review your app’s usage and credit limits. Reading and listening stay fully offline.");return@run}
                "permission_not_granted","denied","sign_in_failed","vault_unavailable"->{message("Reading AI","Sign-in did not enable plan requests. Offline reading is unchanged.");return@run}
            }
        }
        withContext(Dispatchers.IO){svc.cancelSignIn()}
        message("Reading AI","Sign-in expired. You can try once more from settings.")
    }
    private fun signOut()=run{
        val svc=connect()?:return@run
        val s=withContext(Dispatchers.IO){svc.signOut()}
        prefs.edit().remove("model_slug").remove("model_label").apply()
        message("Reading AI",if(s.getString("status")=="signed_out")"Signed out." else "Local access was cleared. Remote revocation was not confirmed; you can disconnect the app in ChatGPT settings.")
    }
    fun explain(excerpt:String,isCurrent:()->Boolean)=run{
        val svc=connect()
        if(svc==null||!isCurrent())return@run
        val state=withContext(Dispatchers.IO){svc.status()}
        if(!state.getBoolean("plan_enabled")){message("Reading AI","Connect your ChatGPT plan under the reader menu first.");return@run}
        if(!isCurrent())return@run
        // Explicit source preview and approval for every connected inference. This avoids silent uploads.
        QuietDialogs.builder(activity,paper()).setTitle("Explain this passage?")
            .setMessage("Using ChatGPT plan. Review credit limits under Manage usage. The model may be mistaken or accidentally mention spoilers despite the source limit. Only this selection will be sent:\n\n"+excerpt)
            .setPositiveButton("Send selection"){_,_->if(isCurrent())pickModel(svc,excerpt,isCurrent)}
            .setNeutralButton("Manage usage"){_,_->usage()}
            .setNegativeButton("Cancel",null).show()
    }
    private fun choosePreferred(svc:IPlanBridge)=run{
        val catalog=withContext(Dispatchers.IO){svc.models()}
        val slugs=catalog.getStringArrayList("slugs").orEmpty();val labels=catalog.getStringArrayList("labels").orEmpty()
        if(catalog.getString("status")!="ok"||slugs.isEmpty()||slugs.size!=labels.size){message("Reading AI","No eligible models are available.");return@run}
        QuietDialogs.builder(activity,paper()).setTitle("Preferred reading model").setItems(labels.toTypedArray()){_,i->
            prefs.edit().putString("model_slug",slugs[i]).putString("model_label",labels[i]).apply()
        }.setNegativeButton("Cancel",null).show()
    }
    private fun pickModel(svc:IPlanBridge,excerpt:String,isCurrent:()->Boolean)=run{
        val catalog=withContext(Dispatchers.IO){svc.models()}
        if(!isCurrent())return@run
        val slugs=catalog.getStringArrayList("slugs").orEmpty();val labels=catalog.getStringArrayList("labels").orEmpty()
        if(catalog.getString("status")!="ok"||slugs.isEmpty()||slugs.size!=labels.size){message("Reading AI","No eligible models are available. No request sent.");return@run}
        val preferred=prefs.getString("model_slug",null)
        if(preferred!=null&&preferred in slugs){
            // Do the actual request in this coroutine, not by starting another active job.
            performRequest(svc,preferred,excerpt,isCurrent);return@run
        }
        QuietDialogs.builder(activity,paper()).setTitle("Using ChatGPT plan").setItems(labels.toTypedArray()){_,i->
            prefs.edit().putString("model_slug",slugs[i]).putString("model_label",labels[i]).apply()
            if(isCurrent())request(svc,slugs[i],excerpt,isCurrent)
        }.setNegativeButton("Cancel",null).show()
    }
    private fun request(svc:IPlanBridge,model:String,excerpt:String,isCurrent:()->Boolean)=run{
        performRequest(svc,model,excerpt,isCurrent)
    }
    private suspend fun performRequest(svc:IPlanBridge,model:String,excerpt:String,isCurrent:()->Boolean){
        if(!isCurrent())return
        val response=withContext(Dispatchers.IO){svc.explain(model,excerpt,"What does this selected passage mean?",true)}
        if(!isCurrent())return
        val note=response.getString("note")
        if(response.getString("status")=="ok"&&!note.isNullOrBlank()){
            val dialog=QuietDialogs.builder(activity,paper()).setTitle("AI margin note")
                .setMessage(note+"\n\nGenerated explanation, not the author's text. It may be inaccurate or mention spoilers.").setPositiveButton("Back to text",null).create()
            dialog.show();dialog.findViewById<TextView>(android.R.id.message)?.setTextSize(17f)
        }else{
            val status=response.getString("status")
            if(status=="plan_limit"){QuietDialogs.builder(activity,paper()).setTitle("Usage limit reached").setMessage("No extra API fallback was used.").setPositiveButton("Manage usage"){_,_->usage()}.setNegativeButton("Back",null).show()}
            else message("Reading AI","No completed note was returned. Keep reading; nothing is saved from a partial response.")
        }
    }
    fun close(){
        closed=true;active?.cancel();connecting?.complete(null)
        if(bound){runCatching{activity.unbindService(connection)};bound=false};bridge=null
    }
}
