package com.quietpixel.readiumlab

import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import java.io.InputStream

/** Translation of portable, untrusted progress to the immutable EPUB's Readium locators.
 * The adapter is not an EPUB parser; its exact edition hash and local reading-order check
 * prevent guessing a position in another edition. Unresolvable text anchors are refused. */
internal object ProgressAdapter {
    data class Checked(val expected:FixtureStore.State,val cursor:Locator,
                       val marks:List<FixtureJournal.Mark>,val added:Int,val identical:Int,
                       val cursorChanges:Boolean)
    private fun anchor(id:String,l:Locator)=Continuity.Anchor(id,l.href.toString(),l.toJSON().toString(),0)
    private fun locator(id:String,a:Continuity.Anchor):Locator{
        require(a.bookRevision()==id&&a.characterOffset()==0)
        val raw=JSONObject(a.sourceSentenceId())
        val result=requireNotNull(Locator.fromJSON(raw))
        require(result.href.toString()==a.spineHref())
        val locations=raw.optJSONObject("locations")
        for(key in listOf("progression","totalProgression")){
            if(locations!=null&&locations.has(key)){
                val value=locations.get(key)
                require(value is Number&&value.toDouble().isFinite()&&value.toDouble() in 0.0..1.0)
            }
        }
        if(locations!=null&&locations.has("position")){
            val value=locations.get("position")
            require(value is Number&&value.toDouble().isFinite()&&value.toDouble()>=1&&
                value.toDouble()%1==0.0&&value.toDouble()<=Int.MAX_VALUE)
        }
        return result
    }
    fun snapshot(id:String,state:FixtureStore.State):PortableProgress.Snapshot{
        require(state.bookId==id&&state.ready)
        val cursor=requireNotNull(state.locator)
        return PortableProgress.Snapshot(id,anchor(id,cursor),
            state.marks.map{Continuity.Bookmark(it.id,anchor(id,it.locator),it.label)})
    }
    fun export(id:String,state:FixtureStore.State)=PortableProgress.export(snapshot(id,state))
    fun read(id:String,source:InputStream)=PortableProgress.inspect(source,id)
    /** Validate all incoming locators against the actual open edition before producing a preview.
     * A text highlight must resolve independently to an exact source; position-only locators must
     * contain a valid local reading-order target and its bounded locator fields. */
    suspend fun preview(id:String,pub:Publication,expected:FixtureStore.State,
                        incoming:PortableProgress.Snapshot,choice:PortableProgress.CursorChoice):Checked{
        require(expected.ready&&expected.writable&&expected.bookId==id)
        val incomingAnchors=listOf(incoming.cursor())+incoming.marks().map{it.anchor()}
        val all=mutableMapOf<Continuity.Anchor,Locator>()
        val checkedResources=mutableSetOf<String>()
        for(a in incomingAnchors.distinct()){
            val l=locator(id,a)
            val href=l.href.toString().substringBefore('#')
            val link=pub.readingOrder.singleOrNull{it.href.toString().substringBefore('#')==href}
                ?:error("Locator is not in this edition's reading order.")
            val uri=java.net.URI(href)
            require(!uri.isAbsolute&&uri.rawAuthority==null&&!href.startsWith("//"))
            require(pub.locatorFromLink(link)!=null){"Reading-order location is unavailable."}
            if(checkedResources.add(href)){
                val resource=requireNotNull(pub.get(link)){"Reading-order resource is unavailable."}
                resource.close()
            }
            if(!l.text.highlight.isNullOrBlank())
                require(SourceResolver.selectedRange(id,pub,l)!=null||SourceResolver.selected(id,pub,l)!=null){"Exact text anchor could not be verified."}
            all[a]=l
        }
        val local=expected.locator?.let{snapshot(id,expected)}
        // No cursor means no existing bookmark journal; reject any inconsistent state.
        require(local!=null||expected.marks.isEmpty())
        val result=PortableProgress.preview(local,incoming,choice){all.containsKey(it)}
        val cursor=all[result.value().cursor()]?:locator(id,result.value().cursor())
        val marks=result.value().marks().map{m->
            FixtureJournal.Mark(m.id(),all[m.anchor()]?:locator(id,m.anchor()),m.label())
        }
        return Checked(expected,cursor,marks,result.added(),result.identical(),result.cursorChanges())
    }
}
