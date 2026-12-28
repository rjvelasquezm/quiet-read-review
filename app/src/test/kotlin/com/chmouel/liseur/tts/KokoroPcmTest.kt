package com.chmouel.liseur.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KokoroPcmTest {
    @Test fun chosenVoiceDefaults() {
        assertEquals("af_heart", KokoroVoiceCatalogue.defaults["en"])
        assertEquals("ef_dora", KokoroVoiceCatalogue.defaults["es"])
    }

    @Test fun encodesMono24kPcmLittleEndian() {
        val audio = KokoroPcm.encode(floatArrayOf(-1f, 0f, 1f, 2f), 24000)
        assertEquals(4, audio.frames)
        assertArrayEquals(byteArrayOf(1, -128, 0, 0, -1, 127, -1, 127), audio.pcm)
    }

    @Test fun rejectsBadNativeAudio() {
        assertThrows(SpeechError.InvalidResponse::class.java) { KokoroPcm.encode(floatArrayOf(Float.NaN), 24000) }
        assertThrows(SpeechError.InvalidResponse::class.java) { KokoroPcm.encode(floatArrayOf(0f), 16000) }
        assertThrows(SpeechError.InvalidResponse::class.java) { KokoroPcm.encode(floatArrayOf(), 24000) }
    }
}
