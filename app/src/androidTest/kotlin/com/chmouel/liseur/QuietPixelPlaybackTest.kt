package com.chmouel.liseur

import android.content.Intent
import androidx.core.content.FileProvider
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONTokener
import android.util.Log
import android.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.chmouel.liseur.reader.ReaderActivity
import com.chmouel.liseur.tts.NarrationAudit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Real Activity + Readium + bundled local voice + AudioTrack on target Pixel.
 * Only synthetic text is used. Physical speaker capture is a separate gate. */
@RunWith(AndroidJUnit4::class)
class QuietPixelPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val feature get() = context.container.readAloud
    private val events = java.util.concurrent.CopyOnWriteArrayList<NarrationAudit.Event>()
    private val sample = linkedMapOf<Long, ByteArrayOutputStream>()
    private val sampleLock = Any()
    // Known source text from the exact fixture under test, not the live cursor.
    private var corpus: Map<String, String> = emptyMap()
    private var uniqueAnchors: Set<List<String>> = emptySet()
    private fun fixtureCorpus(asset: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val blocks = mutableListOf<String>()
        ZipInputStream(instrumentation.context.assets.open(asset)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                if (entry.name.endsWith("one.xhtml") || entry.name.endsWith("two.xhtml")) {
                    val body = stream.readBytes().toString(Charsets.UTF_8)
                    for (match in Regex("<(?:h[1-3]|p)>(.*?)</(?:h[1-3]|p)>", RegexOption.DOT_MATCHES_ALL).findAll(body)) {
                        val block = match.groupValues[1].replace(Regex("<[^>]*>"), "").trim()
                        blocks.add(block)
                        // Include either Readium's sentence units or a whole paragraph.
                        for (unit in listOf(block) + block.split(Regex("(?<=[.!?])\\s+"))) {
                            result[NarrationAudit.fingerprint(unit)] = unit
                        }
                    }
                }
                stream.closeEntry()
            }
        }
        uniqueAnchors = normalizedWords(blocks.joinToString(" ")).windowed(5)
            .groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        return result
    }
    private fun outputIdentity(head: NarrationAudit.Event): NarrationAudit.Event =
        checkNotNull(events.firstOrNull { it.request == head.request && it.kind.startsWith("output_identity:") }) {
            "Missing actual PCM request identity: ${head.request}"
        }
    private fun outputText(head: NarrationAudit.Event): String =
        checkNotNull(corpus[outputIdentity(head).kind.substringAfter(':')]) {
            "Unknown or fragmented spoken output: ${head.request}"
        }
    private fun checkExactOutput(head: NarrationAudit.Event, expected: String) {
        assertEquals("Wrong PCM request rather than merely wrong UI cursor",
            NarrationAudit.fingerprint(expected), NarrationAudit.fingerprint(outputText(head)))
    }
    private class UiHeartbeat {
        private val main = Handler(Looper.getMainLooper())
        private val running = AtomicBoolean(true)
        private val maxDelay = AtomicLong()
        private val due = AtomicLong(SystemClock.elapsedRealtime())
        private val pulse = object : Runnable {
            override fun run() {
                if (!running.get()) return
                val now = SystemClock.elapsedRealtime()
                maxDelay.accumulateAndGet((now - due.get()).coerceAtLeast(0)) { a, b -> maxOf(a, b) }
                due.set(now + 50)
                main.postDelayed(this, 50)
            }
        }
        init { main.post(pulse) }
        fun verifyAndStop(name: String) {
            running.set(false); main.removeCallbacks(pulse)
            assertTrue("Main event loop froze during $name: ${maxDelay.get()}ms", maxDelay.get() <= 700)
        }
    }
    private fun assertMainResponsive(name: String, maxMillis: Long = 700) {
        val served = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { served.countDown() }
        assertTrue("UI blocked during $name for > ${maxMillis}ms", served.await(maxMillis, TimeUnit.MILLISECONDS))
    }
    private fun capture(id: Long, bytes: ByteArray, offset: Int, count: Int) = synchronized(sampleLock) {
        if (sample.size >= 24 && id !in sample) return@synchronized
        val stream = sample.getOrPut(id) { ByteArrayOutputStream() }
        if (stream.size() + count <= 2_000_000) stream.write(bytes, offset, count)
    }
    private fun exportSamples() {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?.let(::File) ?: context.getExternalFilesDir("quiet-audit") ?: context.filesDir
        dir.mkdirs()
        synchronized(sampleLock) {
            sample.forEach { (id, pcm) ->
                val bytes = pcm.toByteArray()
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray()); putInt(36 + bytes.size); put("WAVEfmt ".toByteArray())
                    putInt(16); putShort(1.toShort()); putShort(1.toShort()); putInt(24000)
                    putInt(48000); putShort(2.toShort()); putShort(16.toShort())
                    put("data".toByteArray()); putInt(bytes.size)
                }.array()
                File(dir, "quiet-intended-pcm-$id.wav").outputStream().use { out ->
                    out.write(header); out.write(bytes)
                }
            }
            File(dir, "quiet-digital-events.txt").writeText(events.joinToString("\n"))
            // Firebase's console may not pull arbitrary output files. Keep an
            // independent bounded logcat transport for the first three synthetic
            // requests (heading/paragraph), with integrity hash and chunk count.
            // These are intended PCM bytes, never microphone or user book data.
            // Select completed target clips, excluding a paused partial sample.
            // Include both markup and plain chapters where possible.
            val completed = events.filter { it.kind == "head_end" }.map { it.request }.toSet()
            val comparisonIdentities = setOf(
                NarrationAudit.fingerprint("The last ferry"),
                NarrationAudit.fingerprint("When the light went out, nobody moved, because the harbor master had already warned us not to cross the gangway in the dark."),
            ).map { "output_identity:" + it }.toSet()
            val comparisonIds = events.filter { it.kind in comparisonIdentities }.map { it.request }.toSet()
            for ((id, pcm) in sample.entries.filter { it.key in completed && it.key in comparisonIds }.take(4)) {
                val data = pcm.toByteArray()
                val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
                val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()
                val parts = Base64.encodeToString(zipped, Base64.NO_WRAP).chunked(2800)
                Log.i("QuietPixelPCM", "PCM_BEGIN id=$id bytes=${data.size} sha256=$hash parts=${parts.size}")
                parts.forEachIndexed { index, chunk -> Log.i("QuietPixelPCM", "PCM_PART id=$id index=$index data=$chunk") }
                Log.i("QuietPixelPCM", "PCM_END id=$id")
            }
        }
    }
    private fun now() = SystemClock.elapsedRealtime()
    private fun waitFor(ms: Long, what: String, predicate: () -> Boolean) {
        val deadline = now() + ms
        while (now() < deadline) {
            if (predicate()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out: $what; last=${events.takeLast(12)}", predicate())
    }
    private fun button(label: String) = device.findObject(By.text(label)) ?: device.findObject(By.desc(label))
        ?: if (label == "Listen") device.findObject(By.text("Resume")) ?: device.findObject(By.desc("Resume")) else null
    private fun click(label: String) {
        var target: android.graphics.Point? = null
        waitFor(60_000, "button $label") {
            target = button(label)?.visibleCenter
            target != null
        }
        val point = checkNotNull(target)
        assertTrue("Input injection failed for $label", device.click(point.x, point.y))
    }
    private fun resumedReader(): ReaderActivity? {
        var active: ReaderActivity? = null
        instrumentation.runOnMainSync {
            active = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ReaderActivity>().singleOrNull()
        }
        return active
    }
    private fun visible(text: String): Boolean =
        (device.findObjects(By.textContains(text)) + device.findObjects(By.descContains(text)))
            .any { !it.visibleBounds.isEmpty }
    /** Independent render oracle: inspect actual text glyph ranges clipped
     * by the visible WebView rectangle, not the narrator's saved locator. */
    private fun visibleViewport(): JSONObject? {
        val done = CountDownLatch(1)
        var raw: String? = null
        Handler(Looper.getMainLooper()).post {
            val active = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ReaderActivity>().singleOrNull()
            fun descendants(v: View): Sequence<View> = sequence {
                yield(v)
                if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
            }
            val visible = active?.window?.decorView?.let { root ->
                descendants(root).filterIsInstance<WebView>().mapNotNull { web ->
                    val bounds = Rect()
                    if (web.isShown && web.getGlobalVisibleRect(bounds) && bounds.width() > 0 && bounds.height() > 0)
                        web to bounds else null
                }.maxByOrNull { it.second.width().toLong() * it.second.height() }
            }
            if (visible == null) {
                done.countDown()
            } else {
                val (web, bounds) = visible
                val js = """
                (function() {
                  const w=Math.min(window.innerWidth, ${bounds.width()}/window.devicePixelRatio);
                  const h=Math.min(window.innerHeight, ${bounds.height()}/window.devicePixelRatio);
                  const intersects=r=>r.width>0&&r.height>0&&r.right>0&&r.left<w&&r.bottom>0&&r.top<h;
                  let words=[];
                  const range=document.createRange();
                  for(const e of document.body.querySelectorAll('h1,h2,h3,p,li,blockquote')) {
                    if(!Array.from(e.getClientRects()).some(intersects))continue;
                    const walker=document.createTreeWalker(e,NodeFilter.SHOW_TEXT);
                    let n;
                    while(n=walker.nextNode()) {
                      const text=n.nodeValue||'';
                      for(const m of text.matchAll(/\S+/g)) {
                        range.setStart(n,m.index);range.setEnd(n,m.index+m[0].length);
                        if(Array.from(range.getClientRects()).some(intersects))words.push(m[0]);
                      }
                    }
                  }
                  const el=document.scrollingElement||document.documentElement;
                  return JSON.stringify({href:location.href,x:Math.round(el.scrollLeft),y:Math.round(el.scrollTop),text:words.join(' ')});
                })()
                """.trimIndent()
                web.evaluateJavascript(js) { raw = it; done.countDown() }
            }
        }
        if (!done.await(500, TimeUnit.MILLISECONDS)) return null
        return runCatching {
            val value = JSONTokener(raw ?: "null").nextValue() as? String ?: return null
            JSONObject(value)
        }.getOrNull()
    }
    private fun normalizedWords(s: String): List<String> =
        Regex("[a-z0-9]+").findAll(s.lowercase(Locale.ROOT)).map { it.value }.toList()
    private fun viewportContains(visible: String, spoken: String): Boolean {
        val page = normalizedWords(visible)
        val words = normalizedWords(spoken)
        val n = minOf(5, words.size)
        if (n == 0) return false
        // Exact word boundaries. Every five-word window in the generated
        // long fixture is unique, so a stuck page cannot match other sentences.
        val windows = page.windowed(n).toHashSet()
        return words.windowed(n).any { it in windows && (n < 5 || it in uniqueAnchors) }
    }
    private fun open(asset: String) {
        val previous = resumedReader()
        corpus = fixtureCorpus(asset)
        assertTrue("Missing known fixture corpus", corpus.size > 300)
        val f = File(File(context.cacheDir, "book-share").apply { mkdirs() }, asset)
        instrumentation.context.assets.open(asset).use { input -> f.outputStream().use { output -> input.copyTo(output) } }
        // The actual ReaderActivity imports externally supplied EPUB through its normal entry path.
        context.startActivity(Intent(Intent.ACTION_VIEW).setClass(context, ReaderActivity::class.java)
            .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.book-share", f), "application/epub+zip")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor(90_000, "new reader toolbar") {
            val active = resumedReader()
            active != null && active !== previous && button("Listen") != null && button("Contents") != null
        }
    }
    private fun startedSince(t: Long): NarrationAudit.Event? =
        events.firstOrNull { it.kind == "head_first" && it.at >= t }
    private fun startAndCheck(maxMillis: Long, name: String, expected: String? = null): NarrationAudit.Event {
        val heartbeat = UiHeartbeat()
        try {
            // UIAutomator tree lookup and node refresh use accessibility-idle
            // waits; do not count those harness waits as touch-to-audio latency.
            val lookupAt = now()
            var target: android.graphics.Point? = null
            waitFor(60_000, "button Listen") {
                target = button("Listen")?.visibleCenter
                target != null
            }
            val point = checkNotNull(target)
            NarrationAudit.event("test_listen_lookup", 0, gapMillis = now() - lookupAt)
            val t = now()
            NarrationAudit.event("test_phase_start_" + name.replace(' ', '_'), 0)
            // Real coordinate touch through Android input, with no intervening
            // accessibility lookup. Measure from BEFORE it, not the callback.
            assertTrue("Listen input injection failed", device.click(point.x, point.y))
            NarrationAudit.event("test_listen_injected", 0, gapMillis = now() - t)
            assertMainResponsive(name)
            waitFor(2_000, "reader Listen handler: $name") {
                events.any { it.kind == "ui_narration_control_listen" && it.at >= t }
            }
            val handledAt = events.first { it.kind == "ui_narration_control_listen" && it.at >= t }.at
            Log.i("QuietPixelGate", "$name input-to-handler=${handledAt - t}ms")
            waitFor(60_000, "first actual playback frame: $name") { startedSince(t) != null }
            val head = checkNotNull(startedSince(t))
            assertTrue("$name selected stale output", outputIdentity(head).at >= t)
            if (expected != null) checkExactOutput(head, expected) else outputText(head)
            val actual = head.at - t
            Log.i("QuietPixelGate", "$name actual first head=${actual}ms; handler-to-head=${head.at - handledAt}ms")
            assertTrue("$name output preceded Listen handler", head.at >= handledAt)
            assertTrue("$name actual first-frame latency ${actual}ms > ${maxMillis}ms", actual <= maxMillis)
            NarrationAudit.event("test_start_verified_" + name.replace(' ', '_'), head.request, gapMillis = actual)
            return head
        } finally {
            heartbeat.verifyAndStop(name)
        }
    }
    private fun verifyNoAudioAfterPause(name: String) {
        waitFor(10_000, "paused: $name") { feature.session.value?.playing != true }
        // Permit one already sampled callback crossing the pause boundary.
        SystemClock.sleep(120)
        val stable = now()
        // Digital head heartbeat emits every second. Observe longer than a
        // full interval and count a late terminal drain as stale output too.
        SystemClock.sleep(1_500)
        assertFalse("Stale audio after $name", events.any {
            it.at > stable && it.kind in setOf("head_first", "head_progress", "head_resumed_after_stall", "head_end")
        })
    }

    /** Short real-device gate for the exact feedback: one natural sentence
     * spans an actual measured viewport boundary while PCM keeps playing.
     * Never count a new utterance or a substring elsewhere on a stale page. */
    @Test fun splitSentenceFollowsAudibleHead() = splitSentence("quiet-split.epub", 1f)
    @Test fun splitSentenceAtReadAlongSpeed() = splitSentence("quiet-split-fast.epub", 1.25f)
    @Test fun splitSentenceAcrossInlineNodes() = splitSentence("quiet-split-inline.epub", 1.25f)

    private fun splitSentence(asset: String, speed: Float) {
        val config = Configurator.getInstance()
        val originalIdleTimeout = config.waitForIdleTimeout
        config.setWaitForIdleTimeout(100L)
        val wordAudit = QuietWordTimingAudit()
        wordAudit.install()
        NarrationAudit.sink = { events.add(it) }
        val previousFont = runBlocking { context.container.readerPreferences.prefs.first().fontSize }
        try {
            runBlocking {
                context.container.appSettings.setReadAloudProvider("device")
                context.container.appSettings.setDeviceVoice("af_heart")
                context.container.appSettings.setReadAloudSpeed(speed)
                // Deliberate supported accessibility size, not injected CSS.
                // A 600-character bounded speech request must span real pages.
                context.container.readerPreferences.setFontSize(2.5)
            }
            instrumentation.runOnMainSync { feature.stop() }
            waitFor(10_000, "previous session stopped before new synthesis") { feature.session.value?.playing != true }
            open(asset)
            val sentence = corpus.values.single { it.startsWith("As the old wooden ferry") }
            assertTrue("Fixture exceeds actual bounded sentence limit", sentence.length < 600)
            com.chmouel.liseur.tts.KokoroPunctuationAudit.install(
                setOf(NarrationAudit.fingerprint(sentence), NarrationAudit.fingerprint("The crossing")))
            val tokens = Regex("[a-z0-9]+").findAll(sentence.lowercase(Locale.ROOT)).toList()
            val words = tokens.map { it.value }
            // Actual DOM glyph oracle is independent of reader and speech locators.
            // Only globally unique three-word anchors bind source indices to the page.
            val anchors = words.windowed(3).withIndex().groupBy { it.value }
                .filterValues { it.size == 1 }.mapValues { it.value.single().index }
            fun indices(view: JSONObject?): Set<Int> {
                if (view?.optString("href")?.contains("one.xhtml") != true) return emptySet()
                return normalizedWords(view.optString("text")).windowed(3)
                    .mapNotNull { anchors[it] }.flatMap { listOf(it,it+1,it+2) }.toSet()
            }
            fun viewportKey(view: JSONObject?): String = view?.let {
                it.optString("href") + ":" + it.optInt("x") + ":" + it.optInt("y") + ":" +
                    NarrationAudit.fingerprint(it.optString("text"))
            }.orEmpty()
            var initial: JSONObject? = null
            waitFor(15_000, "settled actual split fixture before listening") {
                val page = visibleViewport()
                if ((0..5).all { it in indices(page) } && viewportKey(page) == viewportKey(initial)) true
                else { initial = page; false }
            }
            val first = indices(initial)
            val preflightEdge = first.maxOrNull() ?: error("No visible source words")
            // Fail invalid test geometry rather than accidentally passing with an
            // entire sentence onscreen. Need ample words on both sides.
            assertTrue("Invalid split-sentence fixture on this real viewport: $preflightEdge / ${words.size}",
                preflightEdge in 15 until (words.size-15))
            assertTrue("Initial visible sentence is fragmented", first.count { it <= preflightEdge } >= preflightEdge - 7)
            Log.i("QuietSplitGate", "preflight measured first-visible source words 0..$preflightEdge of ${words.size}")
            startAndCheck(10_000, "split cold heading", "The crossing")
            var started: NarrationAudit.Event? = null
            waitFor(90_000, "entire fixture sentence is actual single PCM request") {
                started = events.firstOrNull { it.kind == "head_first" && outputText(it) == sentence }
                started != null
            }
            val head = checkNotNull(started)
            val syntheticHash = NarrationAudit.fingerprint(sentence)
            assertTrue("No live native synthesis evidence for this fresh session",
                events.any { it.kind.startsWith("native_chunk:$syntheticHash:") })
            if (speed != 1f) assertTrue("Requested 1.25x was not actually applied by AudioTrack",
                events.any { it.kind == "rate_applied:$speed:$speed:false" })
            // Measure again while actual sentence output is running: transport
            // controls must not create a false positive by changing initial area.
            val initialPlaying = checkNotNull(visibleViewport())
            val activeFirst = indices(initialPlaying)
            val edge = activeFirst.maxOrNull() ?: error("No initial playing words visible")
            assertTrue("Invalid active split geometry", (0..5).all { it in activeFirst } &&
                edge in 15 until (words.size-15) && activeFirst.size >= edge-7)
            val initialKey = viewportKey(initialPlaying)
            val expectedDecoration = "ui_read_aloud_decoration:" + NarrationAudit.fingerprint(sentence)
            waitFor(2_000, "full stable sentence decoration applied") { events.any { it.kind == expectedDecoration } }
            val decorationStart = events.lastOrNull { it.kind == expectedDecoration }
            Log.i("QuietSplitGate", "playing measured first-visible source words 0..$edge of ${words.size}")
            // Only the actual request identified by its immutable output fingerprint
            // qualifies. Every visible match must be an estimated *audible* mark in it.
            var firstAfterAt: Long? = null
            var settledAt: Long? = null
            var settledKey: String? = null
            var owner: Any? = null
            var lastIndex = -1
            var beforeSamples = 0
            var observedWordGap = false
            var sawWord = false
            var afterSamples = 0
            var mismatchSince: Long? = null
            var maxMismatch = 0L
            val deadline = now() + 180_000
            while (now() < deadline && afterSamples < 5) {
                assertTrue("Audio left split sentence before demonstrated page follow",
                    events.lastOrNull { it.kind == "head_first" }?.request == head.request &&
                        events.none { it.kind == "head_end" && it.request == head.request })
                val mark = feature.audibleWords.value
                if (mark == null && sawWord) observedWordGap = true
                if (mark != null && mark.sourceText == sentence) {
                    sawWord = true
                    if (owner == null) owner = mark.requestIdentity
                    assertEquals("New transport request masked page jump", owner, mark.requestIdentity)
                    val index = tokens.indexOfFirst { it.range.first <= mark.sourceRange.first && it.range.last >= mark.sourceRange.first }
                    if (index >= 0 && index != lastIndex) {
                        assertTrue("Audible estimate moved backward", index > lastIndex)
                        lastIndex = index
                        val observedAt = now()
                        val viewport = visibleViewport()
                        val key = viewportKey(viewport)
                        val visibleIndices = indices(viewport)
                        if (visibleIndices.isEmpty()) {
                            // A changing WebView is uncertain, not proof of success.
                            mismatchSince = mismatchSince ?: observedAt
                        } else {
                            if (index <= edge-3 && index in visibleIndices) ++beforeSamples
                            if (index > edge) firstAfterAt = firstAfterAt ?: observedAt
                            if (index > edge && key != initialKey && index in visibleIndices) {
                                settledAt = settledAt ?: now()
                                settledKey = key
                                ++afterSamples
                            }
                            if (index in visibleIndices) {
                                val lag = mismatchSince?.let { now()-it } ?: 0L
                                maxMismatch = maxOf(maxMismatch, lag)
                                mismatchSince = null
                            } else mismatchSince = mismatchSince ?: observedAt
                        }
                        val playHead = events.lastOrNull { it.request == head.request &&
                            it.kind in setOf("head_first","head_progress","head_resumed_after_stall") }
                        Log.i("QuietSplitGate", "request=${head.request} index=$index page=${key.takeLast(16)} visible=${index in visibleIndices} heard=${playHead?.heard} queued=${playHead?.queued} underruns=${playHead?.underruns} probeMs=${now()-observedAt}")
                        assertTrue("Actual rendered page stale for >1000ms: index=$index edge=$edge",
                            mismatchSince == null || now()-checkNotNull(mismatchSince) <= 1_000)
                    }
                }
                SystemClock.sleep(30)
            }
            assertTrue("No credible audible marks before first actual page edge", beforeSamples >= 5)
            assertNotNull("No audible word ever crossed measured initial viewport", firstAfterAt)
            assertNotNull("Never settled on actual following page within same PCM request", settledAt)
            assertTrue("Missing repeated audible/glyph matches after turn", afterSamples >= 5)
            assertNotEquals("Actual page never changed", initialKey, settledKey)
            val decoratedAt = checkNotNull(decorationStart).at
            val decorationEvents = events.filter { it.at >= decoratedAt &&
                it.kind.startsWith("ui_read_aloud_decoration:") }
            assertTrue("No stable decoration evidence", decorationEvents.isNotEmpty())
            assertTrue("No observed native word gap; flicker condition not exercised",
                observedWordGap || events.any { it.kind == "word_follow producer_gap" && it.at >= decoratedAt })
            assertFalse("Automatic following triggered a manual narration seek",
                events.any { it.kind == "ui_narration_seek_frozen" && it.at >= head.at })
            assertTrue("Sentence highlight switched to a word or cleared while same sentence played: $decorationEvents",
                decorationEvents.all { it.kind == expectedDecoration && it.heard == sentence.length.toLong() })
            val latency = checkNotNull(settledAt)-checkNotNull(firstAfterAt)
            Log.i("QuietSplitGate", "SAME_REQUEST_SPLIT_PASS rate=$speed asset=$asset request=${head.request} edge=$edge before=$beforeSamples after=$afterSamples turnMs=$latency maxMismatchMs=$maxMismatch")
            assertTrue("Late actual following viewport: ${latency}ms", latency <= 1_000)
            // Informative digital starvation evidence; generated comma silence
            // measured separately by synthetic PCM scanner, not conflated with gaps.
            events.filter { it.request == head.request && it.kind in setOf("head_stall_begin","head_resumed_after_stall") }
                .forEach { Log.i("QuietSplitGate", "digital stall $it") }
        } finally {
            config.setWaitForIdleTimeout(originalIdleTimeout)
            instrumentation.runOnMainSync { feature.stop() }
            events.forEach { Log.i("QuietSplitGate", it.toString()) }
            NarrationAudit.sink = null
            com.chmouel.liseur.tts.KokoroPunctuationAudit.clear()
            wordAudit.clear()
            runBlocking { context.container.readerPreferences.setFontSize(previousFont) }
        }
    }

    @Test fun readAlongAcceptance() {
        val config = Configurator.getInstance()
        val originalIdleTimeout = config.waitForIdleTimeout
        // Explicit predicate/gesture checks own synchronization. Continuous
        // read-along highlights can legitimately keep accessibility non-idle.
        config.setWaitForIdleTimeout(100L)
        val wordAudit = QuietWordTimingAudit()
        wordAudit.install()
        NarrationAudit.sink = { events.add(it) }
        com.chmouel.liseur.tts.KokoroPunctuationAudit.install(setOf(
            NarrationAudit.fingerprint("The last ferry"),
            NarrationAudit.fingerprint("When the light went out, nobody moved, because the harbor master had already warned us not to cross the gangway in the dark."),
            NarrationAudit.fingerprint("By morning, the ferry was gone."),
        ))
        NarrationAudit.pcmSink = ::capture
        try {
            runBlocking {
                context.container.appSettings.setReadAloudProvider("device")
                context.container.appSettings.setDeviceVoice("af_heart")
                context.container.appSettings.setReadAloudSpeed(1f)
            }
            val coldOpenHeartbeat = UiHeartbeat()
            try { open("quiet-markup.epub") } finally { coldOpenHeartbeat.verifyAndStop("cold opening/model warmup") }
            click("Contents")
            waitFor(15_000, "real contents with chapter links") {
                device.findObject(By.text("By morning")) != null
            }
            device.pressBack()
            waitFor(15_000, "reader after closing contents") { button("Listen") != null }
            // Test initial installed-model preparation independently from warm starts.
            startAndCheck(10_000, "first-ever start", "The last ferry")
            waitFor(90_000, "heading and following paragraph") {
                events.count { it.kind == "head_first" } >= 2
            }
            val expected = "When the light went out, nobody moved, because the harbor master had already warned us not to cross the gangway in the dark."
            waitFor(15_000, "markup paragraph as one spoken unit") {
                feature.session.value?.utteranceText?.replace(Regex("\\s+"), " ")?.trim() == expected
            }
            val firstEnds = events.filter { it.kind == "head_end" }
            val starts = events.filter { it.kind == "head_first" }
            assertTrue("heading did not finish", firstEnds.isNotEmpty())
            checkExactOutput(starts[0], "The last ferry")
            checkExactOutput(starts[1], expected)
            assertEquals("Heading stop belongs to wrong output", starts[0].request, firstEnds.first().request)
            val headingGap = starts[1].at - firstEnds.first().at
            Log.i("QuietPixelGate", "heading digital handoff ${headingGap}ms")
            assertTrue("heading handoff gap ${headingGap}ms", headingGap in 0..750)
            NarrationAudit.event("test_heading_verified", starts[0].request, gapMillis = headingGap)
            // Export a complete body clip, not a partial buffered PCM capture.
            val watchman = "Then a bell rang twice, and the watchman quietly counted each of the passengers waiting beside the staircase until the water had gone still."
            waitFor(45_000, "complete markup body and next long sentence") {
                events.any { it.kind == "head_end" && it.request == starts[1].request } &&
                    events.any { it.kind == "head_first" && outputText(it) == watchman }
            }
            click("Pause")
            verifyNoAudioAfterPause("warm pause")
            val resumeText = checkNotNull(feature.session.value?.utteranceText)
            val resumedHead = startAndCheck(3_000, "warm resume", resumeText)
            val oldPlayer = checkNotNull(feature.session.value?.player)
            val oldBook = checkNotNull(feature.session.value?.bookId)
            val oldHref = feature.session.value?.utterance?.href?.toString()
            assertTrue("swipe starts in the first chapter", oldHref?.endsWith("one.xhtml") == true)
            val swipedAt = now()
            NarrationAudit.event("test_manual_swipe", 0)
            device.swipe((device.displayWidth*.88).toInt(), device.displayHeight/2,
                (device.displayWidth*.12).toInt(), device.displayHeight/2, 30)
            waitFor(10_000, "manual page seek to the next displayed chapter") {
                feature.session.value?.utterance?.href?.toString()?.endsWith("two.xhtml") == true &&
                    visible("By morning")
            }
            waitFor(10_000, "new page actually starts playing") {
                events.any { it.kind == "head_first" && it.at >= swipedAt &&
                    events.any { id -> id.request == it.request && id.kind == "output_identity:" +
                        NarrationAudit.fingerprint("By morning") } }
            }
            val seekHead = events.first { it.kind == "head_first" && it.at >= swipedAt &&
                outputText(it) == "By morning" }
            assertTrue("seek accepted an older output identity", outputIdentity(seekHead).at >= swipedAt)
            checkExactOutput(seekHead, "By morning")
            assertEquals("swipe crossed book session", oldBook, feature.session.value?.bookId)
            assertTrue("new page heading not actually displayed", viewportContains(
                visibleViewport()?.optString("text").orEmpty(), outputText(seekHead)))
            assertSame("Manual seek recreated playback session", oldPlayer, feature.session.value?.player)
            val frozen = events.firstOrNull { it.kind == "ui_narration_seek_frozen" && it.at >= swipedAt }
            assertNotNull("Manual movement did not freeze narration", frozen)
            assertTrue("Old narration froze too late", frozen!!.at - swipedAt <= 750)
            assertFalse("Old narration continued after manual page gesture", events.any {
                it.request == resumedHead.request && it.at > swipedAt + 750 &&
                    it.kind in setOf("head_first", "head_progress", "head_resumed_after_stall", "head_end")
            })
            val newHead = seekHead.at - swipedAt
            assertTrue("new page narration took ${newHead}ms", newHead <= 3_000)
            NarrationAudit.event("test_seek_target_verified", seekHead.request)
            assertFalse("stale next sentence between seek and target", events.any {
                it.kind == "head_first" && it.at >= swipedAt && it.at < seekHead.at &&
                    outputText(it) in setOf(expected, watchman)
            })
            // A centre tap reveals/hides controls; it must not turn the page. Pause first to eliminate auto-follow.
            if (button("Pause") != null) click("Pause")
            waitFor(10_000, "paused before center tap") { feature.session.value?.playing != true }
            val paused = feature.session.value?.utterance
            device.click(device.displayWidth/2, (device.displayHeight*.3).toInt())
            SystemClock.sleep(500)
            assertEquals("center tap changed narrator locator", paused, feature.session.value?.utterance)
            assertTrue("center tap changed visible chapter", visible("By morning"))
            assertNull("center tap should hide contextual navigation", button("Contents"))
            assertNull("center tap should hide contextual mode switch", button("Audio only"))
            assertNotNull("discreet transport remains reachable", button("Listen"))
            device.click(device.displayWidth/2, (device.displayHeight*.3).toInt())
            waitFor(10_000, "center tap restores controls") {
                button("Listen") != null && button("Contents") != null && button("Audio only") != null
            }
            val pausedText = checkNotNull(feature.session.value?.utteranceText)
            startAndCheck(3_000, "warm start after seek", pausedText)
            // Chaos: another real swipe with a pause while its retarget may be pending.
            NarrationAudit.event("test_rapid_seek_begin", 0)
            val pendingStart = now()
            device.swipe((device.displayWidth*.88).toInt(), device.displayHeight/2,
                (device.displayWidth*.12).toInt(), device.displayHeight/2, 15)
            val pendingObserved = feature.session.value?.preparing == true
            // Do not wait for any new speech before issuing Pause.
            click("Pause")
            assertMainResponsive("rapid seek/pause")
            verifyNoAudioAfterPause("rapid seek")
            NarrationAudit.event(if (pendingObserved) "test_rapid_seek_pending_observed"
                else "test_rapid_seek_fast_unobserved", 0, gapMillis = now() - pendingStart)
            val racePage = checkNotNull(visibleViewport()).optString("text")
            val raceHead = startAndCheck(3_000, "resume after rapid seek")
            assertTrue("rapid seek resumed wrong rendered page",
                viewportContains(racePage, outputText(raceHead)))
            NarrationAudit.event("test_rapid_seek_verified", raceHead.request)
            // Now compare the same source text unmarked before the extended run.
            instrumentation.runOnMainSync { feature.stop() }
            click("Library")
            waitFor(30_000, "book actually imported in the library") {
                resumedReader() == null && visible("Synthetic Harbor Markup")
            }
            open("quiet-plain.epub")
            val plainHead = startAndCheck(3_000, "warm start plain fixture", "The last ferry")
            assertNotEquals("old book session leaked", oldBook, feature.session.value?.bookId)
            waitFor(30_000, "plain paragraph as one spoken unit") {
                feature.session.value?.utteranceText?.replace(Regex("\\s+"), " ")?.trim() == expected
            }
            waitFor(30_000, "actual plain paragraph PCM") {
                events.any { it.kind == "head_first" && it.at > plainHead.at && outputText(it) == expected }
            }
            val begin = now()
            NarrationAudit.event("test_twenty_minute_begin", 0)
            var longestGap = 0L
            var waitingSince: Long? = null
            var lastProbedRequest = 0L
            val verifiedRequests = linkedSetOf<Long>()
            val visiblePages = linkedSetOf<String>()
            while (now() - begin < 20*60_000L) {
                val session = feature.session.value
                assertNotNull("Narration stopped during 20-minute run", session)
                assertTrue("Narration halted", session!!.playing)
                assertNull("Narration error", feature.problem.value)
                val progress = events.lastOrNull { it.kind == "head_progress" || it.kind == "head_first" || it.kind == "head_end" }
                assertNotNull("No digital audio progress", progress)
                assertTrue("Playback head stopped advancing", now() - progress!!.at <= 5_000)
                // On each actual new output, check the rendered page rather than
                // merely checking that the TTS cursor advanced.
                val started = events.lastOrNull { it.kind == "head_first" }
                if (started != null && started.request != lastProbedRequest && !session.preparing) {
                    lastProbedRequest = started.request
                    val spoken = outputText(started)
                    if (spoken.isNotBlank()) {
                        var observed: JSONObject? = null
                        waitFor(1_500, "spoken text follows actual rendered viewport") {
                            observed = visibleViewport()
                            val text = observed?.optString("text").orEmpty()
                            text.isNotBlank() && viewportContains(text, spoken)
                        }
                        val page = checkNotNull(observed)
                        // Do not validate a page after the linked PCM request
                        // has already ended or a different output has started.
                        if (events.lastOrNull { it.kind == "head_first" }?.request != started.request ||
                            events.any { it.kind == "head_end" && it.request == started.request }) continue
                        verifiedRequests.add(started.request)
                        NarrationAudit.event("test_viewport_verified", started.request)
                        val key = page.optString("href") + ":" + page.optInt("x") + ":" + page.optInt("y") +
                            ":" + normalizedWords(page.optString("text")).take(8).joinToString(" ")
                        if (visiblePages.add(key)) {
                            Log.i("QuietPixelGate", "actual visible page ${visiblePages.size}: $key")
                            NarrationAudit.event("test_viewport_page:" + NarrationAudit.fingerprint(key), started.request)
                        }
                    }
                }
                if (session.preparing) {
                    waitingSince = waitingSince ?: now()
                    longestGap = maxOf(longestGap, now() - waitingSince!!)
                    assertTrue("Buffering gap $longestGap ms", longestGap <= 750)
                } else waitingSince = null
                SystemClock.sleep(50)
            }
            NarrationAudit.event("test_twenty_minute_end", 0)
            Log.i("QuietPixelGate", "20 minutes ongoing; maximum preparing interval ${longestGap}ms")
            val completed = events.filter { it.kind == "head_end" && it.at >= begin }
            assertTrue("No substantial audio completed", completed.size >= 30)
            val longEverStarted = events.filter { it.kind == "head_first" && it.at >= begin }
            val substantial = longEverStarted.filter { head ->
                completed.any { it.request == head.request && it.at - head.at >= 2_000 }
            }
            assertTrue("Unverified long playback requests: ${substantial.filter { it.request !in verifiedRequests }}",
                substantial.all { it.request in verifiedRequests })
            assertTrue("Missed output identity or insufficient independent probes", verifiedRequests.size >= 30)
            Log.i("QuietPixelGate", "distinct rendered viewport positions=${visiblePages.size}")
            assertTrue("The actual reading page did not advance enough during twenty minutes", visiblePages.size >= 12)
            for ((a,b) in completed.zipWithNext()) assertTrue("Nonmonotonic audio", b.at >= a.at)
            val continuous = events.filter { it.at >= begin }
            val intra = continuous.filter { it.kind == "head_resumed_after_stall" }.maxOfOrNull { it.gapMillis } ?: 0
            val inter = continuous.filter { it.kind == "head_end" }.mapNotNull { end ->
                continuous.firstOrNull { it.kind == "head_first" && it.at >= end.at }?.let { it.at - end.at }
            }.maxOrNull() ?: 0
            Log.i("QuietPixelGate", "digital max intra-request stall=${intra}ms inter-request=${inter}ms")
            assertTrue("Intra-request starvation $intra ms", intra <= 750)
            assertTrue("Inter-request starvation $inter ms", inter <= 750)
            // Compact controls remain consistent while reading and listening.
            // This intentionally depends on the UX overlay fix from the independent review.
            click("More")
            waitFor(10_000, "More sheet while listening") { visible("Reader controls") }
            assertTrue("More interrupted narration", feature.session.value?.playing == true)
            assertNull("More exposed big toolbar behind sheet", button("Search in book"))
            device.pressBack()
            waitFor(10_000, "compact reader after More") { button("Pause") != null }
            instrumentation.runOnMainSync { feature.stop() }
            waitFor(10_000, "idle compact reader") { button("Listen") != null }
            click("More")
            waitFor(10_000, "More sheet while reading") { visible("Reader controls") }
            assertNull("More exposed big toolbar behind sheet", button("Search in book"))
            device.pressBack()
            waitFor(10_000, "reader after More") { button("Listen") != null }
            NarrationAudit.event("test_more_controls_verified", 0)

            // Ambiguous book language requires visible, cancelable voice choice.
            open("quiet-bilingual.epub")
            val choiceAt = now()
            click("Listen")
            waitFor(15_000, "compact voice-choice sheet") {
                visible("This book lists several languages")
            }
            assertNull("Unconfirmed voice spoke", startedSince(choiceAt))
            click("Cancel")
            waitFor(10_000, "cancelled choice") {
                feature.starting.value == null && button("Listen") != null
            }
            verifyNoAudioAfterPause("cancelled voice choice")
            assertNull("Unconfirmed voice spoke after cancellation", startedSince(choiceAt))
            click("Listen")
            waitFor(15_000, "choice opens after cancel") {
                visible("This book lists several languages")
            }
            val appliedAt = now()
            click("Apply")
            waitFor(30_000, "selected voice starts") { startedSince(appliedAt) != null }
            val appliedHead = checkNotNull(startedSince(appliedAt))
            checkExactOutput(appliedHead, "The last ferry")
            assertTrue("voice choice started stale audio", outputIdentity(appliedHead).at >= appliedAt)
            NarrationAudit.event("test_voice_choice_verified", appliedHead.request)
            NarrationAudit.event("test_all_assertions_passed", 0)
        } finally {
            config.setWaitForIdleTimeout(originalIdleTimeout)
            instrumentation.runOnMainSync { feature.stop() }
            events.forEach { Log.i("QuietPixelGate", it.toString()) }
            NarrationAudit.sink = null
            NarrationAudit.pcmSink = null
            wordAudit.clear()
            com.chmouel.liseur.tts.KokoroPunctuationAudit.clear()
            exportSamples()
        }
    }
}
