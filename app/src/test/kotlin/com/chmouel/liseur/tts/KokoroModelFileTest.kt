package com.chmouel.liseur.tts

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KokoroModelFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = ByteArray(2 * 1024 * 1024) { it.toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    @Test
    fun `asset is extracted once but existing file must still pass checksum`() {
        val file = File(folder.root, "model")
        var opens = 0
        fun stage() = KokoroModelFile.stage(file, bytes.size.toLong(), digest, {
            opens++
            bytes.inputStream()
        }, {})
        assertEquals(file, stage())
        assertEquals(1, opens)
        assertEquals(file, stage())
        assertEquals(1, opens)
        file.writeBytes(bytes.copyOf().apply { this[lastIndex] = 0 }) // same size, wrong hash
        assertEquals(file, stage())
        assertEquals(2, opens)
        assertTrue(bytes.contentEquals(file.readBytes()))
    }

    @Test
    fun `cancel during extraction removes partial and preserves old file`() {
        val file = folder.newFile("model").apply { writeText("old") }
        val tmp = File(folder.root, "model.tmp")
        var checks = 0
        assertThrows(CancellationException::class.java) {
            KokoroModelFile.stage(file, bytes.size.toLong(), digest, { bytes.inputStream() }) {
                if (++checks == 3) throw CancellationException("warmup cancelled")
            }
        }
        assertEquals("old", file.readText())
        assertFalse(tmp.exists())
    }

    @Test
    fun `cancel during existing hash never opens asset`() {
        val file = folder.newFile("model").apply { writeBytes(bytes) }
        var checks = 0
        var opens = 0
        assertThrows(CancellationException::class.java) {
            KokoroModelFile.stage(file, bytes.size.toLong(), digest, {
                opens++
                bytes.inputStream()
            }) { if (++checks == 2) throw CancellationException("warmup cancelled") }
        }
        assertEquals(0, opens)
        assertTrue(bytes.contentEquals(file.readBytes()))
    }

    @Test
    fun `same length corrupt model never replaces previous file`() {
        val file = folder.newFile("model").apply { writeText("old") }
        assertThrows(IOException::class.java) {
            KokoroModelFile.stage(file, bytes.size.toLong(), digest, {
                bytes.copyOf().apply { this[lastIndex] = 0 }.inputStream()
            }, {})
        }
        assertEquals("old", file.readText())
        assertFalse(File(folder.root, "model.tmp").exists())
    }
}
