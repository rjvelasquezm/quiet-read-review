package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class BookAdoptionRuntimeTest{
    private fun fixture(name:String)=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/$name")
    private fun views(v:View):Sequence<View> = sequence{
        yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    private fun idle(ms:Long=25)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)
    private fun waitFor(message:String,condition:()->Boolean){
        val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        while(System.nanoTime()<end){idle();if(condition())return;Thread.sleep(20)}
        fail(message)
    }
    private fun field(a:MainActivity,name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(a)
    @Test fun failureAndRetirementDoNotSelectOrTouchRecencySuccessfulNativeCommitDoes()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val a=FixtureStore.import(app,Uri.fromFile(fixture("quiet-pilot-a.epub"))).book
        val b=FixtureStore.import(app,Uri.fromFile(fixture("quiet-shelf-cover.epub"))).book
        assertNotEquals(a.id,b.id)
        FixtureStore.select(app,a.id)
        val prefs=app.getSharedPreferences("quiet-library",Context.MODE_PRIVATE)
        prefs.edit().putLong("last-read-"+a.id,111L).putLong("last-read-"+b.id,222L).commit()
        val old=FixtureStore.state.value
        val publication=FixtureStore.open(app,b.id)
        val beforeB=requireNotNull(FixtureStore.snapshot(b.id))
        val controller=Robolectric.buildActivity(FragmentActivity::class.java).create().start().resume().visible()
        try{
            val host=controller.get()
            val container=FrameLayout(host).apply{id=View.generateViewId()}
            host.setContentView(container)
            fun unchanged(){
                assertEquals(old,FixtureStore.state.value)
                assertEquals(a.id,prefs.getString("active-edition",null))
                assertEquals(111L,prefs.getLong("last-read-"+a.id,0))
                assertEquals(222L,prefs.getLong("last-read-"+b.id,0))
                assertEquals(beforeB,FixtureStore.snapshot(b.id))
            }
            unchanged() // Actual verified publication open did not select it.
            val failure=IllegalStateException("native installation rejected")
            val result=runCatching{
                FixtureStore.adoptOpened(app,b.id,{true}){prepared->
                    unchanged()
                    assertEquals(beforeB.locator,prepared.locator)
                    throw failure
                }
            }
            assertSame(failure,result.exceptionOrNull());unchanged()
            var installed=false
            assertNull(FixtureStore.adoptOpened(app,b.id,{false}){installed=true;Any()})
            assertFalse(installed);unchanged()
            var current=true
            assertNull(FixtureStore.adoptOpened(app,b.id,{current}){
                unchanged();current=false;Any()
            });unchanged()
            // A real Android FragmentManager transaction is the successful
            // callback here, not a Readium WebView emulation.
            val native=Fragment()
            val committed=FixtureStore.adoptOpened(app,b.id,{true}){
                unchanged()
                host.supportFragmentManager.beginTransaction().replace(container.id,native,"adoption-probe").commitNow()
                assertSame(native,host.supportFragmentManager.findFragmentByTag("adoption-probe"))
                unchanged()
                native
            }
            assertSame(native,committed!!.native)
            assertEquals(b.id,FixtureStore.state.value.bookId)
            assertEquals(b.id,prefs.getString("active-edition",null))
            assertEquals(111L,prefs.getLong("last-read-"+a.id,0))
            assertTrue(prefs.getLong("last-read-"+b.id,0)>222L)
            assertEquals(beforeB,committed.state)
            assertArrayEquals(fixture("quiet-shelf-cover.epub").readBytes(),b.file.readBytes())
        }finally{publication.close();controller.pause().stop().destroy()}
    }

    @Test fun actualActivityDefersBlockedOpenWhenStoppedAndSupersededRetryDoesNotSelect()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val a=FixtureStore.import(app,Uri.fromFile(fixture("quiet-pilot-a.epub"))).book
        val b=FixtureStore.import(app,Uri.fromFile(fixture("quiet-shelf-cover.epub"))).book
        FixtureStore.select(app,a.id)
        val prefs=app.getSharedPreferences("quiet-library",Context.MODE_PRIVATE)
        prefs.edit().putBoolean("shelf-open",true).putLong("last-read-"+a.id,111L).putLong("last-read-"+b.id,222L).commit()
        val old=FixtureStore.state.value
        val recordGate=FixtureStore::class.java.getDeclaredField("recordMutex").apply{isAccessible=true}.get(FixtureStore) as Mutex
        val owner=Any();recordGate.lock(owner)
        val controller=Robolectric.buildActivity(MainActivity::class.java)
        var started=false
        try{
            val activity=controller.create().start().resume().visible().get();started=true
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            fun unchanged(){
                assertEquals(old,FixtureStore.state.value)
                assertEquals(a.id,prefs.getString("active-edition",null))
                assertEquals(111L,prefs.getLong("last-read-"+a.id,0))
                assertEquals(222L,prefs.getLong("last-read-"+b.id,0))
            }
            val row=views(panel).filterIsInstance<Button>().single{it.tag==b.id}
            row.performClick()
            waitFor("Actual opening is waiting at the record gate"){(field(activity,"bookJob") as Job?)?.isActive==true}
            controller.pause().stop();started=false
            recordGate.unlock(owner)
            waitFor("Stopped Activity retains a deferred request, not a selected edition"){
                field(activity,"deferredBookOpen")!=null&&(field(activity,"bookJob") as Job?)?.isActive!=true
            }
            unchanged()
            assertNull(field(activity,"publication"))
            assertNull(field(activity,"visual"))
            // Real lifecycle resume restarts the still-current deferred request.
            // Keep parser behind the gate so no unsupported physical-WebView claim.
            recordGate.lock(owner)
            controller.restart().start().resume().visible();started=true
            waitFor("Foreground retry actually owns a new open"){
                field(activity,"deferredBookOpen")==null&&(field(activity,"bookJob") as Job?)?.isActive==true
            }
            unchanged()
            // A more recent explicit library action now supersedes that retry.
            MainActivity::class.java.getDeclaredMethod("openLibrary",Boolean::class.javaPrimitiveType).apply{isAccessible=true}.invoke(activity,true)
            recordGate.unlock(owner)
            waitFor("Retired retry finishes without selecting its edition"){(field(activity,"bookJob") as Job?)?.isActive!=true}
            unchanged()
            assertNull(field(activity,"visual"))
            assertTrue(panel.isShown)
            assertTrue(panel.importButton.isEnabled)
        }finally{
            if(recordGate.holdsLock(owner))recordGate.unlock(owner)
            if(started)controller.pause().stop()
            controller.destroy()
        }
    }
}
