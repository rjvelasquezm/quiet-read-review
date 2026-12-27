package com.quietpixel.readiumlab

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.TtsEngineProvider
import org.readium.r2.navigator.preferences.PreferencesEditor
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Error
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Try
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalReadiumApi::class)
data class LocalPreferences(override val language: Language? = null,
                            val speed: Float? = null, val speaker:Int?=null, val forceLanguage:Boolean?=null,val backend:LocalBackend?=null) : TtsEngine.Preferences<LocalPreferences> {
    override fun plus(other: LocalPreferences) =
        LocalPreferences(if(other.forceLanguage==false)null else other.language ?: language, other.speed ?: speed,other.speaker?:speaker,other.forceLanguage?:forceLanguage,other.backend?:backend)
}

@OptIn(ExperimentalReadiumApi::class)
data class LocalSettings(override val language: Language?,
                         val speed: Float,
                         override val overrideContentLanguage: Boolean = false,val speaker:Int=0,val backend:LocalBackend=LocalBackend.BUNDLED) : TtsEngine.Settings

@OptIn(ExperimentalReadiumApi::class)
data class LocalVoice(override val language: Language) : TtsEngine.Voice

@OptIn(ExperimentalReadiumApi::class)
data class LocalError(override val message: String,
                      override val cause: Error? = null) : TtsEngine.Error

@OptIn(ExperimentalReadiumApi::class)
class LocalEditor(initial: LocalPreferences) : PreferencesEditor<LocalPreferences> {
    override var preferences = initial
        private set
    override fun clear() { preferences = LocalPreferences() }
}

@OptIn(ExperimentalReadiumApi::class)
internal class LocalNeuralProvider(private val context: Context, private val permitAudio: () -> Boolean, private val onCompleted:(String)->Unit={}, private val pageStart:PageSpeechBoundary?=null, private val visibleBoundaries:List<PageSpeechBoundary> = emptyList(),private val contextCache:ContextAudioCache?=null,private val bookId:String?=null,private val warmVoice:SerializedNarrationResource<SupertonicNarrator>?=null,private val alignment:AsyncSpeechAlignment?=null) :
    TtsEngineProvider<LocalSettings, LocalPreferences, LocalEditor, LocalError, LocalVoice> {
    internal var engine:LocalNeuralEngine?=null
        private set
    override suspend fun createEngine(publication: Publication, initialPreferences: LocalPreferences):
        Try<LocalNeuralEngine, Error> =
        Try.success(LocalNeuralEngine(context.applicationContext, initialPreferences, permitAudio,onCompleted, initialPage=pageStart,initialBoundaries=visibleBoundaries,contextCache=contextCache,cacheBookId=bookId,warmVoice=warmVoice,alignment=alignment,outputFactory=LocalPcmOutputDiagnostics.factory(bookId),declaredBookLanguage=publication.metadata.languages.firstOrNull()?.let{runCatching{Language(it).locale.language}.getOrNull()}).also{engine=it})
    override fun createPreferencesEditor(publication: Publication, initialPreferences: LocalPreferences) =
        LocalEditor(initialPreferences)
    override fun createEmptyPreferences() = LocalPreferences()
    override fun getPlaybackParameters(settings: LocalSettings) = PlaybackParameters(settings.speed, 1f)
    override fun updatePlaybackParameters(previousPreferences: LocalPreferences, playbackParameters: PlaybackParameters) =
        previousPreferences.copy(speed = playbackParameters.speed.coerceIn(0.7f, 1.6f))
    override fun mapEngineError(error: LocalError) =
        PlaybackException(error.message, null, PlaybackException.ERROR_CODE_UNSPECIFIED)
}

/** Worker-only synthesis port. Production uses the bundled or explicitly selected
 * installed offline voice; tests may supply deterministic clips. */
internal fun interface LocalClipSynthesis{
    fun synthesize(text:String,language:String,speed:Float,speaker:Int,backend:LocalBackend,canceled:AtomicBoolean):SupertonicNarrator.Clip?
}

/**
 * Direct offline neural Readium engine. One worker owns JNI, one main-looper owner of
 * queues/AudioTrack/callbacks. Service owns audio focus, Readium adapter owns noisy events.
 * Sentence/phrase ranges are emitted ON PLAYBACK HEAD MOVEMENT; never during synthesis.
 * No word-level alignment is invented. A resumed utterance starts from its last heard source range.
 */
