package com.quietpixel.readiumlab

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Explicitly selected system TTS fallback. Never calls speak(), never requests a download,
 * and does not pass passage text to a network-required, missing, or untrusted third-party voice.
 * Device output is captured into a private temporary WAVE file; the existing owned PCM
 * playback/focus/cancellation path remains the only source of audiobook progress. */
internal class DeviceOfflineVoice(private val context:Context):AutoCloseable{
    companion object{
        fun eligible(voice:Voice,language:String):Boolean{
            val features=voice.features.orEmpty()
            return voice.locale.language==language&&!voice.isNetworkConnectionRequired&&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features&&
                TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS !in features
        }
        fun choose(voices:Set<Voice>,language:String):Voice?=voices.filter{eligible(it,language)}
            .sortedWith(compareByDescending<Voice>{it.quality}.thenBy{it.latency}.thenBy{it.name}).firstOrNull()
    }
    private var engine:TextToSpeech?=null
    private fun waitFor(latch:CountDownLatch,canceled:AtomicBoolean,timeout:Long,file:File?=null):Boolean{
        val deadline=SystemClock.elapsedRealtime()+timeout
        while(!canceled.get()&&SystemClock.elapsedRealtime()<deadline){
            if(file!=null&&file.length()>DeviceWave.MAX_BYTES)error("Device voice output exceeded the size limit.")
            if(latch.await(50,TimeUnit.MILLISECONDS))return !canceled.get()
        }
        return false
    }
    private fun open(canceled:AtomicBoolean):TextToSpeech?{
        engine?.let{return it}
        if(canceled.get())return null
        val pm=context.packageManager
        val services=pm.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE),PackageManager.ResolveInfoFlags.of(0))
        val apps=services.mapNotNull{it.serviceInfo?.applicationInfo}.distinctBy{it.packageName}
        // The public TTS constructor can internally fall back if a requested engine is unavailable.
        // Refuse to initiate any text request if an enabled non-system TTS engine could be selected.
        check(apps.isNotEmpty()&&apps.all{it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0}){
            "No exclusively system-provided device TTS service is available. Choose bundled neural narration."
        }
        val selected=apps.firstOrNull{it.packageName=="com.google.android.tts"}?:apps.sortedBy{it.packageName}.first()
        val latch=CountDownLatch(1);val result=AtomicInteger(TextToSpeech.ERROR)
        val local=TextToSpeech(context,{status->result.set(status);latch.countDown()},selected.packageName)
        try{
            val ready=waitFor(latch,canceled,12_000)
            if(canceled.get()){local.shutdown();return null}
            check(ready&&result.get()==TextToSpeech.SUCCESS){"Device offline voice did not initialize."}
            // Independently recheck the reported default package is also an authorized system engine.
            check(local.defaultEngine in apps.map{it.packageName}){"Device TTS engine could not be verified."}
            engine=local
            return local
        }catch(e:Exception){local.shutdown();throw e}
    }
    fun synthesize(text:String,language:String,rate:Float,canceled:AtomicBoolean):SupertonicNarrator.Clip?{
        require(text.isNotBlank()&&text.length<=500&&rate.isFinite()&&rate in .7f..1.6f)
        val tts=open(canceled)?:return null
        val voice=choose(tts.voices.orEmpty(),language)?:error("No installed, non-network-required device voice for this language. Choose bundled neural narration.")
        check(tts.setVoice(voice)==TextToSpeech.SUCCESS&&tts.voice?.let{it.name==voice.name&&eligible(it,language)}==true){
            "Could not select the confirmed device offline voice."
        }
        check(tts.setSpeechRate(rate)==TextToSpeech.SUCCESS){"Device voice could not set narration speed."}
        if(canceled.get())return null
        val file=File.createTempFile("quiet-device-",".wav",context.cacheDir)
        val id=UUID.randomUUID().toString()
        val result=AtomicInteger(TextToSpeech.ERROR);val latch=CountDownLatch(1)
        val listener=object:UtteranceProgressListener(){
            override fun onStart(utteranceId:String){}
            override fun onDone(utteranceId:String){if(utteranceId==id){result.set(TextToSpeech.SUCCESS);latch.countDown()}}
            @Deprecated("Platform callback") override fun onError(utteranceId:String){if(utteranceId==id){result.set(TextToSpeech.ERROR);latch.countDown()}}
            override fun onError(utteranceId:String,errorCode:Int){onError(utteranceId)}
            override fun onStop(utteranceId:String,interrupted:Boolean){onError(utteranceId)}
        }
        try{
            check(tts.setOnUtteranceProgressListener(listener)==TextToSpeech.SUCCESS){"Device voice listener unavailable."}
            val params=Bundle().apply{putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS,"true")}
            check(tts.synthesizeToFile(text,params,file,id)==TextToSpeech.SUCCESS){"Device offline synthesis could not start."}
            val completed=waitFor(latch,canceled,30_000,file)
            if(canceled.get())return null
            check(completed&&result.get()==TextToSpeech.SUCCESS){"Device offline synthesis failed or timed out."}
            check(tts.voice?.let{it.name==voice.name&&eligible(it,language)}==true){"Device changed to an unverified voice."}
            val bytes=file.inputStream().use{it.readNBytes(DeviceWave.MAX_BYTES+1)}
            return DeviceWave.decode(bytes)
        }finally{
            runCatching{tts.stop()};runCatching{tts.setOnUtteranceProgressListener(null)}
            file.delete()
        }
    }
    override fun close(){engine?.let{runCatching{it.stop()};runCatching{it.shutdown()}};engine=null}
}
