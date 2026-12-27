package com.quietpixel.readiumlab

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

/** Adapter for the existing checksum journal, preserving the full Readium locator.
 * This is an immutable original fixture only. No data from the installed reader is touched.
 */
class FixtureJournal(file: File, directory: File) {
    private val revision = MessageDigest.getInstance("SHA-256").run {
        file.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                update(buffer,0,n)
            }
        }
        digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private val journal = PositionJournal(directory.toPath(),revision)
    data class Mark(val id:String,val locator:Locator,val label:String)
    data class Snapshot(val locator:Locator,val bookmarks:List<Mark>,val recovered:Boolean)
    private fun encode(locator:Locator) =
        Continuity.Anchor(revision,locator.href.toString(),locator.toJSON().toString(),0)
    private fun decode(anchor:Continuity.Anchor): Locator =
        requireNotNull(Locator.fromJSON(JSONObject(anchor.sourceSentenceId()))).also {
            require(it.href.toString()==anchor.spineHref())
        }
    fun load(): Snapshot? {
        val loaded = journal.load()
        val state = loaded.state() ?: return null
        return Snapshot(decode(state.cursor()),state.bookmarks().map {
            Mark(it.id(),decode(it.anchor()),it.label())
        },loaded.status()==PositionJournal.Status.RECOVERED)
    }
    fun save(locator:Locator,marks: List<Mark>) {
        // Reopen safely and silently. Speaking is always an explicit press.
        journal.save(Continuity.State(Continuity.Mode.READ,encode(locator),false,false,0,-1,
            marks.map { Continuity.Bookmark(it.id,encode(it.locator),it.label) }))
    }
}
