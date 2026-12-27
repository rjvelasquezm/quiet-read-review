package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputFilter
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject
import com.google.mlkit.common.MlKit
import android.content.pm.PackageManager
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Fully local optional foreground inference through Android AICore.
 * No provider account, no network fallback, no prompt history or automatic model download.
 * Only the explicitly selected resolved passage is supplied to the SDK. */
internal class NanoReadingLink(private val activity:FragmentActivity,private val paper:()->ReaderStyle.Paper={ReaderStyle.Paper.PAPER}) {
    private var active:Job?=null
    private var closed=false
    private var ready=false
    private var progress:AlertDialog?=null
    private val prefs=activity.getSharedPreferences("reader-nano",Context.MODE_PRIVATE)
    companion object{
        @Volatile private var sdkInitialized=false
        @Synchronized private fun initialize(context:Context){
            if(!sdkInitialized){MlKit.initialize(context.applicationContext);sdkInitialized=true}
        }
    }
    /** Called before a request the reader is waiting for, so background recap work steps aside. */
    var onInteractive:(()->Unit)?=null
    var onReady:(()->Unit)?=null
    fun recapsEnabled()=consented()&&prefs.getBoolean("running_recap_v1",false)
    fun setRecaps(on:Boolean)=prefs.edit().putBoolean("running_recap_v1",on).apply()
    private fun consented()=prefs.getBoolean("diagnostics_disclosure_v1",false)
    private fun modelClient():GenerativeModel{
        check(consented())
        initialize(activity.applicationContext)
        return Generation.getClient()
    }
    private fun disable(){
        ready=false;prefs.edit().remove("diagnostics_disclosure_v1").apply()
        message("Offline reading AI","Disabled. No further local model requests will be made until you enable it again. Android manages its previously downloaded model assets.")
    }
    fun isCandidate():Boolean=runCatching{
        activity.packageManager.getPackageInfo("com.google.android.aicore",PackageManager.PackageInfoFlags.of(0L))
        true
    }.getOrDefault(false)
    fun canExplain():Boolean=ready&&!closed&&consented()
    private fun foreground()=!closed&&!activity.isFinishing&&!activity.isDestroyed&&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    private fun message(title:String,text:String){
        if(foreground())QuietDialogs.builder(activity,paper()).setTitle(title).setMessage(text)
            .setPositiveButton("Back",null).show()
    }
    private fun beginProgress(title:String,text:String){
        if(!foreground())return
        progress?.dismiss()
        progress=QuietDialogs.builder(activity,paper()).setTitle(title).setMessage(text)
            .setNegativeButton("Cancel"){_,_->active?.cancel()}
            .setOnCancelListener{active?.cancel()}.create().also{it.show()}
    }
    private fun endProgress(){progress?.dismiss();progress=null}
    private fun run(work:suspend ()->Unit){
        if(!foreground())return
        if(active?.isCompleted==false){message("Offline reading AI","Another local request is running.");return}
        active=activity.lifecycleScope.launch{
            onInteractive?.invoke()
            try{work()}
            catch(e:TimeoutCancellationException){endProgress();message("Offline reading AI","That took too long. Keep reading and try later. No book text was sent to a cloud model.")}
            catch(e:CancellationException){throw e}
            catch(e:Exception){endProgress();message("Offline reading AI","The device model is temporarily unavailable. No cloud fallback was used.")}
            finally{endProgress()}
        }
    }
    private suspend fun supportsInstructions(model:GenerativeModel)=
        withTimeout(10000){Feature.SYSTEM_PROMPT in model.getAvailableFeatures()}
    /** Consent lasts; readiness used to be forgotten at every launch. Check again quietly. No dialog, no download. */
    fun restore(){
        if(ready||closed||!consented()||!isCandidate())return
        activity.lifecycleScope.launch{
            try{
                val model=modelClient()
                try{ready=withTimeout(10000){model.checkStatus()==FeatureStatus.AVAILABLE}&&supportsInstructions(model)}
                finally{runCatching{model.close()}}
                if(ready)onReady?.invoke()
            }catch(e:TimeoutCancellationException){}catch(e:CancellationException){throw e}catch(e:Exception){}
        }
    }
    /** One explicit yes covers the running recap. It is separate from the older, ask-each-time consent. */
    fun offerRecaps(enabled:()->Unit){
        if(!foreground())return
        QuietDialogs.builder(activity,paper()).setTitle("Short recaps")
            .setMessage("While you read, this phone’s own model (Gemini Nano) writes short notes about the pages you’ve finished. When you come back after a day or more, you get two or three sentences on where you were. It also adds a line to Who’s this?.\n\nOnly text before your place is used, and it stays on this phone. The notes can be wrong. Google may collect technical details such as device, usage and timing. You can turn this off or delete the notes in Story so far.")
            .setPositiveButton("Turn on"){_,_->
                prefs.edit().putBoolean("diagnostics_disclosure_v1",true).putBoolean("running_recap_v1",true).apply()
                if(canExplain())enabled() else checkAvailability()
            }
            .setNeutralButton("Google privacy details"){_,_->activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://developers.google.com/ml-kit/android-data-disclosure")))}
            .setNegativeButton("Not now",null).show()
    }
    /** Quiet requests for the running recap: no progress dialog, no messages, one at a time. */
    fun storyModel():StoryModel?{
        if(!canExplain()||!recapsEnabled()||active?.isActive==true)return null
        return StoryModel{instruction,input,maxTokens->
            if(!foreground())return@StoryModel StoryModel.Reply.Later(60_000)
            val model=modelClient()
            try{
                val request=GenerateContentRequest.Builder(SystemInstruction(instruction),TextPart(input)).apply{
                    temperature=0.1f;candidateCount=1;maxOutputTokens=maxTokens;enableThinking=false
                }.build()
                val limit=withTimeout(10000){model.getTokenLimit()};val counted=withTimeout(10000){model.countTokens(request).totalTokens}
                if(counted<=0||counted.toLong()+maxTokens+NanoNotePolicy.CONTEXT_RESERVE>limit)return@StoryModel StoryModel.Reply.Text("")
                val c=withTimeout(40000){model.generateContent(request)}.candidates.singleOrNull()
                StoryModel.Reply.Text(if(c!=null&&done(c)&&c.functionCalls.isEmpty())c.text else "")
            }catch(e:TimeoutCancellationException){StoryModel.Reply.Later(120_000)}
            catch(e:CancellationException){throw e}
            catch(e:GenAiException){
                val wait=e.retryDelay?.toMillis()?:0L
                when(e.errorCode){
                    GenAiException.ErrorCode.BUSY->StoryModel.Reply.Later(maxOf(wait,30_000))
                    GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED->StoryModel.Reply.Later(if(wait>0)wait else 3600_000)
                    GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED->StoryModel.Reply.Later(60_000)
                    else->StoryModel.Reply.Failed
                }
            }catch(e:Exception){StoryModel.Reply.Failed}
            finally{runCatching{model.close()}}
        }
    }
    fun openSettings(){
        if(!foreground())return
        if(consented()){checkAvailability();return}
        QuietDialogs.builder(activity,paper()).setTitle("Optional on-device AI")
          .setMessage("Google documents that selected text and its output are processed locally. ML Kit may process diagnostic metrics such as device and app information, identifiers, usage, input/output size and latency. Android may contact Google for model assets or updates. Quiet Read has no internet permission. Generated notes may be mistaken or accidentally mention spoilers; exact preceding text and remembered context remain the strict source-only option. This feature is optional and intended for adults; it will not start until you enable it.")
          .setPositiveButton("Enable and check"){_,_->prefs.edit().putBoolean("diagnostics_disclosure_v1",true).apply();checkAvailability()}
          .setNeutralButton("Google privacy details"){_,_->activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://developers.google.com/ml-kit/android-data-disclosure")))}
          .setNegativeButton("Not now",null).show()
    }
    private fun checkAvailability()=run{
        val model=modelClient()
        try{
            val state=withTimeout(10000){model.checkStatus()}
            ready=state==FeatureStatus.AVAILABLE&&supportsInstructions(model)
            if(ready)onReady?.invoke()
            if(!foreground())return@run
            when(state){
                FeatureStatus.AVAILABLE->if(ready)QuietDialogs.builder(activity,paper()).setTitle("Gemini Nano · on device")
                    .setMessage("Ready. Select a short passage and choose Explain offline. The model runs locally without a subscription or an API bill. Its note may be mistaken; the author's text stays unchanged.")
                    .setPositiveButton("Back",null).setNeutralButton("Disable local AI"){_,_->disable()}.show()
                    else notReady("The installed model lacks the required system-instruction capability. The local note option stays disabled.")
                FeatureStatus.DOWNLOADABLE->QuietDialogs.builder(activity,paper())
                    .setTitle("Prepare offline AI")
                    .setMessage("Gemini Nano is supported but not downloaded. Android can download the model assets; this may use storage and internet data. Your books are not involved. The reader will not download anything unless you choose Download.")
                    .setPositiveButton("Download model"){_,_->download()}
                    .setNeutralButton("Disable local AI"){_,_->disable()}.setNegativeButton("Not now",null).show()
                FeatureStatus.DOWNLOADING->notReady("Android is preparing the device model. Check here again when it is ready.")
                else->notReady("Gemini Nano is not currently available on this phone. Reading, audio and exact return context are unaffected.")
            }
        }finally{runCatching{model.close()}}
    }
    private fun notReady(text:String){
        if(foreground())QuietDialogs.builder(activity,paper()).setTitle("Offline reading AI").setMessage(text)
            .setPositiveButton("Back",null).setNeutralButton("Disable local AI"){_,_->disable()}.show()
    }
    private fun download()=run{
        if(!consented())return@run
        val model=modelClient()
        var completed=false
        try{
            // Repeat availability after explicit consent; never ask for an automatic download.
            val state=withTimeout(10000){model.checkStatus()}
            if(state==FeatureStatus.AVAILABLE){ready=supportsInstructions(model);message("Offline reading AI",if(ready)"The model is already ready." else "This model lacks a required capability.");return@run}
            if(state!=FeatureStatus.DOWNLOADABLE){message("Offline reading AI","The model cannot start a download right now.");return@run}
            beginProgress("Preparing offline model","Android is downloading model assets. Cancel stops waiting; Android may continue preparing the model.")
            withTimeout(900000){
                model.download().collect{status->
                    when(status){
                        is DownloadStatus.DownloadCompleted->completed=true
                        is DownloadStatus.DownloadProgress->progress?.setMessage("Downloaded "+(status.totalBytesDownloaded/1048576)+" MB. Android manages the model assets.")
                        is DownloadStatus.DownloadFailed->completed=false
                        else->{ /* no logging, prompt data or background notification */ }
                    }
                }
            }
            endProgress()
            ready=completed&&withTimeout(10000){model.checkStatus()==FeatureStatus.AVAILABLE}&&supportsInstructions(model)
            if(ready)onReady?.invoke()
            message("Offline reading AI",if(ready)"Ready. Select a short passage, then Explain offline." else "The model is not ready yet. You can check again later.")
        }finally{runCatching{model.close()}}
    }
    /** One foreground SDK call; no history/session/cache/tool fields; always close the model.
     * A failed limit, unavailable capability or stale book never invokes generation. */
    private suspend fun generate(instruction:String,input:String,maxTokens:Int,isCurrent:()->Boolean,title:String):Candidate?{
        if(!foreground()||!isCurrent()||!consented())return null
        val model=modelClient()
        try{
            ready=withTimeout(10000){model.checkStatus()==FeatureStatus.AVAILABLE}&&supportsInstructions(model)
            if(!ready){message("Offline reading AI","The model is no longer ready. Check Offline AI in the reader menu.");return null}
            if(!foreground()||!isCurrent())return null
            val request=GenerateContentRequest.Builder(SystemInstruction(instruction),TextPart(input)).apply{
                temperature=0.1f;candidateCount=1;maxOutputTokens=maxTokens;enableThinking=false
            }.build()
            val limit=withTimeout(10000){model.getTokenLimit()}
            val counted=withTimeout(10000){model.countTokens(request).totalTokens}
            val fits=counted>0&&limit>0&&maxTokens in 1..NanoRecapPolicy.OUTPUT_TOKENS&&
                counted.toLong()+maxTokens+NanoNotePolicy.CONTEXT_RESERVE<=limit
            if(!fits){message("Offline reading AI","This input is too long for the device model. Select a shorter passage and try again.");return null}
            if(!foreground()||!isCurrent())return null
            beginProgress(title,"Gemini Nano is working on the selected text on your device.")
            val response=withTimeout(25000){model.generateContent(request)}
            endProgress()
            if(!foreground()||!isCurrent())return null
            val candidate=response.candidates.singleOrNull()
            if(candidate==null)message("Offline reading AI","No completed note was returned. No cloud fallback.")
            return candidate
        }finally{runCatching{model.close()}}
    }
    private fun done(candidate:Candidate)=candidate.finishReason==Candidate.FinishReason.STOP
    private fun noNote(){message("Offline reading AI","No completed, source-anchored note was returned. Keep reading; there was no cloud fallback.")}
    fun explain(excerpt:String,isCurrent:()->Boolean)=run{
        if(!NanoNotePolicy.validSource(excerpt)){message("Offline reading AI","Select one passage of up to 2,500 characters.");return@run}
        val c=generate(NanoNotePolicy.systemInstruction(),excerpt,NanoNotePolicy.OUTPUT_TOKENS,isCurrent,"Explaining offline")?:return@run
        val note=NanoNotePolicy.parse(excerpt,c.text,done(c),c.functionCalls.isNotEmpty())
        if(!foreground()||!isCurrent())return@run
        if(note==null){noNote();return@run}
        QuietDialogs.builder(activity,paper()).setTitle("Offline margin note")
            .setMessage(note.interpretation()+"\n\nSource: “"+note.evidence()+"”\n\nLocal AI interpretation. It can be wrong or mention spoilers; the author’s text remains unchanged.")
            .setPositiveButton("Back to text",null).show()
    }
    fun compare(current:String,earlier:String,isCurrent:()->Boolean)=run{
        if(!NanoDialoguePolicy.canCompare(current,earlier)){message("Offline comparison","Select shorter passages, up to 1,500 characters each.");return@run}
        val input=JSONObject().put("CURRENT",current).put("EARLIER",earlier).toString()
        val c=generate(NanoDialoguePolicy.compareInstruction(),input,NanoDialoguePolicy.OUTPUT_TOKENS,isCurrent,"Comparing two passages")?:return@run
        val note=NanoDialoguePolicy.parseComparison(current,earlier,c.text,done(c),c.functionCalls.isNotEmpty())
        if(!foreground()||!isCurrent())return@run
        if(note==null){noNote();return@run}
        QuietDialogs.builder(activity,paper()).setTitle("A possible connection")
            .setMessage(note.connection()+"\n\nCurrent: “"+note.currentQuote()+"”\n\nEarlier: “"+note.earlierQuote()+"”\n\nLocal AI interpretation, not a verified agreement or contradiction. It may be inaccurate or mention spoilers.")
            .setPositiveButton("Back to text",null).show()
    }
    fun reflect(excerpt:String,isCurrent:()->Boolean)=run{
        if(!NanoNotePolicy.validSource(excerpt)){message("Reflect on a passage","Select one passage of up to 2,500 characters.");return@run}
        val input=JSONObject().put("PASSAGE",excerpt).toString()
        val c=generate(NanoDialoguePolicy.questionInstruction(),input,NanoDialoguePolicy.OUTPUT_TOKENS,isCurrent,"Finding one question")?:return@run
        val question=NanoDialoguePolicy.parseQuestion(excerpt,c.text,done(c),c.functionCalls.isNotEmpty())
        if(!foreground()||!isCurrent())return@run
        if(question==null){noNote();return@run}
        showReflection(excerpt,question,isCurrent)
    }
    private fun showReflection(excerpt:String,question:NanoDialoguePolicy.Question,isCurrent:()->Boolean){
        if(!foreground()||!isCurrent())return
        val dialogContext=android.view.ContextThemeWrapper(activity,QuietDialogs.theme(paper()))
        val pad=(20*activity.resources.displayMetrics.density).toInt()
        val wrap=LinearLayout(dialogContext).apply{orientation=LinearLayout.VERTICAL;setPadding(pad,0,pad,0)}
        val reaction=EditText(dialogContext).apply{
            hint="Optional: your take";contentDescription="Your private reaction"
            filters=arrayOf(InputFilter.LengthFilter(NanoDialoguePolicy.REACTION_MAX))
            minLines=2;maxLines=5;inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled=false
        }
        wrap.addView(reaction,LinearLayout.LayoutParams(-1,-2))
        val dialog=QuietDialogs.builder(activity,paper()).setTitle("A moment to think")
            .setMessage(question.question()+"\n\nNo right answer required. Think about it, or write a reaction and ask the device model to respond. Quiet Read does not save your response.")
            .setView(wrap)
            .setPositiveButton("Respond to my take"){_,_->
                val answer=reaction.text.toString()
                if(isCurrent()&&NanoDialoguePolicy.validReaction(answer))feedback(excerpt,question.question(),answer,isCurrent)
            }
            .setNeutralButton("Reread source"){_,_->
                if(isCurrent())message("Source passage",question.evidence())
            }.setNegativeButton("Back to text",null).create()
        dialog.show()
        val send=dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);send.isEnabled=false
        reaction.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){send.isEnabled=NanoDialoguePolicy.validReaction(s?.toString())}
            override fun afterTextChanged(s:Editable?){}
        })
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    }
    private fun feedback(excerpt:String,question:String,reaction:String,isCurrent:()->Boolean)=run{
        if(!NanoNotePolicy.validSource(excerpt)||!NanoDialoguePolicy.validReaction(reaction)||question.length>280)return@run
        val input=JSONObject().put("PASSAGE",excerpt).put("QUESTION",question).put("REACTION",reaction).toString()
        val c=generate(NanoDialoguePolicy.feedbackInstruction(),input,NanoDialoguePolicy.OUTPUT_TOKENS,isCurrent,"Thinking with you")?:return@run
        val note=NanoDialoguePolicy.parseFeedback(excerpt,reaction,c.text,done(c),c.functionCalls.isNotEmpty())
        if(!foreground()||!isCurrent())return@run
        if(note==null){noNote();return@run}
        QuietDialogs.builder(activity,paper()).setTitle("One thought in return")
            .setMessage(note.interpretation()+"\n\nSource: “"+note.evidence()+"”\n\nLocal AI interpretation, not a grade. Quiet Read does not save your response.")
            .setPositiveButton("Back to text",null).show()
    }
    fun recap(sources:List<String>,isCurrent:()->Boolean)=run{
        if(!NanoRecapPolicy.valid(sources)){message("Earlier context","An offline recap needs two or three short, verified earlier passages.");return@run}
        val data=JSONObject()
        sources.forEachIndexed{i,s->data.put("S"+(i+1),s)}
        val c=generate(NanoRecapPolicy.instruction(),data.toString(),NanoRecapPolicy.OUTPUT_TOKENS,isCurrent,"Recapping earlier passages")?:return@run
        val lines=NanoRecapPolicy.parse(sources,c.text,done(c),c.functionCalls.isNotEmpty())
        if(!foreground()||!isCurrent())return@run
        if(lines.size!=sources.size){noNote();return@run}
        QuietDialogs.builder(activity,paper()).setTitle("A brief recap of earlier passages")
            .setMessage(lines.joinToString("\n\n"){it.recap()+"\nSource “"+it.quote()+"”"}+
                "\n\nLocal AI interpretation, not a complete summary or proof that you read it. It may be inaccurate or mention spoilers.")
            .setPositiveButton("Continue reading",null).show()
    }
    fun onStop(){active?.cancel();endProgress()}
    fun close(){closed=true;onStop()}
}
