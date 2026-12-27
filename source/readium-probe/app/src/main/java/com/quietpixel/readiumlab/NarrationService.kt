package com.quietpixel.readiumlab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.media.AudioManager
import android.media.AudioFocusRequest
import android.media.AudioAttributes as PlatformAudioAttributes
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse

/** Service is the one and only owner of audio, session and actual audible cursor.
 * The visual Activity binds/unbinds without owning or closing the playback stream.
 * No auto-resume after process death; only explicit user play starts narration.
 */
@OptIn(ExperimentalReadiumApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
class NarrationService : MediaSessionService(), TtsNavigator.Listener {
    enum class Phase { IDLE, PREPARING, PLAYING, PAUSED, ENDED, ERROR }
    data class ViewState(val phase:Phase=Phase.IDLE,val bookId:String?=null,val anchor:Locator?=null,
                         val audible:Locator?=null,val utterance:String="",val detail:String="",val sleepDeadline:Long?=null)
    private val mutable=MutableStateFlow(ViewState())
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var voice:TtsNavigator<LocalSettings,LocalPreferences,LocalError,LocalVoice>?=null
    private var book:Publication?=null
    private var provider:LocalNeuralProvider?=null
    private val contextCache=ContextAudioCache()
    private val warmVoice=lazy{SerializedNarrationResource(create={SupertonicNarrator(applicationContext.assets)})}
    private val timing=lazy{AsyncSpeechAlignment{LocalSpeechAligner(applicationContext.assets)}}
    private var pendingManual:PageSpeechBoundary?=null
    private var prewarmJob:Job?=null
    private var prewarmCancel:java.util.concurrent.atomic.AtomicBoolean?=null
    private var visiblePoints:List<PageSpeechBoundary> = emptyList()
    private var pointsBook:String?=null
    private var cursorTicket:CursorAuthority.Ticket?=null
    private var session:MediaSession?=null
    private var preparation:Job?=null
    private var locations:Job?=null
    private var narrationRecorder:CompletedNarrationRecorder?=null
    private var playback:Job?=null
    private var wakeJob:Job?=null
    private val sleep= NarrationSleep()
    private var sleepJob:Job?=null
    // A viewport move is asynchronous; a stale resume=true captured by the
    // UI must not restart narration after the timer or explicit Pause.
    private var frozenViewportBook:String?=null
    private var suppressViewportResume=false
    private var wakeLock:PowerManager.WakeLock?=null
    private var lastAudibleSignal=0L
    private val route=EditionRoute()
    private var destroyed=false
    private val focusLease=AudioFocusLease()
    private var focusRequest:AudioFocusRequest?=null
    private var noisyRegistered=false
    private val noisyReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY&&noisyRegistered)
                interruptPlayback("Audio output changed. Press Play to resume.")
        }
    }
    private val port=Port()

    inner class Port : Binder() {
        val state:StateFlow<ViewState> get()=mutable
        /** UI calls while in foreground and only in response to direct user interaction. */
        fun start(bookId:String,anchor:Locator) {pendingManual=null;startFrom(bookId,anchor)}
        /** Explicit Listen is owned by the measured viewport, never the stored
         * audible cursor. Page 0 can begin in the middle of a paragraph. */
        internal fun startAtVisible(bookId:String,anchor:Locator,point:PageSpeechBoundary,points:List<PageSpeechBoundary>){
            pointsBook=bookId;visiblePoints=points.toList();pendingManual=null
            startFrom(bookId,anchor,point)
        }
        /** Load only voice model weights while user reads a book. No book text
         * is synthesized and audio focus/playback never starts. */
        internal fun prewarmVoice(){
            if(destroyed||prewarmJob?.isActive==true||warmVoice.isInitialized())return
            val config=NarrationSettings.load(applicationContext)
            if(config.backend!=LocalBackend.BUNDLED)return
            val canceled=java.util.concurrent.atomic.AtomicBoolean(false)
            prewarmCancel=canceled
            prewarmJob=scope.launch(Dispatchers.IO){
                // Load only the TTS model. Native init is not interruptible;
                // cancellation drops queued operations and never schedules Whisper.
                try{runInterruptible{warmVoice.value.use(canceled){true}}}
                catch(e:CancellationException){throw e}catch(_:Exception){}catch(_:LinkageError){}
            }
        }
        internal fun cancelVoicePrewarm(){cancelPrewarm()}
        internal fun visiblePages(bookId:String,points:List<PageSpeechBoundary>){
            pointsBook=bookId;visiblePoints=points.toList()
            if(mutable.value.bookId==bookId)provider?.engine?.setPageBoundaries(visiblePoints)
        }
        internal fun freezeForPageSeek(bookId:String){
            cancelPrewarm()
            val state=mutable.value
            if(state.bookId!=bookId)return
            // Stop the old audible owner immediately but retain book identity
            // while the real target viewport is being measured.
            // Retire the route at page commit. No late SDK location or old
            // playback callback can overwrite the selected viewport.
            if(frozenViewportBook!=bookId){frozenViewportBook=bookId;suppressViewportResume=false}
            disposeVoice(preserveSleep=true)
            mutable.value=state.copy(phase=Phase.PAUSED,detail="Moving to selected page")
        }
        internal fun restartAtPage(bookId:String,anchor:Locator,point:PageSpeechBoundary?,points:List<PageSpeechBoundary>,resume:Boolean){
            if(mutable.value.bookId!=bookId)return
            // Invalidate the entire old route before any new audio can move the view.
            pointsBook=bookId;visiblePoints=points.toList()
            pendingManual=point
            val timer=sleep.ticket(bookId)
            val expired=timer!=null&&sleep.expired(timer,bookId,SystemClock.elapsedRealtime())
            val blocked=(frozenViewportBook==bookId&&suppressViewportResume)||expired
            frozenViewportBook=null;suppressViewportResume=false
            if(expired)clearSleepTimer()
            if(resume&&!blocked){pendingManual=null;startFrom(bookId,anchor,point,preserveSleep=true)}
            else{
                val detail=if(blocked)"Sleep timer ended or narration paused. Press Play." else "At the selected page. Press Play."
                finishSession(Phase.PAUSED,detail,true,preserveSleep=true)
                FixtureStore.position(bookId,anchor)
                mutable.value=ViewState(Phase.PAUSED,bookId=bookId,anchor=anchor,detail=detail,sleepDeadline=sleep.ticket(bookId)?.deadline)
            }
        }
        fun play() = resumeFromUi()
        fun pause() = pauseNow()
        fun setSleepTimer(minutes:Int?):Boolean = changeSleepTimer(minutes)
        /** A user-selected setting never starts playback. Recreate the voice from the saved
         * audible locator only when the user presses Play. This also cancels stale synthesis. */
        fun settingsChanged(){
            if(mutable.value.phase in setOf(Phase.PREPARING,Phase.PLAYING,Phase.PAUSED)&&mutable.value.anchor!=null)
                finishSession(Phase.PAUSED,"Voice settings saved. Press Play.",true)
        }
        fun stop():Locator? {
            pendingManual=null
            val cursor=mutable.value.anchor
            finishSession(Phase.IDLE,"Silent reading",true)
            return cursor
        }
        fun previous(){lastAudibleSignal=SystemClock.elapsedRealtime();provider?.engine?.discardResumeForNavigation();voice?.skipToPreviousUtterance()}
        fun next(){lastAudibleSignal=SystemClock.elapsedRealtime();provider?.engine?.discardResumeForNavigation();voice?.skipToNextUtterance()}
        fun seek(bookId:String,anchor:Locator) {
            cancelPrewarm()
            pendingManual=null
            if(mutable.value.bookId!=bookId)return
            lastAudibleSignal=SystemClock.elapsedRealtime()
            // New navigation owns a new route, even for the same book.
            // Reusing v.go() leaves an old location flow eligible to persist.
            val restart=mutable.value.phase in setOf(Phase.PREPARING,Phase.PLAYING)
            if(restart) startFrom(bookId,anchor)
            else{
                finishSession(Phase.PAUSED,"Moved to bookmark",true)
                FixtureStore.position(bookId,anchor)
                mutable.value=ViewState(Phase.PAUSED,bookId=bookId,anchor=anchor,detail="Moved to bookmark")
            }
        }
    }

    override fun onBind(intent:Intent?):IBinder? =
        if(intent?.action==ACTION_BIND) port else super.onBind(intent)
    override fun onGetSession(controllerInfo:MediaSession.ControllerInfo):MediaSession? =
        if(controllerInfo.isTrusted||controllerInfo.packageName==packageName) session else null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==ACTION_KEEP_ALIVE){
            if(mutable.value.phase==Phase.IDLE||mutable.value.phase==Phase.ERROR||mutable.value.phase==Phase.ENDED)stopSelf(startId)
        }else{
            super.onStartCommand(intent,flags,startId)
            if(session==null&&preparation?.isActive!=true){
                // A stale notification or headset event may have used getForegroundService.
                // Satisfy foreground-start contract, immediately remove notification, never play.
                runCatching{startForeground(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
                    preparingNotification("Not playing"),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)}
                ServiceCompat.stopForeground(this,ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
    private fun notificationActivity():PendingIntent = PendingIntent.getActivity(
        this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun preparingNotification(detail:String="Preparing local narration"):Notification {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Quiet Read narration",NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Quiet Read")
            .setContentText(detail).setOnlyAlertOnce(true).setSilent(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true).setContentIntent(notificationActivity()).build()
    }
    private fun promote():Boolean {
        if(destroyed)return false
        return try {
            // Started service survives Activity unbind. Foreground promotion is initiated by
            // a visible user tap, before async publication/model loading or requesting focus.
            startService(Intent(this,NarrationService::class.java).setAction(ACTION_KEEP_ALIVE))
            startForeground(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
                preparingNotification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            true
        }catch(e:Exception){
            mutable.value=mutable.value.copy(phase=Phase.ERROR,detail="Could not start background narration: "+e.javaClass.simpleName)
            stopSelf()
            false
        }
    }
    private fun startFrom(bookId:String,anchor:Locator,pageStart:PageSpeechBoundary?=null,preserveSleep:Boolean=false) {
        if(destroyed||!bookId.matches(Regex("[a-f0-9]{64}")))return
        val retain=preserveSleep&&mutable.value.bookId==bookId
        disposeVoice(preserveSleep=retain)
        frozenViewportBook=null;suppressViewportResume=false
        contextCache.adopt(bookId)
        mutable.value=ViewState(Phase.PREPARING,bookId=bookId,anchor=anchor,detail="Preparing offline narration…",sleepDeadline=sleep.ticket(bookId)?.deadline)
        if(!promote())return
        holdWake()
        val ticket=route.begin(bookId)
        val cursor=FixtureStore.claimNarrationCursor(bookId).also{cursorTicket=it}
        FixtureStore.positionFromNarration(cursor,anchor)
        val recorder=CompletedNarrationRecorder(applicationContext,scope,bookId){route.owns(ticket)&&!destroyed}
        narrationRecorder=recorder
        preparation=scope.launch {
            var opened:Publication?=null
            var created:TtsNavigator<LocalSettings,LocalPreferences,LocalError,LocalVoice>?=null
            var adopted=false
            try {
                val publication=FixtureStore.open(applicationContext,bookId)
                opened=publication
                if(!route.owns(ticket)||destroyed)return@launch
                val provider=LocalNeuralProvider(applicationContext,permitAudio={focusLease.allowed()},onCompleted={completed->
                        val state=mutable.value
                        if(route.owns(ticket)&&state.bookId==bookId)
                            recorder.offer(completed,state.utterance,state.phase==Phase.PLAYING,state.audible)
                    },pageStart=pageStart,visibleBoundaries=if(pointsBook==bookId)visiblePoints else emptyList(),contextCache=contextCache,bookId=bookId,warmVoice=warmVoice.value,alignment=timing.value)
                val factory=TtsNavigatorFactory(application,publication,tokenizerFactory={NarrationPassageTokenizer(it)},ttsEngineProvider=provider)
                    ?: error("No text content for narration.")
                val navigator=factory.createNavigator(this@NarrationService,pageStart?.iteratorLocator(anchor)?:anchor,NarrationSettings.load(applicationContext).preferences()).getOrElse { error(it.message) }
                created=navigator
                if(!route.owns(ticket)||destroyed)return@launch
                // Readium 3.4.0's adapter ignores handleAudioFocus and treats transient WAIT as
                // continuing playback. Its setter ONLY configures its own focus manager;
                // its getter and our AudioTrack both remain USAGE_MEDIA / speech.
                // Media3 1.11.0 maps signalling to AUDIOFOCUS_NONE. Disable the adapter
                // manager, then request standard media speech focus exactly once ourselves.
                val player=navigator.asMedia3Player()
                player.setAudioAttributes(Media3AudioAttributes.Builder()
                    .setUsage(C.USAGE_VOICE_COMMUNICATION_SIGNALLING).build(),false)
                val media=MediaSession.Builder(this@NarrationService,player)
                    .setSessionActivity(notificationActivity()).setId("quiet-read-"+bookId.take(24))
                    .setCallback(object:MediaSession.Callback{
                        override fun onConnect(session:MediaSession,controller:MediaSession.ControllerInfo):MediaSession.ConnectionResult =
                            if(controller.isTrusted||controller.packageName==packageName) super.onConnect(session,controller)
                            else MediaSession.ConnectionResult.reject()
                    }).build()
                book=publication;voice=navigator;session=media;this@NarrationService.provider=provider;adopted=true
                addSession(media)
                locations=scope.launch {
                    var lastForecast:Locator?=null
                    var forecastJob:Job?=null
                    navigator.location.collect { loc ->
                        if(!route.owns(ticket)||voice!==navigator||!focusLease.allowed()||loc.range==null||loc.tokenLocator==null)return@collect
                        val actual=loc.tokenLocator!!
                        val current=loc.utteranceLocator
                        if(current!=lastForecast){
                            lastForecast=current
                            forecastJob?.cancel()
                            val config=navigator.settings.value
                            forecastJob=launch{
                                val next=try{withContext(Dispatchers.IO){NextNarrationPassage.find(publication,loc,config)}}
                                    catch(e:CancellationException){throw e}catch(_:Exception){null}
                                if(next!=null&&route.owns(ticket)&&voice===navigator&&focusLease.allowed())
                                    provider.engine?.warmNext(loc.utterance,next,config)
                            }
                        }
                        lastAudibleSignal=SystemClock.elapsedRealtime()
                        if(cursorTicket!=cursor)return@collect
                        FixtureStore.positionFromNarration(cursor,actual)
                        // anchor is now canonical cursor (requested until real
                        // audio, then actual). audible is only evidence of an
                        // observed range; never a competing saved position.
                        mutable.value=mutable.value.copy(phase=Phase.PLAYING,anchor=actual,audible=actual,utterance=loc.utterance,detail="Playing locally")
                    }
                }
                var playRequested=false
                playback=scope.launch {
                    navigator.playback.collect {
                        if(!route.owns(ticket)||voice!==navigator)return@collect
                        when {
                            it.state is TtsNavigator.State.Failure -> {
                                val failure=it.state as TtsNavigator.State.Failure
                                val reason=(failure.error as? TtsNavigator.Error.EngineError<*>)?.cause as? LocalError
                                finishSession(Phase.ERROR,reason?.message?:"This passage could not be narrated. No online fallback.",true)
                            }
                            it.state is TtsNavigator.State.Ended -> finishSession(Phase.ENDED,"End of book",true)
                            !it.playWhenReady -> {
                                // The initial observer may emit an idle player
                                // before the explicit play invocation. Do not
                                // mistake that for a media-control pause.
                                if(playRequested)finishSession(Phase.PAUSED,"Paused",true)
                            }
                            else -> {
                                if(!acquireFocus()){
                                    navigator.pause()
                                    mutable.value=mutable.value.copy(phase=Phase.PAUSED,detail="Audio focus unavailable; paused.")
                                    return@collect
                                }
                                holdWake()
                                if(mutable.value.phase!=Phase.PLAYING)
                                    mutable.value=mutable.value.copy(phase=Phase.PREPARING,detail="Preparing offline narration…")
                            }
                        }
                    }
                }
                if(acquireFocus()&&route.owns(ticket)&&voice===navigator&&focusLease.allowed()){
                    // Audible start owns priority. Forecast only after real
                    // playback begins, never block an explicit Listen.
                    playRequested=true
                    navigator.play()
                }
                else finishSession(Phase.ERROR,"Audio focus unavailable. Try again when other audio stops.",true)
            }catch(e:CancellationException){throw e}
            catch(e:Exception) {
                if(route.owns(ticket)&&!destroyed) finishSession(Phase.ERROR,e.message?:"Narration failed",true)
            }finally{if(!adopted){created?.close();opened?.close()}}
        }
    }
    private fun resumeFromUi(){
        val pendingTimer=sleep.ticket(mutable.value.bookId)
        if(pendingTimer!=null&&sleep.expired(pendingTimer,mutable.value.bookId,SystemClock.elapsedRealtime()))clearSleepTimer()
        val current=voice
        if(current!=null){
            if(!promote()){finishSession(Phase.ERROR,"Could not resume background narration.",true);return}
            if(!acquireFocus()){finishSession(Phase.ERROR,"Audio focus unavailable.",true);return}
            holdWake();current.play()
        }else{
            val id=mutable.value.bookId?:return
            val anchor=mutable.value.anchor?:FixtureStore.snapshot(id)?.locator
            if(anchor!=null){
                val page=pendingManual?:resumeBoundary(anchor)
                pendingManual=null
                startFrom(id,page?.locator(anchor)?:anchor,page,preserveSleep=true)
            }
        }
    }
    private fun resumeBoundary(anchor:Locator):PageSpeechBoundary?{
        val leading=SpokenAnchor.leading(anchor)
        val quote=leading.text.highlight?.trim()?.takeIf{it.isNotEmpty()}?:return null
        val selector=leading.locations.otherLocations["cssSelector"] as? String ?: ""
        val fromBeginning=pointsBook==mutable.value.bookId&&selector.isNotBlank()&&visiblePoints.any{it.selector==selector&&it.startFromResourceBeginning}
        return PageSpeechBoundary(0,quote,leading.text.before.orEmpty(),leading.text.after.orEmpty(),selector,startFromResourceBeginning=fromBeginning)
    }
    private fun pauseNow(){
        cancelPrewarm()
        if(mutable.value.phase==Phase.PREPARING&&voice==null){
            finishSession(Phase.PAUSED,"Paused",true); return
        }
        // Full invalidation retires any pending synthesis or late range.
        // Foreground lifecycle is independent; explicit Play recreates from
        // the canonical selected/audible cursor.
        finishSession(Phase.PAUSED,"Paused",true)
    }
    private fun changeSleepTimer(minutes:Int?):Boolean{
        if(destroyed)return false
        if(minutes==null){clearSleepTimer();return true}
        val state=mutable.value
        val id=state.bookId?:return false
        if(minutes !in NarrationSleep.minuteChoices||state.anchor==null||state.phase !in setOf(Phase.PREPARING,Phase.PLAYING,Phase.PAUSED))return false
        sleepJob?.cancel()
        val ticket=sleep.arm(id,minutes,SystemClock.elapsedRealtime())
        mutable.value=state.copy(sleepDeadline=ticket.deadline)
        sleepJob=scope.launch{
            while(isActive&&sleep.owns(ticket,mutable.value.bookId)&&!destroyed){
                val now=SystemClock.elapsedRealtime()
                if(sleep.expired(ticket,mutable.value.bookId,now)){
                    // Stop all synthesis and the foreground route at the actually audible cursor.
                    // Explicit Play is the only way to resume after this timeout.
                    sleepJob=null
                    finishSession(Phase.PAUSED,"Sleep timer ended. Press Play to resume.",true)
                    return@launch
                }
                delay((ticket.deadline-now).coerceAtLeast(1L))
            }
        }
        return true
    }
    private fun clearSleepTimer(){
        sleep.cancel();sleepJob?.cancel();sleepJob=null
        if(mutable.value.sleepDeadline!=null)mutable.value=mutable.value.copy(sleepDeadline=null)
    }
    private fun acquireFocus():Boolean {
        if(focusLease.allowed())return true
        releaseFocus()
        val token=focusLease.begin()
        val manager=getSystemService(AudioManager::class.java)
        val request=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(PlatformAudioAttributes.Builder().setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                .setContentType(PlatformAudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener({event->
                if(event<0&&focusLease.lose(token)){
                    // Any transient loss, duck request or permanent loss stops actual speech;
                    // focus gain callbacks NEVER resume playback.
                    interruptPlayback("Paused for other audio. Press Play to resume.")
                }
            },Handler(Looper.getMainLooper())).build()
        focusRequest=request
        val result=runCatching{manager.requestAudioFocus(request)}.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if(result!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){releaseFocus();return false}
        // Observe only the Android protected system output-change signal, before
        // granting permission for even the first PCM frame. Fail closed if unavailable.
        if(!registerNoisyReceiver()){releaseFocus();return false}
        val granted=focusLease.grant(token)
        if(!granted)releaseFocus()
        return granted
    }
    private fun registerNoisyReceiver():Boolean{
        if(noisyRegistered)return true
        return try{
            registerReceiver(noisyReceiver,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),Context.RECEIVER_NOT_EXPORTED)
            noisyRegistered=true;true
        }catch(e:Exception){false}
    }
    private fun unregisterNoisyReceiver(){
        if(!noisyRegistered)return
        noisyRegistered=false
        runCatching{unregisterReceiver(noisyReceiver)}
    }
    private fun interruptPlayback(detail:String){
        if(destroyed||mutable.value.phase !in setOf(Phase.PREPARING,Phase.PLAYING,Phase.PAUSED))return
        // Revoke sound permission synchronously before tearing down the old route.
        // Disposing the navigator/session invalidates queued state and engine callbacks;
        // a later focus-gain event or reconnected headset cannot restart old narration.
        releaseFocus()
        finishSession(Phase.PAUSED,detail,true)
    }
    private fun releaseFocus(){
        focusLease.release()
        unregisterNoisyReceiver()
        val old=focusRequest;focusRequest=null
        if(old!=null)runCatching{getSystemService(AudioManager::class.java).abandonAudioFocusRequest(old)}
    }
    private fun holdWake(){
        if(wakeJob?.isActive==true)return
        val lock=wakeLock?:getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,"QuietRead:Narration").apply{setReferenceCounted(false);wakeLock=this}
        lock.acquire(15*60_000L)
        lastAudibleSignal=SystemClock.elapsedRealtime()
        wakeJob=scope.launch {
            var renewed=SystemClock.elapsedRealtime()
            while(isActive){
                delay(10_000L)
                val now=SystemClock.elapsedRealtime()
                // A bounded watchdog prevents stuck model/decoder from renewing the wake lock forever.
                if(now-lastAudibleSignal>120_000L){
                    finishSession(Phase.ERROR,"Narration stalled; stopped to protect battery.",true)
                    break
                }
                if(now-renewed>=10*60_000L){
                    if(lock.isHeld)lock.release()
                    lock.acquire(15*60_000L);renewed=now
                }
            }
        }
    }
    private fun releaseWake(){
        wakeJob?.cancel();wakeJob=null
        wakeLock?.let { if(it.isHeld)it.release() }
    }
    private fun cancelPrewarm(){
        prewarmCancel?.set(true);prewarmCancel=null
        prewarmJob?.cancel();prewarmJob=null
    }
    private fun disposeVoice(preserveSleep:Boolean=false){
        cancelPrewarm()
        releaseFocus()
        if(!preserveSleep)clearSleepTimer()
        route.invalidate()
        FixtureStore.releaseNarrationCursor(cursorTicket);cursorTicket=null
        narrationRecorder?.close();narrationRecorder=null
        preparation?.cancel();preparation=null
        locations?.cancel();locations=null
        playback?.cancel();playback=null
        val oldVoice=voice;voice=null;provider=null
        val oldSession=session;session=null
        val oldBook=book;book=null
        // Cancel UI subscription and engine before closing the publication handle.
        runCatching{oldVoice?.pause()}
        oldSession?.let{runCatching{removeSession(it)};runCatching{it.release()}}
        runCatching{oldVoice?.close()}
        runCatching{oldBook?.close()}
        releaseWake()
    }
    private fun finishSession(phase:Phase,detail:String,stop:Boolean,preserveSleep:Boolean=false){
        val snapshot=mutable.value
        if(!preserveSleep&&frozenViewportBook!=null&&frozenViewportBook==snapshot.bookId)suppressViewportResume=true
        disposeVoice(preserveSleep)
        mutable.value=snapshot.copy(phase=phase,detail=detail,sleepDeadline=if(preserveSleep)sleep.ticket(snapshot.bookId)?.deadline else null)
        ServiceCompat.stopForeground(this,ServiceCompat.STOP_FOREGROUND_REMOVE)
        if(stop)stopSelf()
    }
    override fun onStopRequested(){scope.launch{finishSession(Phase.PAUSED,"Paused by media controls",true)}}
    override fun onTaskRemoved(rootIntent:Intent?){finishSession(Phase.IDLE,"Stopped",true)}
    override fun onDestroy(){
        contextCache.clear();destroyed=true;disposeVoice();if(warmVoice.isInitialized())warmVoice.value.close();if(timing.isInitialized())timing.value.close();scope.cancel();ServiceCompat.stopForeground(this,ServiceCompat.STOP_FOREGROUND_REMOVE);super.onDestroy()}
    companion object {
        const val ACTION_BIND="com.quietpixel.readiumlab.BIND_AUDIO"
        private const val ACTION_KEEP_ALIVE="com.quietpixel.readiumlab.KEEP_AUDIO"
        private const val CHANNEL="quiet_read_audio"
    }
}
