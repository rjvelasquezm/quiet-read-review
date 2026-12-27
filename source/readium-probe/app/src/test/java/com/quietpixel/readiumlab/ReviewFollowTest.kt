package com.quietpixel.readiumlab

import android.content.Intent
import android.os.Looper
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** Real MainActivity, real Readium navigator and book. Robolectric cannot lay out
 * CSS columns; inject the known page boundaries, and observe actual Readium
 * onJumpToLocator calls (navigation requests, not physical page movement). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ReviewFollowTest {
    private fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}
    private fun invoke(a:MainActivity,name:String)=MainActivity::class.java.getDeclaredMethod(name).apply{isAccessible=true}.invoke(a)
    private fun pump(ms:Long){
        repeat((ms/20).toInt()){shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS);Thread.sleep(2)}
    }
    private fun until(message:String,condition:()->Boolean){
        val deadline=System.currentTimeMillis()+20000
        while(!condition()&&System.currentTimeMillis()<deadline)pump(40)
        assertTrue(message,condition())
    }
    private fun open(a:MainActivity):String{
        until("Fixture shelf populated"){FixtureStore.shelf.value.any{it.sample}}
        val id=FixtureStore.shelf.value.single{it.sample}.id
        MainActivity::class.java.getDeclaredMethod("selectFromShelf",String::class.java).apply{isAccessible=true}.invoke(a,id)
        until("Real navigator adopted"){field("visual").get(a)!=null}
        pump(600)
        assertFalse(field("shelfOpen").getBoolean(a))
        return id
    }
    private fun cancelCollector(a:MainActivity){
        (field("collector").get(a) as? Job)?.cancel()
    }
    private fun showAsync(a:MainActivity):Deferred<Any?>{
        val m=MainActivity::class.java.getDeclaredMethod("showAudible",Continuation::class.java).apply{isAccessible=true}
        return CoroutineScope(Dispatchers.Main).async(start=CoroutineStart.UNDISPATCHED){
            suspendCoroutineUninterceptedOrReturn<Any?>{c->m.invoke(a,c)}
        }
    }
    private fun show(a:MainActivity){
        val deferred=showAsync(a)
        until("Follow request completed"){deferred.isCompleted}
        assertFalse("Follow request must succeed",deferred.isCancelled)
    }
    private fun jumps(nav:EpubNavigatorFragment):MutableList<Locator>{
        val result=mutableListOf<Locator>()
        val listenerField=EpubNavigatorFragment::class.java.getDeclaredField("listener").apply{isAccessible=true}
        val original=listenerField.get(nav) as EpubNavigatorFragment.Listener
        listenerField.set(nav,object:EpubNavigatorFragment.Listener by original{
            override fun onJumpToLocator(locator:Locator){result.add(locator);original.onJumpToLocator(locator)}
        })
        return result
    }

    @Test fun missedBoundaryAndLaterSameResourceCatchUp(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get();val id=open(a);cancelCollector(a)
            val nav=field("visual").get(a) as EpubNavigatorFragment
            val base=nav.currentLocator.value;val href=base.href.toString().substringBefore('#')
            val jumps=jumps(nav)
            val points=listOf(PageSpeechBoundary(3,"She came home late","",""),
                PageSpeechBoundary(4,"Every street in the","",""),PageSpeechBoundary(5,"The far bank lay","",""))
            field("renderedPage").set(a,ManualReadAlongTurn.Page(href,3))
            field("pageSpeechPoints").set(a,points);field("pageSpeechHref").set(a,href)
            field("mode").setInt(a,1);field("follow").setBoolean(a,true)
            fun hear(text:String){
                field("lastFollowed").set(a,null)
                val spoken=base.copy(text=Locator.Text(highlight=text))
                field("audio").set(a,NarrationService.ViewState(NarrationService.Phase.PLAYING,id,base,spoken))
                show(a)
            }
            // Current page start should not trigger a redundant jump.
            hear("She came home late that evening")
            assertTrue("Current-page cached boundary stays put",jumps.isEmpty())
            // The event for the next page's first word was absent. Having a
            // cached next boundary is not evidence that the phrase is visible.
            hear("led down to the river")
            assertEquals("A missed boundary must request its exact audible locator",listOf("led down to the river"),jumps.map{it.text.highlight})
            // The simulated page callback hasn't advanced yet. Follow must
            // still recover later in this very chapter, without an exact match.
            hear("Ten pages later in this chapter")
            assertEquals("A subsequent same-resource catch-up requests the later anchor",
                listOf("led down to the river","Ten pages later in this chapter"),jumps.map{it.text.highlight})
            assertTrue(jumps.all{it.href==base.href})
            // A revealed same-chapter locator with empty cache is the control.
            field("pageSpeechPoints").set(a,emptyList<PageSpeechBoundary>())
            hear("Another later passage")
            assertEquals("Another later passage",jumps.last().text.highlight)
        }finally{c.pause().stop().destroy()}
    }

    @Test fun newerPageCommitDuringVisibilityProbeCannotJumpBackToOldAudio(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get();val id=open(a);cancelCollector(a)
            val nav=field("visual").get(a) as EpubNavigatorFragment
            val base=nav.currentLocator.value;val href=base.href.toString().substringBefore('#')
            val jumps=jumps(nav)
            field("mode").setInt(a,1);field("follow").setBoolean(a,true)
            field("renderedPage").set(a,ManualReadAlongTurn.Page(href,3))
            field("pageSpeechPoints").set(a,emptyList<PageSpeechBoundary>())
            field("audio").set(a,NarrationService.ViewState(NarrationService.Phase.PLAYING,id,base,
                base.copy(text=Locator.Text(highlight="A later passage not on this page"))))
            val probe=showAsync(a)
            // Robolectric's unlaid-out WebView suspends this exact-word geometry
            // query. Verify the race was really exercised, not a completed call.
            assertFalse("Expected an outstanding visibility probe",probe.isCompleted)
            assertTrue("Navigation cannot begin before geometry returns",jumps.isEmpty())
            field("moveSequence").setLong(a,field("moveSequence").getLong(a)+1)
            field("renderedPage").set(a,ManualReadAlongTurn.Page(href,4))
            until("Retired probe completed"){probe.isCompleted}
            assertTrue("Newer page ownership retires the old jump",jumps.isEmpty())
            assertNull(field("lastFollowed").get(a))
        }finally{c.pause().stop().destroy()}
    }

    @Test fun pausedSameBookSwipeNeverResumesNarrationImplicitly(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val sv=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val a=c.get();val id=open(a);cancelCollector(a)
            val port=sv.get().onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
            field("port").set(a,port)
            val nav=field("visual").get(a) as EpubNavigatorFragment
            val base=nav.currentLocator.value
            val page=ManualReadAlongTurn.Page(base.href.toString().substringBefore('#'),1)
            // State injection represents a legitimate paused route, not a fake
            // playing cursor or real PCM. The port's real seek logic is used.
            @Suppress("UNCHECKED_CAST")
            val state=NarrationService::class.java.getDeclaredField("mutable").apply{isAccessible=true}
                .get(sv.get()) as kotlinx.coroutines.flow.MutableStateFlow<NarrationService.ViewState>
            state.value=NarrationService.ViewState(NarrationService.Phase.PAUSED,id,base,base)
            field("mode").setInt(a,1);field("renderedPage").set(a,page)
            MainActivity::class.java.getDeclaredMethod("manualPageCommitted",ManualReadAlongTurn.Page::class.java).apply{isAccessible=true}
                .invoke(a,page)
            until("Manual paused seek completed"){(field("manualSeekJob").get(a) as? Job)?.isCompleted==true}
            assertEquals(NarrationService.Phase.PAUSED,port.state.value.phase)
            assertFalse("A paused page move does not arm auto-resume",field("manualResumePending").getBoolean(a))
            assertNull("A paused swipe cannot launch a new Listen",field("pending").get(a))
        }finally{c.pause().stop().destroy();sv.destroy()}
    }

    @Test fun failedListenAndSubsequentSwipeLeaveNarrationStopped(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val sv=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val a=c.get();open(a);cancelCollector(a)
            val port=sv.get().onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
            field("port").set(a,port)
            field("mode").setInt(a,1);field("pending").set(a,null)
            // Real initial Listen fails because there is no measurable WebView
            // viewport. This is safer than manually simulating a stale mode.
            invoke(a,"beginVoice")
            until("Initial viewport probe failed"){(field("pending").get(a) as? Job)?.isCompleted!=false}
            val status=(field("status").get(a) as android.widget.TextView).text.toString()
            assertTrue("Expected visible-position failure, got: $status",status.contains("Could not locate"))
            val before=field("pending").get(a)
            assertEquals(NarrationService.Phase.IDLE,port.state.value.phase)
            val nav=field("visual").get(a) as EpubNavigatorFragment
            MainActivity::class.java.getDeclaredMethod("manualPageCommitted",ManualReadAlongTurn.Page::class.java).apply{isAccessible=true}
                .invoke(a,ManualReadAlongTurn.Page(nav.currentLocator.value.href.toString().substringBefore('#'),1))
            assertTrue("Swipe must not launch a second narration job",field("pending").get(a)==null||field("pending").get(a)===before)
            assertEquals("Failed initial Listen returns to silent mode",0,field("mode").getInt(a))
            assertEquals(NarrationService.Phase.IDLE,port.state.value.phase)
            assertNull(port.state.value.bookId)
        }finally{c.pause().stop().destroy();sv.destroy()}
    }
}