@OptIn(ExperimentalReadiumApi::class)
class LocalNeuralEngine internal constructor(private val context: Context, initial: LocalPreferences,
    private val permitAudio: () -> Boolean, private val onCompleted:(String)->Unit={},
    private val synthesisPort:LocalClipSynthesis?=null,
    private val outputFactory:LocalPcmOutputFactory=AndroidPcmOutputFactory,
    private val worker:ExecutorService=Executors.newSingleThreadExecutor(),
    private val lookaheadDepth:Int=2, private val contextualSpeech:Boolean=synthesisPort==null, initialPage:PageSpeechBoundary?=null,initialBoundaries:List<PageSpeechBoundary> = emptyList(),private val contextCache:ContextAudioCache?=null,private val cacheBookId:String?=null,private val warmVoice:SerializedNarrationResource<SupertonicNarrator>?=null,private val alignment:AsyncSpeechAlignment?=null,private val outputInitWorker:ExecutorService?=if(synthesisPort==null)Executors.newSingleThreadExecutor()else null,private val declaredBookLanguage:String?=initial.language?.locale?.language) :
    TtsEngine<LocalSettings, LocalPreferences, LocalError, LocalVoice> {
    private val main = Handler(Looper.getMainLooper())
    // Separate from main.removeCallbacksAndMessages() so an output created
    // concurrently with teardown always gets reclaimed by its completion.
    private val outputCompletion = Handler(Looper.getMainLooper())
    private var narrator: SupertonicNarrator? = null // worker only
    private var deviceVoice:DeviceOfflineVoice?=null // worker only
    private var listener: TtsEngine.Listener<LocalError>? = null
    private val settingFlow = MutableStateFlow(resolve(initial))
    override val settings: StateFlow<LocalSettings> get() = settingFlow
    override val voices = setOf(LocalVoice(Language("en")), LocalVoice(Language("es")))
    private val pending = ArrayDeque<Request>()
    private var active: Request? = null
    private var audio: LocalPcmOutput? = null
    private var audioRate=0
    private var streamBase=0L
    private var clipPlaying=false
    private var idleReleaseEpoch=0L
    private data class Staged(val request:Request,val index:Int,val clip:SupertonicNarrator.Clip,val pump:PcmStreamPump)
    private var staged:Staged?=null
    private var closed = false
    // Capture command generation at invocation, not delayed handler execution. Old cancellation
    // cannot flush a new request that has been accepted on the UI thread.
    private val generation = AtomicLong(0)
    private val closing = AtomicBoolean(false)
    // One exact RAM-only forecast, owned by the existing serial synthesis worker.
    // A forecast never invokes callbacks, writes evidence or starts a track.
    private data class ForecastKey(val utterance:String,val phrase:String,val language:String,val speed:Float,
        val speaker:Int,val backend:LocalBackend,val generation:Long)
    private var warmed:Pair<ForecastKey,SupertonicNarrator.Clip>?=null // worker only
    private var pageBoundaries=initialBoundaries.toList()
    private var seekPage=initialPage
    private var seekSkips=0
    private var seekScannedChars=0L
    private var seekStartedAt=0L
    private var initialForecast:Pair<String,ForecastKey>?=null
    // Readium cancels and re-issues its utterance on Pause/Play, with a
    // different request ID. Retain only the last physically observed range.
    private data class HeardResume(val text:String,val language:String,val offset:Int)
    private var heardResume:HeardResume?=null
    private var navigationGeneration:Long?=null
    internal fun discardResumeForNavigation()=onMain{
        heardResume=null
        navigationGeneration=active?.generation
    }
    private fun speechLanguage(config:LocalSettings,language:Language?):String?{
        val requested=(if(config.overrideContentLanguage)config.language else language?:config.language)?.locale?.language
        return if(requested !in setOf("en","es")&&config.backend==LocalBackend.BUNDLED&&declaredBookLanguage in setOf("en","es"))
            declaredBookLanguage else requested
    }
    internal fun setPageBoundaries(points:List<PageSpeechBoundary>)=onMain{pageBoundaries=points.toList()}

    private class Request(val id: TtsEngine.RequestId, val text: String,
                          val language: String, val speed: Float,val speaker:Int,val backend:LocalBackend, val segments: List<SpeechSegments.Segment>, val generation:Long, depth:Int,val completeEvidence:Boolean=true,val seekOffset:Int=0,val contextual:Boolean=false,val manualSeek:Boolean=false) {
        val canceled = AtomicBoolean(false)
        val pipeline=SegmentLookahead<SupertonicNarrator.Clip>(segments.size,depth)
        var started = false
        var heardOffset=seekOffset
        var nextForecast:ForecastKey?=null
        var forecastScheduled=false
    }
    private fun resolve(p: LocalPreferences) =
        LocalSettings(p.language ?: Language("en"), p.speed?.takeIf { it.isFinite() }?.coerceIn(0.7f,1.6f) ?: 1f,p.forceLanguage==true,p.speaker?.coerceIn(0,9)?:0,p.backend?:LocalBackend.BUNDLED)
    private fun onMain(action: () -> Unit) { if (Looper.myLooper() == main.looper) action() else main.post(action) }
    override fun submitPreferences(preferences: LocalPreferences) { onMain { settingFlow.value = resolve(preferences) } }
    override fun setListener(listener: TtsEngine.Listener<LocalError>?) { onMain { this.listener = listener } }
    override fun speak(requestId: TtsEngine.RequestId, text: String, language: Language?) {
        val ticket = generation.get()
        onMain {
            if (closed || closing.get() || ticket!=generation.get()) {
                listener?.onFlushed(requestId); return@onMain
            }
            // Whitespace and explicit ornamental scene breaks never enter the speech
            // backend or issue audible-range/comprehension evidence. Their language
            // is immaterial; keep the original publication and locators intact.
            val config = settingFlow.value
            val lang = speechLanguage(config,language)
            val target=seekPage
            val retained=heardResume
            heardResume=null
            val offset=if(target==null)retained?.takeIf{it.text==text&&it.language==lang}?.offset?:0 else PageSpeechMatch.find(text,target)
            if(offset==null){
                // The SDK may start at the containing authored paragraph instead
                // of the rendered word. Advance only bounded silent SDK requests
                // until the unique exact quote; never narrate or record the prefix.
                if(seekStartedAt==0L)seekStartedAt=SystemClock.elapsedRealtime()
                seekScannedChars+=text.length.toLong()
                // Long authored blocks may tokenize into hundreds of SDK
                // utterances. Bound actual work by cumulative input and time,
                // not the former arbitrary 32-utterance cutoff.
                if(++seekSkips>8192||seekScannedChars>2_000_000L||SystemClock.elapsedRealtime()-seekStartedAt>8000L){
                    seekPage=null;listener?.onError(requestId,LocalError("Could not locate this page's exact first word."))
                }else listener?.onDone(requestId)
                return@onMain
            }
            if(target!=null){seekPage=null;seekScannedChars=0;seekStartedAt=0;Log.d("QuietNarration","manual page exact offset=$offset")}
            val useContext=contextualSpeech&&config.backend==LocalBackend.BUNDLED
            val chunks = try {
                if(useContext)SpeechSegments.contextual(text,lang?:"en",if(config.speed<.9f)200 else 300).filter{it.end()>offset}
                else PageSpeechMatch.split(text, lang ?: "en",pageBoundaries,offset)
            } catch (e: IllegalArgumentException) {
                listener?.onError(requestId, LocalError("This text cannot be safely split for narration.")); return@onMain
            }
            if (chunks.isEmpty()) { listener?.onDone(requestId); return@onMain }
            if (lang !in setOf("en","es")) {
                listener?.onError(requestId, LocalError("No offline neural voice for this language.")); return@onMain
            }
            if (pending.size >= 8) { listener?.onError(requestId, LocalError("Narration queue full.")); return@onMain }
            val request=Request(requestId,text,lang!!,config.speed,config.speaker,config.backend,chunks,ticket,lookaheadDepth,offset==0,offset,useContext,target!=null)
            initialForecast?.takeIf{it.first==text&&it.second.generation==ticket}?.let{request.nextForecast=it.second;initialForecast=null}
            pending.add(request)
            startNext()
        }
    }
    private fun startNext() {
        if (active != null || closed) return
        val r = pending.poll() ?: return
        if(r.generation!=generation.get() || closing.get()) {
            listener?.onFlushed(r.id);startNext();return
        }
        active = r
        drain(r)
    }
    private fun valid(r: Request) = active === r && !closed && !closing.get() && r.generation==generation.get() && !r.canceled.get()
    private fun workerCurrent(r:Request)=!r.canceled.get()&&r.generation==generation.get()&&!closing.get()

    private fun forecastKey(next:NextNarrationPassage.Forecast,config:LocalSettings,contextual:Boolean,ticket:Long):ForecastKey?{
        val lang=speechLanguage(config,next.language)
        if(lang !in setOf("en","es"))return null
        val phrase=runCatching{(if(contextual)SpeechSegments.contextual(next.text,lang!!,if(config.speed<.9f)200 else 300)else PageSpeechMatch.split(next.text,lang!!,pageBoundaries)).firstOrNull()?.let{next.text.substring(it.start(),it.end())}}.getOrNull()?:return null
        return ForecastKey(next.text,phrase,lang!!,config.speed,config.speaker,config.backend,ticket)
    }
    /** Exact initial semantic forecast from Readium's current locator before its
     * first head event. This prepares only data; no audible callbacks or output. */
    internal fun primeInitial(current:String,next:NextNarrationPassage.Forecast,config:LocalSettings){
        onMain{
            if(closed||closing.get()||current.isBlank()||config!=settingFlow.value)return@onMain
            val key=forecastKey(next,config,contextualSpeech&&config.backend==LocalBackend.BUNDLED,generation.get())?:return@onMain
            initialForecast=current to key
            Log.d("QuietNarration","initial forecast primed")
        }
    }
    internal fun warmNext(current:String, next:NextNarrationPassage.Forecast, config:LocalSettings){
        onMain {
            val r=active
            if(r==null){primeInitial(current,next,config);return@onMain}
            if(!valid(r)||r.text!=current||config!=settingFlow.value||r.forecastScheduled)return@onMain
            r.nextForecast=forecastKey(next,config,r.contextual,r.generation)?:return@onMain
            maybeWarm(r)
        }
    }
    private fun synthesize(text:String,lang:String,speed:Float,speaker:Int,backend:LocalBackend,canceled:AtomicBoolean,markOffset:Int=0):SupertonicNarrator.Clip?{
        val clip=(if(synthesisPort!=null)synthesisPort.synthesize(text,lang,speed,speaker,backend,canceled)
        else if(backend==LocalBackend.DEVICE_OFFLINE){
            if(deviceVoice==null)deviceVoice=DeviceOfflineVoice(context)
            deviceVoice!!.synthesize(text,lang,speed,canceled)
        }else if(warmVoice!=null){
            warmVoice.use(canceled){it.speakSentence(text,lang,speaker,speed,canceled)}
        }else{
            if(narrator==null)narrator=SupertonicNarrator(context.assets)
            narrator!!.speakSentence(text,lang,speaker,speed,canceled)
        }) ?: return null
        if(canceled.get())return null
        val result=if(markOffset==0)clip else SupertonicNarrator.Clip(clip.samples,clip.sampleRate,
            clip.marks.map{m->SpeechAlignment.Mark(m.start()+markOffset,m.end()+markOffset,m.frame())})
        // Do not block the synthesis worker on any Whisper work. Marks are
        // published to this exact PCM clip, and observed only during playback.
        if(backend==LocalBackend.BUNDLED)
            alignment?.submit(text,result,lang,canceled,markOffset)
        return result
    }
    private fun maybeWarm(r:Request,beforeStart:Boolean=false,after:(()->Unit)?=null):Boolean{
        if(!valid(r)||!r.pipeline.allRemainingReady||r.forecastScheduled||(!beforeStart&&audio==null)||pending.isNotEmpty())return false
        val key=r.nextForecast?:return false
        r.forecastScheduled=true
        try{worker.execute{
            if(!workerCurrent(r))return@execute
            try{
                val started=SystemClock.elapsedRealtime()
                val cacheKey=cacheBookId?.takeIf{r.contextual}?.let{ContextAudioCache.Key(it,key.phrase,key.language,key.speed,key.speaker,key.backend)}
                val clip=cacheKey?.let{contextCache?.get(it)}?:synthesize(key.phrase,key.language,key.speed,key.speaker,key.backend,r.canceled)
                if(clip!=null&&workerCurrent(r)){
                    cacheKey?.let{contextCache?.put(it,clip)}
                    warmed=key to clip
                    Log.d("QuietNarration","boundary warm t="+SystemClock.elapsedRealtime()+" ms="+(SystemClock.elapsedRealtime()-started))
                }
            }catch(_:Exception){/* Optional forecast failure must never alter valid current playback. */}
            catch(_:LinkageError){/* Actual request uses ordinary error mapping if needed. */}
            finally{if(after!=null)main.post{if(valid(r))after()}}
        }}catch(_:RejectedExecutionException){return false}
        return true
    }

    // The owner reserves an immutable segment index, never the worker reading a mutable cursor.
    private fun requestNeeded(r:Request){
        if(!valid(r))return
        val index=r.pipeline.reserve()?:run{maybeWarm(r);return}
        val segment=r.segments[index]
        fun post(outcome:SegmentLookahead.Outcome<SupertonicNarrator.Clip>){
            main.post{
                if(valid(r)&&r.pipeline.deliver(index,outcome)){
                    drain(r)
                    // Do not idle the serial synthesizer while the current clip
                    // plays: one more bounded future clip can cover a long next phrase.
                    if(valid(r)&&audio!=null)requestNeeded(r)
                }
            }
        }
        try{
            worker.execute{
                if(!workerCurrent(r))return@execute
                try{
                    val synthStarted=SystemClock.elapsedRealtime()
                    val text=r.text.substring(segment.start(),segment.end())
                    val expected=ForecastKey(r.text,text,r.language,r.speed,r.speaker,r.backend,r.generation)
                    val cached=if(index==0)warmed?.takeIf{it.first==expected}?.second else null
                    if(index==0)warmed=null // a different actual request discards all stale prediction data.
                    if(cached!=null)Log.d("QuietNarration","boundary hit t="+SystemClock.elapsedRealtime())
                    val cacheKey=cacheBookId?.takeIf{r.contextual}?.let{ContextAudioCache.Key(it,text,r.language,r.speed,r.speaker,r.backend)}
                    val saved=cacheKey?.let{contextCache?.get(it)}
                    if(saved!=null)Log.d("QuietNarration","context cache hit t="+SystemClock.elapsedRealtime())
                    val relative=if(r.contextual&&index==0)maxOf(0,r.seekOffset-segment.start())else 0
                    var clip=cached?:saved
                    if(relative>0){
                        // Cached original context preserves its intonation. On a
                        // fresh explicit seek, do not synthesize (then discard)
                        // the unheard prefix before producing the selected words.
                        val contextual=clip?.fromWord(SpeechAlignment.spokenOffset(text,relative))
                        clip=if(contextual!=null){
                            Log.d("QuietNarration","contextual seek t="+SystemClock.elapsedRealtime()+" exactFrame=true")
                            contextual
                        }else{
                            val suffix=synthesize(text.substring(relative),r.language,r.speed,r.speaker,r.backend,r.canceled,relative)
                            Log.d("QuietNarration","direct exact suffix t="+SystemClock.elapsedRealtime())
                            suffix
                        }
                    }else{
                        clip=clip?:synthesize(text,r.language,r.speed,r.speaker,r.backend,r.canceled)
                        if(clip!=null&&workerCurrent(r))cacheKey?.let{contextCache?.put(it,clip!!)}
                    }
                    if(workerCurrent(r)){
                        Log.d("QuietNarration","synth t="+SystemClock.elapsedRealtime()+" segment=$index ms="+(SystemClock.elapsedRealtime()-synthStarted)+" frames="+(clip?.samples?.size?:0))
                        if(clip==null)post(SegmentLookahead.Outcome.Failed("Offline narration returned no audio."))
                        else post(SegmentLookahead.Outcome.Ready(clip))
                    }
                }catch(e:Exception){
                    val kind=if(r.backend==LocalBackend.DEVICE_OFFLINE)e.message?.takeIf{it.startsWith("Device voice")||it.startsWith("Device offline")||it.startsWith("No installed")||it.startsWith("No exclusively")||it.startsWith("Device TTS")||it.startsWith("Could not select")}?: "Device offline voice failed. Choose bundled voice in settings."
                        else if(e is IllegalStateException&&e.message?.startsWith("Generated audio rate")==true)
                            "The offline voice returned an unexpected sample rate."
                        else "Local neural synthesis failed ("+e.javaClass.simpleName+")."
                    if(workerCurrent(r))post(SegmentLookahead.Outcome.Failed(kind))
                }catch(e:LinkageError){
                    if(workerCurrent(r))post(SegmentLookahead.Outcome.Failed("Local neural runtime is unavailable."))
                }
            }
        }catch(e:RejectedExecutionException){
            post(SegmentLookahead.Outcome.Failed("Offline narration worker unavailable."))
        }
    }

    /** A synthesis result for the future is held, not started, until the previous
     * track's real playback head reaches its end. At most two future clips may wait. */
    private fun drain(r:Request){
        if(!valid(r)||clipPlaying)return
        if(r.pipeline.complete){finish(r);return}
        val next=r.pipeline.takeCurrent()
        if(next==null){requestNeeded(r);return}
        when(val outcome=next.outcome){
            is SegmentLookahead.Outcome.Ready->{
                // Never hold real available audio waiting for a speculative
                // future paragraph. The first clip sounds as soon as it is ready.
                play(r,next.index,outcome.clip)
            }
            is SegmentLookahead.Outcome.Failed->fail(r,outcome.reason)
        }
    }

    private fun play(r: Request,index:Int,clip:SupertonicNarrator.Clip,prepared:LocalPcmOutput?=null) {
        if(!valid(r)||!r.pipeline.isPlaying(index)){
            prepared?.let{runCatching{it.release()}};return
        }
        if(!permitAudio()){
            prepared?.let{runCatching{it.release()}}
            fail(r,"Audio focus unavailable; no sound was played.");return
        }
        val s=r.segments[index]
        if(audio!=null&&audioRate!=clip.sampleRate)releaseTrack()
        // Android AudioTrack construction may block on a cold device/route.
        // Never run that construction on the UI/transport owner or synthesis
        // worker. Cancellation is checked again on completion before play().
        if(audio==null&&prepared==null&&outputInitWorker!=null){
            clipPlaying=true
            try{outputInitWorker.execute{
                if(!workerCurrent(r))return@execute
                val result=runCatching{outputFactory.create(clip.sampleRate)}
                val newOutput=result.getOrNull()
                if(!workerCurrent(r)){
                    newOutput?.let{runCatching{it.release()}};return@execute
                }
                val posted=outputCompletion.post{
                    if(!valid(r)||!r.pipeline.isPlaying(index)){
                        newOutput?.let{runCatching{it.release()}};return@post
                    }
                    clipPlaying=false
                    if(newOutput==null){
                        val error=result.exceptionOrNull()
                        fail(r,if(error is Exception)outputError(error)else "Local audio initialization failed.")
                    }else play(r,index,clip,newOutput)
                }
                if(!posted)newOutput?.let{runCatching{it.release()}}
            }}catch(_:RejectedExecutionException){clipPlaying=false;fail(r,"Audio output worker unavailable.")}
            return
        }
        try {
            // Continuous mono stream: keep the same AudioTrack across consecutive
            // compatible clips, queue actual ready successor PCM before the current
            // boundary, and advance logical ranges only on the physical head.
            ++idleReleaseEpoch
            val newTrack=audio==null
            val track=audio?:(prepared?:outputFactory.create(clip.sampleRate)).also{audio=it;audioRate=clip.sampleRate;streamBase=0L}
            val base=streamBase
            Log.d("QuietNarration","stream "+(if(newTrack)"create" else "reuse")+" t="+SystemClock.elapsedRealtime()+" base="+base)
            val prewritten=staged?.takeIf{it.request===r&&it.index==index&&it.clip===clip}
            val pump=prewritten?.pump?:PcmStreamPump(clip.samples,maxOf(1,clip.sampleRate/10))
            staged=null;clipPlaying=true
            if(newTrack)track.fitShortClip(clip.samples.size)
            val sink=PcmStreamPump.Sink{data,offset,count->track.write(data,offset,count)}
            check(permitAudio()){"Audio focus was revoked."}
            pump.fill(sink,12)
            check(permitAudio()){"Audio focus was revoked."}
            if(!track.playing)track.play()
            check(track.playing){"Android did not start the stream."}
            fun stageFollowing(){
                if(pump.queued()!=pump.total())return
                if(staged==null){
                    val next=r.pipeline.followingReady()?:return
                    val ready=next.outcome as? SegmentLookahead.Outcome.Ready?:return
                    if(ready.clip.sampleRate!=clip.sampleRate)return
                    staged=Staged(r,next.index,ready.clip,PcmStreamPump(ready.clip.samples,maxOf(1,ready.clip.sampleRate/10)))
                    Log.d("QuietNarration","stream stage t="+SystemClock.elapsedRealtime()+" segment="+next.index)
                }
                staged?.pump?.fill(sink,12)
            }
            val deadline = SystemClock.elapsedRealtime() + clip.samples.size*1000L/clip.sampleRate + 15000L
            val playStarted=SystemClock.elapsedRealtime()
            val underrunsStart=track.underruns
            var lastProgress=playStarted
            var rangeEmitted=false
            var lastRangeStart=-1
            var lastPoints:List<PageSpeechBoundary>?=null
            var lastMarks:List<SpeechAlignment.Mark>?=null
            var alignedEvents:List<AlignedSpeechRanges.Event> = emptyList()
            val clipStart=if(index==0)maxOf(s.start(),r.seekOffset) else s.start()
            fun stillCurrent()=valid(r)&&audio===track&&r.pipeline.isPlaying(index)
            fun observe() {
                if(!stillCurrent())return
                if(!permitAudio()){fail(r,"Audio focus lost.");return}
                try {
                    val global=track.head
                    // Head is absolute and can already cross a queued boundary.
                    // Never report the next range until its actual frames play.
                    val relative=global-base
                    check(relative>=0&&relative<=pump.queued().toLong()+(staged?.pump?.queued()?:0)){"Android playback position became invalid."}
                    val frames=minOf(relative,pump.total().toLong())
                    if(newTrack&&frames==0L)track.fitShortClip(clip.samples.size)
                    val previous=pump.observedFrames()
                    val finished=pump.observe(frames)
                    if(frames>previous)lastProgress=SystemClock.elapsedRealtime()
                    if(frames>0&&!r.started){
                        r.started=true
                        listener?.onStart(r.id)
                    }
                    // A listener can synchronously stop/seek; do not emit an old range.
                    if(!stillCurrent())return
                    if(frames>0){
                        if(!rangeEmitted){
                            rangeEmitted=true
                            Log.d("QuietNarration","first t="+SystemClock.elapsedRealtime()+" segment=$index ms="+(SystemClock.elapsedRealtime()-playStarted)+" queued="+pump.queued())
                        }
                        val marks=clip.marks
                        if(r.contextual&&marks.isNotEmpty()&&(lastPoints!==pageBoundaries||lastMarks!==marks)){
                            lastPoints=pageBoundaries;lastMarks=marks
                            alignedEvents=AlignedSpeechRanges.events(r.text,s,marks,pageBoundaries,clipStart)
                            val matched=pageBoundaries.mapNotNull{b->PageSpeechMatch.find(r.text,b)?.let{b.page to it}}
                            Log.d("QuietNarration","page alignment points="+pageBoundaries.map{it.page}+" matched="+matched+" mapped="+alignedEvents.mapNotNull{it.page?.let{p->p to it.start}})
                        }
                        val due=alignedEvents.filter{it.frame<frames&&it.start>lastRangeStart}
                        val event=due.lastOrNull{it.page!=null}?:due.lastOrNull()
                        if(event!=null){
                            lastRangeStart=event.start
                            r.heardOffset=maxOf(r.heardOffset,event.start)
                            event.page?.let{Log.d("QuietNarration","page boundary t="+SystemClock.elapsedRealtime()+" page="+it+" frame="+event.frame+" observed="+frames)}
                            listener?.onRange(r.id,event.start until event.end)
                        }else if(lastRangeStart<0&&(alignedEvents.isEmpty()||r.seekOffset==0&&alignedEvents.first().start>clipStart)){
                            lastRangeStart=clipStart
                            r.heardOffset=maxOf(r.heardOffset,clipStart)
                            pageBoundaries.firstOrNull{PageSpeechMatch.find(r.text,it)==clipStart}?.let{Log.d("QuietNarration","page boundary t="+SystemClock.elapsedRealtime()+" page="+it.page+" coarse=true")}
                            listener?.onRange(r.id,clipStart until (alignedEvents.firstOrNull()?.start?.takeIf{it>clipStart}?:s.end()))
                        }
                    }
                    if(!stillCurrent())return
                    if(finished){
                        Log.d("QuietNarration","done t="+SystemClock.elapsedRealtime()+" segment=$index ms="+(SystemClock.elapsedRealtime()-playStarted)+" underruns="+(track.underruns-underrunsStart))
                        check(r.pipeline.playbackCompleted(index)){"Android playback order became invalid."}
                        streamBase=base+pump.total()
                        clipPlaying=false
                        drain(r)
                    }else{
                        val now=SystemClock.elapsedRealtime()
                        if(now>deadline||now-lastProgress>10000L){
                            Log.d("QuietNarration","stall t="+SystemClock.elapsedRealtime()+" segment=$index head="+frames+" queued="+pump.queued()+" underruns="+(track.underruns-underrunsStart))
                            fail(r,"Android audio stream stalled.");return
                        }
                        pump.fill(sink,12)
                        stageFollowing()
                        main.postDelayed({observe()},10L)
                    }
                }catch(e:Exception){if(valid(r))fail(r,outputError(e))}
            }
            // Once the track has started, overlap bounded future segments on the same serial worker.
            // No onStart, onRange or evidence is attached to that synthesis.
            if(stillCurrent())requestNeeded(r)
            observe()
        } catch(e:Exception){if(valid(r))fail(r,outputError(e))}
    }
    private fun outputError(e:Exception):String{
        val detail=e.message?.takeIf{it.startsWith("Android ")||it=="Audio focus was revoked."}
        return detail?:"Local audio output failed ("+e.javaClass.simpleName+")."
    }
    private fun releaseTrack() {
        val old = audio
        audio = null
        audioRate=0;streamBase=0;clipPlaying=false;staged=null;++idleReleaseEpoch
        if (old != null) {
            runCatching { old.pause() } // immediate sound stop
            if(outputInitWorker!=null){
                try{outputInitWorker.execute{runCatching{old.release()}}}
                catch(_:RejectedExecutionException){runCatching{old.release()}}
            }else runCatching { old.release() }
        }
    }
    private fun finish(r: Request) {
        if (!valid(r)) return
        // Every segment has reached its physical playback-head end. Empty/flushed/interrupted
        // requests never pass this proof. The observer cannot affect the narration callback.
        val proof=PlaybackEvidenceGate.completedAll(r.started,r.segments.size,r.pipeline.completed,r.canceled.get(),valid(r))
        active = null
        r.pipeline.cancel()
        if(proof&&r.completeEvidence)runCatching{onCompleted(r.text)}
        listener?.onDone(r.id)
        startNext()
        // Keep the empty stream briefly for Readium's immediately following actual
        // request. No invented PCM or callback; a long idle releases resources.
        if(active==null&&audio!=null){
            val epoch=++idleReleaseEpoch
            main.postDelayed({if(epoch==idleReleaseEpoch&&active==null&&!clipPlaying)releaseTrack()},1000L)
        }
    }
    private fun fail(r: Request, reason: String) {
        if (!valid(r)) return
        active = null
        r.canceled.set(true)
        r.pipeline.cancel()
        releaseTrack()
        val flushed = pending.toList()
        pending.clear()
        flushed.forEach{it.canceled.set(true);it.pipeline.cancel()}
        listener?.onError(r.id,LocalError(reason))
        flushed.forEach { listener?.onFlushed(it.id) }
    }
    private fun clear(before: Long) {
        if(initialForecast?.second?.generation?.let{it<before}==true)initialForecast=null
        // Snapshot then clear before callbacks: reentrant stop cannot cancel a future request.
        val old = active?.takeIf { it.generation<before }
        if(old!=null) {
            if(!closing.get()&&navigationGeneration!=old.generation)
                heardResume=HeardResume(old.text,old.language,old.heardOffset)
            else heardResume=null
            navigationGeneration=null
            active = null; old.canceled.set(true);old.pipeline.cancel()
        }
        val flushed = pending.filter { it.generation<before }
        pending.removeAll(flushed.toSet())
        flushed.forEach { it.canceled.set(true);it.pipeline.cancel() }
        if(old!=null||active==null) releaseTrack()
        if (old != null) {
            if (old.started) listener?.onInterrupted(old.id) else listener?.onFlushed(old.id)
        }
        flushed.forEach { listener?.onFlushed(it.id) }
        if(!closing.get()) startNext()
    }
    override fun stop() {
        val cutoff=generation.incrementAndGet()
        onMain { clear(cutoff) }
    }
    override fun close() {
        if(!closing.compareAndSet(false,true)) return
        generation.incrementAndGet()
        onMain {
            if (closed) return@onMain
            closed = true
            heardResume=null
            clear(Long.MAX_VALUE)
            listener = null
            main.removeCallbacksAndMessages(null)
            worker.execute { warmed=null;narrator?.close(); narrator = null;deviceVoice?.close();deviceVoice=null }
            worker.shutdown()
            outputInitWorker?.shutdown()
        }
    }
}
