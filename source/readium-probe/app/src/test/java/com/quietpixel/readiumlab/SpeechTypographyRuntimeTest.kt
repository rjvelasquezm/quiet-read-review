package com.quietpixel.readiumlab

import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.TtsEngine
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class SpeechTypographyRuntimeTest {
    @Test fun ornamentalSeparatorsCompleteWithoutSpeechAudibleRangeOrEvidence(){
        val events=mutableListOf<String>()
        var focusChecks=0
        val proofs=mutableListOf<String>()
        val engine=LocalNeuralEngine(RuntimeEnvironment.getApplication(),LocalPreferences(),{focusChecks++;false},{proofs.add(it)})
        try{
            engine.setListener(object:TtsEngine.Listener<LocalError>{
                override fun onStart(requestId:TtsEngine.RequestId){events.add("start:${requestId.value}")}
                override fun onRange(requestId:TtsEngine.RequestId,range:IntRange){events.add("range:${requestId.value}")}
                override fun onInterrupted(requestId:TtsEngine.RequestId){events.add("interrupted:${requestId.value}")}
                override fun onFlushed(requestId:TtsEngine.RequestId){events.add("flushed:${requestId.value}")}
                override fun onDone(requestId:TtsEngine.RequestId){events.add("done:${requestId.value}")}
                override fun onError(requestId:TtsEngine.RequestId,error:LocalError){events.add("error:${requestId.value}:${error.message}")}
            })
            engine.speak(TtsEngine.RequestId("english-break"),"* * *",Language("en"))
            engine.speak(TtsEngine.RequestId("unsupported-break"),"⁂",Language("fr"))
            engine.speak(TtsEngine.RequestId("unicode-space"),"\u00a0\u202f\u200b",Language("es"))
            // An unsupported language with actual content must still produce an error, not fake completion.
            engine.speak(TtsEngine.RequestId("substantive"),"12 + 4 = 16",Language("fr"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("done:english-break","done:unsupported-break","done:unicode-space","error:substantive:No offline neural voice for this language."),events)
            assertEquals(0,focusChecks)
            assertTrue(proofs.isEmpty())
        }finally{engine.close();shadowOf(Looper.getMainLooper()).idle()}
    }
}
