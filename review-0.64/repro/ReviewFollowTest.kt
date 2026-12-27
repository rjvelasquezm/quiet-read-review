package com.quietpixel.readiumlab
import android.os.Looper
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import java.util.concurrent.TimeUnit
import kotlin.coroutines.*
import kotlin.coroutines.intrinsics.*
/** Real MainActivity, real fragment; geometry points are supplied because Robolectric's WebView has no layout. */
@RunWith(RobolectricTestRunner::class) @Config(sdk=[37]) @GraphicsMode(GraphicsMode.Mode.LEGACY)
class ReviewFollowTest{
    private fun f(n:String)=MainActivity::class.java.getDeclaredField(n).apply{isAccessible=true}
    private fun pump(ms:Long){for(i in 0 until ms/20){shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS);Thread.sleep(2)}}
    private fun open(a:MainActivity):String{
        val end=System.currentTimeMillis()+20000
        while(FixtureStore.shelf.value.isEmpty()&&System.currentTimeMillis()<end)pump(40)
        val id=FixtureStore.shelf.value.single{it.sample}.id
        MainActivity::class.java.getDeclaredMethod("selectFromShelf",String::class.java).apply{isAccessible=true}.invoke(a,id)
        while(f("visual").get(a)==null&&System.currentTimeMillis()<end)pump(40)
        pump(600);println("REVIEW opened visual="+(f("visual").get(a)!=null)+" shelfOpen="+f("shelfOpen").get(a));return id
    }
    private fun show(a:MainActivity){
        val m=MainActivity::class.java.getDeclaredMethod("showAudible",Continuation::class.java).apply{isAccessible=true}
        CoroutineScope(Dispatchers.Main).launch{suspendCoroutineUninterceptedOrReturn<Any?>{c->m.invoke(a,c)}};pump(1600)
    }
    @Test fun audioPassesOnePageThenKeepsGoing(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible();val a=c.get();val id=open(a)
        val nav=f("visual").get(a) as EpubNavigatorFragment;val base=nav.currentLocator.value;val href=base.href.toString().substringBefore('#')
        val pts=listOf(PageSpeechBoundary(3,"She came home late","",""),PageSpeechBoundary(4,"Every street in the","",""),PageSpeechBoundary(5,"The far bank lay","",""))
        f("renderedPage").set(a,ManualReadAlongTurn.Page(href,3));f("pageSpeechPoints").set(a,pts);f("pageSpeechHref").set(a,href);f("mode").setInt(a,1);f("follow").setBoolean(a,true)
        fun hear(label:String,t:String){println("REVIEW -- "+label);f("lastFollowed").set(a,null)
            f("audio").set(a,NarrationService.ViewState(NarrationService.Phase.PLAYING,id,base,base.copy(text=Locator.Text(highlight=t))));show(a)}
        hear("boundary event for page 4 arrives normally","Every street in the old town")
        hear("page 4 boundary word had no mark; next event is mid-page 4","led down to the river")
        hear("audio reaches first word of page 5","The far bank lay dark")
        hear("audio is far beyond (screen was locked, or Listen-only for minutes), then user returns","Ten pages later in this chapter")
        f("pageSpeechPoints").set(a,emptyList<PageSpeechBoundary>())
        hear("same, control case with no cached page points","Ten pages later in this chapter")
        runCatching{c.pause().stop().destroy()}
    }
    @Test fun swipeAfterFailedListen(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible();val a=c.get();open(a)
        val sv=Robolectric.buildService(NarrationService::class.java).create();val port=sv.get().onBind(android.content.Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        f("port").set(a,port);f("mode").setInt(a,1);f("pending").set(a,null) // state left by beginVoice's "Could not locate the visible text"
        val nav=f("visual").get(a) as EpubNavigatorFragment
        MainActivity::class.java.getDeclaredMethod("manualPageCommitted",ManualReadAlongTurn.Page::class.java).apply{isAccessible=true}.invoke(a,ManualReadAlongTurn.Page(nav.currentLocator.value.href.toString(),1))
        println("REVIEW SWIPE after a failed Listen, user only swipes: narration start job launched="+(f("pending").get(a)!=null)+" status='"+(f("status").get(a) as android.widget.TextView).text+"'")
        runCatching{c.pause().stop().destroy();sv.destroy()}
    }
}
